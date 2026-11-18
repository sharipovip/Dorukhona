#!/bin/bash
# Локальный прогон миграций на чистой БД (не требует Supabase).
set -e
DIR=$(cd "$(dirname "$0")" && pwd)
TMP=$(mktemp -d)
cp -r "$DIR/supabase" "$TMP/"
chmod -R a+rX "$TMP"

sudo -n -u postgres dropdb --if-exists darmon_dev >/dev/null 2>&1 || true
sudo -n -u postgres createdb darmon_dev

run() {
  echo ">>> $(basename "$1")"
  if ! sudo -n -u postgres psql -q -v ON_ERROR_STOP=1 -d darmon_dev -f "$1" 2>&1 \
       | grep -Ev "NOTICE:  (trigger|pg_cron)"; then :; fi
  if [ "${PIPESTATUS[0]}" != "0" ]; then echo "ОШИБКА в $(basename "$1")"; exit 1; fi
}

run "$TMP/supabase/tests/00_local_shim.sql"
for f in $(ls "$TMP"/supabase/migrations/*.sql | sort); do run "$f"; done
for f in $(ls "$TMP"/supabase/tests/1*.sql 2>/dev/null | sort); do run "$f"; done

echo "=== ВСЁ ПРИМЕНЕНО УСПЕШНО ==="
rm -rf "$TMP"
