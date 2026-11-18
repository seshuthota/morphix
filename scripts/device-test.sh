#!/usr/bin/env bash
set -euo pipefail

# Keeps the test phone awake for a session without touching the user's screen timeout.
# Usage: scripts/device-test.sh start|stop|status|shot|dump [file] [serial]
# The serial defaults to the only connected device. `start` wakes the phone, keeps the screen on
# while plugged in, and `stop` restores the normal stay-awake setting. Nothing else is changed.

action="${1:-status}"
file="${2:-/tmp/morphix-screen.png}"
serial="${3:-${ANDROID_SERIAL:-}}"
adb=(adb)
if [[ -n "$serial" ]]; then adb+=(-s "$serial"); fi

case "$action" in
  start)
    "${adb[@]}" wait-for-device
    "${adb[@]}" shell input keyevent KEYCODE_WAKEUP
    "${adb[@]}" shell svc power stayon true
    echo "screen on; stay-awake while plugged in"
    ;;
  stop)
    "${adb[@]}" shell svc power stayon false
    echo "stay-awake restored to the system setting"
    ;;
  status)
    echo -n "stay-awake: "
    "${adb[@]}" shell settings get global stay_on_while_plugged_in
    echo -n "screen timeout: "
    "${adb[@]}" shell settings get system screen_off_timeout
    echo -n "booted: "
    "${adb[@]}" shell getprop sys.boot_completed
    ;;
  shot)
    "${adb[@]}" exec-out screencap -p > "$file"
    echo "$file"
    ;;
  dump)
    "${adb[@]}" shell uiautomator dump /sdcard/morphix-ui.xml >/dev/null
    "${adb[@]}" shell cat /sdcard/morphix-ui.xml
    ;;
  *)
    echo "usage: $0 start|stop|status|shot|dump [file] [serial]" >&2
    exit 2
    ;;
esac
