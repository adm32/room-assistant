#!/usr/bin/env bash
# Runs the app on a rooted emulator and checks it the way Home Assistant uses it, then checks that
# it comes back by itself. Usage: device-test.sh app.apk kill|reboot|update|upgrade|voice|hub
# For update, old-app/ has an old version of the app that looks for updates on port 8000 of this
# computer, and update.json is next to app.apk. For upgrade, it has the released version.
# Needs adb and the Python packages aioesphomeapi and Pillow. Leaves screenshots and logs in device-test/.
set -euo pipefail
cd "$(dirname "$0")/.."
APK=$1
SCENARIO=$2
APP=io.github.adm32.roomassistant
DATA=/data/data/$APP/files/datastore
OUT=device-test
mkdir -p "$OUT"
exec > >(tee "$OUT/output.txt") 2>&1

finish() {
  local status=${STATUS:-$?}
  if [ "$status" != 0 ]; then # Shows the reason on the page of the run, also without the log
    sleep 1
    echo "::error title=device-test $SCENARIO::$(tail -n 15 "$OUT/output.txt" | tr -d '\r' |
      sed 's/%/%25/g; s/^::/ ::/' | awk '{printf "%s%%0A", $0}')"
  fi
  adb exec-out screencap -p > "$OUT/last.png" || true
  adb logcat -d > "$OUT/logcat.txt" || true
}
trap finish EXIT

tap() { # Taps the first element with an attribute that matches, like 'text="Settings"'
  local bounds
  for _ in $(seq 30); do # Some emulators take long to show the app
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
  echo "Not on screen: $1, but: $(adb shell cat /sdcard/ui.xml | grep -oE ' text="[^"]+"' | cut -d'"' -f2 | head -12 | paste -sd'|')"
  return 1
}

tap_away() { # Like tap, for something that is gone afterwards. A busy emulator can miss the tap
  tap "$1"
  adb shell uiautomator dump /sdcard/ui.xml > /dev/null 2>&1 || true
  if adb shell cat /sdcard/ui.xml | tr '>' '\n' | grep -qE " ($1)"; then tap "$1" || true; fi
}

check() { # Waits until the app answers like Home Assistant expects, and is allowed to keep running
  local name=$1
  adb forward tcp:6053 tcp:6053 > /dev/null
  python3 scripts/check-device.py "${@:2}"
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

become_root() { # The connection to an emulator that has just started can drop
  for _ in 1 2 3 4 5 6 7 8 9 10; do
    adb wait-for-device
    if adb root > /dev/null; then break; fi
    sleep 3
  done
  sleep 3
  adb wait-for-device
  [ "$(adb shell id -u | tr -d '\r')" = 0 ]
}

become_root
adb shell settings put global hide_error_dialogs 1 # Other apps on slow emulators freeze at times
INSTALLED=$APK
CHECK=""
case $SCENARIO in
  update) INSTALLED=$(ls old-app/*.apk) ;;
  upgrade) INSTALLED=$(ls old-app/*.apk) && CHECK=--released ;;
esac
adb install -r "$INSTALLED"
for permission in RECORD_AUDIO POST_NOTIFICATIONS BLUETOOTH_SCAN BLUETOOTH_CONNECT; do
  adb shell pm grant "$APP" "android.permission.$permission"
done
adb shell appops set "$APP" SYSTEM_ALERT_WINDOW allow
adb shell cmd appops write-settings

echo "== Open the app and its LED screen"
adb shell am start -W -n "$APP/com.example.ava.MainActivity" > /dev/null
case $SCENARIO in
  upgrade) tap 'text="Start"' && sleep 3 ;; # Doesn't ask for anything, and its autostart stays off
  kill) # Do what it asks for: two system settings are still missing
    sleep 3
    adb exec-out screencap -p > "$OUT/setup-1.png"
    tap 'text="Open"' && tap_away 'text="Allow"'
    adb exec-out screencap -p > "$OUT/setup-2.png"
    tap 'text="Open"'
    adb exec-out screencap -p > "$OUT/setup-3.png"
    tap 'checkable="true"' && adb shell input keyevent BACK && sleep 2
    adb exec-out screencap -p > "$OUT/setup-done.png"
    adb shell dumpsys deviceidle whitelist | grep "$APP"
    adb shell cmd appops get "$APP" REQUEST_INSTALL_PACKAGES | tee "$OUT/updates-allowed.txt"
    grep -q allow "$OUT/updates-allowed.txt"
    ;;
  *)
    tap_away 'text="Not now"'
    ;;
esac
tap 'text="Settings"|content-desc="Settings"'
adb exec-out screencap -p > "$OUT/settings.png"
tap 'text="LED strips"'
sleep 2
adb exec-out screencap -p > "$OUT/led.png"

echo "== Use two LED strips that aren't there, the first one was on"
adb shell am force-stop "$APP"
LEDS=$(python3 -c 'import json; print(json.dumps({"strips": [
  {"number": n, "deviceName": "ELK-BLEDOM", "address": f"BE:58:00:00:00:0{n}",
   "lastState": {"on": n == 1, "brightness": 0.25, "green": 0.5, "blue": 0}} for n in (1, 2)]}))')
adb shell "echo '$LEDS' > $DATA/led_settings.json &&
  chown \$(stat -c %u:%g $DATA) $DATA/led_settings.json && restorecon $DATA/led_settings.json"
adb shell am start -W -n "$APP/com.example.ava.MainActivity" > /dev/null
if [ "$SCENARIO" = upgrade ]; then tap 'text="Start"'; fi
# shellcheck disable=SC2086
check start $CHECK

echo "== Come back by itself: $SCENARIO"
case $SCENARIO in
  kill)
    adb shell input keyevent HOME && sleep 2
    PID=$(adb shell pidof "$APP")
    adb shell kill -9 "$PID"
    sleep 3
    check after-kill --killed
    [ "$(adb shell pidof "$APP")" != "$PID" ]
    ;;
  reboot)
    adb reboot && sleep 10 && adb wait-for-device
    until [ "$(adb shell getprop sys.boot_completed | tr -d '\r')" = 1 ]; do sleep 2; done
    become_root
    check after-reboot
    ;;
  update)
    # A new version of the app and a new version of the wake word, both at once
    mkdir -p server && cp "$APK" "${APK%.apk}.dm" update.json server/
    python3 - <<'PYTHON'
import json
wake_word = json.load(open("app/src/main/assets/wakeWords/gemini.json"))
json.dump({**wake_word, "version": 99, "model": "newer.tflite"}, open("server/gemini.json", "w"))
PYTHON
    cp app/src/main/assets/wakeWords/gemini.tflite server/newer.tflite
    python3 -m http.server 8000 --directory server > "$OUT/server.txt" 2>&1 &
    trap 'STATUS=$?; kill %1; finish' EXIT
    sleep 1
    python3 scripts/check-device.py --update
    adb shell appops set "$APP" REQUEST_INSTALL_PACKAGES allow
    sleep 5
    check after-allowing --outdated # Android stops some apps when this is allowed
    cp old-app/* server/ # so there is nothing newer
    adb shell am force-stop "$APP"
    adb shell am start -W -n "$APP/com.example.ava.MainActivity" > /dev/null
    echo "== It installs itself again so that Android translates it"
    is_translated() { adb shell dumpsys package dexopt | grep -A3 "\[$APP\]" | grep -q 'status=speed-profile'; }
    wait_for_translation() { for _ in $(seq 45); do if is_translated; then break; fi; sleep 2; done; }
    wait_for_translation
    adb shell dumpsys package dexopt | grep -A3 "\[$APP\]" | tee "$OUT/translated-itself.txt"
    is_translated
    sleep 5
    check after-translating --outdated
    echo "== A newer version"
    cp "$APK" "${APK%.apk}.dm" update.json server/
    adb shell am force-stop "$APP"
    adb shell am start -W -n "$APP/com.example.ava.MainActivity" > /dev/null
    for _ in $(seq 45); do
      adb shell dumpsys package "$APP" | grep -q 'versionCode=1 ' || break
      sleep 2
    done
    adb shell dumpsys package "$APP" | grep -E 'versionCode|versionName'
    if adb shell dumpsys package "$APP" | grep -q 'versionCode=1 '; then echo "Not updated" && exit 1; fi
    wait_for_translation # Android shows the new version before it is done with it
    adb shell dumpsys package dexopt | grep -A3 "\[$APP\]" | tee "$OUT/translated-update.txt"
    is_translated
    check after-update
    adb shell cat "/data/data/$APP/files/wakeWords/gemini.json" | tee "$OUT/wake-word.json" && echo
    grep -qE '"version": ?99' "$OUT/wake-word.json"
    ;;
  voice)
    PID=$(adb shell pidof "$APP")
    python3 scripts/voice-runs.py 2
    [ "$(adb shell pidof "$APP")" = "$PID" ]
    echo "== Keep running when the phone's sound system fails"
    python3 scripts/voice-runs.py 1 --sound-failure
    [ "$(adb shell pidof "$APP")" = "$PID" ]
    check after-commands --commanded
    ;;
  hub)
    adb shell pm enable "$APP/com.example.ava.hub.HomeAlias"
    # it gives up after five seconds, which can be too short for an emulator that has just started
    for _ in 1 2 3 4 5; do
      adb shell cmd role add-role-holder android.app.role.HOME "$APP" || true
      sleep 3
      if adb shell cmd role get-role-holders android.app.role.HOME | grep -q "$APP"; then break; fi
    done
    python3 scripts/home-screen.py
    check after-crash --killed
    ;;
  upgrade)
    # Only shows how the released version does, the new one has its own scenario for that
    PID=$(adb shell pidof "$APP")
    python3 scripts/voice-runs.py 1 || echo "The released version didn't manage all commands"
    if [ "$(adb shell pidof "$APP")" != "$PID" ]; then echo "The released version restarted"; fi
    python3 scripts/voice-runs.py 1 --sound-failure || echo "The released version failed with the sound system"
    echo "The released version was process $PID, now: $(adb shell pidof "$APP")"
    adb logcat -b crash -d | grep -A25 "$APP" | head -60 || true
    adb logcat -b crash -c
    # Like someone who installs the new version by hand and does nothing else
    adb install -r "$APK"
    check after-upgrade --kept
    echo "== Say so if it can't come back"
    adb shell appops set "$APP" SYSTEM_ALERT_WINDOW deny
    adb install -r "$APK"
    sleep 15
    adb shell dumpsys notification --noredact > "$OUT/notifications.txt"
    grep -q "Room Assistant isn't listening" "$OUT/notifications.txt"
    adb shell am start -W -n "$APP/com.example.ava.MainActivity" > /dev/null
    check after-opening --kept
    ;;
esac
echo "All checks passed"
