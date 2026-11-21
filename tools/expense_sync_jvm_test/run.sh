#!/usr/bin/env bash
# Isolated tests of real coordinator code with fake dependencies. Not an Android/Room test.
set -euo pipefail
ROOT=$(cd "$(dirname "$0")/../.." && pwd)
D="${DARMON_KOTLIN_TEST_CACHE:-${HOME}/.cache/kotlin-core-test}"
mkdir -p "$D" "$D/synctestclasses"
base=https://repo.maven.apache.org/maven2
for a in \
org/jetbrains/kotlin/kotlin-compiler-embeddable/2.0.21/kotlin-compiler-embeddable-2.0.21.jar \
org/jetbrains/kotlin/kotlin-stdlib/2.0.21/kotlin-stdlib-2.0.21.jar \
org/jetbrains/kotlin/kotlin-script-runtime/2.0.21/kotlin-script-runtime-2.0.21.jar \
org/jetbrains/kotlin/kotlin-reflect/1.6.10/kotlin-reflect-1.6.10.jar \
org/jetbrains/kotlin/kotlin-daemon-embeddable/2.0.21/kotlin-daemon-embeddable-2.0.21.jar \
org/jetbrains/intellij/deps/trove4j/1.0.20200330/trove4j-1.0.20200330.jar \
org/jetbrains/kotlinx/kotlinx-coroutines-core-jvm/1.6.4/kotlinx-coroutines-core-jvm-1.6.4.jar \
org/jetbrains/annotations/13.0/annotations-13.0.jar \
junit/junit/4.13.2/junit-4.13.2.jar org/hamcrest/hamcrest-core/1.3/hamcrest-core-1.3.jar \
org/jetbrains/kotlinx/kotlinx-serialization-json-jvm/1.7.3/kotlinx-serialization-json-jvm-1.7.3.jar \
org/jetbrains/kotlinx/kotlinx-serialization-core-jvm/1.7.3/kotlinx-serialization-core-jvm-1.7.3.jar; do
  test -s "$D/${a##*/}" || curl -fsSL "$base/$a" -o "$D/${a##*/}"
done
CP="$D/kotlin-stdlib-2.0.21.jar:$D/junit-4.13.2.jar:$D/hamcrest-core-1.3.jar:$D/annotations-13.0.jar:$D/kotlinx-serialization-json-jvm-1.7.3.jar:$D/kotlinx-serialization-core-jvm-1.7.3.jar:$D/kotlinx-coroutines-core-jvm-1.6.4.jar"
rm -rf "$D/synctestclasses"; mkdir -p "$D/synctestclasses"
cd "$ROOT"
java -cp "$D/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -jvm-target 11 -classpath "$CP" -d "$D/synctestclasses" \
  tools/expense_sync_jvm_test/stubs/*.kt app/src/main/java/com/darmon/app/core/expenses/*.kt \
  app/src/main/java/com/darmon/app/data/local/entity/ExpenseEntity.kt \
  app/src/main/java/com/darmon/app/data/remote/dto/ExpenseRowDto.kt \
  app/src/main/java/com/darmon/app/data/sync/ExpenseSyncCoordinator.kt \
  app/src/main/java/com/darmon/app/data/sync/ExpensePullCoordinator.kt
java -cp "$D/synctestclasses:$D/*" org.junit.runner.JUnitCore checks.CoordinatorTests
