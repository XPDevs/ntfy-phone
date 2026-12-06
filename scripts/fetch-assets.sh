#!/usr/bin/env bash
# Downloads the two large build inputs that are not committed to this repository:
# the sherpa-onnx Android runtime and the Piper voice the app speaks with.
#
# Both are pinned by SHA-256, so a rebuild uses exactly what the author built with.
# Re-running is cheap: files that already match are left alone.
set -euo pipefail

cd "$(dirname "$0")/../android"

AAR_URL="https://github.com/k2-fsa/sherpa-onnx/releases/download/v1.13.8/sherpa-onnx-1.13.8.aar"
AAR_SHA="633c24321e06b1fe79feafa03ea16cbc0f8a286641e2da3559bac91bdb13bd96"

VOICE_URL="https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/vits-piper-en_US-kristin-medium-int8.tar.bz2"
VOICE_SHA="16289d7ee8e6b2311a0a0af6531a55f498f82499644a1bb6fddb991fe6fa950c"

AAR_DEST="app/libs/sherpa-onnx-1.13.8.aar"
VOICE_DIR="app/src/main/assets/tts/kristin"
CACHE="${XDG_CACHE_HOME:-$HOME/.cache}/ntfy-phone"

sha() {
  if command -v sha256sum >/dev/null 2>&1; then
    sha256sum "$1" | cut -d' ' -f1
  else
    shasum -a 256 "$1" | cut -d' ' -f1
  fi
}

check() { # path expected
  [ -f "$1" ] && [ "$(sha "$1")" = "$2" ]
}

download() { # url dest expected
  local url=$1 dest=$2 expected=$3
  if check "$dest" "$expected"; then
    echo "already present: $dest"
    return
  fi
  mkdir -p "$(dirname "$dest")"
  echo "downloading $url"
  curl -fL --retry 3 --retry-delay 2 -o "$dest.part" "$url"
  if [ "$(sha "$dest.part")" != "$expected" ]; then
    echo "checksum mismatch for $url" >&2
    rm -f "$dest.part"
    exit 1
  fi
  mv "$dest.part" "$dest"
}

# 1. The on-device TTS runtime (about 48 MB).
download "$AAR_URL" "$AAR_DEST" "$AAR_SHA"

# 2. The voice: model.onnx, tokens.txt and the espeak-ng dictionary data.
mkdir -p "$CACHE"
VOICE_ARCHIVE="$CACHE/$(basename "$VOICE_URL")"
download "$VOICE_URL" "$VOICE_ARCHIVE" "$VOICE_SHA"

if [ ! -f "$VOICE_DIR/model.onnx" ] || [ ! -d "$VOICE_DIR/espeak-ng-data" ]; then
  echo "unpacking the voice into $VOICE_DIR"
  WORK=$(mktemp -d)
  trap 'rm -rf "$WORK"' EXIT
  tar -xjf "$VOICE_ARCHIVE" -C "$WORK"
  SRC=$(find "$WORK" -maxdepth 1 -mindepth 1 -type d | head -n 1)
  mkdir -p "$VOICE_DIR"
  # The archive names the model after the voice; the app always loads model.onnx.
  cp "$SRC"/*.onnx "$VOICE_DIR/model.onnx"
  cp "$SRC/tokens.txt" "$VOICE_DIR/tokens.txt"
  rm -rf "$VOICE_DIR/espeak-ng-data"
  cp -R "$SRC/espeak-ng-data" "$VOICE_DIR/espeak-ng-data"
else
  echo "already present: $VOICE_DIR"
fi

echo
echo "assets ready:"
echo "  $AAR_DEST"
echo "  $VOICE_DIR/model.onnx"
echo "  $VOICE_DIR/espeak-ng-data"
