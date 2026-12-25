# Auto Scene score

How often Auto Scene names the right scene in openly licensed photos, and the tool that learns its weights.

| | photos | from | used for |
|---|---|---|---|
| `manifest.csv` | 1,017, plus 381 simulated dim copies | Open Images V7 test set | learning |
| `manifest-2.csv`, `learn-` sets | 1,006, plus dim copies | Open Images V7 validation set | learning |
| `manifest-2.csv`, `test-` sets | 1,011, plus dim copies | public domain photos from Wikimedia Commons and iNaturalist (PD12M list) | **scoring only** |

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
       python3 tools/auto-scene-score/report.py /tmp/scenes.csv         # the first 757 photos
       python3 tools/auto-scene-score/report.py /tmp/scenes.csv --new   # the 254 added later

   Only the exact scene counts as right. A broad name, such as Animal for a cat, has its own column.

## Learned weights

`learn.py write` learns `SceneWeightsTable.kt` from the learning photos and never reads the `test-` ones. `learn.py choose`
compares settings by cross-validation inside the learning photos. Don't tune against the `test-` photos.

- No scene has a head start, so a scene that is common in the photo set gets no advantage.
- Faces and people pixels can only speak for Person and Group, and one or two faces are always Person.
- The rules keep their answer when they are sure (60% or more) of a vehicle or a plant.
- The hand-written rules stay as one more voice, and their discounts (vehicle parts in dim light, a car's windscreen,
  outdoor scenes indoors) still apply, because the phone's own mistakes are not in these photos.
- `SceneWeightsTest` fails when a scene was not learned.

After changing `subjectKeywords` or `features()`, run `learn.py write` again.

## Score on the test photos (2026-12-25)

| | photos | right | unclear | broad name | wrong |
|---|---|---|---|---|---|
| Rules at a5d72b0 | 1,011 | 53.7% | 27.0% | 5.3% | 13.9% |
| Learned weights | 1,011 | 75.8% | 14.2% | 2.9% | 7.1% |
| Rules at a5d72b0, simulated dim | 396 | 62.9% | 18.9% | 13.9% | 4.3% |
| Learned weights, simulated dim | 396 | 78.3% | 10.9% | 6.8% | 4.0% |

| Scene | Photos | Rules, right | Learned, right | Rules, wrong | Learned, wrong |
|---|---|---|---|---|---|
| Food | 91 | 97% | 99% | 1% | 0% |
| Sky | 26 | 88% | 96% | 0% | 0% |
| Bird | 31 | 77% | 94% | 3% | 0% |
| Night sky | 13 | 92% | 92% | 0% | 0% |
| Document | 20 | 75% | 90% | 0% | 0% |
| Sport | 37 | 22% | 89% | 0% | 0% |
| Pet | 54 | 83% | 89% | 0% | 2% |
| Interior | 35 | 66% | 86% | 0% | 6% |
| Fireworks | 18 | 72% | 83% | 22% | 6% |
| Vehicle | 72 | 89% | 82% | 3% | 4% |
| Person | 87 | 84% | 82% | 0% | 6% |
| Water | 28 | 61% | 79% | 14% | 11% |
| Street | 91 | 2% | 77% | 36% | 4% |
| Landscape | 12 | 33% | 75% | 50% | 8% |
| Screen | 4 | 50% | 75% | 0% | 0% |
| Animal | 19 | 32% | 74% | 0% | 0% |
| Plant or flower | 65 | 66% | 66% | 6% | 12% |
| Event | 35 | 29% | 66% | 34% | 9% |
| Building | 123 | 46% | 63% | 35% | 11% |
| Group of people | 74 | 12% | 61% | 0% | 5% |
| Snow | 20 | 20% | 55% | 65% | 30% |
| Cityscape | 19 | 5% | 42% | 53% | 26% |
| Drink | 20 | 0% | 30% | 5% | 25% |
| Product | 17 | 6% | 24% | 41% | 47% |

Broad names are not shown per scene. Photos wrongly named Vehicle fell from 45 to 5, and wrongly named Person from 40 to 7.

The first 757 photos score 77.7% right, and the 254 in the `test-new-` sets 70.1% (rules: 54.6% and 51.2%). The second set was
added because the first score showed Person, Vehicle and Plant getting worse, so it is mostly people, vehicles, buildings,
plants and streets. Its score then showed that the learning photos had hardly any trains, buses or trucks, and 213 learning
photos were added. No test photo was ever learned from, but both sets have now guided what to improve. Use new photos next time.

Still worse than the rules: Vehicle by 7 points, Person by 2, and more wrong names for plants. Still weak: Product, Drink and
Cityscape. No test photo is only "General".

Limits: the light level is an estimate, the emulator is not an S25, motion is not simulated, Gemini Nano is not scored, and
some scenes have few test photos.
