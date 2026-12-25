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

## Score on the test photos (2026-12-25)

| | photos | right | unclear | broad name | wrong |
|---|---|---|---|---|---|
| Rules at a5d72b0 | 757 | 54.6% | 26.9% | 5.2% | 13.3% |
| Learned weights | 757 | 75.4% | 15.1% | 2.4% | 7.1% |
| Rules at a5d72b0, simulated dim | 331 | 63.7% | 19.9% | 11.5% | 4.8% |
| Learned weights, simulated dim | 331 | 79.5% | 11.2% | 5.1% | 4.2% |

| Scene | Photos | Rules, right | Learned, right | Learned, broad | Learned, wrong |
|---|---|---|---|---|---|
| Sky | 26 | 88% | 100% | 0% | 0% |
| Food | 90 | 97% | 99% | 0% | 0% |
| Bird | 31 | 77% | 94% | 0% | 0% |
| Sport | 34 | 24% | 94% | 0% | 0% |
| Night sky | 13 | 92% | 92% | 0% | 0% |
| Document | 20 | 75% | 90% | 0% | 0% |
| Pet | 54 | 83% | 89% | 6% | 2% |
| Fireworks | 18 | 72% | 89% | 0% | 6% |
| Interior | 30 | 67% | 87% | 0% | 3% |
| Landscape | 11 | 36% | 82% | 0% | 9% |
| Animal | 17 | 35% | 76% | 12% | 0% |
| Plant or flower | 24 | 71% | 75% | 0% | 21% |
| Screen | 4 | 50% | 75% | 0% | 25% |
| Water | 26 | 62% | 73% | 0% | 15% |
| Person | 49 | 84% | 73% | 4% | 6% |
| Street | 51 | 0% | 69% | 4% | 4% |
| Event | 31 | 32% | 68% | 0% | 6% |
| Snow | 20 | 20% | 65% | 0% | 25% |
| Vehicle | 25 | 80% | 60% | 0% | 16% |
| Building | 81 | 49% | 58% | 0% | 7% |
| Group of people | 47 | 9% | 57% | 6% | 4% |
| Cityscape | 18 | 6% | 50% | 0% | 28% |
| Drink | 20 | 0% | 30% | 30% | 20% |
| Product | 17 | 6% | 24% | 0% | 41% |

Worse than the rules: Person (some become Group), Vehicle (some become Street) and Plant (more wrong names). Still weak:
Product, Drink and Cityscape. No test photo is only "General".

An interim table, learned from fewer recordings, was scored on 690 of these photos (75.5% right). Nothing was changed because
of that score or this one.

Limits: the light level is an estimate, the emulator is not an S25, motion is not simulated, Gemini Nano is not scored, and
some scenes have few test photos.
