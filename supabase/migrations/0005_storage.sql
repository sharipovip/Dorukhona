-- =============================================================================
--  Дорухона — Миграция 0005: файловое хранилище (Supabase Storage)
--
--  Решение: основное хранилище — Supabase Storage (входит в тариф, карта не нужна).
--  Cloudflare R2 оставлен как опция на будущее (включается переменной
--  STORAGE_BACKEND=r2 в Worker/приложении, без изменения БД и кода экранов).
--
--  Бакеты:
--    media              — фото препаратов. Публичный чтение, запись только заведующий/директор.
--    docs               — сканы накладных, акты, прочие документы. Приватный.
--    snapshots          — снапшоты и недельные дельты каталога. Приватный, только сервер.
--
--  Соглашение о путях (важно: по нему строятся политики доступа).
--  Первый сегмент пути ВСЕГДА org_id — public.storage_org_id() берёт split_part(name, '/', 1),
--  второй сегмент — pharmacy_id (только для документов):
--    {org_id}/medicine-images/{medicine_id}.jpg
--    {org_id}/{pharmacy_id}/documents/{yyyy}/{mm}/{uuid}.pdf
--    snapshots/v{version}/catalog-{version}.jsonl.gz   (бакет snapshots, доступ service_role)
-- =============================================================================

-- -----------------------------------------------------------------------------
-- 1. Хелперы разбора пути (работают и без схемы storage)
-- -----------------------------------------------------------------------------
create or replace function public.storage_org_id(p_name text)
returns uuid
language sql
immutable
as $$
  select nullif(split_part(p_name, '/', 1), '')::uuid
$$;

create or replace function public.storage_pharmacy_id(p_name text)
returns uuid
language sql
immutable
as $$
  select nullif(split_part(p_name, '/', 2), '')::uuid
$$;

comment on function public.storage_org_id(text) is
  'Первый сегмент пути файла = org_id. По нему строятся RLS-политики storage.objects.';

grant execute on function public.storage_org_id(text), public.storage_pharmacy_id(text)
  to authenticated, service_role;

-- -----------------------------------------------------------------------------
-- 2. Бакеты (только в Supabase — локально схемы storage нет, поэтому guard)
-- -----------------------------------------------------------------------------
do $$
begin
  if not exists (select 1 from information_schema.schemata where schema_name = 'storage') then
    raise notice 'Схема storage не найдена (локальный PostgreSQL) — создание бакетов пропущено';
    return;
  end if;

  -- фото препаратов: публичное чтение (это витрина, не персональные данные)
  insert into storage.buckets (id, name, public, file_size_limit, allowed_mime_types)
  values ('media', 'media', true, 2097152,
          array['image/jpeg','image/png','image/webp','image/avif'])
  on conflict (id) do update
    set public = true,
        file_size_limit = 2097152,
        allowed_mime_types = array['image/jpeg','image/png','image/webp','image/avif'];

  -- накладные и документы: приватно, только своя организация
  insert into storage.buckets (id, name, public, file_size_limit, allowed_mime_types)
  values ('docs', 'docs', false, 10485760,
          array['application/pdf','image/jpeg','image/png','image/webp'])
  on conflict (id) do update
    set public = false,
        file_size_limit = 10485760,
        allowed_mime_types = array['application/pdf','image/jpeg','image/png','image/webp'];

  -- снапшоты каталога: приватно, доступ через подписанные ссылки (Worker / Edge Function)
  insert into storage.buckets (id, name, public, file_size_limit)
  values ('snapshots', 'snapshots', false, 104857600)
  on conflict (id) do update set public = false, file_size_limit = 104857600;

  raise notice 'Бакеты storage готовы: media (public), docs (private), snapshots (private)';
end $$;

-- -----------------------------------------------------------------------------
-- 3. Политики на storage.objects
-- -----------------------------------------------------------------------------
do $$
begin
  if not exists (select 1 from information_schema.schemata where schema_name = 'storage') then
    return;
  end if;

  -- -------- medicine-images --------
  drop policy if exists "darmon_images_read" on storage.objects;
  create policy "darmon_images_read" on storage.objects
    for select to anon, authenticated
    using (bucket_id = 'media');

  drop policy if exists "darmon_images_write" on storage.objects;
  create policy "darmon_images_write" on storage.objects
    for insert to authenticated
    with check (
      bucket_id = 'media'
      and public.storage_org_id(name) = public.my_org_id()
      and public.is_manager_up()
    );

  drop policy if exists "darmon_images_update" on storage.objects;
  create policy "darmon_images_update" on storage.objects
    for update to authenticated
    using (
      bucket_id = 'media'
      and public.storage_org_id(name) = public.my_org_id()
      and public.is_manager_up()
    );

  drop policy if exists "darmon_images_delete" on storage.objects;
  create policy "darmon_images_delete" on storage.objects
    for delete to authenticated
    using (
      bucket_id = 'media'
      and public.storage_org_id(name) = public.my_org_id()
      and public.is_director()
    );

  -- -------- documents (накладные) --------
  drop policy if exists "darmon_docs_read" on storage.objects;
  create policy "darmon_docs_read" on storage.objects
    for select to authenticated
    using (
      bucket_id = 'docs'
      and public.storage_org_id(name) = public.my_org_id()
      and (public.is_manager_up() or public.storage_pharmacy_id(name) = public.my_pharmacy_id())
    );

  drop policy if exists "darmon_docs_write" on storage.objects;
  create policy "darmon_docs_write" on storage.objects
    for insert to authenticated
    with check (
      bucket_id = 'docs'
      and public.storage_org_id(name) = public.my_org_id()
      and public.storage_pharmacy_id(name) = public.my_pharmacy_id()
      and public.is_manager_up()
    );

  drop policy if exists "darmon_docs_delete" on storage.objects;
  create policy "darmon_docs_delete" on storage.objects
    for delete to authenticated
    using (
      bucket_id = 'docs'
      and public.storage_org_id(name) = public.my_org_id()
      and public.is_director()
    );

  -- -------- catalog-snapshots --------
  -- Политик для anon/authenticated НЕТ намеренно: приложение получает
  -- подписанную ссылку от Worker'а (service_role) через fn_catalog_manifest().
  raise notice 'Политики storage.objects применены';
end $$;

-- -----------------------------------------------------------------------------
-- 4. Учёт занятого места (директору полезно видеть, что «съедает» квоту)
-- -----------------------------------------------------------------------------
-- plpgsql (не sql): тело не валидируется при создании, поэтому миграция
-- проходит и на локальном PostgreSQL без схемы storage
create or replace function public.fn_storage_usage(p_org uuid)
returns jsonb
language plpgsql
stable
security definer
set search_path = public, pg_temp
as $$
declare v_result jsonb;
begin
  if not exists (select 1 from information_schema.schemata where schema_name = 'storage') then
    return '[]'::jsonb;
  end if;

  select coalesce(
           (select jsonb_agg(jsonb_build_object('bucket', s.bucket_id, 'bytes', s.total))
            from (
              select o.bucket_id, sum((o.metadata ->> 'size')::bigint) as total
              from storage.objects o
              where public.storage_org_id(o.name) = p_org
              group by o.bucket_id
            ) s),
           '[]'::jsonb)
    into v_result;

  return v_result;
end $$;

do $$
begin
  if exists (select 1 from information_schema.schemata where schema_name = 'storage') then
    grant execute on function public.fn_storage_usage(uuid) to authenticated, service_role;
  end if;
end $$;

-- -----------------------------------------------------------------------------
-- 5. Регламент: чистка старых снапшотов (оставляем 8 последних версий)
--    В Supabase включается через Database → Cron: вызов public.fn_prune_snapshots()
-- -----------------------------------------------------------------------------
create or replace function public.fn_prune_snapshots(p_keep int default 8)
returns int
language plpgsql
security definer
set search_path = public, pg_temp
as $$
declare
  v_deleted int := 0;
begin
  if not exists (select 1 from information_schema.schemata where schema_name = 'storage') then
    return 0;
  end if;

  with doomed as (
    select o.name
    from storage.objects o
    where o.bucket_id = 'snapshots'
      and split_part(o.name, '/', 1) not in (
        select 'v' || version from public.catalog_versions
        order by built_at desc
        limit p_keep
      )
  )
  delete from storage.objects o
  using doomed d
  where o.bucket_id = 'snapshots' and o.name = d.name;

  get diagnostics v_deleted = row_count;
  return v_deleted;
end $$;
