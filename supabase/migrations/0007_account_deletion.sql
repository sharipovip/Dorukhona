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
