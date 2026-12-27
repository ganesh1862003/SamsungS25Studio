#!/usr/bin/env bash
# Runs inside the emulator: instrumented tests, then cold-start timing and a monkey stress test.
# Results are written to files and flags in $GITHUB_ENV; the next workflow step reports them.
set -u
PKG=com.s25studio.camera.debug

./gradlew --no-daemon :app:connectedDebugAndroidTest || echo "INSTRUMENTED_FAILED=1" >> "$GITHUB_ENV"
adb shell settings put system font_scale 1.0
# Real screenshots taken by UiStandardsTest (system bars, sheets, keyboard).
adb pull /sdcard/Download/s25shots emulator-shots || true

./gradlew --no-daemon :app:installDebug
adb shell pm grant "$PKG" android.permission.CAMERA

echo "Cold start (3 runs):"
for i in 1 2 3; do
  adb shell am force-stop "$PKG"; sleep 2
  adb shell am start -W -n "$PKG/com.s25studio.camera.MainActivity" | grep -E "TotalTime|WaitTime" | tee -a startup.txt
done

# Three seeds: a freeze that depends on timing is easy to miss with one.
: > monkey.txt
for seed in 2512 77 4096; do
  echo "Monkey stress test (3000 random events, seed $seed):"
  adb shell monkey -p "$PKG" --pct-syskeys 0 --throttle 40 -s "$seed" -v 3000 > "monkey-$seed.txt" 2>&1 || true
  tail -n 4 "monkey-$seed.txt"
  cat "monkey-$seed.txt" >> monkey.txt
  # Only this app counts: the emulator's own launcher sometimes stops responding under load.
  if grep -E "// CRASH|// NOT RESPONDING|ANR in" "monkey-$seed.txt" | grep -q "$PKG"; then
    echo "MONKEY_FAILED=1" >> "$GITHUB_ENV"
    # Say what the app was doing, so the log alone is enough to find the cause.
    echo "Last events:"; grep -E "^:Sending|Switch" "monkey-$seed.txt" | tail -n 8
    adb root > /dev/null 2>&1; adb wait-for-device; sleep 2
    trace=$(adb shell 'ls -t /data/anr/ 2>/dev/null | head -1' | tr -d '\r')
    if [ -n "$trace" ]; then
      adb pull "/data/anr/$trace" anr.txt > /dev/null 2>&1
      echo "Main thread ($trace):"; grep -m1 -A70 '^"main"' anr.txt
      echo "Threads in app code:"; grep -E '^"|at com\.s25studio|held by|waiting to lock' anr.txt | grep -B1 -E 'com\.s25studio|held by|waiting to lock' | head -n 120
      echo "CPU:"; adb logcat -d -s ActivityManager:E | grep -A25 "ANR in $PKG" | tail -n 40
    fi
    adb unroot > /dev/null 2>&1; adb wait-for-device
  fi
  adb shell am force-stop "$PKG"; sleep 2
done
exit 0
