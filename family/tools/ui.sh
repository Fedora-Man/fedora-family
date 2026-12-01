#!/usr/bin/env bash
# Test helper: drives an app on a device by the text on screen.
# Usage: family/tools/ui.sh [-s serial] <tap:TEXT[#N]|type:TEXT|back|wait:SECONDS|shot:NAME|texts> ...
. "$(dirname "$0")/../../tools/env.sh"
S=emulator-5570; [ "$1" = -s ] && { S=$2; shift 2; }
dump() { adb -s "$S" shell uiautomator dump /sdcard/u.xml >/dev/null 2>&1; adb -s "$S" shell cat /sdcard/u.xml; }
for a in "$@"; do case $a in
  tap:*) xy=$(dump | python3 -c '
import re,sys
t,_,k=sys.argv[1].partition("#"); k=int(k or 1)-1; x=sys.stdin.read()
m=[n for n in re.findall(r"<node[^>]*>",x) if re.search(r"text=\"%s\""%re.escape(t),n)] or [n for n in re.findall(r"<node[^>]*>",x) if t in (re.search(r"text=\"([^\"]*)\"",n) or [0,""])[1]]
if len(m)<=k: sys.exit("no text: "+t)
a,b,c,d=map(int,re.search(r"bounds=\"\[(\d+),(\d+)\]\[(\d+),(\d+)\]",m[k]).groups()); print((a+c)//2,(b+d)//2)' "${a#tap:}") || { echo "$xy"; exit 1; }
     adb -s "$S" shell input tap $xy;;
  type:*) adb -s "$S" shell input text "$(printf %s "${a#type:}" | sed 's/ /%s/g')";;
  back) adb -s "$S" shell input keyevent 4;;
  wait:*) timeout "${a#wait:}" tail -f /dev/null || true;;
  shot:*) mkdir -p "$TC/tmp/shots"; adb -s "$S" exec-out screencap -p > "$TC/tmp/shots/${a#shot:}.png";;
  texts) dump | grep -o 'text="[^"]\+"' | sed 's/text=//' | tr '\n' ' '; echo;;
  *) echo "unknown: $a"; exit 2;;
esac; timeout 0.6 tail -f /dev/null || true; done
