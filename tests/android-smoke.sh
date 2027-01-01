#!/usr/bin/env bash
set -eu
test -s VOX.apk
adb start-server
adb wait-for-device
# Keep the Pixel 2 layout in dp with a smaller framebuffer on CPU-only runners.
adb shell wm size 720x1280
adb shell wm density 280
adb shell settings put secure show_ime_with_hard_keyboard 1
adb logcat -c
mkdir -p vox-screens
adb logcat -v time AndroidRuntime:E ActivityManager:W chromium:E '*:S' > "$RUNNER_TEMP/vox-runtime.log" &
logger=$!
diagnose() {
  result=$?
  if [ "$result" -ne 0 ]; then
    echo "VOX Android check stopped at line $1 (status $result)"
    free -m
    cat /sys/fs/cgroup/memory.events || true
    tail -n 120 "$RUNNER_TEMP/vox-runtime.log" || true
    timeout 10 adb logcat -d -b crash -t 90 || true
    timeout 10 adb shell dumpsys activity exit-info com.botcore.vox | head -n 60 || true
    timeout 10 adb exec-out screencap -p > vox-screens/stopped.png || true
  fi
  kill "$logger" 2>/dev/null || true
}
trap 'diagnose $LINENO' EXIT
adb install -r VOX.apk
# Grant the optional Android 13+ notification permission in CI so the
# system permission sheet cannot cover the app during automated checks.
adb shell pm grant com.botcore.vox android.permission.POST_NOTIFICATIONS || true
adb shell am force-stop com.botcore.vox
# Capture the first available frame in parallel. Never require the app to hold its intro for CI.
(
  if timeout 20 adb logcat -m 1 -e sphere-first-frame -v raw -s VOX-Boot:I > /dev/null; then
    # Android publishes the drawn buffer to SurfaceFlinger after onDraw.
    sleep .35
    adb exec-out screencap -p > vox-screens/00-startup.png
    sleep .35
    adb exec-out screencap -p > vox-screens/00a-loading.png
  fi
) &
capture_pid=$!
adb shell am start -n com.botcore.vox/.MainActivity
# Deliberately tap the hidden bottom-dock region immediately after
# launch, before waiting for the app process or WebView readiness.
adb shell input tap 107 1133
adb shell input tap 240 1133
adb shell input tap 360 1133
adb shell input tap 480 1133
adb shell input tap 613 1133
adb shell input tap 360 1187
adb shell input tap 240 1187
adb shell input tap 480 1187
for i in $(seq 1 45); do pid="$(adb shell pidof com.botcore.vox | tr -d '\r')"; if [ -n "$pid" ]; then echo "$pid" > "$RUNNER_TEMP/vox-first-start.pid"; break; fi; sleep 2; done
adb shell pidof com.botcore.vox > "$RUNNER_TEMP/vox-first-start.pid"
# Repeat taps while startup may still be settling.
for i in $(seq 1 30); do
  if adb logcat -d -v raw -s VOX-Boot:I | grep -Fxq 'ready'; then break; fi
  sleep .5
done
sleep .5
echo "Checking first launch"
adb shell pidof com.botcore.vox > "$RUNNER_TEMP/vox-after-bottom-taps.pid"
adb exec-out screencap -p > vox-screens/00b-after-launch.png
# Exercise all five dock positions repeatedly after readiness as well.
for round in 1 2 3 4 5 6; do
  echo "Dock tap round $round"
  adb shell input tap 107 1133
  adb shell input tap 240 1133
  adb shell input tap 360 1133
  adb shell input tap 480 1133
  adb shell input tap 613 1133
done
sleep 3
adb shell pidof com.botcore.vox > "$RUNNER_TEMP/vox-after-navigation-stress.pid"
wait "$capture_pid" || true
adb logcat -d -v threadtime -s VOX-Boot:I > vox-screens/boot.log
grep -F 'ready' vox-screens/boot.log
adb shell dumpsys gfxinfo com.botcore.vox > vox-screens/frames-startup.txt
adb shell dumpsys meminfo com.botcore.vox > vox-screens/memory-startup.txt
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
adb shell input tap 107 1133
adb shell input tap 240 1133
adb shell input tap 360 1133
adb shell input tap 480 1133
adb shell input tap 613 1133
for i in $(seq 1 45); do pid="$(adb shell pidof com.botcore.vox | tr -d '\r')"; if [ -n "$pid" ]; then echo "$pid" > "$RUNNER_TEMP/vox-second-start.pid"; break; fi; sleep 2; done
adb shell pidof com.botcore.vox > "$RUNNER_TEMP/vox-second-start.pid"
adb logcat -d -v time -t 4000 > "$RUNNER_TEMP/vox-second-start-logcat.txt"
echo "===== SECOND START PROCESS ====="
cat "$RUNNER_TEMP/vox-second-start.pid"
echo "===== SECOND START DIAGNOSTICS ====="
grep -Ei -C 4 "FATAL EXCEPTION|Fatal signal|AndroidRuntime|am_crash|am_anr|ANR in com.botcore.vox|Input dispatching timed out|Process: com.botcore.vox|UnsatisfiedLinkError|E chromium|E WebView|com.botcore.vox" "$RUNNER_TEMP/vox-second-start-logcat.txt" | tail -n 300 || true
if grep -Eq "FATAL EXCEPTION|Fatal signal|UnsatisfiedLinkError|ANR in com.botcore.vox|Input dispatching timed out.*com.botcore.vox" "$RUNNER_TEMP/vox-second-start-logcat.txt"; then exit 1; fi
echo "VOX cold start, bottom-panel taps and second launch passed on Android API 35 emulator."
result=0
python3 tests/android-ui.py || result=1
python3 tests/search-android/run.py || result=1
exit "$result"
