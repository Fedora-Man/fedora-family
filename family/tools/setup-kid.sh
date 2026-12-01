#!/usr/bin/env bash
# Optional. Installs Family Kids over adb and makes it the device owner. See family/README.md.
# Usage: family/tools/setup-kid.sh [adb serial]
#
# Making the app the device owner only works on a device that has no accounts on it (Settings > Accounts), so do
# this on a freshly reset device before signing in, or remove the accounts first and add them back afterwards.
set -e
. "$(dirname "$0")/../../tools/env.sh"
cd "$TV_ROOT"
S=${1:+-s $1}
PKG=dev.darkv.fedorafamily.kids

./gradlew -q :family:assembleKidsRelease
adb $S install -r family/build/outputs/apk/kids/release/FedoraFamily-*-kids-release.apk
adb $S shell appops set $PKG GET_USAGE_STATS allow
if adb $S shell dpm set-device-owner $PKG/dev.darkv.fedorafamily.kid.AdminReceiver; then
  echo "Family Kids is the device owner."
else
  adb $S shell appops set $PKG SYSTEM_ALERT_WINDOW allow
  echo "Couldn't become device owner (see the message above), so finish the setup in the app on the device."
fi
adb $S shell am start -n $PKG/dev.darkv.fedorafamily.kid.MainActivity >/dev/null
echo "Now type the kid's name on the device and tap Ask to join."
