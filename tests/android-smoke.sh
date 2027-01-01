#!/usr/bin/env bash
set -eu
test -s VOX.apk
adb start-server
adb wait-for-device
adb logcat -c
adb install -r VOX.apk
# Grant the optional Android 13+ notification permission in CI so the
# system permission sheet cannot cover the app during automated checks.
adb shell pm grant com.botcore.vox android.permission.POST_NOTIFICATIONS || true
adb shell am force-stop com.botcore.vox
adb shell am start -n com.botcore.vox/.MainActivity
# Deliberately tap the hidden bottom-dock region immediately after
# launch, before waiting for the app process or WebView readiness.
adb shell input tap 160 1700
adb shell input tap 360 1700
adb shell input tap 540 1700
adb shell input tap 720 1700
adb shell input tap 920 1700
adb shell input tap 540 1780
adb shell input tap 360 1780
adb shell input tap 720 1780
for i in $(seq 1 45); do pid="$(adb shell pidof com.botcore.vox | tr -d '\r')"; if [ -n "$pid" ]; then echo "$pid" > "$RUNNER_TEMP/vox-first-start.pid"; break; fi; sleep 2; done
adb shell pidof com.botcore.vox > "$RUNNER_TEMP/vox-first-start.pid"
# Repeat taps while startup may still be settling.
sleep 8
adb shell pidof com.botcore.vox > "$RUNNER_TEMP/vox-after-bottom-taps.pid"
# Exercise all five dock positions repeatedly after readiness as well.
for round in 1 2 3 4 5 6; do
  adb shell input tap 160 1700
  adb shell input tap 360 1700
  adb shell input tap 540 1700
  adb shell input tap 720 1700
  adb shell input tap 920 1700
done
sleep 3
adb shell pidof com.botcore.vox > "$RUNNER_TEMP/vox-after-navigation-stress.pid"
adb logcat -d -v time -t 6000 > "$RUNNER_TEMP/vox-first-start-logcat.txt"
echo "===== FIRST START PROCESS ====="
cat "$RUNNER_TEMP/vox-first-start.pid"
echo "===== AFTER BOTTOM TAPS PROCESS ====="
cat "$RUNNER_TEMP/vox-after-bottom-taps.pid"
echo "===== FIRST START AND BOTTOM TAP DIAGNOSTICS ====="
grep -Ei -C 4 "FATAL EXCEPTION|Fatal signal|AndroidRuntime|am_crash|am_anr|ANR in com.botcore.vox|Input dispatching timed out|Process: com.botcore.vox|UnsatisfiedLinkError|E chromium|E WebView|com.botcore.vox" "$RUNNER_TEMP/vox-first-start-logcat.txt" | tail -n 300 || true
if grep -Eq "FATAL EXCEPTION|Fatal signal|UnsatisfiedLinkError|ANR in com.botcore.vox|Input dispatching timed out.*com.botcore.vox" "$RUNNER_TEMP/vox-first-start-logcat.txt"; then exit 1; fi
adb shell am force-stop com.botcore.vox
adb shell am start -n com.botcore.vox/.MainActivity
adb shell input tap 160 1700
adb shell input tap 360 1700
adb shell input tap 540 1700
adb shell input tap 720 1700
adb shell input tap 920 1700
for i in $(seq 1 45); do pid="$(adb shell pidof com.botcore.vox | tr -d '\r')"; if [ -n "$pid" ]; then echo "$pid" > "$RUNNER_TEMP/vox-second-start.pid"; break; fi; sleep 2; done
adb shell pidof com.botcore.vox > "$RUNNER_TEMP/vox-second-start.pid"
adb logcat -d -v time -t 4000 > "$RUNNER_TEMP/vox-second-start-logcat.txt"
echo "===== SECOND START PROCESS ====="
cat "$RUNNER_TEMP/vox-second-start.pid"
echo "===== SECOND START DIAGNOSTICS ====="
grep -Ei -C 4 "FATAL EXCEPTION|Fatal signal|AndroidRuntime|am_crash|am_anr|ANR in com.botcore.vox|Input dispatching timed out|Process: com.botcore.vox|UnsatisfiedLinkError|E chromium|E WebView|com.botcore.vox" "$RUNNER_TEMP/vox-second-start-logcat.txt" | tail -n 300 || true
if grep -Eq "FATAL EXCEPTION|Fatal signal|UnsatisfiedLinkError|ANR in com.botcore.vox|Input dispatching timed out.*com.botcore.vox" "$RUNNER_TEMP/vox-second-start-logcat.txt"; then exit 1; fi
echo "VOX cold start, bottom-panel taps and second launch passed on Android API 35 emulator."
python3 tests/android-ui.py
