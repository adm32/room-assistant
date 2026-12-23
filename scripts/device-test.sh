#!/usr/bin/env bash
# Runs the app on a rooted emulator and checks it the way Home Assistant uses it, then checks that
# it comes back by itself. Usage: device-test.sh app.apk kill|reboot
# Needs adb and the Python package aioesphomeapi. Leaves screenshots and logs in device-test/.
set -euo pipefail
cd "$(dirname "$0")/.."
APK=$1
SCENARIO=$2
APP=io.github.adm32.roomassistant
DATA=/data/data/$APP/files/datastore
OUT=device-test
mkdir -p "$OUT"

finish() {
  adb exec-out screencap -p > "$OUT/last.png" || true
  adb logcat -d > "$OUT/logcat.txt" || true
}
trap finish EXIT

tap() { # Taps the first element with an attribute that matches, like 'text="Settings"'
  local bounds
  for _ in 1 2 3 4 5 6 7 8 9 10; do
    adb shell uiautomator dump /sdcard/ui.xml > /dev/null 2>&1 || true
    bounds=$(adb shell cat /sdcard/ui.xml | tr '>' '\n' | grep -E " ($1)" |
      grep -oE 'bounds="[^"]+"' | grep -oE '[0-9]+' | head -4 | xargs) || true
    if [ -n "$bounds" ]; then
      # shellcheck disable=SC2086
      set -- $bounds
      adb shell input tap $((($1 + $3) / 2)) $((($2 + $4) / 2))
      sleep 2
      return
    fi
    sleep 1
  done
  echo "Not on screen: $1" && return 1
}

check() { # Waits until the app answers like Home Assistant expects, and is allowed to keep running
  local name=$1
  adb forward tcp:6053 tcp:6053 > /dev/null
  python3 scripts/check-device.py
  adb shell dumpsys activity services "$APP" > "$OUT/services-$name.txt"
  adb shell dumpsys audio > "$OUT/audio-$name.txt"
  adb shell cmd appops get "$APP" RECORD_AUDIO | tee "$OUT/microphone-$name.txt"
  adb exec-out screencap -p > "$OUT/$name.png"
  grep -q 'isForeground=true' "$OUT/services-$name.txt"
  adb logcat -b crash -d > "$OUT/crashes-$name.txt"
  if grep -q "$APP" "$OUT/crashes-$name.txt"; then echo "The app crashed" && return 1; fi
  adb logcat -d > "$OUT/logcat-$name.txt"
  if grep -q "ANR in $APP" "$OUT/logcat-$name.txt"; then echo "The app froze" && return 1; fi
  echo "OK: $name"
}

adb root > /dev/null && sleep 3 && adb wait-for-device
adb shell settings put global hide_error_dialogs 1 # Other apps on slow emulators freeze at times
adb install -r "$APK"
for permission in RECORD_AUDIO POST_NOTIFICATIONS BLUETOOTH_SCAN BLUETOOTH_CONNECT; do
  adb shell pm grant "$APP" "android.permission.$permission"
done
adb shell appops set "$APP" SYSTEM_ALERT_WINDOW allow
adb shell cmd appops write-settings

echo "== Turn on autostart and open the LED screen"
adb shell am start -W -n "$APP/com.example.ava.MainActivity" > /dev/null
tap 'text="Settings"|content-desc="Settings"'
tap 'checkable="true"' # Autostart is the first switch
adb exec-out screencap -p > "$OUT/settings.png"
tap 'text="LED strips"'
sleep 2
adb exec-out screencap -p > "$OUT/led.png"
adb shell cat "$DATA/voice_satellite_settings.json" | tee "$OUT/settings.json" && echo
grep -qE '"autoStart": ?true' "$OUT/settings.json"

echo "== Use two LED strips that aren't there"
adb shell am force-stop "$APP"
LEDS=$(python3 -c 'import json; print(json.dumps({"strips": [
  {"number": n, "deviceName": "ELK-BLEDOM", "address": f"BE:58:00:00:00:0{n}"} for n in (1, 2)]}))')
adb shell "echo '$LEDS' > $DATA/led_settings.json &&
  chown \$(stat -c %u:%g $DATA) $DATA/led_settings.json && restorecon $DATA/led_settings.json"
adb shell am start -W -n "$APP/com.example.ava.MainActivity" > /dev/null
check start

echo "== Come back by itself: $SCENARIO"
case $SCENARIO in
  kill)
    adb shell input keyevent HOME && sleep 2
    PID=$(adb shell pidof "$APP")
    adb shell kill -9 "$PID"
    sleep 3
    check after-kill
    [ "$(adb shell pidof "$APP")" != "$PID" ]
    ;;
  reboot)
    adb reboot && sleep 10 && adb wait-for-device
    until [ "$(adb shell getprop sys.boot_completed | tr -d '\r')" = 1 ]; do sleep 2; done
    check after-reboot
    ;;
esac
echo "All checks passed"
