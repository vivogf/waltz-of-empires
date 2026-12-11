#!/usr/bin/env bash
# Audits THIRD_PARTY.md and the legal invariants of the source tree (see check_third_party.py).
# Usage: scripts/check-third-party.sh            (runs the Gradle dependencies task itself)
#        RRC_FILE=<deps.txt> scripts/check-third-party.sh   (reuse saved releaseRuntimeClasspath output)
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
export JAVA_HOME="${JAVA_HOME:-/opt/homebrew/opt/openjdk@21/libexec/openjdk.jdk/Contents/Home}"
export ANDROID_HOME="${ANDROID_HOME:-$HOME/Library/Android/sdk}"
export GOFLAGS=-buildvcs=false GOTOOLCHAIN=local
exec uv run --no-project --python 3.13 "$here/check_third_party.py"
