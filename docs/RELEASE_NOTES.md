# S25 Camera Studio 0.9.0-preview.4

## New: the app checks that your settings actually took effect
- For every frame the camera reports what it really used: ISO, shutter, focus distance, white balance, zoom and which physical lens. The app compares that with what it asked for, and shows a red warning on the viewfinder if a setting didn't apply.
- **Settings self-test** (Settings › Device compatibility): one tap steps through ISO, shutter, focus, white balance, exposure compensation and every lens, then lists pass or fail. You can share the results, and they're added to the compatibility report.

## Manual controls
- Fixed: spot and centre-weighted metering went back to matrix after 5 seconds.
- Fixed: tapping the screen, or changing metering, restarted autofocus even with manual focus set. It could also override manual white balance.
- Fixed: updates such as zooming or live calibration cancelled your tap-to-focus point.
- Fixed: switching to RAW or Ultra HDR with the format button didn't reconfigure the camera, so a shot could still be a plain JPEG.
- Manual metering is now kept like the other manual settings. Presets, Smart Director and live calibration never change anything you set by hand.
- New **Reset to auto** button in the manual panel.

# 0.9.0-preview.3

## New: live calibration from the camera view
- Every mode now meters the scene from the live preview twice a second. When the light changes by half a stop or more, confirmed for about a second, the mode's exposure, white balance, metering and focus are re-solved within your camera's real limits.
- A short note on the viewfinder says what changed and why, and the readout shows the metered scene EV.
- Lens, format, drive mode and look stay as you set them. Locked settings are never changed. Pro Manual stays fully manual.
- You can turn this off in Settings › Live calibration.
- Fixed: preset modes set ISO and shutter once and then judged the scene from those same settings, so they never re-adjusted when the light changed.

## Long exposure on the Galaxy S25
- The S25 allows at most 1/7 s through its main (logical) camera. Longer exposures are now planned from that limit: frames at 1/7 s with ISO matched to the metering, and as many frames as the requested time needs (up to 32). Before, the app used a fixed 8 frames at auto exposure.
- In bright light, the app tells you how many stops of ND filter you would need.

## From preview.2
- The ultra-wide was listed twice in the compatibility report. Fixed and confirmed on an S25.
- Only real lenses are labelled optical: 0.6×, 1× and 3× on the S25. 2× and 10× are marked as digital.

# 0.9.0-preview.1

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

- Capture and editing have not yet been reported on a Galaxy S25 (the compatibility report has).
- Kelvin white balance is an approximation. Long exposures beyond the sensor limit are simulated by averaging frames.
- Person and background masks detect people only. The sky mask is heuristic.
- Ultra HDR captures are saved without the look so that the HDR gain map is kept.
- The debug APK is large (about 237 MB) because ML Kit models and native libraries are bundled for offline use and the debug build is not minified or shrunk.
- No signed release APK yet: signing secrets have not been configured.
