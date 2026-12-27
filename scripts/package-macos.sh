#!/usr/bin/env bash
set -euo pipefail
umask 077

if [[ $# -ne 1 && ( $# -ne 2 || "$2" != --with-local-audio ) ]]; then
    printf 'Usage: %s <new-output.app> [--with-local-audio]\n' "$0" >&2
    exit 2
fi
[[ "$(uname -s)-$(uname -m)" == Darwin-arm64 ]] || { echo 'Use an Apple Silicon Mac.' >&2; exit 1; }
: "${JAVA_HOME:?Set JAVA_HOME to a self-contained JDK 25 with jpackage and jmods}"
export PATH="$JAVA_HOME/bin:$PATH"
[[ "$(jpackage --version)" == 25.* ]] || { echo 'Use jpackage from JDK 25.' >&2; exit 1; }
source_root="$(cd "$(dirname "$0")/.." && pwd)"
output="$(cd "$(dirname "$1")" && pwd)/$(basename "$1")"
[[ "$output" == *.app && ! -e "$output" && ! -L "$output" ]] || { echo 'Choose a new .app path.' >&2; exit 2; }
scratch="$(mktemp -d)"
trap 'rm -rf "$scratch"' EXIT

gradle_args=(--no-watch-fs --max-workers=2 -PwaltzDesktop=true -PwaltzDesktopTarget=host)
if [[ -n "${WALTZ_FRIENDS_HOSTED_URL:-}" ]]; then
    gradle_args+=("-PfriendsHostedUrl=$WALTZ_FRIENDS_HOSTED_URL")
fi
if [[ "${WALTZ_GRADLE_OFFLINE:-0}" == 1 ]]; then gradle_args+=(--offline); fi
"$source_root/android/gradlew" -p "$source_root/android" "${gradle_args[@]}" :desktopApp:stageDesktop
staged="$source_root/android/desktopApp/build/desktop/host/app"
test -f "$staged/desktopApp-jvm.jar"
sips -s format icns "$source_root/fastlane/metadata/android/en-US/images/icon.png" --out "$scratch/Waltz.icns" >/dev/null
jpackage --type app-image --name 'Waltz of Empires' --dest "$scratch/jpackage" \
    --input "$staged" --icon "$scratch/Waltz.icns" \
    --java-options '-Dwaltz.audio=$APPDIR/audio' \
    --add-modules java.se,jdk.crypto.ec,jdk.unsupported,jdk.unsupported.desktop,jdk.charsets,jdk.localedata,jdk.zipfs,jdk.management,jdk.httpserver,jdk.security.auth,jdk.accessibility \
    --java-options '-Dwaltz.core=$APPDIR/../MacOS/waltz-core' \
    --java-options '-Dwaltz.packagedMac=true' \
    --java-options '-Dwaltz.macSecrets=$APPDIR/../MacOS/waltz-mac-secrets' \
    --java-options '--enable-native-access=ALL-UNNAMED' \
    --mac-package-identifier io.github.ray.waltzofempires --mac-package-name 'Waltz of Empires' \
    --app-version 1.0.0 --main-jar desktopApp-jvm.jar \
    --main-class io.github.ray.greatpowers.desktop.MainKt

app="$scratch/jpackage/Waltz of Empires.app"
cfg="$app/Contents/app/Waltz of Empires.cfg"
[[ -x "$app/Contents/MacOS/Waltz of Empires" && -f "$cfg" && -f "$app/Contents/Info.plist" ]] || { printf 'jpackage did not produce the expected app bundle.\n' >&2; exit 1; }
licenses="$app/Contents/app/licenses"
mkdir -p "$licenses"
cp "$source_root/LICENSE" "$source_root/THIRD_PARTY.md" "$licenses/"
cp -R "$source_root/LICENSES/." "$licenses/"
cp "$source_root"/android/shared/src/commonMain/composeResources/files/licenses/*.txt "$licenses/"

(
    cd "$source_root/core"
    export GOWORK=off GOTELEMETRY=off GOPROXY=off GOOS=darwin GOARCH=arm64 CGO_ENABLED=0
    go build -trimpath -buildvcs=false -o "$app/Contents/MacOS/waltz-core" ./cmd/desktopcore
)

mac="$app/Contents/MacOS"
xcrun swiftc -parse-as-library -O -target arm64-apple-macos13.0 \
    -module-cache-path "$scratch/swift-cache" "$source_root/android/desktopApp/src/macos/MacSecrets.swift" \
    -o "$mac/waltz-mac-secrets"
if [[ "${2:-}" == --with-local-audio ]]; then
    raw="${WALTZ_LOCAL_AUDIO_SOURCE:-$source_root/android/androidApp/src/main/res/raw}"
    "$source_root/scripts/package-windows-audio.sh" "$raw" "$app/Contents/app/audio"
fi

info="$app/Contents/Info.plist"
plutil -replace LSMinimumSystemVersion -string 13.0 "$info"
plutil -replace LSApplicationCategoryType -string public.app-category.strategy-games "$info"
plutil -replace CFBundleShortVersionString -string 0.1.0 "$info"
if plutil -extract NSMicrophoneUsageDescription raw -o - "$info" >/dev/null 2>&1; then
    plutil -remove NSMicrophoneUsageDescription "$info"
fi
plutil -lint "$info"
for option in '-Dwaltz.core=$APPDIR/../MacOS/waltz-core' '-Dwaltz.macSecrets=$APPDIR/../MacOS/waltz-mac-secrets' \
    '-Dwaltz.packagedMac=true' '-Dwaltz.audio=$APPDIR/audio'; do
    grep -Fxq "java-options=$option" "$cfg"
done
codesign --force --sign - --identifier io.github.ray.waltz.core "$mac/waltz-core"
codesign --force --sign - --identifier io.github.ray.waltz.mac-secrets "$mac/waltz-mac-secrets"
codesign --force --sign - "$app"
codesign --verify --deep --strict "$app"
if otool -L "$app/Contents/runtime/Contents/Home"/lib/{*,server/*}.dylib > "$scratch/linked"; then
    if grep -E '^[[:space:]]+/(opt|Users|Applications|private|usr/local)/' "$scratch/linked"; then
        echo 'The Java runtime links to libraries outside the bundle. Choose a self-contained JDK.' >&2
        exit 1
    fi
else
    exit 1
fi
mkdir "$output"
ditto "$app" "$output"
codesign --verify --deep --strict "$output"
echo "Built $output"
