# Auto Scene score

How often Auto Scene names the right scene in openly licensed photos, and the tool that learns its weights.

| | photos | from | used for |
|---|---|---|---|
| `manifest.csv` | 1,017, plus 381 simulated dim copies | Open Images V7 test set | learning |
| `manifest-2.csv`, `learn-` sets | 793, plus dim copies | Open Images V7 validation set | learning |
| `manifest-2.csv`, `test-` sets | 757, plus dim copies | public domain photos from Wikimedia Commons and iNaturalist (PD12M list) | **scoring only** |

`exact` is the scene (or scenes) in the photo and `light` the light level, both judged by eye before any scores were seen.
`accept` is an older, more generous list that also took broad names. `credits.csv` and `sources-2.csv` have the pages, licences
and, where known, authors. The photos are never committed.

1. The "Auto Scene score" workflow plays each photo to the app's real `SceneAnalyzer` on an emulator (`SceneScoreRecorder`)
   and commits what the models saw to `observations-2.jsonl.gz`. It only records photos that have no recording yet, so delete
   that file first after a model change. `observations.jsonl.gz` has the photos of `manifest.csv`.
2. Score the app on those recordings, with no emulator:

       mkdir -p /tmp/obs && zcat tools/auto-scene-score/observations-2.jsonl.gz > /tmp/obs/o.jsonl
       S25_SCENE_OBS=/tmp/obs S25_SCENE_OUT=/tmp/scenes.csv S25_SCENE_MANIFEST=$PWD/tools/auto-scene-score/manifest-2.csv \
         ./gradlew -Ps25.jvmOnly=true :engine:director:test --tests '*SceneScoreTest'
       python3 tools/auto-scene-score/report.py /tmp/scenes.csv

   Only the exact scene counts as right. A broad name, such as Animal for a cat, has its own column.

## Learned weights

`learn.py write` learns `SceneWeightsTable.kt` from the learning photos and never reads the `test-` ones. `learn.py choose`
compares settings by cross-validation inside the learning photos. Don't tune against the `test-` photos.

- No scene has a head start, so a scene that is common in the photo set gets no advantage.
- Faces and people pixels can only speak for Person and Group.
- The hand-written rules stay as one more voice, and their discounts (vehicle parts in dim light, a car's windscreen,
  outdoor scenes indoors) still apply, because the phone's own mistakes are not in these photos.
- `SceneWeightsTest` fails when a scene was not learned.

After changing `subjectKeywords` or `features()`, run `learn.py write` again.

SCORE_HERE

Limits: the light level is an estimate, the emulator is not an S25, motion is not simulated, Gemini Nano is not scored, and
some scenes have few test photos.
