# Auto Scene score

How often Auto Scene names the right scene, measured on 1,017 openly licensed photos in 37 groups, plus 381
simulated dim, zoomed-in versions of the food, table, object and vehicle photos.

1. `manifest.csv`: photo ids from the Open Images V7 test set, the scenes that count as right, and a light level.
   Both were judged by eye before any scores were seen. `credits.csv` has authors and pages; Open Images lists every photo as CC BY 2.0.
   The photos are never committed.
2. The "Auto Scene score" workflow plays each photo to the app's real `SceneAnalyzer` on an emulator
   (`SceneScoreRecorder`) and commits what the models saw to `observations.jsonl.gz`.
   `observations-preview.36.jsonl.gz` is the same for preview.36, without the dim versions.
3. Score the rules on those recordings, with no emulator:

       mkdir -p /tmp/obs && zcat tools/auto-scene-score/observations.jsonl.gz > /tmp/obs/o.jsonl
       S25_SCENE_OBS=/tmp/obs S25_SCENE_OUT=/tmp/scenes.csv S25_SCENE_MANIFEST=$PWD/tools/auto-scene-score/manifest.csv \
         ./gradlew -Ps25.jvmOnly=true :engine:director:test --tests '*SceneScoreTest'
       python3 tools/auto-scene-score/report.py /tmp/scenes.csv

Limits: the light level is an estimate, the emulator is not an S25, motion is not simulated, and Gemini Nano is not scored.

## Learned weights

`learn.py write OBS.jsonl` learns the label weights in `SceneWeightsTable.kt` from about 70% of the photos. The rest
(`held-out.txt`, split by photographer, each photo together with its dim version) are never learned from. Quote only their
score, and don't tune against them. `learn.py choose` compares settings by cross-validation inside the learning photos.
The hand-written rules stay as one more voice, and their vehicle and indoor discounts still apply.

| Held-out photos | right | unclear | wrong |
|---|---|---|---|
| 323 photos, rules only (a5d72b0) | 67.5% | 24.1% | 8.4% |
| 323 photos, learned weights | 86.1% | 8.0% | 5.9% |
| 120 dim versions, rules only | 56.7% | 36.7% | 6.7% |
| 120 dim versions, learned weights | 83.3% | 10.8% | 5.8% |

After changing `subjectKeywords` or `features()`, run `learn.py write` again.
