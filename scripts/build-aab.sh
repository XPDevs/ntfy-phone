#!/usr/bin/env bash
# A reproducible Android App Bundle for Google Play.
# Same as: ./scripts/build-apk.sh bundle
# Requires JDK 17, Android SDK platform 36, and release signing credentials in the
# environment or android/keystore.properties. The output is dist/app-release.aab.
set -Eeuo pipefail
exec "$(dirname "$0")/build-apk.sh" bundle
