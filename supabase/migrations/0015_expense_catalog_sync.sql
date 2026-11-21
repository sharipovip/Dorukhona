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
