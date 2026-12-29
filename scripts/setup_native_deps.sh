#!/usr/bin/env bash
set -euo pipefail

# Fetches pinned third-party C/C++ sources and cross-compiles OpenSSL 3.0.15
# static libcrypto.a for Android API 19 (armeabi-v7a) and API 21 (arm64-v8a).
#
# Requirements:
#   - git, curl, tar, make, perl
#   - Android NDK r25c (25.2.9519653) — NDK r26+ dropped API 19 support.

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
ROOT_DIR="$(cd "$SCRIPT_DIR/.." && pwd)"
TP_DIR="$ROOT_DIR/android/app/src/main/cpp/third_party"

UXPLAY_SHA="026f9ba0a59d41002958e32f594c50d4be12c687"
LIBPLIST_SHA="e60b555ba9804314dbb979f9d452bb5278e99ff0"
ALAC_SHA="c38887c5c5e64a4b31108733bd79ca9b2496d987"
OPENSSL_VER="3.0.15"

ANDROID_SDK="${ANDROID_HOME:-$HOME/Library/Android/sdk}"
ANDROID_NDK_ROOT="${ANDROID_NDK_ROOT:-$ANDROID_SDK/ndk/25.2.9519653}"

if [ ! -d "$ANDROID_NDK_ROOT" ]; then
  echo "ERROR: NDK r25c not found at: $ANDROID_NDK_ROOT" >&2
  echo "Install NDK 25.2.9519653 (NDK r25c) or set ANDROID_NDK_ROOT." >&2
  exit 1
fi

HOST_OS="$(uname -s | tr '[:upper:]' '[:lower:]')"
if [ "$HOST_OS" = "darwin" ]; then
  NDK_TAG="darwin-x86_64"
  JOBS="$(sysctl -n hw.ncpu)"
else
  NDK_TAG="linux-x86_64"
  JOBS="$(nproc)"
fi

export ANDROID_NDK_ROOT
export PATH="$ANDROID_NDK_ROOT/toolchains/llvm/prebuilt/$NDK_TAG/bin:$PATH"

mkdir -p "$TP_DIR"

clone_pinned() {
  local NAME="$1"
  local URL="$2"
  local SHA="$3"
  local DEST="$TP_DIR/$NAME"
  if [ ! -d "$DEST" ]; then
    echo "=== Fetching $NAME ($SHA) ==="
    git init "$DEST"
    git -C "$DEST" remote add origin "$URL"
    git -C "$DEST" fetch --depth 1 origin "$SHA"
    git -C "$DEST" checkout --detach FETCH_HEAD
  else
    echo "=== $NAME already present at $DEST ==="
  fi
}

clone_pinned "UxPlay" "https://github.com/FDH2/UxPlay.git" "$UXPLAY_SHA"
clone_pinned "libplist" "https://github.com/libimobiledevice/libplist.git" "$LIBPLIST_SHA"
clone_pinned "alac" "https://github.com/macosforge/alac.git" "$ALAC_SHA"

OPENSSL_OUT="$TP_DIR/openssl-android"
if [ -f "$OPENSSL_OUT/armeabi-v7a/lib/libcrypto.a" ] && [ -f "$OPENSSL_OUT/arm64-v8a/lib/libcrypto.a" ]; then
  echo "=== OpenSSL $OPENSSL_VER libcrypto.a already built for both ABIs ==="
  exit 0
fi

TMP_DIR="$(mktemp -d)"
trap 'rm -rf "$TMP_DIR"' EXIT

echo "=== Downloading OpenSSL $OPENSSL_VER ==="
curl -fL --retry 3 -o "$TMP_DIR/openssl.tar.gz" \
  "https://github.com/openssl/openssl/releases/download/openssl-${OPENSSL_VER}/openssl-${OPENSSL_VER}.tar.gz"

build_openssl() {
  local ABI="$1"
  local TARGET="$2"
  local API="$3"
  echo "=== Building OpenSSL $OPENSSL_VER libcrypto.a for $ABI ($TARGET, API $API) ==="
  local SRC="$TMP_DIR/src-$ABI"
  mkdir -p "$SRC" "$OPENSSL_OUT/$ABI/lib" "$OPENSSL_OUT/$ABI/include"
  tar -xzf "$TMP_DIR/openssl.tar.gz" -C "$SRC" --strip-components=1
  (
    cd "$SRC"
    ./Configure "$TARGET" -D__ANDROID_API__="$API" \
      no-shared no-tests no-ui-console no-ssl \
      --prefix="$OPENSSL_OUT/$ABI" --openssldir="$OPENSSL_OUT/$ABI"
    make -j"$JOBS" build_generated
    make -j"$JOBS" libcrypto.a
    cp libcrypto.a "$OPENSSL_OUT/$ABI/lib/"
    cp -R include/openssl "$OPENSSL_OUT/$ABI/include/"
  )
  rm -rf "$SRC"
}

build_openssl "armeabi-v7a" "android-arm" "19"
build_openssl "arm64-v8a" "android-arm64" "21"

echo "=== Done! Native dependencies ready under $TP_DIR ==="
