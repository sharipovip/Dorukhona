-- Ограничение поисков и минимальный аудит. Не хранить QR, имена, телефоны,
-- паспортные данные, состав покупок или историю заболеваний в этих таблицах.
create table public.loyalty_lookup_limits (
  staff_id uuid not null references public.staff_profiles(id) on delete cascade,
  minute_start timestamptz not null,
  attempts integer not null check(attempts between 1 and 30),
  primary key(staff_id, minute_start)
);
create index idx_loyalty_lookup_limits_time on public.loyalty_lookup_limits(minute_start);
create table public.loyalty_lookup_audit (
  id bigint generated always as identity primary key,
  staff_id uuid not null references public.staff_profiles(id) on delete cascade,
  pharmacy_id uuid not null references public.pharmacies(id) on delete cascade,
  customer_id uuid references public.loyalty_customers(id) on delete set null,
  found boolean not null,
  occurred_at timestamptz not null default clock_timestamp()
);
create index idx_loyalty_lookup_audit_time on public.loyalty_lookup_audit(occurred_at);
alter table public.loyalty_lookup_limits enable row level security;
alter table public.loyalty_lookup_audit enable row level security;
revoke all on public.loyalty_lookup_limits, public.loyalty_lookup_audit from public,anon,authenticated;
revoke all on sequence public.loyalty_lookup_audit_id_seq from public,anon,authenticated;

-- Удаляет технические счётчики старше двух дней и журнал старше 90 дней.
-- Доступна только владельцу БД/привилегированной задаче, не API-клиентам.
create or replace function public.cleanup_loyalty_lookup_audit() returns void
language plpgsql security definer set search_path=public,pg_temp as $$
begin
  delete from public.loyalty_lookup_limits where minute_start < clock_timestamp()-interval '2 days';
  delete from public.loyalty_lookup_audit where occurred_at < clock_timestamp()-interval '90 days';
end $$;
revoke all on function public.cleanup_loyalty_lookup_audit() from public,anon,authenticated;

create or replace function public.lookup_loyalty_card(p_pharmacy_id uuid,p_qr_code text)
returns table(customer_id uuid,first_name text,last_name text,phone_last4 text,verification_required boolean)
language plpgsql volatile security definer set search_path=public,pg_temp as $$
declare
  v_staff public.staff_profiles;
  v_customer public.loyalty_customers;
  v_window timestamptz := date_trunc('minute',clock_timestamp());
  v_attempt integer;
begin
  select s.* into v_staff from public.staff_profiles s
  where s.user_id=auth.uid() and s.is_active and s.deleted_at is null limit 1;
  if v_staff.id is null or v_staff.role not in ('director','manager','pharmacist','cashier')
      or not exists (select 1 from public.pharmacies p join public.organizations o on o.id=p.org_id
           where p.id=p_pharmacy_id and p.org_id=v_staff.org_id and p.is_active and p.deleted_at is null and o.is_active)
      or (v_staff.role <> 'director' and v_staff.pharmacy_id is distinct from p_pharmacy_id) then
    raise exception 'loyalty access denied' using errcode='42501';
  end if;
  if p_qr_code is null or p_qr_code !~ '^darmoncust:v1:[0-9a-f]{32}$' then
    raise exception 'invalid loyalty code' using errcode='22023';
  end if;
  insert into public.loyalty_lookup_limits(staff_id,minute_start,attempts)
    values(v_staff.id,v_window,1)
    on conflict (staff_id,minute_start) do update set attempts=loyalty_lookup_limits.attempts+1
      where loyalty_lookup_limits.attempts<30
    returning attempts into v_attempt;
  if v_attempt is null then raise exception 'loyalty lookup rate limited' using errcode='P0001'; end if;
  select c.* into v_customer
    from public.loyalty_card_tokens t join public.loyalty_customers c on c.id=t.customer_id
    where t.token_digest=pg_catalog.sha256(convert_to(p_qr_code,'UTF8')) and t.revoked_at is null
      and c.org_id=v_staff.org_id and (c.card_scope='network' or c.home_pharmacy_id=p_pharmacy_id);
  insert into public.loyalty_lookup_audit(staff_id,pharmacy_id,customer_id,found)
    values(v_staff.id,p_pharmacy_id,v_customer.id,v_customer.id is not null);
  if v_customer.id is not null then
    return query select v_customer.id,v_customer.first_name,v_customer.last_name,right(v_customer.phone,4),true;
  end if;
end $$;
revoke all on function public.lookup_loyalty_card(uuid,text) from public,anon;
grant execute on function public.lookup_loyalty_card(uuid,text) to authenticated;
