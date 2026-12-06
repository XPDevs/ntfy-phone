#!/usr/bin/env bash
# Builds Ntfy Phone. No Gradle wrapper is committed: Gradle is downloaded once into
# a cache and verified by SHA-256, so the build is reproducible from a clean clone.
#
#   ./scripts/build-apk.sh debug      debug APKs, one per ABI (default)
#   ./scripts/build-apk.sh release    signed release APKs (needs signing credentials)
#   ./scripts/build-apk.sh bundle     signed release Android App Bundle (.aab)
#   ./scripts/build-apk.sh all        all of the above
#
# Needs JDK 17 and an Android SDK with platform 36 + build-tools 35. Point
# ANDROID_HOME at the SDK, or write android/local.properties with sdk.dir=...
#
# Release signing is never the debug key. Provide one of:
#   android/keystore.properties with storeFile, storePassword, keyAlias, keyPassword
#   NTFY_PHONE_KEYSTORE, NTFY_PHONE_KEYSTORE_PASSWORD, NTFY_PHONE_KEY_ALIAS,
#   NTFY_PHONE_KEY_PASSWORD
# storeFile may be absolute or relative to android/.
set -Eeuo pipefail

MODE="${1:-debug}"
case "$MODE" in
  debug|release|bundle|all) ;;
  *) echo "Usage: $0 [debug|release|bundle|all]" >&2; exit 2 ;;
esac

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
cd "$ROOT/android"

GRADLE_VERSION="8.11.1"
GRADLE_SHA="f397b287023acdba1e9f6fc5ea72d22dd63669d59ed4a289a29b1a76eee151c6"
CACHE="${XDG_CACHE_HOME:-$HOME/.cache}/ntfy-phone"
GRADLE_DIR="$CACHE/gradle-$GRADLE_VERSION"
GRADLE="$GRADLE_DIR/bin/gradle"

fail() {
  echo >&2
  echo "BUILD FAILED: $*" >&2
  echo >&2
  exit 1
}

trap 'echo "Build stopped at line $LINENO. See the output above for the first error." >&2' ERR

if [ ! -x "$GRADLE" ]; then
  mkdir -p "$CACHE"
  echo "downloading Gradle $GRADLE_VERSION"
  curl -fL --retry 3 -o "$CACHE/gradle.zip" \
    "https://services.gradle.org/distributions/gradle-$GRADLE_VERSION-bin.zip" \
    || fail "could not download Gradle"
  if command -v sha256sum >/dev/null 2>&1; then
    echo "$GRADLE_SHA  $CACHE/gradle.zip" | sha256sum -c - || fail "Gradle checksum mismatch"
  else
    echo "$GRADLE_SHA  $CACHE/gradle.zip" | shasum -a 256 -c - || fail "Gradle checksum mismatch"
  fi
  unzip -q -o "$CACHE/gradle.zip" -d "$CACHE" || fail "could not unpack Gradle"
fi

if [ -z "${ANDROID_HOME:-}" ] && [ ! -f local.properties ]; then
  fail "No Android SDK found. Set ANDROID_HOME or create android/local.properties."
fi

if [ ! -f app/libs/sherpa-onnx-1.13.8.aar ] || \
   [ ! -f app/src/main/assets/tts/kristin/model.onnx ]; then
  echo "Build assets are missing; fetching them first."
  "$ROOT/scripts/fetch-assets.sh" || fail "could not fetch the build assets"
fi

has_signing() {
  if [ -f keystore.properties ]; then
    for key in storeFile storePassword keyAlias keyPassword; do
      grep -q "^[[:space:]]*$key[[:space:]]*=" keystore.properties || return 1
    done
    return 0
  fi
  [ -n "${NTFY_PHONE_KEYSTORE:-}" ] &&
    [ -n "${NTFY_PHONE_KEYSTORE_PASSWORD:-}" ] &&
    [ -n "${NTFY_PHONE_KEY_ALIAS:-}" ] &&
    [ -n "${NTFY_PHONE_KEY_PASSWORD:-}" ]
}

require_signing() {
  if ! has_signing; then
    echo >&2
    echo "Release signing is not configured." >&2
    echo "Ntfy Phone never signs a release with the debug key." >&2
    echo "Set NTFY_PHONE_KEYSTORE, NTFY_PHONE_KEYSTORE_PASSWORD, NTFY_PHONE_KEY_ALIAS" >&2
    echo "and NTFY_PHONE_KEY_PASSWORD, or create android/keystore.properties." >&2
    echo "See README.md, \"Build a release AAB\"." >&2
    echo >&2
    exit 2
  fi
}

run_gradle() {
  echo
  echo "gradle $*"
  "$GRADLE" --no-daemon --console=plain "$@" || fail "gradle $* did not finish"
}

mkdir -p "$ROOT/dist"

case "$MODE" in
  debug)
    run_gradle assembleDebug
    ;;
  release)
    require_signing
    run_gradle assembleRelease
    ;;
  bundle)
    require_signing
    run_gradle bundleRelease
    ;;
  all)
    run_gradle assembleDebug
    require_signing
    run_gradle assembleRelease bundleRelease
    ;;
esac

copied=0
copy_if_present() { # source-glob label
  local found=0
  for f in $1; do
    [ -f "$f" ] || continue
    cp "$f" "$ROOT/dist/$(basename "$f")"
    found=1
    copied=1
    echo "  dist/$(basename "$f")"
  done
  [ "$found" = 1 ] || true
}

echo
 echo "Artifacts copied to dist/:"
case "$MODE" in
  debug) copy_if_present "app/build/outputs/apk/debug/*.apk" "debug" ;;
  release) copy_if_present "app/build/outputs/apk/release/*.apk" "release" ;;
  bundle) copy_if_present "app/build/outputs/bundle/release/*.aab" "bundle" ;;
  all)
    copy_if_present "app/build/outputs/apk/debug/*.apk" "debug"
    copy_if_present "app/build/outputs/apk/release/*.apk" "release"
    copy_if_present "app/build/outputs/bundle/release/*.aab" "bundle"
    ;;
esac

if [ "$copied" = 0 ]; then
  fail "the build reported success but produced no artifact"
fi

echo
echo "Done ($MODE)."
if [ "$MODE" = "bundle" ] || [ "$MODE" = "all" ]; then
  echo
  echo "Check native-library alignment before uploading a bundle:"
  echo "  python3 scripts/check-16kb.py dist/app-release.aab"
fi
