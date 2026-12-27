#!/usr/bin/env bash
set -euo pipefail

if [[ $# -ne 3 && ( $# -ne 4 || "$4" != --with-local-audio ) ]]; then
    printf 'Usage: %s <Windows-x64-Temurin-JRE.zip> <SHA-256> <output.zip> [--with-local-audio]\n' "$0" >&2
    exit 2
fi

if [[ "${4:-}" == --with-local-audio ]]; then
    umask 077
fi

source_root="$(cd "$(dirname "$0")/.." && pwd)"
runtime_zip="$(cd "$(dirname "$1")" && pwd)/$(basename "$1")"
expected_sha="$2"
output_zip="$(cd "$(dirname "$3")" && pwd)/$(basename "$3")"

if [[ "$output_zip" != *.zip || -e "$output_zip" ]]; then
    printf 'Choose a new output path ending in .zip.\n' >&2
    exit 2
fi

actual_sha="$(shasum -a 256 < "$runtime_zip" | awk '{print $1}')"
if [[ "$actual_sha" != "$expected_sha" ]]; then
    printf 'Windows Java runtime checksum mismatch.\n' >&2
    exit 1
fi

scratch="$(mktemp -d)"
trap 'rm -rf "$scratch"' EXIT
unzip -q "$runtime_zip" -d "$scratch/java"
shopt -s nullglob
runtime_dirs=("$scratch/java"/jdk-*-jre)
if [[ "${#runtime_dirs[@]}" -ne 1 || ! -f "${runtime_dirs[0]}/bin/javaw.exe" || ! -f "${runtime_dirs[0]}/legal/java.base/LICENSE" ]]; then
    printf 'Expected an official Windows x64 Temurin JRE ZIP.\n' >&2
    exit 1
fi

bundle="$scratch/Waltz of Empires"
mkdir -p "$bundle/app" "$bundle/licenses"
mv "${runtime_dirs[0]}" "$bundle/runtime"

# Windows native libraries are selected here, even when Gradle runs on macOS.
gradle_args=(--no-watch-fs --max-workers=2 -PwaltzDesktop=true -PwaltzDesktopTarget=windows-x64)
if [[ -n "${WALTZ_FRIENDS_HOSTED_URL:-}" ]]; then
    gradle_args+=("-PfriendsHostedUrl=$WALTZ_FRIENDS_HOSTED_URL")
fi
if [[ "${WALTZ_GRADLE_OFFLINE:-0}" == 1 ]]; then
    gradle_args+=(--offline)
fi
"$source_root/android/gradlew" -p "$source_root/android" "${gradle_args[@]}" :desktopApp:stageDesktop
cp "$source_root"/android/desktopApp/build/desktop/windows-x64/app/*.jar "$bundle/app/"

(
    cd "$source_root/core"
    export GOWORK=off GOTELEMETRY=off GOOS=windows GOARCH=amd64 GOAMD64=v1 CGO_ENABLED=0
    go build -trimpath -buildvcs=false -ldflags=-H=windowsgui -o "$bundle/waltz-core.exe" ./cmd/desktopcore
    go build -trimpath -buildvcs=false -ldflags=-H=windowsgui -o "$bundle/Waltz of Empires.exe" ./cmd/desktoplauncher
)

cp "$source_root/LICENSE" "$source_root/THIRD_PARTY.md" "$bundle/licenses/"
cp -R "$source_root/LICENSES/." "$bundle/licenses/"
cp "$source_root"/android/shared/src/commonMain/composeResources/files/licenses/*.txt "$bundle/licenses/"
cp "$source_root/docs/desktop-windows.md" "$bundle/README.md"

if [[ "${4:-}" == --with-local-audio ]]; then
    raw="${WALTZ_LOCAL_AUDIO_SOURCE:-$source_root/android/androidApp/src/main/res/raw}"
    "$source_root/scripts/package-windows-audio.sh" "$raw" "$bundle/audio"
fi

(
    cd "$scratch"
    zip -q -r release.zip "Waltz of Empires"
    unzip -tq release.zip
)
# Copy only the completed, tested archive to the requested destination.
cp -n "$scratch/release.zip" "$output_zip"
shasum -a 256 "$output_zip"
