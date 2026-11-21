#!/usr/bin/env bash
# Compiles and runs selected pure-domain Kotlin/JUnit tests without Android/Gradle.
# This is NOT an Android, Room, Compose, HTTP, or Supabase integration test.
set -euo pipefail
ROOT=$(cd "$(dirname "$0")/../.." && pwd)
CACHE="${DARMON_KOTLIN_TEST_CACHE:-${HOME}/.cache/kotlin-core-test}"
CLASSES="$CACHE/domain-test-classes"
mkdir -p "$CACHE"
base=https://repo.maven.apache.org/maven2
artifacts=(
  org/jetbrains/kotlin/kotlin-compiler-embeddable/2.0.21/kotlin-compiler-embeddable-2.0.21.jar
  org/jetbrains/kotlin/kotlin-stdlib/2.0.21/kotlin-stdlib-2.0.21.jar
  org/jetbrains/kotlin/kotlin-script-runtime/2.0.21/kotlin-script-runtime-2.0.21.jar
  org/jetbrains/kotlin/kotlin-reflect/1.6.10/kotlin-reflect-1.6.10.jar
  org/jetbrains/kotlin/kotlin-daemon-embeddable/2.0.21/kotlin-daemon-embeddable-2.0.21.jar
  org/jetbrains/intellij/deps/trove4j/1.0.20200330/trove4j-1.0.20200330.jar
  org/jetbrains/annotations/13.0/annotations-13.0.jar
  junit/junit/4.13.2/junit-4.13.2.jar
  org/hamcrest/hamcrest-core/1.3/hamcrest-core-1.3.jar
  org/jetbrains/kotlinx/kotlinx-serialization-core-jvm/1.7.3/kotlinx-serialization-core-jvm-1.7.3.jar
  org/jetbrains/kotlinx/kotlinx-serialization-json-jvm/1.7.3/kotlinx-serialization-json-jvm-1.7.3.jar
)
for artifact in "${artifacts[@]}"; do
  file="$CACHE/${artifact##*/}"
  if [[ ! -s "$file" ]]; then curl -fsSL "$base/$artifact" -o "$file"; fi
done
CP="$CACHE/kotlin-stdlib-2.0.21.jar:$CACHE/junit-4.13.2.jar:$CACHE/hamcrest-core-1.3.jar:$CACHE/annotations-13.0.jar:$CACHE/kotlinx-serialization-core-jvm-1.7.3.jar:$CACHE/kotlinx-serialization-json-jvm-1.7.3.jar"
rm -rf "$CLASSES" && mkdir -p "$CLASSES"
cd "$ROOT"
java -cp "$CACHE/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
  -no-stdlib -no-reflect -jvm-target 11 -classpath "$CP" -d "$CLASSES" \
  app/src/main/java/com/darmon/app/core/expenses/ExpenseClassification.kt \
  app/src/main/java/com/darmon/app/core/expenses/ExpenseMath.kt \
  app/src/main/java/com/darmon/app/core/expenses/ExpenseSummary.kt \
  app/src/main/java/com/darmon/app/core/expenses/ExpenseCategoryOptions.kt \
  app/src/main/java/com/darmon/app/core/loyalty/DiscountRules.kt \
  app/src/main/java/com/darmon/app/core/loyalty/LoyaltyCardCode.kt \
  app/src/main/java/com/darmon/app/core/loyalty/LoyaltyCheckDiscount.kt \
  app/src/main/java/com/darmon/app/data/remote/LoyaltyRpcBodies.kt \
  app/src/main/java/com/darmon/app/core/loyalty/PolicyInput.kt \
  app/src/main/java/com/darmon/app/core/loyalty/RefundMath.kt \
  app/src/main/java/com/darmon/app/core/returns/ReturnSafety.kt \
  app/src/test/java/com/darmon/app/core/expenses/ExpenseClassificationTest.kt \
  app/src/test/java/com/darmon/app/core/expenses/ExpenseMathTest.kt \
  app/src/test/java/com/darmon/app/core/expenses/ExpenseSummaryTest.kt \
  app/src/test/java/com/darmon/app/core/expenses/ExpenseCategoryOptionsTest.kt \
  app/src/test/java/com/darmon/app/core/loyalty/DiscountRulesTest.kt \
  app/src/test/java/com/darmon/app/core/loyalty/LoyaltyCardCodeTest.kt \
  app/src/test/java/com/darmon/app/core/loyalty/LoyaltyCheckDiscountTest.kt \
  app/src/test/java/com/darmon/app/data/remote/LoyaltyRpcBodiesTest.kt \
  app/src/test/java/com/darmon/app/core/loyalty/PolicyInputTest.kt \
  app/src/test/java/com/darmon/app/core/loyalty/RefundMathTest.kt \
  app/src/test/java/com/darmon/app/core/returns/ReturnSafetyTest.kt
java -cp "$CLASSES:$CACHE/*" org.junit.runner.JUnitCore \
  com.darmon.app.core.expenses.ExpenseClassificationTest \
  com.darmon.app.core.expenses.ExpenseMathTest \
  com.darmon.app.core.expenses.ExpenseSummaryTest \
  com.darmon.app.core.expenses.ExpenseCategoryOptionsTest \
  com.darmon.app.core.loyalty.DiscountRulesTest \
  com.darmon.app.core.loyalty.LoyaltyCardCodeTest \
  com.darmon.app.core.loyalty.LoyaltyCheckDiscountTest \
  com.darmon.app.data.remote.LoyaltyRpcBodiesTest \
  com.darmon.app.core.loyalty.PolicyInputTest \
  com.darmon.app.core.loyalty.RefundMathTest \
  com.darmon.app.core.returns.ReturnSafetyTest
