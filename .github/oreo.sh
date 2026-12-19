#!/usr/bin/env bash
set -euo pipefail
export PATH="$ANDROID_HOME/cmdline-tools/latest/bin:$ANDROID_HOME/platform-tools:$PATH"
image="system-images;android-26;google_apis;x86"
sdkmanager --install "emulator" "$image"
echo no | avdmanager create avd --force --name oreo --package "$image" >/dev/null
emu="$ANDROID_HOME/emulator/emulator"
launch=("$emu" -avd oreo -no-window -no-audio -no-boot-anim -no-snapshot -no-metrics -gpu swiftshader_indirect -cores 2)
if [[ ! -w /dev/kvm ]]; then
  launch=(sudo -u "$(id -un)" -g "$(stat -c %G /dev/kvm)" env "HOME=$HOME" "ANDROID_HOME=$ANDROID_HOME" "${launch[@]}")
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
adb install -r build/outputs/apk/debug/*.apk
adb shell am start -W -n app.acoup/acoup.Main
sleep 3
adb shell uiautomator dump /sdcard/acoup.xml
adb shell cat /sdcard/acoup.xml > "$RUNNER_TEMP/screen.xml"
grep -q 'Choose image' "$RUNNER_TEMP/screen.xml" || { adb logcat -d -b crash; exit 1; }
echo "Acoup opened on Android 8.0."
