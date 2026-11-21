-- ЧЕРНОВИК: серверная основа карточек. Перед применением в production нужны
-- тесты безопасности, правовая проверка и определение срока хранения данных.
-- Данные паспорта и фото здесь не хранятся: безопасная схема ещё не утверждена.
-- Клиент и касса к этому коду не подключены.

create table if not exists public.loyalty_customers (
  id uuid primary key,
  org_id uuid not null references public.organizations(id) on delete cascade,
  home_pharmacy_id uuid not null references public.pharmacies(id) on delete cascade,
  created_by uuid not null references public.staff_profiles(id) on delete cascade,
  first_name text not null check (char_length(btrim(first_name)) between 1 and 100),
  last_name text not null check (char_length(btrim(last_name)) between 1 and 100),
  phone text not null check (phone ~ '^\+?[0-9]{7,15}$'),
  birth_year smallint not null check (birth_year between 1900 and 2200),
  gender text not null check (gender in ('female','male','other','unspecified')),
  card_scope text not null check (card_scope in ('branch','network')),
  consent_recorded_at timestamptz not null,
  created_at timestamptz not null default clock_timestamp()
);
create index if not exists idx_loyalty_customer_org_branch
  on public.loyalty_customers(org_id, home_pharmacy_id, id);

-- На сервере храним только SHA-256 от случайного QR-кода. Доступ к таблице
-- токенов через REST запрещён всем клиентским ролям.
create table if not exists public.loyalty_card_tokens (
  customer_id uuid primary key references public.loyalty_customers(id) on delete cascade,
  token_digest bytea not null unique check (octet_length(token_digest) = 32),
  revoked_at timestamptz,
  created_at timestamptz not null default clock_timestamp()
);
alter table public.loyalty_customers enable row level security;
alter table public.loyalty_card_tokens enable row level security;
revoke all on public.loyalty_customers, public.loyalty_card_tokens from public, anon, authenticated;
grant select on public.loyalty_customers to authenticated;

drop policy if exists loyalty_customer_director_select on public.loyalty_customers;
create policy loyalty_customer_director_select on public.loyalty_customers
 for select to authenticated
 using (public.expense_director_has_access(org_id, home_pharmacy_id));

-- Директор регистрирует клиента и выбирает область действия. Предварительное
-- подтверждение согласия обязательно, но флаг не заменяет юридическую проверку.
-- Идемпотентность по клиентскому UUID: повтор с иными данными отклоняется.
create or replace function public.register_loyalty_customer(
  p_id uuid, p_home_pharmacy_id uuid, p_first_name text, p_last_name text,
  p_phone text, p_birth_year integer, p_gender text, p_scope text,
  p_qr_code text, p_consent boolean
) returns text language plpgsql security definer set search_path = public, pg_temp as $$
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
   where s.user_id = auth.uid() and s.is_active and s.deleted_at is null and s.role = 'director' limit 1;
  if v_staff.id is null or not public.expense_director_has_access(v_staff.org_id, p_home_pharmacy_id) then
    raise exception 'loyalty access denied' using errcode = '42501';
  end if;
  if p_id is null or p_consent is distinct from true or v_first is null or v_last is null
      or char_length(v_first) not between 1 and 100 or char_length(v_last) not between 1 and 100
      or v_phone is null or v_phone !~ '^\+?[0-9]{7,15}$'
      or p_birth_year is null or p_birth_year < 1900 or p_birth_year > extract(year from current_date)::integer
      or p_gender is null or p_gender not in ('female','male','other','unspecified')
      or p_scope is null or p_scope not in ('branch','network')
      or p_qr_code is null or p_qr_code !~ '^darmoncust:v1:[0-9a-f]{32}$' then
    raise exception 'invalid loyalty fields' using errcode = '22023';
  end if;
  v_hash := pg_catalog.sha256(convert_to(p_qr_code, 'UTF8'));
  insert into public.loyalty_customers(id, org_id, home_pharmacy_id, created_by,
      first_name, last_name, phone, birth_year, gender, card_scope, consent_recorded_at)
  values (p_id, v_staff.org_id, p_home_pharmacy_id, v_staff.id,
      v_first, v_last, v_phone, p_birth_year, p_gender, p_scope, clock_timestamp())
  on conflict (id) do nothing returning id into v_inserted;
  if v_inserted is not null then
    insert into public.loyalty_card_tokens(customer_id, token_digest) values (p_id, v_hash);
    return 'created';
  end if;
  select * into v_existing from public.loyalty_customers where id = p_id;
  if v_existing.org_id = v_staff.org_id and v_existing.home_pharmacy_id = p_home_pharmacy_id
      and v_existing.created_by = v_staff.id and v_existing.first_name = v_first
      and v_existing.last_name = v_last and v_existing.phone = v_phone
      and v_existing.birth_year = p_birth_year and v_existing.gender = p_gender
      and v_existing.card_scope = p_scope and exists (
          select 1 from public.loyalty_card_tokens t
          where t.customer_id = p_id and t.token_digest = v_hash and t.revoked_at is null
      ) then
    return 'duplicate';
  end if;
  raise exception 'loyalty id conflict' using errcode = '23505';
end $$;
revoke all on function public.register_loyalty_customer(uuid,uuid,text,text,text,integer,text,text,text,boolean) from public, anon;
grant execute on function public.register_loyalty_customer(uuid,uuid,text,text,text,integer,text,text,text,boolean) to authenticated;

-- Идентификатор карточки не является авторизацией и не подтверждает личность.
-- Кассир получает только минимум для ручной проверки личности, не историю,
-- паспорт или полный телефон. Вызов ограничен организацией и своим филиалом;
-- директор может выбирать филиал своей сети.
create or replace function public.lookup_loyalty_card(p_pharmacy_id uuid, p_qr_code text)
returns table(customer_id uuid, first_name text, last_name text, phone_last4 text, verification_required boolean)
language plpgsql stable security definer set search_path = public, pg_temp as $$
declare v_staff public.staff_profiles;
begin
  select s.* into v_staff from public.staff_profiles s
  where s.user_id = auth.uid() and s.is_active and s.deleted_at is null limit 1;
  if v_staff.id is null or v_staff.role not in ('director','manager','pharmacist','cashier')
      or not exists (select 1 from public.pharmacies p join public.organizations o on o.id=p.org_id
           where p.id=p_pharmacy_id and p.org_id=v_staff.org_id and p.is_active and p.deleted_at is null and o.is_active)
      or (v_staff.role <> 'director' and v_staff.pharmacy_id is distinct from p_pharmacy_id) then
    raise exception 'loyalty access denied' using errcode = '42501';
  end if;
  if p_qr_code is null or p_qr_code !~ '^darmoncust:v1:[0-9a-f]{32}$' then
    raise exception 'invalid loyalty code' using errcode = '22023';
  end if;
  return query
    select c.id, c.first_name, c.last_name, right(c.phone, 4), true
    from public.loyalty_card_tokens t join public.loyalty_customers c on c.id=t.customer_id
    where t.token_digest=pg_catalog.sha256(convert_to(p_qr_code, 'UTF8')) and t.revoked_at is null
      and c.org_id=v_staff.org_id and (c.card_scope='network' or c.home_pharmacy_id=p_pharmacy_id);
end $$;
revoke all on function public.lookup_loyalty_card(uuid,text) from public, anon;
grant execute on function public.lookup_loyalty_card(uuid,text) to authenticated;
