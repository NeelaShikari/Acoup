#!/usr/bin/env bash
set -euo pipefail
export PATH="$ANDROID_HOME/cmdline-tools/latest/bin:$ANDROID_HOME/platform-tools:$PATH"
export ANDROID_USER_HOME="$HOME/.android"
export ANDROID_EMULATOR_HOME="$ANDROID_USER_HOME"
export ANDROID_AVD_HOME="$ANDROID_USER_HOME/avd"
mkdir -p "$ANDROID_AVD_HOME"
image="system-images;android-26;google_apis;x86"
sdkmanager --install "emulator" "$image"
avdmanager create avd --force --name oreo --package "$image" --device pixel --path "$ANDROID_AVD_HOME/oreo.avd" <<< no
if [[ ! -s "$ANDROID_AVD_HOME/oreo.ini" ]]; then
  printf 'avd.ini.encoding=UTF-8\npath=%s/oreo.avd\ntarget=android-26\n' "$ANDROID_AVD_HOME" > "$ANDROID_AVD_HOME/oreo.ini"
fi
test -s "$ANDROID_AVD_HOME/oreo.avd/config.ini"
emu="$ANDROID_HOME/emulator/emulator"
launch=("$emu" -avd oreo -no-window -no-audio -no-boot-anim -no-snapshot -no-metrics -gpu swiftshader_indirect -cores 2)
if [[ ! -w /dev/kvm ]]; then
  sudo setfacl -m "u:$(id -un):rw" /dev/kvm
fi
adb start-server
"${launch[@]}" > "$RUNNER_TEMP/oreo.log" 2>&1 &
trap 'adb emu kill >/dev/null 2>&1 || true' EXIT
for i in {1..120}; do
  if [[ "$(adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" == 1 ]]; then break; fi
  if ! kill -0 "$!" 2>/dev/null; then tail -60 "$RUNNER_TEMP/oreo.log"; exit 1; fi
  sleep 2
done
[[ "$(adb shell getprop ro.build.version.sdk | tr -d '\r')" == 26 ]]
adb shell input keyevent 82
adb install -r build/outputs/apk/debug/*.apk
adb shell am start -W -n app.acoup/acoup.Main
sleep 3
adb shell uiautomator dump /sdcard/acoup.xml
adb shell cat /sdcard/acoup.xml > "$RUNNER_TEMP/screen.xml"
trap 'grep -o "text=\"[^\"]*\"" "$RUNNER_TEMP/screen.xml" || true' ERR
grep -q 'Choose image' "$RUNNER_TEMP/screen.xml" || { adb logcat -d -b crash; cat "$RUNNER_TEMP/screen.xml"; exit 1; }
tap() {
  local x y
  read -r x y < <(python3 - "$RUNNER_TEMP/screen.xml" "$1" <<'PY'
import re, sys, xml.etree.ElementTree as ET
button = next(n for n in ET.parse(sys.argv[1]).iter("node") if n.get("text","").startswith(sys.argv[2]))
x0, y0, x1, y1 = map(int, re.findall(r"\d+", button.attrib["bounds"]))
print((x0+x1)//2, (y0+y1)//2)
PY
  )
  adb shell input tap "$x" "$y"
  sleep 1
  adb shell uiautomator dump /sdcard/acoup.xml
  adb shell cat /sdcard/acoup.xml > "$RUNNER_TEMP/screen.xml"
}
tap 'Test tools'
grep -q 'Test reply .*Standard' "$RUNNER_TEMP/screen.xml"
tap Settings
grep -q 'Symbol duration .*1.5 ms' "$RUNNER_TEMP/screen.xml"
tap 'Symbol duration'
tap '1.75 ms'
grep -q 'Symbol duration .*1.75 ms' "$RUNNER_TEMP/screen.xml"
tap 'Symbol duration'
tap 'Auto · Fallback'
grep -q 'Symbol duration .*Auto' "$RUNNER_TEMP/screen.xml"
grep -q 'it uses 1.75 ms' "$RUNNER_TEMP/screen.xml"
grep -q 'Frequency .*Standard' "$RUNNER_TEMP/screen.xml"
tap Frequency
tap Quiet
grep -q 'Lower the volume' "$RUNNER_TEMP/screen.xml"
grep -q 'pretty special' "$RUNNER_TEMP/screen.xml"
adb shell input swipe 400 400 400 1000 350
sleep 1
adb shell uiautomator dump /sdcard/acoup.xml
adb shell cat /sdcard/acoup.xml > "$RUNNER_TEMP/screen.xml"
tap 'Mode ·'
tap Analog
grep -q 'Scan speed .*Balanced' "$RUNNER_TEMP/screen.xml"
tap 'Scan speed'
tap 'Fast ·'
grep -q 'Scan speed .*Fast' "$RUNNER_TEMP/screen.xml"
tap Receive
grep -q 'Start listening' "$RUNNER_TEMP/screen.xml"
tap Calibrate
grep -q 'Start receiver' "$RUNNER_TEMP/screen.xml"
grep -q 'Play speed test' "$RUNNER_TEMP/screen.xml"
grep -q 'Play quick test' "$RUNNER_TEMP/screen.xml"
echo "Calibration screen opened."
tap 'Play high band test'
grep -q 'Disconnect headphones' "$RUNNER_TEMP/screen.xml"
adb shell input keyevent 4
