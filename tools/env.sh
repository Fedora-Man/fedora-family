# Sourced by the scripts in family/tools:  . tools/env.sh
# They use the JDK and Android SDK already set up on this computer (JAVA_HOME, ANDROID_HOME and adb on the PATH).
_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
export TV_ROOT="$_root"
export TC="$_root/.toolchain"
mkdir -p "$TC/tmp"
[ -n "$ANDROID_HOME" ] && export PATH="$ANDROID_HOME/platform-tools:$ANDROID_HOME/emulator:$PATH"
unset _root
