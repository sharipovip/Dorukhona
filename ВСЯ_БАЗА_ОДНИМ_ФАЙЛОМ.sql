-- ============================================================================
-- DORUKHONA — ORDERED SUPABASE SQL BUNDLE (DRAFT)
-- Generated from supabase/migrations by tools/supabase/build_bundle.py.
--
-- SAFETY: THIS IS NOT A VERIFIED PRODUCTION DEPLOYMENT SCRIPT.
-- Do not paste into a live project. No production backup, Supabase/PostgREST
-- run, or real-project authorization review has been performed in this session.
-- First use a separate empty Supabase TEST project, review each source migration,
-- take a backup, apply through Supabase CLI, and run the deployment checks.
-- Prefer the ordered migration files + Supabase CLI over running this concatenated
-- copy in SQL Editor; a manual paste does not record Supabase migration history.
--
-- Migrations are included below in filename order. Local shims/tests are NOT
-- migrations. The 90-day lookup-audit retention is provisional; cleanup schedule
-- is not approved/configured. Sensitive customer registration and sale integration
-- are unfinished. Do not use this draft as a statement of production readiness.
-- ============================================================================



--
-- >>> BEGIN 0001_init.sql
-- Source: supabase/migrations/0001_init.sql
--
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

-- <<< END 0001_init.sql


--
-- >>> BEGIN 0002_rls.sql
-- Source: supabase/migrations/0002_rls.sql
--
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

-- <<< END 0002_rls.sql


--
-- >>> BEGIN 0003_catalog_pipeline.sql
-- Source: supabase/migrations/0003_catalog_pipeline.sql
--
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

-- <<< END 0003_catalog_pipeline.sql


--
-- >>> BEGIN 0004_seed_catalog.sql
-- Source: supabase/migrations/0004_seed_catalog.sql
--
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

-- <<< END 0004_seed_catalog.sql


--
-- >>> BEGIN 0005_storage.sql
-- Source: supabase/migrations/0005_storage.sql
--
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
--  Соглашение о путях (важно: по нему строятся политики доступа).
--  Первый сегмент пути ВСЕГДА org_id — public.storage_org_id() берёт split_part(name, '/', 1),
--  второй сегмент — pharmacy_id (только для документов):
--    {org_id}/medicine-images/{medicine_id}.jpg
--    {org_id}/{pharmacy_id}/documents/{yyyy}/{mm}/{uuid}.pdf
--    snapshots/v{version}/catalog-{version}.jsonl.gz   (бакет snapshots, доступ service_role)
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

-- <<< END 0005_storage.sql


--
-- >>> BEGIN 0006_bootstrap_org.sql
-- Source: supabase/migrations/0006_bootstrap_org.sql
--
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

-- <<< END 0006_bootstrap_org.sql


--
-- >>> BEGIN 0007_account_deletion.sql
-- Source: supabase/migrations/0007_account_deletion.sql
--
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

-- <<< END 0007_account_deletion.sql


--
-- >>> BEGIN 0008_expense_foundation.sql
-- Source: supabase/migrations/0008_expense_foundation.sql
--
-- Серверная основа расходов. Не подключена к Android и gateway; не запускать
-- в production до проверки миграции, RLS и синхронизации на тестовой базе.
-- Никаких паспортов, клиентских карточек или продаж здесь нет.

create table if not exists public.pharmacy_expenses (
  id uuid primary key,
  org_id uuid not null references public.organizations(id) on delete cascade,
  pharmacy_id uuid not null references public.pharmacies(id) on delete cascade,
  created_by uuid not null references public.staff_profiles(id) on delete cascade,
  category text not null check (char_length(btrim(category)) between 1 and 100),
  note text not null default '' check (char_length(note) <= 500),
  amount_minor bigint not null check (amount_minor > 0),
  occurred_at timestamptz not null,
  kwh_text text check (kwh_text is null or char_length(kwh_text) <= 32),
  tariff_text text check (tariff_text is null or char_length(tariff_text) <= 32),
  server_created_at timestamptz not null default clock_timestamp(),
  check ((kwh_text is null) = (tariff_text is null))
);
create index if not exists idx_pharmacy_expenses_org_branch_time
  on public.pharmacy_expenses (org_id, pharmacy_id, occurred_at desc, id);

alter table public.pharmacy_expenses enable row level security;
revoke all on public.pharmacy_expenses from public, anon, authenticated;
grant select on public.pharmacy_expenses to authenticated;

-- Сверяем текущий профиль в базе, а не только роль из потенциально старого JWT.
create or replace function public.expense_director_has_access(p_org uuid, p_pharmacy uuid)
returns boolean language sql stable security definer set search_path = public, pg_temp as $$
  select exists (
    select 1 from public.staff_profiles s
    join public.organizations o on o.id = s.org_id and o.is_active
    join public.pharmacies p on p.id = p_pharmacy and p.org_id = s.org_id
      and p.deleted_at is null and p.is_active
    where s.user_id = auth.uid() and s.org_id = p_org
      and s.is_active and s.deleted_at is null and s.role = 'director'
  )
$$;
revoke all on function public.expense_director_has_access(uuid, uuid) from public, anon;
grant execute on function public.expense_director_has_access(uuid, uuid) to authenticated;

drop policy if exists pharmacy_expenses_select on public.pharmacy_expenses;
create policy pharmacy_expenses_select on public.pharmacy_expenses
  for select to authenticated using (public.expense_director_has_access(org_id, pharmacy_id));

-- Повтор с тем же UUID и теми же данными безопасен; другая запись с тем же UUID
-- возвращает ошибку, а не затирает старую. Автор берётся только из auth.uid().
create or replace function public.create_pharmacy_expense(
  p_id uuid, p_pharmacy_id uuid, p_category text, p_note text,
  p_amount_minor bigint, p_occurred_at timestamptz,
  p_kwh_text text default null, p_tariff_text text default null
) returns text
language plpgsql security definer set search_path = public, pg_temp as $$
declare
  v_staff public.staff_profiles;
  v_existing public.pharmacy_expenses;
  v_inserted uuid;
  v_category text := btrim(p_category);
  v_note text := coalesce(btrim(p_note), '');
begin
  select s.* into v_staff from public.staff_profiles s
  where s.user_id = auth.uid() and s.is_active and s.deleted_at is null and s.role = 'director'
  limit 1;
  if v_staff.id is null or not public.expense_director_has_access(v_staff.org_id, p_pharmacy_id) then
    raise exception 'expense access denied' using errcode = '42501';
  end if;
  if p_id is null or p_occurred_at is null or v_category is null
      or char_length(v_category) not between 1 and 100 or char_length(v_note) > 500
      or p_amount_minor is null or p_amount_minor <= 0
      or (p_kwh_text is null) <> (p_tariff_text is null)
      or char_length(p_kwh_text) > 32 or char_length(p_tariff_text) > 32 then
    raise exception 'invalid expense fields' using errcode = '22023';
  end if;
  insert into public.pharmacy_expenses(id, org_id, pharmacy_id, created_by, category, note,
      amount_minor, occurred_at, kwh_text, tariff_text)
  values(p_id, v_staff.org_id, p_pharmacy_id, v_staff.id, v_category, v_note,
      p_amount_minor, p_occurred_at, p_kwh_text, p_tariff_text)
  on conflict (id) do nothing returning id into v_inserted;
  if v_inserted is not null then return 'created'; end if;
  select * into v_existing from public.pharmacy_expenses where id = p_id;
  if v_existing.org_id = v_staff.org_id and v_existing.pharmacy_id = p_pharmacy_id
      and v_existing.created_by = v_staff.id and v_existing.category = v_category
      and v_existing.note = v_note and v_existing.amount_minor = p_amount_minor
      and v_existing.occurred_at = p_occurred_at
      and v_existing.kwh_text is not distinct from p_kwh_text
      and v_existing.tariff_text is not distinct from p_tariff_text then
    return 'duplicate';
  end if;
  raise exception 'expense id conflict' using errcode = '23505';
end $$;
revoke all on function public.create_pharmacy_expense(uuid, uuid, text, text, bigint, timestamptz, text, text) from public, anon;
grant execute on function public.create_pharmacy_expense(uuid, uuid, text, text, bigint, timestamptz, text, text) to authenticated;

-- <<< END 0008_expense_foundation.sql


--
-- >>> BEGIN 0009_loyalty_foundation.sql
-- Source: supabase/migrations/0009_loyalty_foundation.sql
--
-- ЧЕРНОВИК: серверная основа карточек. Перед применением в production нужны
-- тесты безопасности, правовая проверка и определение срока хранения данных.
-- Данные паспорта и фото здесь не хранятся: безопасная схема ещё не утверждена.
-- Клиент и касса к этому коду не подключены.

create table if not exists public.loyalty_customers (
  id uuid primary key,
  org_id uuid not null references public.organizations(id) on delete cascade,
  home_pharmacy_id uuid not null references public.pharmacies(id) on delete cascade,
  created_by uuid not null references public.staff_profiles(id) on delete cascade,
  first_name text not null check (char_length(btrim(first_name)) between 1 and 100),
  last_name text not null check (char_length(btrim(last_name)) between 1 and 100),
  phone text not null check (phone ~ '^\+?[0-9]{7,15}$'),
  birth_year smallint not null check (birth_year between 1900 and 2200),
  gender text not null check (gender in ('female','male','other','unspecified')),
  card_scope text not null check (card_scope in ('branch','network')),
  consent_recorded_at timestamptz not null,
  created_at timestamptz not null default clock_timestamp()
);
create index if not exists idx_loyalty_customer_org_branch
  on public.loyalty_customers(org_id, home_pharmacy_id, id);

-- На сервере храним только SHA-256 от случайного QR-кода. Доступ к таблице
-- токенов через REST запрещён всем клиентским ролям.
create table if not exists public.loyalty_card_tokens (
  customer_id uuid primary key references public.loyalty_customers(id) on delete cascade,
  token_digest bytea not null unique check (octet_length(token_digest) = 32),
  revoked_at timestamptz,
  created_at timestamptz not null default clock_timestamp()
);
alter table public.loyalty_customers enable row level security;
alter table public.loyalty_card_tokens enable row level security;
revoke all on public.loyalty_customers, public.loyalty_card_tokens from public, anon, authenticated;
grant select on public.loyalty_customers to authenticated;

drop policy if exists loyalty_customer_director_select on public.loyalty_customers;
create policy loyalty_customer_director_select on public.loyalty_customers
 for select to authenticated
 using (public.expense_director_has_access(org_id, home_pharmacy_id));

-- Директор регистрирует клиента и выбирает область действия. Предварительное
-- подтверждение согласия обязательно, но флаг не заменяет юридическую проверку.
-- Идемпотентность по клиентскому UUID: повтор с иными данными отклоняется.
create or replace function public.register_loyalty_customer(
  p_id uuid, p_home_pharmacy_id uuid, p_first_name text, p_last_name text,
  p_phone text, p_birth_year integer, p_gender text, p_scope text,
  p_qr_code text, p_consent boolean
) returns text language plpgsql security definer set search_path = public, pg_temp as $$
declare
  v_staff public.staff_profiles;
  v_existing public.loyalty_customers;
  v_inserted uuid;
  v_first text := btrim(p_first_name);
  v_last text := btrim(p_last_name);
  v_phone text := btrim(p_phone);
  v_hash bytea;
begin
  select s.* into v_staff from public.staff_profiles s
   where s.user_id = auth.uid() and s.is_active and s.deleted_at is null and s.role = 'director' limit 1;
  if v_staff.id is null or not public.expense_director_has_access(v_staff.org_id, p_home_pharmacy_id) then
    raise exception 'loyalty access denied' using errcode = '42501';
  end if;
  if p_id is null or p_consent is distinct from true or v_first is null or v_last is null
      or char_length(v_first) not between 1 and 100 or char_length(v_last) not between 1 and 100
      or v_phone is null or v_phone !~ '^\+?[0-9]{7,15}$'
      or p_birth_year is null or p_birth_year < 1900 or p_birth_year > extract(year from current_date)::integer
      or p_gender is null or p_gender not in ('female','male','other','unspecified')
      or p_scope is null or p_scope not in ('branch','network')
      or p_qr_code is null or p_qr_code !~ '^darmoncust:v1:[0-9a-f]{32}$' then
    raise exception 'invalid loyalty fields' using errcode = '22023';
  end if;
  v_hash := pg_catalog.sha256(convert_to(p_qr_code, 'UTF8'));
  insert into public.loyalty_customers(id, org_id, home_pharmacy_id, created_by,
      first_name, last_name, phone, birth_year, gender, card_scope, consent_recorded_at)
  values (p_id, v_staff.org_id, p_home_pharmacy_id, v_staff.id,
      v_first, v_last, v_phone, p_birth_year, p_gender, p_scope, clock_timestamp())
  on conflict (id) do nothing returning id into v_inserted;
  if v_inserted is not null then
    insert into public.loyalty_card_tokens(customer_id, token_digest) values (p_id, v_hash);
    return 'created';
  end if;
  select * into v_existing from public.loyalty_customers where id = p_id;
  if v_existing.org_id = v_staff.org_id and v_existing.home_pharmacy_id = p_home_pharmacy_id
      and v_existing.created_by = v_staff.id and v_existing.first_name = v_first
      and v_existing.last_name = v_last and v_existing.phone = v_phone
      and v_existing.birth_year = p_birth_year and v_existing.gender = p_gender
      and v_existing.card_scope = p_scope and exists (
          select 1 from public.loyalty_card_tokens t
          where t.customer_id = p_id and t.token_digest = v_hash and t.revoked_at is null
      ) then
    return 'duplicate';
  end if;
  raise exception 'loyalty id conflict' using errcode = '23505';
end $$;
revoke all on function public.register_loyalty_customer(uuid,uuid,text,text,text,integer,text,text,text,boolean) from public, anon;
grant execute on function public.register_loyalty_customer(uuid,uuid,text,text,text,integer,text,text,text,boolean) to authenticated;

-- Идентификатор карточки не является авторизацией и не подтверждает личность.
-- Кассир получает только минимум для ручной проверки личности, не историю,
-- паспорт или полный телефон. Вызов ограничен организацией и своим филиалом;
-- директор может выбирать филиал своей сети.
create or replace function public.lookup_loyalty_card(p_pharmacy_id uuid, p_qr_code text)
returns table(customer_id uuid, first_name text, last_name text, phone_last4 text, verification_required boolean)
language plpgsql stable security definer set search_path = public, pg_temp as $$
declare v_staff public.staff_profiles;
begin
  select s.* into v_staff from public.staff_profiles s
  where s.user_id = auth.uid() and s.is_active and s.deleted_at is null limit 1;
  if v_staff.id is null or v_staff.role not in ('director','manager','pharmacist','cashier')
      or not exists (select 1 from public.pharmacies p join public.organizations o on o.id=p.org_id
           where p.id=p_pharmacy_id and p.org_id=v_staff.org_id and p.is_active and p.deleted_at is null and o.is_active)
      or (v_staff.role <> 'director' and v_staff.pharmacy_id is distinct from p_pharmacy_id) then
    raise exception 'loyalty access denied' using errcode = '42501';
  end if;
  if p_qr_code is null or p_qr_code !~ '^darmoncust:v1:[0-9a-f]{32}$' then
    raise exception 'invalid loyalty code' using errcode = '22023';
  end if;
  return query
    select c.id, c.first_name, c.last_name, right(c.phone, 4), true
    from public.loyalty_card_tokens t join public.loyalty_customers c on c.id=t.customer_id
    where t.token_digest=pg_catalog.sha256(convert_to(p_qr_code, 'UTF8')) and t.revoked_at is null
      and c.org_id=v_staff.org_id and (c.card_scope='network' or c.home_pharmacy_id=p_pharmacy_id);
end $$;
revoke all on function public.lookup_loyalty_card(uuid,text) from public, anon;
grant execute on function public.lookup_loyalty_card(uuid,text) to authenticated;

-- <<< END 0009_loyalty_foundation.sql


--
-- >>> BEGIN 0010_loyalty_policy.sql
-- Source: supabase/migrations/0010_loyalty_policy.sql
--
-- ЧЕРНОВИК: настройки директора, не подключены к кассе. До production требуется
-- тестирование RLS, скидок и возвратов, правовая проверка и интеграция.
create table if not exists public.loyalty_policies (
  pharmacy_id uuid primary key references public.pharmacies(id) on delete cascade,
  org_id uuid not null references public.organizations(id) on delete cascade,
  default_scope text not null check (default_scope in ('branch','network')),
  discount_mode text not null check (discount_mode in ('fixed','tiered')),
  fixed_basis_points integer not null check (fixed_basis_points between 0 and 10000),
  tiers jsonb not null check (jsonb_typeof(tiers) = 'array'),
  revision bigint not null default 1 check (revision >= 1),
  updated_by uuid not null references public.staff_profiles(id) on delete cascade,
  updated_at timestamptz not null default clock_timestamp()
);
alter table public.loyalty_policies enable row level security;
revoke all on public.loyalty_policies from public, anon, authenticated;
grant select on public.loyalty_policies to authenticated;
drop policy if exists loyalty_policy_director_select on public.loyalty_policies;
create policy loyalty_policy_director_select on public.loyalty_policies
  for select to authenticated using (public.expense_director_has_access(org_id, pharmacy_id));

-- 100 базисных пунктов = 1%. Порог — количество завершённых предыдущих покупок.
-- p_expected_revision: 0 для создания, текущая ревизия для изменения.
create or replace function public.set_loyalty_policy(
  p_pharmacy_id uuid, p_default_scope text, p_mode text,
  p_fixed_basis_points integer, p_tiers jsonb, p_expected_revision bigint
) returns bigint language plpgsql security definer set search_path = public, pg_temp as $$
declare
  v_staff public.staff_profiles;
  v_tier jsonb;
  v_min integer;
  v_rate integer;
  v_seen integer[] := '{}';
  v_revision bigint;
begin
  select s.* into v_staff from public.staff_profiles s
    where s.user_id=auth.uid() and s.is_active and s.deleted_at is null and s.role='director' limit 1;
  if v_staff.id is null or not public.expense_director_has_access(v_staff.org_id, p_pharmacy_id) then
    raise exception 'loyalty policy access denied' using errcode='42501';
  end if;
  if p_default_scope is null or p_default_scope not in ('branch','network')
      or p_mode is null or p_mode not in ('fixed','tiered')
      or p_fixed_basis_points is null or p_fixed_basis_points not between 0 and 10000
      or p_expected_revision is null or p_expected_revision < 0
      or p_tiers is null or jsonb_typeof(p_tiers) <> 'array' then
    raise exception 'invalid policy' using errcode='22023';
  end if;
  if jsonb_array_length(p_tiers) > 30
      or (p_mode = 'fixed' and jsonb_array_length(p_tiers) <> 0)
      or (p_mode = 'tiered' and p_fixed_basis_points <> 0) then
    raise exception 'invalid policy tiers' using errcode='22023';
  end if;
  for v_tier in select value from jsonb_array_elements(p_tiers) loop
    if jsonb_typeof(v_tier) <> 'object'
       or jsonb_typeof(v_tier -> 'minimum_purchases') is distinct from 'number'
       or jsonb_typeof(v_tier -> 'basis_points') is distinct from 'number'
       or (v_tier ->> 'minimum_purchases') !~ '^(0|[1-9][0-9]{0,6})$'
       or (v_tier ->> 'basis_points') !~ '^(0|[1-9][0-9]{0,4})$' then
      raise exception 'invalid policy tier' using errcode='22023';
    end if;
    v_min := (v_tier ->> 'minimum_purchases')::integer;
    v_rate := (v_tier ->> 'basis_points')::integer;
    if v_rate > 10000 or v_min = any(v_seen) then
      raise exception 'invalid policy tier' using errcode='22023';
    end if;
    v_seen := array_append(v_seen, v_min);
  end loop;
  if p_expected_revision = 0 then
    insert into public.loyalty_policies(pharmacy_id,org_id,default_scope,discount_mode,fixed_basis_points,tiers,updated_by)
    values(p_pharmacy_id,v_staff.org_id,p_default_scope,p_mode,p_fixed_basis_points,p_tiers,v_staff.id)
    on conflict (pharmacy_id) do nothing returning revision into v_revision;
  else
    update public.loyalty_policies set default_scope=p_default_scope, discount_mode=p_mode,
      fixed_basis_points=p_fixed_basis_points, tiers=p_tiers, updated_by=v_staff.id,
      updated_at=clock_timestamp(), revision=revision+1
    where pharmacy_id=p_pharmacy_id and org_id=v_staff.org_id and revision=p_expected_revision
    returning revision into v_revision;
  end if;
  if v_revision is null then raise exception 'loyalty policy revision conflict' using errcode='40001'; end if;
  return v_revision;
end $$;
revoke all on function public.set_loyalty_policy(uuid,text,text,integer,jsonb,bigint) from public, anon;
grant execute on function public.set_loyalty_policy(uuid,text,text,integer,jsonb,bigint) to authenticated;

-- <<< END 0010_loyalty_policy.sql


--
-- >>> BEGIN 0011_loyalty_reissue.sql
-- Source: supabase/migrations/0011_loyalty_reissue.sql
--
-- Черновик восстановления карточки. До включения в приложении требуются
-- проверка процесса идентификации, интеграционные тесты и юридическая оценка.
alter table public.loyalty_card_tokens add column if not exists version bigint not null default 1;

-- Резервируем все использованные хэши: старый код не должен ожить после
-- второго перевыпуска или регистрации другой карточки. Уникальный индекс
-- обеспечивает атомарность даже при параллельных запросах.
create table if not exists public.loyalty_used_tokens (
  token_digest bytea primary key check (octet_length(token_digest)=32),
  customer_id uuid not null references public.loyalty_customers(id) on delete cascade,
  first_version bigint not null check (first_version >= 1),
  recorded_at timestamptz not null default clock_timestamp()
);
alter table public.loyalty_used_tokens enable row level security;
revoke all on public.loyalty_used_tokens from public, anon, authenticated;
insert into public.loyalty_used_tokens(token_digest,customer_id,first_version)
  select token_digest,customer_id,version from public.loyalty_card_tokens
  on conflict (token_digest) do nothing;

create or replace function public.reserve_loyalty_token()
returns trigger language plpgsql security definer set search_path=public, pg_temp as $$
begin
  if tg_op='UPDATE' then
    if new.token_digest=old.token_digest then return new; end if;
  end if;
  insert into public.loyalty_used_tokens(token_digest,customer_id,first_version)
    values (new.token_digest,new.customer_id,new.version);
  return new;
end $$;
revoke all on function public.reserve_loyalty_token() from public, anon, authenticated;
drop trigger if exists trg_reserve_loyalty_token on public.loyalty_card_tokens;
create trigger trg_reserve_loyalty_token before insert or update of token_digest
  on public.loyalty_card_tokens for each row execute function public.reserve_loyalty_token();

-- Аудит не содержит имён, телефона, паспорта или исходного QR.
create table if not exists public.loyalty_card_reissues (
  request_id uuid primary key,
  customer_id uuid not null references public.loyalty_customers(id) on delete cascade,
  actor_staff_id uuid not null references public.staff_profiles(id) on delete cascade,
  new_token_digest bytea not null check (octet_length(new_token_digest)=32),
  new_version bigint not null check (new_version >= 2),
  occurred_at timestamptz not null default clock_timestamp()
);
alter table public.loyalty_card_reissues enable row level security;
revoke all on public.loyalty_card_reissues from public, anon, authenticated;

-- Директор видит только версию и состояние; не видит старый QR или хэш.
create or replace function public.loyalty_card_status(p_customer_id uuid)
returns table(version bigint, revoked boolean)
language plpgsql stable security definer set search_path=public, pg_temp as $$
declare v_staff public.staff_profiles;
begin
  select s.* into v_staff from public.staff_profiles s
   where s.user_id=auth.uid() and s.is_active and s.deleted_at is null and s.role='director' limit 1;
  if v_staff.id is null or not exists (
    select 1 from public.loyalty_customers c
    where c.id=p_customer_id and c.org_id=v_staff.org_id
      and public.expense_director_has_access(c.org_id,c.home_pharmacy_id)
  ) then raise exception 'loyalty access denied' using errcode='42501'; end if;
  return query select t.version, (t.revoked_at is not null)
    from public.loyalty_card_tokens t where t.customer_id=p_customer_id;
end $$;
revoke all on function public.loyalty_card_status(uuid) from public, anon;
grant execute on function public.loyalty_card_status(uuid) to authenticated;

-- p_identity_checked означает только отметку сотрудника; автоматической
-- проверки паспорта или номера телефона она НЕ выполняет.
create or replace function public.reissue_loyalty_card(
  p_customer_id uuid, p_request_id uuid, p_expected_version bigint,
  p_new_qr text, p_identity_checked boolean
) returns jsonb
language plpgsql security definer set search_path=public, pg_temp as $$
declare
  v_staff public.staff_profiles;
  v_token public.loyalty_card_tokens;
  v_event public.loyalty_card_reissues;
  v_digest bytea;
  v_new_version bigint;
begin
  select s.* into v_staff from public.staff_profiles s
   where s.user_id=auth.uid() and s.is_active and s.deleted_at is null and s.role='director' limit 1;
  if v_staff.id is null or not exists (
    select 1 from public.loyalty_customers c
    where c.id=p_customer_id and c.org_id=v_staff.org_id
      and public.expense_director_has_access(c.org_id,c.home_pharmacy_id)
  ) then raise exception 'loyalty access denied' using errcode='42501'; end if;
  if p_request_id is null or p_expected_version is null or p_expected_version < 1
      or p_identity_checked is distinct from true or p_new_qr is null
      or p_new_qr !~ '^darmoncust:v1:[0-9a-f]{32}$' then
    raise exception 'invalid reissue request' using errcode='22023';
  end if;
  v_digest := pg_catalog.sha256(convert_to(p_new_qr,'UTF8'));
  -- Последовательность повторов и параллельных перевыпусков одной карты.
  select * into v_token from public.loyalty_card_tokens where customer_id=p_customer_id for update;
  if v_token.customer_id is null then raise exception 'card not found' using errcode='P0002'; end if;
  select * into v_event from public.loyalty_card_reissues where request_id=p_request_id;
  if v_event.request_id is not null then
    if v_event.customer_id <> p_customer_id or v_event.actor_staff_id <> v_staff.id
        or v_event.new_token_digest <> v_digest or v_event.new_version <> p_expected_version + 1 then
      raise exception 'reissue id conflict' using errcode='23505';
    end if;
    return jsonb_build_object('status',case when v_token.version=v_event.new_version then 'duplicate' else 'superseded' end,
      'version',v_event.new_version);
  end if;
  if v_token.version <> p_expected_version then raise exception 'card version conflict' using errcode='40001'; end if;
  if v_token.token_digest = v_digest then raise exception 'new code must differ' using errcode='22023'; end if;
  if v_token.version = 9223372036854775807 then raise exception 'card version limit' using errcode='22003'; end if;
  v_new_version := v_token.version + 1;
  update public.loyalty_card_tokens set token_digest=v_digest, version=v_new_version, revoked_at=null
    where customer_id=p_customer_id;
  insert into public.loyalty_card_reissues(request_id, customer_id, actor_staff_id, new_token_digest, new_version)
    values(p_request_id,p_customer_id,v_staff.id,v_digest,v_new_version);
  return jsonb_build_object('status','created','version',v_new_version);
end $$;
revoke all on function public.reissue_loyalty_card(uuid,uuid,bigint,text,boolean) from public, anon;
grant execute on function public.reissue_loyalty_card(uuid,uuid,bigint,text,boolean) to authenticated;

-- <<< END 0011_loyalty_reissue.sql


--
-- >>> BEGIN 0012_expense_classification.sql
-- Source: supabase/migrations/0012_expense_classification.sql
--
-- Расширение журнала: старые записи остаются неклассифицированными.
alter table public.pharmacy_expenses
  add column if not exists cash_flow_kind text not null default 'unclassified',
  add column if not exists period_month text;

alter table public.pharmacy_expenses add constraint pharmacy_expenses_kind_valid
  check (cash_flow_kind in ('unclassified','operating','loan_interest','principal_repayment',
    'borrowing_received','debt_repayment','debt_received'));
alter table public.pharmacy_expenses add constraint pharmacy_expenses_period_valid
  check (period_month is null or period_month ~ '^(000[1-9]|00[1-9][0-9]|0[1-9][0-9]{2}|[1-9][0-9]{3})-(0[1-9]|1[0-2])$');

-- Отдельное имя исключает неоднозначность перегрузки в PostgREST.
create or replace function public.create_pharmacy_expense_v2(
  p_id uuid, p_pharmacy_id uuid, p_category text, p_note text,
  p_amount_minor bigint, p_occurred_at timestamptz, p_kwh_text text, p_tariff_text text,
  p_cash_flow_kind text, p_period_month text
) returns text
language plpgsql security definer set search_path=public, pg_temp as $$
declare
  v_staff public.staff_profiles;
  v_existing public.pharmacy_expenses;
  v_inserted uuid;
  v_category text := btrim(p_category);
  v_note text := coalesce(btrim(p_note), '');
begin
  select s.* into v_staff from public.staff_profiles s
  where s.user_id=auth.uid() and s.is_active and s.deleted_at is null and s.role='director'
    and public.expense_director_has_access(s.org_id, p_pharmacy_id)
  limit 1;
  if v_staff.id is null then raise exception 'expense access denied' using errcode='42501'; end if;
  if p_id is null or p_occurred_at is null or v_category is null
      or char_length(v_category) not between 1 and 100 or char_length(v_note)>500
      or p_amount_minor is null or p_amount_minor<=0
      or (p_kwh_text is null) <> (p_tariff_text is null)
      or char_length(p_kwh_text)>32 or char_length(p_tariff_text)>32
      or p_cash_flow_kind is null or p_cash_flow_kind not in
        ('unclassified','operating','loan_interest','principal_repayment','borrowing_received','debt_repayment','debt_received')
      or (p_period_month is not null and p_period_month !~ '^(000[1-9]|00[1-9][0-9]|0[1-9][0-9]{2}|[1-9][0-9]{3})-(0[1-9]|1[0-2])$') then
    raise exception 'invalid expense fields' using errcode='22023';
  end if;
  insert into public.pharmacy_expenses(id,org_id,pharmacy_id,created_by,category,note,amount_minor,occurred_at,
    kwh_text,tariff_text,cash_flow_kind,period_month)
  values(p_id,v_staff.org_id,p_pharmacy_id,v_staff.id,v_category,v_note,p_amount_minor,p_occurred_at,
    p_kwh_text,p_tariff_text,p_cash_flow_kind,p_period_month)
  on conflict (id) do nothing returning id into v_inserted;
  if v_inserted is not null then return 'created'; end if;
  select * into v_existing from public.pharmacy_expenses where id=p_id;
  if v_existing.org_id=v_staff.org_id and v_existing.pharmacy_id=p_pharmacy_id
      and v_existing.created_by=v_staff.id and v_existing.category=v_category and v_existing.note=v_note
      and v_existing.amount_minor=p_amount_minor and v_existing.occurred_at=p_occurred_at
      and v_existing.kwh_text is not distinct from p_kwh_text
      and v_existing.tariff_text is not distinct from p_tariff_text
      and v_existing.cash_flow_kind=p_cash_flow_kind
      and v_existing.period_month is not distinct from p_period_month then return 'duplicate'; end if;
  raise exception 'expense id conflict' using errcode='23505';
end $$;
revoke all on function public.create_pharmacy_expense_v2(uuid,uuid,text,text,bigint,timestamptz,text,text,text,text) from public, anon;
grant execute on function public.create_pharmacy_expense_v2(uuid,uuid,text,text,bigint,timestamptz,text,text,text,text) to authenticated;

-- Старый клиент не должен подтверждать чужую классификацию как свою: его
-- повторы сравниваются с явными значениями unclassified/null через v2.
create or replace function public.create_pharmacy_expense(
  p_id uuid, p_pharmacy_id uuid, p_category text, p_note text,
  p_amount_minor bigint, p_occurred_at timestamptz,
  p_kwh_text text default null, p_tariff_text text default null
) returns text
language sql security definer set search_path=public, pg_temp as $$
  select public.create_pharmacy_expense_v2(p_id,p_pharmacy_id,p_category,p_note,
    p_amount_minor,p_occurred_at,p_kwh_text,p_tariff_text,'unclassified',null)
$$;
revoke all on function public.create_pharmacy_expense(uuid,uuid,text,text,bigint,timestamptz,text,text) from public, anon;
grant execute on function public.create_pharmacy_expense(uuid,uuid,text,text,bigint,timestamptz,text,text) to authenticated;

-- <<< END 0012_expense_classification.sql


--
-- >>> BEGIN 0013_expense_bound_author.sql
-- Source: supabase/migrations/0013_expense_bound_author.sql
--
-- Токен и локальная сессия могут расходиться при переключении аккаунта.
-- Создание с ожидаемым автором не должно записать операцию от другого сотрудника.
create or replace function public.create_pharmacy_expense_v3(
  p_id uuid, p_pharmacy_id uuid, p_category text, p_note text,
  p_amount_minor bigint, p_occurred_at timestamptz, p_kwh_text text, p_tariff_text text,
  p_cash_flow_kind text, p_period_month text, p_expected_staff_id uuid
) returns text
language plpgsql security definer set search_path=public, pg_temp as $$
begin
  if p_expected_staff_id is null or not exists (
    select 1 from public.staff_profiles s where s.id=p_expected_staff_id and s.user_id=auth.uid()
      and s.role='director' and s.is_active and s.deleted_at is null
      and public.expense_director_has_access(s.org_id,p_pharmacy_id)
  ) then raise exception 'expense author mismatch' using errcode='42501'; end if;
  -- v2 выбирает из нескольких профилей; убеждаемся, что он выберет именно
  -- этот профиль. Неоднозначность блокируется, а не назначает другого автора.
  if (select count(*) from public.staff_profiles s where s.user_id=auth.uid()
      and s.role='director' and s.is_active and s.deleted_at is null
      and public.expense_director_has_access(s.org_id,p_pharmacy_id)) <> 1 then
    raise exception 'ambiguous expense author' using errcode='42501';
  end if;
  return public.create_pharmacy_expense_v2(p_id,p_pharmacy_id,p_category,p_note,
    p_amount_minor,p_occurred_at,p_kwh_text,p_tariff_text,p_cash_flow_kind,p_period_month);
end $$;
revoke all on function public.create_pharmacy_expense_v3(uuid,uuid,text,text,bigint,timestamptz,text,text,text,text,uuid) from public, anon;
grant execute on function public.create_pharmacy_expense_v3(uuid,uuid,text,text,bigint,timestamptz,text,text,text,text,uuid) to authenticated;

-- Явная привязка и для чтения: токен другого директора не используется при
-- устаревшей локальной сессии, даже если у обоих есть доступ к организации.
create or replace function public.fetch_pharmacy_expenses_v3(
  p_pharmacy_id uuid, p_expected_staff_id uuid, p_after_id uuid, p_limit integer
) returns setof public.pharmacy_expenses
language plpgsql stable security definer set search_path=public, pg_temp as $$
declare v_org uuid;
begin
  select s.org_id into v_org from public.staff_profiles s
  where s.id=p_expected_staff_id and s.user_id=auth.uid() and s.role='director'
    and s.is_active and s.deleted_at is null and public.expense_director_has_access(s.org_id,p_pharmacy_id);
  if v_org is null then raise exception 'expense author mismatch' using errcode='42501'; end if;
  if p_limit is null or p_limit not between 1 and 200 then
    raise exception 'invalid page size' using errcode='22023';
  end if;
  return query select e.* from public.pharmacy_expenses e
  where e.org_id=v_org and e.pharmacy_id=p_pharmacy_id and (p_after_id is null or e.id>p_after_id)
  order by e.id limit p_limit;
end $$;
revoke all on function public.fetch_pharmacy_expenses_v3(uuid,uuid,uuid,integer) from public, anon;
grant execute on function public.fetch_pharmacy_expenses_v3(uuid,uuid,uuid,integer) to authenticated;

-- <<< END 0013_expense_bound_author.sql


--
-- >>> BEGIN 0014_loyalty_lookup_audit.sql
-- Source: supabase/migrations/0014_loyalty_lookup_audit.sql
--
-- Ограничение поисков и минимальный аудит. Не хранить QR, имена, телефоны,
-- паспортные данные, состав покупок или историю заболеваний в этих таблицах.
create table public.loyalty_lookup_limits (
  staff_id uuid not null references public.staff_profiles(id) on delete cascade,
  minute_start timestamptz not null,
  attempts integer not null check(attempts between 1 and 30),
  primary key(staff_id, minute_start)
);
create index idx_loyalty_lookup_limits_time on public.loyalty_lookup_limits(minute_start);
create table public.loyalty_lookup_audit (
  id bigint generated always as identity primary key,
  staff_id uuid not null references public.staff_profiles(id) on delete cascade,
  pharmacy_id uuid not null references public.pharmacies(id) on delete cascade,
  customer_id uuid references public.loyalty_customers(id) on delete set null,
  found boolean not null,
  occurred_at timestamptz not null default clock_timestamp()
);
create index idx_loyalty_lookup_audit_time on public.loyalty_lookup_audit(occurred_at);
alter table public.loyalty_lookup_limits enable row level security;
alter table public.loyalty_lookup_audit enable row level security;
revoke all on public.loyalty_lookup_limits, public.loyalty_lookup_audit from public,anon,authenticated;
revoke all on sequence public.loyalty_lookup_audit_id_seq from public,anon,authenticated;

-- Удаляет технические счётчики старше двух дней и журнал старше 90 дней.
-- Доступна только владельцу БД/привилегированной задаче, не API-клиентам.
create or replace function public.cleanup_loyalty_lookup_audit() returns void
language plpgsql security definer set search_path=public,pg_temp as $$
begin
  delete from public.loyalty_lookup_limits where minute_start < clock_timestamp()-interval '2 days';
  delete from public.loyalty_lookup_audit where occurred_at < clock_timestamp()-interval '90 days';
end $$;
revoke all on function public.cleanup_loyalty_lookup_audit() from public,anon,authenticated;

create or replace function public.lookup_loyalty_card(p_pharmacy_id uuid,p_qr_code text)
returns table(customer_id uuid,first_name text,last_name text,phone_last4 text,verification_required boolean)
language plpgsql volatile security definer set search_path=public,pg_temp as $$
declare
  v_staff public.staff_profiles;
  v_customer public.loyalty_customers;
  v_window timestamptz := date_trunc('minute',clock_timestamp());
  v_attempt integer;
begin
  select s.* into v_staff from public.staff_profiles s
  where s.user_id=auth.uid() and s.is_active and s.deleted_at is null limit 1;
  if v_staff.id is null or v_staff.role not in ('director','manager','pharmacist','cashier')
      or not exists (select 1 from public.pharmacies p join public.organizations o on o.id=p.org_id
           where p.id=p_pharmacy_id and p.org_id=v_staff.org_id and p.is_active and p.deleted_at is null and o.is_active)
      or (v_staff.role <> 'director' and v_staff.pharmacy_id is distinct from p_pharmacy_id) then
    raise exception 'loyalty access denied' using errcode='42501';
  end if;
  if p_qr_code is null or p_qr_code !~ '^darmoncust:v1:[0-9a-f]{32}$' then
    raise exception 'invalid loyalty code' using errcode='22023';
  end if;
  insert into public.loyalty_lookup_limits(staff_id,minute_start,attempts)
    values(v_staff.id,v_window,1)
    on conflict (staff_id,minute_start) do update set attempts=loyalty_lookup_limits.attempts+1
      where loyalty_lookup_limits.attempts<30
    returning attempts into v_attempt;
  if v_attempt is null then raise exception 'loyalty lookup rate limited' using errcode='P0001'; end if;
  select c.* into v_customer
    from public.loyalty_card_tokens t join public.loyalty_customers c on c.id=t.customer_id
    where t.token_digest=pg_catalog.sha256(convert_to(p_qr_code,'UTF8')) and t.revoked_at is null
      and c.org_id=v_staff.org_id and (c.card_scope='network' or c.home_pharmacy_id=p_pharmacy_id);
  insert into public.loyalty_lookup_audit(staff_id,pharmacy_id,customer_id,found)
    values(v_staff.id,p_pharmacy_id,v_customer.id,v_customer.id is not null);
  if v_customer.id is not null then
    return query select v_customer.id,v_customer.first_name,v_customer.last_name,right(v_customer.phone,4),true;
  end if;
end $$;
revoke all on function public.lookup_loyalty_card(uuid,text) from public,anon;
grant execute on function public.lookup_loyalty_card(uuid,text) to authenticated;

-- <<< END 0014_loyalty_lookup_audit.sql


--
-- >>> BEGIN 0015_expense_catalog_sync.sql
-- Source: supabase/migrations/0015_expense_catalog_sync.sql
--
-- Branch-scoped expense catalog and electricity defaults.
-- No customer/medical data is stored here. Client access is through narrowly
-- scoped RPCs; tables have RLS enabled and no direct authenticated grants.

create table if not exists public.pharmacy_expense_categories (
  id uuid primary key,
  org_id uuid not null references public.organizations(id) on delete cascade,
  pharmacy_id uuid not null references public.pharmacies(id) on delete cascade,
  name text not null check (char_length(btrim(name)) between 1 and 100),
  normalized_name text not null,
  is_active boolean not null default true,
  created_by uuid not null references public.staff_profiles(id),
  updated_by uuid not null references public.staff_profiles(id),
  created_at timestamptz not null default clock_timestamp(),
  updated_at timestamptz not null default clock_timestamp(),
  constraint pharmacy_expense_categories_normalized_valid
    check (normalized_name = lower(btrim(name)) and char_length(normalized_name) between 1 and 100),
  constraint pharmacy_expense_categories_branch_name_unique
    unique (org_id, pharmacy_id, normalized_name)
);
create index if not exists idx_pharmacy_expense_categories_branch
  on public.pharmacy_expense_categories(org_id, pharmacy_id, is_active, updated_at desc);

create table if not exists public.pharmacy_electricity_settings (
  org_id uuid not null references public.organizations(id) on delete cascade,
  pharmacy_id uuid not null references public.pharmacies(id) on delete cascade,
  tariff_text text not null,
  updated_by uuid not null references public.staff_profiles(id),
  updated_at timestamptz not null default clock_timestamp(),
  primary key (org_id, pharmacy_id),
  constraint pharmacy_electricity_tariff_valid check (
    char_length(tariff_text) between 1 and 32
    and tariff_text ~ '^[0-9]+([.,][0-9]{1,4})?$'
    and replace(tariff_text, ',', '.')::numeric > 0
    and replace(tariff_text, ',', '.')::numeric <= 1000000
  )
);

alter table public.pharmacy_expense_categories enable row level security;
alter table public.pharmacy_electricity_settings enable row level security;
revoke all on public.pharmacy_expense_categories, public.pharmacy_electricity_settings from public, anon, authenticated;

-- Upsert is idempotent by stable category id and by normalized branch/name.
-- If two offline devices independently create the same label, the server returns
-- the one canonical row rather than duplicating it. Rename collisions are rejected.
create or replace function public.upsert_pharmacy_expense_category_v1(
  p_expected_staff_id uuid, p_pharmacy_id uuid, p_id uuid,
  p_name text, p_is_active boolean
) returns setof public.pharmacy_expense_categories
language plpgsql security definer set search_path = public, pg_temp as $$
declare
  v_staff public.staff_profiles;
  v_name text := btrim(p_name);
  v_normalized text := lower(btrim(p_name));
  v_row public.pharmacy_expense_categories;
begin
  select s.* into v_staff from public.staff_profiles s
  where s.id = p_expected_staff_id and s.user_id = auth.uid()
    and s.is_active and s.deleted_at is null and s.role = 'director'
    and public.expense_director_has_access(s.org_id, p_pharmacy_id);
  if v_staff.id is null then
    raise exception 'expense catalog access denied' using errcode = '42501';
  end if;
  if p_id is null or p_is_active is null or v_name is null
      or char_length(v_name) not between 1 and 100 then
    raise exception 'invalid expense category' using errcode = '22023';
  end if;

  update public.pharmacy_expense_categories
  set name = v_name, normalized_name = v_normalized, is_active = p_is_active,
      updated_by = v_staff.id, updated_at = clock_timestamp()
  where id = p_id and org_id = v_staff.org_id and pharmacy_id = p_pharmacy_id
  returning * into v_row;
  if found then return next v_row; return; end if;

  insert into public.pharmacy_expense_categories(
    id, org_id, pharmacy_id, name, normalized_name, is_active, created_by, updated_by
  ) values (
    p_id, v_staff.org_id, p_pharmacy_id, v_name, v_normalized, p_is_active, v_staff.id, v_staff.id
  ) on conflict (org_id, pharmacy_id, normalized_name) do update
    set is_active = excluded.is_active,
        name = excluded.name,
        updated_by = excluded.updated_by,
        updated_at = clock_timestamp()
  returning * into v_row;
  return next v_row;
end $$;
revoke all on function public.upsert_pharmacy_expense_category_v1(uuid,uuid,uuid,text,boolean) from public, anon;
grant execute on function public.upsert_pharmacy_expense_category_v1(uuid,uuid,uuid,text,boolean) to authenticated;

create or replace function public.fetch_pharmacy_expense_categories_v1(
  p_expected_staff_id uuid, p_pharmacy_id uuid
) returns setof public.pharmacy_expense_categories
language plpgsql stable security definer set search_path = public, pg_temp as $$
declare v_staff public.staff_profiles;
begin
  select s.* into v_staff from public.staff_profiles s
  where s.id = p_expected_staff_id and s.user_id = auth.uid()
    and s.is_active and s.deleted_at is null and s.role = 'director'
    and public.expense_director_has_access(s.org_id, p_pharmacy_id);
  if v_staff.id is null then
    raise exception 'expense catalog access denied' using errcode = '42501';
  end if;
  return query select c.* from public.pharmacy_expense_categories c
    where c.org_id = v_staff.org_id and c.pharmacy_id = p_pharmacy_id
    order by c.created_at, c.id;
end $$;
revoke all on function public.fetch_pharmacy_expense_categories_v1(uuid,uuid) from public, anon;
grant execute on function public.fetch_pharmacy_expense_categories_v1(uuid,uuid) to authenticated;

create or replace function public.upsert_pharmacy_electricity_settings_v1(
  p_expected_staff_id uuid, p_pharmacy_id uuid, p_tariff_text text
) returns setof public.pharmacy_electricity_settings
language plpgsql security definer set search_path = public, pg_temp as $$
declare
  v_staff public.staff_profiles;
  v_tariff text := btrim(p_tariff_text);
  v_row public.pharmacy_electricity_settings;
begin
  select s.* into v_staff from public.staff_profiles s
  where s.id = p_expected_staff_id and s.user_id = auth.uid()
    and s.is_active and s.deleted_at is null and s.role = 'director'
    and public.expense_director_has_access(s.org_id, p_pharmacy_id);
  if v_staff.id is null then
    raise exception 'electricity settings access denied' using errcode = '42501';
  end if;
  if v_tariff is null or char_length(v_tariff) not between 1 and 32
      or v_tariff !~ '^[0-9]+([.,][0-9]{1,4})?$'
      or replace(v_tariff, ',', '.')::numeric <= 0
      or replace(v_tariff, ',', '.')::numeric > 1000000 then
    raise exception 'invalid electricity tariff' using errcode = '22023';
  end if;
  insert into public.pharmacy_electricity_settings(org_id, pharmacy_id, tariff_text, updated_by)
  values (v_staff.org_id, p_pharmacy_id, v_tariff, v_staff.id)
  on conflict (org_id, pharmacy_id) do update
    set tariff_text = excluded.tariff_text, updated_by = excluded.updated_by,
        updated_at = clock_timestamp()
  returning * into v_row;
  return next v_row;
end $$;
revoke all on function public.upsert_pharmacy_electricity_settings_v1(uuid,uuid,text) from public, anon;
grant execute on function public.upsert_pharmacy_electricity_settings_v1(uuid,uuid,text) to authenticated;

create or replace function public.fetch_pharmacy_electricity_settings_v1(
  p_expected_staff_id uuid, p_pharmacy_id uuid
) returns setof public.pharmacy_electricity_settings
language plpgsql stable security definer set search_path = public, pg_temp as $$
declare v_staff public.staff_profiles;
begin
  select s.* into v_staff from public.staff_profiles s
  where s.id = p_expected_staff_id and s.user_id = auth.uid()
    and s.is_active and s.deleted_at is null and s.role = 'director'
    and public.expense_director_has_access(s.org_id, p_pharmacy_id);
  if v_staff.id is null then
    raise exception 'electricity settings access denied' using errcode = '42501';
  end if;
  return query select e.* from public.pharmacy_electricity_settings e
    where e.org_id = v_staff.org_id and e.pharmacy_id = p_pharmacy_id;
end $$;
revoke all on function public.fetch_pharmacy_electricity_settings_v1(uuid,uuid) from public, anon;
grant execute on function public.fetch_pharmacy_electricity_settings_v1(uuid,uuid) to authenticated;

-- <<< END 0015_expense_catalog_sync.sql


--
-- >>> BEGIN 0016_loyalty_pos_summary.sql
-- Source: supabase/migrations/0016_loyalty_pos_summary.sql
--
-- Client-card POS integration (no item-level history and no customer id in sales).
-- The QR is a random opaque token; no passport/date-of-birth/gender is collected.

-- Compatibility-first rollout: keep the legacy registration overload and legacy
-- columns during the client migration window. Dropping them here would destroy
-- live customer data and would make an older APK fail immediately. A later,
-- separately reviewed cleanup migration may remove them after all clients are
-- upgraded and a data-retention decision is approved.

create or replace function public.register_loyalty_customer(
  p_id uuid, p_home_pharmacy_id uuid, p_first_name text, p_last_name text,
  p_phone text, p_scope text, p_qr_code text, p_consent boolean
) returns text language plpgsql security definer set search_path=public,pg_temp as $$
declare
  v_staff public.staff_profiles;
  v_existing public.loyalty_customers;
  v_inserted uuid;
  v_first text := btrim(p_first_name);
  v_last text := btrim(p_last_name);
  v_phone text := btrim(p_phone);
  v_hash bytea;
begin
  select s.* into v_staff from public.staff_profiles s
    where s.user_id=auth.uid() and s.is_active and s.deleted_at is null and s.role='director' limit 1;
  if v_staff.id is null or not public.expense_director_has_access(v_staff.org_id,p_home_pharmacy_id) then
    raise exception 'loyalty access denied' using errcode='42501';
  end if;
  if p_id is null or p_consent is distinct from true or v_first is null or v_last is null
      or char_length(v_first) not between 1 and 100 or char_length(v_last) not between 1 and 100
      or v_phone is null or v_phone !~ '^\+?[0-9]{7,15}$'
      or p_scope is null or p_scope not in ('branch','network')
      or p_qr_code is null or p_qr_code !~ '^darmoncust:v1:[0-9a-f]{32}$' then
    raise exception 'invalid loyalty fields' using errcode='22023';
  end if;
  v_hash := pg_catalog.sha256(convert_to(p_qr_code,'UTF8'));
  insert into public.loyalty_customers(id,org_id,home_pharmacy_id,created_by,first_name,last_name,phone,card_scope,consent_recorded_at)
    values(p_id,v_staff.org_id,p_home_pharmacy_id,v_staff.id,v_first,v_last,v_phone,p_scope,clock_timestamp())
    on conflict(id) do nothing returning id into v_inserted;
  if v_inserted is not null then
    insert into public.loyalty_card_tokens(customer_id,token_digest) values(p_id,v_hash);
    return 'created';
  end if;
  select * into v_existing from public.loyalty_customers where id=p_id;
  if v_existing.org_id=v_staff.org_id and v_existing.home_pharmacy_id=p_home_pharmacy_id
      and v_existing.created_by=v_staff.id and v_existing.first_name=v_first and v_existing.last_name=v_last
      and v_existing.phone=v_phone and v_existing.card_scope=p_scope and exists(
        select 1 from public.loyalty_card_tokens t where t.customer_id=p_id and t.token_digest=v_hash and t.revoked_at is null
      ) then return 'duplicate'; end if;
  raise exception 'loyalty id conflict' using errcode='23505';
end $$;
revoke all on function public.register_loyalty_customer(uuid,uuid,text,text,text,text,text,boolean) from public,anon;
grant execute on function public.register_loyalty_customer(uuid,uuid,text,text,text,text,text,boolean) to authenticated;

-- The director-configurable fixed rate may never exceed 15% in this release.
alter table public.loyalty_policies drop constraint if exists loyalty_policies_fixed_basis_points_check;
alter table public.loyalty_policies add constraint loyalty_policies_fixed_basis_points_check
  check(fixed_basis_points between 0 and 1500);

-- Only monthly aggregates are queryable; no item names or receipt IDs are stored here.
create table if not exists public.loyalty_monthly_totals(
  customer_id uuid not null references public.loyalty_customers(id) on delete cascade,
  pharmacy_id uuid not null references public.pharmacies(id) on delete cascade,
  month_start date not null,
  purchase_count bigint not null default 0 check(purchase_count>=0),
  purchase_amount_minor bigint not null default 0 check(purchase_amount_minor>=0),
  primary key(customer_id,pharmacy_id,month_start)
);
create table if not exists public.loyalty_accrual_dedup(
  operation_id uuid primary key,
  customer_id uuid not null references public.loyalty_customers(id) on delete cascade,
  pharmacy_id uuid not null references public.pharmacies(id) on delete cascade,
  month_start date not null,
  created_at timestamptz not null default clock_timestamp()
);
alter table public.loyalty_monthly_totals enable row level security;
alter table public.loyalty_accrual_dedup enable row level security;
revoke all on public.loyalty_monthly_totals,public.loyalty_accrual_dedup from public,anon,authenticated;

create or replace function public.get_loyalty_checkout_quote_v1(
  p_expected_staff_id uuid,p_pharmacy_id uuid,p_qr_code text
) returns table(customer_id uuid,first_name text,last_name text,phone_last4 text,card_scope text,
  discount_basis_points integer,policy_revision bigint)
language plpgsql volatile security definer set search_path=public,pg_temp as $$
declare
  v_staff public.staff_profiles;
  v_customer public.loyalty_customers;
  v_policy public.loyalty_policies;
  v_window timestamptz:=date_trunc('minute',clock_timestamp());
  v_attempt integer;
begin
  select s.* into v_staff from public.staff_profiles s
   where s.id=p_expected_staff_id and s.user_id=auth.uid() and s.is_active and s.deleted_at is null;
  if v_staff.id is null or v_staff.role not in ('director','manager','pharmacist','cashier')
      or not exists(select 1 from public.pharmacies p join public.organizations o on o.id=p.org_id
        where p.id=p_pharmacy_id and p.org_id=v_staff.org_id and p.is_active and p.deleted_at is null and o.is_active)
      or (v_staff.role<>'director' and v_staff.pharmacy_id is distinct from p_pharmacy_id) then
    raise exception 'loyalty access denied' using errcode='42501';
  end if;
  if p_qr_code is null or p_qr_code !~ '^darmoncust:v1:[0-9a-f]{32}$' then
    raise exception 'invalid loyalty code' using errcode='22023';
  end if;
  insert into public.loyalty_lookup_limits(staff_id,minute_start,attempts) values(v_staff.id,v_window,1)
    on conflict(staff_id,minute_start) do update set attempts=loyalty_lookup_limits.attempts+1
      where loyalty_lookup_limits.attempts<30 returning attempts into v_attempt;
  if v_attempt is null then raise exception 'loyalty lookup rate limited' using errcode='P0001'; end if;
  select c.* into v_customer from public.loyalty_card_tokens t join public.loyalty_customers c on c.id=t.customer_id
    where t.token_digest=pg_catalog.sha256(convert_to(p_qr_code,'UTF8')) and t.revoked_at is null
      and c.org_id=v_staff.org_id and (c.card_scope='network' or c.home_pharmacy_id=p_pharmacy_id);
  insert into public.loyalty_lookup_audit(staff_id,pharmacy_id,customer_id,found)
    values(v_staff.id,p_pharmacy_id,v_customer.id,v_customer.id is not null);
  if v_customer.id is null then return; end if;
  select * into v_policy from public.loyalty_policies p where p.pharmacy_id=p_pharmacy_id and p.org_id=v_staff.org_id;
  if not found or v_policy.discount_mode<>'fixed' then
    raise exception 'loyalty policy unavailable for card scope' using errcode='P0001';
  end if;
  return query select v_customer.id,v_customer.first_name,v_customer.last_name,right(v_customer.phone,4),
    v_customer.card_scope,v_policy.fixed_basis_points,v_policy.revision;
end $$;
revoke all on function public.get_loyalty_checkout_quote_v1(uuid,uuid,text) from public,anon;
grant execute on function public.get_loyalty_checkout_quote_v1(uuid,uuid,text) to authenticated;

-- Idempotent, restricted accrual: receives amount/date/branch only, never sale items.
create or replace function public.record_loyalty_monthly_accrual_v1(
  p_expected_staff_id uuid,p_pharmacy_id uuid,p_customer_id uuid,p_operation_id uuid,
  p_occurred_at timestamptz,p_amount_minor bigint
) returns text language plpgsql volatile security definer set search_path=public,pg_temp as $$
declare
  v_staff public.staff_profiles;
  v_customer public.loyalty_customers;
  v_month date;
  v_inserted uuid;
  v_sale public.sales;
begin
  select s.* into v_staff from public.staff_profiles s
   where s.id=p_expected_staff_id and s.user_id=auth.uid() and s.is_active and s.deleted_at is null;
  if v_staff.id is null or v_staff.role not in ('director','manager','pharmacist','cashier')
      or not exists(select 1 from public.pharmacies p where p.id=p_pharmacy_id and p.org_id=v_staff.org_id and p.is_active)
      or (v_staff.role<>'director' and v_staff.pharmacy_id is distinct from p_pharmacy_id) then
    raise exception 'loyalty accrual access denied' using errcode='42501';
  end if;
  if p_operation_id is null or p_occurred_at is null or p_amount_minor is null or p_amount_minor<0 then
    raise exception 'invalid loyalty accrual' using errcode='22023';
  end if;
  -- operation_id is the sale UUID, but this RPC is separate from sale sync and
  -- stores no line items. A late/offline sale waits until the head is present.
  select * into v_sale from public.sales s where s.id=p_operation_id and s.pharmacy_id=p_pharmacy_id;
  if v_sale.id is null then raise exception 'sale head not synced yet' using errcode='40001'; end if;
  if round(v_sale.total_amount*100)::bigint<>p_amount_minor
      or abs(extract(epoch from (v_sale.occurred_at-p_occurred_at)))>300 then
    raise exception 'loyalty aggregate does not match sale' using errcode='22023';
  end if;
  select * into v_customer from public.loyalty_customers c where c.id=p_customer_id and c.org_id=v_staff.org_id;
  if v_customer.id is null or (v_customer.card_scope='branch' and v_customer.home_pharmacy_id<>p_pharmacy_id) then
    raise exception 'loyalty customer not valid for pharmacy' using errcode='42501';
  end if;
  v_month:=date_trunc('month',p_occurred_at at time zone 'Asia/Dushanbe')::date;
  insert into public.loyalty_accrual_dedup(operation_id,customer_id,pharmacy_id,month_start)
    values(p_operation_id,p_customer_id,p_pharmacy_id,v_month) on conflict(operation_id) do nothing returning operation_id into v_inserted;
  if v_inserted is null then
    if exists(select 1 from public.loyalty_accrual_dedup d where d.operation_id=p_operation_id
      and d.customer_id=p_customer_id and d.pharmacy_id=p_pharmacy_id and d.month_start=v_month) then return 'duplicate'; end if;
    raise exception 'loyalty operation id conflict' using errcode='23505';
  end if;
  insert into public.loyalty_monthly_totals(customer_id,pharmacy_id,month_start,purchase_count,purchase_amount_minor)
    values(p_customer_id,p_pharmacy_id,v_month,1,p_amount_minor)
    on conflict(customer_id,pharmacy_id,month_start) do update set
      purchase_count=loyalty_monthly_totals.purchase_count+1,
      purchase_amount_minor=loyalty_monthly_totals.purchase_amount_minor+excluded.purchase_amount_minor;
  return 'recorded';
end $$;
revoke all on function public.record_loyalty_monthly_accrual_v1(uuid,uuid,uuid,uuid,timestamptz,bigint) from public,anon;
grant execute on function public.record_loyalty_monthly_accrual_v1(uuid,uuid,uuid,uuid,timestamptz,bigint) to authenticated;

-- No receipt/item history. Only directors get branch or network month aggregates.
create or replace function public.get_loyalty_monthly_summary_v1(
  p_expected_staff_id uuid,p_pharmacy_id uuid,p_customer_id uuid,p_limit integer default 24
) returns table(month_start date,purchase_count bigint,purchase_amount_minor bigint)
language plpgsql stable security definer set search_path=public,pg_temp as $$
declare v_staff public.staff_profiles; v_customer public.loyalty_customers;
begin
  select s.* into v_staff from public.staff_profiles s where s.id=p_expected_staff_id
    and s.user_id=auth.uid() and s.is_active and s.deleted_at is null and s.role='director';
  if v_staff.id is null or not public.expense_director_has_access(v_staff.org_id,p_pharmacy_id) then
    raise exception 'loyalty history is director-only' using errcode='42501';
  end if;
  if p_limit is null or p_limit not between 1 and 60 then raise exception 'invalid history limit' using errcode='22023'; end if;
  select * into v_customer from public.loyalty_customers c where c.id=p_customer_id and c.org_id=v_staff.org_id
    and (c.card_scope='network' or c.home_pharmacy_id=p_pharmacy_id);
  if v_customer.id is null then raise exception 'loyalty customer not found' using errcode='42501'; end if;
  return query
  with monthly as (
    select t.month_start,sum(t.purchase_count)::bigint purchase_count,
      sum(t.purchase_amount_minor)::bigint amount_minor
    from public.loyalty_monthly_totals t where t.customer_id=v_customer.id
      and (v_customer.card_scope='network' or t.pharmacy_id=p_pharmacy_id)
    group by t.month_start
  ), refunds_by_sale as (
    select d.customer_id,d.pharmacy_id,d.month_start,s.id sale_id,s.total_amount,
      sum(r.total_amount) refunded
    from public.loyalty_accrual_dedup d join public.sales s on s.id=d.operation_id
      join public.sale_returns r on r.sale_id=s.id
    where d.customer_id=v_customer.id
      and (v_customer.card_scope='network' or d.pharmacy_id=p_pharmacy_id)
    group by d.customer_id,d.pharmacy_id,d.month_start,s.id,s.total_amount
  ), refunds_by_month as (
    select rb.month_start,sum(round(rb.refunded*100)::bigint) refunded_minor,
      count(*) filter(where rb.refunded>=rb.total_amount)::bigint fully_returned
    from refunds_by_sale rb group by rb.month_start
  )
  select m.month_start,greatest(0,m.purchase_count-coalesce(r.fully_returned,0)),
    greatest(0,m.amount_minor-coalesce(r.refunded_minor,0))
  from monthly m left join refunds_by_month r on r.month_start=m.month_start
  order by m.month_start desc limit p_limit;
end $$;
revoke all on function public.get_loyalty_monthly_summary_v1(uuid,uuid,uuid,integer) from public,anon;
grant execute on function public.get_loyalty_monthly_summary_v1(uuid,uuid,uuid,integer) to authenticated;

-- <<< END 0016_loyalty_pos_summary.sql


--
-- >>> BEGIN 0017_security_hardening.sql
-- Source: supabase/migrations/0017_security_hardening.sql
--
-- =============================================================================
-- Dorukhona 0017: security hardening and partition-safe grants
--
-- This migration is intentionally additive and does not delete business data.
-- It closes direct anonymous access to maintenance functions and applies RLS to
-- every current/future fact partition. The parent-table policies remain the
-- source of the business rules; child policies prevent direct partition access
-- from bypassing them.
-- =============================================================================

-- -----------------------------------------------------------------------------
-- 1. Secure one fact partition.
--    This is an internal helper called by ensure_monthly_partitions().
-- -----------------------------------------------------------------------------
create or replace function public.fn_secure_fact_partition(p_partition regclass)
returns void
language plpgsql
security definer
set search_path = pg_catalog, public, pg_temp
as $$
declare
  v_schema text;
  v_name text;
  v_parent text;
begin
  select n.nspname, c.relname
    into v_schema, v_name
  from pg_class c
  join pg_namespace n on n.oid = c.relnamespace
  where c.oid = p_partition;

  if v_schema <> 'public' or v_name is null then
    raise exception 'unsupported partition';
  end if;

  select parent.relname
    into v_parent
  from pg_inherits i
  join pg_class child on child.oid = i.inhrelid
  join pg_class parent on parent.oid = i.inhparent
  join pg_namespace child_ns on child_ns.oid = child.relnamespace
  where i.inhrelid = p_partition
    and child_ns.nspname = 'public';

  if v_parent is null or v_parent not in ('sales', 'sale_items', 'stock_movements') then
    raise exception 'unsupported fact partition: %', v_name;
  end if;

  execute format('alter table public.%I enable row level security', v_name);
  execute format('alter table public.%I force row level security', v_name);

  -- No anonymous access to fact partitions. Authenticated access remains
  -- narrowly granted and is always filtered by the policies below.
  execute format('revoke all on table public.%I from anon', v_name);
  execute format('revoke all on table public.%I from authenticated', v_name);
  execute format('grant select on table public.%I to authenticated', v_name);

  if v_parent = 'sales' then
    execute format('grant insert, update on table public.%I to authenticated', v_name);

    execute format('drop policy if exists sales_partition_select on public.%I', v_name);
    execute format(
      'create policy sales_partition_select on public.%I for select to authenticated using (public.can_read_pharmacy(pharmacy_id))',
      v_name
    );

    execute format('drop policy if exists sales_partition_insert on public.%I', v_name);
    execute format(
      'create policy sales_partition_insert on public.%I for insert to authenticated with check (public.can_read_pharmacy(pharmacy_id) and cashier_id = public.my_staff_id())',
      v_name
    );

    execute format('drop policy if exists sales_partition_update on public.%I', v_name);
    execute format(
      'create policy sales_partition_update on public.%I for update to authenticated using (public.can_write_stock(pharmacy_id)) with check (public.can_write_stock(pharmacy_id))',
      v_name
    );
  elsif v_parent = 'sale_items' then
    execute format('grant insert on table public.%I to authenticated', v_name);

    execute format('drop policy if exists sale_items_partition_select on public.%I', v_name);
    execute format(
      'create policy sale_items_partition_select on public.%I for select to authenticated using (public.can_read_pharmacy(pharmacy_id))',
      v_name
    );

    execute format('drop policy if exists sale_items_partition_insert on public.%I', v_name);
    execute format(
      'create policy sale_items_partition_insert on public.%I for insert to authenticated with check (public.can_read_pharmacy(pharmacy_id) and exists (select 1 from public.sales s where s.id = sale_id and s.occurred_at = public.%I.occurred_at and s.pharmacy_id = public.%I.pharmacy_id and s.cashier_id = public.my_staff_id()))',
      v_name, v_name, v_name
    );
  else
    -- stock_movements is append-only for clients. Only SELECT is granted;
    -- inserts are performed by the atomic server RPC/Worker with service_role.
    execute format('drop policy if exists stock_movements_partition_select on public.%I', v_name);
    execute format(
      'create policy stock_movements_partition_select on public.%I for select to authenticated using (public.can_read_pharmacy(pharmacy_id))',
      v_name
    );
  end if;

  execute format('grant all on table public.%I to service_role', v_name);
end $$;

-- Apply to every existing child, including *_default.
do $$
declare
  v_partition regclass;
begin
  for v_partition in
    select i.inhrelid::regclass
    from pg_inherits i
    join pg_class parent on parent.oid = i.inhparent
    join pg_namespace parent_ns on parent_ns.oid = parent.relnamespace
    where parent_ns.nspname = 'public'
      and parent.relname in ('sales', 'sale_items', 'stock_movements')
    order by i.inhrelid::regclass::text
  loop
    perform public.fn_secure_fact_partition(v_partition);
  end loop;
end $$;

-- -----------------------------------------------------------------------------
-- 2. Ensure future partitions receive the same protection.
-- -----------------------------------------------------------------------------
create or replace function public.ensure_monthly_partitions(p_behind int default 1, p_ahead int default 3)
returns void
language plpgsql
security definer
set search_path = public, pg_temp
as $$
declare
  v_tables text[] := array['sales','sale_items','stock_movements'];
  v_tbl text;
  v_month date;
  v_start date;
  v_end date;
  v_child text;
  v_partition regclass;
begin
  if p_behind is null or p_ahead is null or p_behind not between 0 and 24 or p_ahead not between 1 and 24 then
    raise exception 'partition horizon is out of range' using errcode = '22023';
  end if;

  v_start := (date_trunc('month', now() at time zone 'utc') - make_interval(months => p_behind))::date;
  v_end := (date_trunc('month', now() at time zone 'utc') + make_interval(months => p_ahead + 1))::date;

  foreach v_tbl in array v_tables loop
    v_month := v_start;
    while v_month < v_end loop
      v_child := v_tbl || '_' || to_char(v_month, 'YYYY_MM');
      execute format(
        'create table if not exists public.%I partition of public.%I for values from (%L) to (%L)',
        v_child, v_tbl, v_month, (v_month + interval '1 month')::date
      );
      v_partition := to_regclass(format('public.%I', v_child));
      perform public.fn_secure_fact_partition(v_partition);
      v_month := (v_month + interval '1 month')::date;
    end loop;

    v_child := v_tbl || '_default';
    if to_regclass(format('public.%I', v_child)) is null then
      execute format('create table public.%I partition of public.%I default', v_child, v_tbl);
    end if;
    v_partition := to_regclass(format('public.%I', v_child));
    perform public.fn_secure_fact_partition(v_partition);
  end loop;
end $$;

-- Internal/cron-only function. service_role is retained for controlled server
-- maintenance; public clients must not be able to create partitions.
revoke all on function public.ensure_monthly_partitions(integer, integer) from public, anon, authenticated;
grant execute on function public.ensure_monthly_partitions(integer, integer) to service_role;
revoke all on function public.fn_secure_fact_partition(regclass) from public, anon, authenticated, service_role;

-- -----------------------------------------------------------------------------
-- 3. Narrow SECURITY DEFINER execution privileges.
-- -----------------------------------------------------------------------------
-- RLS predicates need these two helpers for authenticated queries, but anon
-- must not call them as a public API.
revoke all on function public.can_read_pharmacy(uuid) from public, anon;
revoke all on function public.can_write_stock(uuid) from public, anon;
grant execute on function public.can_read_pharmacy(uuid), public.can_write_stock(uuid) to authenticated;

-- Bootstrap is a user-facing authenticated operation with its own auth.uid()
-- check. It must never be callable by anon.
revoke all on function public.bootstrap_organization(uuid,text,uuid,text,text,text) from public, anon;
grant execute on function public.bootstrap_organization(uuid,text,uuid,text,text,text) to authenticated;

-- Trigger and maintenance helpers are not RPC endpoints.
revoke all on function public.fn_after_stock_movement() from public, anon, authenticated;
revoke all on function public.fn_audit_changes() from public, anon, authenticated;
revoke all on function public.fn_track_price_change() from public, anon, authenticated;
revoke all on function public.fn_recalc_inventory(uuid,uuid) from public, anon, authenticated;
revoke all on function public.fn_recalc_pairs(jsonb) from public, anon, authenticated;
revoke all on function public.fn_prune_snapshots(integer) from public, anon, authenticated;
revoke all on function public.fn_storage_usage(uuid) from public, anon, authenticated;
revoke all on function public.fn_me() from public, anon;
grant execute on function public.fn_me() to authenticated;

-- Catalog manifest is intentionally public, but explicitly rather than through
-- the default PUBLIC function privilege.
revoke all on function public.fn_catalog_manifest() from public;
grant execute on function public.fn_catalog_manifest() to anon, authenticated, service_role;

-- -----------------------------------------------------------------------------
-- 4. Prevent direct anonymous table access to fact data and internal tables.
-- -----------------------------------------------------------------------------
revoke all on public.processed_operations from anon, authenticated;
revoke all on public.sync_conflicts from anon, authenticated;
revoke all on public.audit_log from anon, authenticated;

comment on function public.fn_secure_fact_partition(regclass) is
  'Internal helper: enables RLS and installs policies on a sales/sale_items/stock_movements child partition.';
comment on function public.ensure_monthly_partitions(integer, integer) is
  'Cron/service maintenance only. Validates horizon and secures every created child partition.';

-- <<< END 0017_security_hardening.sql


--
-- >>> BEGIN 0018_atomic_sync.sql
-- Source: supabase/migrations/0018_atomic_sync.sql
--
-- =============================================================================
-- Dorukhona 0018: authenticated atomic sync contract
--
-- All client sale/return/stock operations go through one SECURITY DEFINER
-- transaction. The caller is identified by auth.uid(); org/pharmacy/role are
-- derived from staff_profiles, never trusted from the request body.
--
-- The operation is inserted into processed_operations before side effects. If
-- a concurrent retry wins the unique key, it returns the stored result. If the
-- transaction fails, the marker rolls back together with all side effects.
-- =============================================================================

create or replace function public.apply_sync_operation_v1(p_operation jsonb)
returns jsonb
language plpgsql
security definer
set search_path = public, pg_temp
as $$
declare
  v_user_id uuid := auth.uid();
  v_staff public.staff_profiles;
  v_operation_id uuid;
  v_type text;
  v_payload jsonb;
  v_sale jsonb;
  v_item jsonb;
  v_items jsonb;
  v_pharmacy_id uuid;
  v_client_uuid uuid;
  v_occurred_at timestamptz;
  v_sale_id uuid;
  v_return_id uuid;
  v_target_id uuid;
  v_target_user_id uuid;
  v_medicine_id uuid;
  v_batch_id uuid;
  v_qty numeric;
  v_price numeric;
  v_purchase_price numeric;
  v_discount numeric;
  v_total numeric;
  v_subtotal numeric;
  v_total_discount numeric;
  v_payment_method public.payment_method;
  v_result jsonb;
  v_duplicate_result jsonb;
  v_inserted boolean;
  v_row_count integer;
begin
  if v_user_id is null then
    raise exception 'not_authenticated' using errcode = '42501';
  end if;
  if p_operation is null or jsonb_typeof(p_operation) <> 'object' then
    raise exception 'invalid_sync_operation' using errcode = '22023';
  end if;

  v_type := nullif(btrim(p_operation ->> 'type'), '');
  v_payload := coalesce(p_operation -> 'payload', '{}'::jsonb);
  v_client_uuid := nullif(p_operation ->> 'client_uuid', '')::uuid;
  if v_client_uuid is null or v_type is null or jsonb_typeof(v_payload) <> 'object' then
    raise exception 'invalid_sync_operation_fields' using errcode = '22023';
  end if;

  select s.* into v_staff
  from public.staff_profiles s
  where s.user_id = v_user_id
    and s.is_active
    and s.deleted_at is null
  order by s.created_at
  limit 1;
  if v_staff.id is null then
    raise exception 'staff_profile_not_found' using errcode = '42501';
  end if;

  -- Reserve the idempotency key before any business side effect.
  insert into public.processed_operations(
    client_uuid, op_type, pharmacy_id, device_uuid, staff_id, result
  ) values (
    v_client_uuid, v_type, null,
    nullif(left(coalesce(p_operation ->> 'device_id', v_payload ->> 'device_id'), 128), ''),
    v_staff.id,
    jsonb_build_object('status', 'processing', 'client_uuid', v_client_uuid)
  ) on conflict (client_uuid) do nothing;

  if not found then
    select result into v_duplicate_result
    from public.processed_operations
    where client_uuid = v_client_uuid;
    return jsonb_build_object(
      'status', 'duplicate',
      'client_uuid', v_client_uuid,
      'result', coalesce(v_duplicate_result, '{}'::jsonb)
    );
  end if;

  if v_type = 'sale' then
    v_sale := v_payload -> 'sale';
    v_items := v_payload -> 'items';
    if v_sale is null or jsonb_typeof(v_sale) <> 'object'
       or v_items is null or jsonb_typeof(v_items) <> 'array'
       or jsonb_array_length(v_items) = 0 then
      raise exception 'sale_requires_head_and_items' using errcode = '22023';
    end if;

    v_pharmacy_id := nullif(v_sale ->> 'pharmacy_id', '')::uuid;
    if v_pharmacy_id is null then
      raise exception 'sale_pharmacy_required' using errcode = '22023';
    end if;
    if not exists (
      select 1 from public.pharmacies p
      where p.id = v_pharmacy_id and p.org_id = v_staff.org_id
        and p.is_active and p.deleted_at is null
    ) or (v_staff.role::text <> 'director' and v_staff.pharmacy_id is distinct from v_pharmacy_id) then
      raise exception 'sale_pharmacy_access_denied' using errcode = '42501';
    end if;
    if nullif(v_sale ->> 'cashier_id', '') is not null
       and (v_sale ->> 'cashier_id')::uuid <> v_staff.id then
      raise exception 'sale_cashier_mismatch' using errcode = '42501';
    end if;

    v_occurred_at := coalesce(
      nullif(v_sale ->> 'occurred_at', '')::timestamptz,
      nullif(p_operation ->> 'occurred_at', '')::timestamptz
    );
    if v_occurred_at is null then
      raise exception 'sale_occurred_at_required' using errcode = '22023';
    end if;
    if nullif(v_sale ->> 'total_amount', '') is null then
      raise exception 'sale_total_required' using errcode = '22023';
    end if;

    v_total := (v_sale ->> 'total_amount')::numeric;
    v_total_discount := coalesce(nullif(v_sale ->> 'discount_amount', '')::numeric, 0);
    v_subtotal := coalesce(nullif(v_sale ->> 'subtotal', '')::numeric, v_total + v_total_discount);
    if v_total < 0 or v_total_discount < 0 or v_subtotal < 0 then
      raise exception 'sale_amounts_invalid' using errcode = '22023';
    end if;
    v_payment_method := coalesce(nullif(lower(v_sale ->> 'payment_method'), '')::public.payment_method, 'cash');
    v_sale_id := coalesce(nullif(v_sale ->> 'id', '')::uuid, gen_random_uuid());

    insert into public.sales(
      id, client_uuid, pharmacy_id, cashier_id, shift_id, receipt_no,
      subtotal, total_discount, total_amount, payment_method,
      note, device_uuid, occurred_at
    ) values (
      v_sale_id, v_client_uuid, v_pharmacy_id, v_staff.id,
      nullif(v_sale ->> 'shift_id', '')::uuid,
      nullif(left(v_sale ->> 'receipt_no', 160), ''),
      v_subtotal, v_total_discount, v_total, v_payment_method,
      nullif(left(v_sale ->> 'note', 1000), ''),
      nullif(left(coalesce(v_sale ->> 'device_id', p_operation ->> 'device_id'), 128), ''),
      v_occurred_at
    );

    for v_item in select value from jsonb_array_elements(v_items) loop
      v_medicine_id := nullif(v_item ->> 'medicine_id', '')::uuid;
      v_qty := nullif(v_item ->> 'quantity', '')::numeric;
      v_price := coalesce(nullif(v_item ->> 'price_at_sale', '')::numeric, 0);
      v_purchase_price := coalesce(nullif(v_item ->> 'purchase_price', '')::numeric, 0);
      v_discount := coalesce(nullif(v_item ->> 'discount', '')::numeric, 0);
      if v_medicine_id is null or v_qty is null or v_qty <= 0
         or v_price < 0 or v_purchase_price < 0 or v_discount < 0 then
        raise exception 'sale_item_invalid' using errcode = '22023';
      end if;
      v_batch_id := nullif(v_item ->> 'batch_id', '')::uuid;

      insert into public.sale_items(
        id, sale_id, pharmacy_id, occurred_at, medicine_id, batch_id,
        medicine_name, quantity, price_at_sale, purchase_price, discount
      ) values (
        coalesce(nullif(v_item ->> 'id', '')::uuid, gen_random_uuid()),
        v_sale_id, v_pharmacy_id, v_occurred_at, v_medicine_id, v_batch_id,
        left(coalesce(nullif(v_item ->> 'medicine_name', ''), v_medicine_id::text), 220),
        v_qty, v_price, v_purchase_price, v_discount
      );

      insert into public.stock_movements(
        client_uuid, pharmacy_id, medicine_id, batch_id, movement_type,
        qty_delta, unit_cost, retail_price, ref_type, ref_id,
        reason, created_by, device_uuid, occurred_at
      ) values (
        v_client_uuid, v_pharmacy_id, v_medicine_id, v_batch_id, 'sale',
        -v_qty, v_purchase_price, v_price, 'sale', v_sale_id,
        'продажа', v_staff.id,
        nullif(left(coalesce(v_sale ->> 'device_id', p_operation ->> 'device_id'), 128), ''),
        v_occurred_at
      );
    end loop;

    v_result := jsonb_build_object(
      'status', 'applied', 'client_uuid', v_client_uuid,
      'server_id', v_sale_id, 'pharmacy_id', v_pharmacy_id
    );

  elsif v_type in ('stock_receipt', 'write_off', 'stocktake') then
    if v_staff.role::text not in ('director', 'manager', 'pharmacist') then
      raise exception 'stock_operation_role_denied' using errcode = '42501';
    end if;
    v_pharmacy_id := nullif(coalesce(v_payload ->> 'pharmacy_id', v_payload -> 'sale' ->> 'pharmacy_id'), '')::uuid;
    v_medicine_id := nullif(v_payload ->> 'medicine_id', '')::uuid;
    v_qty := nullif(v_payload ->> 'quantity_delta', '')::numeric;
    if v_pharmacy_id is null or v_medicine_id is null or v_qty is null then
      raise exception 'stock_operation_fields_required' using errcode = '22023';
    end if;
    if not exists (
      select 1 from public.pharmacies p
      where p.id = v_pharmacy_id and p.org_id = v_staff.org_id
        and p.is_active and p.deleted_at is null
    ) or (v_staff.role::text <> 'director' and v_staff.pharmacy_id is distinct from v_pharmacy_id) then
      raise exception 'stock_pharmacy_access_denied' using errcode = '42501';
    end if;
    if v_type = 'stock_receipt' then
      if v_qty <= 0 then raise exception 'receipt_quantity_must_be_positive' using errcode = '22023'; end if;
    elsif v_type = 'write_off' then
      if v_qty > 0 then v_qty := -v_qty; end if;
      if v_qty = 0 then raise exception 'write_off_quantity_must_be_nonzero' using errcode = '22023'; end if;
    elsif v_qty = 0 then
      -- A stocktake with no delta is a valid idempotent no-op. It still gets
      -- recorded in processed_operations, but must not create a zero movement.
      v_result := jsonb_build_object(
        'status', 'applied', 'client_uuid', v_client_uuid,
        'pharmacy_id', v_pharmacy_id, 'no_op', true
      );
    end if;
    if v_result is null then
      v_occurred_at := coalesce(
        nullif(v_payload ->> 'occurred_at', '')::timestamptz,
        nullif(p_operation ->> 'occurred_at', '')::timestamptz,
        clock_timestamp()
      );

      insert into public.stock_movements(
        client_uuid, pharmacy_id, medicine_id, movement_type, qty_delta,
        unit_cost, retail_price, ref_type, reason, created_by, device_uuid, occurred_at
      ) values (
        v_client_uuid, v_pharmacy_id, v_medicine_id,
        case when v_type = 'stock_receipt' then 'receipt' else v_type end::public.movement_type,
        v_qty,
        nullif(v_payload ->> 'purchase_price', '')::numeric,
        nullif(v_payload ->> 'retail_price', '')::numeric,
        'sync', left(coalesce(v_payload ->> 'reason', v_type), 300), v_staff.id,
        nullif(left(p_operation ->> 'device_id', 128), ''), v_occurred_at
      );
      v_result := jsonb_build_object(
        'status', 'applied', 'client_uuid', v_client_uuid,
        'pharmacy_id', v_pharmacy_id
      );
    end if;

  elsif v_type = 'sale_return' then
    if v_staff.role::text not in ('director', 'manager', 'pharmacist', 'cashier') then
      raise exception 'return_role_denied' using errcode = '42501';
    end if;
    v_pharmacy_id := nullif(v_payload ->> 'pharmacy_id', '')::uuid;
    v_return_id := nullif(v_payload ->> 'return_id', '')::uuid;
    v_items := v_payload -> 'items';
    if v_pharmacy_id is null or v_return_id is null or v_items is null
       or jsonb_typeof(v_items) <> 'array' or jsonb_array_length(v_items) = 0 then
      raise exception 'return_fields_required' using errcode = '22023';
    end if;
    if not exists (
      select 1 from public.pharmacies p
      where p.id = v_pharmacy_id and p.org_id = v_staff.org_id
        and p.is_active and p.deleted_at is null
    ) or (v_staff.role::text <> 'director' and v_staff.pharmacy_id is distinct from v_pharmacy_id) then
      raise exception 'return_pharmacy_access_denied' using errcode = '42501';
    end if;
    if nullif(v_payload ->> 'sale_id', '') is not null and not exists (
      select 1 from public.sales s
      where s.id = (v_payload ->> 'sale_id')::uuid and s.pharmacy_id = v_pharmacy_id
    ) then
      raise exception 'return_sale_not_found' using errcode = '23503';
    end if;
    v_occurred_at := coalesce(
      nullif(v_payload ->> 'occurred_at', '')::timestamptz,
      nullif(p_operation ->> 'occurred_at', '')::timestamptz,
      clock_timestamp()
    );
    v_payment_method := coalesce(nullif(lower(v_payload ->> 'payment_method'), '')::public.payment_method, 'cash');
    insert into public.sale_returns(
      id, client_uuid, sale_id, pharmacy_id, cashier_id, shift_id,
      total_amount, payment_method, reason, device_uuid, occurred_at
    ) values (
      v_return_id, v_client_uuid, nullif(v_payload ->> 'sale_id', '')::uuid,
      v_pharmacy_id, v_staff.id, nullif(v_payload ->> 'shift_id', '')::uuid,
      coalesce(nullif(v_payload ->> 'total_amount', '')::numeric, 0), v_payment_method,
      left(nullif(v_payload ->> 'reason', ''), 300),
      nullif(left(p_operation ->> 'device_id', 128), ''), v_occurred_at
    );

    for v_item in select value from jsonb_array_elements(v_items) loop
      v_medicine_id := nullif(v_item ->> 'medicine_id', '')::uuid;
      v_qty := nullif(v_item ->> 'quantity', '')::numeric;
      if v_medicine_id is null or v_qty is null or v_qty <= 0 then
        raise exception 'return_item_invalid' using errcode = '22023';
      end if;
      v_batch_id := nullif(v_item ->> 'batch_id', '')::uuid;
      insert into public.sale_return_items(
        id, return_id, pharmacy_id, medicine_id, batch_id, quantity, price_at_sale
      ) values (
        coalesce(nullif(v_item ->> 'id', '')::uuid, gen_random_uuid()),
        v_return_id, v_pharmacy_id, v_medicine_id, v_batch_id, v_qty,
        coalesce(nullif(v_item ->> 'price_at_sale', '')::numeric, 0)
      );
      insert into public.stock_movements(
        client_uuid, pharmacy_id, medicine_id, batch_id, movement_type,
        qty_delta, retail_price, ref_type, ref_id, reason, created_by,
        device_uuid, occurred_at
      ) values (
        v_client_uuid, v_pharmacy_id, v_medicine_id, v_batch_id, 'return',
        v_qty, nullif(v_item ->> 'price_at_sale', '')::numeric,
        'return', v_return_id, 'возврат покупателя', v_staff.id,
        nullif(left(p_operation ->> 'device_id', 128), ''), v_occurred_at
      );
    end loop;
    v_result := jsonb_build_object(
      'status', 'applied', 'client_uuid', v_client_uuid,
      'server_id', v_return_id, 'pharmacy_id', v_pharmacy_id
    );

  elsif v_type = 'staff_upsert' then
    if v_staff.role::text <> 'director' then
      raise exception 'staff_write_role_denied' using errcode = '42501';
    end if;
    v_target_user_id := nullif(v_payload ->> 'user_id', '')::uuid;
    v_pharmacy_id := nullif(v_payload ->> 'pharmacy_id', '')::uuid;
    if v_target_user_id is null or v_pharmacy_id is null
       or nullif(btrim(v_payload ->> 'full_name'), '') is null then
      raise exception 'staff_fields_required' using errcode = '22023';
    end if;
    if not exists (select 1 from auth.users u where u.id = v_target_user_id) then
      raise exception 'auth_user_not_found' using errcode = '23503';
    end if;
    if not exists (
      select 1 from public.pharmacies p
      where p.id = v_pharmacy_id and p.org_id = v_staff.org_id and p.is_active and p.deleted_at is null
    ) then
      raise exception 'staff_pharmacy_access_denied' using errcode = '42501';
    end if;
    if lower(coalesce(v_payload ->> 'role', 'cashier')) = 'director' then
      raise exception 'staff_director_role_requires_owner_flow' using errcode = '42501';
    end if;
    v_target_id := coalesce(nullif(v_payload ->> 'id', '')::uuid, gen_random_uuid());
    insert into public.staff_profiles(
      id, user_id, org_id, pharmacy_id, full_name, role, phone, is_active, created_by
    ) values (
      v_target_id, v_target_user_id, v_staff.org_id, v_pharmacy_id,
      left(btrim(v_payload ->> 'full_name'), 160),
      lower(coalesce(v_payload ->> 'role', 'cashier'))::public.staff_role,
      nullif(left(v_payload ->> 'phone', 32), ''), true, v_staff.id
    ) on conflict (user_id) where deleted_at is null do update set
      org_id = excluded.org_id,
      pharmacy_id = excluded.pharmacy_id,
      full_name = excluded.full_name,
      role = excluded.role,
      phone = excluded.phone,
      is_active = true,
      deleted_at = null,
      updated_at = now();
    select s.id into v_target_id from public.staff_profiles s
    where s.user_id = v_target_user_id and s.deleted_at is null;
    v_result := jsonb_build_object(
      'status', 'applied', 'client_uuid', v_client_uuid,
      'server_id', v_target_id, 'pharmacy_id', v_pharmacy_id
    );

  else
    raise exception 'unsupported_sync_operation_type' using errcode = '22023';
  end if;

  update public.processed_operations
  set pharmacy_id = v_pharmacy_id,
      result = v_result,
      processed_at = clock_timestamp()
  where client_uuid = v_client_uuid;

  return v_result;
end $$;

revoke all on function public.apply_sync_operation_v1(jsonb) from public, anon;
grant execute on function public.apply_sync_operation_v1(jsonb) to authenticated, service_role;

-- -----------------------------------------------------------------------------
-- Stable cursor-based inventory pull.
-- -----------------------------------------------------------------------------
create or replace function public.pull_inventory_delta_v1(
  p_pharmacy_id uuid,
  p_after_updated_at timestamptz default null,
  p_after_id uuid default null,
  p_limit integer default 500
) returns jsonb
language plpgsql
volatile
security definer
set search_path = public, pg_temp
as $$
declare
  v_user_id uuid := auth.uid();
  v_staff public.staff_profiles;
  v_high_water timestamptz := clock_timestamp();
  v_rows jsonb := '[]'::jsonb;
  v_count integer := 0;
  v_has_more boolean := false;
  v_last_updated_at timestamptz;
  v_last_id uuid;
begin
  if v_user_id is null then raise exception 'not_authenticated' using errcode = '42501'; end if;
  if p_pharmacy_id is null or p_limit is null or p_limit not between 1 and 500 then
    raise exception 'invalid_pull_arguments' using errcode = '22023';
  end if;
  select s.* into v_staff from public.staff_profiles s
  where s.user_id = v_user_id and s.is_active and s.deleted_at is null
  order by s.created_at limit 1;
  if v_staff.id is null then raise exception 'staff_profile_not_found' using errcode = '42501'; end if;
  if not exists (
    select 1 from public.pharmacies p
    where p.id = p_pharmacy_id and p.org_id = v_staff.org_id
      and p.is_active and p.deleted_at is null
  ) or (v_staff.role::text <> 'director' and v_staff.pharmacy_id is distinct from p_pharmacy_id) then
    raise exception 'pull_pharmacy_access_denied' using errcode = '42501';
  end if;

  select count(*)::integer into v_count
  from public.inventory i
  where i.pharmacy_id = p_pharmacy_id
    and i.server_updated_at <= v_high_water
    and (
      p_after_updated_at is null
      or (i.server_updated_at, i.id) > (p_after_updated_at, coalesce(p_after_id, '00000000-0000-0000-0000-000000000000'::uuid))
    );
  v_has_more := v_count > p_limit;

  select coalesce(jsonb_agg(to_jsonb(page) order by page.server_updated_at, page.id), '[]'::jsonb)
    into v_rows
  from (
    select i.id, i.medicine_id, i.quantity, i.retail_price, i.purchase_price,
           i.min_threshold, i.server_updated_at
    from public.inventory i
    where i.pharmacy_id = p_pharmacy_id
      and i.server_updated_at <= v_high_water
      and (
        p_after_updated_at is null
        or (i.server_updated_at, i.id) > (p_after_updated_at, coalesce(p_after_id, '00000000-0000-0000-0000-000000000000'::uuid))
      )
    order by i.server_updated_at, i.id
    limit p_limit
  ) page;

  if jsonb_array_length(v_rows) > 0 then
    select (value ->> 'server_updated_at')::timestamptz, (value ->> 'id')::uuid
      into v_last_updated_at, v_last_id
    from jsonb_array_elements(v_rows) with ordinality as x(value, ord)
    order by ord desc limit 1;
  end if;

  return jsonb_build_object(
    'server_time', v_high_water,
    'inventory', v_rows,
    'has_more', v_has_more,
    'next_cursor', case when v_has_more and v_last_id is not null
      then v_last_updated_at::text || '|' || v_last_id::text else null end
  );
end $$;

revoke all on function public.pull_inventory_delta_v1(uuid,timestamptz,uuid,integer) from public, anon;
grant execute on function public.pull_inventory_delta_v1(uuid,timestamptz,uuid,integer) to authenticated, service_role;

comment on function public.apply_sync_operation_v1(jsonb) is
  'Authenticated atomic sale/return/stock/staff sync. Idempotency marker and all side effects share one transaction.';
comment on function public.pull_inventory_delta_v1(uuid,timestamptz,uuid,integer) is
  'Tenant-checked inventory delta with a stable (server_updated_at,id) cursor and a server high-water mark.';

-- <<< END 0018_atomic_sync.sql


--
-- >>> BEGIN 0019_secure_director_bootstrap_legal_consent.sql
-- Source: supabase/migrations/0019_secure_director_bootstrap_legal_consent.sql
--
-- =============================================================================
-- Дорухона / Dorukhona · 0019: secure director bootstrap + legal audit
--
-- The mobile onboarding flow is the only public path for creating an
-- organization. Keep the operation server-side, bind it to auth.uid(), require
-- the consent metadata written during signup, and retain a durable consent
-- record without granting clients direct table access.
-- =============================================================================

create table if not exists public.legal_consents (
  id                    uuid primary key default gen_random_uuid(),
  user_id               uuid not null references auth.users(id) on delete cascade,
  org_id                uuid references public.organizations(id) on delete set null,
  staff_id              uuid references public.staff_profiles(id) on delete set null,
  terms_version         text not null,
  privacy_version       text not null,
  client_consented_at   timestamptz not null,
  recorded_at           timestamptz not null default clock_timestamp(),
  source                text not null default 'android_director_registration'
);

create unique index if not exists uq_legal_consents_user_versions
  on public.legal_consents(user_id, terms_version, privacy_version);
create index if not exists idx_legal_consents_org
  on public.legal_consents(org_id, recorded_at desc);

alter table public.legal_consents enable row level security;
revoke all on public.legal_consents from public, anon, authenticated;

-- v2 is the only client-callable bootstrap entry point. It is deliberately a
-- new function name so the old six-argument overload can be disabled without
-- ambiguity in PostgREST.
create or replace function public.bootstrap_organization_v2(
    p_org_id              uuid,
    p_org_name            text,
    p_pharmacy_id         uuid,
    p_pharmacy_name       text,
    p_terms_version       text,
    p_privacy_version     text,
    p_legal_consent_at    timestamptz,
    p_address             text default null,
    p_director_name       text default null
)
returns jsonb
language plpgsql
security definer
set search_path = public, pg_temp
as $$
declare
    v_user_id             uuid := auth.uid();
    v_staff_id            uuid;
    v_org_id              uuid;
    v_pharm_id            uuid;
    v_existing_owner_id   uuid;
    v_existing_pharm_org uuid;
    v_meta                jsonb;
begin
    if v_user_id is null then
        raise exception 'not_authenticated' using errcode = '42501';
    end if;

    -- These versions are deployment-controlled values, not arbitrary text from
    -- a client. A future document revision must update this function and the
    -- app constants together.
    if p_terms_version is distinct from '1.0'
       or p_privacy_version is distinct from '1.1'
       or p_legal_consent_at is null then
        raise exception 'legal_consent_required' using errcode = '22023';
    end if;

    -- Signup metadata is set before the confirmation e-mail is sent. Requiring
    -- it here prevents a random authenticated account from calling bootstrap
    -- without having passed through the director consent step.
    select coalesce(u.raw_user_meta_data, '{}'::jsonb)
      into v_meta
      from auth.users u
     where u.id = v_user_id;

    if coalesce(v_meta ->> 'terms_version', '') <> p_terms_version
       or coalesce(v_meta ->> 'privacy_version', '') <> p_privacy_version
       or nullif(v_meta ->> 'legal_consent_at', '') is null then
        raise exception 'legal_consent_required' using errcode = '22023';
    end if;

    -- A confirmed account may retry after a timeout. If a profile already
    -- exists, return it and do not create a second organization.
    select s.id, s.org_id, s.pharmacy_id
      into v_staff_id, v_org_id, v_pharm_id
      from public.staff_profiles s
     where s.user_id = v_user_id
       and s.deleted_at is null
     order by s.created_at
     limit 1;

    if v_staff_id is not null then
        return jsonb_build_object(
            'created', false,
            'staff_id', v_staff_id,
            'org_id', v_org_id,
            'pharmacy_id', v_pharm_id
        );
    end if;

    if p_org_id is null or p_pharmacy_id is null then
        raise exception 'org_id_and_pharmacy_id_required' using errcode = '22023';
    end if;

    -- Never attach a new director to an organization owned by another user.
    -- UUID collision is unlikely, but this check is the actual tenant boundary.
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

    select o.id, o.owner_id
      into v_org_id, v_existing_owner_id
      from public.organizations o
     where o.id = p_org_id
     for update;

    if v_org_id is null then
        raise exception 'organization_create_failed' using errcode = 'P0001';
    end if;
    if v_existing_owner_id <> v_user_id then
        raise exception 'organization_owner_mismatch' using errcode = '42501';
    end if;

    -- A known pharmacy UUID must not be usable to join another tenant.
    insert into public.pharmacies (id, org_id, name, address)
    values (
        p_pharmacy_id,
        v_org_id,
        coalesce(nullif(trim(p_pharmacy_name), ''), 'Дорухона №1'),
        nullif(trim(p_address), '')
    )
    on conflict (id) do nothing;

    select p.id, p.org_id
      into v_pharm_id, v_existing_pharm_org
      from public.pharmacies p
     where p.id = p_pharmacy_id
     for update;

    if v_pharm_id is null then
        raise exception 'pharmacy_create_failed' using errcode = 'P0001';
    end if;
    if v_existing_pharm_org <> v_org_id then
        raise exception 'pharmacy_org_mismatch' using errcode = '42501';
    end if;

    insert into public.staff_profiles (
        user_id, org_id, pharmacy_id, full_name, role, is_active
    )
    values (
        v_user_id,
        v_org_id,
        v_pharm_id,
        coalesce(nullif(trim(p_director_name), ''), 'Директор'),
        'director',
        true
    )
    returning id into v_staff_id;

    insert into public.legal_consents (
        user_id,
        org_id,
        staff_id,
        terms_version,
        privacy_version,
        client_consented_at
    )
    values (
        v_user_id,
        v_org_id,
        v_staff_id,
        p_terms_version,
        p_privacy_version,
        p_legal_consent_at
    )
    on conflict (user_id, terms_version, privacy_version) do nothing;

    return jsonb_build_object(
        'created', true,
        'staff_id', v_staff_id,
        'org_id', v_org_id,
        'pharmacy_id', v_pharm_id
    );
end $$;

comment on function public.bootstrap_organization_v2(uuid, text, uuid, text, text, text, timestamptz, text, text) is
  'Secure director onboarding: binds auth.uid(), verifies signup legal metadata, creates one organization/branch/director atomically, and records legal consent.';

revoke all on function public.bootstrap_organization_v2(uuid, text, uuid, text, text, text, timestamptz, text, text) from public, anon;
grant execute on function public.bootstrap_organization_v2(uuid, text, uuid, text, text, text, timestamptz, text, text) to authenticated;

-- The old overload did not verify consent metadata and accepted an existing
-- organization id without checking its owner. Keep its definition for rollback
-- history, but make it unavailable to clients.
revoke all on function public.bootstrap_organization(uuid, text, uuid, text, text, text) from public, anon, authenticated;

DO $$
begin
  if to_regclass('public.legal_consents') is null then
    raise exception 'legal_consents table was not created';
  end if;
  if not exists (
    select 1 from pg_proc p
    join pg_namespace n on n.oid = p.pronamespace
    where n.nspname = 'public'
      and p.proname = 'bootstrap_organization_v2'
  ) then
    raise exception 'bootstrap_organization_v2 was not created';
  end if;
end $$;

-- <<< END 0019_secure_director_bootstrap_legal_consent.sql


--
-- >>> BEGIN 0020_catalog_derived_fields.sql
-- Source: supabase/migrations/0020_catalog_derived_fields.sql
--
-- =============================================================================
-- Дорухона / Dorukhona — Миграция 0020
-- Derived catalog fields used by Android category/OTC screens and publisher.
-- =============================================================================

alter table public.medicines
  add column if not exists category_key text not null default 'other',
  add column if not exists is_otc boolean not null default false,
  add column if not exists dose_mg numeric(14,4) not null default 0;

-- Existing rows predate the derived fields.  Preserve their established
-- prescription flag rather than treating every legacy row as OTC.
update public.medicines
   set is_otc = not is_prescription
 where is_otc is distinct from (not is_prescription);

alter table public.medicines
  alter column is_otc set default true;

create index if not exists idx_med_catalog_category
  on public.medicines(category_key, is_otc)
  where deleted_at is null and is_active;

comment on column public.medicines.category_key is
  'Stable symptom/category key generated by tools/catalog/categories.py.';
comment on column public.medicines.is_otc is
  'Derived OTC flag used for the no-prescription storefront; not a medical recommendation.';
comment on column public.medicines.dose_mg is
  'Largest parsed dose in mg for deterministic catalog sorting; zero means not parsed.';

-- <<< END 0020_catalog_derived_fields.sql


--
-- >>> BEGIN 0021_desktop_download_bucket.sql
-- Source: supabase/migrations/0021_desktop_download_bucket.sql
--
-- =============================================================================
-- Dorukhona / 0021: public desktop installer download
--
-- The repository is private, so a GitHub Release asset cannot be downloaded by
-- an unauthenticated Android DownloadManager. Keep the EXE in a dedicated
-- public bucket instead. Only the CI service secret can upload/replace it;
-- clients receive a read-only public URL and never receive service_role.
-- =============================================================================

do $$
begin
  if not exists (
    select 1 from information_schema.schemata where schema_name = 'storage'
  ) then
    raise notice 'storage schema is not available (local PostgreSQL); desktop bucket creation skipped';
    return;
  end if;

  insert into storage.buckets (
    id,
    name,
    public,
    file_size_limit,
    allowed_mime_types
  )
  values (
    'desktop-downloads',
    'desktop-downloads',
    true,
    524288000,
    array['application/vnd.microsoft.portable-executable', 'application/octet-stream']
  )
  on conflict (id) do update
    set name = excluded.name,
        public = true,
        file_size_limit = excluded.file_size_limit,
        allowed_mime_types = excluded.allowed_mime_types;
end $$;

-- <<< END 0021_desktop_download_bucket.sql


--
-- >>> BEGIN 0022_fix_electricity_settings_scope.sql
-- Source: supabase/migrations/0022_fix_electricity_settings_scope.sql
--
-- Fix the director-scoped electricity RPCs.
--
-- The original fetch function referenced v_staff.org_id inside the SELECT
-- that was still populating v_staff. PostgreSQL therefore evaluated NULL for
-- the access check and returned `electricity settings access denied` even for
-- an authenticated director with access to the selected pharmacy.
create or replace function public.upsert_pharmacy_electricity_settings_v1(
  p_expected_staff_id uuid, p_pharmacy_id uuid, p_tariff_text text
) returns setof public.pharmacy_electricity_settings
language plpgsql security definer set search_path = public, pg_temp as $$
declare
  v_staff public.staff_profiles;
  v_tariff text := btrim(p_tariff_text);
  v_row public.pharmacy_electricity_settings;
begin
  select s.* into v_staff from public.staff_profiles s
  where s.id = p_expected_staff_id and s.user_id = auth.uid()
    and s.is_active and s.deleted_at is null and s.role = 'director'
    and public.expense_director_has_access(s.org_id, p_pharmacy_id);
  if v_staff.id is null then
    raise exception 'electricity settings access denied' using errcode = '42501';
  end if;
  if v_tariff is null or char_length(v_tariff) not between 1 and 32
      or v_tariff !~ '^[0-9]+([.,][0-9]{1,4})?$'
      or replace(v_tariff, ',', '.')::numeric <= 0
      or replace(v_tariff, ',', '.')::numeric > 1000000 then
    raise exception 'invalid electricity tariff' using errcode = '22023';
  end if;
  insert into public.pharmacy_electricity_settings(org_id, pharmacy_id, tariff_text, updated_by)
  values (v_staff.org_id, p_pharmacy_id, v_tariff, v_staff.id)
  on conflict (org_id, pharmacy_id) do update
    set tariff_text = excluded.tariff_text,
        updated_by = excluded.updated_by,
        updated_at = clock_timestamp()
  returning * into v_row;
  return next v_row;
end $$;
revoke all on function public.upsert_pharmacy_electricity_settings_v1(uuid,uuid,text) from public, anon;
grant execute on function public.upsert_pharmacy_electricity_settings_v1(uuid,uuid,text) to authenticated;

create or replace function public.fetch_pharmacy_electricity_settings_v1(
  p_expected_staff_id uuid, p_pharmacy_id uuid
) returns setof public.pharmacy_electricity_settings
language plpgsql stable security definer set search_path = public, pg_temp as $$
declare
  v_staff public.staff_profiles;
begin
  select s.* into v_staff from public.staff_profiles s
  where s.id = p_expected_staff_id and s.user_id = auth.uid()
    and s.is_active and s.deleted_at is null
    and s.role = 'director'
    and public.expense_director_has_access(s.org_id, p_pharmacy_id);
  if v_staff.id is null then
    raise exception 'electricity settings access denied' using errcode = '42501';
  end if;
  return query
    select e.*
    from public.pharmacy_electricity_settings e
    where e.org_id = v_staff.org_id
      and e.pharmacy_id = p_pharmacy_id;
end $$;
revoke all on function public.fetch_pharmacy_electricity_settings_v1(uuid,uuid) from public, anon;
grant execute on function public.fetch_pharmacy_electricity_settings_v1(uuid,uuid) to authenticated;

-- <<< END 0022_fix_electricity_settings_scope.sql


--
-- >>> BEGIN 0023_loyalty_legacy_fields_optional.sql
-- Source: supabase/migrations/0023_loyalty_legacy_fields_optional.sql
--
-- Dorukhona 0023: allow the privacy-minimal loyalty registration overload.
--
-- Migration 0016 adds the 8-argument registration RPC used by the Android POS.
-- The older 10-argument RPC created birth_year and gender as NOT NULL legacy
-- fields, so the new RPC failed at INSERT even though it intentionally does not
-- collect those fields. Existing values are preserved; only the two retired
-- fields become nullable for new privacy-minimal cards.

alter table public.loyalty_customers
  alter column birth_year drop not null,
  alter column gender drop not null;

comment on column public.loyalty_customers.birth_year is
  'Legacy optional field; privacy-minimal card registration does not collect it.';
comment on column public.loyalty_customers.gender is
  'Legacy optional field; privacy-minimal card registration does not collect it.';

-- <<< END 0023_loyalty_legacy_fields_optional.sql


--
-- >>> BEGIN 0024_fix_loyalty_phone_validation.sql
-- Source: supabase/migrations/0024_fix_loyalty_phone_validation.sql
--
-- Dorukhona 0024: fix phone validation for loyalty registration.
--
-- PostgreSQL's regular-expression string in the original migrations used a
-- double-escaped plus. It rejected every phone number, including the values
-- accepted by the Android request validator. Use a character class instead of
-- a backslash escape so the SQL and Android contracts agree.

create or replace function public.register_loyalty_customer(
  p_id uuid, p_home_pharmacy_id uuid, p_first_name text, p_last_name text,
  p_phone text, p_birth_year integer, p_gender text, p_scope text,
  p_qr_code text, p_consent boolean
) returns text language plpgsql security definer set search_path = public, pg_temp as $$
declare
  v_staff public.staff_profiles;
  v_existing public.loyalty_customers;
  v_inserted uuid;
  v_first text := btrim(p_first_name);
  v_last text := btrim(p_last_name);
  v_phone text := btrim(p_phone);
  v_hash bytea;
begin
  select s.* into v_staff from public.staff_profiles s
   where s.user_id = auth.uid() and s.is_active and s.deleted_at is null and s.role = 'director' limit 1;
  if v_staff.id is null or not public.expense_director_has_access(v_staff.org_id, p_home_pharmacy_id) then
    raise exception 'loyalty access denied' using errcode = '42501';
  end if;
  if p_id is null or p_consent is distinct from true or v_first is null or v_last is null
      or char_length(v_first) not between 1 and 100 or char_length(v_last) not between 1 and 100
      or v_phone is null or v_phone !~ '^[+]?[0-9]{7,15}$'
      or p_birth_year is null or p_birth_year < 1900 or p_birth_year > extract(year from current_date)::integer
      or p_gender is null or p_gender not in ('female','male','other','unspecified')
      or p_scope is null or p_scope not in ('branch','network')
      or p_qr_code is null or p_qr_code !~ '^darmoncust:v1:[0-9a-f]{32}$' then
    raise exception 'invalid loyalty fields' using errcode = '22023';
  end if;
  v_hash := pg_catalog.sha256(convert_to(p_qr_code, 'UTF8'));
  insert into public.loyalty_customers(id, org_id, home_pharmacy_id, created_by,
      first_name, last_name, phone, birth_year, gender, card_scope, consent_recorded_at)
  values (p_id, v_staff.org_id, p_home_pharmacy_id, v_staff.id,
      v_first, v_last, v_phone, p_birth_year, p_gender, p_scope, clock_timestamp())
  on conflict (id) do nothing returning id into v_inserted;
  if v_inserted is not null then
    insert into public.loyalty_card_tokens(customer_id, token_digest) values (p_id, v_hash);
    return 'created';
  end if;
  select * into v_existing from public.loyalty_customers where id = p_id;
  if v_existing.org_id = v_staff.org_id and v_existing.home_pharmacy_id = p_home_pharmacy_id
      and v_existing.created_by = v_staff.id and v_existing.first_name = v_first
      and v_existing.last_name = v_last and v_existing.phone = v_phone
      and v_existing.birth_year = p_birth_year and v_existing.gender = p_gender
      and v_existing.card_scope = p_scope and exists (
          select 1 from public.loyalty_card_tokens t
          where t.customer_id = p_id and t.token_digest = v_hash and t.revoked_at is null
      ) then
    return 'duplicate';
  end if;
  raise exception 'loyalty id conflict' using errcode = '23505';
end $$;
revoke all on function public.register_loyalty_customer(uuid,uuid,text,text,text,integer,text,text,text,boolean) from public, anon;
grant execute on function public.register_loyalty_customer(uuid,uuid,text,text,text,integer,text,text,text,boolean) to authenticated;

create or replace function public.register_loyalty_customer(
  p_id uuid, p_home_pharmacy_id uuid, p_first_name text, p_last_name text,
  p_phone text, p_scope text, p_qr_code text, p_consent boolean
) returns text language plpgsql security definer set search_path = public, pg_temp as $$
declare
  v_staff public.staff_profiles;
  v_existing public.loyalty_customers;
  v_inserted uuid;
  v_first text := btrim(p_first_name);
  v_last text := btrim(p_last_name);
  v_phone text := btrim(p_phone);
  v_hash bytea;
begin
  select s.* into v_staff from public.staff_profiles s
    where s.user_id = auth.uid() and s.is_active and s.deleted_at is null and s.role = 'director' limit 1;
  if v_staff.id is null or not public.expense_director_has_access(v_staff.org_id, p_home_pharmacy_id) then
    raise exception 'loyalty access denied' using errcode = '42501';
  end if;
  if p_id is null or p_consent is distinct from true or v_first is null or v_last is null
      or char_length(v_first) not between 1 and 100 or char_length(v_last) not between 1 and 100
      or v_phone is null or v_phone !~ '^[+]?[0-9]{7,15}$'
      or p_scope is null or p_scope not in ('branch','network')
      or p_qr_code is null or p_qr_code !~ '^darmoncust:v1:[0-9a-f]{32}$' then
    raise exception 'invalid loyalty fields' using errcode = '22023';
  end if;
  v_hash := pg_catalog.sha256(convert_to(p_qr_code, 'UTF8'));
  insert into public.loyalty_customers(id,org_id,home_pharmacy_id,created_by,first_name,last_name,phone,card_scope,consent_recorded_at)
    values(p_id,v_staff.org_id,p_home_pharmacy_id,v_staff.id,v_first,v_last,v_phone,p_scope,clock_timestamp())
    on conflict(id) do nothing returning id into v_inserted;
  if v_inserted is not null then
    insert into public.loyalty_card_tokens(customer_id,token_digest) values(p_id,v_hash);
    return 'created';
  end if;
  select * into v_existing from public.loyalty_customers where id=p_id;
  if v_existing.org_id=v_staff.org_id and v_existing.home_pharmacy_id=p_home_pharmacy_id
      and v_existing.created_by=v_staff.id and v_existing.first_name=v_first and v_existing.last_name=v_last
      and v_existing.phone=v_phone and v_existing.card_scope=p_scope and exists(
        select 1 from public.loyalty_card_tokens t where t.customer_id=p_id and t.token_digest=v_hash and t.revoked_at is null
      ) then return 'duplicate'; end if;
  raise exception 'loyalty id conflict' using errcode='23505';
end $$;
revoke all on function public.register_loyalty_customer(uuid,uuid,text,text,text,text,text,boolean) from public, anon;
grant execute on function public.register_loyalty_customer(uuid,uuid,text,text,text,text,text,boolean) to authenticated;

-- <<< END 0024_fix_loyalty_phone_validation.sql


--
-- >>> BEGIN 0025_atomic_shift_sync.sql
-- Source: supabase/migrations/0025_atomic_shift_sync.sql
--
-- Dorukhona 0025: sync cashier shifts before sales.
--
-- Sales carry a local shift_id. Before this contract existed, shifts were only
-- stored in Room, so the server rejected an otherwise valid sale on the shifts
-- foreign key. Keep shift open/close in the same idempotent operation contract;
-- the outbox order guarantees shift_open is applied before its sale.

create or replace function public.apply_sync_operation_v1(p_operation jsonb)
returns jsonb
language plpgsql
security definer
set search_path = public, pg_temp
as $$
declare
  v_user_id uuid := auth.uid();
  v_staff public.staff_profiles;
  v_operation_id uuid;
  v_type text;
  v_payload jsonb;
  v_sale jsonb;
  v_item jsonb;
  v_items jsonb;
  v_pharmacy_id uuid;
  v_client_uuid uuid;
  v_occurred_at timestamptz;
  v_sale_id uuid;
  v_shift_id uuid;
  v_return_id uuid;
  v_target_id uuid;
  v_target_user_id uuid;
  v_medicine_id uuid;
  v_batch_id uuid;
  v_qty numeric;
  v_price numeric;
  v_purchase_price numeric;
  v_discount numeric;
  v_total numeric;
  v_subtotal numeric;
  v_total_discount numeric;
  v_payment_method public.payment_method;
  v_result jsonb;
  v_duplicate_result jsonb;
  v_inserted boolean;
  v_row_count integer;
begin
  if v_user_id is null then
    raise exception 'not_authenticated' using errcode = '42501';
  end if;
  if p_operation is null or jsonb_typeof(p_operation) <> 'object' then
    raise exception 'invalid_sync_operation' using errcode = '22023';
  end if;

  v_type := nullif(btrim(p_operation ->> 'type'), '');
  v_payload := coalesce(p_operation -> 'payload', '{}'::jsonb);
  v_client_uuid := nullif(p_operation ->> 'client_uuid', '')::uuid;
  if v_client_uuid is null or v_type is null or jsonb_typeof(v_payload) <> 'object' then
    raise exception 'invalid_sync_operation_fields' using errcode = '22023';
  end if;

  select s.* into v_staff
  from public.staff_profiles s
  where s.user_id = v_user_id
    and s.is_active
    and s.deleted_at is null
  order by s.created_at
  limit 1;
  if v_staff.id is null then
    raise exception 'staff_profile_not_found' using errcode = '42501';
  end if;

  -- Reserve the idempotency key before any business side effect.
  insert into public.processed_operations(
    client_uuid, op_type, pharmacy_id, device_uuid, staff_id, result
  ) values (
    v_client_uuid, v_type, null,
    nullif(left(coalesce(p_operation ->> 'device_id', v_payload ->> 'device_id'), 128), ''),
    v_staff.id,
    jsonb_build_object('status', 'processing', 'client_uuid', v_client_uuid)
  ) on conflict (client_uuid) do nothing;

  if not found then
    select result into v_duplicate_result
    from public.processed_operations
    where client_uuid = v_client_uuid;
    return jsonb_build_object(
      'status', 'duplicate',
      'client_uuid', v_client_uuid,
      'result', coalesce(v_duplicate_result, '{}'::jsonb)
    );
  end if;

  if v_type = 'sale' then
    v_sale := v_payload -> 'sale';
    v_items := v_payload -> 'items';
    if v_sale is null or jsonb_typeof(v_sale) <> 'object'
       or v_items is null or jsonb_typeof(v_items) <> 'array'
       or jsonb_array_length(v_items) = 0 then
      raise exception 'sale_requires_head_and_items' using errcode = '22023';
    end if;

    v_pharmacy_id := nullif(v_sale ->> 'pharmacy_id', '')::uuid;
    if v_pharmacy_id is null then
      raise exception 'sale_pharmacy_required' using errcode = '22023';
    end if;
    if not exists (
      select 1 from public.pharmacies p
      where p.id = v_pharmacy_id and p.org_id = v_staff.org_id
        and p.is_active and p.deleted_at is null
    ) or (v_staff.role::text <> 'director' and v_staff.pharmacy_id is distinct from v_pharmacy_id) then
      raise exception 'sale_pharmacy_access_denied' using errcode = '42501';
    end if;
    if nullif(v_sale ->> 'cashier_id', '') is not null
       and (v_sale ->> 'cashier_id')::uuid <> v_staff.id then
      raise exception 'sale_cashier_mismatch' using errcode = '42501';
    end if;

    v_occurred_at := coalesce(
      nullif(v_sale ->> 'occurred_at', '')::timestamptz,
      nullif(p_operation ->> 'occurred_at', '')::timestamptz
    );
    if v_occurred_at is null then
      raise exception 'sale_occurred_at_required' using errcode = '22023';
    end if;
    if nullif(v_sale ->> 'total_amount', '') is null then
      raise exception 'sale_total_required' using errcode = '22023';
    end if;

    v_total := (v_sale ->> 'total_amount')::numeric;
    v_total_discount := coalesce(nullif(v_sale ->> 'discount_amount', '')::numeric, 0);
    v_subtotal := coalesce(nullif(v_sale ->> 'subtotal', '')::numeric, v_total + v_total_discount);
    if v_total < 0 or v_total_discount < 0 or v_subtotal < 0 then
      raise exception 'sale_amounts_invalid' using errcode = '22023';
    end if;
    v_payment_method := coalesce(nullif(lower(v_sale ->> 'payment_method'), '')::public.payment_method, 'cash');
    v_sale_id := coalesce(nullif(v_sale ->> 'id', '')::uuid, gen_random_uuid());

    insert into public.sales(
      id, client_uuid, pharmacy_id, cashier_id, shift_id, receipt_no,
      subtotal, total_discount, total_amount, payment_method,
      note, device_uuid, occurred_at
    ) values (
      v_sale_id, v_client_uuid, v_pharmacy_id, v_staff.id,
      nullif(v_sale ->> 'shift_id', '')::uuid,
      nullif(left(v_sale ->> 'receipt_no', 160), ''),
      v_subtotal, v_total_discount, v_total, v_payment_method,
      nullif(left(v_sale ->> 'note', 1000), ''),
      nullif(left(coalesce(v_sale ->> 'device_id', p_operation ->> 'device_id'), 128), ''),
      v_occurred_at
    );

    for v_item in select value from jsonb_array_elements(v_items) loop
      v_medicine_id := nullif(v_item ->> 'medicine_id', '')::uuid;
      v_qty := nullif(v_item ->> 'quantity', '')::numeric;
      v_price := coalesce(nullif(v_item ->> 'price_at_sale', '')::numeric, 0);
      v_purchase_price := coalesce(nullif(v_item ->> 'purchase_price', '')::numeric, 0);
      v_discount := coalesce(nullif(v_item ->> 'discount', '')::numeric, 0);
      if v_medicine_id is null or v_qty is null or v_qty <= 0
         or v_price < 0 or v_purchase_price < 0 or v_discount < 0 then
        raise exception 'sale_item_invalid' using errcode = '22023';
      end if;
      v_batch_id := nullif(v_item ->> 'batch_id', '')::uuid;

      insert into public.sale_items(
        id, sale_id, pharmacy_id, occurred_at, medicine_id, batch_id,
        medicine_name, quantity, price_at_sale, purchase_price, discount
      ) values (
        coalesce(nullif(v_item ->> 'id', '')::uuid, gen_random_uuid()),
        v_sale_id, v_pharmacy_id, v_occurred_at, v_medicine_id, v_batch_id,
        left(coalesce(nullif(v_item ->> 'medicine_name', ''), v_medicine_id::text), 220),
        v_qty, v_price, v_purchase_price, v_discount
      );

      insert into public.stock_movements(
        client_uuid, pharmacy_id, medicine_id, batch_id, movement_type,
        qty_delta, unit_cost, retail_price, ref_type, ref_id,
        reason, created_by, device_uuid, occurred_at
      ) values (
        v_client_uuid, v_pharmacy_id, v_medicine_id, v_batch_id, 'sale',
        -v_qty, v_purchase_price, v_price, 'sale', v_sale_id,
        'продажа', v_staff.id,
        nullif(left(coalesce(v_sale ->> 'device_id', p_operation ->> 'device_id'), 128), ''),
        v_occurred_at
      );
    end loop;

    v_result := jsonb_build_object(
      'status', 'applied', 'client_uuid', v_client_uuid,
      'server_id', v_sale_id, 'pharmacy_id', v_pharmacy_id
    );

  elsif v_type = 'shift_open' then
    if v_staff.role::text not in ('director', 'manager', 'pharmacist', 'cashier') then
      raise exception 'shift_open_role_denied' using errcode = '42501';
    end if;
    v_pharmacy_id := nullif(v_payload ->> 'pharmacy_id', '')::uuid;
    v_shift_id := nullif(coalesce(v_payload ->> 'shift_id', v_payload ->> 'id'), '')::uuid;
    v_target_id := nullif(v_payload ->> 'cashier_id', '')::uuid;
    v_occurred_at := coalesce(
      nullif(v_payload ->> 'opened_at', '')::timestamptz,
      nullif(p_operation ->> 'occurred_at', '')::timestamptz,
      clock_timestamp()
    );
    if v_pharmacy_id is null or v_shift_id is null or v_target_id is null
       or v_target_id <> v_staff.id then
      raise exception 'shift_open_fields_invalid' using errcode = '22023';
    end if;
    if not exists (
      select 1 from public.pharmacies p
      where p.id = v_pharmacy_id and p.org_id = v_staff.org_id
        and p.is_active and p.deleted_at is null
    ) or (v_staff.role::text <> 'director' and v_staff.pharmacy_id is distinct from v_pharmacy_id) then
      raise exception 'shift_open_pharmacy_access_denied' using errcode = '42501';
    end if;
    if exists (
      select 1 from public.shifts s
      where s.pharmacy_id = v_pharmacy_id and s.cashier_id = v_target_id and s.closed_at is null
        and s.id <> v_shift_id
    ) then
      raise exception 'shift_already_open' using errcode = '23505';
    end if;
    insert into public.shifts(
      id, client_uuid, pharmacy_id, cashier_id, device_uuid, opened_at, opening_cash
    ) values (
      v_shift_id, v_client_uuid, v_pharmacy_id, v_target_id,
      nullif(left(coalesce(p_operation ->> 'device_id', v_payload ->> 'device_id'), 128), ''),
      v_occurred_at,
      coalesce(nullif(v_payload ->> 'opening_cash', '')::numeric, 0)
    ) on conflict do nothing;
    get diagnostics v_row_count = row_count;
    v_result := jsonb_build_object(
      'status', case when v_row_count = 0 then 'duplicate' else 'applied' end,
      'client_uuid', v_client_uuid, 'server_id', v_shift_id, 'pharmacy_id', v_pharmacy_id
    );

  elsif v_type = 'shift_close' then
    if v_staff.role::text not in ('director', 'manager', 'pharmacist', 'cashier') then
      raise exception 'shift_close_role_denied' using errcode = '42501';
    end if;
    v_pharmacy_id := nullif(v_payload ->> 'pharmacy_id', '')::uuid;
    v_shift_id := nullif(v_payload ->> 'shift_id', '')::uuid;
    v_target_id := nullif(v_payload ->> 'cashier_id', '')::uuid;
    v_occurred_at := coalesce(
      nullif(v_payload ->> 'closed_at', '')::timestamptz,
      nullif(p_operation ->> 'occurred_at', '')::timestamptz,
      clock_timestamp()
    );
    if v_pharmacy_id is null or v_shift_id is null or v_target_id is null
       or v_target_id <> v_staff.id then
      raise exception 'shift_close_fields_invalid' using errcode = '22023';
    end if;
    if not exists (
      select 1 from public.pharmacies p
      where p.id = v_pharmacy_id and p.org_id = v_staff.org_id
        and p.is_active and p.deleted_at is null
    ) or (v_staff.role::text <> 'director' and v_staff.pharmacy_id is distinct from v_pharmacy_id) then
      raise exception 'shift_close_pharmacy_access_denied' using errcode = '42501';
    end if;
    update public.shifts
       set closed_at = v_occurred_at,
           closing_cash_actual = coalesce(nullif(v_payload ->> 'closing_cash_actual', '')::numeric, 0),
           updated_at = now(),
           server_updated_at = clock_timestamp()
     where id = v_shift_id and pharmacy_id = v_pharmacy_id and cashier_id = v_target_id
       and closed_at is null;
    get diagnostics v_row_count = row_count;
    if v_row_count = 0 then
      raise exception 'shift_not_open' using errcode = '40901';
    end if;
    v_result := jsonb_build_object(
      'status', 'applied', 'client_uuid', v_client_uuid,
      'server_id', v_shift_id, 'pharmacy_id', v_pharmacy_id
    );

  elsif v_type in ('stock_receipt', 'write_off', 'stocktake') then
    if v_staff.role::text not in ('director', 'manager', 'pharmacist') then
      raise exception 'stock_operation_role_denied' using errcode = '42501';
    end if;
    v_pharmacy_id := nullif(coalesce(v_payload ->> 'pharmacy_id', v_payload -> 'sale' ->> 'pharmacy_id'), '')::uuid;
    v_medicine_id := nullif(v_payload ->> 'medicine_id', '')::uuid;
    v_qty := nullif(v_payload ->> 'quantity_delta', '')::numeric;
    if v_pharmacy_id is null or v_medicine_id is null or v_qty is null then
      raise exception 'stock_operation_fields_required' using errcode = '22023';
    end if;
    if not exists (
      select 1 from public.pharmacies p
      where p.id = v_pharmacy_id and p.org_id = v_staff.org_id
        and p.is_active and p.deleted_at is null
    ) or (v_staff.role::text <> 'director' and v_staff.pharmacy_id is distinct from v_pharmacy_id) then
      raise exception 'stock_pharmacy_access_denied' using errcode = '42501';
    end if;
    if v_type = 'stock_receipt' then
      if v_qty <= 0 then raise exception 'receipt_quantity_must_be_positive' using errcode = '22023'; end if;
    elsif v_type = 'write_off' then
      if v_qty > 0 then v_qty := -v_qty; end if;
      if v_qty = 0 then raise exception 'write_off_quantity_must_be_nonzero' using errcode = '22023'; end if;
    elsif v_qty = 0 then
      -- A stocktake with no delta is a valid idempotent no-op. It still gets
      -- recorded in processed_operations, but must not create a zero movement.
      v_result := jsonb_build_object(
        'status', 'applied', 'client_uuid', v_client_uuid,
        'pharmacy_id', v_pharmacy_id, 'no_op', true
      );
    end if;
    if v_result is null then
      v_occurred_at := coalesce(
        nullif(v_payload ->> 'occurred_at', '')::timestamptz,
        nullif(p_operation ->> 'occurred_at', '')::timestamptz,
        clock_timestamp()
      );

      insert into public.stock_movements(
        client_uuid, pharmacy_id, medicine_id, movement_type, qty_delta,
        unit_cost, retail_price, ref_type, reason, created_by, device_uuid, occurred_at
      ) values (
        v_client_uuid, v_pharmacy_id, v_medicine_id,
        case when v_type = 'stock_receipt' then 'receipt' else v_type end::public.movement_type,
        v_qty,
        nullif(v_payload ->> 'purchase_price', '')::numeric,
        nullif(v_payload ->> 'retail_price', '')::numeric,
        'sync', left(coalesce(v_payload ->> 'reason', v_type), 300), v_staff.id,
        nullif(left(p_operation ->> 'device_id', 128), ''), v_occurred_at
      );
      v_result := jsonb_build_object(
        'status', 'applied', 'client_uuid', v_client_uuid,
        'pharmacy_id', v_pharmacy_id
      );
    end if;

  elsif v_type = 'sale_return' then
    if v_staff.role::text not in ('director', 'manager', 'pharmacist', 'cashier') then
      raise exception 'return_role_denied' using errcode = '42501';
    end if;
    v_pharmacy_id := nullif(v_payload ->> 'pharmacy_id', '')::uuid;
    v_return_id := nullif(v_payload ->> 'return_id', '')::uuid;
    v_items := v_payload -> 'items';
    if v_pharmacy_id is null or v_return_id is null or v_items is null
       or jsonb_typeof(v_items) <> 'array' or jsonb_array_length(v_items) = 0 then
      raise exception 'return_fields_required' using errcode = '22023';
    end if;
    if not exists (
      select 1 from public.pharmacies p
      where p.id = v_pharmacy_id and p.org_id = v_staff.org_id
        and p.is_active and p.deleted_at is null
    ) or (v_staff.role::text <> 'director' and v_staff.pharmacy_id is distinct from v_pharmacy_id) then
      raise exception 'return_pharmacy_access_denied' using errcode = '42501';
    end if;
    if nullif(v_payload ->> 'sale_id', '') is not null and not exists (
      select 1 from public.sales s
      where s.id = (v_payload ->> 'sale_id')::uuid and s.pharmacy_id = v_pharmacy_id
    ) then
      raise exception 'return_sale_not_found' using errcode = '23503';
    end if;
    v_occurred_at := coalesce(
      nullif(v_payload ->> 'occurred_at', '')::timestamptz,
      nullif(p_operation ->> 'occurred_at', '')::timestamptz,
      clock_timestamp()
    );
    v_payment_method := coalesce(nullif(lower(v_payload ->> 'payment_method'), '')::public.payment_method, 'cash');
    insert into public.sale_returns(
      id, client_uuid, sale_id, pharmacy_id, cashier_id, shift_id,
      total_amount, payment_method, reason, device_uuid, occurred_at
    ) values (
      v_return_id, v_client_uuid, nullif(v_payload ->> 'sale_id', '')::uuid,
      v_pharmacy_id, v_staff.id, nullif(v_payload ->> 'shift_id', '')::uuid,
      coalesce(nullif(v_payload ->> 'total_amount', '')::numeric, 0), v_payment_method,
      left(nullif(v_payload ->> 'reason', ''), 300),
      nullif(left(p_operation ->> 'device_id', 128), ''), v_occurred_at
    );

    for v_item in select value from jsonb_array_elements(v_items) loop
      v_medicine_id := nullif(v_item ->> 'medicine_id', '')::uuid;
      v_qty := nullif(v_item ->> 'quantity', '')::numeric;
      if v_medicine_id is null or v_qty is null or v_qty <= 0 then
        raise exception 'return_item_invalid' using errcode = '22023';
      end if;
      v_batch_id := nullif(v_item ->> 'batch_id', '')::uuid;
      insert into public.sale_return_items(
        id, return_id, pharmacy_id, medicine_id, batch_id, quantity, price_at_sale
      ) values (
        coalesce(nullif(v_item ->> 'id', '')::uuid, gen_random_uuid()),
        v_return_id, v_pharmacy_id, v_medicine_id, v_batch_id, v_qty,
        coalesce(nullif(v_item ->> 'price_at_sale', '')::numeric, 0)
      );
      insert into public.stock_movements(
        client_uuid, pharmacy_id, medicine_id, batch_id, movement_type,
        qty_delta, retail_price, ref_type, ref_id, reason, created_by,
        device_uuid, occurred_at
      ) values (
        v_client_uuid, v_pharmacy_id, v_medicine_id, v_batch_id, 'return',
        v_qty, nullif(v_item ->> 'price_at_sale', '')::numeric,
        'return', v_return_id, 'возврат покупателя', v_staff.id,
        nullif(left(p_operation ->> 'device_id', 128), ''), v_occurred_at
      );
    end loop;
    v_result := jsonb_build_object(
      'status', 'applied', 'client_uuid', v_client_uuid,
      'server_id', v_return_id, 'pharmacy_id', v_pharmacy_id
    );

  elsif v_type = 'staff_upsert' then
    if v_staff.role::text <> 'director' then
      raise exception 'staff_write_role_denied' using errcode = '42501';
    end if;
    v_target_user_id := nullif(v_payload ->> 'user_id', '')::uuid;
    v_pharmacy_id := nullif(v_payload ->> 'pharmacy_id', '')::uuid;
    if v_target_user_id is null or v_pharmacy_id is null
       or nullif(btrim(v_payload ->> 'full_name'), '') is null then
      raise exception 'staff_fields_required' using errcode = '22023';
    end if;
    if not exists (select 1 from auth.users u where u.id = v_target_user_id) then
      raise exception 'auth_user_not_found' using errcode = '23503';
    end if;
    if not exists (
      select 1 from public.pharmacies p
      where p.id = v_pharmacy_id and p.org_id = v_staff.org_id and p.is_active and p.deleted_at is null
    ) then
      raise exception 'staff_pharmacy_access_denied' using errcode = '42501';
    end if;
    if lower(coalesce(v_payload ->> 'role', 'cashier')) = 'director' then
      raise exception 'staff_director_role_requires_owner_flow' using errcode = '42501';
    end if;
    v_target_id := coalesce(nullif(v_payload ->> 'id', '')::uuid, gen_random_uuid());
    insert into public.staff_profiles(
      id, user_id, org_id, pharmacy_id, full_name, role, phone, is_active, created_by
    ) values (
      v_target_id, v_target_user_id, v_staff.org_id, v_pharmacy_id,
      left(btrim(v_payload ->> 'full_name'), 160),
      lower(coalesce(v_payload ->> 'role', 'cashier'))::public.staff_role,
      nullif(left(v_payload ->> 'phone', 32), ''), true, v_staff.id
    ) on conflict (user_id) where deleted_at is null do update set
      org_id = excluded.org_id,
      pharmacy_id = excluded.pharmacy_id,
      full_name = excluded.full_name,
      role = excluded.role,
      phone = excluded.phone,
      is_active = true,
      deleted_at = null,
      updated_at = now();
    select s.id into v_target_id from public.staff_profiles s
    where s.user_id = v_target_user_id and s.deleted_at is null;
    v_result := jsonb_build_object(
      'status', 'applied', 'client_uuid', v_client_uuid,
      'server_id', v_target_id, 'pharmacy_id', v_pharmacy_id
    );

  else
    raise exception 'unsupported_sync_operation_type' using errcode = '22023';
  end if;

  update public.processed_operations
  set pharmacy_id = v_pharmacy_id,
      result = v_result,
      processed_at = clock_timestamp()
  where client_uuid = v_client_uuid;

  return v_result;
end $$;

revoke all on function public.apply_sync_operation_v1(jsonb) from public, anon;
grant execute on function public.apply_sync_operation_v1(jsonb) to authenticated, service_role;

comment on function public.apply_sync_operation_v1(jsonb) is
  'Authenticated atomic sale/return/stock/staff/shift sync. Idempotency marker and all side effects share one transaction.';

-- <<< END 0025_atomic_shift_sync.sql


--
-- >>> BEGIN 0026_sync_custom_medicine_and_stock.sql
-- Source: supabase/migrations/0026_sync_custom_medicine_and_stock.sql
--
-- =============================================================================
-- Dorukhona 0026: sync organization medicines and stock metadata.
--
-- 0025 already contains the established sale/return/stock/staff/shift RPC.
-- Keep that implementation as a private delegate and wrap only the two gaps:
-- user-created medicines and stock metadata that must accompany a movement.
-- The wrapper preserves the same authenticated RPC, client_uuid idempotency,
-- tenant checks and retry semantics for every existing operation.
-- =============================================================================

alter function public.apply_sync_operation_v1(jsonb)
  rename to apply_sync_operation_v1_legacy;

create or replace function public.apply_sync_operation_v1(p_operation jsonb)
returns jsonb
language plpgsql
security definer
set search_path = public, pg_temp
as $$
declare
  v_user_id uuid := auth.uid();
  v_staff public.staff_profiles;
  v_type text;
  v_payload jsonb;
  v_client_uuid uuid;
  v_duplicate_result jsonb;
  v_result jsonb;
  v_medicine_id uuid;
  v_pharmacy_id uuid;
  v_batch_id uuid;
  v_qty numeric;
  v_min_threshold numeric;
  v_purchase_price numeric;
  v_retail_price numeric;
  v_existing_min_threshold numeric;
  v_existing_purchase_price numeric;
  v_existing_retail_price numeric;
  v_occurred_at timestamptz;
  v_batch_number text;
  v_expiry_date date;
  v_existing boolean;
  v_existing_org_id uuid;
  v_is_otc boolean;
  v_analog_group_id uuid;
  v_unit text;
begin
  if v_user_id is null then
    raise exception 'not_authenticated' using errcode = '42501';
  end if;
  if p_operation is null or jsonb_typeof(p_operation) <> 'object' then
    raise exception 'invalid_sync_operation' using errcode = '22023';
  end if;

  v_type := nullif(btrim(p_operation ->> 'type'), '');
  v_payload := coalesce(p_operation -> 'payload', '{}'::jsonb);
  v_client_uuid := nullif(p_operation ->> 'client_uuid', '')::uuid;
  if v_client_uuid is null or v_type is null or jsonb_typeof(v_payload) <> 'object' then
    raise exception 'invalid_sync_operation_fields' using errcode = '22023';
  end if;

  -- The legacy function performs its own authenticated staff lookup. We need
  -- the same lookup only for the new tenant-scoped paths below.
  if v_type = 'medicine_upsert'
     or v_type in ('stock_receipt', 'stocktake', 'write_off') then
    select s.* into v_staff
    from public.staff_profiles s
    where s.user_id = v_user_id
      and s.is_active
      and s.deleted_at is null
    order by s.created_at
    limit 1;
    if v_staff.id is null then
      raise exception 'staff_profile_not_found' using errcode = '42501';
    end if;
  end if;

  if v_type = 'medicine_upsert' then
    if v_staff.role::text not in ('director', 'manager') then
      raise exception 'medicine_write_role_denied' using errcode = '42501';
    end if;
    v_medicine_id := nullif(v_payload ->> 'medicine_id', '')::uuid;
    if v_medicine_id is null
       or nullif(btrim(v_payload ->> 'name_tg'), '') is null then
      raise exception 'medicine_fields_required' using errcode = '22023';
    end if;

    -- Reserve the same idempotency key used by all other sync operations before
    -- touching the catalog. A failed transaction rolls this marker back.
    insert into public.processed_operations(
      client_uuid, op_type, pharmacy_id, device_uuid, staff_id, result
    ) values (
      v_client_uuid, v_type, null,
      nullif(left(coalesce(p_operation ->> 'device_id', v_payload ->> 'device_id'), 128), ''),
      v_staff.id,
      jsonb_build_object('status', 'processing', 'client_uuid', v_client_uuid)
    ) on conflict (client_uuid) do nothing;

    if not found then
      select result into v_duplicate_result
      from public.processed_operations
      where client_uuid = v_client_uuid;
      return jsonb_build_object(
        'status', 'duplicate',
        'client_uuid', v_client_uuid,
        'result', coalesce(v_duplicate_result, '{}'::jsonb)
      );
    end if;

    select exists(
      select 1 from public.medicines m where m.id = v_medicine_id
    ) into v_existing;
    if v_existing then
      select m.org_id into v_existing_org_id
      from public.medicines m
      where m.id = v_medicine_id
      for update;
      if v_existing_org_id is distinct from v_staff.org_id then
        raise exception 'medicine_org_access_denied' using errcode = '42501';
      end if;
    end if;

    v_is_otc := coalesce(nullif(v_payload ->> 'is_otc', '')::boolean, true);
    v_unit := coalesce(nullif(left(btrim(v_payload ->> 'unit'), 16), ''), 'дона');
    v_analog_group_id := nullif(v_payload ->> 'analog_group_id', '')::uuid;
    if v_analog_group_id is not null and not exists (
      select 1 from public.analog_groups g where g.id = v_analog_group_id
    ) then
      v_analog_group_id := null;
    end if;

    if v_existing then
      update public.medicines
         set name_tg = left(btrim(v_payload ->> 'name_tg'), 220),
             name_ru = nullif(left(btrim(coalesce(v_payload ->> 'name_ru', '')), 220), ''),
             active_ingredient_tg = nullif(left(btrim(coalesce(v_payload ->> 'active_ingredient_tg', '')), 180), ''),
             active_ingredient_ru = nullif(left(btrim(coalesce(v_payload ->> 'active_ingredient_ru', '')), 180), ''),
             dosage = nullif(left(btrim(coalesce(v_payload ->> 'dosage', '')), 120), ''),
             dosage_form_tg = nullif(left(btrim(coalesce(v_payload ->> 'dosage_form_tg', '')), 80), ''),
             dosage_form_ru = nullif(left(btrim(coalesce(v_payload ->> 'dosage_form_ru', '')), 80), ''),
             barcode = nullif(left(btrim(coalesce(v_payload ->> 'barcode', '')), 64), ''),
             analog_group_id = v_analog_group_id,
             unit = v_unit,
             is_prescription = not v_is_otc,
             is_verified = false,
             is_active = true,
             category_key = coalesce(nullif(left(btrim(v_payload ->> 'category_key'), 64), ''), 'other'),
             is_otc = v_is_otc,
             dose_mg = coalesce(nullif(v_payload ->> 'dose_mg', '')::numeric, 0),
             external_key = 'custom-' || v_medicine_id::text,
             deleted_at = null,
             version = version + 1,
             updated_at = now(),
             server_updated_at = clock_timestamp()
       where id = v_medicine_id;
    else
      insert into public.medicines(
        id, org_id, name_tg, name_ru,
        active_ingredient_tg, active_ingredient_ru, dosage,
        dosage_form_tg, dosage_form_ru, barcode, analog_group_id,
        unit, is_prescription, is_verified, is_active,
        category_key, is_otc, dose_mg, external_key
      ) values (
        v_medicine_id, v_staff.org_id,
        left(btrim(v_payload ->> 'name_tg'), 220),
        nullif(left(btrim(coalesce(v_payload ->> 'name_ru', '')), 220), ''),
        nullif(left(btrim(coalesce(v_payload ->> 'active_ingredient_tg', '')), 180), ''),
        nullif(left(btrim(coalesce(v_payload ->> 'active_ingredient_ru', '')), 180), ''),
        nullif(left(btrim(coalesce(v_payload ->> 'dosage', '')), 120), ''),
        nullif(left(btrim(coalesce(v_payload ->> 'dosage_form_tg', '')), 80), ''),
        nullif(left(btrim(coalesce(v_payload ->> 'dosage_form_ru', '')), 80), ''),
        nullif(left(btrim(coalesce(v_payload ->> 'barcode', '')), 64), ''),
        v_analog_group_id,
        v_unit, not v_is_otc, false, true,
        coalesce(nullif(left(btrim(v_payload ->> 'category_key'), 64), ''), 'other'),
        v_is_otc,
        coalesce(nullif(v_payload ->> 'dose_mg', '')::numeric, 0),
        'custom-' || v_medicine_id::text
      );
    end if;

    v_result := jsonb_build_object(
      'status', 'applied', 'client_uuid', v_client_uuid,
      'server_id', v_medicine_id, 'org_id', v_staff.org_id
    );
    update public.processed_operations
       set result = v_result, processed_at = clock_timestamp()
     where client_uuid = v_client_uuid;
    return v_result;
  end if;

  if v_type in ('stock_receipt', 'stocktake', 'write_off') then
    -- Validate the target before the legacy delegate can write a movement.
    if v_staff.role::text not in ('director', 'manager', 'pharmacist') then
      raise exception 'stock_operation_role_denied' using errcode = '42501';
    end if;
    v_pharmacy_id := nullif(v_payload ->> 'pharmacy_id', '')::uuid;
    v_medicine_id := nullif(v_payload ->> 'medicine_id', '')::uuid;
    v_qty := nullif(v_payload ->> 'quantity_delta', '')::numeric;
    if v_pharmacy_id is null or v_medicine_id is null or v_qty is null then
      raise exception 'stock_operation_fields_required' using errcode = '22023';
    end if;
    if not exists (
      select 1 from public.pharmacies p
      where p.id = v_pharmacy_id and p.org_id = v_staff.org_id
        and p.is_active and p.deleted_at is null
    ) or (v_staff.role::text <> 'director' and v_staff.pharmacy_id is distinct from v_pharmacy_id) then
      raise exception 'stock_pharmacy_access_denied' using errcode = '42501';
    end if;
    if not exists (
      select 1 from public.medicines m
      where m.id = v_medicine_id
        and (m.org_id is null or m.org_id = v_staff.org_id)
        and m.is_active and m.deleted_at is null
    ) then
      raise exception 'stock_medicine_access_denied' using errcode = '42501';
    end if;

    -- A retry is delegated immediately. The legacy idempotency marker is the
    -- source of truth and prevents metadata/batch duplication on retries.
    if exists (select 1 from public.processed_operations where client_uuid = v_client_uuid) then
      return public.apply_sync_operation_v1_legacy(p_operation);
    end if;

    v_result := public.apply_sync_operation_v1_legacy(p_operation);
    if v_result ->> 'status' <> 'applied' then
      return v_result;
    end if;

    v_occurred_at := coalesce(
      nullif(v_payload ->> 'occurred_at', '')::timestamptz,
      nullif(p_operation ->> 'occurred_at', '')::timestamptz,
      clock_timestamp()
    );
    select i.min_threshold, i.purchase_price, i.retail_price
      into v_existing_min_threshold, v_existing_purchase_price, v_existing_retail_price
    from public.inventory i
    where i.pharmacy_id = v_pharmacy_id and i.medicine_id = v_medicine_id
    for update;
    v_min_threshold := case
      when v_payload ? 'min_threshold'
        then coalesce(nullif(v_payload ->> 'min_threshold', '')::numeric, 0)
      else coalesce(v_existing_min_threshold, 0)
    end;
    v_purchase_price := case
      when v_payload ? 'purchase_price'
        then coalesce(nullif(v_payload ->> 'purchase_price', '')::numeric, 0)
      else coalesce(v_existing_purchase_price, 0)
    end;
    v_retail_price := case
      when v_payload ? 'retail_price'
        then coalesce(nullif(v_payload ->> 'retail_price', '')::numeric, 0)
      else coalesce(v_existing_retail_price, 0)
    end;

    insert into public.inventory as i(
      pharmacy_id, medicine_id, min_threshold, purchase_price, retail_price,
      is_active, server_updated_at
    ) values (
      v_pharmacy_id, v_medicine_id, v_min_threshold, v_purchase_price, v_retail_price,
      true, clock_timestamp()
    ) on conflict (pharmacy_id, medicine_id) do update
      set min_threshold = excluded.min_threshold,
          purchase_price = excluded.purchase_price,
          retail_price = excluded.retail_price,
          is_active = true,
          version = i.version + 1,
          updated_at = now(),
          server_updated_at = clock_timestamp();

    if v_type = 'stock_receipt' then
      v_batch_number := nullif(left(btrim(v_payload ->> 'batch_number'), 120), '');
      v_expiry_date := nullif(v_payload ->> 'expiry_date', '')::date;
      v_batch_id := gen_random_uuid();
      insert into public.inventory_batches(
        id, pharmacy_id, medicine_id, batch_number, expiry_date, quantity,
        purchase_price, retail_price, received_at, server_updated_at
      ) values (
        v_batch_id, v_pharmacy_id, v_medicine_id, v_batch_number, v_expiry_date, v_qty,
        v_purchase_price, v_retail_price, v_occurred_at, clock_timestamp()
      );
      perform public.fn_recalc_inventory(v_pharmacy_id, v_medicine_id);
    end if;
    return v_result;
  end if;

  return public.apply_sync_operation_v1_legacy(p_operation);
end $$;

revoke all on function public.apply_sync_operation_v1_legacy(jsonb) from public, anon, authenticated;
grant execute on function public.apply_sync_operation_v1_legacy(jsonb) to service_role;
revoke all on function public.apply_sync_operation_v1(jsonb) from public, anon;
grant execute on function public.apply_sync_operation_v1(jsonb) to authenticated, service_role;

comment on function public.apply_sync_operation_v1(jsonb) is
  'Authenticated atomic medicine/sale/return/stock/staff/shift sync. The wrapper adds tenant-scoped custom medicine upsert and stock metadata while delegating the established contract.';

-- <<< END 0026_sync_custom_medicine_and_stock.sql


--
-- >>> BEGIN 0027_sync_pull_metadata.sql
-- Source: supabase/migrations/0027_sync_pull_metadata.sql
--
-- =============================================================================
-- Dorukhona 0027: complete the inventory pull payload.
--
-- 0018 exposed only the aggregate inventory row.  That was enough for a
-- dashboard, but an offline POS also needs the custom medicine definition and
-- the batch/expiry rows that produced the aggregate.  Keep the established
-- stable inventory cursor and augment the same response, so old clients can
-- continue reading `inventory` while new clients hydrate all local tables.
-- =============================================================================

alter function public.pull_inventory_delta_v1(uuid,timestamptz,uuid,integer)
  rename to pull_inventory_delta_v1_legacy;

create or replace function public.pull_inventory_delta_v1(
  p_pharmacy_id uuid,
  p_after_updated_at timestamptz default null,
  p_after_id uuid default null,
  p_limit integer default 500
) returns jsonb
language plpgsql
volatile
security definer
set search_path = public, pg_temp
as $$
declare
  v_user_id uuid := auth.uid();
  v_staff public.staff_profiles;
  v_base jsonb;
  v_high_water timestamptz;
  v_inventory jsonb;
  v_batches jsonb;
  v_medicines jsonb;
  v_medicine_ids uuid[];
begin
  if v_user_id is null then
    raise exception 'not_authenticated' using errcode = '42501';
  end if;

  select s.* into v_staff
  from public.staff_profiles s
  where s.user_id = v_user_id
    and s.is_active
    and s.deleted_at is null
  order by s.created_at
  limit 1;
  if v_staff.id is null then
    raise exception 'staff_profile_not_found' using errcode = '42501';
  end if;

  -- The legacy function remains the authority for argument validation,
  -- pharmacy/tenant access and the (server_updated_at, id) high-water cursor.
  v_base := public.pull_inventory_delta_v1_legacy(
    p_pharmacy_id, p_after_updated_at, p_after_id, p_limit
  );
  v_high_water := coalesce(
    nullif(v_base ->> 'server_time', '')::timestamptz,
    clock_timestamp()
  );

  -- Add nearest_expiry without changing the old inventory field names/order.
  -- The result is limited to the exact inventory page returned by the cursor.
  select coalesce(
    jsonb_agg(
      x.value || jsonb_build_object('nearest_expiry', i.nearest_expiry)
      order by x.ord
    ),
    '[]'::jsonb
  ) into v_inventory
  from jsonb_array_elements(coalesce(v_base -> 'inventory', '[]'::jsonb))
    with ordinality as x(value, ord)
  left join public.inventory i
    on i.id = nullif(x.value ->> 'id', '')::uuid;

  select coalesce(
    array_agg(distinct nullif(x.value ->> 'medicine_id', '')::uuid)
      filter (where nullif(x.value ->> 'medicine_id', '') is not null),
    '{}'::uuid[]
  ) into v_medicine_ids
  from jsonb_array_elements(coalesce(v_base -> 'inventory', '[]'::jsonb)) x(value);

  -- A batch is part of the same page as its inventory aggregate.  Returning
  -- zero-quantity rows is intentional: a locally cached batch must be reduced,
  -- not left looking available after a sale/write-off on another device.
  select coalesce(
    jsonb_agg(
      jsonb_build_object(
        'id', b.id,
        'medicine_id', b.medicine_id,
        'batch_number', b.batch_number,
        'expiry_date', b.expiry_date,
        'quantity', b.quantity,
        'purchase_price', b.purchase_price,
        'retail_price', b.retail_price,
        'server_updated_at', b.server_updated_at
      ) order by b.server_updated_at, b.id
    ),
    '[]'::jsonb
  ) into v_batches
  from public.inventory_batches b
  where b.pharmacy_id = p_pharmacy_id
    and b.server_updated_at <= v_high_water
    and b.medicine_id = any(v_medicine_ids);

  -- Custom medicines are organization-owned rather than pharmacy-owned. They
  -- are intentionally returned on every authorized pull: this covers a
  -- catalog-only medicine with no inventory row and avoids a second cursor
  -- whose failure could strand the medicine after the stock pull succeeds.
  select coalesce(
    jsonb_agg(
      jsonb_build_object(
        'id', m.id,
        'external_key', m.external_key,
        'name_tg', m.name_tg,
        'name_ru', m.name_ru,
        'name_en', m.name_en,
        'search_name', m.search_name,
        'active_ingredient_tg', m.active_ingredient_tg,
        'active_ingredient_ru', m.active_ingredient_ru,
        'dosage', m.dosage,
        'dosage_form_tg', m.dosage_form_tg,
        'dosage_form_ru', m.dosage_form_ru,
        'barcode', m.barcode,
        'analog_group_id', m.analog_group_id,
        'unit', m.unit,
        'is_prescription', m.is_prescription,
        'is_verified', m.is_verified,
        'category_key', m.category_key,
        'is_otc', m.is_otc,
        'dose_mg', m.dose_mg,
        'deleted_at', m.deleted_at,
        'version', m.version,
        'server_updated_at', m.server_updated_at
      ) order by m.server_updated_at, m.id
    ),
    '[]'::jsonb
  ) into v_medicines
  from public.medicines m
  where m.org_id = v_staff.org_id
    and m.external_key like 'custom-%'
    and m.server_updated_at <= v_high_water;

  return v_base || jsonb_build_object(
    'inventory', v_inventory,
    'batches', v_batches,
    'medicines', v_medicines
  );
end $$;

revoke all on function public.pull_inventory_delta_v1_legacy(uuid,timestamptz,uuid,integer)
  from public, anon, authenticated;
grant execute on function public.pull_inventory_delta_v1_legacy(uuid,timestamptz,uuid,integer)
  to service_role;
revoke all on function public.pull_inventory_delta_v1(uuid,timestamptz,uuid,integer)
  from public, anon;
grant execute on function public.pull_inventory_delta_v1(uuid,timestamptz,uuid,integer)
  to authenticated, service_role;

comment on function public.pull_inventory_delta_v1(uuid,timestamptz,uuid,integer) is
  'Tenant-checked inventory cursor plus batch/expiry metadata and organization custom medicines.';

-- <<< END 0027_sync_pull_metadata.sql


--
-- >>> BEGIN 0028_roundtrip_stock_batch_id.sql
-- Source: supabase/migrations/0028_roundtrip_stock_batch_id.sql
--
-- =============================================================================
-- Dorukhona 0028: make stock-receipt batch IDs round-trip safely.
--
-- 0026 is already installed in production. Recreate its wrapper body in place
-- with the optional client batch UUID; the idempotency and tenant checks remain
-- unchanged. This is additive and keeps old clients compatible.
-- =============================================================================

create or replace function public.apply_sync_operation_v1(p_operation jsonb)
returns jsonb
language plpgsql
security definer
set search_path = public, pg_temp
as $$
declare
  v_user_id uuid := auth.uid();
  v_staff public.staff_profiles;
  v_type text;
  v_payload jsonb;
  v_client_uuid uuid;
  v_duplicate_result jsonb;
  v_result jsonb;
  v_medicine_id uuid;
  v_pharmacy_id uuid;
  v_batch_id uuid;
  v_qty numeric;
  v_min_threshold numeric;
  v_purchase_price numeric;
  v_retail_price numeric;
  v_existing_min_threshold numeric;
  v_existing_purchase_price numeric;
  v_existing_retail_price numeric;
  v_occurred_at timestamptz;
  v_batch_number text;
  v_expiry_date date;
  v_existing boolean;
  v_existing_org_id uuid;
  v_is_otc boolean;
  v_analog_group_id uuid;
  v_unit text;
begin
  if v_user_id is null then
    raise exception 'not_authenticated' using errcode = '42501';
  end if;
  if p_operation is null or jsonb_typeof(p_operation) <> 'object' then
    raise exception 'invalid_sync_operation' using errcode = '22023';
  end if;

  v_type := nullif(btrim(p_operation ->> 'type'), '');
  v_payload := coalesce(p_operation -> 'payload', '{}'::jsonb);
  v_client_uuid := nullif(p_operation ->> 'client_uuid', '')::uuid;
  if v_client_uuid is null or v_type is null or jsonb_typeof(v_payload) <> 'object' then
    raise exception 'invalid_sync_operation_fields' using errcode = '22023';
  end if;

  -- The legacy function performs its own authenticated staff lookup. We need
  -- the same lookup only for the new tenant-scoped paths below.
  if v_type = 'medicine_upsert'
     or v_type in ('stock_receipt', 'stocktake', 'write_off') then
    select s.* into v_staff
    from public.staff_profiles s
    where s.user_id = v_user_id
      and s.is_active
      and s.deleted_at is null
    order by s.created_at
    limit 1;
    if v_staff.id is null then
      raise exception 'staff_profile_not_found' using errcode = '42501';
    end if;
  end if;

  if v_type = 'medicine_upsert' then
    if v_staff.role::text not in ('director', 'manager') then
      raise exception 'medicine_write_role_denied' using errcode = '42501';
    end if;
    v_medicine_id := nullif(v_payload ->> 'medicine_id', '')::uuid;
    if v_medicine_id is null
       or nullif(btrim(v_payload ->> 'name_tg'), '') is null then
      raise exception 'medicine_fields_required' using errcode = '22023';
    end if;

    -- Reserve the same idempotency key used by all other sync operations before
    -- touching the catalog. A failed transaction rolls this marker back.
    insert into public.processed_operations(
      client_uuid, op_type, pharmacy_id, device_uuid, staff_id, result
    ) values (
      v_client_uuid, v_type, null,
      nullif(left(coalesce(p_operation ->> 'device_id', v_payload ->> 'device_id'), 128), ''),
      v_staff.id,
      jsonb_build_object('status', 'processing', 'client_uuid', v_client_uuid)
    ) on conflict (client_uuid) do nothing;

    if not found then
      select result into v_duplicate_result
      from public.processed_operations
      where client_uuid = v_client_uuid;
      return jsonb_build_object(
        'status', 'duplicate',
        'client_uuid', v_client_uuid,
        'result', coalesce(v_duplicate_result, '{}'::jsonb)
      );
    end if;

    select exists(
      select 1 from public.medicines m where m.id = v_medicine_id
    ) into v_existing;
    if v_existing then
      select m.org_id into v_existing_org_id
      from public.medicines m
      where m.id = v_medicine_id
      for update;
      if v_existing_org_id is distinct from v_staff.org_id then
        raise exception 'medicine_org_access_denied' using errcode = '42501';
      end if;
    end if;

    v_is_otc := coalesce(nullif(v_payload ->> 'is_otc', '')::boolean, true);
    v_unit := coalesce(nullif(left(btrim(v_payload ->> 'unit'), 16), ''), 'дона');
    v_analog_group_id := nullif(v_payload ->> 'analog_group_id', '')::uuid;
    if v_analog_group_id is not null and not exists (
      select 1 from public.analog_groups g where g.id = v_analog_group_id
    ) then
      v_analog_group_id := null;
    end if;

    if v_existing then
      update public.medicines
         set name_tg = left(btrim(v_payload ->> 'name_tg'), 220),
             name_ru = nullif(left(btrim(coalesce(v_payload ->> 'name_ru', '')), 220), ''),
             active_ingredient_tg = nullif(left(btrim(coalesce(v_payload ->> 'active_ingredient_tg', '')), 180), ''),
             active_ingredient_ru = nullif(left(btrim(coalesce(v_payload ->> 'active_ingredient_ru', '')), 180), ''),
             dosage = nullif(left(btrim(coalesce(v_payload ->> 'dosage', '')), 120), ''),
             dosage_form_tg = nullif(left(btrim(coalesce(v_payload ->> 'dosage_form_tg', '')), 80), ''),
             dosage_form_ru = nullif(left(btrim(coalesce(v_payload ->> 'dosage_form_ru', '')), 80), ''),
             barcode = nullif(left(btrim(coalesce(v_payload ->> 'barcode', '')), 64), ''),
             analog_group_id = v_analog_group_id,
             unit = v_unit,
             is_prescription = not v_is_otc,
             is_verified = false,
             is_active = true,
             category_key = coalesce(nullif(left(btrim(v_payload ->> 'category_key'), 64), ''), 'other'),
             is_otc = v_is_otc,
             dose_mg = coalesce(nullif(v_payload ->> 'dose_mg', '')::numeric, 0),
             external_key = 'custom-' || v_medicine_id::text,
             deleted_at = null,
             version = version + 1,
             updated_at = now(),
             server_updated_at = clock_timestamp()
       where id = v_medicine_id;
    else
      insert into public.medicines(
        id, org_id, name_tg, name_ru,
        active_ingredient_tg, active_ingredient_ru, dosage,
        dosage_form_tg, dosage_form_ru, barcode, analog_group_id,
        unit, is_prescription, is_verified, is_active,
        category_key, is_otc, dose_mg, external_key
      ) values (
        v_medicine_id, v_staff.org_id,
        left(btrim(v_payload ->> 'name_tg'), 220),
        nullif(left(btrim(coalesce(v_payload ->> 'name_ru', '')), 220), ''),
        nullif(left(btrim(coalesce(v_payload ->> 'active_ingredient_tg', '')), 180), ''),
        nullif(left(btrim(coalesce(v_payload ->> 'active_ingredient_ru', '')), 180), ''),
        nullif(left(btrim(coalesce(v_payload ->> 'dosage', '')), 120), ''),
        nullif(left(btrim(coalesce(v_payload ->> 'dosage_form_tg', '')), 80), ''),
        nullif(left(btrim(coalesce(v_payload ->> 'dosage_form_ru', '')), 80), ''),
        nullif(left(btrim(coalesce(v_payload ->> 'barcode', '')), 64), ''),
        v_analog_group_id,
        v_unit, not v_is_otc, false, true,
        coalesce(nullif(left(btrim(v_payload ->> 'category_key'), 64), ''), 'other'),
        v_is_otc,
        coalesce(nullif(v_payload ->> 'dose_mg', '')::numeric, 0),
        'custom-' || v_medicine_id::text
      );
    end if;

    v_result := jsonb_build_object(
      'status', 'applied', 'client_uuid', v_client_uuid,
      'server_id', v_medicine_id, 'org_id', v_staff.org_id
    );
    update public.processed_operations
       set result = v_result, processed_at = clock_timestamp()
     where client_uuid = v_client_uuid;
    return v_result;
  end if;

  if v_type in ('stock_receipt', 'stocktake', 'write_off') then
    -- Validate the target before the legacy delegate can write a movement.
    if v_staff.role::text not in ('director', 'manager', 'pharmacist') then
      raise exception 'stock_operation_role_denied' using errcode = '42501';
    end if;
    v_pharmacy_id := nullif(v_payload ->> 'pharmacy_id', '')::uuid;
    v_medicine_id := nullif(v_payload ->> 'medicine_id', '')::uuid;
    v_qty := nullif(v_payload ->> 'quantity_delta', '')::numeric;
    if v_pharmacy_id is null or v_medicine_id is null or v_qty is null then
      raise exception 'stock_operation_fields_required' using errcode = '22023';
    end if;
    if not exists (
      select 1 from public.pharmacies p
      where p.id = v_pharmacy_id and p.org_id = v_staff.org_id
        and p.is_active and p.deleted_at is null
    ) or (v_staff.role::text <> 'director' and v_staff.pharmacy_id is distinct from v_pharmacy_id) then
      raise exception 'stock_pharmacy_access_denied' using errcode = '42501';
    end if;
    if not exists (
      select 1 from public.medicines m
      where m.id = v_medicine_id
        and (m.org_id is null or m.org_id = v_staff.org_id)
        and m.is_active and m.deleted_at is null
    ) then
      raise exception 'stock_medicine_access_denied' using errcode = '42501';
    end if;

    -- A retry is delegated immediately. The legacy idempotency marker is the
    -- source of truth and prevents metadata/batch duplication on retries.
    if exists (select 1 from public.processed_operations where client_uuid = v_client_uuid) then
      return public.apply_sync_operation_v1_legacy(p_operation);
    end if;

    v_result := public.apply_sync_operation_v1_legacy(p_operation);
    if v_result ->> 'status' <> 'applied' then
      return v_result;
    end if;

    v_occurred_at := coalesce(
      nullif(v_payload ->> 'occurred_at', '')::timestamptz,
      nullif(p_operation ->> 'occurred_at', '')::timestamptz,
      clock_timestamp()
    );
    select i.min_threshold, i.purchase_price, i.retail_price
      into v_existing_min_threshold, v_existing_purchase_price, v_existing_retail_price
    from public.inventory i
    where i.pharmacy_id = v_pharmacy_id and i.medicine_id = v_medicine_id
    for update;
    v_min_threshold := case
      when v_payload ? 'min_threshold'
        then coalesce(nullif(v_payload ->> 'min_threshold', '')::numeric, 0)
      else coalesce(v_existing_min_threshold, 0)
    end;
    v_purchase_price := case
      when v_payload ? 'purchase_price'
        then coalesce(nullif(v_payload ->> 'purchase_price', '')::numeric, 0)
      else coalesce(v_existing_purchase_price, 0)
    end;
    v_retail_price := case
      when v_payload ? 'retail_price'
        then coalesce(nullif(v_payload ->> 'retail_price', '')::numeric, 0)
      else coalesce(v_existing_retail_price, 0)
    end;

    insert into public.inventory as i(
      pharmacy_id, medicine_id, min_threshold, purchase_price, retail_price,
      is_active, server_updated_at
    ) values (
      v_pharmacy_id, v_medicine_id, v_min_threshold, v_purchase_price, v_retail_price,
      true, clock_timestamp()
    ) on conflict (pharmacy_id, medicine_id) do update
      set min_threshold = excluded.min_threshold,
          purchase_price = excluded.purchase_price,
          retail_price = excluded.retail_price,
          is_active = true,
          version = i.version + 1,
          updated_at = now(),
          server_updated_at = clock_timestamp();

    if v_type = 'stock_receipt' then
      v_batch_number := nullif(left(btrim(v_payload ->> 'batch_number'), 120), '');
      v_expiry_date := nullif(v_payload ->> 'expiry_date', '')::date;
      -- New clients send the local batch UUID so a pull on the same device
      -- upserts the existing batch instead of creating a second local row.
      -- Older clients omit it and keep the server-generated fallback.
      v_batch_id := coalesce(nullif(v_payload ->> 'batch_id', '')::uuid, gen_random_uuid());
      if exists (select 1 from public.inventory_batches b where b.id = v_batch_id) then
        raise exception 'batch_id_conflict' using errcode = '23505';
      end if;
      insert into public.inventory_batches(
        id, pharmacy_id, medicine_id, batch_number, expiry_date, quantity,
        purchase_price, retail_price, received_at, server_updated_at
      ) values (
        v_batch_id, v_pharmacy_id, v_medicine_id, v_batch_number, v_expiry_date, v_qty,
        v_purchase_price, v_retail_price, v_occurred_at, clock_timestamp()
      );
      perform public.fn_recalc_inventory(v_pharmacy_id, v_medicine_id);
    end if;
    return v_result;
  end if;

  return public.apply_sync_operation_v1_legacy(p_operation);
end $$;

revoke all on function public.apply_sync_operation_v1_legacy(jsonb) from public, anon, authenticated;
grant execute on function public.apply_sync_operation_v1_legacy(jsonb) to service_role;
revoke all on function public.apply_sync_operation_v1(jsonb) from public, anon;
grant execute on function public.apply_sync_operation_v1(jsonb) to authenticated, service_role;

comment on function public.apply_sync_operation_v1(jsonb) is
  'Authenticated atomic medicine/sale/return/stock/staff/shift sync with round-trippable stock batch IDs.';

-- <<< END 0028_roundtrip_stock_batch_id.sql


--
-- >>> BEGIN 0029_stock_medicine_stub.sql
-- Source: supabase/migrations/0029_stock_medicine_stub.sql
--
-- =============================================================================
-- Дорухона / Dorukhona  ·  Миграция 0029: приёмка товара из локального каталога
--
-- ПРОБЛЕМА
--
-- Приложение поставляет в APK справочник из 1201 препарата (тот же, что
-- публикует tools/catalog), а на сервере строки medicines появляются только
-- после публикации каталога (`Catalog weekly sync`). Пока каталог не
-- опубликован, на сервере лежат лишь 24 сеяных препарата.
--
-- apply_sync_operation_v1 на любую операцию склада требовала, чтобы medicine_id
-- уже существовал в public.medicines, иначе поднимала
-- `stock_medicine_access_denied` с кодом 42501 (insufficient_privilege).
-- PostgREST отдаёт такой код как HTTP 403, Worker считал это отказом сессии и
-- ронял ВСЮ пачку, а телефон показывал «Сессия отклонена сервером». Итог:
-- после приёмки любого товара из справочника синхронизация переставала идти.
--
-- ЧТО ДЕЛАЕТ ЭТА МИГРАЦИЯ
--
-- В ветке складских операций (stock_receipt / write_off / stocktake):
--   1. если препарата нет на сервере вообще — создаёт локальную (org-owned)
--      запись medicines из данных, присланных устройством;
--   2. если препарат принадлежит ДРУГОЙ организации — отказ (граница тенанта,
--      42501, менять нельзя);
--   3. если препарат есть, но неактивен/удалён — бизнес-ошибка 22023
--      (`stock_medicine_unavailable`), чтобы Worker отклонил только эту
--      операцию, а не всю пачку.
--
-- Правка вносится точечной заменой блока в уже применённой функции: так
-- невозможно случайно потерять остальные ветки (продажа, смена, возврат,
-- medicine_upsert). Если ожидаемый блок не найден — миграция падает целиком
-- и ничего не меняет.
--
-- Повторный запуск безопасен: после первого применения шаблон уже заменён,
-- поэтому миграция просто ничего не делает.
-- =============================================================================

do $mig$
declare
    v_def text;
    v_old text := $old$    if not exists (
      select 1 from public.medicines m
      where m.id = v_medicine_id
        and (m.org_id is null or m.org_id = v_staff.org_id)
        and m.is_active and m.deleted_at is null
    ) then
      raise exception 'stock_medicine_access_denied' using errcode = '42501';
    end if;$old$;
    v_new text := $new$    -- Препарата может не быть на сервере: каталог публикуется
    -- отдельным workflow, а приёмка должна работать сразу после установки APK.
    -- Создаём локальную запись из данных, которые прислало устройство.
    if not exists (select 1 from public.medicines m where m.id = v_medicine_id) then
      insert into public.medicines (
        id, org_id, name_tg, name_ru, external_key, search_name,
        category_key, is_otc, dose_mg, unit, is_prescription,
        is_verified, is_active
      ) values (
        v_medicine_id,
        v_staff.org_id,
        coalesce(
          nullif(left(btrim(coalesce(v_payload ->> 'medicine_name', '')), 220), ''),
          'Товар ' || left(v_medicine_id::text, 8)
        ),
        nullif(left(btrim(coalesce(v_payload ->> 'name_ru', '')), 220), ''),
        coalesce(
          nullif(left(btrim(coalesce(v_payload ->> 'external_key', '')), 120), ''),
          'custom-' || v_medicine_id::text
        ),
        lower(coalesce(
          nullif(left(btrim(coalesce(v_payload ->> 'medicine_name', '')), 220), ''),
          'Товар ' || left(v_medicine_id::text, 8)
        )),
        coalesce(nullif(left(btrim(coalesce(v_payload ->> 'category_key', '')), 64), ''), 'other'),
        coalesce(nullif(v_payload ->> 'is_otc', '')::boolean, true),
        coalesce(nullif(v_payload ->> 'dose_mg', '')::numeric, 0),
        coalesce(nullif(left(btrim(coalesce(v_payload ->> 'unit', '')), 16), ''), 'дона'),
        not coalesce(nullif(v_payload ->> 'is_otc', '')::boolean, true),
        false,
        true
      );
    end if;

    -- Чужой препарат — это граница организации, а не «нет в справочнике».
    if exists (
      select 1 from public.medicines m
      where m.id = v_medicine_id
        and m.org_id is not null
        and m.org_id <> v_staff.org_id
    ) then
      raise exception 'stock_medicine_foreign_org' using errcode = '42501';
    end if;

    -- Бизнес-отказ: Worker отклонит только эту операцию (HTTP 422), а не пачку.
    if not exists (
      select 1 from public.medicines m
      where m.id = v_medicine_id
        and m.is_active and m.deleted_at is null
    ) then
      raise exception 'stock_medicine_unavailable' using errcode = '22023';
    end if;$new$;
begin
    v_def := pg_get_functiondef('public.apply_sync_operation_v1(jsonb)'::regprocedure);

    if position(v_old in v_def) = 0 then
        if position('stock_medicine_unavailable' in v_def) > 0 then
            raise notice '0029 уже применена: блок создания препарата на месте';
            return;
        end if;
        raise exception '0029: ожидаемый блок stock-операции не найден в apply_sync_operation_v1';
    end if;

    execute replace(v_def, v_old, v_new);
end
$mig$;

-- <<< END 0029_stock_medicine_stub.sql
