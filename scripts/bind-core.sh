#!/usr/bin/env bash
# Build android/androidApp/libs/core.aar from core/ with the gomobile/gobind pinned in core/go.mod.
# Usage: scripts/bind-core.sh   (from any directory; safe to re-run)
# Uses only the pinned binaries in core/bin. gomobile's init step is never run: it installs
# gobind@latest and breaks the pin, and bind does not need it.
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd -P)"
CORE="$ROOT/core"
OUT="$ROOT/android/androidApp/libs/core.aar"

if [ -z "${JAVA_HOME:-}" ]; then
  JAVA_HOME=/opt/homebrew/opt/openjdk@21/libexec/openjdk.jdk/Contents/Home
  # Linux hosts (the F-Droid build server) have no Homebrew JDK: use the JDK whose javac is on PATH.
  if [ ! -d "$JAVA_HOME" ] && command -v javac > /dev/null; then
    JAVA_HOME="$(dirname "$(dirname "$(readlink -f "$(command -v javac)")")")"
  fi
fi
export JAVA_HOME
if [ -z "${ANDROID_HOME:-}" ]; then
  case "$(uname -s)" in
    Darwin) ANDROID_HOME="$HOME/Library/Android/sdk" ;;
    *) ANDROID_HOME="${ANDROID_SDK_ROOT:-$HOME/Android/Sdk}" ;;
  esac
fi
export ANDROID_HOME
export ANDROID_NDK_HOME="${ANDROID_NDK_HOME:-$ANDROID_HOME/ndk/28.2.13676358}"
export GOFLAGS=-buildvcs=false
export GOTOOLCHAIN=local
# gomobile looks up gobind on PATH, so the pinned core/bin must come first.
export PATH="$CORE/bin:$JAVA_HOME/bin:$PATH"

for d in "$JAVA_HOME" "$ANDROID_HOME" "$ANDROID_NDK_HOME"; do
  [ -d "$d" ] || { echo "bind-core: missing directory $d" >&2; exit 1; }
done

cd "$CORE"
GOBIN="$CORE/bin" go install tool

mkdir -p "$(dirname "$OUT")"
tmp="$(dirname "$OUT")/core.tmp.aar"

# gomobile writes the absolute directories of the main module and of every directory replace
# (third_party/godip) into its generated go.mod, and Go stamps them into the module info of
# libgojni.so; -trimpath does not touch it. Building through one fixed logical path makes the
# AAR independent of where the checkout lives. A lock serialises concurrent builds that would
# otherwise repoint the same link.
STAGE="${GREATPOWERS_BIND_DIR:-/tmp/greatpowers-bind}"
LOCK="$STAGE/lock"
mkdir -p "$STAGE"
waited=0
until mkdir "$LOCK" 2> /dev/null; do
  holder="$(cat "$LOCK/pid" 2> /dev/null || true)"
  if [ -n "$holder" ] && ! kill -0 "$holder" 2> /dev/null; then
    rm -rf "$LOCK"
    continue
  fi
  if [ "$waited" -ge 900 ]; then
    echo "bind-core: $LOCK held by pid ${holder:-?} for 900 s" >&2
    exit 1
  fi
  sleep 2
  waited=$((waited + 2))
done
LINK="$STAGE/root"
cleanup() { rm -f "$tmp" "$LINK"; rm -rf "$LOCK"; }
trap cleanup EXIT
echo $$ > "$LOCK/pid"
rm -f "$LINK"
ln -s "$ROOT" "$LINK"
# cd without -P keeps the logical path in PWD, which go and gomobile use as the module directory.
cd "$LINK/core"
rm -f "$tmp"

"$CORE/bin/gomobile" bind \
  -target=android/arm64,android/amd64 \
  -androidapi 24 \
  -javapkg io.github.ray.greatpowers.engine \
  -trimpath \
  -ldflags="-s -w -buildid=" \
  -o "$tmp" \
  ./

# gomobile also writes a sources jar next to -o; keep only the AAR.
rm -f "${tmp%.aar}-sources.jar"

jni="$(unzip -Z1 "$tmp" | grep '^jni/.*\.so$' | sort | tr '\n' ' ')"
if [ "$jni" != "jni/arm64-v8a/libgojni.so jni/x86_64/libgojni.so " ]; then
  echo "bind-core: unexpected native libraries: $jni" >&2
  exit 1
fi

bash "$ROOT/scripts/check-16k.sh" "$tmp"
mv -f "$tmp" "$OUT"
cleanup
trap - EXIT
echo "bind-core: wrote $OUT ($(wc -c < "$OUT" | tr -d ' ') bytes)"
