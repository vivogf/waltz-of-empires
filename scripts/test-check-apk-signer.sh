#!/usr/bin/env bash
# Tests scripts/check-apk-signer.sh on small APKs made here with aapt2 and two throwaway keys
# (no Gradle build, no phone: a fake adb stands in for the device).
# - APK signed with the expected key: exit 0; keytool's colon form of the digest works too.
# - APK signed with another key (the `assembleRelease` upload key case): exit 1, names both digests
#   and the build task that signs with the phone's key.
# - unsigned APK: exit 1.
# - --device: installed app signed with another key: exit 1; same key: exit 0; app not installed: exit 0.
# Usage: scripts/test-check-apk-signer.sh
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd -P)"
CHECK="$ROOT/scripts/check-apk-signer.sh"
ANDROID_HOME="${ANDROID_HOME:-$HOME/Library/Android/sdk}"
BUILD_TOOLS="${BUILD_TOOLS:-$ANDROID_HOME/build-tools/36.0.0}"
ANDROID_JAR="${ANDROID_JAR:-$ANDROID_HOME/platforms/android-36/android.jar}"
JAVA_HOME="${JAVA_HOME:-/opt/homebrew/opt/openjdk@21/libexec/openjdk.jdk/Contents/Home}"
export ANDROID_HOME BUILD_TOOLS JAVA_HOME
export PATH="$JAVA_HOME/bin:$PATH"
WORK="$(mktemp -d "${TMPDIR:-/tmp}/gp-signer-test.XXXXXX")"
trap 'rm -rf "$WORK"' EXIT

cat > "$WORK/AndroidManifest.xml" << 'XML'
<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="test.signer.app">
  <uses-sdk android:minSdkVersion="24" android:targetSdkVersion="36" />
</manifest>
XML
"$BUILD_TOOLS/aapt2" link -o "$WORK/unsigned.apk" -I "$ANDROID_JAR" --manifest "$WORK/AndroidManifest.xml"

# make_key <name>: a throwaway keystore; prints the certificate SHA-256 in lower-case hex.
make_key() {
  keytool -genkeypair -keystore "$WORK/$1.jks" -storepass testpass -keypass testpass -alias "$1" \
    -keyalg RSA -keysize 2048 -validity 1 -dname "CN=$1" > /dev/null 2>&1
  keytool -exportcert -keystore "$WORK/$1.jks" -storepass testpass -alias "$1" -file "$WORK/$1.cer" > /dev/null 2>&1
  openssl x509 -inform der -in "$WORK/$1.cer" -noout -fingerprint -sha256 | sed 's/.*=//; s/://g' | tr 'A-F' 'a-f'
}
sign_with() { # sign_with <key> <out>
  "$BUILD_TOOLS/apksigner" sign --ks "$WORK/$1.jks" --ks-pass pass:testpass --out "$2" "$WORK/unsigned.apk"
}
PHONE_SHA="$(make_key phone)"
UPLOAD_SHA="$(make_key upload)"
sign_with phone "$WORK/phone.apk"
sign_with upload "$WORK/upload.apk"
COLON_SHA="$(printf '%s' "$PHONE_SHA" | tr 'a-f' 'A-F' | sed 's/../&:/g; s/:$//')"

# Fake adb: `shell pm path <pkg>` answers from $FAKE_INSTALLED (empty: not installed), `pull` copies it.
cat > "$WORK/adb" << 'SH'
#!/usr/bin/env bash
[ "$1" = -s ] && shift 2
case "$1 $2 $3" in
  "shell pm path")
    [ "$4" = test.signer.app ] || { echo "fake adb: unexpected package $4" >&2; exit 3; }
    [ -n "${FAKE_INSTALLED:-}" ] && echo "package:/data/app/test.signer.app-1/base.apk"; exit 0 ;;
esac
[ "$1" = pull ] && { cp "$FAKE_INSTALLED" "$3"; exit 0; }
echo "fake adb: unexpected call: $*" >&2; exit 3
SH
chmod +x "$WORK/adb"
export ADB="$WORK/adb"

fail=0
expect() { # expect <name> <wanted exit> <text that must appear or ""> -- <args...>
  local name="$1" want="$2" text="$3"
  shift 4
  local got=0
  bash "$CHECK" "$@" > "$WORK/out.log" 2>&1 || got=$?
  if [ "$got" != "$want" ]; then
    echo "FAIL $name: exit $got, want $want"; sed 's/^/  | /' "$WORK/out.log"; fail=1; return
  fi
  if [ -n "$text" ] && ! grep -qF -- "$text" "$WORK/out.log"; then
    echo "FAIL $name: output does not contain '$text'"; sed 's/^/  | /' "$WORK/out.log"; fail=1; return
  fi
  echo "ok   $name (exit $got)"
}

expect "same key"                 0 "$PHONE_SHA"  -- "$WORK/phone.apk" "$PHONE_SHA"
expect "same key, keytool form"   0 "$PHONE_SHA"  -- "$WORK/phone.apk" "$COLON_SHA"
expect "other key fails"          1 "$UPLOAD_SHA" -- "$WORK/upload.apk" "$PHONE_SHA"
expect "other key names expected" 1 "$PHONE_SHA"  -- "$WORK/upload.apk" "$PHONE_SHA"
expect "other key names the fix"  1 "assembleReleaseDebugSigned" -- "$WORK/upload.apk" "$PHONE_SHA"
expect "unsigned APK fails"       1 ""            -- "$WORK/unsigned.apk" "$PHONE_SHA"
expect "no arguments"             2 "usage"       --
expect "missing APK"              2 "usage"       -- "$WORK/nope.apk" "$PHONE_SHA"
FAKE_INSTALLED="$WORK/phone.apk" expect "device: other key fails" 1 "$PHONE_SHA" -- --device SERIAL1 "$WORK/upload.apk"
FAKE_INSTALLED="$WORK/phone.apk" expect "device: same key"        0 "$PHONE_SHA" -- --device SERIAL1 "$WORK/phone.apk"
FAKE_INSTALLED=""                expect "device: not installed"   0 "not installed" -- --device SERIAL1 "$WORK/upload.apk"

if [ "$fail" = 0 ]; then echo "test-check-apk-signer: PASS"; else echo "test-check-apk-signer: FAIL"; exit 1; fi
