#!/usr/bin/env bash
# Runs inside the emulator: instrumented tests, then cold-start timing and a monkey stress test.
# Results are written to files and flags in $GITHUB_ENV; the next workflow step reports them.
set -u
PKG=com.s25studio.camera.debug

./gradlew --no-daemon :app:connectedDebugAndroidTest || echo "INSTRUMENTED_FAILED=1" >> "$GITHUB_ENV"
adb shell settings put system font_scale 1.0

./gradlew --no-daemon :app:installDebug
adb shell pm grant "$PKG" android.permission.CAMERA

echo "Cold start (3 runs):"
for i in 1 2 3; do
  adb shell am force-stop "$PKG"; sleep 2
  adb shell am start -W -n "$PKG/com.s25studio.camera.MainActivity" | grep -E "TotalTime|WaitTime" | tee -a startup.txt
done

echo "Monkey stress test (3000 random events, fixed seed):"
adb shell monkey -p "$PKG" --pct-syskeys 0 --pct-appswitch 5 --throttle 40 -s 2512 -v 3000 > monkey.txt 2>&1 || true
tail -n 30 monkey.txt
if grep -qE "// CRASH|// NOT RESPONDING|ANR in" monkey.txt; then echo "MONKEY_FAILED=1" >> "$GITHUB_ENV"; fi
exit 0
