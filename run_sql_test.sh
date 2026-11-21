#!/bin/bash
# Изолированный локальный тест PostgreSQL с Supabase-шлюзом-имитацией.
# Создаёт новую временную БД и удаляет только её; рабочая БД не затрагивается.
set -euo pipefail
DIR=$(cd "$(dirname "$0")" && pwd)
TMP=$(mktemp -d)
DB_NAME="darmon_test_${$}_${RANDOM}"
CREATED=0
cleanup() {
  if [ "$CREATED" -eq 1 ]; then
    sudo -n -u postgres dropdb --if-exists "$DB_NAME" >/dev/null 2>&1 || true
  fi
  rm -rf "$TMP"
}
trap cleanup EXIT
cp -r "$DIR/supabase" "$TMP/"
chmod -R a+rX "$TMP"
sudo -n -u postgres createdb "$DB_NAME"
CREATED=1

echo "Тестовая база: $DB_NAME (будет удалена после теста)"
run() {
  echo ">>> $(basename "$1")"
  local log="$TMP/psql.log"
  if sudo -n -u postgres psql -q -v ON_ERROR_STOP=1 -d "$DB_NAME" -f "$1" >"$log" 2>&1; then
    grep -Ev "NOTICE:  (trigger|pg_cron)" "$log" || true
  else
    cat "$log"
    echo "ОШИБКА в $(basename "$1")" >&2
    exit 1
  fi
}

run "$TMP/supabase/tests/00_local_shim.sql"
for f in "$TMP"/supabase/migrations/*.sql; do run "$f"; done
for f in "$TMP"/supabase/tests/[1-2][0-9]_*.sql; do [ -f "$f" ] && run "$f"; done
echo ">>> 20_concurrent_reissue_test.py"
DARMON_TEST_DB="$DB_NAME" python3 "$TMP/supabase/tests/20_concurrent_reissue_test.py"
echo ">>> 21_concurrent_expense_test.py"
DARMON_TEST_DB="$DB_NAME" python3 "$TMP/supabase/tests/21_concurrent_expense_test.py"
echo ">>> 22_concurrent_loyalty_limit_test.py"
DARMON_TEST_DB="$DB_NAME" python3 "$TMP/supabase/tests/22_concurrent_loyalty_limit_test.py"
echo "=== ВСЁ ПРИМЕНЕНО УСПЕШНО ==="
