# Compatibility report

## How compatibility is decided

The app never assumes hardware. At start-up `CapabilityProbe` reads the Camera2 characteristics of every camera. `ModeCompatibility` then checks each mode's requirements against them:

| Requirement | Detected from |
|---|---|
| Manual ISO/shutter | `REQUEST_AVAILABLE_CAPABILITIES` contains MANUAL_SENSOR, and ISO and exposure-time ranges exist |
| RAW | RAW capability and at least one RAW_SENSOR output size |
| Manual focus | Minimum focus distance > 0 and manual sensor |
| Long exposure | Maximum exposure time ≥ 1 s |
| Telephoto / Ultra-wide | 35 mm-equivalent focal length of physical lenses, or the logical camera's zoom-ratio range |
| Close focus | Minimum focus distance ≥ 10 diopters (closer than 10 cm) |
| Burst | BURST_CAPTURE capability |
| Gyroscope | Sensor manager |

The full report for your phone is in **Settings › Device compatibility**, where you can share it as text. It lists every camera, its focal length and equivalent, aperture, hardware level, ISO and shutter ranges, zoom range, largest JPEG and RAW sizes, focus, OIS, flash, Ultra HDR and CameraX extensions, and the state of all 25 modes.

## Galaxy S25 (SM-S931B): measured on a real phone

Measured on 7 December 2026 from the app's own report on an SM-S931B (Android API 37), build 0.9.0-preview.1.

| Camera id | Role | Focal (equiv.) | Level | ISO | Shutter range | Largest JPEG / RAW | Focus | OIS |
|---|---|---|---|---|---|---|---|---|
| 0 | Back, logical (physical 2, 5, 6) | 5.4 mm (~22 mm), f/1.8 | LEVEL_3 | 25–3200 | 1/20059 – 1/7 s | 4080×3060 / 4080×3060 | min 10 D | not exposed |
| 5 | Back wide (physical) | 5.4 mm (~22 mm), f/1.8 | LEVEL_3 | 25–3200 | 1/43858 – 1/4 s | 4080×3060 / 4080×3060 | min 10 D | yes |
| 2 | Back ultra-wide (also standalone) | 2.2 mm (~13 mm), f/2.2 | LIMITED | 48–3200 | 1/20059 – 1/7 s | 4000×3000 / 4000×3000 | fixed | no |
| 6 | Back telephoto 3× (physical) | 7.0 mm (~66 mm), f/2.4 | LIMITED | 25–3200 | 1/30740 – 1/5 s | 3648×2736 / 3648×2736 | min 2.5 D | yes |
| 1 | Front | 3.3 mm (~25 mm), f/2.2 | FULL | 43–3200 | 1/12400 – 1/5 s | 4000×3000 / 4000×3000 | min 5 D | no |
| 3 | Front (second id, ~30 mm crop) | 3.3 mm (~30 mm), f/2.2 | FULL | 43–3200 | 1/31060 – 1/5 s | 3392×2544 / 3392×2544 | min 5 D | no |

Every camera reports RAW, MANUAL_SENSOR, MANUAL_POST_PROCESSING, BURST_CAPTURE and 10-bit dynamic range. The phone has a gyroscope.

**What this means for the app**
- **23 of 25 modes are fully available.** Astrophotography and Long Exposure are reduced: the longest sensor exposure is 1/4 s on the wide lens and 1/7 s on the logical camera the app binds. From 0.9.0-preview.3, a longer exposure is built from frames at 1/7 s, with ISO matched to the live metering. For example, a 2 s exposure is 15 frames averaged. There are small gaps between frames, so moving lights can look dotted rather than as continuous trails. In bright light the app tells you how many stops of ND filter you'd need.
- **The 50 MP full-resolution mode is not offered to third-party apps.** No camera reports ULTRA_HIGH_RESOLUTION_SENSOR, so the largest capture is 12 MP (4080×3060), in JPEG and in RAW.
- **Ultra HDR is not offered** to third-party apps, so that format is hidden.
- **Lens shortcuts** on the main camera are 0.6× (ultra-wide), 1× and 3× (telephoto), which are optical, and 2× and 10×, which are digital crops. They are derived from the logical camera's physical members and its 0.6–10× zoom range.
- **OIS** is reported by the physical wide and telephoto lenses but not by the logical camera the app binds to, so the app cannot switch OIS itself; the phone manages it.
- **The second front id (3)** is a narrower variant of the front camera. It is listed in the report but is not offered as a zoom step, because it is not part of a logical camera.

Fixed after this report (0.9.0-preview.2): the ultra-wide was listed twice, because it appears both as a standalone id and as a physical member of camera 0, and the front lens shortcuts could have offered the second front id as a fake "optical" zoom step. Both are now covered by `GalaxyS25ReportTest`, which uses this exact report as a fixture. Confirmed on the phone with 0.9.0-preview.2: the report now lists 6 cameras, each once, with identical capabilities.

## Known limits on any device

- Kelvin white balance is an approximation: AWB gains are rescaled in sRGB space. It needs MANUAL_POST_PROCESSING; otherwise only AWB presets are offered.
- Person and background masks find people only (ML Kit selfie segmentation).
- The sky mask is a colour-and-position heuristic, not ML.
- Ultra HDR photos are saved exactly as the camera encoded them, without the look applied, so that the gain map is preserved.
- Edits are not applied to DNG files. A DNG export is the original RAW.
