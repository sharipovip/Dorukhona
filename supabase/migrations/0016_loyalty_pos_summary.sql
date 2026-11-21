-- Client-card POS integration (no item-level history and no customer id in sales).
-- The QR is a random opaque token; no passport/date-of-birth/gender is collected.

-- Remove the unused draft registration signature with unnecessary personal fields.
revoke all on function public.register_loyalty_customer(uuid,uuid,text,text,text,integer,text,text,text,boolean) from public,anon,authenticated;
drop function if exists public.register_loyalty_customer(uuid,uuid,text,text,text,integer,text,text,text,boolean);
alter table public.loyalty_customers drop column if exists birth_year;
alter table public.loyalty_customers drop column if exists gender;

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
