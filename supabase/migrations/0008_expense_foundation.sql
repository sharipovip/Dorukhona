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
