#!/usr/bin/env bash
# Starts three emulators to try Fedora Family on: admin (phone), kid and parent, each with its own app.
# Emulators can't find each other by themselves, so both parents' hubs are passed through this computer: the
# admin's as 10.0.2.2:47615 and the other parent's as 10.0.2.2:47616, which the apps take as typed-in addresses.
. "$(dirname "$0")/../../tools/env.sh"
cd "$TV_ROOT"
# Started as their own systemd user units, so they keep running after the terminal that started them closes.
start() {
  adb -s emulator-$2 get-state >/dev/null 2>&1 && return
  systemd-run --user --quiet --collect --unit=family-emu-$1-$$ -E DISPLAY -E WAYLAND_DISPLAY -E XDG_RUNTIME_DIR \
    bash -c ". '$TV_ROOT/tools/env.sh'; exec emulator -avd $1 -no-snapshot -gpu host -port $2 > '$TC/tmp/emu-$1.log' 2>&1"
}
start phone 5570; start kid 5572; start parent 5574
for p in 5570 5572 5574; do adb -s emulator-$p wait-for-device; until [ "$(adb -s emulator-$p shell getprop sys.boot_completed | tr -d '\r')" = 1 ]; do read -t 2 < <(:) || true; done; done
adb -s emulator-5570 forward tcp:47615 tcp:47615
adb -s emulator-5574 forward tcp:47616 tcp:47615
A=family/build/outputs/apk
adb -s emulator-5570 install -r $A/parents/release/*.apk; adb -s emulator-5572 install -r $A/kids/release/*.apk; adb -s emulator-5574 install -r $A/parents/release/*.apk
adb -s emulator-5570 shell am start -n dev.darkv.fedorafamily.admin/dev.darkv.fedorafamily.hub.MainActivity
adb -s emulator-5572 shell am start -n dev.darkv.fedorafamily.kids/dev.darkv.fedorafamily.kid.MainActivity
adb -s emulator-5574 shell am start -n dev.darkv.fedorafamily.admin/dev.darkv.fedorafamily.hub.MainActivity
