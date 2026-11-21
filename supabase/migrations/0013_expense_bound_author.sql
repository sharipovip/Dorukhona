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
