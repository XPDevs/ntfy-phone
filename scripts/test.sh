#!/usr/bin/env bash
# Runs the automated tests that exist in this repository.
#   - Kotlin/JVM unit tests (protocol, crypto, topics, URL policy, ring policy)
#   - Python sender tests
#
# Android instrumentation tests need a device or emulator and are not run here.
set -Eeuo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
GRADLE_VERSION="8.11.1"
GRADLE="${XDG_CACHE_HOME:-$HOME/.cache}/ntfy-phone/gradle-$GRADLE_VERSION/bin/gradle"

echo "== Kotlin unit tests =="
if [ ! -x "$GRADLE" ]; then
  echo "Gradle is not installed yet; run ./scripts/build-apk.sh debug once first." >&2
  exit 2
fi
if [ -z "${JAVA_HOME:-}" ]; then
  echo "JAVA_HOME is not set. Export a JDK 17 path first; see README.md → Tests." >&2
  exit 2
fi
if [ -z "${ANDROID_HOME:-}" ] && [ ! -f "$ROOT/android/local.properties" ]; then
  echo "No Android SDK found. Set ANDROID_HOME first." >&2
  exit 2
fi
(cd "$ROOT/android" && "$GRADLE" --no-daemon --console=plain testDebugUnitTest)

echo
echo "== Python sender tests =="
(cd "$ROOT" && python3 -m unittest discover -s python -v)

echo
echo "All runnable tests passed."
