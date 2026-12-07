#!/usr/bin/env bash
# Compiles and tests the pure-Kotlin :core module WITHOUT Gradle or network access, using the
# Kotlin compiler + JUnit jars bundled with a local Gradle distribution. Useful in sandboxes and CI
# images without the Android SDK. With a normal setup, prefer: (cd android && ./gradlew :core:test)
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
GRADLE_LIB="${GRADLE_LIB:-$(dirname "$(readlink -f "$(command -v gradle)")")/../lib}"
OUT="$(mktemp -d)"
CP_COMPILER="$(ls "$GRADLE_LIB"/kotlin-compiler-embeddable-*.jar "$GRADLE_LIB"/kotlin-stdlib-*.jar "$GRADLE_LIB"/kotlin-script-runtime-*.jar "$GRADLE_LIB"/kotlin-reflect-*.jar "$GRADLE_LIB"/kotlin-daemon-embeddable-*.jar "$GRADLE_LIB"/kotlinx-coroutines-core-jvm-*.jar "$GRADLE_LIB"/annotations-*.jar "$GRADLE_LIB"/trove4j-*.jar 2>/dev/null | tr '\n' ':')"
STDLIB="$(ls "$GRADLE_LIB"/kotlin-stdlib-[0-9]*.jar | head -1):$(ls "$GRADLE_LIB"/kotlinx-serialization-core-jvm-*.jar | head -1)"
JUNIT="$(ls "$GRADLE_LIB"/junit-4*.jar | head -1):$(ls "$GRADLE_LIB"/hamcrest-core-*.jar | head -1)"
SRC_MAIN="$ROOT/android/core/src/main/kotlin"
SRC_TEST="$ROOT/android/core/src/test/kotlin"

echo "Compiling :core main + test sources..."
java -cp "$CP_COMPILER" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
  -no-stdlib -no-reflect -jvm-target 17 -classpath "$STDLIB:$JUNIT" \
  -d "$OUT" "$SRC_MAIN" "$SRC_TEST" 2>&1 | grep -v "^warning: unable to find kotlin-stdlib.jar" || true
test -f "$OUT/com/clipora/core/CoreTest.class" || { echo "compile failed"; exit 1; }
echo "Running tests..."
java -cp "$OUT:$STDLIB:$JUNIT" org.junit.runner.JUnitCore com.clipora.core.CoreTest
