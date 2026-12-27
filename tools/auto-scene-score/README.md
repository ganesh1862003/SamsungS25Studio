# Auto Scene score

How often Auto Scene names the right scene in openly licensed photos, and the tool that learns its weights.

| | photos | from | used for |
|---|---|---|---|
| `manifest.csv` | 1,017, plus 381 simulated dim copies | Open Images V7 test set | learning |
| `manifest-2.csv`, `learn-` sets | 1,006, plus dim copies | Open Images V7 validation set | learning |
| `manifest-2.csv`, `test-` sets | 1,011, plus dim copies | public domain photos from Wikimedia Commons and iNaturalist (PD12M list) | scoring, and choosing settings; learning since `scene_v2` |
| `manifest-2.csv`, `fresh-` sets | 1,066, plus 247 dim copies | public domain photos (other PD12M photos) | scoring `scene_v1`; learning since `scene_v2` |
| `manifest-2.csv`, `round3-` sets | 1,255, plus 273 dim copies | public domain photos (PD12M) and unused Open Images test and validation photos | **scoring only**, for `scene_v2` |

`exact` is the scene (or scenes) in the photo and `light` the light level, both judged by eye before any scores were seen.
`accept` is an older, more generous list that also took broad names. `credits.csv` and `sources-2.csv` have the pages, licences
and, where known, authors. The photos are never committed.

1. The "Auto Scene score" workflow plays each photo to the app's real `SceneAnalyzer` on an emulator (`SceneScoreRecorder`)
   and commits what the models saw to `observations-3.jsonl.gz`. It only records photos that have no recording yet, so delete
   that file first after a model change. `observations.jsonl.gz` and `observations-2.jsonl.gz` have the learning photos for
   `learn.py`, and what the app saw before it had its own scene model (`tools/scene-model`).
2. Score the app on those recordings, with no emulator:

       mkdir -p /tmp/obs && zcat tools/auto-scene-score/observations-3.jsonl.gz > /tmp/obs/o.jsonl
       S25_SCENE_OBS=/tmp/obs S25_SCENE_OUT=/tmp/scenes.csv S25_SCENE_MANIFEST=$PWD/tools/auto-scene-score/manifest-2.csv \
         ./gradlew -Ps25.jvmOnly=true :engine:director:test --tests '*SceneScoreTest'
       python3 tools/auto-scene-score/report.py /tmp/scenes.csv         # the first 757 photos
       python3 tools/auto-scene-score/report.py /tmp/scenes.csv --new   # the 254 added later
       python3 tools/auto-scene-score/report.py /tmp/scenes.csv --fresh # the 1,066 fresh ones
       python3 tools/auto-scene-score/report.py /tmp/scenes.csv --round3 # the 1,255 newest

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

## Score on the round3 photos (2026-12-27)

The `round3-` photos were labelled by eye before any model saw them, and used for nothing but this score. They have extra skies,
parties and everyday products, and faces, food, travel, nature and the moon. A quarter are Open Images test and validation photos, by
photographers whose photos were not learned from; the rest are PD12M. Both rows are what the app's own `SceneAnalyzer` saw.

| | right | unclear | broad name | wrong |
|---|---|---|---|---|
| Model in preview.46 | 84.0% | 12.1% | 0.6% | 3.3% |
| **New model** | **90.3%** | 6.9% | 0.7% | 2.2% |
| Preview.46, 273 simulated dim | 79.5% | 16.5% | 2.2% | 1.8% |
| **New model**, simulated dim | **86.8%** | 10.3% | 1.8% | 1.1% |

| Scenes (right) | photos | before | now |
|---|---|---|---|
| Sky, sunrise, sunset | 129 | 88% | 95% |
| Parties and celebrations | 159 | 72% | 81% |
| Concerts and stages | 61 | 79% | 85% |
| Everyday products | 76 | 79% | 92% |
| Museum pieces | 41 | 32% | 95% |
| Selfies and faces | 78 | 100% | 100% |
| Food | 41 | 98% | 100% |
| Travel: sights, streets, cities | 156 | 90% | 90% |
| Nature | 147 | 93% | 95% |
| Moon and stars | 47 | 74% | 72% |
| Other people | 47 | 94% | 89% |
| Groups | 52 | 87% | 90% |
| Snow | 21 | 86% | 90% |

A small moon in a black frame stays "unclear": the "too dark to recognise" rule runs before the model is asked. The model also
calls a covered lens a night sky, so that rule can't simply go.

## Score on the fresh photos (2026-12-26)

The `fresh-` photos were labelled by eye before any model saw them, and used for nothing but this score. Both rows are what the
app's own `SceneAnalyzer` saw on the emulator.

| | photos | right | unclear | broad name | wrong |
|---|---|---|---|---|---|
| Learned weights (preview.38) | 1,066 | 68.1% | 21.5% | 2.6% | 7.8% |
| With the scene model | 1,066 | 82.0% | 12.6% | 0.9% | 4.5% |
| Learned weights, simulated dim | 247 | 59.1% | 26.3% | 4.9% | 9.7% |
| With the scene model, simulated dim | 247 | 72.9% | 19.8% | 1.2% | 6.1% |

| Scene | Photos | Before, right | Now, right | Before, wrong | Now, wrong |
|---|---|---|---|---|---|
| Sport | 40 | 88% | 98% | 2% | 2% |
| Street | 68 | 82% | 97% | 1% | 0% |
| Animal | 19 | 79% | 95% | 0% | 0% |
| Person | 78 | 92% | 95% | 3% | 1% |
| Food | 52 | 94% | 94% | 0% | 2% |
| Building | 130 | 70% | 93% | 7% | 2% |
| Bird | 12 | 92% | 92% | 0% | 0% |
| Interior | 44 | 73% | 89% | 0% | 0% |
| Fireworks | 9 | 78% | 89% | 0% | 0% |
| Pet | 28 | 82% | 89% | 7% | 0% |
| Night sky | 8 | 88% | 88% | 0% | 0% |
| Water | 43 | 88% | 86% | 2% | 2% |
| Vehicle | 48 | 81% | 83% | 2% | 0% |
| Text document | 37 | 73% | 81% | 3% | 3% |
| General | 10 | 50% | 80% | 30% | 20% |
| Group | 45 | 69% | 80% | 7% | 4% |
| Landscape | 45 | 62% | 78% | 16% | 7% |
| Plant | 30 | 77% | 77% | 10% | 17% |
| Cityscape | 74 | 55% | 77% | 8% | 5% |
| Drink | 55 | 40% | 76% | 18% | 7% |
| Event | 27 | 63% | 74% | 0% | 7% |
| Snow | 39 | 49% | 72% | 13% | 5% |
| Sky | 14 | 79% | 71% | 7% | 0% |
| Product | 106 | 25% | 46% | 25% | 14% |
| Screen | 5 | 20% | 40% | 20% | 40% |

## Before the scene model: score on the test photos (2026-12-25)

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
