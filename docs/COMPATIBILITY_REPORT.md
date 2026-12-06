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

## Galaxy S25 (SM-S931x): expected, not yet verified

Public specifications list a 50 MP wide (f/1.8, OIS), a 12 MP ultra-wide and a 10 MP 3× telephoto. Which of these are exposed to third-party apps as physical cameras, and with which capabilities (RAW, MANUAL_SENSOR, maximum exposure time), depends on Samsung's camera HAL and firmware. **These have not been measured yet.** Please run the app on the phone and share the report from Settings so this section can be filled in with real data.

What the app does in either case:
- If the telephoto and ultra-wide are only reachable through the logical camera's zoom ratio, lens buttons switch zoom ratio and are labelled optical only at the ratios that match a physical lens.
- If RAW is not exposed, RAW Studio is shown as unavailable and Auto Scene is suggested.
- If the maximum sensor exposure is below the requested time, Long Exposure and Astro average multiple frames, and the UI says so.

## Known limits on any device

- Kelvin white balance is an approximation: AWB gains are rescaled in sRGB space. It needs MANUAL_POST_PROCESSING; otherwise only AWB presets are offered.
- Person and background masks find people only (ML Kit selfie segmentation).
- The sky mask is a colour-and-position heuristic, not ML.
- Ultra HDR photos are saved exactly as the camera encoded them, without the look applied, so that the gain map is preserved.
- Edits are not applied to DNG files. A DNG export is the original RAW.
