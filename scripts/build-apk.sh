#!/usr/bin/env bash
# Builds the debug APK, the same way the author does. No Gradle wrapper is
# committed: Gradle is downloaded once into a cache and checked by SHA-256.
#
# Needs a JDK 17 and an Android SDK with platform 36 + build-tools 35.
# Point ANDROID_HOME at the SDK, or write android/local.properties as:
#   sdk.dir=/path/to/android-sdk
set -euo pipefail

cd "$(dirname "$0")/../android"

GRADLE_VERSION="8.11.1"
GRADLE_SHA="f397b287023acdba1e9f6fc5ea72d22dd63669d59ed4a289a29b1a76eee151c6"
CACHE="${XDG_CACHE_HOME:-$HOME/.cache}/ntfy-phone"
GRADLE_DIR="$CACHE/gradle-$GRADLE_VERSION"

if [ ! -x "$GRADLE_DIR/bin/gradle" ]; then
  mkdir -p "$CACHE"
  echo "downloading Gradle $GRADLE_VERSION"
  curl -fL --retry 3 -o "$CACHE/gradle.zip" \
    "https://services.gradle.org/distributions/gradle-$GRADLE_VERSION-bin.zip"
  if command -v sha256sum >/dev/null 2>&1; then
    echo "$GRADLE_SHA  $CACHE/gradle.zip" | sha256sum -c -
  else
    echo "$GRADLE_SHA  $CACHE/gradle.zip" | shasum -a 256 -c -
  fi
  unzip -q -o "$CACHE/gradle.zip" -d "$CACHE"
fi

if [ -z "${ANDROID_HOME:-}" ] && [ ! -f local.properties ]; then
  echo "No Android SDK found: set ANDROID_HOME or create android/local.properties." >&2
  exit 1
fi

if [ ! -f app/libs/sherpa-onnx-1.13.8.aar ] || [ ! -f app/src/main/assets/tts/kristin/model.onnx ]; then
  echo "Build assets are missing; running scripts/fetch-assets.sh first."
  "$(dirname "$0")/fetch-assets.sh"
fi

"$GRADLE_DIR/bin/gradle" --no-daemon assembleDebug

APK_DIR="app/build/outputs/apk/debug"
mkdir -p ../dist
for f in "$APK_DIR"/*-debug.apk; do
  [ -f "$f" ] || continue
  cp "$f" ../dist/"$(basename "$f")"
done

echo
echo "APKs:"
ls -1 ../dist/*-debug.apk 2>/dev/null || ls -1 "$APK_DIR"
