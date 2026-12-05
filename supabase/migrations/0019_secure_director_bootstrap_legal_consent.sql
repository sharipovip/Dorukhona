-- =============================================================================
-- Дорухона / Dorukhona · 0019: secure director bootstrap + legal audit
--
-- The mobile onboarding flow is the only public path for creating an
-- organization. Keep the operation server-side, bind it to auth.uid(), require
-- the consent metadata written during signup, and retain a durable consent
-- record without granting clients direct table access.
-- =============================================================================

create table if not exists public.legal_consents (
  id                    uuid primary key default gen_random_uuid(),
  user_id               uuid not null references auth.users(id) on delete cascade,
  org_id                uuid references public.organizations(id) on delete set null,
  staff_id              uuid references public.staff_profiles(id) on delete set null,
  terms_version         text not null,
  privacy_version       text not null,
  client_consented_at   timestamptz not null,
  recorded_at           timestamptz not null default clock_timestamp(),
  source                text not null default 'android_director_registration'
);

create unique index if not exists uq_legal_consents_user_versions
  on public.legal_consents(user_id, terms_version, privacy_version);
create index if not exists idx_legal_consents_org
  on public.legal_consents(org_id, recorded_at desc);

alter table public.legal_consents enable row level security;
revoke all on public.legal_consents from public, anon, authenticated;

-- v2 is the only client-callable bootstrap entry point. It is deliberately a
-- new function name so the old six-argument overload can be disabled without
-- ambiguity in PostgREST.
create or replace function public.bootstrap_organization_v2(
    p_org_id              uuid,
    p_org_name            text,
    p_pharmacy_id         uuid,
    p_pharmacy_name       text,
    p_terms_version       text,
    p_privacy_version     text,
    p_legal_consent_at    timestamptz,
    p_address             text default null,
    p_director_name       text default null
)
returns jsonb
language plpgsql
security definer
set search_path = public, pg_temp
as $$
declare
    v_user_id             uuid := auth.uid();
    v_staff_id            uuid;
    v_org_id              uuid;
    v_pharm_id            uuid;
    v_existing_owner_id   uuid;
    v_existing_pharm_org uuid;
    v_meta                jsonb;
begin
    if v_user_id is null then
        raise exception 'not_authenticated' using errcode = '42501';
    end if;

    -- These versions are deployment-controlled values, not arbitrary text from
    -- a client. A future document revision must update this function and the
    -- app constants together.
    if p_terms_version is distinct from '1.0'
       or p_privacy_version is distinct from '1.1'
       or p_legal_consent_at is null then
        raise exception 'legal_consent_required' using errcode = '22023';
    end if;

    -- Signup metadata is set before the confirmation e-mail is sent. Requiring
    -- it here prevents a random authenticated account from calling bootstrap
    -- without having passed through the director consent step.
    select coalesce(u.raw_user_meta_data, '{}'::jsonb)
      into v_meta
      from auth.users u
     where u.id = v_user_id;

    if coalesce(v_meta ->> 'terms_version', '') <> p_terms_version
       or coalesce(v_meta ->> 'privacy_version', '') <> p_privacy_version
       or nullif(v_meta ->> 'legal_consent_at', '') is null then
        raise exception 'legal_consent_required' using errcode = '22023';
    end if;

    -- A confirmed account may retry after a timeout. If a profile already
    -- exists, return it and do not create a second organization.
    select s.id, s.org_id, s.pharmacy_id
      into v_staff_id, v_org_id, v_pharm_id
      from public.staff_profiles s
     where s.user_id = v_user_id
       and s.deleted_at is null
     order by s.created_at
     limit 1;

    if v_staff_id is not null then
        return jsonb_build_object(
            'created', false,
            'staff_id', v_staff_id,
            'org_id', v_org_id,
            'pharmacy_id', v_pharm_id
        );
    end if;

    if p_org_id is null or p_pharmacy_id is null then
        raise exception 'org_id_and_pharmacy_id_required' using errcode = '22023';
    end if;

    -- Never attach a new director to an organization owned by another user.
    -- UUID collision is unlikely, but this check is the actual tenant boundary.
    insert into public.organizations (id, name, owner_id, currency, timezone, locale)
    values (
        p_org_id,
        coalesce(nullif(trim(p_org_name), ''), 'Дорухона'),
        v_user_id,
        'TJS',
        'Asia/Dushanbe',
        'tg'
    )
    on conflict (id) do nothing;

    select o.id, o.owner_id
      into v_org_id, v_existing_owner_id
      from public.organizations o
     where o.id = p_org_id
     for update;

    if v_org_id is null then
        raise exception 'organization_create_failed' using errcode = 'P0001';
    end if;
    if v_existing_owner_id <> v_user_id then
        raise exception 'organization_owner_mismatch' using errcode = '42501';
    end if;

    -- A known pharmacy UUID must not be usable to join another tenant.
    insert into public.pharmacies (id, org_id, name, address)
    values (
        p_pharmacy_id,
        v_org_id,
        coalesce(nullif(trim(p_pharmacy_name), ''), 'Дорухона №1'),
        nullif(trim(p_address), '')
    )
    on conflict (id) do nothing;

    select p.id, p.org_id
      into v_pharm_id, v_existing_pharm_org
      from public.pharmacies p
     where p.id = p_pharmacy_id
     for update;

    if v_pharm_id is null then
        raise exception 'pharmacy_create_failed' using errcode = 'P0001';
    end if;
    if v_existing_pharm_org <> v_org_id then
        raise exception 'pharmacy_org_mismatch' using errcode = '42501';
    end if;

    insert into public.staff_profiles (
        user_id, org_id, pharmacy_id, full_name, role, is_active
    )
    values (
        v_user_id,
        v_org_id,
        v_pharm_id,
        coalesce(nullif(trim(p_director_name), ''), 'Директор'),
        'director',
        true
    )
    returning id into v_staff_id;

    insert into public.legal_consents (
        user_id,
        org_id,
        staff_id,
        terms_version,
        privacy_version,
        client_consented_at
    )
    values (
        v_user_id,
        v_org_id,
        v_staff_id,
        p_terms_version,
        p_privacy_version,
        p_legal_consent_at
    )
    on conflict (user_id, terms_version, privacy_version) do nothing;

    return jsonb_build_object(
        'created', true,
        'staff_id', v_staff_id,
        'org_id', v_org_id,
        'pharmacy_id', v_pharm_id
    );
end $$;

comment on function public.bootstrap_organization_v2(uuid, text, uuid, text, text, text, timestamptz, text, text) is
  'Secure director onboarding: binds auth.uid(), verifies signup legal metadata, creates one organization/branch/director atomically, and records legal consent.';

revoke all on function public.bootstrap_organization_v2(uuid, text, uuid, text, text, text, timestamptz, text, text) from public, anon;
grant execute on function public.bootstrap_organization_v2(uuid, text, uuid, text, text, text, timestamptz, text, text) to authenticated;

-- The old overload did not verify consent metadata and accepted an existing
-- organization id without checking its owner. Keep its definition for rollback
-- history, but make it unavailable to clients.
revoke all on function public.bootstrap_organization(uuid, text, uuid, text, text, text) from public, anon, authenticated;

DO $$
begin
  if to_regclass('public.legal_consents') is null then
    raise exception 'legal_consents table was not created';
  end if;
  if not exists (
    select 1 from pg_proc p
    join pg_namespace n on n.oid = p.pronamespace
    where n.nspname = 'public'
      and p.proname = 'bootstrap_organization_v2'
  ) then
    raise exception 'bootstrap_organization_v2 was not created';
  end if;
end $$;
