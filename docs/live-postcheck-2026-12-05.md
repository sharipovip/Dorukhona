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
- Maintenance/trigger helpers deny `anon` and `authenticated` execution where
  intended; `ensure_monthly_partitions` is service-role-only.
- All current sales, sale-items, and stock-movement child partitions have RLS
  enabled and forced; the checked partition sample also has the expected
  partition policies.
- `processed_operations` remains inaccessible directly to `anon` and
  `authenticated`; the atomic RPC owns idempotency writes.

## Auth configuration

- Public signup is now disabled (`disable_signup=true`).
- Email authentication remains enabled.
- Refresh-token rotation is enabled by the provider configuration.
- Redirect allow-list contains only the application confirmation/reset URI
  schemes currently configured in Supabase.
- The site URL is still the existing localhost value and must be set to the
  real production web URL before web-based Auth flows are released.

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
- Destructive or successful business-operation fixtures against production
  data. No production rows were deleted or intentionally changed by the tests
  recorded above.
