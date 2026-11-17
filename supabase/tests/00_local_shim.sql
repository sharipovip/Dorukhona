-- =============================================================================
--  ЛОКАЛЬНЫЙ ШИМ SUPABASE (только для тестов на своём PostgreSQL, НЕ в проде!)
--  Эмулирует: роли anon/authenticated/service_role, схему auth, auth.uid(), auth.jwt()
--  Запуск: psql -f supabase/tests/00_local_shim.sql
-- =============================================================================
create schema if not exists auth;

do $$ begin
  if not exists (select 1 from pg_roles where rolname='anon') then create role anon nologin; end if;
  if not exists (select 1 from pg_roles where rolname='authenticated') then create role authenticated nologin; end if;
  if not exists (select 1 from pg_roles where rolname='service_role') then create role service_role nologin bypassrls; end if;
end $$;

create table if not exists auth.users (
  id uuid primary key default gen_random_uuid(),
  email text unique,
  encrypted_password text,
  raw_app_meta_data jsonb default '{}'::jsonb,
  raw_user_meta_data jsonb default '{}'::jsonb,
  created_at timestamptz not null default now()
);

-- Как в Supabase: JWT приходит в настройке request.jwt.claims
create or replace function auth.jwt() returns jsonb
language sql stable as $$
  select coalesce(nullif(current_setting('request.jwt.claims', true), ''), '{}')::jsonb
$$;

create or replace function auth.uid() returns uuid
language sql stable as $$
  select nullif(auth.jwt() ->> 'sub', '')::uuid
$$;

create or replace function auth.role() returns text
language sql stable as $$
  select coalesce(nullif(current_setting('request.jwt.claim.role', true), ''),
                  nullif(auth.jwt() ->> 'role', ''), 'anonymous')
$$;

grant usage on schema auth to anon, authenticated, service_role;
grant select on auth.users to service_role;
grant execute on all functions in schema auth to anon, authenticated, service_role;

-- Утилита тестов: подставить «токен» пользователя
create or replace function public.test_login(p_user uuid, p_claims jsonb default '{}'::jsonb)
returns void language plpgsql as $$
begin
  perform set_config('request.jwt.claims',
    jsonb_build_object('sub', p_user, 'role', 'authenticated') || p_claims, true);
  perform set_config('request.jwt.claim.role', 'authenticated', true);
end $$;
