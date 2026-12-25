#!/usr/bin/env bash
# Runs inside the CI emulator: plays the photos in $1 to the app's scene analysis and saves what it saw in $2.
set -euo pipefail
photos="$1"; out="$2"
pkg=com.s25studio.camera.debug
adb install -r "$(ls app/build/outputs/apk/debug/*.apk | head -1)"
adb install -r "$(ls app/build/outputs/apk/androidTest/debug/*.apk | head -1)"
adb shell rm -rf /data/local/tmp/scene-score
adb push "$photos" /data/local/tmp/scene-score > /dev/null
adb shell chmod -R a+rX /data/local/tmp/scene-score
adb logcat -c || true
# ML Kit's native code now and then crashes on the emulator; go on with the remaining photos.
resume=false
for run in 1 2 3 4 5 6; do
  adb shell am instrument -w -r -e class com.s25studio.camera.SceneScoreRecorder -e sceneScoreDir /data/local/tmp/scene-score \
    -e sceneScoreResume $resume "$pkg.test/androidx.test.runner.AndroidJUnitRunner" | tee instrument.txt
  if grep -q '^OK' instrument.txt || ! grep -q 'Process crashed' instrument.txt; then break; fi
  echo "run $run crashed; going on after the last recorded photo"
  resume=true
done
adb exec-out run-as "$pkg" cat files/scene-score.jsonl | grep '}$' > "$out"
wc -l "$out"
if ! grep -q '^OK' instrument.txt; then adb logcat -d | grep -E 'AndroidRuntime|TestRunner|SceneModels|mlkit|MlKit' | tail -60; exit 1; fi
