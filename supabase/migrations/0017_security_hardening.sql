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
