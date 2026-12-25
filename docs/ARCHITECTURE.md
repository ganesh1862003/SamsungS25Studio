# Architecture

## Principles

- **The capability model comes first.** `CapabilityProbe` reads every `CameraCharacteristics` value, including physical cameras behind the logical back camera, into `DeviceCapabilities`. Modes, presets, Pro controls and the Director all decide what to offer from that model. Nothing is hardcoded for the S25.
- **Pure engines, thin Android layer.** All imaging, colour, exposure, preset and Director logic lives in plain Kotlin/JVM modules with unit tests. The `app` module does I/O, camera control and UI.
- **One colour pipeline.** The live preview (GPU 3D LUT), the capture processing and the editor all render through the same `GlobalGrade` → `ColorPipeline` path, so what you see is what you save.
- **Non-destructive.** Captures keep the untouched camera JPEG in app-private storage. Edits are an `EditRecipe` (JSON) in Room and are rendered on demand.

## Module graph

```
app ──► engine/director ──► engine/preset ──► engine/imaging ──► engine/color ──► core/model
                     └──► engine/exposure ─────────────────────────────────────┘
```

## App layers (MVVM)

| Layer | Classes |
|---|---|
| UI (Compose, Material 3) | `S25Root` (nav), `CameraScreen` + `CameraPanels`, `PresetsScreen`, `LooksScreen`, `EditorScreen`, `LibraryScreen`, `SettingsScreen`, `S25Theme` (Galaxy Native / Studio Pro × dark/light) |
| ViewModels | `CameraViewModel`, `PresetsViewModel`, `EditorViewModel`, `LibraryViewModel`, `SettingsViewModel` (activity-scoped through `GraphViewModelFactory`) |
| Camera | `CameraController` (CameraX use cases + Camera2Interop for manual sensor, Kelvin WB, focus distance, NR/edge, OIS), `SceneAnalyzer` (frame stats every frame, ML Kit every 400 ms), `MotionSensor`, `LutPreviewEffect` (GLES3 `SurfaceProcessor`) |
| Processing | `CapturePipeline` (drive modes, stacking, HDR, panorama, save), `Exporter`, `SubjectSegmenter`, `BitmapIO`, `PhotoAi` (Gemini Nano through ML Kit GenAI) |
| Data | Room (`photos`, `user_presets`, `preset_favourites`), DataStore settings, `MediaRepository` (MediaStore writes, private originals) |
| DI | `AppGraph`: a manual, lazily built graph. The app is small enough that a DI framework adds nothing. |

## Key algorithms

- **Colour**: Oklab working space, CAT02 white-point adaptation, Planckian CCT, a tone curve on L with highlight roll-off, skin-hue protection and gamut mapping. Looks are interpolated in parameter space and baked into 33³ LUTs with tetrahedral interpolation.
- **Exposure**: EV100 solver that respects shake limits (focal length, OIS), the NPF/500 rule for astro, ISO caps and sensor ranges. It reports residual under-exposure, which the Director uses to suggest stacking or a tripod.
- **Multi-frame**: MTB alignment, incremental stacker (mean / lighten / long-exposure average), two-scale exposure fusion for HDR, cylindrical panorama with feathered seams.
- **Editor**: geometry warp with auto-zoom, banded rendering for bounded memory, guided-filter clarity and texture, dark-channel dehaze, masks (linear, radial, luminance, colour, ML person, background, heuristic sky), patch healing, grain and vignette.
- **Live calibration** (`LiveCalibrator`): twice a second the app meters scene EV100 from the live view. Under auto-exposure it uses the sensor readout, with exposure compensation undone. Under the app's own manual exposure, the readout only echoes the app's settings, so it is corrected by the measured frame brightness against mid-grey (clip-aware, clamped to ±4 EV). The smoothed EV must move at least 0.5 EV, confirmed by consecutive samples and also by the latest raw sample (so single spikes are ignored), or the detected lighting must change, before the active mode's preset is re-solved. Only exposure, white balance, metering and focus are re-tuned; lens, format, drive and look stay, locks are honoured and Pro Manual is never touched.
- **Long exposure** (`LongExposurePlanner`): if the requested time exceeds the sensor limit, frames are taken at the longest shutter the bound camera allows. ISO is scaled to keep the metered exposure, and the frame count is the requested time divided by the per-frame time (4–32). If the scene is too bright even at base ISO, the user is told how many stops of ND are needed.
- **Settings verification** (`SettingsVerifier`): every manual setting is compared with what Camera2 reports it actually used for the frame: SENSOR_SENSITIVITY, SENSOR_EXPOSURE_TIME, LENS_FOCUS_DISTANCE, colour gains (as CCT), CONTROL_ZOOM_RATIO, CONTROL_AE_EXPOSURE_COMPENSATION, the AE/AF/AWB modes, and LOGICAL_MULTI_CAMERA_ACTIVE_PHYSICAL_ID for lens switches. Requests are clamped to the lens's limits first, so a camera doing its best is not counted as a failure. The viewfinder shows a warning only when a mismatch persists after the settings have had 1.5 s to settle. The same checks drive the one-tap self-test.
- **Smart Director**: maps ML Kit labels, objects and faces to subject types. It infers lighting from AE/AWB metadata and frame statistics, and environment from labels. Hysteresis and EMA smoothing stop the advice from flickering. Every recommendation carries a reason, and locked settings are excluded.
- **AI coach** (`PhotoCoach`): builds a short prompt from the photo, its capture settings and measured clipping, and parses the answer strictly. Only controls in `CoachControl` are accepted, amounts are clamped, unknown lines are dropped, and coach suggestions that contradict the measurements are removed. `PhotoAi` is an interface, so another on-phone model can replace Gemini Nano.

## Deliberate choices

- **No WorkManager.** The app has no deferrable background work: capture processing runs in the foreground with progress. WorkManager would add the WAKE_LOCK, RECEIVE_BOOT_COMPLETED and FOREGROUND_SERVICE permissions for nothing.
- **No network.** INTERNET and ACCESS_NETWORK_STATE are removed from the merged manifest, ML Kit telemetry included, and CI enforces this.
- **No Samsung SDKs or private APIs.** Features that need them (for example Samsung's own multi-frame pipelines) are not claimed.
