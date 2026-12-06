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
| Processing | `CapturePipeline` (drive modes, stacking, HDR, panorama, save), `Exporter`, `SubjectSegmenter`, `BitmapIO` |
| Data | Room (`photos`, `user_presets`, `preset_favourites`), DataStore settings, `MediaRepository` (MediaStore writes, private originals) |
| DI | `AppGraph`: a manual, lazily built graph. The app is small enough that a DI framework adds nothing. |

## Key algorithms

- **Colour**: Oklab working space, CAT02 white-point adaptation, Planckian CCT, a tone curve on L with highlight roll-off, skin-hue protection and gamut mapping. Looks are interpolated in parameter space and baked into 33³ LUTs with tetrahedral interpolation.
- **Exposure**: EV100 solver that respects shake limits (focal length, OIS), the NPF/500 rule for astro, ISO caps and sensor ranges. It reports residual under-exposure, which the Director uses to suggest stacking or a tripod.
- **Multi-frame**: MTB alignment, incremental stacker (mean / lighten / long-exposure average), two-scale exposure fusion for HDR, cylindrical panorama with feathered seams.
- **Editor**: geometry warp with auto-zoom, banded rendering for bounded memory, guided-filter clarity and texture, dark-channel dehaze, masks (linear, radial, luminance, colour, ML person, background, heuristic sky), patch healing, grain and vignette.
- **Smart Director**: maps ML Kit labels, objects and faces to subject types. It infers lighting from AE/AWB metadata and frame statistics, and environment from labels. Hysteresis and EMA smoothing stop the advice from flickering. Every recommendation carries a reason, and locked settings are excluded.

## Deliberate choices

- **No WorkManager.** The app has no deferrable background work: capture processing runs in the foreground with progress. WorkManager would add the WAKE_LOCK, RECEIVE_BOOT_COMPLETED and FOREGROUND_SERVICE permissions for nothing.
- **No network.** INTERNET and ACCESS_NETWORK_STATE are removed from the merged manifest, ML Kit telemetry included, and CI enforces this.
- **No Samsung SDKs or private APIs.** Features that need them (for example Samsung's own multi-frame pipelines) are not claimed.
