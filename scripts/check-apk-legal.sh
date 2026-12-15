#!/usr/bin/env bash
# Legal checks of a built APK: labels, permissions, no DumbBot/svg/tracking code, image origin,
# godip art hashes, fonts and the shipped licence texts: OFL, GPL, AGPL, Go (see check_apk_legal.py).
# Usage: scripts/check-apk-legal.sh <path-to-apk>
set -euo pipefail
if [ $# -ne 1 ] || [ ! -f "$1" ]; then
  echo "usage: $0 <apk>" >&2
  exit 2
fi
here="$(cd "$(dirname "$0")" && pwd)"
sdk="${ANDROID_HOME:-$HOME/Library/Android/sdk}"
bt="${BT:-$sdk/build-tools/36.0.0}"
apk="$(cd "$(dirname "$1")" && pwd)/$(basename "$1")"
exec uv run --no-project --python 3.13 "$here/check_apk_legal.py" "$apk" "$bt"
