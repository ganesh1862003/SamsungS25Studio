# Test report

Build: 0.9.0, commit `00afaf4`, [CI run 47706454176](https://github.com/ganesh1862003/SamsungS25Studio/actions/runs/47706454176) (6 December 2026).

## Summary

| Level | Where | Result |
|---|---|---|
| Engine unit tests (JVM) | CI (JDK 17) and local (JDK 21) | **63 passed, 0 failed** |
| Debug APK build + lint | CI, Ubuntu, AGP 8.10, compileSdk 36 | **Built**. Lint ran with no blocking errors (HTML report in the `test-reports` artifact) |
| APK verification | CI: aapt2 + apksigner | Signed (debug key). Permissions are only CAMERA and VIBRATE. The build fails if INTERNET appears |
| Instrumented tests | CI emulator, Android 14 (API 34), emulated cameras | **4 passed, 0 failed** |
| Physical Galaxy S25 | — | **Not tested yet** |

## Unit tests by suite

| Suite | Tests | Covers |
|---|---|---|
| `ModeCompatibilityTest` | 4 | Mode availability and fallbacks on a capable and a basic synthetic device; focal-length roles |
| `CompatibilityReportTest` | 2 | Report lists every camera and mode, and explains missing features |
| `ExposureEngineTest` | 11 | EV maths, solver limits, astro NPF/500, snapping, bracketing, shake blur |
| `ColorPipelineTest` | 13 | Oklab round trip, CCT/Planckian locus, CAT02, neutral identity, look direction, skin protection, LUT tetrahedral accuracy, .cube round trip |
| `ImagingTest` | 16 | Frame statistics, zebra/peaking, recipe JSON, geometry and auto-zoom, tilt estimate, masks, healing, dehaze, HDR fusion, stacking, MTB alignment, panorama, export planning |
| `PresetTest` | 9 | 60 presets valid, 5 per genre, lighting adaptation, lens choice, manager operations, JSON and QR round trips |
| `SmartDirectorTest` | 8 | Scene classification, lighting inference, recommendations with reasons, hysteresis, manual locks respected |

## Instrumented tests (emulator)

| Test | Checks |
|---|---|
| `DeviceIntegrationTest.capabilityProbeReadsRealCharacteristics` | The probe reads the emulator's real Camera2 characteristics and builds a report |
| `DeviceIntegrationTest.roomPresetStoreRoundTrip` | Duplicate, favourite and restore-defaults through Room |
| `DeviceIntegrationTest.photoRecipePersists` | Edit recipes persist and reload unchanged |
| `NavigationUiTest.tabsOpen` | The app launches with the camera permission and every tab opens |

## Not yet verified

These need a physical phone, ideally a Galaxy S25:
- Real capture in each mode, including RAW + JPEG, Ultra HDR, night/HDR stacking and panorama.
- The GPU LUT preview (`LutPreviewEffect`) on the device's camera pipeline.
- Manual ISO, shutter, focus and Kelvin white balance, which depend on capabilities the S25 exposes to third-party apps.
- Physical lens switching, and the optical vs digital labels on the S25's logical camera.
- Smart Director accuracy and ML latency on real scenes.
- Performance, memory use with 50 MP frames, thermal behaviour, battery.
- The light theme and Studio Pro style on the device display.

To help: install the debug APK, open **Settings › Device compatibility › Share report**, and send the text together with any problems you see.
