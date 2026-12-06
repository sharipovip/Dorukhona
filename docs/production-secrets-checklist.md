# Production secrets checklist

This file contains names and handling instructions only. Never commit secret values.

## Main GitHub repository

### Cloudflare Worker workflow

Required by `.github/workflows/cloudflare-worker.yml`:

- `CLOUDFLARE_API_TOKEN` — Cloudflare Workers deploy token
- `CLOUDFLARE_ACCOUNT_ID` — Cloudflare account ID
- `SUPABASE_SERVICE_ROLE_KEY` — current Supabase server secret used only by Worker deployment

The old Supabase server key must remain valid until the replacement Worker is deployed
and verified. Revoke the old key only after the new deployment passes authenticated
push/pull smoke tests.

### Android workflow

Required for a signed release:

- `KEYSTORE_BASE64`
- `KEYSTORE_PASSWORD`
- `KEY_ALIAS`
- `KEY_PASSWORD`

Runtime/build configuration:

- `SUPABASE_URL`
- `SUPABASE_ANON_KEY`
- `API_BASE_URL` — Worker URL, not a localhost URL
- optional `SENTRY_DSN`
- optional `GOOGLE_SERVICES_JSON`

### Desktop workflow

The desktop workflow stops before Gradle if the public Supabase key is missing.
The failed run `47603932882` stopped exactly at this step because
`SUPABASE_ANON_KEY` was not available to Actions.

Add these in the repository at **Settings → Secrets and variables → Actions**:

- `SUPABASE_ANON_KEY` — **repository secret** containing the Supabase
  publishable/anon key from **Project Settings → API**. Never use
  `SUPABASE_SERVICE_ROLE_KEY` here.
- `SUPABASE_URL` — optional repository secret; if omitted, the workflow uses
  `https://nfvduzoouqbgnzqqaupz.supabase.co`.

The EXE is published as a public GitHub Release asset by the existing
`contents: write` workflow permission. The GitHub repository itself must be
**public** because Android `DownloadManager` cannot attach a GitHub token to a
release asset. The Android client uses the public desktop-tagged URL
`releases/download/desktop-v1.1.0/Dorukhona-Setup.exe` rather than
`releases/latest/download/...`, because the repository also publishes mobile
releases and the latest release may not contain an EXE. The desktop workflow does
not need `SUPABASE_SERVICE_ROLE_KEY`, and no service key is written to
`config.properties`, the EXE, or the Android APK.

After making the repository public and adding `SUPABASE_ANON_KEY`, run
**Actions → Desktop (Windows EXE) → Run workflow** with `make_release=true`.
The expected assets are `Dorukhona-Setup.exe`, the versioned EXE,
`SHA256SUMS.txt`, and `desktop-release.json`.

## Supabase/Auth provider

- SMTP credential must be rotated independently at the SMTP provider and then
  updated in Supabase Auth.
- Supabase publishable/anon key should be replaced in the main repository after
  the new key is created.
- Supabase server key/service key should be replaced in Cloudflare and GitHub,
  then the old key should be revoked only after deployment verification.

## Required order for key rotation

1. Create replacement key/credential.
2. Update the main GitHub/Cloudflare secret.
3. Deploy the Worker and verify `/health`.
4. Verify an authenticated `sync/push` with a harmless rejected fixture and an
   authenticated `sync/pull` for an authorized pharmacy.
5. Verify catalog manifest/file access.
6. Check Worker and Supabase logs for authorization failures.
7. Revoke the old key.
8. Rotate SMTP and verify password-reset mail separately.

## Current branch limitation

The current working branch can update code, migrations and live Supabase through
the connected Supabase integration. It cannot read or set secrets in the primary
GitHub account or Cloudflare dashboard. Those values must be entered after the
commits are merged into the primary repository.
