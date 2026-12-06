-- =============================================================================
-- Dorukhona / 0021: public desktop installer download
--
-- The repository is private, so a GitHub Release asset cannot be downloaded by
-- an unauthenticated Android DownloadManager. Keep the EXE in a dedicated
-- public bucket instead. Only the CI service secret can upload/replace it;
-- clients receive a read-only public URL and never receive service_role.
-- =============================================================================

do $$
begin
  if not exists (
    select 1 from information_schema.schemata where schema_name = 'storage'
  ) then
    raise notice 'storage schema is not available (local PostgreSQL); desktop bucket creation skipped';
    return;
  end if;

  insert into storage.buckets (
    id,
    name,
    public,
    file_size_limit,
    allowed_mime_types
  )
  values (
    'desktop-downloads',
    'desktop-downloads',
    true,
    524288000,
    array['application/vnd.microsoft.portable-executable', 'application/octet-stream']
  )
  on conflict (id) do update
    set name = excluded.name,
        public = true,
        file_size_limit = excluded.file_size_limit,
        allowed_mime_types = excluded.allowed_mime_types;
end $$;
