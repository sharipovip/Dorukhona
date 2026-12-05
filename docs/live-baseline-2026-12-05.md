# Live baseline — 2026-12-05

This document records the read-only baseline captured before the approved hardening work. It contains no API keys, passwords, tokens, or customer data.

## Repository

- Branch: `arena/9917447a-dorukhona`
- Base/HEAD at baseline: `28aef34`
- Working tree: clean before this baseline document
- Supabase project ref: `nfvduzoouqbgnzqqaupz`

## Live service health

- Auth: `ACTIVE_HEALTHY`
- Database: `ACTIVE_HEALTHY`
- REST: `ACTIVE_HEALTHY`
- Storage: `ACTIVE_HEALTHY`
- Pooler: `ACTIVE_HEALTHY`
- Realtime service: `ACTIVE_HEALTHY`, but `db_connected=false` and `replication_connected=false` in the health payload

## Auth configuration observed

- `site_url`: `http://localhost:3000`
- `uri_allow_list`: Android reset/confirm deep links only
- `disable_signup`: `false`
- `mailer_autoconfirm`: `true`
- JWT expiry: 3600 seconds
- Custom access-token hook: enabled
- Refresh rotation: reported enabled by the Auth service; connector metadata also returned a null legacy field, so this must be rechecked after any Auth update
- CAPTCHA: disabled
- Password minimum: 8

Sensitive SMTP fields were intentionally not copied into this file.

## Partition security

The live database has 45 child partitions below `sales`, `sale_items`, and `stock_movements` (including default partitions). At baseline every inspected child had:

- `relrowsecurity=false`
- `relforcerowsecurity=false`
- owner `postgres`

This is the first database-hardening target.

## Important live column contracts

- `sales.occurred_at`: `NOT NULL`, no default
- `sale_items.occurred_at`: `NOT NULL`, no default
- `stock_movements.occurred_at`: `NOT NULL`, no default
- `stock_movements.qty_delta`: `NOT NULL`
- `stock_movements.client_uuid`: nullable, no unique constraint observed in the baseline query
- `processed_operations.client_uuid`: primary key

## Public SECURITY DEFINER baseline

The following public functions were observed with direct `anon` EXECUTE and require hardening or explicit justification:

- `bootstrap_organization`
- `can_read_pharmacy`
- `can_write_stock`
- `ensure_monthly_partitions`
- `fn_after_stock_movement`
- `fn_audit_changes`
- `fn_catalog_manifest` (intentionally public catalog manifest candidate)
- `fn_prune_snapshots`
- `fn_recalc_inventory`
- `fn_recalc_pairs`
- `fn_storage_usage`
- `fn_track_price_change`

The internal trigger/helper functions will keep owner/trigger access but lose public API execution. `fn_catalog_manifest` remains public only if its output stays non-sensitive.

## Migration drift

Repository migrations `0015` and `0016` describe objects that were absent from the earlier live baseline, including expense catalog/electricity objects and loyalty POS summary objects. The reconciliation migration must be additive and compatibility-first: it must not drop the live legacy loyalty columns or the old registration overload before clients are migrated.

## Approved change boundary

The user approved:

- code changes in this branch;
- security/RLS/grant hardening in live Supabase;
- additive schema reconciliation and migrations;
- closed public signup as the target Auth policy.

The user did not approve:

- production data deletion;
- dropping legacy columns/functions before compatibility checks;
- revoking the currently used production key before a replacement is deployed;
- writing secrets into git.
