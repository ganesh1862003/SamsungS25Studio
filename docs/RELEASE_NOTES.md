# S25 Camera Studio 0.9.0 (preview)

First preview build. It has been tested in CI and on an Android 14 emulator, **not yet on a physical Galaxy S25**.

## Included

- 25 camera modes, each gated on the capabilities the phone reports, with explanations and fallbacks.
- Smart Director: on-device ML Kit scene analysis with explained, rule-based suggestions. Manual locks are respected, and auto-apply is off by default.
- NAT, CIN, VIB and LUX looks with intensity, a live GPU preview and .cube export.
- 60 adaptive presets in 12 genres, with full management, JSON import/export and QR sharing.
- Pro controls (ISO, shutter, focus, Kelvin WB, EV, metering, drive) when the lens supports manual control. Optical and digital zoom are labelled separately.
- RAW + JPEG, Ultra HDR, HDR fusion, night stacking, long exposure, bracketing, burst, interval, timer, panorama.
- Non-destructive editor with masks, healing, geometry, undo/redo, and export to JPEG, PNG or the original DNG with social presets.
- Galaxy Native and Studio Pro interface styles, dark and light themes.
- Local-first: no account and no network permission. The only runtime permission is Camera.

## Known limitations

- Not yet verified on a Galaxy S25. Behaviour depends on which cameras and capabilities Samsung exposes to third-party apps.
- Kelvin white balance is an approximation. Long exposures beyond the sensor limit are simulated by averaging frames.
- Person and background masks detect people only. The sky mask is heuristic.
- Ultra HDR captures are saved without the look so that the HDR gain map is kept.
- The debug APK is large (about 237 MB) because ML Kit models and native libraries are bundled for offline use and the debug build is not minified or shrunk.
- No signed release APK yet: signing secrets have not been configured.
