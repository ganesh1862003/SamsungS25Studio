# S25 Camera Studio

An independent, local-first camera and photo-editing app for Android, tuned for the Galaxy S25 but driven entirely by the camera capabilities each phone reports at runtime. It uses only public Android APIs (CameraX and Camera2). It is not affiliated with or endorsed by Samsung.

**Status: 0.9.0 preview.** The app builds in CI and passes unit tests and emulator smoke tests. It has **not yet been tested on a physical Galaxy S25** (see [docs/TEST_REPORT.md](docs/TEST_REPORT.md)).

## What it does

- **25 camera modes**: Auto Scene, Pro Manual, RAW Studio, HDR, Night, Portrait, Food, Product, Landscape, Wildlife, Birds, Sports & Action, Street, Architecture, Macro, Astrophotography, Wedding & Events, Fashion, Social Media, Panorama, Burst, Timer, Exposure Bracketing, Interval and Long Exposure. A mode is offered only if the phone reports what it needs. Otherwise the app explains what is missing and suggests the closest supported mode.
- **Smart Director**: on-device ML Kit models (image labels, objects, faces) combined with exposure statistics, Camera2 metadata and the gyroscope. It suggests mode, lens, exposure, white balance and composition, and gives the reason for each suggestion. Suggestions are rule-based on those signals. Anything you lock manually is never changed.
- **Four signature looks**: NAT (Natural), CIN (Cinematic), VIB (Vibrant) and LUX (Luxury). Each has adjustable intensity, is rendered in an Oklab pipeline with skin-tone protection, previews live on the GPU and can be exported as a `.cube` LUT.
- **60 adaptive presets in 12 genres.** Presets adapt to the detected lighting. You can save, duplicate, rename, delete, favourite, compare, create variants, restore defaults, import and export JSON files, and share by QR code or code string.
- **Pro controls** (ISO, shutter, focus distance, Kelvin white balance, EV, metering, drive) appear only when the lens supports manual sensor control. Optical lens switches and digital crop zoom are labelled separately.
- **Capture**: JPEG, Ultra HDR (where supported), RAW (DNG) + JPEG, multi-frame HDR fusion, night stacking, long exposure (real sensor time, plus frame averaging beyond the sensor limit), bracketing, burst, interval, timer and panorama.
- **Non-destructive editor** with:
  - looks
  - light, colour, HSL and colour grading
  - detail and effects
  - crop, rotate and perspective
  - masks: person (ML segmentation), background, sky, radial, linear, luminance and colour
  - healing
  - undo/redo and before/after
  
  Export as JPEG, PNG or the original DNG, with social-media sizes and metadata/location control.
- **AI coach**: advice on a photo and edits asked for in plain words, using Gemini Nano on the phone (supported phones only). The model can only pick from a fixed list of editor controls; the app checks and applies them.
- **Two interface styles**, Galaxy Native and Studio Pro, each with dark and light themes.
- **Privacy**: no account, no analytics, no network permission. CI fails the build if the INTERNET permission appears in the APK. The only runtime permission is Camera.

## Install the debug APK

1. Open the latest successful [Android CI run](https://github.com/ganesh1862003/SamsungS25Studio/actions/workflows/android.yml) and download the `S25CameraStudio-debug-apk` artifact. You must be signed in to GitHub.
2. Unzip it and copy `app-debug.apk` to the phone.
3. On the phone, allow your file manager to install unknown apps, then open the APK. The debug build installs as `com.s25studio.camera.debug`, alongside any release build.
4. Or install over USB: `adb install -r app-debug.apk`.

`apk-sha256.txt` in the artifact lists the checksum. `apk-permissions.txt` lists every permission in the APK.

## Build from source

Requirements: JDK 17 and an Android SDK with platform 36 (Android Studio Ladybug or newer works).

```bash
./gradlew :app:assembleDebug           # APK in app/build/outputs/apk/debug/
./gradlew test                         # engine + app unit tests
./gradlew :app:connectedDebugAndroidTest   # needs a device or emulator
```

The engines are plain Kotlin/JVM modules. They can be built and tested without the Android SDK:

```bash
./gradlew -Ps25.jvmOnly=true test
```

### Signed release build

Release signing reads `keystore.properties` in the project root (`storeFile`, `storePassword`, `keyAlias`, `keyPassword`), or the environment variables `S25_KEYSTORE_PATH`, `S25_KEYSTORE_PASSWORD`, `S25_KEY_ALIAS` and `S25_KEY_PASSWORD`. In CI, add the repository secrets `S25_KEYSTORE_BASE64` (the base64 of the `.jks`), `S25_KEYSTORE_PASSWORD`, `S25_KEY_ALIAS` and `S25_KEY_PASSWORD`. The workflow then also produces a signed, minified release APK. Pushing a `v*` tag publishes a GitHub release.

## Project layout

| Module | Contents |
|---|---|
| `core/model` | Capability model, capture settings, the 25 modes, compatibility rules and report |
| `engine/exposure` | Exposure solver, astro shutter limits, shake-blur estimate, bracketing |
| `engine/color` | Oklab colour pipeline, white balance, signature looks, 3D LUT bake/apply/.cube |
| `engine/imaging` | Edit recipe and renderer, masks, healing, geometry, HDR fusion, stacking, panorama, export planning |
| `engine/preset` | Presets, lighting adaptations, resolver, preset manager, QR/file sharing |
| `engine/director` | Scene classifier and Smart Director |
| `app` | Android app: CameraX/Camera2, ML Kit, Room, DataStore, MediaStore, Compose UI |

More detail: [Architecture](docs/ARCHITECTURE.md) · [Test report](docs/TEST_REPORT.md) · [Compatibility](docs/COMPATIBILITY_REPORT.md) · [Release notes](docs/RELEASE_NOTES.md)
