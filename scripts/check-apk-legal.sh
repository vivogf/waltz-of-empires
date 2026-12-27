#!/usr/bin/env bash
# Legal checks of a built APK: labels, permissions, no DumbBot/svg/tracking code, image origin,
# godip art hashes, fonts and the shipped licence texts: OFL, GPL, AGPL, Go (see check_apk_legal.py).
# Usage: scripts/check-apk-legal.sh [--play-friends] <path-to-apk>
set -euo pipefail
mode=
if [ "${1:-}" = --play-friends ]; then
  mode=--play-friends
  shift
fi
if [ $# -ne 1 ] || [ ! -f "$1" ]; then
  echo "usage: $0 [--play-friends] <apk>" >&2
  exit 2
fi
here="$(cd "$(dirname "$0")" && pwd)"
sdk="${ANDROID_HOME:-$HOME/Library/Android/sdk}"
bt="${BT:-$sdk/build-tools/36.0.0}"
apk="$(cd "$(dirname "$1")" && pwd)/$(basename "$1")"
set -- "$apk" "$bt"
if [ -n "$mode" ]; then set -- "$mode" "$@"; fi
exec uv run --no-project --python 3.13 "$here/check_apk_legal.py" "$@"
