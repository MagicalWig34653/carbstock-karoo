#!/bin/bash
# Tries the signed release APK itself on a running emulator: install, first start, the drink question from the background
# with and without the permission. With a second, older APK it also proves that the update keeps switches and log.
# Usage: ADB="adb -s emulator-5586" OUT=build/e2e tools/smoke.sh build/release/carbstock.apk [older.apk]
set -u
cd "$(dirname "$0")/.."
new="$1"; old="${2:-}"; pkg=de.linolaske.carbstock.karoo
mkdir -p "$OUT/shots"
fail() { echo "SMOKE FAILED: $1"; $ADB exec-out screencap -p >"$OUT/shots/smoke-failed.png"; exit 1; }
shot() { sleep 1; $ADB exec-out screencap -p >"$OUT/shots/$1.png"; }
ui() { $ADB exec-out uiautomator dump /dev/tty 2>/dev/null; }
see() { for _ in $(seq 1 15); do ui | grep -qF "$1" && return 0; sleep 1; done; fail "“$1” not on the screen"; }
# the element whose text begins with $1, scrolling down the page until it is there
node() {
  for _ in $(seq 1 40); do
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
log() { $ADB logcat -d -s CarbStock:I; }
open() { $ADB shell am start -W -n $pkg/.MainActivity >/dev/null; }
top() { $ADB shell am force-stop $pkg; open; }
# asks for the question, leaves the app and waits for what happens
from_background() {
  top; $ADB logcat -c
  tap "Frage in 20 Sekunden"; $ADB shell input keyevent KEYCODE_HOME
  sleep 25
}

$ADB uninstall $pkg >/dev/null 2>&1
$ADB install "${old:-$new}" | grep -q Success || fail "installation"
open; see "CarbStock"; shot smoke-1-first-start

from_background
log | grep -E 'NICHT von selbst|Trinkfrage offen' || fail "neither opened nor reported"
log | grep -q 'NICHT von selbst' && echo "without permission: blocked by Android" || echo "without permission: opened"
$ADB shell appops set $pkg SYSTEM_ALERT_WINDOW allow
from_background
log | grep -q 'Trinkfrage offen (von selbst nach 20 s)' || fail "did not open from the background with the permission"
$ADB shell appops set $pkg SYSTEM_ALERT_WINDOW default

# a switch that old and new versions share, turned off (on by default)
top; tap "Dabei nicht im Stand"; sleep 1
if [ -n "$old" ]; then
  $ADB install -r "$new" | grep -q Success || fail "update"
fi
# the top of the page names the version that is installed now
top
version=$($ADB shell dumpsys package $pkg | sed -n 's/.*versionName=\([0-9.]*\).*/\1/p' | head -1)
see "Version $version"
shot smoke-2-installed-version
top
node "Dabei nicht im Stand" | grep -q 'checked="false"' || fail "the switch was lost"
tap "Protokoll anzeigen"; sleep 1
node "Protokoll leeren" >/dev/null || fail "no log card"
ui | grep -q 'Trinkfrage' || fail "the log was lost"
shot smoke-2-after-update
# the launcher's app list with the icon
$ADB shell input keyevent KEYCODE_HOME; sleep 3; $ADB shell input swipe 240 700 240 100 300
see "CarbStock"; shot smoke-3-launcher
$ADB logcat -d -b crash | grep -q "$pkg" && fail "crash in the log"
echo "SMOKE OK $($ADB shell dumpsys package $pkg | sed -n 's/.*\(versionName=[0-9.]*\).*/\1/p' | head -1)"
