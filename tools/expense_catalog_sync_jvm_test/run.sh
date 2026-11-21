#!/usr/bin/env bash
# JVM checks for the catalog sync coordinator with fake auth, Room DAOs and cloud RPCs.
set -euo pipefail
ROOT=$(cd "$(dirname "$0")/../.." && pwd)
D="${DARMON_KOTLIN_TEST_CACHE:-${HOME}/.cache/kotlin-core-test}"
if [ ! -s "$D/kotlin-compiler-embeddable-2.0.21.jar" ]; then
  echo "Kotlin test dependencies are not cached; run tools/expense_sync_jvm_test/run.sh first." >&2
  exit 2
fi
CP="$D/kotlin-stdlib-2.0.21.jar:$D/junit-4.13.2.jar:$D/hamcrest-core-1.3.jar:$D/annotations-13.0.jar:$D/kotlinx-serialization-json-jvm-1.7.3.jar:$D/kotlinx-serialization-core-jvm-1.7.3.jar:$D/kotlinx-coroutines-core-jvm-1.6.4.jar"
OUT="$D/catalogsynctestclasses"
rm -rf "$OUT"; mkdir -p "$OUT"
cd "$ROOT"
java -cp "$D/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -jvm-target 11 -classpath "$CP" -d "$OUT" \
  tools/expense_catalog_sync_jvm_test/stubs/*.kt \
  app/src/main/java/com/darmon/app/data/local/entity/ExpenseCategoryEntity.kt \
  app/src/main/java/com/darmon/app/data/local/entity/ElectricitySettingsEntity.kt \
  app/src/main/java/com/darmon/app/data/remote/dto/ExpenseCatalogDtos.kt \
  app/src/main/java/com/darmon/app/data/sync/ExpenseCatalogSyncCoordinator.kt
java -cp "$OUT:$D/*" org.junit.runner.JUnitCore checks.CatalogSyncTests
