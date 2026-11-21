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
