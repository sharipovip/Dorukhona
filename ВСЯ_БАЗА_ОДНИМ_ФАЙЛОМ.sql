-- #############################################################################
--  ДОРУХОНА / DORUKHONA — ВСЯ БАЗА ОДНИМ ФАЙЛОМ
--  Проект Supabase: dorukhona-prod (nfvduzoouqbgnzqqaupz)
--
--  КАК ПРИМЕНЯТЬ:
--   1. Открой https://supabase.com/dashboard/project/nfvduzoouqbgnzqqaupz/sql/new
--   2. Выдели весь текст этого файла (Ctrl+A), скопируй (Ctrl+C)
--   3. Вставь в SQL Editor, нажми Run (Ctrl+Enter)
--   4. Дождись внизу зелёного успеха
--
--  Порядок частей менять НЕЛЬЗЯ (1 -> 2 -> 3 -> 4 -> 5 -> 6 -> 7).
--  Скрипт можно запускать повторно: все объекты создаются с IF NOT EXISTS
--  и ON CONFLICT, повторный прогон ничего не сломает.
-- #############################################################################


-- =====================================================================
--  ДОРУХОНА — ЧАСТЬ 1 из 5 — базовые таблицы, остатки, продажи, партиции
--  файл-источник: supabase/migrations/0001_init.sql
-- =====================================================================
-- =============================================================================
--  Дорухона / Dorukhona  ·  com.darmon.app
--  Миграция 0001: базовая схема БД (PostgreSQL 15+ / Supabase)
--  Автор: Senior Android/Backend architect
--  Принципы:
--    * tenant-изоляция по organizations / pharmacies
--    * остаток НИКОГДА не перезаписывается — считается из журнала stock_movements
--    * тяжёлые факты (sales, sale_items, stock_movements) партиционированы по месяцам
--    * идемпотентность операций с устройств через processed_operations
--  Запуск: supabase db push   |   psql -f 0001_init.sql
-- =============================================================================

-- -----------------------------------------------------------------------------
-- 0. Расширения
-- -----------------------------------------------------------------------------
create extension if not exists pgcrypto;   -- gen_random_uuid()
create extension if not exists pg_trgm;    -- быстрый поиск LIKE/ILIKE по названию

do $$
begin
  begin
    create extension if not exists pg_cron;  -- планировщик (Supabase: Database > Extensions)
  exception when others then
    raise notice 'pg_cron недоступен: % — партиции нужно создавать вручную/через Supabase Cron', sqlerrm;
  end;
end $$;

-- -----------------------------------------------------------------------------
-- 1. ENUM-типы
-- -----------------------------------------------------------------------------
do $$
begin
  if not exists (select 1 from pg_type t join pg_namespace n on n.oid = t.typnamespace
                 where t.typname = 'staff_role' and n.nspname = 'public') then
    create type public.staff_role as enum ('director','manager','pharmacist','cashier','accountant');
  end if;

  if not exists (select 1 from pg_type t join pg_namespace n on n.oid = t.typnamespace
                 where t.typname = 'movement_type' and n.nspname = 'public') then
    create type public.movement_type as enum (
      'sale',                -- продажа (всегда отрицательная дельта)
      'return',              -- возврат от покупателя (положительная)
      'receipt',             -- приход от поставщика (положительная)
      'write_off',           -- списание (брак, истёк срок, потеря)
      'stocktake',           -- корректировка по итогам ревизии (любая)
      'transfer_out',        -- перемещение между аптеками: расход
      'transfer_in',         -- перемещение между аптеками: приход
      'adjustment'           -- ручная правка администратором
    );
  end if;

  if not exists (select 1 from pg_type t join pg_namespace n on n.oid = t.typnamespace
                 where t.typname = 'payment_method' and n.nspname = 'public') then
    create type public.payment_method as enum ('cash','card','qr','credit','mixed');
  end if;

  if not exists (select 1 from pg_type t join pg_namespace n on n.oid = t.typnamespace
                 where t.typname = 'sync_status' and n.nspname = 'public') then
    create type public.sync_status as enum ('pending','synced','conflict','error');
  end if;

  if not exists (select 1 from pg_type t join pg_namespace n on n.oid = t.typnamespace
                 where t.typname = 'alert_type' and n.nspname = 'public') then
    create type public.alert_type as enum ('low_stock','out_of_stock','expiring','expired','negative_stock','price_deviation');
  end if;

  if not exists (select 1 from pg_type t join pg_namespace n on n.oid = t.typnamespace
                 where t.typname = 'purchase_order_status' and n.nspname = 'public') then
    create type public.purchase_order_status as enum ('suggested','draft','approved','ordered','partially_received','received','cancelled');
  end if;
end $$;

-- -----------------------------------------------------------------------------
-- 2. Универсальные функции
-- -----------------------------------------------------------------------------

-- updated_at = now() при любом UPDATE
create or replace function public.fn_set_updated_at()
returns trigger
language plpgsql
as $$
begin
  new.updated_at := now();
  if new is distinct from old then
    null; -- ничего не делаем, оставлено для читаемости
  end if;
  return new;
end $$;

-- Для таблиц, участвующих в дельта-синхронизации: отдельная «серверная» метка,
-- которая меняется ТОЛЬКО на сервере (клиент её не присылает и не может подделать).
create or replace function public.fn_touch_server_updated_at()
returns trigger
language plpgsql
as $$
begin
  new.updated_at := now();
  new.server_updated_at := clock_timestamp();
  return new;
end $$;

-- Нормализация названия для поиска: нижний регистр, ё->е, схлопывание пробелов
create or replace function public.fn_normalize_search(p_text text)
returns text
language sql
immutable
as $$
  select btrim(regexp_replace(
           lower(translate(coalesce(p_text,''), 'ёЁйЙъЪ', 'ееййьь')),
           '\s+', ' ', 'g'));
$$;

-- -----------------------------------------------------------------------------
-- 3. Организации (владелец сети) и аптеки
-- -----------------------------------------------------------------------------
create table if not exists public.organizations (
  id                  uuid primary key default gen_random_uuid(),
  name                text not null,
  owner_id            uuid not null references auth.users(id) on delete restrict,
  currency            char(3) not null default 'TJS',
  timezone            text not null default 'Asia/Dushanbe',
  locale              text not null default 'ru',
  -- политика продажи в минус: офлайн-касса может продать при остатке 0,
  -- такой чек помечается needs_review и попадает заведующему
  allow_negative_stock boolean not null default true,
  -- порог предупреждения о сроке годности, дней
  expiry_warning_days  int not null default 60 check (expiry_warning_days between 1 and 365),
  subscription_plan    text not null default 'trial',
  is_active           boolean not null default true,
  created_at          timestamptz not null default now(),
  updated_at          timestamptz not null default now()
);

create table if not exists public.pharmacies (
  id          uuid primary key default gen_random_uuid(),
  org_id      uuid not null references public.organizations(id) on delete cascade,
  name        text not null,
  address     text,
  phone       text,
  -- координаты для карты филиалов (опционально)
  lat         numeric(9,6),
  lng         numeric(9,6),
  is_active   boolean not null default true,
  created_at  timestamptz not null default now(),
  updated_at  timestamptz not null default now(),
  -- для дельта-синхронизации
  server_updated_at timestamptz not null default clock_timestamp(),
  deleted_at  timestamptz
);
create index if not exists idx_pharmacies_org on public.pharmacies(org_id) where deleted_at is null;
create index if not exists idx_pharmacies_sync on public.pharmacies(org_id, server_updated_at, id);

-- -----------------------------------------------------------------------------
-- 4. Сотрудники
-- -----------------------------------------------------------------------------
create table if not exists public.staff_profiles (
  id            uuid primary key default gen_random_uuid(),
  user_id       uuid not null references auth.users(id) on delete cascade,
  org_id        uuid not null references public.organizations(id) on delete cascade,
  -- директор может не быть привязан к конкретной аптеке
  pharmacy_id   uuid references public.pharmacies(id) on delete set null,
  full_name     text not null,
  role          public.staff_role not null default 'cashier',
  phone         text,
  -- хэш PIN (bcrypt/argon2 на клиенте или в Worker) для быстрой смены кассира
  pin_hash      text,
  is_active     boolean not null default true,
  last_login_at timestamptz,
  created_by    uuid references public.staff_profiles(id) on delete set null,
  created_at    timestamptz not null default now(),
  updated_at    timestamptz not null default now(),
  server_updated_at timestamptz not null default clock_timestamp(),
  deleted_at    timestamptz
);
-- один активный профиль на пользователя
create unique index if not exists uq_staff_user on public.staff_profiles(user_id) where deleted_at is null;
create index if not exists idx_staff_org on public.staff_profiles(org_id) where deleted_at is null;
create index if not exists idx_staff_pharmacy on public.staff_profiles(pharmacy_id) where deleted_at is null;
create index if not exists idx_staff_sync on public.staff_profiles(org_id, server_updated_at, id);

-- -----------------------------------------------------------------------------
-- 5. Справочник препаратов
-- -----------------------------------------------------------------------------
-- Фармакологическая группа / МНН. Двуязычно: таджикский — основной, русский — второй.
create table if not exists public.analog_groups (
  id               uuid primary key default gen_random_uuid(),
  name_tg          text not null,          -- 'Парасетамол'
  name_ru          text,                   -- 'Парацетамол'
  name_en          text,                   -- 'Paracetamol'
  atc_code         text,                   -- код АТХ, например N02BE01
  description_tg   text,
  description_ru   text,
  created_at       timestamptz not null default now(),
  updated_at       timestamptz not null default now(),
  server_updated_at timestamptz not null default clock_timestamp()
);
create unique index if not exists uq_analog_group_name_tg on public.analog_groups(lower(name_tg));
create unique index if not exists uq_analog_group_atc on public.analog_groups(atc_code) where atc_code is not null;
create index if not exists idx_analog_groups_sync on public.analog_groups(server_updated_at, id);

create table if not exists public.medicines (
  id                uuid primary key default gen_random_uuid(),
  -- NULL = общий (глобальный) каталог платформы; иначе — приватная позиция организации
  org_id            uuid references public.organizations(id) on delete cascade,

  -- ===== ДВУЯЗЫЧНЫЕ ПОЛЯ: таджикский — обязательный, русский — второй =====
  name_tg           text not null,        -- 'Парасетамол 500 мг №20'
  name_ru           text,                 -- 'Парацетамол 500 мг №20'
  name_en           text,                 -- 'Paracetamol 500 mg'
  -- нормализованное склейка tg+ru+en+МНН для мгновенного поиска на любом языке
  search_name       text not null default '',
  active_ingredient_tg text,              -- МНН по-таджикски: 'Парасетамол'
  active_ingredient_ru text,              -- МНН по-русски: 'Парацетамол'
  dosage            text,                 -- '500 мг' (одинаково на обоих языках)
  dosage_form_tg    text,                 -- 'ҳабҳо' / 'таблеткаҳо'
  dosage_form_ru    text,                 -- 'таблетки'
  description_tg    text,
  description_ru    text,
  instructions_tg   text,
  instructions_ru   text,
  -- =======================================================================

  manufacturer      text,
  country           text,
  barcode           text,
  analog_group_id   uuid references public.analog_groups(id) on delete set null,
  image_url         text,                 -- R2 URL / ключ объекта
  unit              text not null default 'шт',
  is_prescription   boolean not null default false,
  is_marked         boolean not null default false,   -- подлежит маркировке
  is_active         boolean not null default true,
  version           bigint not null default 1,
  created_at        timestamptz not null default now(),
  updated_at        timestamptz not null default now(),
  server_updated_at timestamptz not null default clock_timestamp(),
  deleted_at        timestamptz
);
create index if not exists idx_med_search_trgm on public.medicines using gin (search_name gin_trgm_ops);
create index if not exists idx_med_ingredient_trgm on public.medicines using gin (
  lower(coalesce(active_ingredient_tg,'') || ' ' || coalesce(active_ingredient_ru,'')) gin_trgm_ops
);
create index if not exists idx_med_analog on public.medicines(analog_group_id) where deleted_at is null;
create unique index if not exists uq_med_barcode on public.medicines(barcode) where barcode is not null and deleted_at is null;
create index if not exists idx_med_sync on public.medicines(server_updated_at, id);
create index if not exists idx_med_org on public.medicines(org_id) where org_id is not null;

-- -----------------------------------------------------------------------------
-- 6. Поставщики, остатки, партии
-- -----------------------------------------------------------------------------
create table if not exists public.suppliers (
  id            uuid primary key default gen_random_uuid(),
  org_id        uuid not null references public.organizations(id) on delete cascade,
  name          text not null,
  phone         text,
  email         text,
  inn           text,
  lead_time_days int not null default 3 check (lead_time_days >= 0),
  notes         text,
  is_active     boolean not null default true,
  created_at    timestamptz not null default now(),
  updated_at    timestamptz not null default now(),
  server_updated_at timestamptz not null default clock_timestamp(),
  deleted_at    timestamptz
);
create index if not exists idx_suppliers_org on public.suppliers(org_id) where deleted_at is null;

-- Остаток по товару в аптеке. quantity — ДЕНОРМАЛИЗОВАННЫЙ агрегат из stock_movements,
-- обновляется триггером. Клиент никогда не пишет quantity напрямую.
create table if not exists public.inventory (
  id                uuid primary key default gen_random_uuid(),
  pharmacy_id       uuid not null references public.pharmacies(id) on delete cascade,
  medicine_id       uuid not null references public.medicines(id) on delete cascade,
  quantity          numeric(14,3) not null default 0,
  -- зарезервировано в корзинах кассиров (чтобы не продать одну упаковку дважды)
  reserved_quantity numeric(14,3) not null default 0 check (reserved_quantity >= 0),
  min_threshold     numeric(14,3) not null default 0 check (min_threshold >= 0),
  max_threshold     numeric(14,3),
  purchase_price    numeric(14,2) not null default 0 check (purchase_price >= 0),
  retail_price      numeric(14,2) not null default 0 check (retail_price >= 0),
  -- ближайший срок годности среди партий (денормализация для быстрого UI)
  nearest_expiry    date,
  is_active         boolean not null default true,
  version           bigint not null default 1,
  created_at        timestamptz not null default now(),
  updated_at        timestamptz not null default now(),
  server_updated_at timestamptz not null default clock_timestamp()
);
-- ON CONFLICT-таргет для upsert
create unique index if not exists uq_inventory_pharmacy_medicine on public.inventory(pharmacy_id, medicine_id);
-- горячий путь кассы: остаток+цена по аптеке
create index if not exists idx_inventory_pos on public.inventory(pharmacy_id, medicine_id)
  include (quantity, reserved_quantity, retail_price);
-- курсорная дельта-синхронизация
create index if not exists idx_inventory_sync on public.inventory(pharmacy_id, server_updated_at, id);
-- дефицит
create index if not exists idx_inventory_low_stock on public.inventory(pharmacy_id)
  where quantity <= min_threshold and is_active;
create index if not exists idx_inventory_expiry on public.inventory(pharmacy_id, nearest_expiry)
  where nearest_expiry is not null;

create table if not exists public.inventory_batches (
  id              uuid primary key default gen_random_uuid(),
  pharmacy_id     uuid not null references public.pharmacies(id) on delete cascade,
  medicine_id     uuid not null references public.medicines(id) on delete cascade,
  supplier_id     uuid references public.suppliers(id) on delete set null,
  batch_number    text,
  expiry_date     date,
  quantity        numeric(14,3) not null default 0,
  purchase_price  numeric(14,2) not null default 0,
  retail_price    numeric(14,2) not null default 0,
  received_at     timestamptz not null default now(),
  created_at      timestamptz not null default now(),
  updated_at      timestamptz not null default now(),
  server_updated_at timestamptz not null default clock_timestamp()
);
create index if not exists idx_batch_pharmacy_medicine on public.inventory_batches(pharmacy_id, medicine_id);
-- FEFO: что списывать первым
create index if not exists idx_batch_fefo on public.inventory_batches(pharmacy_id, medicine_id, expiry_date)
  where quantity > 0;
create index if not exists idx_batch_expiring on public.inventory_batches(pharmacy_id, expiry_date)
  where quantity > 0 and expiry_date is not null;
create index if not exists idx_batch_sync on public.inventory_batches(pharmacy_id, server_updated_at, id);

-- -----------------------------------------------------------------------------
-- 7. Смены кассира
-- -----------------------------------------------------------------------------
create table if not exists public.shifts (
  id                       uuid primary key default gen_random_uuid(),
  client_uuid              uuid,
  pharmacy_id              uuid not null references public.pharmacies(id) on delete cascade,
  cashier_id               uuid not null references public.staff_profiles(id) on delete restrict,
  device_uuid              text,
  opened_at                timestamptz not null default now(),
  closed_at                timestamptz,
  opening_cash             numeric(14,2) not null default 0,
  closing_cash_calculated  numeric(14,2),
  closing_cash_actual      numeric(14,2),
  sales_count              int not null default 0,
  sales_total              numeric(14,2) not null default 0,
  returns_total            numeric(14,2) not null default 0,
  notes                    text,
  created_at               timestamptz not null default now(),
  updated_at               timestamptz not null default now(),
  server_updated_at        timestamptz not null default clock_timestamp()
);
create unique index if not exists uq_shift_client_uuid on public.shifts(client_uuid) where client_uuid is not null;
-- у кассира не может быть двух открытых смен в одной аптеке
create unique index if not exists uq_shift_open on public.shifts(pharmacy_id, cashier_id) where closed_at is null;
create index if not exists idx_shift_pharmacy on public.shifts(pharmacy_id, opened_at desc);
create index if not exists idx_shift_sync on public.shifts(pharmacy_id, server_updated_at, id);

-- -----------------------------------------------------------------------------
-- 8. Идемпотентность операций с устройств
--    Единственный способ гарантировать, что ретрай WorkManager не создаст дубль.
-- -----------------------------------------------------------------------------
create table if not exists public.processed_operations (
  client_uuid   uuid primary key,
  op_type       text not null,
  pharmacy_id   uuid,
  device_uuid   text,
  staff_id      uuid,
  result        jsonb,
  processed_at  timestamptz not null default now()
);
create index if not exists idx_processed_ops_time on public.processed_operations(processed_at desc);

-- -----------------------------------------------------------------------------
-- 9. Продажи (партиционированы по occurred_at)
-- -----------------------------------------------------------------------------
create table if not exists public.sales (
  id              uuid not null default gen_random_uuid(),
  client_uuid     uuid not null,                 -- генерируется на устройстве
  pharmacy_id     uuid not null references public.pharmacies(id) on delete cascade,
  cashier_id      uuid not null references public.staff_profiles(id) on delete restrict,
  shift_id        uuid references public.shifts(id) on delete set null,
  receipt_no      text,                          -- {аптека}-{устройство}-{номер}
  subtotal        numeric(14,2) not null default 0,
  total_discount  numeric(14,2) not null default 0,
  total_amount    numeric(14,2) not null default 0,
  payment_method  public.payment_method not null default 'cash',
  -- чек, требующий внимания заведующего (продажа в минус, ручная цена)
  needs_review    boolean not null default false,
  review_reason   text,
  note            text,
  device_uuid     text,
  -- бизнес-время операции (с устройства) и техническое время приёма (сервер)
  occurred_at     timestamptz not null,
  received_at     timestamptz not null default now(),
  created_at      timestamptz not null default now(),
  primary key (id, occurred_at)
) partition by range (occurred_at);

create index if not exists idx_sales_pharmacy_time on public.sales(pharmacy_id, occurred_at desc);
create index if not exists idx_sales_cashier_time on public.sales(cashier_id, occurred_at desc);
create index if not exists idx_sales_shift on public.sales(shift_id) where shift_id is not null;
create index if not exists idx_sales_client_uuid on public.sales(client_uuid);
create index if not exists idx_sales_review on public.sales(pharmacy_id, occurred_at desc) where needs_review;

create table if not exists public.sale_items (
  id             uuid not null default gen_random_uuid(),
  sale_id        uuid not null,
  -- денормализовано: нужно для RLS и отчётов без join к sales
  pharmacy_id    uuid not null references public.pharmacies(id) on delete cascade,
  occurred_at    timestamptz not null,
  medicine_id    uuid not null references public.medicines(id) on delete restrict,
  batch_id       uuid references public.inventory_batches(id) on delete set null,
  medicine_name  text not null,                  -- снимок названия на момент продажи
  quantity       numeric(14,3) not null check (quantity > 0),
  price_at_sale  numeric(14,2) not null check (price_at_sale >= 0),
  purchase_price numeric(14,2) not null default 0,   -- снимок закупки для маржи
  discount       numeric(14,2) not null default 0,
  total          numeric(14,2) generated always as (quantity * price_at_sale - discount) stored,
  created_at     timestamptz not null default now(),
  primary key (id, occurred_at),
  constraint fk_sale_items_sale foreign key (sale_id, occurred_at)
    references public.sales(id, occurred_at) on delete cascade
) partition by range (occurred_at);

create index if not exists idx_sale_items_sale on public.sale_items(sale_id, occurred_at);
create index if not exists idx_sale_items_medicine on public.sale_items(medicine_id, occurred_at desc);
create index if not exists idx_sale_items_pharmacy_time on public.sale_items(pharmacy_id, occurred_at desc);

-- -----------------------------------------------------------------------------
-- 10. Возвраты
-- -----------------------------------------------------------------------------
create table if not exists public.sale_returns (
  id            uuid primary key default gen_random_uuid(),
  client_uuid   uuid not null,
  sale_id       uuid,
  pharmacy_id   uuid not null references public.pharmacies(id) on delete cascade,
  cashier_id    uuid not null references public.staff_profiles(id) on delete restrict,
  shift_id      uuid references public.shifts(id) on delete set null,
  total_amount  numeric(14,2) not null default 0,
  payment_method public.payment_method not null default 'cash',
  reason        text,
  device_uuid   text,
  occurred_at   timestamptz not null default now(),
  received_at   timestamptz not null default now(),
  created_at    timestamptz not null default now()
);
create unique index if not exists uq_returns_client_uuid on public.sale_returns(client_uuid);
create index if not exists idx_returns_pharmacy_time on public.sale_returns(pharmacy_id, occurred_at desc);

create table if not exists public.sale_return_items (
  id            uuid primary key default gen_random_uuid(),
  return_id     uuid not null references public.sale_returns(id) on delete cascade,
  pharmacy_id   uuid not null references public.pharmacies(id) on delete cascade,
  medicine_id   uuid not null references public.medicines(id) on delete restrict,
  batch_id      uuid references public.inventory_batches(id) on delete set null,
  quantity      numeric(14,3) not null check (quantity > 0),
  price_at_sale numeric(14,2) not null default 0,
  created_at    timestamptz not null default now()
);
create index if not exists idx_return_items_return on public.sale_return_items(return_id);

-- -----------------------------------------------------------------------------
-- 11. Журнал движений товара — ИСТОЧНИК ИСТИНЫ по остаткам
-- -----------------------------------------------------------------------------
create table if not exists public.stock_movements (
  id            uuid not null default gen_random_uuid(),
  client_uuid   uuid,                            -- идемпотентность
  pharmacy_id   uuid not null references public.pharmacies(id) on delete cascade,
  medicine_id   uuid not null references public.medicines(id) on delete restrict,
  batch_id      uuid references public.inventory_batches(id) on delete set null,
  movement_type public.movement_type not null,
  qty_delta     numeric(14,3) not null check (qty_delta <> 0),
  unit_cost     numeric(14,2),
  retail_price  numeric(14,2),
  ref_type      text,                            -- 'sale' | 'return' | 'purchase_order' | ...
  ref_id        uuid,
  reason        text,
  created_by    uuid references public.staff_profiles(id) on delete set null,
  device_uuid   text,
  occurred_at   timestamptz not null,
  created_at    timestamptz not null default now(),
  primary key (id, occurred_at)
) partition by range (occurred_at);

create index if not exists idx_movements_pharmacy_medicine
  on public.stock_movements(pharmacy_id, medicine_id, occurred_at desc);
create index if not exists idx_movements_ref on public.stock_movements(ref_type, ref_id);
create index if not exists idx_movements_client_uuid on public.stock_movements(client_uuid) where client_uuid is not null;

-- -----------------------------------------------------------------------------
-- 12. Алерты дефицита и сроков
-- -----------------------------------------------------------------------------
create table if not exists public.low_stock_alerts (
  id             uuid primary key default gen_random_uuid(),
  pharmacy_id    uuid not null references public.pharmacies(id) on delete cascade,
  medicine_id    uuid not null references public.medicines(id) on delete cascade,
  alert_type     public.alert_type not null,
  quantity_at_alert numeric(14,3),
  threshold      numeric(14,3),
  is_resolved    boolean not null default false,
  resolved_at    timestamptz,
  created_at     timestamptz not null default now(),
  updated_at     timestamptz not null default now()
);
-- один открытый алерт на позицию/тип — ON CONFLICT DO NOTHING вместо спама пушей
create unique index if not exists uq_alert_open
  on public.low_stock_alerts(pharmacy_id, medicine_id, alert_type) where is_resolved = false;
create index if not exists idx_alert_pharmacy on public.low_stock_alerts(pharmacy_id, created_at desc);

-- -----------------------------------------------------------------------------
-- 13. Закупки
-- -----------------------------------------------------------------------------
create table if not exists public.purchase_orders (
  id            uuid primary key default gen_random_uuid(),
  org_id        uuid not null references public.organizations(id) on delete cascade,
  pharmacy_id   uuid not null references public.pharmacies(id) on delete cascade,
  supplier_id   uuid references public.suppliers(id) on delete set null,
  status        public.purchase_order_status not null default 'suggested',
  total_amount  numeric(14,2) not null default 0,
  note          text,
  created_by    uuid references public.staff_profiles(id) on delete set null,
  ordered_at    timestamptz,
  received_at   timestamptz,
  created_at    timestamptz not null default now(),
  updated_at    timestamptz not null default now(),
  server_updated_at timestamptz not null default clock_timestamp()
);
create index if not exists idx_po_pharmacy_status on public.purchase_orders(pharmacy_id, status, created_at desc);
create index if not exists idx_po_sync on public.purchase_orders(pharmacy_id, server_updated_at, id);

create table if not exists public.purchase_order_items (
  id             uuid primary key default gen_random_uuid(),
  order_id       uuid not null references public.purchase_orders(id) on delete cascade,
  medicine_id    uuid not null references public.medicines(id) on delete cascade,
  suggested_qty  numeric(14,3) not null default 0,
  ordered_qty    numeric(14,3) not null default 0,
  received_qty   numeric(14,3) not null default 0,
  purchase_price numeric(14,2) not null default 0,
  created_at     timestamptz not null default now()
);
create unique index if not exists uq_po_item on public.purchase_order_items(order_id, medicine_id);

-- -----------------------------------------------------------------------------
-- 14. Аудит, история цен, устройства, конфликты синка
-- -----------------------------------------------------------------------------
create table if not exists public.audit_log (
  id          bigint generated always as identity primary key,
  org_id      uuid,
  pharmacy_id uuid,
  staff_id    uuid,
  table_name  text not null,
  record_id   text,
  action      text not null,           -- INSERT / UPDATE / DELETE
  old_data    jsonb,
  new_data    jsonb,
  created_at  timestamptz not null default now()
);
create index if not exists idx_audit_org_time on public.audit_log(org_id, created_at desc);
create index if not exists idx_audit_record on public.audit_log(table_name, record_id);

create table if not exists public.price_history (
  id          uuid primary key default gen_random_uuid(),
  pharmacy_id uuid not null references public.pharmacies(id) on delete cascade,
  medicine_id uuid not null references public.medicines(id) on delete cascade,
  field       text not null default 'retail_price',   -- retail_price | purchase_price
  old_price   numeric(14,2),
  new_price   numeric(14,2),
  changed_by  uuid references public.staff_profiles(id) on delete set null,
  changed_at  timestamptz not null default now()
);
create index if not exists idx_price_history on public.price_history(pharmacy_id, medicine_id, changed_at desc);

create table if not exists public.devices (
  id            uuid primary key default gen_random_uuid(),
  device_uuid   text not null,
  staff_id      uuid references public.staff_profiles(id) on delete set null,
  pharmacy_id   uuid references public.pharmacies(id) on delete cascade,
  model         text,
  os_version    text,
  app_version   text,
  fcm_token     text,
  last_sync_at  timestamptz,
  created_at    timestamptz not null default now(),
  updated_at    timestamptz not null default now()
);
create unique index if not exists uq_devices_uuid on public.devices(device_uuid);
create index if not exists idx_devices_pharmacy on public.devices(pharmacy_id);

create table if not exists public.sync_conflicts (
  id          uuid primary key default gen_random_uuid(),
  client_uuid uuid,
  device_uuid text,
  pharmacy_id uuid,
  op_type     text,
  payload     jsonb,
  error       text,
  is_resolved boolean not null default false,
  created_at  timestamptz not null default now()
);
create index if not exists idx_sync_conflicts_pharmacy on public.sync_conflicts(pharmacy_id, created_at desc);

-- -----------------------------------------------------------------------------
-- 15. Партиционирование: создание месячных партиций
-- -----------------------------------------------------------------------------
create or replace function public.ensure_monthly_partitions(p_behind int default 1, p_ahead int default 3)
returns void
language plpgsql
security definer
set search_path = public, pg_temp
as $$
declare
  v_tables text[] := array['sales','sale_items','stock_movements'];
  v_tbl    text;
  v_month  date;
  v_start  date;
  v_end    date;
begin
  v_start := (date_trunc('month', now() at time zone 'utc'))::date - make_interval(months => p_behind);
  v_end   := (date_trunc('month', now() at time zone 'utc'))::date + make_interval(months => p_ahead + 1);

  foreach v_tbl in array v_tables loop
    v_month := v_start;
    while v_month < v_end loop
      execute format(
        'create table if not exists public.%I partition of public.%I for values from (%L) to (%L)',
        v_tbl || '_' || to_char(v_month, 'YYYY_MM'),
        v_tbl,
        v_month,
        (v_month + interval '1 month')::date
      );
      v_month := (v_month + interval '1 month')::date;
    end loop;

    -- ловушка для записей с «уехавшими» часами устройства
    if not exists (
      select 1 from pg_class c
      where c.relname = v_tbl || '_default'
        and c.relnamespace = 'public'::regnamespace
    ) then
      execute format('create table public.%I partition of public.%I default', v_tbl || '_default', v_tbl);
    end if;
  end loop;
end $$;

-- создаём партиции на текущий момент
select public.ensure_monthly_partitions(6, 6);

-- планировщик: раз в сутки досоздавать партиции
do $$
begin
  if exists (select 1 from pg_extension where extname = 'pg_cron') then
    perform cron.schedule(
      'ensure_monthly_partitions',
      '15 1 * * *',
      $cron$select public.ensure_monthly_partitions(3, 6);$cron$
    );
  end if;
exception when others then
  raise notice 'pg_cron.schedule пропущен: %', sqlerrm;
end $$;

-- -----------------------------------------------------------------------------
-- 16. Пересчёт остатка из журнала движений + алерты дефицита
-- -----------------------------------------------------------------------------
create or replace function public.fn_recalc_inventory(p_pharmacy uuid, p_medicine uuid)
returns numeric
language plpgsql
security definer
set search_path = public, pg_temp
as $$
declare
  v_qty numeric(14,3);
  v_min numeric(14,3);
  v_exp date;
  v_allow_negative boolean;
begin
  select coalesce(sum(qty_delta), 0) into v_qty
  from public.stock_movements
  where pharmacy_id = p_pharmacy and medicine_id = p_medicine;

  select min(b.expiry_date) into v_exp
  from public.inventory_batches b
  where b.pharmacy_id = p_pharmacy and b.medicine_id = p_medicine and b.quantity > 0;

  insert into public.inventory as i (pharmacy_id, medicine_id, quantity, nearest_expiry, server_updated_at)
  values (p_pharmacy, p_medicine, v_qty, v_exp, clock_timestamp())
  on conflict (pharmacy_id, medicine_id) do update
    set quantity = excluded.quantity,
        nearest_expiry = coalesce(excluded.nearest_expiry, i.nearest_expiry),
        version = i.version + 1,
        updated_at = now(),
        server_updated_at = clock_timestamp()
  returning i.quantity, i.min_threshold, i.is_active into v_qty, v_min, v_allow_negative;

  -- -------- алерты дефицита --------
  if v_qty <= 0 then
    insert into public.low_stock_alerts(pharmacy_id, medicine_id, alert_type, quantity_at_alert, threshold)
    values (p_pharmacy, p_medicine, 'out_of_stock', v_qty, v_min)
    on conflict (pharmacy_id, medicine_id, alert_type) where is_resolved = false do nothing;

    update public.low_stock_alerts
       set is_resolved = true, resolved_at = now(), updated_at = now()
     where pharmacy_id = p_pharmacy and medicine_id = p_medicine
       and alert_type = 'low_stock' and is_resolved = false;
  elsif v_qty <= v_min then
    insert into public.low_stock_alerts(pharmacy_id, medicine_id, alert_type, quantity_at_alert, threshold)
    values (p_pharmacy, p_medicine, 'low_stock', v_qty, v_min)
    on conflict (pharmacy_id, medicine_id, alert_type) where is_resolved = false do nothing;
  else
    update public.low_stock_alerts
       set is_resolved = true, resolved_at = now(), updated_at = now()
     where pharmacy_id = p_pharmacy and medicine_id = p_medicine
       and alert_type in ('low_stock','out_of_stock') and is_resolved = false;
  end if;

  -- -------- продажа в минус: пометить чек на разбор --------
  if v_qty < 0 then
    insert into public.low_stock_alerts(pharmacy_id, medicine_id, alert_type, quantity_at_alert, threshold)
    values (p_pharmacy, p_medicine, 'negative_stock', v_qty, v_min)
    on conflict (pharmacy_id, medicine_id, alert_type) where is_resolved = false do nothing;
  end if;

  return v_qty;
end $$;

-- Триггер на журнал движений: пересчёт остатка по затронутой позиции
create or replace function public.fn_after_stock_movement()
returns trigger
language plpgsql
security definer
set search_path = public, pg_temp
as $$
begin
  -- остаток товара
  perform public.fn_recalc_inventory(new.pharmacy_id, new.medicine_id);

  -- остаток партии
  if new.batch_id is not null then
    update public.inventory_batches b
       set quantity = greatest(0, b.quantity + new.qty_delta),
           updated_at = now(),
           server_updated_at = clock_timestamp()
     where b.id = new.batch_id;
  end if;

  return null;
end $$;

drop trigger if exists trg_after_stock_movement on public.stock_movements;
create trigger trg_after_stock_movement
  after insert on public.stock_movements
  for each row execute function public.fn_after_stock_movement();

-- -----------------------------------------------------------------------------
-- 17. Прочие триггеры
-- -----------------------------------------------------------------------------
-- medicines: нормализованное имя
-- search_name = склейка всех языковых вариантов → поиск работает и по-таджикски, и по-русски
create or replace function public.fn_medicines_normalize()
returns trigger
language plpgsql
as $$
begin
  new.search_name := public.fn_normalize_search(
    concat_ws(' ',
      new.name_tg, new.name_ru, new.name_en,
      new.active_ingredient_tg, new.active_ingredient_ru,
      new.dosage, new.dosage_form_tg, new.dosage_form_ru,
      new.manufacturer
    )
  );
  return new;
end $$;

drop trigger if exists trg_medicines_normalize on public.medicines;
create trigger trg_medicines_normalize
  before insert or update of
    name_tg, name_ru, name_en, active_ingredient_tg, active_ingredient_ru,
    dosage, dosage_form_tg, dosage_form_ru, manufacturer
  on public.medicines
  for each row execute function public.fn_medicines_normalize();

-- updated_at + server_updated_at на всех sync-таблицах
do $$
declare
  t text;
  v_sync_tables text[] := array[
    'pharmacies','staff_profiles','analog_groups','medicines','suppliers',
    'inventory','inventory_batches','shifts','purchase_orders','devices'
  ];
begin
  foreach t in array v_sync_tables loop
    execute format('drop trigger if exists trg_sync_%1$s on public.%1$s', t);
    execute format(
      'create trigger trg_sync_%1$s before update on public.%1$s
       for each row execute function public.fn_touch_server_updated_at()', t);
  end loop;

  foreach t in array array['organizations','low_stock_alerts'] loop
    execute format('drop trigger if exists trg_touch_%1$s on public.%1$s', t);
    execute format(
      'create trigger trg_touch_%1$s before update on public.%1$s
       for each row execute function public.fn_set_updated_at()', t);
  end loop;
end $$;

-- история изменения розничной цены
-- SECURITY DEFINER: триггер пишет историю цен в обход RLS
-- (у приложения нет INSERT-политики на price_history — и не должно быть)
create or replace function public.fn_track_price_change()
returns trigger
language plpgsql
security definer
set search_path = public, pg_temp
as $$
begin
  if new.retail_price is distinct from old.retail_price then
    insert into public.price_history(pharmacy_id, medicine_id, field, old_price, new_price)
    values (new.pharmacy_id, new.medicine_id, 'retail_price', old.retail_price, new.retail_price);
  end if;
  if new.purchase_price is distinct from old.purchase_price then
    insert into public.price_history(pharmacy_id, medicine_id, field, old_price, new_price)
    values (new.pharmacy_id, new.medicine_id, 'purchase_price', old.purchase_price, new.purchase_price);
  end if;
  return null;
end $$;

drop trigger if exists trg_track_price on public.inventory;
create trigger trg_track_price
  after update of retail_price, purchase_price on public.inventory
  for each row execute function public.fn_track_price_change();

-- -----------------------------------------------------------------------------
-- 18. Гранты (RLS всё равно ограничит доступ, политики — в 0002_rls.sql)
-- -----------------------------------------------------------------------------
grant usage on schema public to anon, authenticated, service_role;
grant select, insert, update, delete on all tables in schema public to authenticated;
grant all on all tables in schema public to service_role;
grant all on all sequences in schema public to service_role;
grant execute on all functions in schema public to authenticated, service_role;

-- служебные таблицы: только сервер
revoke all on public.processed_operations from authenticated, anon;
revoke all on public.sync_conflicts       from authenticated, anon;
revoke all on public.audit_log            from authenticated, anon;

comment on table public.inventory is
  'Остатки. quantity — агрегат из stock_movements, обновляется триггером. Клиент пишет только движения.';
comment on table public.stock_movements is
  'Append-only журнал движений товара. Источник истины по остаткам, партиционирован по occurred_at.';
comment on table public.processed_operations is
  'Идемпотентность: реестр client_uuid, уже применённых сервером. Защита от дублей при ретраях.';


-- =====================================================================
--  ДОРУХОНА — ЧАСТЬ 2 из 5 — права доступа (RLS): кто что видит
--  файл-источник: supabase/migrations/0002_rls.sql
-- =====================================================================
-- =============================================================================
--  Дорухона / Dorukhona  ·  Миграция 0002: RLS, права доступа, JWT-claims
--
--  Идея: pharmacy_id / org_id / роль сотрудника кладутся В САМ JWT при выдаче
--  токена (Custom Access Token Hook). Тогда политики не делают подзапрос к
--  staff_profiles на каждую строку — это критично при 100k+ пользователей.
--  ---------------------------------------------------------------------------
--  ВАЖНО: после применения миграции включи в дашборде Supabase:
--    Authentication → Hooks → Custom Access Token → public.custom_access_token_hook
-- =============================================================================

-- -----------------------------------------------------------------------------
-- 1. Чтение claims из JWT
-- -----------------------------------------------------------------------------
create or replace function public.jwt_meta()
returns jsonb
language sql
stable
as $$
  select coalesce(auth.jwt() -> 'app_meta', '{}'::jsonb)
$$;

create or replace function public.my_staff_id() returns uuid
language sql stable as $$ select nullif(public.jwt_meta() ->> 'staff_id', '')::uuid $$;

create or replace function public.my_pharmacy_id() returns uuid
language sql stable as $$ select nullif(public.jwt_meta() ->> 'pharmacy_id', '')::uuid $$;

create or replace function public.my_org_id() returns uuid
language sql stable as $$ select nullif(public.jwt_meta() ->> 'org_id', '')::uuid $$;

create or replace function public.my_role() returns text
language sql stable as $$ select coalesce(public.jwt_meta() ->> 'org_role', '') $$;

create or replace function public.is_director() returns boolean
language sql stable as $$ select public.my_role() = 'director' $$;

-- Заведующий и выше: может менять склад
create or replace function public.is_manager_up() returns boolean
language sql stable as $$
  select public.my_role() in ('director','manager','pharmacist')
$$;

-- -----------------------------------------------------------------------------
-- 2. Проверки доступа к конкретной аптеке
--    SECURITY DEFINER: функция читает pharmacies в обход RLS, чтобы не было рекурсии.
-- -----------------------------------------------------------------------------
create or replace function public.can_read_pharmacy(p_pharmacy uuid)
returns boolean
language sql
stable
security definer
set search_path = public, pg_temp
as $$
  select case
    when p_pharmacy is null then false
    when p_pharmacy = public.my_pharmacy_id() then true
    when public.is_director() and exists (
      select 1 from public.pharmacies p
      where p.id = p_pharmacy and p.org_id = public.my_org_id()
    ) then true
    else false
  end
$$;

create or replace function public.can_write_stock(p_pharmacy uuid)
returns boolean
language sql
stable
security definer
set search_path = public, pg_temp
as $$
  select case
    when p_pharmacy is null then false
    when p_pharmacy = public.my_pharmacy_id() then public.is_manager_up()
    when public.is_director() and exists (
      select 1 from public.pharmacies p
      where p.id = p_pharmacy and p.org_id = public.my_org_id()
    ) then true
    else false
  end
$$;

-- -----------------------------------------------------------------------------
-- 3. Custom Access Token Hook — обогащение JWT
-- -----------------------------------------------------------------------------
create or replace function public.custom_access_token_hook(event jsonb)
returns jsonb
language plpgsql
stable
security definer
set search_path = public, pg_temp
as $$
declare
  v_claims jsonb := coalesce(event -> 'claims', '{}'::jsonb);
  v_user   uuid  := nullif(event ->> 'user_id', '')::uuid;
  v_staff  record;
begin
  select s.id, s.pharmacy_id, s.org_id, s.role
    into v_staff
  from public.staff_profiles s
  where s.user_id = v_user
    and s.is_active
    and s.deleted_at is null
  limit 1;

  if v_staff.id is null then
    -- профиля ещё нет: пользователь без прав, любой запрос к данным вернёт 0 строк
    v_claims := jsonb_set(v_claims, '{app_meta}', '{}'::jsonb, true);
  else
    v_claims := jsonb_set(v_claims, '{app_meta}', jsonb_build_object(
      'staff_id',    v_staff.id,
      'pharmacy_id', v_staff.pharmacy_id,
      'org_id',      v_staff.org_id,
      'org_role',    v_staff.role
    ), true);
  end if;

  return jsonb_set(event, '{claims}', v_claims, true);
end $$;

do $$
begin
  if exists (select 1 from pg_roles where rolname = 'supabase_auth_admin') then
    grant usage on schema public to supabase_auth_admin;
    grant execute on function public.custom_access_token_hook(jsonb) to supabase_auth_admin;
    grant select on public.staff_profiles to supabase_auth_admin;
    revoke execute on function public.custom_access_token_hook(jsonb) from authenticated, anon;
  end if;
exception when others then
  raise notice 'grant для supabase_auth_admin пропущен: %', sqlerrm;
end $$;

-- -----------------------------------------------------------------------------
-- 4. Включаем RLS на всех таблицах (по умолчанию — запрещено всё)
-- -----------------------------------------------------------------------------
do $$
declare t text;
begin
  foreach t in array array[
    'organizations','pharmacies','staff_profiles','analog_groups','medicines',
    'suppliers','inventory','inventory_batches','shifts','sales','sale_items',
    'sale_returns','sale_return_items','stock_movements','low_stock_alerts',
    'purchase_orders','purchase_order_items','price_history','devices',
    'audit_log','processed_operations','sync_conflicts'
  ] loop
    execute format('alter table public.%I enable row level security', t);
  end loop;
end $$;

-- -----------------------------------------------------------------------------
-- 5. Политики
-- -----------------------------------------------------------------------------

-- ---- organizations ----
drop policy if exists org_select on public.organizations;
create policy org_select on public.organizations
  for select to authenticated
  using (id = public.my_org_id());

drop policy if exists org_update on public.organizations;
create policy org_update on public.organizations
  for update to authenticated
  using (id = public.my_org_id() and public.is_director())
  with check (id = public.my_org_id() and public.is_director());

-- ---- pharmacies ----
drop policy if exists pharmacies_select on public.pharmacies;
create policy pharmacies_select on public.pharmacies
  for select to authenticated
  using (public.can_read_pharmacy(id));

drop policy if exists pharmacies_write on public.pharmacies;
create policy pharmacies_write on public.pharmacies
  for all to authenticated
  using (public.is_director() and org_id = public.my_org_id())
  with check (public.is_director() and org_id = public.my_org_id());

-- ---- staff_profiles ----
-- сотрудник видит себя; директор — всех в организации; заведующий — свою аптеку
drop policy if exists staff_select on public.staff_profiles;
create policy staff_select on public.staff_profiles
  for select to authenticated
  using (
    user_id = auth.uid()
    or (public.is_director() and org_id = public.my_org_id())
    or (public.is_manager_up() and pharmacy_id = public.my_pharmacy_id())
  );

-- создавать/менять/увольнять сотрудников может только директор
drop policy if exists staff_insert on public.staff_profiles;
create policy staff_insert on public.staff_profiles
  for insert to authenticated
  with check (public.is_director() and org_id = public.my_org_id());

drop policy if exists staff_update on public.staff_profiles;
create policy staff_update on public.staff_profiles
  for update to authenticated
  using (public.is_director() and org_id = public.my_org_id())
  with check (public.is_director() and org_id = public.my_org_id());

drop policy if exists staff_delete on public.staff_profiles;
create policy staff_delete on public.staff_profiles
  for delete to authenticated
  using (public.is_director() and org_id = public.my_org_id() and user_id <> auth.uid());

-- ---- analog_groups (общий справочник, только чтение) ----
drop policy if exists analog_groups_select on public.analog_groups;
create policy analog_groups_select on public.analog_groups
  for select to authenticated using (true);

-- ---- medicines ----
drop policy if exists medicines_select on public.medicines;
create policy medicines_select on public.medicines
  for select to authenticated
  using (org_id is null or org_id = public.my_org_id());

-- глобальный каталог (org_id is null) правит только сервер
drop policy if exists medicines_insert on public.medicines;
create policy medicines_insert on public.medicines
  for insert to authenticated
  with check (public.is_director() and org_id = public.my_org_id());

drop policy if exists medicines_update on public.medicines;
create policy medicines_update on public.medicines
  for update to authenticated
  using (public.is_director() and org_id = public.my_org_id())
  with check (public.is_director() and org_id = public.my_org_id());

-- ---- suppliers ----
drop policy if exists suppliers_select on public.suppliers;
create policy suppliers_select on public.suppliers
  for select to authenticated using (org_id = public.my_org_id());

drop policy if exists suppliers_write on public.suppliers;
create policy suppliers_write on public.suppliers
  for all to authenticated
  using (org_id = public.my_org_id() and public.is_manager_up())
  with check (org_id = public.my_org_id() and public.is_manager_up());

-- ---- inventory ----
drop policy if exists inventory_select on public.inventory;
create policy inventory_select on public.inventory
  for select to authenticated using (public.can_read_pharmacy(pharmacy_id));

drop policy if exists inventory_insert on public.inventory;
create policy inventory_insert on public.inventory
  for insert to authenticated with check (public.can_write_stock(pharmacy_id));

drop policy if exists inventory_update on public.inventory;
create policy inventory_update on public.inventory
  for update to authenticated
  using (public.can_write_stock(pharmacy_id))
  with check (public.can_write_stock(pharmacy_id));

-- ---- inventory_batches ----
drop policy if exists batches_select on public.inventory_batches;
create policy batches_select on public.inventory_batches
  for select to authenticated using (public.can_read_pharmacy(pharmacy_id));

drop policy if exists batches_write on public.inventory_batches;
create policy batches_write on public.inventory_batches
  for all to authenticated
  using (public.can_write_stock(pharmacy_id))
  with check (public.can_write_stock(pharmacy_id));

-- ---- shifts ----
drop policy if exists shifts_select on public.shifts;
create policy shifts_select on public.shifts
  for select to authenticated using (public.can_read_pharmacy(pharmacy_id));

drop policy if exists shifts_insert on public.shifts;
create policy shifts_insert on public.shifts
  for insert to authenticated
  with check (public.can_read_pharmacy(pharmacy_id) and cashier_id = public.my_staff_id());

drop policy if exists shifts_update on public.shifts;
create policy shifts_update on public.shifts
  for update to authenticated
  using (cashier_id = public.my_staff_id() or public.can_write_stock(pharmacy_id))
  with check (cashier_id = public.my_staff_id() or public.can_write_stock(pharmacy_id));

-- ---- sales ----
-- кассир видит чеки своей аптеки, директор — всей сети
drop policy if exists sales_select on public.sales;
create policy sales_select on public.sales
  for select to authenticated using (public.can_read_pharmacy(pharmacy_id));

drop policy if exists sales_insert on public.sales;
create policy sales_insert on public.sales
  for insert to authenticated
  with check (public.can_read_pharmacy(pharmacy_id) and cashier_id = public.my_staff_id());

-- подтвердить/отклонить чек «на разбор» может заведующий
drop policy if exists sales_update on public.sales;
create policy sales_update on public.sales
  for update to authenticated
  using (public.can_write_stock(pharmacy_id))
  with check (public.can_write_stock(pharmacy_id));
-- DELETE политики нет: удаление чеков запрещено всем (только service_role)

-- ---- sale_items ----
drop policy if exists sale_items_select on public.sale_items;
create policy sale_items_select on public.sale_items
  for select to authenticated using (public.can_read_pharmacy(pharmacy_id));

drop policy if exists sale_items_insert on public.sale_items;
create policy sale_items_insert on public.sale_items
  for insert to authenticated
  with check (
    public.can_read_pharmacy(pharmacy_id)
    and exists (
      select 1 from public.sales s
      where s.id = sale_items.sale_id and s.cashier_id = public.my_staff_id()
    )
  );

-- ---- возвраты ----
drop policy if exists returns_select on public.sale_returns;
create policy returns_select on public.sale_returns
  for select to authenticated using (public.can_read_pharmacy(pharmacy_id));

drop policy if exists returns_insert on public.sale_returns;
create policy returns_insert on public.sale_returns
  for insert to authenticated
  with check (public.can_read_pharmacy(pharmacy_id) and cashier_id = public.my_staff_id());

drop policy if exists returns_update on public.sale_returns;
create policy returns_update on public.sale_returns
  for update to authenticated
  using (public.can_write_stock(pharmacy_id))
  with check (public.can_write_stock(pharmacy_id));

drop policy if exists return_items_select on public.sale_return_items;
create policy return_items_select on public.sale_return_items
  for select to authenticated using (public.can_read_pharmacy(pharmacy_id));

drop policy if exists return_items_insert on public.sale_return_items;
create policy return_items_insert on public.sale_return_items
  for insert to authenticated
  with check (public.can_read_pharmacy(pharmacy_id));

-- ---- stock_movements: только чтение. Пишет исключительно сервер (service_role) ----
drop policy if exists movements_select on public.stock_movements;
create policy movements_select on public.stock_movements
  for select to authenticated using (public.can_read_pharmacy(pharmacy_id));

-- ---- low_stock_alerts ----
drop policy if exists alerts_select on public.low_stock_alerts;
create policy alerts_select on public.low_stock_alerts
  for select to authenticated using (public.can_read_pharmacy(pharmacy_id));

drop policy if exists alerts_update on public.low_stock_alerts;
create policy alerts_update on public.low_stock_alerts
  for update to authenticated
  using (public.can_write_stock(pharmacy_id))
  with check (public.can_write_stock(pharmacy_id));

-- ---- закупки ----
drop policy if exists po_select on public.purchase_orders;
create policy po_select on public.purchase_orders
  for select to authenticated using (public.can_read_pharmacy(pharmacy_id));

drop policy if exists po_write on public.purchase_orders;
create policy po_write on public.purchase_orders
  for all to authenticated
  using (public.can_write_stock(pharmacy_id))
  with check (public.can_write_stock(pharmacy_id));

drop policy if exists poi_select on public.purchase_order_items;
create policy poi_select on public.purchase_order_items
  for select to authenticated
  using (exists (
    select 1 from public.purchase_orders po
    where po.id = purchase_order_items.order_id and public.can_read_pharmacy(po.pharmacy_id)
  ));

drop policy if exists poi_write on public.purchase_order_items;
create policy poi_write on public.purchase_order_items
  for all to authenticated
  using (exists (
    select 1 from public.purchase_orders po
    where po.id = purchase_order_items.order_id and public.can_write_stock(po.pharmacy_id)
  ))
  with check (exists (
    select 1 from public.purchase_orders po
    where po.id = purchase_order_items.order_id and public.can_write_stock(po.pharmacy_id)
  ));

-- ---- price_history: только заведующий и директор ----
drop policy if exists price_history_select on public.price_history;
create policy price_history_select on public.price_history
  for select to authenticated using (public.can_write_stock(pharmacy_id));

-- ---- devices ----
drop policy if exists devices_select on public.devices;
create policy devices_select on public.devices
  for select to authenticated
  using (staff_id = public.my_staff_id() or public.can_write_stock(pharmacy_id));

drop policy if exists devices_insert on public.devices;
create policy devices_insert on public.devices
  for insert to authenticated
  with check (staff_id = public.my_staff_id() or public.can_read_pharmacy(pharmacy_id));

drop policy if exists devices_update on public.devices;
create policy devices_update on public.devices
  for update to authenticated
  using (staff_id = public.my_staff_id() or public.can_write_stock(pharmacy_id))
  with check (staff_id = public.my_staff_id() or public.can_write_stock(pharmacy_id));

-- audit_log / processed_operations / sync_conflicts: политик нет + привилегии отозваны
-- → доступ только у service_role.

-- -----------------------------------------------------------------------------
-- 6. Защита от прямой правки остатка клиентом
--    Даже если заведующий имеет право UPDATE на inventory, менять quantity
--    напрямую нельзя — только через движения (иначе сломается вся модель).
-- -----------------------------------------------------------------------------
create or replace function public.fn_guard_inventory_quantity()
returns trigger
language plpgsql
as $$
begin
  if current_user in ('authenticated', 'anon') then
    if new.quantity is distinct from old.quantity then
      raise exception
        'quantity нельзя менять напрямую — используйте stock_movements (движение товара)'
        using errcode = '42501';
    end if;
    if new.reserved_quantity is distinct from old.reserved_quantity then
      -- резерв меняется только вместе с корзиной кассира — разрешаем только менеджерам
      if not public.is_manager_up() then
        raise exception 'reserved_quantity может менять только заведующий/директор'
          using errcode = '42501';
      end if;
    end if;
  end if;
  return new;
end $$;

drop trigger if exists trg_guard_inventory_quantity on public.inventory;
create trigger trg_guard_inventory_quantity
  before update on public.inventory
  for each row execute function public.fn_guard_inventory_quantity();

-- -----------------------------------------------------------------------------
-- 7. Аудит изменений цен и остатков
-- -----------------------------------------------------------------------------
create or replace function public.fn_audit_changes()
returns trigger
language plpgsql
security definer
set search_path = public, pg_temp
as $$
begin
  insert into public.audit_log(org_id, pharmacy_id, staff_id, table_name, record_id, action, old_data, new_data)
  values (
    public.my_org_id(),
    case when tg_table_name in ('inventory','inventory_batches','shifts','sales','sale_returns','low_stock_alerts','purchase_orders','price_history')
         then (row_to_json(new) ->> 'pharmacy_id')::uuid else null end,
    public.my_staff_id(),
    tg_table_name,
    coalesce((row_to_json(new) ->> 'id'), ''),
    tg_op,
    case when tg_op = 'INSERT' then null else row_to_json(old)::jsonb end,
    case when tg_op = 'DELETE' then null else row_to_json(new)::jsonb end
  );
  return null;
end $$;

drop trigger if exists trg_audit_inventory on public.inventory;
create trigger trg_audit_inventory
  after update or delete on public.inventory
  for each row execute function public.fn_audit_changes();

drop trigger if exists trg_audit_staff on public.staff_profiles;
create trigger trg_audit_staff
  after insert or update or delete on public.staff_profiles
  for each row execute function public.fn_audit_changes();

-- -----------------------------------------------------------------------------
-- 8. Права на выполнение функций
-- -----------------------------------------------------------------------------
grant execute on function
  public.jwt_meta(), public.my_staff_id(), public.my_pharmacy_id(), public.my_org_id(),
  public.my_role(), public.is_director(), public.is_manager_up(),
  public.can_read_pharmacy(uuid), public.can_write_stock(uuid)
to authenticated;


-- =====================================================================
--  ДОРУХОНА — ЧАСТЬ 3 из 5 — версии каталога, словарь терминов
--  файл-источник: supabase/migrations/0003_catalog_pipeline.sql
-- =====================================================================
-- =============================================================================
--  Дорухона / Dorukhona — Миграция 0003
--  Автоматическое еженедельное обновление каталога лекарств
--  + двуязычные медицинские термины (_tg / _ru)
--
--  Схема работы:
--    1) GitHub Actions (cron, раз в неделю) запускает tools/catalog/pipeline.py
--    2) скрипт забирает данные из открытых источников (реестры/справочники)
--    3) нормализует в двуязычный канонический вид и заливает в medicines/analog_groups
--    4) собирает снапшот каталога (catalog.db.gz) + дельту от прошлой версии
--    5) кладёт файлы в Cloudflare R2 и регистрирует версию в catalog_versions
--    6) Android при первом входе качает снапшот, далее — только дельты
-- =============================================================================

-- -----------------------------------------------------------------------------
-- 1. Источники данных
-- -----------------------------------------------------------------------------
create table if not exists public.catalog_sources (
  id            uuid primary key default gen_random_uuid(),
  code          text not null unique,       -- 'tj_moh', 'who_atc', 'rxnorm', 'openfda'
  name          text not null,              -- 'Феҳристи давлатии дорувории ҶТ'
  url           text,
  license       text,                       -- правовой статус и условия использования
  kind          text not null default 'api' check (kind in ('api','csv','xlsx','manual','mirror')),
  -- приоритет при слиянии: меньшее число = выше приоритет
  priority      int not null default 100,
  is_active     boolean not null default true,
  last_run_at   timestamptz,
  last_status   text,
  notes         text,
  created_at    timestamptz not null default now(),
  updated_at    timestamptz not null default now()
);

comment on table public.catalog_sources is
  'Открытые источники каталога. priority определяет, чьи данные побеждают при слиянии.';

-- -----------------------------------------------------------------------------
-- 2. Версии каталога (то, что скачивает телефон)
-- -----------------------------------------------------------------------------
create table if not exists public.catalog_versions (
  id                uuid primary key default gen_random_uuid(),
  version           text not null unique,          -- '2026.46' (год.неделя)
  built_at          timestamptz not null default now(),
  medicines_count   int not null default 0,
  analog_groups_count int not null default 0,
  -- снапшот: полная база каталога, сжатая
  snapshot_key      text,                          -- R2-ключ 'catalog/v2026.46/catalog.db.gz'
  snapshot_bytes    bigint,
  checksum_sha256   text,
  -- дельта от предыдущей версии
  delta_from_version text,
  delta_key         text,                          -- 'catalog/v2026.46/delta-2026.45.jsonl.gz'
  delta_bytes       bigint,
  delta_checksum    text,
  is_published      boolean not null default false,
  notes             text,
  created_at        timestamptz not null default now()
);
create index if not exists idx_catalog_versions_published
  on public.catalog_versions(is_published, built_at desc);

-- -----------------------------------------------------------------------------
-- 3. Журнал запусков импорта (для отладки и «когда обновился каталог»)
-- -----------------------------------------------------------------------------
create table if not exists public.catalog_import_runs (
  id            uuid primary key default gen_random_uuid(),
  source_id     uuid references public.catalog_sources(id) on delete set null,
  version_id    uuid references public.catalog_versions(id) on delete set null,
  started_at    timestamptz not null default now(),
  finished_at   timestamptz,
  status        text not null default 'running'
                check (status in ('running','success','partial','failed')),
  items_seen    int not null default 0,
  items_new     int not null default 0,
  items_updated int not null default 0,
  items_skipped int not null default 0,
  items_failed  int not null default 0,
  error         text,
  log           jsonb
);
create index if not exists idx_import_runs_time on public.catalog_import_runs(started_at desc);

-- -----------------------------------------------------------------------------
-- 4. Двуязычный словарь медицинских терминов
--    Используется и скриптом импорта, и приложением (перевод форм выпуска,
--    единиц измерения, инструкций). Машинный перевод в аптеке недопустим —
--    только проверенные человеком термины.
-- -----------------------------------------------------------------------------
create table if not exists public.translation_terms (
  id            uuid primary key default gen_random_uuid(),
  domain        text not null default 'general',   -- 'dosage_form' | 'unit' | 'ingredient' | 'ui'
  term_ru       text,
  term_tg       text not null,
  term_en       text,
  is_verified   boolean not null default false,    -- проверено фармацевтом
  verified_by   uuid references public.staff_profiles(id) on delete set null,
  source        text,
  created_at    timestamptz not null default now(),
  updated_at    timestamptz not null default now(),
  server_updated_at timestamptz not null default clock_timestamp()
);
create unique index if not exists uq_translation_ru on public.translation_terms(domain, lower(term_ru))
  where term_ru is not null;
create index if not exists idx_translation_tg on public.translation_terms(domain, lower(term_tg));
create index if not exists idx_translation_sync on public.translation_terms(server_updated_at, id);

-- -----------------------------------------------------------------------------
-- 5. Поля реестра в medicines
-- -----------------------------------------------------------------------------
alter table public.medicines
  add column if not exists registry_number   text,        -- регистрационный номер в реестре
  add column if not exists registry_source_id uuid references public.catalog_sources(id) on delete set null,
  add column if not exists registry_country  char(2),     -- 'TJ', 'RU', ...
  add column if not exists is_verified       boolean not null default false,
  add column if not exists last_seen_in_registry_at timestamptz,
  -- стабильный ключ слияния из источников (registry_number + manufacturer + dosage)
  add column if not exists external_key      text;

-- именно CONSTRAINT (а не частичный индекс): его понимают и ON CONFLICT в SQL,
-- и PostgREST-параметр on_conflict=external_key при публикации из пайплайна
alter table public.medicines drop constraint if exists uq_med_external_key;
alter table public.medicines
  add constraint uq_med_external_key unique (external_key);
create index if not exists idx_med_registry_number
  on public.medicines(registry_number) where registry_number is not null;
-- какие позиции давно не встречались в реестре → кандидаты на снятие с продажи
create index if not exists idx_med_stale
  on public.medicines(last_seen_in_registry_at)
  where deleted_at is null and is_verified;

-- какая версия каталога загружена на устройстве (для дельт)
alter table public.devices
  add column if not exists catalog_version text,
  add column if not exists last_delta_at timestamptz;

-- -----------------------------------------------------------------------------
-- 6. Служебные данные источников: только чтение для приложения
-- -----------------------------------------------------------------------------
alter table public.catalog_sources     enable row level security;
alter table public.catalog_versions    enable row level security;
alter table public.catalog_import_runs enable row level security;
alter table public.translation_terms   enable row level security;

drop policy if exists catalog_sources_select on public.catalog_sources;
create policy catalog_sources_select on public.catalog_sources
  for select to authenticated using (is_active);

drop policy if exists catalog_versions_select on public.catalog_versions;
create policy catalog_versions_select on public.catalog_versions
  for select to authenticated using (is_published);

drop policy if exists translation_terms_select on public.translation_terms;
create policy translation_terms_select on public.translation_terms
  for select to authenticated using (true);

-- catalog_import_runs: политик нет → только service_role

grant select on public.catalog_sources, public.catalog_versions, public.translation_terms
  to authenticated;
revoke all on public.catalog_import_runs from authenticated, anon;

-- -----------------------------------------------------------------------------
-- 7. Манифест каталога: один вызов → «что качать телефону»
--    Приложение знает свою версию и получает ровно одну дельту (или снапшот).
-- -----------------------------------------------------------------------------
create or replace function public.fn_catalog_manifest()
returns jsonb
language sql
stable
security definer
set search_path = public, pg_temp
as $$
  with latest as (
    select * from public.catalog_versions
    where is_published order by built_at desc limit 1
  ),
  prev as (
    select v.* from public.catalog_versions v, latest l
    where v.version = l.delta_from_version
  )
  select jsonb_build_object(
    'version',         (select version from latest),
    'built_at',        (select built_at from latest),
    'medicines_count', (select medicines_count from latest),
    'snapshot', jsonb_build_object(
      'key',      (select snapshot_key from latest),
      'bytes',    (select snapshot_bytes from latest),
      'sha256',   (select checksum_sha256 from latest)
    ),
    'delta', jsonb_build_object(
      'from_version', (select delta_from_version from latest),
      'key',          (select delta_key from latest),
      'bytes',        (select delta_bytes from latest),
      'sha256',       (select delta_checksum from latest)
    ),
    'previous_version', (select version from prev)
  )
$$;

grant execute on function public.fn_catalog_manifest() to authenticated, service_role;

-- -----------------------------------------------------------------------------
-- 8. Регламентные источники (заполняется при первом деплое)
-- -----------------------------------------------------------------------------
insert into public.catalog_sources (code, name, url, license, kind, priority, notes)
values
  ('tj_moh',  'Феҳристи давлатии дорувории Ҷумҳурии Тоҷикистон',
   'https://moh.tj', 'Официальный государственный реестр', 'manual', 10,
   'Основной источник. Загружается файлом (xlsx/csv) из Минздрава РТ; API отсутствует.'),
  ('who_atc', 'WHO ATC/DDD Index',
   'https://atcddd.fhi.no/atc_ddd_index/', 'Открытые данные ВОЗ (с указанием источника)', 'csv', 20,
   'Коды АТХ и группировка аналогов по фармакологическим группам.'),
  ('rxnorm',  'NLM RxNorm / RxNav',
   'https://lhncbc.nlm.nih.gov/RxNav/', 'Public Domain (US NLM)', 'api', 30,
   'МНН (действующее вещество), связи «вещество → препараты».'),
  ('openfda', 'openFDA Drug Label',
   'https://open.fda.gov/apis/drug/', 'Public Domain (US FDA)', 'api', 40,
   'Описания, показания, дозировки. Только как черновик для перевода — требует проверки фармацевтом.')
on conflict (code) do nothing;

-- -----------------------------------------------------------------------------
-- 9. Стартовый двуязычный словарь (расширяется через PR в репозиторий)
-- -----------------------------------------------------------------------------
insert into public.translation_terms (domain, term_ru, term_tg, is_verified, source) values
  ('dosage_form', 'таблетки',        'ҳабҳо',              true, 'manual'),
  ('dosage_form', 'капсулы',         'капсулаҳо',          true, 'manual'),
  ('dosage_form', 'сироп',           'шарбат',             true, 'manual'),
  ('dosage_form', 'капли',           'қатраҳо',            true, 'manual'),
  ('dosage_form', 'мазь',            'малҳам',             true, 'manual'),
  ('dosage_form', 'раствор',         'маҳлул',             true, 'manual'),
  ('dosage_form', 'порошок',         'хока',               true, 'manual'),
  ('dosage_form', 'суспензия',       'таълиқ',             true, 'manual'),
  ('dosage_form', 'свечи',           'шамъҳо',             true, 'manual'),
  ('dosage_form', 'спрей',           'пошишак',            true, 'manual'),
  ('unit',        'шт',              'дона',               true, 'manual'),
  ('unit',        'упаковка',        'баста',              true, 'manual'),
  ('unit',        'флакон',          'шиша',               true, 'manual'),
  ('unit',        'ампула',          'ампула',             true, 'manual'),
  ('unit',        'мг',              'мг',                 true, 'manual'),
  ('unit',        'мл',              'мл',                 true, 'manual'),
  ('ui',          'Касса',           'Хазина',             true, 'manual'),
  ('ui',          'Склад',           'Анбор',              true, 'manual'),
  ('ui',          'Товары',          'Доруҳо',             true, 'manual'),
  ('ui',          'Остаток',         'Боқимонда',          true, 'manual'),
  ('ui',          'Продажа',         'Фурӯш',              true, 'manual'),
  ('ui',          'Аналоги',         'Аналогҳо',           true, 'manual'),
  ('ui',          'Дефицит',         'Камӣ',               true, 'manual'),
  ('ui',          'Сотрудники',      'Кормандон',          true, 'manual'),
  ('ui',          'Отчёты',          'Ҳисоботҳо',          true, 'manual'),
  ('ui',          'Директор',        'Директор',           true, 'manual'),
  ('ui',          'Заведующий',      'Мудир',              true, 'manual'),
  ('ui',          'Фармацевт',       'Дорухонасоз',        true, 'manual'),
  ('ui',          'Смена',           'Баст',               true, 'manual'),
  ('ui',          'Срок годности',    'Мӯҳлати истифода',    true, 'manual')
on conflict do nothing;


-- =====================================================================
--  ДОРУХОНА — ЧАСТЬ 4 из 5 — стартовый каталог: 24 препарата, 16 групп аналогов
--  файл-источник: supabase/migrations/0004_seed_catalog.sql
-- =====================================================================
-- =============================================================================
--  Дорухона — Миграция 0004: стартовый (демо) каталог, двуязычный
--
--  Назначение:
--    1) чтобы приложение запускалось и было что показать до подключения реестра МЗ РТ;
--    2) чтобы тесты RLS работали на реальных данных;
--    3) как образец формата — пайплайн tools/catalog/pipeline.py даёт ровно
--       такие же id (см. fn_catalog_id и make_id в Python).
--
--  После подключения реестра этот каталог будет дополнен/перезаписан
--  еженедельным workflow'ом (upsert по external_key).
-- =============================================================================

-- -----------------------------------------------------------------------------
-- 1. Детерминированные идентификаторы (одинаковые в SQL и в Python-пайплайне)
--    id = md5(prefix || key)::uuid
-- -----------------------------------------------------------------------------
create or replace function public.fn_catalog_id(p_prefix text, p_key text)
returns uuid
language sql
immutable
as $$
  select md5(p_prefix || p_key)::uuid
$$;

comment on function public.fn_catalog_id(text, text) is
  'Стабильный id каталога: md5(prefix||key)::uuid. Тот же алгоритм в tools/catalog/pipeline.py.';

-- -----------------------------------------------------------------------------
-- 2. Фармакологические группы (по коду АТХ)
-- -----------------------------------------------------------------------------
with src(atc, name_tg, name_ru, name_en) as (values
  ('N02BE01', 'Парасетамол',              'Парацетамол',              'Paracetamol'),
  ('M01AE01', 'Ибупрофен',                'Ибупрофен',                'Ibuprofen'),
  ('J01CA04', 'Амокситсиллин',            'Амоксициллин',             'Amoxicillin'),
  ('J01FA10', 'Азитромитсин',             'Азитромицин',              'Azithromycin'),
  ('A02BC01', 'Омепразол',                'Омепразол',                'Omeprazole'),
  ('A03AD02', 'Дротаверин',               'Дротаверин',               'Drotaverine'),
  ('R06AX13', 'Лоратадин',                'Лоратадин',                'Loratadine'),
  ('R06AE07', 'Сетиризин',                'Цетиризин',                'Cetirizine'),
  ('A11GA01', 'Кислотаи аскорбинӣ',       'Аскорбиновая кислота',     'Ascorbic acid'),
  ('A10BA02', 'Метформин',                'Метформин',                'Metformin'),
  ('C08CA01', 'Амлодипин',                'Амлодипин',                'Amlodipine'),
  ('A07CA',   'Намакҳои реҳидратсия',     'Соли для регидратации',    'Oral rehydration salts'),
  ('B05XA03', 'Натрий хлорид',            'Натрия хлорид',            'Sodium chloride'),
  ('N02AA01', 'Морфин',                   'Морфин',                   'Morphine'),
  ('J01EE01', 'Котримоксазол',            'Ко-тримоксазол',           'Co-trimoxazole'),
  ('R05CB01', 'Атсетилсистеин',           'Ацетилцистеин',            'Acetylcysteine')
)
insert into public.analog_groups (id, name_tg, name_ru, name_en, atc_code)
select public.fn_catalog_id('group:atc:', s.atc), s.name_tg, s.name_ru, s.name_en, s.atc
from src s
on conflict (id) do update
  set name_tg = excluded.name_tg,
      name_ru = excluded.name_ru,
      name_en = excluded.name_en,
      updated_at = now();

-- -----------------------------------------------------------------------------
-- 3. Препараты (24 позиции; у популярных МНН — по 2–3 варианта, чтобы
--    работал сценарий «нет в наличии → есть аналоги»)
-- -----------------------------------------------------------------------------
with src(name_tg, name_ru, ing_tg, ing_ru, dosage, form_tg, form_ru,
         atc, mfr, country, barcode, reg, unit, rx) as (values
  -- Парацетамол: 3 позиции в одной группе
  ('Парасетамол 500 мг №20', 'Парацетамол 500 мг №20', 'Парасетамол', 'Парацетамол',
   '500 мг', 'ҳабҳо', 'таблетки', 'N02BE01', 'Фармстандарт', 'TJ', '4810001000013', 'TJ-0001-2024', 'дона', false),
  ('Парасетамол 250 мг №10', 'Парацетамол 250 мг №10', 'Парасетамол', 'Парацетамол',
   '250 мг', 'ҳабҳо', 'таблетки', 'N02BE01', 'Фармстандарт', 'TJ', '4810001000020', 'TJ-0002-2024', 'дона', false),
  ('Панадол 500 мг №12', 'Панадол 500 мг №12', 'Парасетамол', 'Парацетамол',
   '500 мг', 'ҳабҳо', 'таблетки', 'N02BE01', 'GSK', 'GB', '5000000000015', 'TJ-0003-2024', 'дона', false),
  ('Панадол шиддатнок 500 мг №16', 'Панадол Экстра 500 мг №16', 'Парасетамол', 'Парацетамол',
   '500 мг', 'ҳабҳо', 'таблетки', 'N02BE01', 'GSK', 'GB', '5000000000053', 'TJ-0004-2024', 'дона', false),
  -- Ибупрофен: 2 позиции
  ('Ибупрофен 400 мг №20', 'Ибупрофен 400 мг №20', 'Ибупрофен', 'Ибупрофен',
   '400 мг', 'ҳабҳо', 'таблетки', 'M01AE01', 'Нобел', 'KZ', '4810002000012', 'TJ-0010-2024', 'дона', false),
  ('Нурофен 200 мг №10', 'Нурофен 200 мг №10', 'Ибупрофен', 'Ибупрофен',
   '200 мг', 'капсулаҳо', 'капсулы', 'M01AE01', 'Reckitt', 'GB', '5000000000022', 'TJ-0011-2024', 'дона', false),
  -- Антибиотики
  ('Амокситсиллин 500 мг №20', 'Амоксициллин 500 мг №20', 'Амокситсиллин', 'Амоксициллин',
   '500 мг', 'капсулаҳо', 'капсулы', 'J01CA04', 'Синтез', 'RU', '4810003000019', 'TJ-0020-2024', 'дона', true),
  ('Азитромитсин 500 мг №3', 'Азитромицин 500 мг №3', 'Азитромитсин', 'Азитромицин',
   '500 мг', 'ҳабҳо', 'таблетки', 'J01FA10', 'Плива', 'HR', '4810004000016', 'TJ-0021-2024', 'дона', true),
  ('Котримоксазол 480 мг №20', 'Ко-тримоксазол 480 мг №20', 'Котримоксазол', 'Ко-тримоксазол',
   '480 мг', 'ҳабҳо', 'таблетки', 'J01EE01', 'Озон', 'RU', '4810013000018', 'TJ-0022-2024', 'дона', true),
  ('Атсетилсистеин 200 мг №20', 'Ацетилцистеин 200 мг №20', 'Атсетилсистеин', 'Ацетилцистеин',
   '200 мг', 'ҳабҳо', 'таблетки', 'R05CB01', 'Замбон', 'IT', '4810014000015', 'TJ-0023-2024', 'дона', false),
  -- ЖКТ
  ('Омепразол 20 мг №30', 'Омепразол 20 мг №30', 'Омепразол', 'Омепразол',
   '20 мг', 'капсулаҳо', 'капсулы', 'A02BC01', 'Озон', 'RU', '4810005000013', 'TJ-0030-2024', 'дона', false),
  ('Дротаверин 40 мг №20', 'Дротаверин 40 мг №20', 'Дротаверин', 'Дротаверин',
   '40 мг', 'ҳабҳо', 'таблетки', 'A03AD02', 'Озон', 'RU', '4810006000010', 'TJ-0040-2024', 'дона', false),
  ('Ношпа 40 мг №6', 'Но-шпа 40 мг №6', 'Дротаверин', 'Дротаверин',
   '40 мг', 'ҳабҳо', 'таблетки', 'A03AD02', 'Sanofi', 'FR', '5000000000039', 'TJ-0041-2024', 'дона', false),
  ('Спазмалгон 500 мг №20', 'Спазмалгон 500 мг №20', 'Дротаверин', 'Дротаверин',
   '500 мг', 'ҳабҳо', 'таблетки', 'A03AD02', 'Софарма', 'BG', '4810015000012', 'TJ-0042-2024', 'дона', false),
  -- Аллергия: 2 группы по 2 позиции
  ('Лоратадин 10 мг №10', 'Лоратадин 10 мг №10', 'Лоратадин', 'Лоратадин',
   '10 мг', 'ҳабҳо', 'таблетки', 'R06AX13', 'Озон', 'RU', '4810007000017', 'TJ-0050-2024', 'дона', false),
  ('Кларитин 10 мг №10', 'Кларитин 10 мг №10', 'Лоратадин', 'Лоратадин',
   '10 мг', 'ҳабҳо', 'таблетки', 'R06AX13', 'Bayer', 'DE', '5000000000060', 'TJ-0052-2024', 'дона', false),
  ('Сетиризин 10 мг №20', 'Цетиризин 10 мг №20', 'Сетиризин', 'Цетиризин',
   '10 мг', 'ҳабҳо', 'таблетки', 'R06AE07', 'Нобел', 'KZ', '4810008000014', 'TJ-0051-2024', 'дона', false),
  ('Зиртек 10 мг №7', 'Зиртек 10 мг №7', 'Сетиризин', 'Цетиризин',
   '10 мг', 'ҳабҳо', 'таблетки', 'R06AE07', 'UCB', 'BE', '5000000000077', 'TJ-0053-2024', 'дона', false),
  -- Витамины, диабет, давление
  ('Кислотаи аскорбинӣ 100 мг №50', 'Аскорбиновая кислота 100 мг №50', 'Кислотаи аскорбинӣ', 'Аскорбиновая кислота',
   '100 мг', 'ҳабҳо', 'таблетки', 'A11GA01', 'Марбиофарм', 'RU', '4810009000011', 'TJ-0060-2024', 'дона', false),
  ('Метформин 500 мг №60', 'Метформин 500 мг №60', 'Метформин', 'Метформин',
   '500 мг', 'ҳабҳо', 'таблетки', 'A10BA02', 'Озон', 'RU', '4810010000017', 'TJ-0070-2024', 'дона', true),
  ('Амлодипин 5 мг №30', 'Амлодипин 5 мг №30', 'Амлодипин', 'Амлодипин',
   '5 мг', 'ҳабҳо', 'таблетки', 'C08CA01', 'Озон', 'RU', '4810011000014', 'TJ-0080-2024', 'дона', true),
  -- Растворы и регидратация
  ('Шарбати Регидрон 200 мл', 'Регидрон сироп 200 мл', 'Регидрон', 'Регидрон',
   '200 мл', 'шарбат', 'сироп', 'A07CA', 'Орион', 'FI', '5000000000046', 'TJ-0090-2024', 'шиша', false),
  ('Маҳлули натрий хлорид 0,9% 5 мл', 'Натрия хлорид 0,9% 5 мл', 'Натрий хлорид', 'Натрия хлорид',
   '0,9%', 'маҳлул', 'раствор', 'B05XA03', 'Биофарм', 'TJ', '4810012000011', 'TJ-0100-2024', 'ампула', false),
  ('Маҳлули натрий хлорид 0,9% 250 мл', 'Натрия хлорид 0,9% 250 мл', 'Натрий хлорид', 'Натрия хлорид',
   '0,9%', 'маҳлул', 'раствор', 'B05XA03', 'Биофарм', 'TJ', '4810012000028', 'TJ-0101-2024', 'шиша', false)
),
calc as (
  select s.*,
         left(encode(digest(lower(s.reg), 'sha1'), 'hex'), 20) as ext
  from src s
)
insert into public.medicines (
  id, external_key, org_id,
  name_tg, name_ru,
  active_ingredient_tg, active_ingredient_ru,
  dosage, dosage_form_tg, dosage_form_ru,
  analog_group_id, manufacturer, country, barcode, registry_number,
  registry_country, unit, is_prescription, is_verified
)
select
  public.fn_catalog_id('med:', c.ext), c.ext, null,
  c.name_tg, c.name_ru,
  c.ing_tg, c.ing_ru,
  c.dosage, c.form_tg, c.form_ru,
  public.fn_catalog_id('group:atc:', c.atc), c.mfr, c.country, c.barcode, c.reg,
  'TJ', c.unit, c.rx, true
from calc c
on conflict on constraint uq_med_external_key do update
  set name_tg = excluded.name_tg,
      name_ru = excluded.name_ru,
      active_ingredient_tg = excluded.active_ingredient_tg,
      active_ingredient_ru = excluded.active_ingredient_ru,
      analog_group_id = excluded.analog_group_id,
      registry_number = excluded.registry_number,
      is_verified = excluded.is_verified,
      updated_at = now();

-- -----------------------------------------------------------------------------
-- 4. Расширение словаря терминов (инструкции и единицы для UI)
-- -----------------------------------------------------------------------------
insert into public.translation_terms (domain, term_ru, term_tg, is_verified, source) values
  ('ui', 'Поиск препарата',        'Ҷустуҷӯи дору',            true, 'manual'),
  ('ui', 'Нет в наличии',          'Дар анбор нест',           true, 'manual'),
  ('ui', 'Есть аналоги',           'Аналогҳо мавҷуданд',       true, 'manual'),
  ('ui', 'Добавить в чек',         'Ба чек илова кардан',      true, 'manual'),
  ('ui', 'Оплата',                 'Пардохт',                  true, 'manual'),
  ('ui', 'Наличные',               'Нақд',                     true, 'manual'),
  ('ui', 'Карта',                  'Корт',                     true, 'manual'),
  ('ui', 'Итого',                  'Ҳамагӣ',                   true, 'manual'),
  ('ui', 'Возврат',                'Баргардонидан',            true, 'manual'),
  ('ui', 'Приход товара',          'Қабули мол',               true, 'manual'),
  ('ui', 'Списание',               'Ҳисоббарорӣ',              true, 'manual'),
  ('ui', 'Ревизия',                'Тафтиш',                   true, 'manual'),
  ('ui', 'Закупки',                'Харидҳо',                  true, 'manual'),
  ('ui', 'Выручка',                'Даромад',                  true, 'manual'),
  ('ui', 'Маржа',                  'Фоида',                    true, 'manual'),
  ('ui', 'Синхронизация',          'Ҳамоҳангсозӣ',             true, 'manual'),
  ('ui', 'Нет интернета',          'Интернет нест',            true, 'manual'),
  ('ui', 'Ожидает отправки',       'Интизори фиристодан',      true, 'manual'),
  ('ui', 'Штрихкод',               'Рамзи штрихӣ',             true, 'manual'),
  ('ui', 'Действующее вещество',   'Моддаи таъсиркунанда',     true, 'manual')
on conflict do nothing;

-- -----------------------------------------------------------------------------
-- 5. Проверка контракта двуязычности прямо в миграции
-- -----------------------------------------------------------------------------
do $$
declare
  v_total int;
  v_no_tg int;
  v_groups int;
begin
  select count(*), count(*) filter (where name_tg is null or btrim(name_tg) = '')
    into v_total, v_no_tg
  from public.medicines where org_id is null and deleted_at is null;

  select count(*) into v_groups from public.analog_groups;

  if v_no_tg > 0 then
    raise exception 'Каталог нарушает контракт: % позиций без таджикского названия', v_no_tg;
  end if;

  raise notice 'Каталог: препаратов %, групп аналогов %', v_total, v_groups;
end $$;


-- =====================================================================
--  ДОРУХОНА — ЧАСТЬ 5 из 5 — файлы: фото препаратов, накладные, снапшоты
--  файл-источник: supabase/migrations/0005_storage.sql
-- =====================================================================
-- =============================================================================
--  Дорухона — Миграция 0005: файловое хранилище (Supabase Storage)
--
--  Решение: основное хранилище — Supabase Storage (входит в тариф, карта не нужна).
--  Cloudflare R2 оставлен как опция на будущее (включается переменной
--  STORAGE_BACKEND=r2 в Worker/приложении, без изменения БД и кода экранов).
--
--  Бакеты:
--    media              — фото препаратов. Публичный чтение, запись только заведующий/директор.
--    docs               — сканы накладных, акты, прочие документы. Приватный.
--    snapshots          — снапшоты и недельные дельты каталога. Приватный, только сервер.
--
--  Соглашение о путях (важно: по нему строятся политики доступа):
--    medicine-images/{org_id}/{medicine_id}.webp
--    documents/{org_id}/{pharmacy_id}/{yyyy}/{mm}/{uuid}.pdf
--    snapshots/v{version}/catalog-{version}.jsonl.gz
-- =============================================================================

-- -----------------------------------------------------------------------------
-- 1. Хелперы разбора пути (работают и без схемы storage)
-- -----------------------------------------------------------------------------
create or replace function public.storage_org_id(p_name text)
returns uuid
language sql
immutable
as $$
  select nullif(split_part(p_name, '/', 1), '')::uuid
$$;

create or replace function public.storage_pharmacy_id(p_name text)
returns uuid
language sql
immutable
as $$
  select nullif(split_part(p_name, '/', 2), '')::uuid
$$;

comment on function public.storage_org_id(text) is
  'Первый сегмент пути файла = org_id. По нему строятся RLS-политики storage.objects.';

grant execute on function public.storage_org_id(text), public.storage_pharmacy_id(text)
  to authenticated, service_role;

-- -----------------------------------------------------------------------------
-- 2. Бакеты (только в Supabase — локально схемы storage нет, поэтому guard)
-- -----------------------------------------------------------------------------
do $$
begin
  if not exists (select 1 from information_schema.schemata where schema_name = 'storage') then
    raise notice 'Схема storage не найдена (локальный PostgreSQL) — создание бакетов пропущено';
    return;
  end if;

  -- фото препаратов: публичное чтение (это витрина, не персональные данные)
  insert into storage.buckets (id, name, public, file_size_limit, allowed_mime_types)
  values ('media', 'media', true, 2097152,
          array['image/jpeg','image/png','image/webp','image/avif'])
  on conflict (id) do update
    set public = true,
        file_size_limit = 2097152,
        allowed_mime_types = array['image/jpeg','image/png','image/webp','image/avif'];

  -- накладные и документы: приватно, только своя организация
  insert into storage.buckets (id, name, public, file_size_limit, allowed_mime_types)
  values ('docs', 'docs', false, 10485760,
          array['application/pdf','image/jpeg','image/png','image/webp'])
  on conflict (id) do update
    set public = false,
        file_size_limit = 10485760,
        allowed_mime_types = array['application/pdf','image/jpeg','image/png','image/webp'];

  -- снапшоты каталога: приватно, доступ через подписанные ссылки (Worker / Edge Function)
  insert into storage.buckets (id, name, public, file_size_limit)
  values ('snapshots', 'snapshots', false, 104857600)
  on conflict (id) do update set public = false, file_size_limit = 104857600;

  raise notice 'Бакеты storage готовы: media (public), docs (private), snapshots (private)';
end $$;

-- -----------------------------------------------------------------------------
-- 3. Политики на storage.objects
-- -----------------------------------------------------------------------------
do $$
begin
  if not exists (select 1 from information_schema.schemata where schema_name = 'storage') then
    return;
  end if;

  -- -------- medicine-images --------
  drop policy if exists "darmon_images_read" on storage.objects;
  create policy "darmon_images_read" on storage.objects
    for select to anon, authenticated
    using (bucket_id = 'media');

  drop policy if exists "darmon_images_write" on storage.objects;
  create policy "darmon_images_write" on storage.objects
    for insert to authenticated
    with check (
      bucket_id = 'media'
      and public.storage_org_id(name) = public.my_org_id()
      and public.is_manager_up()
    );

  drop policy if exists "darmon_images_update" on storage.objects;
  create policy "darmon_images_update" on storage.objects
    for update to authenticated
    using (
      bucket_id = 'media'
      and public.storage_org_id(name) = public.my_org_id()
      and public.is_manager_up()
    );

  drop policy if exists "darmon_images_delete" on storage.objects;
  create policy "darmon_images_delete" on storage.objects
    for delete to authenticated
    using (
      bucket_id = 'media'
      and public.storage_org_id(name) = public.my_org_id()
      and public.is_director()
    );

  -- -------- documents (накладные) --------
  drop policy if exists "darmon_docs_read" on storage.objects;
  create policy "darmon_docs_read" on storage.objects
    for select to authenticated
    using (
      bucket_id = 'docs'
      and public.storage_org_id(name) = public.my_org_id()
      and (public.is_manager_up() or public.storage_pharmacy_id(name) = public.my_pharmacy_id())
    );

  drop policy if exists "darmon_docs_write" on storage.objects;
  create policy "darmon_docs_write" on storage.objects
    for insert to authenticated
    with check (
      bucket_id = 'docs'
      and public.storage_org_id(name) = public.my_org_id()
      and public.storage_pharmacy_id(name) = public.my_pharmacy_id()
      and public.is_manager_up()
    );

  drop policy if exists "darmon_docs_delete" on storage.objects;
  create policy "darmon_docs_delete" on storage.objects
    for delete to authenticated
    using (
      bucket_id = 'docs'
      and public.storage_org_id(name) = public.my_org_id()
      and public.is_director()
    );

  -- -------- catalog-snapshots --------
  -- Политик для anon/authenticated НЕТ намеренно: приложение получает
  -- подписанную ссылку от Worker'а (service_role) через fn_catalog_manifest().
  raise notice 'Политики storage.objects применены';
end $$;

-- -----------------------------------------------------------------------------
-- 4. Учёт занятого места (директору полезно видеть, что «съедает» квоту)
-- -----------------------------------------------------------------------------
-- plpgsql (не sql): тело не валидируется при создании, поэтому миграция
-- проходит и на локальном PostgreSQL без схемы storage
create or replace function public.fn_storage_usage(p_org uuid)
returns jsonb
language plpgsql
stable
security definer
set search_path = public, pg_temp
as $$
declare v_result jsonb;
begin
  if not exists (select 1 from information_schema.schemata where schema_name = 'storage') then
    return '[]'::jsonb;
  end if;

  select coalesce(
           (select jsonb_agg(jsonb_build_object('bucket', s.bucket_id, 'bytes', s.total))
            from (
              select o.bucket_id, sum((o.metadata ->> 'size')::bigint) as total
              from storage.objects o
              where public.storage_org_id(o.name) = p_org
              group by o.bucket_id
            ) s),
           '[]'::jsonb)
    into v_result;

  return v_result;
end $$;

do $$
begin
  if exists (select 1 from information_schema.schemata where schema_name = 'storage') then
    grant execute on function public.fn_storage_usage(uuid) to authenticated, service_role;
  end if;
end $$;

-- -----------------------------------------------------------------------------
-- 5. Регламент: чистка старых снапшотов (оставляем 8 последних версий)
--    В Supabase включается через Database → Cron: вызов public.fn_prune_snapshots()
-- -----------------------------------------------------------------------------
create or replace function public.fn_prune_snapshots(p_keep int default 8)
returns int
language plpgsql
security definer
set search_path = public, pg_temp
as $$
declare
  v_deleted int := 0;
begin
  if not exists (select 1 from information_schema.schemata where schema_name = 'storage') then
    return 0;
  end if;

  with doomed as (
    select o.name
    from storage.objects o
    where o.bucket_id = 'snapshots'
      and split_part(o.name, '/', 1) not in (
        select 'v' || version from public.catalog_versions
        order by built_at desc
        limit p_keep
      )
  )
  delete from storage.objects o
  using doomed d
  where o.bucket_id = 'snapshots' and o.name = d.name;

  get diagnostics v_deleted = row_count;
  return v_deleted;
end $$;


-- =====================================================================
--  ЧАСТЬ 6 из 6 — регистрация аптеки прямо из приложения
--  файл-источник: supabase/migrations/0006_bootstrap_org.sql
-- =====================================================================
-- =============================================================================
--  Дорухона / Dorukhona  ·  Миграция 0006: первичная регистрация аптеки
--
--  ЗАЧЕМ ЭТО НУЖНО
--
--  Во вкладке «Новая аптека» приложение регистрирует пользователя в Supabase
--  Auth — это работало всегда. А вот организацию, филиал и профиль директора
--  оно создавало ТОЛЬКО в локальной SQLite, потому что политики RLS на
--  organizations намеренно запрещают INSERT клиенту (это правильно: иначе
--  любой залогиненный мог бы создавать организации пачками).
--
--  Итог был такой: директор регистрируется, работает, а в облаке его нет.
--  После переустановки приложения всё пропадает, а при следующем входе
--  приложение честно говорит «профиль сотрудника не создан».
--
--  РЕШЕНИЕ
--
--  Функция public.bootstrap_organization() с SECURITY DEFINER: выполняется
--  от имени владельца функции, поэтому обходит RLS — но только для одного
--  строго ограниченного действия:
--
--    · берёт пользователя из auth.uid() (подставить чужого нельзя);
--    · отказывается работать, если у пользователя УЖЕ есть профиль
--      (повторный вызов ничего не ломает и не создаёт второй организации);
--    · создаёт организацию, филиал и профиль директора в ОДНОЙ транзакции.
--
--  Чего функция НЕ умеет: создавать других сотрудников, менять чужие
--  организации, читать чужие данные. Только своя регистрация.
--
--  Применять: целиком, один раз. Повторный запуск безопасен.
-- =============================================================================

create or replace function public.bootstrap_organization(
    p_org_id        uuid,
    p_org_name      text,
    p_pharmacy_id   uuid,
    p_pharmacy_name text,
    p_address       text default null,
    p_director_name text default null
)
returns jsonb
language plpgsql
security definer
set search_path = public, pg_temp
as $$
declare
    v_user_id   uuid := auth.uid();
    v_staff_id  uuid;
    v_org_id    uuid;
    v_pharm_id  uuid;
    v_has_staff boolean;
begin
    -- 1. Кто вызывает — только залогиненный
    if v_user_id is null then
        raise exception 'not_authenticated' using errcode = '42501';
    end if;

    -- 2. Уже есть профиль? Тогда ничего не создаём — возвращаем существующее.
    --    Это защита от двойного нажатия кнопки «Зарегистрировать» и от
    --    повторной отправки очереди.
    select id, org_id, pharmacy_id
      into v_staff_id, v_org_id, v_pharm_id
      from public.staff_profiles
     where user_id = v_user_id
       and deleted_at is null
     order by created_at
     limit 1;

    if v_staff_id is not null then
        return jsonb_build_object(
            'created',        false,
            'staff_id',       v_staff_id,
            'org_id',         v_org_id,
            'pharmacy_id',    v_pharm_id
        );
    end if;

    -- 3. Проверяем входные данные
    if p_org_id is null or p_pharmacy_id is null then
        raise exception 'org_id и pharmacy_id обязательны' using errcode = '22023';
    end if;

    -- 4. Организация
    insert into public.organizations (id, name, owner_id, currency, timezone, locale)
    values (
        p_org_id,
        coalesce(nullif(trim(p_org_name), ''), 'Дорухона'),
        v_user_id,
        'TJS',
        'Asia/Dushanbe',
        'tg'
    )
    on conflict (id) do nothing;

    select id into v_org_id from public.organizations where id = p_org_id;
    if v_org_id is null then
        raise exception 'не удалось создать организацию' using errcode = 'P0001';
    end if;

    -- 5. Первый филиал
    insert into public.pharmacies (id, org_id, name, address)
    values (
        p_pharmacy_id,
        v_org_id,
        coalesce(nullif(trim(p_pharmacy_name), ''), 'Дорухона №1'),
        nullif(trim(p_address), '')
    )
    on conflict (id) do nothing;

    select id into v_pharm_id from public.pharmacies where id = p_pharmacy_id;
    if v_pharm_id is null then
        raise exception 'не удалось создать филиал' using errcode = 'P0001';
    end if;

    -- 6. Профиль директора
    insert into public.staff_profiles (user_id, org_id, pharmacy_id, full_name, role, is_active)
    values (
        v_user_id,
        v_org_id,
        v_pharm_id,
        coalesce(nullif(trim(p_director_name), ''), 'Директор'),
        'director',
        true
    )
    returning id into v_staff_id;

    return jsonb_build_object(
        'created',     true,
        'staff_id',    v_staff_id,
        'org_id',      v_org_id,
        'pharmacy_id', v_pharm_id
    );
end $$;

comment on function public.bootstrap_organization(uuid, text, uuid, text, text, text) is
    'Первичная регистрация аптеки: организация + филиал + директор одной транзакцией. SECURITY DEFINER, работает только для auth.uid(). Повторный вызов безопасен.';

-- Вызывать может только залогиненный пользователь, и только сам за себя
revoke all on function public.bootstrap_organization(uuid, text, uuid, text, text, text) from public;
grant execute on function public.bootstrap_organization(uuid, text, uuid, text, text, text) to authenticated;

-- -----------------------------------------------------------------------------
--  Проверка после применения
-- -----------------------------------------------------------------------------
do $$
begin
    if exists (
        select 1 from pg_proc p join pg_namespace n on n.oid = p.pronamespace
        where n.nspname = 'public' and p.proname = 'bootstrap_organization'
    ) then
        raise notice 'OK: bootstrap_organization создана';
    else
        raise exception 'ФУНКЦИЯ НЕ СОЗДАНА — проверь ошибки выше';
    end if;
end $$;


-- =====================================================================
--  ДОРУХОНА — ЧАСТЬ 7 — удаление аккаунтов и данных (после части 6)
--  файл-источник: supabase/migrations/0007_account_deletion.sql
-- =====================================================================
-- =============================================================================
--  Дорухона / Dorukhona  ·  Миграция 0007: удаление аккаунтов и данных
--  ---------------------------------------------------------------------------
--  Два сценария (решение владельца: «удаляем всё», без анонимизации):
--
--   1) fn_staff_delete(p_staff_id)  — директор удаляет сотрудника.
--      Удаляются ВСЕ его данные: чеки, позиции чеков, возвраты, смены,
--      движения склада, устройства, следы в журнале. Остатки при этом
--      пересчитываются из журнала движений — иначе после удаления чеков
--      склад «не вернётся» и цифры разъедутся.
--
--   2) fn_account_delete(p_org_name) — владелец удаляет СВОЙ аккаунт.
--      Удаляется вся организация: филиалы, склад, чеки, возвраты, сотрудники,
--      файлы в Storage и сами учётные записи в auth.users.
--
--  ВАЖНО (и это не баг):
--   * удаление необратимо, резервной копии на сервере не остаётся;
--   * после удаления сотрудника прошлые отчёты за периоды, где он работал,
--     станут меньше — его чеки исчезнут (см. предупреждение в приложении);
--   * функции только online: без сети приложение не даёт их вызвать.
--
--  Обе функции — SECURITY DEFINER и работают только по правам владельца
--  организации. Применять миграцию нужно от роли `postgres` (SQL Editor в
--  панели Supabase это и делает) — тогда функция имеет право удалять строки
--  из auth.users.
-- =============================================================================

-- -----------------------------------------------------------------------------
-- 0. Журнал удалений: кто, когда и что удалил.
--    Нужен, чтобы после «удалите меня» можно было ответить на вопрос
--    «а точно удаляли?» — сам факт, без персональных данных.
-- -----------------------------------------------------------------------------
create table if not exists public.deletion_log (
  id             bigint generated always as identity primary key,
  kind           text not null,          -- 'staff' | 'account'
  org_id         uuid,
  staff_id       uuid,
  user_id        uuid,
  actor_staff_id uuid,
  details        jsonb not null default '{}'::jsonb,
  created_at     timestamptz not null default now()
);
create index if not exists idx_deletion_log_time on public.deletion_log(created_at desc);

alter table public.deletion_log enable row level security;
-- Политик нет намеренно: читать журнал через API не должен никто.
-- Пишут только SECURITY DEFINER-функции ниже.

-- -----------------------------------------------------------------------------
-- 1. Внутренние помощники
-- -----------------------------------------------------------------------------

-- Профиль текущего пользователя (без RLS, чтобы не зависеть от политик).
create or replace function public.fn_me()
returns public.staff_profiles
language sql
stable
security definer
set search_path = public, pg_temp
as $$
  select s.*
  from public.staff_profiles s
  where s.user_id = auth.uid()
    and s.deleted_at is null
  limit 1
$$;

-- Пересчёт остатка по списку затронутых позиций.
-- Принимает jsonb-массив пар [pharmacy_id, medicine_id].
create or replace function public.fn_recalc_pairs(p_pairs jsonb)
returns void
language plpgsql
security definer
set search_path = public, pg_temp
as $$
declare
  v_pair jsonb;
begin
  if p_pairs is null or jsonb_typeof(p_pairs) <> 'array' then
    return;
  end if;
  for v_pair in select * from jsonb_array_elements(p_pairs) loop
    perform public.fn_recalc_inventory(
      (v_pair ->> 0)::uuid,
      (v_pair ->> 1)::uuid
    );
  end loop;
end $$;

-- -----------------------------------------------------------------------------
-- 2. Удаление сотрудника директором
-- -----------------------------------------------------------------------------
create or replace function public.fn_staff_delete(p_staff_id uuid)
returns jsonb
language plpgsql
security definer
set search_path = public, pg_temp
as $$
declare
  v_me        public.staff_profiles;
  v_target    public.staff_profiles;
  v_pairs     jsonb;
  v_shift     uuid;
  v_is_owner  boolean;
  v_counts    jsonb := '{}'::jsonb;
  v_n         int;
begin
  if auth.uid() is null then
    raise exception 'Нужен вход в аккаунт' using errcode = '42501';
  end if;

  v_me := public.fn_me();
  if v_me.id is null then
    raise exception 'Профиль сотрудника не найден' using errcode = '42501';
  end if;
  if v_me.role <> 'director' then
    raise exception 'Удалять сотрудников может только директор' using errcode = '42501';
  end if;

  select * into v_target
  from public.staff_profiles
  where id = p_staff_id and deleted_at is null;

  if v_target.id is null then
    raise exception 'Сотрудник не найден' using errcode = 'P0002';
  end if;
  if v_target.org_id <> v_me.org_id then
    raise exception 'Это сотрудник другой организации' using errcode = '42501';
  end if;
  if v_target.id = v_me.id then
    raise exception 'Себя нельзя удалить этой функцией — используйте удаление аккаунта'
      using errcode = '42501';
  end if;

  -- владельца организации удаляет только он сам (иначе аптека останется без хозяина);
  -- заодно отсекаем случай, когда человек владеет другой организацией —
  -- иначе удаление упрётся в ограничение внешнего ключа и текст ошибки будет непонятным
  select exists (
    select 1 from public.organizations o
    where o.owner_id = v_target.user_id
  ) into v_is_owner;
  if v_is_owner then
    raise exception 'Это владелец организации: удалить свой аккаунт он может только сам'
      using errcode = '42501';
  end if;

  -- открытая смена = живые деньги в кассе. Сначала закрыть смену, потом удалять.
  select id into v_shift
  from public.shifts
  where cashier_id = v_target.id and closed_at is null
  limit 1;
  if v_shift is not null then
    raise exception 'У сотрудника открыта смена — сначала закройте смену'
      using errcode = 'P0001';
  end if;

  -- ---- 1. запоминаем позиции склада, которые нужно пересчитать -------------
  select coalesce(jsonb_agg(distinct jsonb_build_array(m.pharmacy_id, m.medicine_id)), '[]'::jsonb)
    into v_pairs
  from public.stock_movements m
  where m.created_by = v_target.id;

  -- ---- 2. остатки партий: удаляем движения — значит, «возвращаем» количество
  update public.inventory_batches b
     set quantity = greatest(0, b.quantity - agg.delta),
         updated_at = now(),
         server_updated_at = clock_timestamp()
    from (
      select m.batch_id, sum(m.qty_delta) as delta
      from public.stock_movements m
      where m.created_by = v_target.id and m.batch_id is not null
      group by m.batch_id
    ) agg
   where b.id = agg.batch_id;

  -- ---- 3. движения склада -------------------------------------------------
  delete from public.stock_movements where created_by = v_target.id;
  get diagnostics v_n = row_count;
  v_counts := v_counts || jsonb_build_object('stock_movements', v_n);

  perform public.fn_recalc_pairs(v_pairs);

  -- ---- 4. чеки: sale_items уходят каскадом вместе с sales -----------------
  delete from public.sales where cashier_id = v_target.id;
  get diagnostics v_n = row_count;
  v_counts := v_counts || jsonb_build_object('sales', v_n);

  -- ---- 5. возвраты: sale_return_items уходят каскадом ---------------------
  delete from public.sale_returns where cashier_id = v_target.id;
  get diagnostics v_n = row_count;
  v_counts := v_counts || jsonb_build_object('sale_returns', v_n);

  -- ---- 6. смены -----------------------------------------------------------
  delete from public.shifts where cashier_id = v_target.id;
  get diagnostics v_n = row_count;
  v_counts := v_counts || jsonb_build_object('shifts', v_n);

  -- ---- 7. следы на устройстве и в очереди операций -----------------------
  delete from public.processed_operations where staff_id = v_target.id;
  delete from public.devices where staff_id = v_target.id;
  delete from public.audit_log where staff_id = v_target.id;
  -- purchase_orders.created_by / price_history.changed_by обнуляются
  -- автоматически (on delete set null) — история закупок остаётся у аптеки.

  -- ---- 8. профиль и учётная запись ---------------------------------------
  delete from public.staff_profiles where id = v_target.id;

  if v_target.user_id is not null then
    delete from auth.users where id = v_target.user_id;
  end if;

  insert into public.deletion_log(kind, org_id, staff_id, user_id, actor_staff_id, details)
  values ('staff', v_target.org_id, v_target.id, v_target.user_id, v_me.id, v_counts);

  return jsonb_build_object(
    'ok', true,
    'kind', 'staff',
    'staff_id', v_target.id,
    'deleted', v_counts
  );
end $$;

-- -----------------------------------------------------------------------------
-- 3. Удаление своего аккаунта (владелец организации)
--    p_org_name — сотрудник должен ввести название организации вручную,
--    чтобы удаление нельзя было сделать одним случайным нажатием.
-- -----------------------------------------------------------------------------
create or replace function public.fn_account_delete(p_org_name text)
returns jsonb
language plpgsql
security definer
set search_path = public, pg_temp
as $$
declare
  v_me         public.staff_profiles;
  v_org        public.organizations;
  v_user_ids   uuid[];
  v_staff_ids  uuid[];
  v_pharm_ids  uuid[];
  v_counts     jsonb := '{}'::jsonb;
  v_n          int;
begin
  if auth.uid() is null then
    raise exception 'Нужен вход в аккаунт' using errcode = '42501';
  end if;

  v_me := public.fn_me();

  -- Пользователь без профиля (регистрация не завершена) — удаляем только вход.
  if v_me.id is null then
    delete from auth.users where id = auth.uid();
    insert into public.deletion_log(kind, user_id, details)
    values ('account', auth.uid(), jsonb_build_object('profile', false));
    return jsonb_build_object('ok', true, 'kind', 'account', 'profile', false);
  end if;

  select * into v_org from public.organizations where id = v_me.org_id;
  if v_org.id is null then
    raise exception 'Организация не найдена' using errcode = 'P0002';
  end if;

  if v_org.owner_id <> auth.uid() then
    raise exception 'Удалить организацию может только её владелец. Обратитесь к владельцу.'
      using errcode = '42501';
  end if;

  if lower(btrim(coalesce(p_org_name, ''))) <> lower(btrim(v_org.name)) then
    raise exception 'Название организации введено неверно' using errcode = 'P0001';
  end if;

  -- Защита от двойного нажатия и параллельного удаления.
  perform pg_advisory_xact_lock(hashtext('darmon_delete_org:' || v_org.id::text));

  select coalesce(array_agg(s.id), '{}'::uuid[]),
         coalesce(array_agg(s.user_id) filter (where s.user_id is not null), '{}'::uuid[])
    into v_staff_ids, v_user_ids
  from public.staff_profiles s
  where s.org_id = v_org.id;

  select coalesce(array_agg(p.id), '{}'::uuid[])
    into v_pharm_ids
  from public.pharmacies p
  where p.org_id = v_org.id;

  -- ---- 1. файлы в Storage ------------------------------------------------
  begin
    if exists (select 1 from information_schema.schemata where schema_name = 'storage') then
      delete from storage.objects
      where bucket_id in ('media', 'docs', 'snapshots')
        and (storage.foldername(name))[1] = v_org.id::text;
    end if;
  exception when others then
    raise notice 'Файлы organisation % в Storage удалить не удалось: %',
      v_org.id, sqlerrm;
  end;

  -- ---- 2. данные организации: каскад по pharmacies ------------------------
  delete from public.organizations where id = v_org.id;
  get diagnostics v_n = row_count;
  v_counts := v_counts || jsonb_build_object('organizations', v_n);

  -- ---- 3. то, что не связано внешними ключами с pharmacies ----------------
  delete from public.audit_log
  where org_id = v_org.id or staff_id = any(v_staff_ids);
  get diagnostics v_n = row_count;
  v_counts := v_counts || jsonb_build_object('audit_log', v_n);

  delete from public.processed_operations where staff_id = any(v_staff_ids);
  delete from public.sync_conflicts
  where pharmacy_id = any(v_pharm_ids)
     or payload ->> 'org_id' = v_org.id::text;
 
  -- ---- 4. учётные записи всех сотрудников организации ---------------------
  if array_length(v_user_ids, 1) is not null then
    delete from auth.users where id = any(v_user_ids);
  end if;
  -- На случай, если профиль был удалён раньше, а вход остался:
  delete from auth.users where id = auth.uid();

  insert into public.deletion_log(kind, org_id, staff_id, user_id, actor_staff_id, details)
  values ('account', v_org.id, v_me.id, auth.uid(), v_me.id,
          v_counts || jsonb_build_object('staff', coalesce(array_length(v_staff_ids, 1), 0),
                                         'org_name', v_org.name));

  return jsonb_build_object(
    'ok', true,
    'kind', 'account',
    'org_id', v_org.id,
    'staff_deleted', coalesce(array_length(v_staff_ids, 1), 0),
    'deleted', v_counts
  );
end $$;

-- -----------------------------------------------------------------------------
-- 4. Права
-- -----------------------------------------------------------------------------
revoke all on function public.fn_staff_delete(uuid) from public, anon;
revoke all on function public.fn_account_delete(text) from public, anon;
grant execute on function public.fn_staff_delete(uuid) to authenticated;
grant execute on function public.fn_account_delete(text) to authenticated;

-- revoke на fn_me/fn_recalc_pairs не нужен: они вызываются только изнутри
-- SECURITY DEFINER-функций, но и напрямую вреда не несут (читают лишь себя).
revoke all on function public.fn_me() from public, anon;
grant execute on function public.fn_me() to authenticated;
