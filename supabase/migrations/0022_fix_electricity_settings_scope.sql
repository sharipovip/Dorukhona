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
