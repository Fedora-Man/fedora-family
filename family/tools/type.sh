#!/usr/bin/env bash
# Types text into the field that has focus on one of the test emulators, for when the emulator window
# doesn't take keyboard input. Tap the field in the emulator first.
# Usage: family/tools/type.sh <admin|kid|parent> some text
. "$(dirname "$0")/../../tools/env.sh"
case $1 in admin) S=emulator-5570;; kid) S=emulator-5572;; parent) S=emulator-5574;; *) echo "admin, kid or parent?"; exit 2;; esac
shift; t="$*"
adb -s "$S" shell input text "'${t// /%s}'"
