# S25 Camera Studio 0.9.0-preview.52: better processing for every photo

After the first photos and the self-test with preview.51, compared with Samsung's camera (30 Dec). The phone offers apps its own Night processing but no HDR or daylight processing, so ordinary photos depend on this app:

- **Grain and coloured speckle are cleaned** in photos taken in dim light, as much as the photo itself shows. Edges, hair and fabric keep their detail, and photos in good light are not touched.
- **Dark areas are opened and bright ones held back** in daylight photos, each keeping its own contrast. Night scenes, black hair and white plates keep their tone.
- **Dim portraits at 1/60 s are merged from several frames.** The phone reports 1/60 s as a hair less, and the app took that for a fast shutter and one frame.
- **Lit walls and lamps keep their shape in merged photos.** When 3% to 25% of a dim photo is washed out, one shorter frame brings the light's fall-off back. Before, only small lamps and screens got this.
- **A statue or a plant right behind the head is blurred with the background.** It used to be taken for part of the person. Something the person holds stays sharp.
- **Merged photos are brightened before they are rounded,** so smooth dark walls show no steps, and merging uses all processor cores.
- **Settings > Clean and balance every photo** turns it off. In the editor, Detail > Grain cleaning and Light > Balance light change each part. The Standard look, Ultra HDR and the phone's own Night photos stay as they come; exposure you set yourself is not balanced.
- **Every photo shows the time it took,** from the press until it was saved, and how much of that was the camera, the processing and the saving. The total appears after each shot. The rest is in the Library (hold a photo, then Details) and stored in the photo file; Ultra HDR files stay as the camera wrote them, so theirs is only in the Library.
- **The photo's details** say what was cleaned and balanced.

Not yet tried on a Galaxy S25. Known gap: at 3x, something directly behind the head may still stay sharp.

## Also in preview.52: the phone's own night processing for dim portraits, with more time

The Galaxy S25 offers Night to this app: with preview.51, the self-test's night photo came out at full size (4080 x 3060) in 8.8 seconds.

- **Dim portraits use it too.** Portrait presets fix ISO and shutter themselves, and the app took those for settings made by hand. Three portraits in a restaurant therefore stayed with the app's own processing and came out noisy (30 Dec). Only what you set yourself, or a preset's very fast or very slow shutter, now keeps a dim photo with the app. Its record says why.
- **The app now waits up to 30 seconds for it** instead of 12, so a darker room doesn't push it to the backup merge.
- **Each night photo records where the time went:** switching to the phone's processing, the photo, and switching back. The self-test shows the same, and which zooms the phone allows for it.

## Also in preview.52: presets checked against professional settings

- **Fireworks, Silky Seascape and Star Trails keep their own way of shooting at night.** At night or blue hour the light's general advice (merge several frames to cut noise) replaced their long exposure and interval shooting. That advice now only replaces a single shot.
- **Motion Panning is no longer washed out in daylight.** It held 1/30 s even in sun, up to 6 EV too bright, because a phone has no ND filter. It now uses the slowest shutter that doesn't wash the photo out, and says so.

- **Preset tuning, also from that review:** Kids at Play now uses 1/1000 s and Field Sports 1/2000 s, so fast movement freezes; both still slow down when the light is too low. Window Light uses 1/125 s for faces that move. Neon Night Street and Handheld Night darken once (0.7 EV) instead of twice. Mountains, Minimal Architecture, Stage and Field Sports open at the telephoto's own 3x instead of about 8x digital zoom. Mountains no longer darkens twice in sun, which made snow grey.

## Also in preview.52: lamps are no longer taken for the moon

After a photo of a path under strings of lights at 3x, where Auto Scene said "This may be the moon" and exposed for one of the bulbs (30 Dec):

- **A light counts as the moon only with sky around it.** One bulb was exactly as big and as bright as the moon would be at 3x. The app already finds the sky in the live view, so it now checks for it, in the whole view and around that light. A moon in a black sky, in every phase and colour, low over a street or high up, still gets its own exposure.

Not yet tried on a Galaxy S25. The sky is measured about every 3 seconds, so after turning from a room to the moon, the moon card can take that long to appear.

# S25 Camera Studio 0.9.0-preview.51: dim photos with the phone's own night processing, and bright, clean photos in a nearly dark room

After a plate of snacks in a dim room, where Samsung's camera was far brighter, cleaner and sharper than this app (29 Dec):

- **Dim photos can now be taken by the phone's own Night processing.** Android lets apps ask the phone maker's software to take and process a photo (camera extensions). In dim light and in Night mode, the app switches to it for the photo and back afterwards. The look adds only its colours, with no noise reduction or sharpening on top.
- **The app's own merge is the backup:** when the phone doesn't offer it, at a zoom it can't do, or when no photo comes within 12 seconds. After two failures in a row it isn't tried again until the app restarts. The photo's record says which way was used, and why.
- **It isn't used** for a TV or projection, with flash, when people are moving, in Pro Manual, RAW, HDR or Astro, or with exposure, colour or focus set by hand.
- **Settings > Phone's own night processing** turns it off, and says so when the phone doesn't offer it.
- **The self-test takes one such photo** and lists every processing mode the phone offers to apps.
- **CameraX goes from 1.5.1 to 1.7.0.** From November 2026, some devices stop offering extensions to apps on 1.5 or older.

Not yet tried on a Galaxy S25: whether it offers Night to this app, on which cameras and zooms, and how close it comes to Samsung's own camera app.

## Also in preview.51 (prepared as preview.50, which was not published): bright, clean food photos in a nearly dark room

After a plate of snacks on a dark floor, taken in Food mode with preview.49 next to Samsung's camera, came out dark and blotchy:

- **A very dark room is brightened.** Auto exposure stops at its limit there (ISO 7227, 1/25 s) and shows a view about two stops too dark. The merge used that exposure as it was. The app now measures what is missing and adds it. Night streets with lamps, candle light, the moon and the night sky keep their dark.
- **Still scenes get slower frames when your hand is calm,** down to about 1/12 s, instead of a very high ISO that smears fine detail. All frames are taken first, the sharpest leads and blurred ones are left out. People and anything moving keep the fast frames.
- **Food, product and portrait presets no longer darken at night.** The general night setting took 0.7 EV off to protect lamps.
- **Night mode and presets that stack frames use the same low-light plan** as every other photo.
- **Every photo says how it was made, and says it correctly.** A merged photo could also say "one frame". New in the details: the live view's exposure and brightness, hand movement, lens, focus distance, frames left out, brightening, time taken and file quality. PNG photos and exported copies keep the details too. Ultra HDR and RAW files stay exactly as the camera wrote them; their details are in the Library.

# S25 Camera Studio 0.9.0-preview.49: clean photos of a TV, and night photos without traces of other frames

After a photo of a film on a TV in a dark room, taken in Night mode with preview.48, with faint outlines in the dark parts and soft detail:

- **Night mode takes one frame of a TV or projected picture,** at about 1/50 s when the light allows, as the other modes do. A film shows another picture in each frame, so merging can't make it cleaner.
- **Dark things that move leave no trace in night photos.** Frames are now compared in small areas and in colour, not only pixel by pixel. Someone in dark clothes walking through a dim room used to show faintly in several places. Still parts lose as much noise as before.
- **If the view keeps changing completely, the app stops taking frames,** also when it didn't recognise the screen, and keeps the first one.
- **HDR mode leaves out a frame that shows another picture,** and notices movement in the dark parts of its darker frames.
- **White spots all over a screen or street are no longer taken for the moon,** which cost an extra, almost black frame.

- **A rare screen crash is fixed.** The camera's live readings were handed to the screen from a background thread; now the screen always takes them on its own thread. The emulator tests had caught it twice, once on Looks and once on Presets.

# S25 Camera Studio 0.9.0-preview.48: sharper HDR at night

After an HDR photo of a street food stall at night with preview.47, where the lit shops were flat white:

- **HDR mode no longer takes a slow frame by hand.** Its bright frame was four times slower than the normal one: about 1/8 s at that stall. It is now taken only when it is fast enough to hold. In dim light, several short frames are merged for the normal exposure instead.
- **One darker frame when it is needed.** If lit shops, windows or signs are still white two stops down, a frame four stops down is added. Auto Scene's merge for a bright background does the same.
- **Settings that change by themselves during a merged photo wait until its last frame,** such as focus tracking or a lens change. They could put automatic exposure back halfway. This goes for night, moon and HDR photos.
- **You can take the next photo sooner.** HDR photos are merged and saved in the background, with a small preview right away. The merge itself uses all processor cores.
- **What moved comes from the normal frame,** not from a dark one that had to be brightened.
- **HDR mode no longer suggests "-0.7 EV"** for washed-out areas, which would darken the whole photo. The card says what HDR will do instead.
- **The card offers Food mode when you point at food in another mode,** such as HDR, also when it is only fairly sure ("This may be food"). Birds, animals, sports and products get their own mode offered in HDR, Street and Social Media once the app is sure. The offer comes before advice about brightness, but after warnings about blur or darkness.
- **The button beside the shutter shows your last photo** from the moment the app opens.

- **The self-test's flash lines state their real rule:** at least 80% as bright as the photo without flash, or normal brightness (90/255 or more). A flash lights what is near and the room behind falls darker, so a good flash photo can average darker than a high-ISO photo without flash.

# S25 Camera Studio 0.9.0-preview.47: the moon and the sun in every colour, and better scene recognition

After the first moon photos with preview.46, where the moon was an orange patch without detail:

- **A low moon in haze gets its own exposure too.** It is orange and hundreds of times dimmer than a high one, so nothing in the view was washed out and the app never looked for it. From 3x on, it now looks for a light of exactly the moon's size, alone in an even patch of sky, whatever its brightness or colour. Leaves in lamp light and street lamps are told apart by what is around them.
- **The first test frame is set by how bright that light is.** A moon that is washed out in the view is tried at the exposure for a high moon first, then at longer ones.
- **The moon stays orange.** Its strongest colour now sets the brightness, so its red no longer runs into the limit. Eight frames are merged when they are noisy, none slower than 1/100 s.
- **The sky around it stays dark** when there is only sky in view, instead of a lifted, noisy grey. With a street in view, the moon goes into the normal night photo.
- **The card says the moon was seen** before it gives tips about glare from lamps.

Then the other phases and colours, simulated from the light in the sky to the saved photo:

- **Every phase:** thin crescents, half moons and full moons, white, yellow, orange or the red of an eclipse, behind thin cloud or a branch. Thin crescents and eclipses used to be missed or washed out. A hair-thin orange crescent low in haze stays with the normal night photo.
- **The moon at dusk** keeps the blue sky around it. **The pale moon by day** gets more contrast on its disc, so its seas show; the sky stays as it was. Settings > Finishing touches turns this off.
- **Focus goes to infinity for the moon.** One frame is taken with autofocus, and the sharper way is used for the rest. Shaken frames are left out, and focus returns before a street is photographed.
- **Sunlight's white balance for the moon's own frames,** so an orange moon isn't turned grey. A white balance or focus distance you set yourself stays.
- **The sun is noticed from its size and brightness,** at every zoom, from EV 7, without a scene label. A red sun that isn't washed out is noticed without a label only at high zoom.
- **The sun's own colour is kept.** Auto Scene merges up to four exposures, the darkest four stops down, and only two stops down for a red sun, where a darker frame drew a ring around it. Exposures that the fastest shutter would make identical are taken once.
- **With people in front, the person comes first:** neither the moon's nor the sun's own exposure is used.

Auto Scene recognises skies, parties and products more reliably. The scene model was retrained (same size and speed). On 1,255 new test photos, played through the app's own scene code on the emulator, the exact scene went from 84.0% to 90.3% right and from 3.3% to 2.2% wrong: skies 88% to 95%, parties 72% to 81%, everyday products 79% to 92%. Selfies, food, travel and nature held or improved. The old model's copy is removed from the phone.

# S25 Camera Studio 0.9.0-preview.46: a minimal redesign

- **The picture is no longer covered.** On the S25 the modes and the shutter now sit under the 4:3 picture, and the dark band over its lower part is gone.
- **A quieter camera screen.** The top row is the menu, one button with the current look, flash and manual controls. That button opens Photo style, which holds look, strength, processing and file format together. ISO, shutter and colour stay in one small line; the rest of the readout appears with the manual controls.
- **The scene card is one line** while all is well. The tip and its button appear only when there is something to say.
- **The lens in use** ("Telephoto, 66 mm") shows for a moment when it changes, and always with the manual controls. After a pinch, the zoom button shows the real zoom, such as 2.4x.
- **The current mode is always in view** in the mode strip, also when a button on the card changed it.
- **The level** shows only when the phone is nearly level. The histogram is off on a new install; Settings > Viewfinder turns it on.
- **Settings are short.** Seven groups of plain rows, each with one sentence instead of a paragraph. Choices such as Grid or Theme open a small list. Nothing was removed.
- **Library, Presets, Looks and Editor** share the same calm style: black background, neutral greys that don't tint the photo, one accent colour, no outlines or divider lines. In Presets, favourites moved into each preset's menu.
- **Tap to focus focuses where you tap.** The tapped point was sent to the camera as if the picture were turned the way the sensor is (90 degrees from portrait on the S25), so a tap away from the centre focused somewhere else, and the black bars above and below the picture were counted as part of it. Taps now go through the preview's own conversion, which also handles the front camera's mirror image. Following a face or the subject at high zoom gets the same correction.
- **Checked against Android's design and accessibility rules.** The gap above every screen title was twice as tall as it should be. Clock and battery stay readable when the phone is in light mode and the app is dark, and the other way round. The keyboard no longer covers the field you type in. Nothing is under 12 sp, and at the largest font size the zoom labels grow too and the scene tip shows in full. The chosen mode is a white capsule, like every other chosen option.
- **TalkBack** reads passing messages, the timer and progress aloud, says "radio button" or "switch" where it is one, can jump between headings, and can compare with the original photo without press and hold. Messages stay longer if you asked Android for more time to read.
- **Smaller fixes:** deleting a LUT asks first, the preset search has a clear button, messages on Looks show over the page, and allowing the camera in Android's settings works without restarting the app.

# S25 Camera Studio 0.9.0-preview.45: sky and sun

After a preview.44 sky photo that came out soft, with a white patch around the sun:

- **Single focus now focuses.** Eight presets, Food mode's among them, used single focus, which moves the lens only at a tap. Without a tap the photo kept whatever distance the lens was at, so a whole sky came out blurred. Presets now focus continuously, and AF-S in the Tune panel focuses when chosen and again just before each shot.
- **A mode's look no longer follows you.** Going from Food (or any preset) to another mode goes back to your own default look, automatic focus and normal format. Before, Food's Vibrant look stayed on in Auto Scene. Anything you set by hand stays.
- **The sun in a daytime sky** makes Auto Scene merge a darker, a normal and a brighter frame, so the clouds around the sun and the buildings below keep more detail. The S25's fastest shutter limits how much darker the first frame can be.
- **The card tells you when the mode doesn't fit**, such as a sky in Food mode, with a button for Auto Scene.
- **A sky now suggests the new "Sky & Clouds" preset**, not "Mountains & Valleys".
- **"Use 3x" now has its button.** At 10x the card said to tap Use 3x, but the button only appeared below 3x. The card also no longer suggests Night, HDR or Sports mode while that mode is on.
- **"Hold steady 3/4" replaces "Night stack 3/4"** while Auto Scene merges frames, since it also does this by day when zoomed in. Zoom stays put until the frames are taken.

# S25 Camera Studio 0.9.0-preview.44: the photos taken most, selfies and portraits

Selfies, food, travel, sky, moon, sun, nature and parties, checked from the light in the scene to the saved photo.

- **The moon has its craters.** In Auto Scene and Night, a dark view with a bright spot starts with one frame exposed for the moon. If it shows a shape of exactly the moon's size at that zoom, six such frames are merged. With only sky around it, that is the photo. With roofs or a street in view, the moon is placed into the normal night photo. A lamp or window doesn't match, and the shot carries on as before. Until now the moon was a white disc, or a pale one with a doubled edge.
- **Sunsets are merged from three exposures** when the view shows a sunset sky with nobody in front of it, so the sun is a clean disc in a coloured sky.
- **HDR merges no longer double the sun or blacken the land under it.** The merge now stops at strong edges and is never darker than the normal photo, except in the brightest parts.
- **Merged frames line up exactly.** The old way was often a pixel off in 7-megapixel test frames, and on three smooth or dark photos 11 to 127 pixels off, even when nothing had moved. The new one was within a pixel on 11 of 12 real photos. One very dark sunset stays about 10 pixels off if the phone moves.
- **Dark areas keep their detail.** The Natural look took very dark grey (12 of 255) to 3, so the land in sunsets and the dark side of party photos went solid black. This changes the other looks a little too.
- **Auto Scene finishes each photo by itself.** With the Natural look, a selfie or portrait of one or two people gets a soft background blur. Groups, parties, meals and people in front of a sky, water or landmark stay sharp all over. Food, blue skies, water and plants get slightly richer colours when the scene is clear and nobody is in view. The editor can undo each part, and Settings > Auto Scene finishing touches turns it off.
- **Pale skies are merged sooner.** Auto HDR now starts when 3% of a view with a wide sky washes out, instead of 8%.
- **People moving in dim light** get 1/100 s frames instead of 1/50 s, unless it is so dark that this would cost too much noise.

- **The camera menu and Settings are easier to find your way around.** The top-left menu lists Library, Editor, Presets and Looks, most used first, then Settings after a divider. Settings are grouped by task: Shutter; Low light and bright backgrounds; Selfies and portraits; Telephoto; Processing; Auto Scene (the on-phone AI check now sits here); Live calibration; Viewfinder; Capture and storage; Appearance. Grid, look and preset names are in plain words (for example "Rule of thirds" and "Natural DSLR", not "Thirds" and "NAT"). Reset settings asks first and keeps what the self-test learned about the phone.

## Also in preview.44: better selfies and portraits (prepared as preview.43, which was not published)

- **Portrait mode blurs the background**, on the front and back cameras. Until now it only changed the colours. People are cut out down to the hair by a new on-phone model (MODNet, 13 MB), and the depth model makes the blur grow with distance: things a person holds and the ground at their feet stay sharp, and lights open into discs. Groups keep every face sharp. The blur is added while the photo is saved, not in the live view. It is part of the photo's edits, so Lens blur in the editor can change or remove it. Settings > Selfies and portraits sets the strength (Off, Light, Medium, Strong).
- **Backlit faces are brightened** when the background is much brighter than the face. Dark skin in even light is left as it is.
- **Looks no longer sharpen skin.** Their sharpening, texture and clarity are cut to a fifth on skin and stay in full on eyes, hair and clothes.
- **Skin is found from the faces in the photo**, so the Portrait tool works for every skin tone and leaves wooden tables alone.
- **Two new choices**: "Skin: Soft" for lightly evened skin, and "Save selfies as previewed" for mirrored selfies. Both are off by default.
- **Person masks in the editor** use the new model, and batch exports now include them (before, a batch export of a photo with a person mask or subject blur used the centre of the photo instead).
- Photos saved without keeping the original no longer get their look applied a second time in the editor.

# S25 Camera Studio 0.9.0-preview.42

After a preview.41 food photo (ISO 2000, a 4-frame low-light merge):

- **No seam near the edge of merged photos.** When the hand moves between frames, a strip along one edge is covered by the first frame only. If the frames' colour or brightness drifted a little (white balance and exposure do between frames), that strip ended at a straight line in a different colour, about 100 px in from the left. Each frame's colour is now matched to the first before merging, and frames fade in over about 50 px instead of stopping at a hard line.
- **No "moon" frame for a glint.** A tiny blown spot in a lit room (a highlight on a steel bowl) was treated as the moon and an extra frame 11 stops shorter was taken. That frame is now only taken when the scene around the bright spot is dark.
- **New checks before every build**: merges with frames shifted in every direction and with colour and brightness drift must show no step where a frame ends; a smooth, dark, noisy surface merged and finished with every look must not gain fine texture; a glint in a lit room must not count as the moon.

# S25 Camera Studio 0.9.0-preview.41

- **Auto Scene names the scene with the app's own scene model** (merged from the accuracy work): on 1,066 fresh photos the exact scene is right 82% of the time (was 68%) and wrong 4.5% (was 7.8%). It runs on the phone, about five looks a second; the self-test line "On-device scene models" shows its time per frame. The app is about 17 MB larger.
- **Flash uses the phone's own flash metering.** Your preview.40 self-test proved the cause of the dark flash photos: the fast capture path gave 33/255 with flash, the full pre-flash sequence 121/255 at ISO 104, and the torch method 188/255 at ISO 785. The self-test kept the brightest (the torch); it now keeps the cleanest photo of normal brightness, preferring the camera's own flash metering, and the earlier torch choice is dropped. Flash photos use the full pre-flash sequence by default.

# S25 Camera Studio 0.9.0-preview.40

The preview.39 self-test showed flash photos still far too dark (38/255 against 131/255 without flash), so this build stops guessing:

- **Flash photos use the full pre-flash sequence.** Before, a flash photo went through the fast capture path (zero shutter lag), which can skip or shorten the pre-flash metering. With flash on, the camera is now set up for the full sequence; switching flash on or off takes a moment while it does.
- **The self-test tries four ways of taking a flash photo** and reports, for each, the brightness, ISO, shutter and whether the flash fired: the fast path (as in preview.39), the camera's flash with full pre-flash metering, the LED lit through the metering and the shot, and the torch on with exposure settling before the shot. The brightest way that isn't darker than the photo without flash is kept for this phone's flash photos from then on. None of the test photos are saved.

# S25 Camera Studio 0.9.0-preview.39

After the preview.38 self-test (20 passed, 0 failed) and two dark flash photos:

- **Flash photos exposed by the phone's flash metering.** Preview.38 put the flash exposure mode into every preview frame itself, and flash photos came out at ISO 50, 1/60 s and dark. The app now leaves the exposure mode to the camera library in auto exposure, which switches to flash for the shot and runs the flash pre-metering. Settings changes that arrive while a photo is being taken (live re-tune, scene checks) now wait until the shot is done, so they can't restart that metering halfway.
- **Self-test checks the flash**: it takes one photo without and one with flash (neither is saved to the library) and fails if the flash photo is darker.
- **Stabilisation follows the lens in use.** The S25's main back camera reports no stabilisation of its own, though its main and 3x lenses have it. Shake limits, the low-light merge and the shake warnings used the camera's "no", so handheld shots on the main lens were planned as unstabilised (shutters up to two stops faster and ISO higher than needed). The Settings switch for stabilisation, which this camera doesn't let apps change, now says the phone sets it.
- The S25 test copy used by the control checks now matches the phone's report (no stabilisation on camera 0, second front camera 3).

# S25 Camera Studio 0.9.0-preview.38

Manual focus on every lens, a check of every control before each build, and Auto Scene's learned scene weights.

- **Manual focus follows the lens taking the picture.** The S25's back camera switches between three lenses with different focus. At 0.6x the ultra-wide has fixed focus: the Focus tab now says so instead of showing a slider that did nothing. At 3x and beyond the 3x lens focuses from about 40 cm, so the slider covers that range instead of the main lens's 10 cm, of which most did nothing there. When the phone crops the main lens at 3x (close up or in dim light) and says so, the main lens's range applies. If the phone switches lens while manual focus is on, the distance is sent again for the new lens. Dragging the slider no longer restarts metering on every step.
- **Flash only where it can fire.** The front camera has no flash, and flash doesn't work with manual ISO and shutter or with multi-frame shots: the flash button is dimmed and says why. The app's own camera settings replaced the flash exposure mode, which could stop the flash from firing; it is now asked for directly. With flash on, the low-light merge, auto HDR and the faster people shutter step aside, so one flash frame is taken.
- **Metering** shows as unavailable on a camera that can't meter a spot.
- **Self-test** (Settings > Device compatibility > Run self-test) now also checks manual focus on each lens and lists every control shown as unavailable, with the reason.
- **New check before every build**: 504,000 combinations of every control (ISO, shutter, EV, white balance, focus, metering, flash, drive, format, timer) on every S25 camera and lens, 0.6x to 10x, with and without the phone reporting its lens. Each control must reach the camera request or show why not, and the app's settings check must pass a camera that obeys and catch one that ignores the request. Plus every preset on every zoom and light (5,760 combinations).
- **Auto Scene** uses scene weights learned from about 1,000 photos (merged from the accuracy work): on fresh test photos it names the exact scene 75.8% of the time, against 53.7% for the old rules.

# S25 Camera Studio 0.9.0-preview.37

Auto Scene: a wrong scene label can no longer spoil a photo, and every preset is checked in every combination. After a 10x shot of a person in a dim room and a cake saved as "Vehicle":

- **A label alone doesn't change the exposure.** The faster people shutter and the merge's people timing need faces or people pixels; "screen" handling needs a confident screen, a dark room and a lit picture. A new check feeds wrong labels on purpose (a cake as a vehicle, a room as a TV, a plate as a person) and fails if anything changes.
- **"Vehicle" needs a vehicle's surroundings**: a road, a street, the outdoors or a big vehicle in view. Wheel, tyre and bumper labels alone don't count. When the scene is unclear, the photo's notes now say "unclear" with the guess, as the screen does.
- **Low-light merge follows the stock S25** (612 measured stock photos): frames of 1/50 or 1/100 s (whole 10 ms, so 50 Hz lights don't band), two stops of credit for stabilisation, so 3x no longer uses 1/69 s at ISO 3200 and 10x isn't merged at 1/100 s and low ISO. The frames together gather at least the light of the frame they replace. No brightening when part of the picture is already washed out (a white plate had +0.5 EV while the tip asked for -0.7).
- **Zoom is counted right.** The live re-tune solved shutters as if at 1x even at 10x; presets on the 3x lens counted its zoom twice (shutters ~3x faster and darker than needed).
- **Action presets in dim light**: sports, pets and birds could come out 3-6 stops too dark. ISO now goes up to the camera's top (3200, as the stock camera), then the shutter gives way with a note, and past that auto exposure takes over.
- **10x**: shake now suggests "Use 3x" (the same shake blurs about 3x less, with no crop), not Night mode. A careful second face check runs when the quick one misses a dim, noisy or cut-off face, and faces are held for 1.5 s.
- The faster people shutter is 1/100 s (was 1/125) and the "Bright light: one short frame" message, which was the merge saving a bright spot's detail, now says so.
- **New checks on every build**: every preset in 27,720 combinations (back and front camera, 0.6x-10x, EV -2 to 15, tripod to moving vehicle), the low-light merge in 2,160 combinations against the stock values, and the wrong-label sweep.

# S25 Camera Studio 0.9.0-preview.36

After three restaurant scenes by a bright window (people eating came out "Food", with "22% of the frame is clipped white" and no button):

- **Install note:** every build is now signed with the same key. Until now each build had a new one, so Android couldn't update the app in place, and reinstalling reset your settings and looks. This one more install needs the old app removed first; from then on, updates keep your settings.
- A clear face near the middle is now the subject even with a plate in front, and "Eating" or "Drinking" labels count as people. Food wins only when the people are at the edges.
- When a face is in view but the scene isn't people, the on-phone AI is asked even if the other models sound sure. It is now told what the face detector found and asked for the main subject, not everything visible. The photo's record shows how long it took to answer.
- **Auto HDR for bright backgrounds** (Settings, on by default): in Auto Scene, when more than 8% of the view would wash out to white, the camera takes the normal exposure and two darker ones (same ISO, shorter shutters, so no extra blur) and merges them. The card says so beforehand.
- After any HDR merge, faces are brought back to their brightness in the normal exposure, without undoing the recovered window.
- The washed-out warning is in plain words, with a button: HDR when people are in view or a large area is white, otherwise -0.7 EV.
- The glare tip no longer fires for a large bright window in the picture, only for a light just outside the frame. Tips can use up to three lines.
- The EV readout no longer shows the darker HDR frames' value just after a shot (it showed 8.8 at about 7.4).

After front-camera photos in a moving car (windows white; Classic Portrait came out dark and asked for 3x), and a full sweep of every mode and preset:

- Presets on the front camera now use the front lens at 1x, with its own aperture (f/2.2). Classic Portrait had asked for a 3x crop and solved exposure for the back lens's f/1.8.
- Presets that set ISO and shutter themselves no longer meter on a bright window or sky. When more than 5% of the view is washed out, they meter on the middle tone of the picture, so the person in front isn't darkened. That was most of the dark portrait in the car.
- Auto HDR keeps the faster face shutter (1/125 s) for its normal frame, and it is skipped when the view itself is changing (a moving car, people walking past), where the merge can't help.
- HDR merge: something moving in a bright window (a car outside) no longer leaves a ghost. A simulated backlit room test found this.
- Warnings now say what to do in plain words, or come with a button: "The phone is moving enough to blur this photo: hold it steady", "Your subject is moving and may blur: Sports mode freezes it" (with a Sports mode button), "Phone is moving: faster shutter set so the photo stays sharp". "EXP set by preset" is shortened, so the readout fits on one line.
- New permanent tests run every preset on both cameras through 9 situations (1,080 combinations: sun, window behind, indoors, dim room, night street, moving car, walking, tripod), the scene director through 12 situations on both cameras, and a simulated backlit room through the HDR merge.

## Real-photo tests

Tested on real photos for the first time: 29 openly licensed photos (Google's HDR+ dataset, CC-BY-SA 4.0) with 21 real faces, backlit, restaurant, night and food scenes, run through every look and the HDR merge on every build. The photos are downloaded during the build, never stored in this repository.

- Fixed: the looks' skin protection missed about half of real skin. It was tuned for the wrong hue and left out darker faces, so Golden Hour, Cool Slide and Vibrant made real faces up to 1.4x as colourful (orange skin). Skin may now get at most 12% more colourful from a look's colour settings; on the real faces the strongest look now gives 1.28x (Vibrant 1.22x), and Natural 1.02x.
- Fixed: after an HDR merge, faces came out 4 to 11 levels darker than in the normal frame. The face lift now fits its curve on the face itself; all 25 real scenes are within 3 levels, and the blown-out parts still come back.

# S25 Camera Studio 0.9.0-preview.35

After a photo and screenshot in a cinema (an advert on the big screen came out "Person", and the card offered Night mode):

- New scene: **Screen / projection** (a cinema screen, TV or monitor showing a picture). It is recognised when a picture-like or screen label goes with a bright picture in a dark room, and the people on the screen no longer count as people in the room.
- On a screen, Auto takes one frame at about 1/50 s with a higher ISO (up to 1600), so the moving picture and hand shake don't blur and a projector's flicker doesn't band. It never merges frames or offers Night mode for a screen, since a merge would smear the picture. The card tip says to expose for the picture (-0.7 EV when it clips) and to hold the phone square to it.
- On a screen the look is applied at no more than 40%, because the picture already has its maker's colour grade. In the cinema photo, Vibrant at 100% had turned the warm advert's dark tones a muddy brown (about RGB 46/27/16 became 46/22/6). The rest of the yellow came from the advert itself and the camera's auto white balance, which also left the white hat slightly pink.
- New: **On-phone AI scene check** in Auto Scene (Settings, on by default). When the scene models are unsure and you hold the view steady, Gemini Nano looks at a small copy of the view and names the scene from the app's own list. It is asked at most every 20 seconds and re-checked every 45 seconds while the scene rests on its answer, and the answer is dropped as soon as you move to a new view. Its answer is one more piece of evidence: exposure, focus and shutter stay with the real-time code. An answer that doesn't name one of the app's scenes is thrown away.
- If Gemini Nano is missing, still downloading, busy, over Android's per-app limit, too slow (8 s) or answers off-format, the usual scene detection simply carries on. After a "busy" it waits 10 s and longer each time; after the limit it waits an hour.
- Each photo's record now says what the on-phone AI said, or why it wasn't used. The model sits behind the same interface as the AI coach, so another on-phone model can replace it later.
- Not yet tried on the S25: whether Gemini Nano is available there, how good its scene answers are, and how long they take.

# S25 Camera Studio 0.9.0-preview.34

- New: **AI coach** in the editor (Adjust > AI coach). It looks at the open photo and says what works, what to do differently next time, and which edits to try. Each suggestion is one tap, and Undo takes it back.
- New: **Ask for an edit** in your own words, such as "make the sky warmer" or "blur the background a bit". The app shows what it changed. It uses the editor's existing tools, so it can't add or remove objects.
- Both run on Gemini Nano, the language model built into Android on supported phones. Photos stay on the phone and the app still has no Internet permission. If Android has not installed the model yet, the coach offers the download, which Android does itself.
- The coach's suggestions are checked against the photo's measured brightness (it can't suggest brightening a photo that is already blown out). It is still AI and can be wrong. Android limits how much each app may use the model.

After a 10x side-by-side with Samsung's camera (a figure on a car dashboard) and a night street photo:

- Zoomed in (3x and beyond), focus now goes to the centre, or to the detected object nearest the centre, and is refreshed every 3 s until you tap elsewhere. At 10x, continuous autofocus had picked the road behind the figure.
- Digital zoom (past the 3x lens) no longer gets the look's sharpening, texture or noise reduction on top of the phone's own upscaling, which gave a painted texture. Colour is still applied. Samsung's own camera also merges several frames at 10x, which other apps can't use; a new tip suggests bracing the phone, or 3x and moving closer.
- Shooting through a windscreen, the car and traffic no longer make the scene "Vehicle".
- The low-light merge is now judged by the total light auto exposure wants (ISO x time), so a night street at ISO 2343, 1/33 s is merged even if the live view read just under ISO 1600 a moment before. A steady hand no longer counts as "resting on a tripod" (which also turns the merge off).
- Each photo's record now names the app build, and says why a dim shot was taken as one frame.
- People in decent light: when auto exposure picks a slow shutter with ISO to spare (S25 selfie in a bright food court: ISO 47 at 1/33 s), the shot is taken at 1/125 s and a higher ISO instead (ISO 180 there), on the front and back cameras. The card says so instead of warning about shake.
- The shake warning no longer offers Night mode in decent light (it was offered at EV 8.4); Night mode is offered only when it's actually dark.

# S25 Camera Studio 0.9.0-preview.33

Built from an analysis of award-winning and pro photos with published settings (Audubon, Wildlife Photographer of the Year, Astronomy Photographer of the Year, Canon, Nikon), translated to the S25's lenses and limits. The photos and their settings are listed in docs/PRO_SETTINGS.md, and the app is now tested against them.

- Fixed: fireworks and light trails came out faint. Built long exposures averaged the frames, so a burst seen in one frame of 20 kept 1/20 of its brightness. Now the scene is averaged (clean) and moving lights add up into bright lines, as in a real long exposure. Used for fireworks and for any long exposure in the dark.
- Fixed: a long exposure in daylight (a waterfall) would be white. Every frame was kept at the 1/4 s maximum, several stops too bright even at base ISO, where pros use an ND filter. Frames are now short and correctly exposed, and still spread over several seconds, so water still turns silky.
- Fixed: the Fireworks and Silky Seascape presets were cut to a single 1/4 s frame. They now build 5 s (the median of 922 published fireworks photos) and 4 s.
- Pets preset freezes at 1/500 s (Nikon's minimum for running dogs, was 1/250 s). Indoor sports at 1/800 s (a published netball shot, was 1/500 s).
- New setup tips in Auto, each with a one-tap mode where it helps:
  - Moving subject: Sports mode (Birds mode for a bird).
  - Food: tilt to about 45 degrees; drinks from the side; Food mode.
  - Stage or concert: expose for the lit performer (-0.7 EV).
  - Phone resting still: Long Exposure for fireworks, moving water and night traffic trails; Astrophotography for a dark sky without the moon. Handheld, it says these need the phone resting still.
  - Groups of 3 or more: Burst, so someone's eyes are open in at least one frame.
  - Too close to focus: step back and use 2x (the main lens focuses from about 10 cm).
  - Documents: hold the phone flat over the page.
- What the S25 can't do is stated in the analysis: no true macro, no long-lens reach (67 mm), no optical background blur, and built exposures top out at about 8 s.

# S25 Camera Studio 0.9.0-preview.32

- Fixed: in Pro Manual, a moon shot was called "about 3 stops too dark" with a Match light button. The meter averaged the dark sky, so following it would have blown out the moon even more. Now a small blown-out light in a dark frame gets "The moon is blown out" with an **Expose moon** button. It sets base ISO and a fast shutter for a sunlit moon (the "Looney 11" rule, one stop brighter), worked out from this lens's aperture.
- New: photographer's tips on the scene card. When nothing is wrong, the card shows the most useful tip for what the camera sees, with a one-tap button where one helps. Every tip is triggered by something measured in the live view, and the Recommendations sheet lists all of them with what was seen:
  - **Moon**: use 3x (the telephoto lens, sharper than cropping), and expose for the moon, not the sky. A bright spot low in the frame (a street lamp) is not taken for the moon.
  - **Halo around lights**: wipe the lens (a smudge or haze makes a glow ring).
  - **Light at the frame edge**: turn a little away or shade the lens, because it throws glare across the picture.
  - **Backlit people**: tap the face, or use HDR.
  - **Faces at the ultra-wide's edge**: move them to the centre, or use 1x, because faces stretch there.
  - **Close portraits at 1x**: use 2x and step back, for natural proportions.
  - **People in dim light**: ask them to hold still for a moment.
  - **Sunset with the sun in view**: -0.7 EV for deeper colour.
  - **Bright sky over dark ground**: HDR.
  - **Snow or sand**: +0.7 EV, so it stays white instead of grey.
  - **Small subject in the middle**: zoom in.
- The live view now measures where the blown-out spot is and how big it is, the glow around it, and glare along each edge of the frame.

# S25 Camera Studio 0.9.0-preview.31

- Fixed: bright parts of a TV turned black with coloured speckle in a low-light shot (S25, preview.29/30). The extra short frame for bright lights was taken 11 stops shorter, the setting meant for the moon, so the screen was pure noise, and that noise was blended in. Now:
  - Only a small disc like the moon gets the very short frame. A screen, window or lamp gets one 3 stops shorter.
  - If the short frame has too little signal, nothing is blended and the area stays plain white.
  - Recovered detail is kept bright (never darker than light grey) and can't draw dark outlines.
- Fewer frames dropped as "shaken" in handheld merges (the mismatch limit was too strict).
- A living room with a TV, chair and laptop is an Interior scene again, not "Product / object".
- When the scene card isn't sure, its title says "Scene unclear" instead of naming a subject.

# S25 Camera Studio 0.9.0-preview.30

- Scene analysis no longer calls a scene "Vehicle" from weak evidence (seen on the S25 in a dim restaurant and on a night street with the moon). A vehicle now decides the scene only when a vehicle covers a fair part of the frame, or the label is very confident. A small vehicle at the edge barely counts, and synonym labels ("Car" plus "Vehicle") no longer add up as if they were two separate clues.
- Scene recognition now also uses the bundled sky/water/people segmentation model on the live preview (every ~3 s, on the phone). It measures how much of the frame is sky, water or people, so a sky or a lake counts even when the image labelers guess something else, and a visible sky means outdoors. The photo's record lists these regions.
- The AI models run on ONNX Runtime's XNNPACK engine, which is tuned for the phone's ARM cores, falling back to the plain CPU engine if needed. The camera self-test now ends with the model's time per frame on this phone. The S25's NPU is not used: that would need Qualcomm's own build of the runtime.
- Seven regression tests built from real photos taken on the S25 (moon, sunrise, restaurant, living room), using the labels and exposure each photo recorded.

# S25 Camera Studio 0.9.0-preview.29

- Smaller download: the app is built only for 64-bit ARM phones such as the Galaxy S25, so the AI runtime is no longer included once for each processor type.
- Night merges (Night mode and Auto's low-light merge), after moon photos from the S25:
  - No more coloured streaks along the edges: where a shaken frame doesn't cover the picture, that frame is left out there instead of repeating its edge pixels.
  - A frame that can't be lined up (a big jolt) is dropped, and the photo's record says how many were left out.
  - Tighter rejection of things that moved between frames, so a bright moon in a shaken frame doesn't leave a smear.
  - A small, blown-out bright light (the moon, a lamp) now gets one extra short frame, and its detail is blended into the merged photo.
- Zoomed in, slow shutters are split into short frames even at modest ISO: at 3x auto exposure chose 1/8 s and the moon came out doubled. The handheld limit now follows the focal length.
- Photos saved without a look keep the camera's own file (no recompression), and now also record their settings in the EXIF comment.
- Camera screen: Settings moved into the top-left menu, so the Process, Look and Format chips show their full labels. While Auto is already going to merge frames for low light, the scene card says so instead of suggesting Night mode.

# S25 Camera Studio 0.9.0-preview.28

- Two on-device AI models are now bundled (about 100 MB, which is why the app is larger). They run on the phone's processor with no internet; licences are in assets/models/NOTICE.txt.
  - Depth Anything V2 Small estimates how far away each part of the photo is.
  - A SegFormer sky model finds the sky (and water and people) pixel by pixel.
- Lens blur › Keep sharp › Depth: things at the distance of the focus point stay sharp, and nearer and farther things blur, like a real wide-aperture lens. Move the focus point with the sliders.
- Relight (Adjust): Near light, Far light and Near warmth change brightness by distance, for example brightening your subject and darkening the background.
- Sky (Style): replaces the sky with a built-in sky drawn by the app (Clear blue, Soft clouds, Sunset, Dramatic, Blue hour). The new sky's horizon sits on the real one, its lowest part takes on the real haze, and Relight scene tints the land to match. New clouds gives a different cloud pattern.
- Sky masks (Areas › Sky, and Apply to › Sky) now use the sky model instead of guessing from colour and position.
- Self-test: at 3x the S25 picks the main camera itself indoors or in dim light, and apps can't override that on this phone. The self-test now shows this as N/A with the reason, instead of a failure that pointed to the Telephoto setting, which the phone ignores. The zoom itself is still checked, and 10x does reach the telephoto. Focus ∞ notes that the camera reports its farthest calibrated position (10 m) rather than exactly infinity.
- HDR ghosting fixed: a TV picture or a person moving between the bracketed frames showed up doubled (seen on the S25: the face on the TV). The fusion now finds what changed between frames after matching their brightness, and takes those areas from the middle frame only. Still parts of the scene are fused as before.
- Camera screen: the three top chips (Process, Look, Format) share the row equally, so Format is no longer cut off behind the Tune button. The selected mode's label sits level with the others. The scene card is shorter. The readout shows "MANUAL" only when you set the exposure yourself; when a preset fixes it (for example a faster shutter while the phone is moving) it says "EXP set by preset".
- Each model runs once per photo, the first time a tool needs it; expect a second or two on the S25 (not yet measured on the phone; about 0.5 s and 0.9 s on a desktop processor). Exports run the models at full quality too.

# S25 Camera Studio 0.9.0-preview.27

- Erase brush (editor › Fix › Erase): brush over wires, signs, litter or small objects and they are filled in from the area around them, with matching grain. Works on the phone; best over fairly plain backgrounds. Small, medium and large brushes; undo the last stroke or clear all.
- Merge HDR (Library): select 2-5 shots of the same scene taken at different brightness and tap Merge HDR. They are aligned for small hand movement and fused into a new photo; the originals are kept.

# S25 Camera Studio 0.9.0-preview.26

- Every button checked for a purpose:
  - Focus "Track" now follows the main subject (the largest face, else the largest detected object), moving focus and exposure with it. Before, it behaved exactly like AF-C.
  - Settings › Telephoto: once the phone is seen ignoring the direct telephoto request (the S25 does), the switch is turned off and shown as unavailable with the reason, instead of a switch that does nothing.
  - Preset tags are shown as labels, not as chips that look tappable but did nothing.
- New editor tools inspired by Luminar, all on the phone with no internet:
  - Enhance: one-tap Enhance (the Auto button, or the slider) measures the photo and balances light and colour, adds vibrance and skin-safe structure. Plus Golden Hour (warm low-sun light on the brighter areas), Foliage (richer or calmer greens only, skies and skin untouched) and Structure (local contrast that leaves skin alone).
  - Portrait: Skin smoothing (keeps some texture and the outline of eyes and lips), Shine removal and Face light. Skin is found by colour, so other skin-coloured things can be affected too; each slider starts at 0.
  - Enhance is on the Faves row by default. Both show in History and can be removed on their own.
- Not added: generative erase (needs the internet), and depth blur, relighting and sky replacement, which need extra on-device AI models that haven't been chosen or tested yet.

# S25 Camera Studio 0.9.0-preview.25

- Tidier camera screen, following common camera-app layout rules:
  - Buttons never wrap their label (the "Night mode" fix button broke into "Night / mod / e").
  - The scene card has one size and place in every state (suggestion, warning, unsure): full width, fixed height, fix button on the right.
  - Zoom buttons are equal-size circles in one shared capsule; the selected one is larger and highlighted.
  - Top-bar chips say what they are: a small caption (PROCESS, LOOK, FORMAT) over the current value, evenly spaced.
  - The lens line ("Wide · 45mm · 2.0x crop") sits on a dark capsule so it stays readable over bright scenes.
- Verified on the S25 (preview.24): with Settings › Telephoto on, 3x now really zooms in.

# S25 Camera Studio 0.9.0-preview.24

- Self-test, 3x lens: preview.23 on the S25 still showed "camera 5" at 3x, which means camera 6 sent no frame data of its own, so the direct-telephoto request was most likely ignored by the phone. The check now says that plainly and lists which lenses did report, instead of claiming the app streamed from camera 6.
- Settings › Telephoto: if the phone accepts the direct telephoto request but the telephoto sends no frames of its own within 1.5 s, the app now falls back to the camera's own lens choice and says so. Before, an ignored request could show a 1x view while the button said 3x.

# S25 Camera Studio 0.9.0-preview.23

- Self-test, 3x lens: with Settings › Telephoto on, the app streams straight from the telephoto (camera 6), but the S25's logical camera keeps reporting the lens it would choose itself (camera 5), so the check failed. When streaming from one lens directly, the lens and focal length are now read from that lens's own frame data. preview.22's self-test passed 16 of 17 on the S25. Focus and the 0.6x and 1x lenses now pass after the preview.20 fix.

# S25 Camera Studio 0.9.0-preview.22

- Sharp low-light photos in every mode and preset. In a dim restaurant on the S25, auto exposure chose 1/25 s at ISO 3156-7227 and the people and food came out soft from hand shake and movement. Now, when a handheld single shot would need a shutter slower than 1/45 s at ISO 1600 or above, the app takes 4-8 short frames (1/60 s with people in view, otherwise 1/50 s), aligns and merges them (moving parts are not doubled), then adds up to 2 EV of brightness to the merged, cleaner image. Applies to every mode and preset except Pro Manual, RAW, Ultra HDR and Astro, and not on a tripod. Settings › Shutter › "Sharp low-light shots" turns it off. The photo's EXIF record has a "Low light:" line with the frames, ISO, shutter and gain used.

# S25 Camera Studio 0.9.0-preview.21

- Pro Manual warns when its ISO and shutter no longer fit the light. On the S25 in a dim restaurant, Pro Manual kept ISO 99 and 1/125 s from earlier (about 4 stops too dark at EV 4.7), and the director only said "Low light". It now says "Manual exposure is about 4 stops too dark" (or too bright) and offers a one-tap "Match light", which sets ISO and shutter for the metered scene: the shutter slows to as long as 1/30 s first so ISO stays near 800, and you stay in manual.

# S25 Camera Studio 0.9.0-preview.20

- Settings self-test fixes. With Settings › Telephoto on and the camera zoomed to 3x or more, the test kept streaming straight from the telephoto (camera 6) for every check, because a rebind used the zoom on screen instead of the one being tested. That made 0.5 m focus (closer than the telephoto can focus) and the 1x and 3x lens checks fail. The test now starts on the camera's own lens choice at 1x, binds each lens step for the zoom it tests, and waits up to 2.5 s for a lens switch to settle before reading it.
- The same rebind fix applies outside the test: a forced-telephoto rebind now always follows the zoom being applied.

# S25 Camera Studio 0.9.0-preview.19

- Selfie camera: only 1x is offered. The 2x and 8x buttons were just crops of the front sensor, not lenses. Pinch still zooms.
- Warnings now come with a one-tap fix next to them: "Night mode" for camera shake or a very dark scene (hidden when already in Night mode or on a tripod), and "Use 1x" when zoomed in the dark.
- Sunrise and sunset are recognised. When the scene labeler sees a sunset or sunrise, the light is read as golden hour (not "Overcast") and a landscape preset is suggested. Before, a 07:38 sunrise through glass came out "Sky · Overcast, not sure what this is".
- The grid now covers only the picture, not the black bars above and below it.

# S25 Camera Studio 0.9.0-preview.18

- Much better scene recognition. ML Kit's built-in labeler knows only about 400 labels and has no "laptop", "monitor" or "office", so on the S25 a desk with a monitor and a laptop came out as "Vehicle" (dark glossy screens look like car paint to it). The app now also runs EfficientNet-Lite2, a 1000-class ImageNet model (7 MB, bundled, fully on-device, Apache 2.0), and maps its classes (laptop, monitor, desk, dog breeds, dishes, cars...) onto the scene types.
- Indoor context: when the frame shows a desk, computer, chair, shelf or other furniture, "Vehicle" and "Building" guesses are heavily discounted.
- Each photo's record (Library, long-press; and the EXIF comment) now lists the labels the models saw, with confidence, so any wrong scene can be traced.

# S25 Camera Studio 0.9.0-preview.17

- A floor or wall indoors at night is no longer called "Sky". At indoor brightness a weak sky, snow, water or landscape guess from the labeler is ignored, so the scene shows as General instead.
- The "Very dark: use Night mode" warning only appears when the camera is actually struggling (ISO 3200 or more, a dark preview, or below EV 1). At EV 2.7 the S25 gave a bright, clean preview at ISO 2019, 1/33 s, and the warning was noise.

# S25 Camera Studio 0.9.0-preview.16

- Dim rooms no longer go black. When the phone moved, the app picked a fast "anti-shake" shutter (1/400 s at ISO 1591 in a room at EV 2.7), about 4 stops too dark. A shake-limited shutter may now cost at most 0.7 EV; beyond that the camera's auto exposure and stabilisation take over, with a "hold still" note.
- In low light (below EV 6) presets no longer use digital zoom: a food preset framed at 2x, a crop of the main sensor, so the photo was softer and noisier (ISO 3753) than Samsung Camera's 1x shot. It now stays at the lens's native framing; you can still zoom by hand.
- Faster look processing: the wide local-contrast ("clarity") step is computed on a downscaled image. Vibrant on a 12 MP photo went from about 3.1 s to 1.0 s in a 4-core benchmark (CIN 1.9 s to 0.7 s), so background saving finishes sooner.

# S25 Camera Studio 0.9.0-preview.15

- Luxury Editorial (LUX) no longer washes photos out. At 80% it lifted blacks to 8% grey, capped whites at 92%, lifted shadows further and softened local contrast, so a backlit window portrait came out grey and faded. Blacks now stay near black and whites reach about 97%; the muted palette, warm highlights and skin protection are unchanged. The Window Light preset no longer adds its own extra shadow lift.

# S25 Camera Studio 0.9.0-preview.14

- Shorter shutter lag: photos are now taken with zero shutter lag where the camera supports it (the frame already captured when you press), otherwise in minimum-latency mode. Before, every shot ran the camera's full "maximum quality" sequence, re-metering and waiting for exposure and focus to settle first. Settings > Shutter > Fast shutter switches back. RAW and Ultra HDR keep the maximum-quality capture.
- Every photo now records how it was made. Long-press a photo in the Library to see:
  - Camera used: the ISO, shutter, aperture, focal length, white balance, EV and flash the camera actually applied, read from the photo itself.
  - Preset (or none), mode and recognised scene.
  - Asked for: every setting the app requested (ISO, shutter, EV, WB, metering, focus, zoom, format, look and strength).
  The same text is written into the photo's EXIF user comment, so other apps can read it too.

# S25 Camera Studio 0.9.0-preview.13

- Faster shots: the shutter is ready again as soon as the camera delivers the photo. The thumbnail appears straight away, and the look is applied and saved in the background (a ring on the thumbnail shows photos still saving). Before, the full 12 MP photo was graded on one CPU core before the next shot was allowed.
- Look processing now uses all CPU cores (the S25 has 8), and the colour lookup no longer allocates memory for every pixel.
- Closer to Samsung Camera indoors (from a side-by-side shot of a plate of food: ours was 1/400 s at ISO 1684, darker and green; Samsung's was 1/100 s at ISO 500):
  - Presets keep auto white balance for indoor light instead of a fixed Kelvin. Kelvin only fixes warm against cool, not the green tint of LED and tube lights.
  - A preset whose only limit is a 1/30 s or slower shutter stays in auto exposure. Auto lets the S25's own multi-frame noise reduction run, which manual sensor settings switch off.
  - The fast shutter picked while the phone was moving is dropped once the phone has been held still for about 0.7 s.

# S25 Camera Studio 0.9.0-preview.12

- The camera is full screen, like the stock camera: no tab bar along the bottom, so the viewfinder and controls have more room. Presets, Looks, Editor and Library are in the new menu button (the grid icon, top left). The photo thumbnail still opens your latest photo. The other screens keep the tab bar, with Camera to come back.
- Less stacked over the viewfinder: the Smart Director chip hides while the manual panel is open, the manual panel is tighter, and the EV tab only appears in auto exposure (it did nothing with manual ISO and shutter).

# S25 Camera Studio 0.9.0-preview.11

- Ultra HDR: the viewfinder no longer goes nearly black. The look's live preview effect is now off while Ultra HDR is selected. Ultra HDR photos are saved as the camera makes them, without the look, so the viewfinder now matches the photo.
- Phone moving while the light stays the same: if the current shutter would blur by more than about 2 px, the mode is re-tuned (a higher ISO for a faster shutter). Before, this only happened when the light changed, so a food preset could stay at ISO 25 at 1/50 with a shake warning.

# S25 Camera Studio 0.9.0-preview.10

- Zoom is now written straight into every camera request as well as through CameraX. On the S25 the live view sometimes stayed at 1.0× (seen at 3× in a dim restaurant) even though the self-test zoomed correctly.
- Presets that pick the telephoto now ask for exactly 3×, the same as the button, instead of 2.95×.

# S25 Camera Studio 0.9.0-preview.9

## Telephoto at 3×
- Your preview.8 self-test showed that at 3× the S25 kept streaming from the main camera (camera 5) instead of the telephoto (camera 6). The logical camera picks the lens itself, and Samsung phones stay on the main camera indoors, in dim light, or when the subject is closer than the telephoto can focus.
- New option: **Settings › Telephoto › Always use the telephoto lens at 3× and above** (off by default). When it's on, the app streams straight from the telephoto through CameraX's physical-camera selection. Below 3× it goes back to the camera's own lens choice. If the phone refuses the direct stream, the app says so and falls back.
- The self-test now explains a lens mismatch, and with the option on it checks the telephoto stream against the lens the camera reports.

# S25 Camera Studio 0.9.0-preview.7

## Fixes from the auto-rickshaw test on the S25
- No more "ISO not applied: asked 37, camera used 48" at 0.6×. Settings are now checked against the lens actually in use: the ultra-wide's lowest ISO is 48, so the camera using 48 is correct.
- Moving phone (vehicle, walking): when the gyroscope shows the phone is moving, presets keep the shutter fast enough for about 2 px of blur, even presets that normally use auto exposure. A note explains why.
- A dim foreground with clipped daylight (inside a vehicle, a doorway, a room with a window) is now "Mixed lighting", not "Indoor cool light".
- A burst now shows "Saving burst 3/10" while each frame gets its look and is saved. Before, there was only a spinner, so it looked stuck.
- Zoom could be lost after the camera reconfigured: the readout said 8× while the camera stayed at 1×. Zoom is now sent again after every rebind, and whenever the camera reports a different ratio than requested.
- Sunrise and sunset (warm light under 4800K) read as golden hour, not "Bright sunlight".
- The look button shows the name ("Cinematic 60%" instead of "CIN 60%"). The histogram is smaller, and the readout shows "MANUAL" as one tag.

# S25 Camera Studio 0.9.0-preview.6

## Smart Director is more honest
- No mode or preset is suggested below 55% confidence. The chip says "Not sure what this is · no suggestion".
- A face on a poster, painting or screen doesn't count as a person if the labeler sees artwork. A face detector alone can't always tell, so this depends on those labels.
- If the director is still showing an earlier subject, the sheet says so.
- A nearly black preview is no longer named (it had been called "Sky" in a dark room). Night sky also needs the phone to be steady.
- In very dark scenes it says to use Night mode, and to use 1× when zoomed in.
- The sheet describes white balance as warm, neutral or cool. The exact number is only in the live readout, so the two no longer disagree.

## Camera
- The preview can use slower shutter speeds in the dark, picked from the frame-rate ranges the camera reports, so it's no longer nearly black at the highest ISO.
- The Smart Director sheet no longer runs under the navigation bar.
- Top-bar labels are short so they fit: "MAX", "RAW+J", and "NAT" (with a percentage only below 100%).
- The suggestion chip sits above the lens buttons, out of the middle of the frame.
- Accessibility: mode tabs have 48 dp targets and a clear selected marker, self-test results show Pass or Fail as text, and manual sliders announce their value.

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

## Fixes from S25 screenshots
- Tea and food on white tiles was called "Snow". Food and drink labels now win, and snow, sky, landscape and water need outdoor brightness.
- Kelvin white balance now uses the S25's own colour calibration (the sensor's colour matrices), not a generic sRGB formula. This fixes the blue cast when 3200K was set under warm indoor light. If a phone doesn't report calibration, the nearest white-balance preset is used and the readout shows "AWB auto" instead of a made-up number.
- Switching modes resets white balance, metering and exposure compensation to auto unless you locked them, so one preset's 3200K no longer carries into the next mode.
- The camera screen stays upright when you turn the phone, like the stock camera: icons rotate and photos are still saved the right way up. Before, the preview turned into a narrow sideways strip with overlapping controls.
- The readout (ISO, shutter, WB, zoom, EV) no longer splits values across lines, the Smart Director chip shows two lines so warnings aren't cut off, and the director sheet uses higher-contrast colours.
- The tele button shows 3× instead of 2.9×.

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
