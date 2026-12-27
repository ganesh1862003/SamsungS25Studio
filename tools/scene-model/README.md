# The app's own scene model

`app/src/main/assets/models/scene_v2.onnx` names what the camera is looking at: one probability for each of the app's 25
scenes (`SubjectType`). It runs on the phone, several times a second, on the live preview.

- Network: MobileNetV3-Large (4.2 million weights), 224 x 224 RGB. Started from timm's `mobilenetv3_large_100.miil_in21k`
  weights (Apache License 2.0).
- Input: the upright preview frame, whole, squeezed into a square, values 0 to 1. `SceneModelInput` does this in the app.
- Trained on this camera's scene list, not on general image classes.

## How it was made

1. **Labels by eye.** The learning photos of `tools/auto-scene-score` (`manifest.csv` and the `learn-` sets).
2. **More photos.** `pool.py` picks 16,650 openly licensed photos (CC BY 2.0) from the Open Images V7 training set, with extra
   for scenes the app was weak at. `credits.csv.gz` lists every photo, its author and licence. The photos are never committed.
3. **Teachers.** `features.py` and `teacher.py`: three larger image models, taught by the photos labelled by eye, sort the
   pool together. They are used only for training and are not in the app.
4. **Training.** `cache.py` then `train.py`: the small network learns from the labels and from the teachers' answers, with
   changes that look like phone frames (other framing, dim light, noise, colour casts, blur).
5. **Export.** `export.py` writes the ONNX file and checks that it answers like the original.

## Second version (2026-12-27)

`scene_v1` called products "general", parties "group" and sunsets "water" or "building". For `scene_v2`:

- `pool2.py` adds 7,000 photos of parties, skies, everyday things and snow. What people had verified in those photos
  (Open Images labels such as Party or Sunset) tips the teachers' balance in `teacher.py`.
- The `test-` photos and two thirds of the `fresh-` ones, labelled by eye, are now learned from. The other third chose the settings.
- `train.py` goes on from the weights of `scene_v1` for 6 more rounds (`--init`).

For the next version, `test-` and `fresh-` photos can't be used for scoring any more. The `round3-` photos gave the final score of
`scene_v2` and were used for nothing else.

## Running it again

Python 3 with torch, timm, scikit-learn, onnx, onnxruntime and pillow. In an empty work folder, with this folder on `PYTHONPATH`:

    python3 <repo>/tools/auto-scene-score/fetch.py <repo>/tools/auto-scene-score/manifest.csv lab      # and manifest-2.csv
    python3 pool.py && python3 pool2.py   # needs cls.csv, pos.csv and trainimg.csv, and for the second pos2.csv, made from the Open Images V7 class, label and image lists
    python3 features.py mobilenetv3_large_100.miil_in21k vit_xsmall_patch16_clip_224.tinyclip_yfcc15m mobilenetv4_conv_medium.e250_r384_in12k
    python3 teacher.py mobilenetv3_large_100 vit_xsmall_patch16_clip_224 mobilenetv4_conv_medium
    python3 cache.py && python3 train.py --out scene && python3 export.py scene.pt scene_v3.onnx

Give a new model a new file name and change `SceneModels.SCENE_ASSET`, because phones keep a copy under the old name, and add the old name to
`OLD_ASSETS` so that the copy is removed. Then
delete `tools/auto-scene-score/observations-3.jsonl.gz` and run the "Auto Scene score" workflow to score the app with it.
