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
