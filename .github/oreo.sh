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
grep -q 'Choose image' "$RUNNER_TEMP/screen.xml" || { adb logcat -d -b crash; exit 1; }
echo "Acoup opened on Android 8.0."
