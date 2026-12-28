#!/bin/bash
# The way a rider goes, with the published files: install the release before, let it find the newest one on GitHub,
# install that one over it. Usage: ADB="adb -s emulator-5586" OUT=build/e2e tools/published-update.sh old.apk new.apk
set -u
old="$1"; new="$2"; pkg=de.linolaske.carbstock.karoo
mkdir -p "$OUT/shots"
fail() { echo "UPDATE CHECK FAILED: $1"; $ADB exec-out screencap -p >"$OUT/shots/update-failed.png"; exit 1; }
shot() { sleep 1; $ADB exec-out screencap -p >"$OUT/shots/$1.png"; }
ui() { $ADB exec-out uiautomator dump /dev/tty 2>/dev/null; }
see() { for _ in $(seq 1 30); do ui | grep -qF "$1" && return 0; sleep 1; done; fail "“$1” not on the screen"; }
# the element whose text begins with $1, scrolling down the page until it is there
node() {
  for _ in $(seq 1 14); do
    n=$(ui | tr '>' '\n' | grep -F "text=\"$1" | head -1)
    [ -n "$n" ] && { echo "$n"; return 0; }
    $ADB shell input swipe 240 620 240 380 400; sleep 1
  done
  return 1
}
tap() {
  local b; b=$(node "$1" | sed -n 's/.*bounds="\[\([0-9]*\),\([0-9]*\)\]\[\([0-9]*\),\([0-9]*\)\]".*/\1 \2 \3 \4/p')
  set -- $b; [ $# = 4 ] || fail "nothing to tap"
  $ADB shell input tap $((($1 + $3) / 2)) $((($2 + $4) / 2))
}
top() { $ADB shell am force-stop $pkg; $ADB shell am start -W -n $pkg/.MainActivity >/dev/null; }
version() { $ADB shell dumpsys package $pkg | sed -n 's/.*versionName=//p' | head -1 | tr -d '\r'; }

$ADB uninstall $pkg >/dev/null 2>&1
$ADB install "$old" | grep -q Success || fail "installation"
before=$(version)
top
see "ist da"; shot published-1-old-version-offers-update
tap "In der Fahrt jede Minute"; tap "Frage jetzt zeigen"; sleep 13
$ADB install -r "$new" | grep -q Success || fail "update"
after=$(version)
[ "$before" != "$after" ] || fail "same version"
top
see "Version $after"
ui | grep -qF "ist da" && fail "still offers an update"
shot published-2-after-update
node "In der Fahrt jede Minute" | grep -q 'checked="true"' || fail "the switch was lost"
node "Protokoll leeren" >/dev/null || fail "no log card"
$ADB shell input swipe 240 620 240 300 400; sleep 1
see "keine Antwort"; shot published-3-log-kept
echo "UPDATE CHECK OK $before -> $after"
