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
