#!/usr/bin/env python3
"""Build/check the ordered SQL review bundle from Supabase migrations.

This does not apply migrations and does not validate them against Supabase.
"""
from __future__ import annotations

import argparse
from pathlib import Path
import re
import sys

ROOT = Path(__file__).resolve().parents[2]
MIGRATIONS = ROOT / "supabase/migrations"
OUTPUT = ROOT / "ВСЯ_БАЗА_ОДНИМ_ФАЙЛОМ.sql"
HEADER = """-- ============================================================================
-- DORUKHONA — ORDERED SUPABASE SQL BUNDLE (DRAFT)
-- Generated from supabase/migrations by tools/supabase/build_bundle.py.
--
-- SAFETY: THIS IS NOT A VERIFIED PRODUCTION DEPLOYMENT SCRIPT.
-- Do not paste into a live project. No production backup, Supabase/PostgREST
-- run, or real-project authorization review has been performed in this session.
-- First use a separate empty Supabase TEST project, review each source migration,
-- take a backup, apply through Supabase CLI, and run the deployment checks.
-- Prefer the ordered migration files + Supabase CLI over running this concatenated
-- copy in SQL Editor; a manual paste does not record Supabase migration history.
--
-- Migrations are included below in filename order. Local shims/tests are NOT
-- migrations. The 90-day lookup-audit retention is provisional; cleanup schedule
-- is not approved/configured. Sensitive customer registration and sale integration
-- are unfinished. Do not use this draft as a statement of production readiness.
-- ============================================================================

"""


def build() -> str:
    files = sorted(MIGRATIONS.glob("*.sql"))
    numbered: list[tuple[int, Path]] = []
    for path in files:
        match = re.match(r"^(\d{4})_.+\.sql$", path.name)
        if not match:
            raise ValueError(f"Unexpected migration filename: {path.name}")
        numbered.append((int(match.group(1)), path))
    if not numbered:
        raise ValueError(f"No SQL migrations found under {MIGRATIONS}")
    ids = [number for number, _ in numbered]
    expected = list(range(ids[0], ids[0] + len(ids)))
    if ids != expected or ids[0] != 1:
        raise ValueError(f"Migration sequence must be contiguous from 0001; found {ids}")

    sections = [HEADER]
    for number, path in numbered:
        sections.append(f"\n\n--\n-- >>> BEGIN {path.name}\n-- Source: supabase/migrations/{path.name}\n--\n")
        sections.append(path.read_text(encoding="utf-8"))
        sections.append(f"\n-- <<< END {path.name}\n")
    return "".join(sections)


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--check", action="store_true", help="fail if the bundle is not up to date")
    args = parser.parse_args()
    try:
        expected = build()
    except ValueError as exc:
        print(f"ERROR: {exc}", file=sys.stderr)
        return 2
    if args.check:
        if not OUTPUT.exists() or OUTPUT.read_text(encoding="utf-8") != expected:
            print(f"OUT OF DATE: regenerate {OUTPUT.relative_to(ROOT)}", file=sys.stderr)
            return 1
        print(f"OK: {OUTPUT.relative_to(ROOT)} matches the ordered migrations")
        return 0
    OUTPUT.write_text(expected, encoding="utf-8")
    print(f"Wrote {OUTPUT.relative_to(ROOT)} ({len(list(MIGRATIONS.glob('*.sql')))} migrations)")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
