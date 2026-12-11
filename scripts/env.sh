# Shell environment for this repository. Source it, do not run it:
#   . scripts/env.sh
# Paths below are macOS (Apple Silicon, Homebrew) defaults: Go, JDK 21, Android SDK/NDK, Maestro.
# On Linux, set JAVA_HOME (JDK 21) and ANDROID_HOME before sourcing this file.

if [ "$(uname -s)" = Darwin ]; then
  export JAVA_HOME=/opt/homebrew/opt/openjdk@21/libexec/openjdk.jdk/Contents/Home
  export ANDROID_HOME="$HOME/Library/Android/sdk"
elif [ -z "$JAVA_HOME" ] || [ -z "$ANDROID_HOME" ]; then
  echo "env.sh: set JAVA_HOME (JDK 21) and ANDROID_HOME first" >&2
fi
export ANDROID_NDK_HOME="$ANDROID_HOME/ndk/28.2.13676358"
export GOFLAGS=-buildvcs=false
export GOTOOLCHAIN=local
export MAESTRO_CLI_NO_ANALYTICS=1

GREATPOWERS_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]:-$0}")/.." && pwd -P)"
export GREATPOWERS_ROOT

# core/bin first: gomobile finds the pinned gobind on PATH.
export PATH="$GREATPOWERS_ROOT/core/bin:$JAVA_HOME/bin:$ANDROID_HOME/platform-tools:$ANDROID_HOME/emulator:$PATH"

# Check tools that are not on PATH.
export ZIPALIGN="$ANDROID_HOME/build-tools/36.0.0/zipalign"
export READELF="$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/$(uname -s | tr "[:upper:]" "[:lower:]")-x86_64/bin/llvm-readelf"
