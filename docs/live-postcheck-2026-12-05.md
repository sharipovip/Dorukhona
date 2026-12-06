# Live Supabase post-check — 2026-12-05

Project ref: `nfvduzoouqbgnzqqaupz`

This record contains metadata and test outcomes only. No credentials or secret
values are stored here.

## Migration history

The live migration history contains these newly applied migrations:

- `reconcile_expense_catalog_0015`
- `reconcile_loyalty_pos_0016`
- `security_hardening_partitions_0017`
- `atomic_sync_contract_0018`
- `secure_director_bootstrap_legal_consent`
- `catalog_derived_fields`

## Schema and grants

- Expense catalog/settings tables and loyalty monthly/dedup tables exist.
- The new expense/loyalty RPC signatures exist, including the authenticated
  `apply_sync_operation_v1(jsonb)` and cursor-based
  `pull_inventory_delta_v1(uuid,timestamptz,uuid,integer)`.
- Legacy and new loyalty registration overloads are both retained for the
  compatibility window.
- `apply_sync_operation_v1` and `pull_inventory_delta_v1` are `SECURITY DEFINER`,
  use an explicit `search_path`, reference `auth.uid()`, deny `anon`, and grant
  execution to `authenticated`.
- `legal_consents` exists with RLS and no direct client table grants; the
  authenticated `bootstrap_organization_v2` RPC records the consent after
  verifying signup metadata and checks organization/pharmacy ownership before
  creating the director profile. The legacy bootstrap overload is no longer
  executable by clients.
- Maintenance/trigger helpers deny `anon` and `authenticated` execution where
  intended; `ensure_monthly_partitions` is service-role-only.
- All current sales, sale-items, and stock-movement child partitions have RLS
  enabled and forced; the checked partition sample also has the expected
  partition policies.
- `processed_operations` remains inaccessible directly to `anon` and
  `authenticated`; the atomic RPC owns idempotency writes.
- Catalog migration `catalog_derived_fields` added `medicines.category_key`,
  `medicines.is_otc`, and `medicines.dose_mg`; existing rows were backfilled
  with `is_otc = not is_prescription`. A read-only check found 24 rows, zero
  missing categories, zero negative doses, and zero OTC/prescription mismatches.

## Auth configuration

- Public signup is enabled for the director onboarding flow
  (`disable_signup=false`). The application still creates employee accounts only
  through an authenticated director flow.
- Email authentication remains enabled and e-mail confirmation is required
  (`mailer_autoconfirm=false`).
- Refresh-token rotation remains enabled by the provider configuration.
- Redirect allow-list contains only the application confirmation/reset URI
  schemes currently configured in Supabase.
- The site URL is now `https://dorukhona.tj`, matching `supabase/config.toml`.
  The application confirmation/reset URI schemes remain on the redirect allow-list.

## Follow-up — 2026-12-06

- Applied additive migration `desktop_download_bucket` to the live project.
- Verified the public `desktop-downloads` bucket: 500 MiB limit, EXE/octet-stream
  MIME types, public read enabled. The CI-only upload step publishes the stable
  `Dorukhona-Setup.exe` object; no service key is embedded in a client.
- Auth remains configured for mandatory e-mail confirmation. A recovery request
  reached Supabase Auth but the provider returned `unexpected_failure` while
  sending the recovery e-mail; this is an SMTP/provider configuration issue,
  not a client credential-validation response. The Android client now hides the
  raw transport JSON and shows a localized retry message.

## Read-only/rollback-safe runtime checks

Executed with a transaction and rolled back where applicable:

1. An authenticated JWT-claim context pulled an authorized pharmacy inventory
   page successfully and returned a stable next cursor.
2. The same staff context was rejected when requesting a pharmacy from another
   organization (`42501`), confirming tenant isolation in the cursor RPC.
3. An unsupported atomic operation was rejected; the count of
   `processed_operations` remained unchanged after rollback, confirming the
   idempotency marker does not survive a failed operation.
4. Production row counts were checked after migration application. Existing
   organizations, pharmacies, staff, sales, and processed-operation rows were
   preserved; loyalty and stock tables remained at their observed counts.

## Not verified here

- Real mobile JWT login/refresh and 401 retry.
- Deployed Cloudflare Worker routes and service secret.
- GitHub Actions, GitHub Secrets, Cloudflare Secrets, APK/EXE release builds.
  Earlier desktop runs stopped at the legacy Supabase upload step; the workflow now
  uses GitHub Release assets instead, and the next successful run must verify them.
- Destructive or successful business-operation fixtures against production
  data. No production rows were deleted or intentionally changed by the tests
  recorded above.

## Follow-up — GitHub Release installer

- The Android installer URL now points directly to the desktop-tagged public
  GitHub Release asset `desktop-v1.1.0/Dorukhona-Setup.exe`. The generic
  `releases/latest/download/...` URL is not safe here because the same repository
  also publishes mobile APK releases; GitHub's `latest` release can therefore
  have no EXE asset.
- The desktop workflow no longer uploads the installer to Supabase Storage; it
  publishes the versioned and stable assets through `softprops/action-gh-release`.
- A read-only live check found no objects in `storage.objects` for the legacy
  `desktop-downloads` bucket. The bucket is now unused; Supabase protects storage
  tables from direct SQL deletion, so its empty container can be removed manually
  from the Supabase Storage dashboard if desired.
