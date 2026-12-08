# Test report

Build: 0.9.0, commit `00afaf4`, [CI run 47706454176](https://github.com/ganesh1862003/SamsungS25Studio/actions/runs/47706454176) (6 December 2026).

## Summary

| Level | Where | Result |
|---|---|---|
| Engine unit tests (JVM) | CI (JDK 17) and local (JDK 21) | **90 passed, 0 failed** (locally, 0.9.0-preview.4) |
| Debug APK build + lint | CI, Ubuntu, AGP 8.10, compileSdk 36 | **Built**. Lint ran with no blocking errors (HTML report in the `test-reports` artifact) |
| APK verification | CI: aapt2 + apksigner | Signed (debug key). Permissions are only CAMERA and VIBRATE. The build fails if INTERNET appears |
| Instrumented tests | CI emulator, Android 14 (API 34), emulated cameras | **4 passed, 0 failed** |
| Physical Galaxy S25 (SM-S931B, API 37) | User's phone, 7 Dec 2026 | App installs and runs. Compatibility report captured with preview.1 and again with preview.2, which confirms the duplicate-camera fix (see COMPATIBILITY_REPORT.md). Capture and editing not yet reported |

## Unit tests by suite

| Suite | Tests | Covers |
|---|---|---|
| `ModeCompatibilityTest` | 4 | Mode availability and fallbacks on a capable and a basic synthetic device; focal-length roles |
| `CompatibilityReportTest` | 2 | Report lists every camera and mode, and explains missing features |
| `SettingsVerifierTest` | 6 | Requested vs camera-reported ISO, shutter, focus, WB and zoom; ignored settings fail; limits clamped before comparing; missing results reported, not failed; lens switch checked by active physical id (S25 fixture); Kelvin not judged without colour calibration |
| `LensOptionsTest` | 1 | A tele measuring 2.88× is labelled and requested as 3× |
| `GalaxyS25ReportTest` | 4 | Uses the real S25 report as a fixture: lens shortcuts (0.6×/1×/3× optical, 2×/10× digital), no fake front zoom step, reduced Astro/Long Exposure, each camera listed once |
| `ExposureEngineTest` | 11 | Sunny-16 check, bright/dim/tripod-night solutions, subject-motion shutter cap, ISO limit with under-exposure report, astro shutter rule, hardware clamping, EV index, bracketing, snapping |
| `ColorPipelineTest` | 13 | Oklab round trip, neutral identity, neutrals stay neutral in every look, monotonic tone curves, exposure and temperature direction, skin protection, sky chroma in VIB, zero intensity, output range, LUT matches pipeline, .cube round trip, Planckian CCT locus |
| `ImagingTest` | 16 | Frame statistics (incl. rotated luma), blur, neutral recipe identity, effects, banded vs single-pass detail, masks, geometry, healing, alignment, stacking noise reduction, HDR dynamic range, panorama stitching, export planning, recipe JSON, overlays |
| `PresetTest` | 9 | Library valid and covers all 12 genres, every preset resolves on both test devices under every lighting, portrait adaptation, birds shutter, honest fallback on a basic device, zero intensity, optical vs digital lens choice, manager operations, QR round trip |
| `LiveCalibratorTest` | 5 | Metering from the live view (AE vs manual, compensation, clip-aware), sustained change triggers once, a single spike does not, minimum interval |
| `LongExposurePlannerTest` | 4 | Using the S25's 1/7 s limit: 2 s = 15 frames with ISO matched to metering, frame cap, ND warning in daylight, native when within the limit |
| `SensorWhiteBalanceTest` | 5 | Kelvin to white-balance gains from DNG colour matrices: neutral at the reference illuminants, warmer light needs less red and more blue gain, gains to Kelvin round trip on two sensors, the old uncalibrated mapping is shown to be wrong, illuminant codes |
| `SmartDirectorTest` | 10 | Tea and food on white tiles is food, not snow; every manual setting survives a recalibration; food under tungsten, backlit portrait, night noise/shake warnings, hysteresis, manual locks respected, horizon tip, CCT estimate, no false claims without ML labels |

## Instrumented tests (emulator)

| Test | Checks |
|---|---|
| `DeviceIntegrationTest.capabilityProbeReadsRealCharacteristics` | The probe reads the emulator's real Camera2 characteristics and builds a report |
| `DeviceIntegrationTest.roomPresetStoreRoundTrip` | Duplicate, favourite and restore-defaults through Room |
| `DeviceIntegrationTest.photoRecipePersists` | Edit recipes persist and reload unchanged |
| `NavigationUiTest.tabsOpen` | The app launches with the camera permission and every tab opens |

## On-device settings self-test

From 0.9.0-preview.4 the app can check its own settings on the phone. Open **Settings › Device compatibility › Run settings self-test**. It steps through manual ISO (100, 800), shutter (1/250, 1/30), focus distance (0.5 m, ∞), Kelvin white balance (3200 K, 6500 K), +1 EV compensation and every lens shortcut. For each step it compares what was requested with what the camera reports in its per-frame CaptureResult, including which physical lens the logical camera is streaming from. Results are listed as pass, fail or not reported, and are appended to the shareable compatibility report.

Results from the Galaxy S25: not yet run.

## Not yet verified

Still to be reported from the Galaxy S25:
- Real capture in each mode, including RAW + JPEG, Ultra HDR, night/HDR stacking and panorama.
- The GPU LUT preview (`LutPreviewEffect`) on the device's camera pipeline.
- Manual ISO, shutter, focus and Kelvin white balance, which depend on capabilities the S25 exposes to third-party apps.
- Physical lens switching, and the optical vs digital labels on the S25's logical camera.
- Smart Director accuracy and ML latency on real scenes.
- Performance, memory use with 50 MP frames, thermal behaviour, battery.
- The light theme and Studio Pro style on the device display.

To help: install the debug APK, open **Settings › Device compatibility › Share report**, and send the text together with any problems you see.
