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
