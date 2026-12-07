#!/usr/bin/env python3
"""SQLite smoke test for SQL in Room migrations 10 -> 11 -> 12 -> 13 -> 14 -> 15.

This extracts the SQL statements from AppDatabase.kt and runs them in Python's
sqlite3. It is NOT Room's MigrationTestHelper and does not validate app.db fully.
"""
from __future__ import annotations

import ast
from pathlib import Path
import re
import sqlite3
import textwrap

ROOT = Path(__file__).resolve().parents[2]
SOURCE = ROOT / "app/src/main/java/com/darmon/app/data/local/AppDatabase.kt"


def migration_statements(source: str, start: str, end: str) -> list[str]:
    if start not in source or end not in source:
        raise RuntimeError(f"Room migration block {start} -> {end} not found")
    block = source.split(start, 1)[1].split(end, 1)[0]
    statements: list[str] = []
    for match in re.finditer(r'db\.execSQL\("""(.*?)"""\.trimIndent\(\)\)', block, re.S):
        statements.append(textwrap.dedent(match.group(1)).strip())
    for value in re.findall(r'db\.execSQL\(("(?:[^"\\]|\\.)*")\)', block):
        statements.append(ast.literal_eval(value))
    return statements


def main() -> None:
    source = SOURCE.read_text(encoding="utf-8")
    sql = migration_statements(source, "val MIGRATION_10_11", "val MIGRATION_11_12")
    sql += migration_statements(source, "val MIGRATION_11_12", "val MIGRATION_12_13")
    sql += migration_statements(source, "val MIGRATION_12_13", "val MIGRATION_13_14")
    sql += migration_statements(source, "val MIGRATION_13_14", "val MIGRATION_9_10")
    if len(sql) != 13:
        raise RuntimeError(f"Expected 13 migration SQL statements for 10 -> 15, got {len(sql)}")

    db = sqlite3.connect(":memory:")
    # sync_queue predates this smoke range; provide its v14 shape so the new
    # v14 -> v15 owner_staff_id migration is exercised rather than skipped.
    db.executescript("""
        CREATE TABLE sync_queue (
            local_id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
            client_uuid TEXT NOT NULL,
            type TEXT NOT NULL,
            payload_json TEXT NOT NULL,
            created_at INTEGER NOT NULL,
            occurred_at INTEGER NOT NULL,
            status TEXT NOT NULL,
            attempts INTEGER NOT NULL,
            last_error TEXT,
            next_attempt_at INTEGER NOT NULL
        );
        CREATE UNIQUE INDEX index_sync_queue_client_uuid ON sync_queue (client_uuid);
        CREATE INDEX index_sync_queue_status_created_at ON sync_queue (status, created_at);
    """)
    db.execute("""CREATE TABLE local_expenses (
        id TEXT PRIMARY KEY NOT NULL, org_id TEXT NOT NULL, pharmacy_id TEXT NOT NULL,
        created_by TEXT NOT NULL, category TEXT NOT NULL, note TEXT NOT NULL,
        amount_minor INTEGER NOT NULL, occurred_at INTEGER NOT NULL,
        kwh_text TEXT, tariff_text TEXT,
        sync_status TEXT NOT NULL DEFAULT 'pending',
        cash_flow_kind TEXT NOT NULL DEFAULT 'unclassified', period_month TEXT
    )""")
    db.execute("INSERT INTO local_expenses VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?)",
               ("expense-1", "org-1", "pharmacy-1", "staff-1", "Delivery", "", 1200,
                100, None, None, "pending", "operating", "2026-11"))

    for statement in sql:
        db.execute(statement)

    row = db.execute("SELECT id, category, amount_minor, cash_flow_kind, period_month FROM local_expenses").fetchone()
    assert row == ("expense-1", "Delivery", 1200, "operating", "2026-11"), row
    category_columns = {r[1] for r in db.execute("PRAGMA table_info(local_expense_categories)")}
    assert {"is_active", "updated_at", "sync_status"}.issubset(category_columns), category_columns
    settings_columns = {r[1] for r in db.execute("PRAGMA table_info(local_electricity_settings)")}
    assert settings_columns == {"org_id", "pharmacy_id", "tariff_text", "updated_by", "updated_at", "sync_status"}, settings_columns

    db.execute("INSERT INTO local_expense_categories VALUES (?,?,?,?,?,?,?,?,?,?)",
               ("cat-1", "org-1", "pharmacy-1", "Delivery", "delivery", "staff-1", 101, 1, 101, "pending"))
    try:
        db.execute("INSERT INTO local_expense_categories VALUES (?,?,?,?,?,?,?,?,?,?)",
                   ("cat-2", "org-1", "pharmacy-1", "delivery", "delivery", "staff-1", 102, 1, 102, "pending"))
    except sqlite3.IntegrityError:
        pass
    else:
        raise AssertionError("unique branch/category index did not reject duplicate")
    db.execute("INSERT INTO local_expense_categories VALUES (?,?,?,?,?,?,?,?,?,?)",
               ("cat-3", "org-1", "pharmacy-2", "Delivery", "delivery", "staff-1", 103, 1, 103, "pending"))
    db.execute("INSERT INTO local_electricity_settings VALUES (?,?,?,?,?,?)",
               ("org-1", "pharmacy-1", "0.169", "staff-1", 104, "pending"))
    assert db.execute("SELECT COUNT(*) FROM local_expenses").fetchone()[0] == 1
    assert db.execute("SELECT COUNT(*) FROM local_expense_categories").fetchone()[0] == 2
    assert db.execute("SELECT tariff_text FROM local_electricity_settings WHERE pharmacy_id='pharmacy-1'").fetchone()[0] == "0.169"
    outbox_columns = {r[1] for r in db.execute("PRAGMA table_info(loyalty_accrual_outbox)")}
    assert {"operation_id", "customer_id", "pharmacy_id", "occurred_at", "amount_minor", "status", "next_attempt_at"}.issubset(outbox_columns)
    owner_columns = {r[1] for r in db.execute("PRAGMA table_info(sync_queue)")}
    assert "owner_staff_id" in owner_columns, owner_columns
    owner_indexes = {r[1] for r in db.execute("PRAGMA index_list(sync_queue)")}
    assert "index_sync_queue_owner_staff_id_status_created_at" in owner_indexes, owner_indexes
    print("OK: extracted 10->11->12->13->14->15 SQL preserves expense data, creates loyalty aggregate outbox, and scopes sync outbox rows")
    print("LIMIT: Python SQLite smoke only; not Room MigrationTestHelper / Android DB verification")


if __name__ == "__main__":
    main()
