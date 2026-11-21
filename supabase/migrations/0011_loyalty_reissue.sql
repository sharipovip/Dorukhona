-- Черновик восстановления карточки. До включения в приложении требуются
-- проверка процесса идентификации, интеграционные тесты и юридическая оценка.
alter table public.loyalty_card_tokens add column if not exists version bigint not null default 1;

-- Резервируем все использованные хэши: старый код не должен ожить после
-- второго перевыпуска или регистрации другой карточки. Уникальный индекс
-- обеспечивает атомарность даже при параллельных запросах.
create table if not exists public.loyalty_used_tokens (
  token_digest bytea primary key check (octet_length(token_digest)=32),
  customer_id uuid not null references public.loyalty_customers(id) on delete cascade,
  first_version bigint not null check (first_version >= 1),
  recorded_at timestamptz not null default clock_timestamp()
);
alter table public.loyalty_used_tokens enable row level security;
revoke all on public.loyalty_used_tokens from public, anon, authenticated;
insert into public.loyalty_used_tokens(token_digest,customer_id,first_version)
  select token_digest,customer_id,version from public.loyalty_card_tokens
  on conflict (token_digest) do nothing;

create or replace function public.reserve_loyalty_token()
returns trigger language plpgsql security definer set search_path=public, pg_temp as $$
begin
  if tg_op='UPDATE' then
    if new.token_digest=old.token_digest then return new; end if;
  end if;
  insert into public.loyalty_used_tokens(token_digest,customer_id,first_version)
    values (new.token_digest,new.customer_id,new.version);
  return new;
end $$;
revoke all on function public.reserve_loyalty_token() from public, anon, authenticated;
drop trigger if exists trg_reserve_loyalty_token on public.loyalty_card_tokens;
create trigger trg_reserve_loyalty_token before insert or update of token_digest
  on public.loyalty_card_tokens for each row execute function public.reserve_loyalty_token();

-- Аудит не содержит имён, телефона, паспорта или исходного QR.
create table if not exists public.loyalty_card_reissues (
  request_id uuid primary key,
  customer_id uuid not null references public.loyalty_customers(id) on delete cascade,
  actor_staff_id uuid not null references public.staff_profiles(id) on delete cascade,
  new_token_digest bytea not null check (octet_length(new_token_digest)=32),
  new_version bigint not null check (new_version >= 2),
  occurred_at timestamptz not null default clock_timestamp()
);
alter table public.loyalty_card_reissues enable row level security;
revoke all on public.loyalty_card_reissues from public, anon, authenticated;

-- Директор видит только версию и состояние; не видит старый QR или хэш.
create or replace function public.loyalty_card_status(p_customer_id uuid)
returns table(version bigint, revoked boolean)
language plpgsql stable security definer set search_path=public, pg_temp as $$
declare v_staff public.staff_profiles;
begin
  select s.* into v_staff from public.staff_profiles s
   where s.user_id=auth.uid() and s.is_active and s.deleted_at is null and s.role='director' limit 1;
  if v_staff.id is null or not exists (
    select 1 from public.loyalty_customers c
    where c.id=p_customer_id and c.org_id=v_staff.org_id
      and public.expense_director_has_access(c.org_id,c.home_pharmacy_id)
  ) then raise exception 'loyalty access denied' using errcode='42501'; end if;
  return query select t.version, (t.revoked_at is not null)
    from public.loyalty_card_tokens t where t.customer_id=p_customer_id;
end $$;
revoke all on function public.loyalty_card_status(uuid) from public, anon;
grant execute on function public.loyalty_card_status(uuid) to authenticated;

-- p_identity_checked означает только отметку сотрудника; автоматической
-- проверки паспорта или номера телефона она НЕ выполняет.
create or replace function public.reissue_loyalty_card(
  p_customer_id uuid, p_request_id uuid, p_expected_version bigint,
  p_new_qr text, p_identity_checked boolean
) returns jsonb
language plpgsql security definer set search_path=public, pg_temp as $$
declare
  v_staff public.staff_profiles;
  v_token public.loyalty_card_tokens;
  v_event public.loyalty_card_reissues;
  v_digest bytea;
  v_new_version bigint;
begin
  select s.* into v_staff from public.staff_profiles s
   where s.user_id=auth.uid() and s.is_active and s.deleted_at is null and s.role='director' limit 1;
  if v_staff.id is null or not exists (
    select 1 from public.loyalty_customers c
    where c.id=p_customer_id and c.org_id=v_staff.org_id
      and public.expense_director_has_access(c.org_id,c.home_pharmacy_id)
  ) then raise exception 'loyalty access denied' using errcode='42501'; end if;
  if p_request_id is null or p_expected_version is null or p_expected_version < 1
      or p_identity_checked is distinct from true or p_new_qr is null
      or p_new_qr !~ '^darmoncust:v1:[0-9a-f]{32}$' then
    raise exception 'invalid reissue request' using errcode='22023';
  end if;
  v_digest := pg_catalog.sha256(convert_to(p_new_qr,'UTF8'));
  -- Последовательность повторов и параллельных перевыпусков одной карты.
  select * into v_token from public.loyalty_card_tokens where customer_id=p_customer_id for update;
  if v_token.customer_id is null then raise exception 'card not found' using errcode='P0002'; end if;
  select * into v_event from public.loyalty_card_reissues where request_id=p_request_id;
  if v_event.request_id is not null then
    if v_event.customer_id <> p_customer_id or v_event.actor_staff_id <> v_staff.id
        or v_event.new_token_digest <> v_digest or v_event.new_version <> p_expected_version + 1 then
      raise exception 'reissue id conflict' using errcode='23505';
    end if;
    return jsonb_build_object('status',case when v_token.version=v_event.new_version then 'duplicate' else 'superseded' end,
      'version',v_event.new_version);
  end if;
  if v_token.version <> p_expected_version then raise exception 'card version conflict' using errcode='40001'; end if;
  if v_token.token_digest = v_digest then raise exception 'new code must differ' using errcode='22023'; end if;
  if v_token.version = 9223372036854775807 then raise exception 'card version limit' using errcode='22003'; end if;
  v_new_version := v_token.version + 1;
  update public.loyalty_card_tokens set token_digest=v_digest, version=v_new_version, revoked_at=null
    where customer_id=p_customer_id;
  insert into public.loyalty_card_reissues(request_id, customer_id, actor_staff_id, new_token_digest, new_version)
    values(p_request_id,p_customer_id,v_staff.id,v_digest,v_new_version);
  return jsonb_build_object('status','created','version',v_new_version);
end $$;
revoke all on function public.reissue_loyalty_card(uuid,uuid,bigint,text,boolean) from public, anon;
grant execute on function public.reissue_loyalty_card(uuid,uuid,bigint,text,boolean) to authenticated;
