package com.s25studio.camera.processing

import android.graphics.Bitmap
import android.net.Uri
import android.provider.MediaStore
import androidx.camera.core.ImageCapture
import com.s25studio.camera.camera.CameraController
import com.s25studio.camera.camera.MotionSensor
import com.s25studio.camera.data.MediaRepository
import com.s25studio.camera.data.PhotoDao
import com.s25studio.camera.data.PhotoEntity
import com.s25studio.core.model.CameraMode
import com.s25studio.core.model.CaptureSettings
import com.s25studio.core.model.DriveMode
import com.s25studio.core.model.ImageFormat
import com.s25studio.core.model.LensInfo
import com.s25studio.core.model.LookId
import com.s25studio.engine.exposure.ExposureEngine
import com.s25studio.engine.exposure.HdrPlan
import com.s25studio.engine.imaging.ArgbImage
import com.s25studio.engine.imaging.Detail
import com.s25studio.engine.imaging.EditRecipe
import com.s25studio.engine.imaging.EditRenderer
import com.s25studio.engine.imaging.PortraitFinish
import com.s25studio.engine.imaging.computational.HdrFusion
import com.s25studio.engine.imaging.computational.HighlightRecovery
import com.s25studio.engine.imaging.computational.MoonShot
import com.s25studio.engine.imaging.computational.Panorama
import com.s25studio.engine.imaging.computational.Stacker
import com.s25studio.engine.exposure.LongExposurePlanner
import com.s25studio.core.model.PhotoTimer
import com.s25studio.core.model.ShutterFormat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.async
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.abs

data class CaptureMeta(
    val mode: CameraMode,
    val presetId: String?,
    val summary: String,
    val stripLocation: Boolean,
    val keepOriginal: Boolean,
    val jpegQuality: Int,
    /** Settings > Save as PNG: lossless output (photos with a look applied; untouched files stay as shot). */
    val png: Boolean = false,
    /** Scene brightness metered from the live view (EV100), the reference for built long exposures. */
    val meteredEv100: Double? = null,
    /** Zoom beyond the nearest optical lens (1 = optical). */
    val digitalZoom: Float = 1f,
    /** What people in the photo get as it is saved. */
    val finish: PortraitFinish = PortraitFinish(),
    /** Grain cleaning and light balance for this photo. */
    val photoFinish: com.s25studio.engine.imaging.FinishPlan = com.s25studio.engine.imaging.FinishPlan.NONE,
    /** Runs from the moment this is made, which is the press. Photos of a series each get their own. */
    val timer: PhotoTimer = PhotoTimer(),
    /** Auto Scene's small colour touch for the scene (see SceneColour). */
    val grade: com.s25studio.engine.color.GlobalGrade = com.s25studio.engine.color.GlobalGrade.NEUTRAL,
)

sealed interface CaptureProgress {
    data class Countdown(val secondsLeft: Int) : CaptureProgress
    data class Frames(val done: Int, val total: Int, val label: String) : CaptureProgress
    data class Processing(val label: String) : CaptureProgress
}

data class CaptureOutcome(
    val photoIds: List<Long>,
    val message: String,
    /** Single shots: small preview decoded straight from the camera's JPEG, shown before saving finishes. */
    val quickThumb: Bitmap? = null,
    /** Single shots: look processing and saving continue in the background; completes with the saved photo. */
    val pendingSave: kotlinx.coroutines.Deferred<CaptureOutcome>? = null,
    /** Frames at other exposures were taken: the live meter's history no longer counts. */
    val exposureChanged: Boolean = false,
)

/**
 * Orchestrates drive modes (single, timer, burst, bracket, interval, HDR, night and long-exposure
 * stacks) and turns captured frames into saved, non-destructively editable photos.
 */
class CapturePipeline(
    private val camera: CameraController,
    private val media: MediaRepository,
    private val photos: PhotoDao,
    private val motion: MotionSensor,
    private val people: PeopleFinder,
    private val models: SceneModels,
) {
    private val renderer = EditRenderer()

    /**
     * Saving outlives the shutter press: the next shot can be taken while earlier ones are graded
     * and written. One save at a time keeps full-resolution buffers from piling up in memory; each
     * save itself uses every CPU core.
     */
    private val saveScope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + Dispatchers.Default)
    private val saveLock = kotlinx.coroutines.sync.Mutex()

    /** [night]: a handheld low-light plan (see HandheldNight) to use instead of one slow frame for a single shot. */
    suspend fun capture(s: CaptureSettings, lens: LensInfo, meta: CaptureMeta, progress: (CaptureProgress) -> Unit,
                        night: com.s25studio.engine.exposure.HandheldNight.Plan? = null,
                        people: com.s25studio.engine.exposure.PeopleShutter.Plan? = null,
                        /** Auto Scene: share of the view washed out to white; set when Auto should merge exposures for it. */
                        autoHdrClip: Float? = null,
                        /** Faces seen in the live view (normalised, upright), so an exposure merge can keep them bright. */
                        faces: List<com.s25studio.engine.imaging.computational.FaceLift.Box> = emptyList(),
                        /** The moon may be in view. */
                        moonHint: MoonHint? = null,
                        /** The auto HDR is for a sunset: only for what the photo's record and the message say. */
                        sunset: Boolean = false,
                        /** The auto HDR is for the sun (or the moon at dusk) in the sky: only for the record and the message. */
                        sunInSky: Boolean = false,
                        /** The auto HDR's exposures, in stops from the normal one. */
                        autoEvs: List<Float> = listOf(-2f, -1f, 0f),
                        /** The pale moon in a daytime sky: exposed as it is, with more contrast on its disc. */
                        dayMoon: MoonHint? = null,
                        /** HDR mode: its frames. */
                        hdr: HdrPlan.Plan? = null,
                        /** Let the phone's own Night processing take it (see PhoneNight); the app's merge is the backup. */
                        phoneNight: Boolean = false): CaptureOutcome {
        if (s.timerSeconds > 0 && s.drive != DriveMode.INTERVAL) {
            for (i in s.timerSeconds downTo 1) { progress(CaptureProgress.Countdown(i)); delay(1000) }
            meta.timer.restart()
        }
        // Single focus (AF-S) holds its distance until told to focus: without this, a photo kept the last one, close or far.
        meta.timer.camera(frames = 0) { camera.focusForShot() }
        if (moonHint != null) moon(s, lens, meta, night, moonHint, progress)?.let { return it }
        if (phoneNight) {
            val why = try { return phoneNight(s, meta, progress) } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                e.message ?: e.javaClass.simpleName
            }
            // The camera was switched and back: its settings have to reach the sensor again before the app's own frames.
            meta.timer.camera(frames = 0) { delay(800) }
            return capture(s.copy(timerSeconds = 0), lens, meta.copy(summary = meta.summary + "\nThe phone's own night processing failed ($why), so the app merged its own"),
                progress, night, people, autoHdrClip, faces, null, sunset, sunInSky, autoEvs, dayMoon, hdr)
        }
        return when (s.drive) {
            DriveMode.SINGLE, DriveMode.TIMER -> if (night != null) {
                stack(s.copy(stackFrames = night.frames), lens, meta.copy(summary = meta.summary + "\nLow light: ${night.note}"), progress,
                    Stacker.Mode.DENOISE, frameExposure = night.iso to night.shutterNs, gainEv = night.gainEv, pickSharpest = night.pickSharpest)
                    .let { it.copy(message = "Low light: merged ${night.frames} sharp frames instead of one blurry one") }
            } else if (autoHdrClip != null && lens.supportsManualSensor) {
                // A bright window or sky behind the subject: the normal frame plus two darker ones (same ISO,
                // shorter shutters, so nothing gets more blur than the normal frame), fused, with deghosting.
                // With people in view, the normal frame uses the faster face shutter too (and the darker
                // frames are shorter still), so faces are as sharp as without the merge.
                bracket(s.copy(bracketEvs = autoEvs), lens,
                    meta.copy(summary = meta.summary + "\nProcessing: auto HDR, " + (if (sunset) "sunset" else if (sunInSky) "the sun or a bright moon in the sky" else "${(autoHdrClip * 100).toInt()}% of the view was washed out to white") +
                        (people?.let { "; ${it.note}" } ?: "")), progress, fuse = true, faces = faces, base = people?.let { it.iso to it.shutterNs }, dayMoon = dayMoon,
                    message = if (sunset) "Sunset: merged several exposures to keep the colours of the sky and the sun" else if (sunInSky) "Bright sun or moon: merged several exposures to keep it and the sky around it" else "Bright background: merged several exposures to keep it")
            } else if (people != null) {
                // One frame at a faster shutter and higher ISO, then back to auto.
                camera.beginSequence()
                try {
                    camera.setExposureOverride(people.iso, people.shutterNs)
                    meta.timer.camera(frames = 0) { delay(300) }
                    single(s, meta.copy(summary = meta.summary + "\nProcessing: ${people.note}"))
                } finally { camera.endSequence(s) }
            } else single(s, meta, dayMoon)
            DriveMode.BURST -> burst(s, meta, progress)
            DriveMode.BRACKET -> bracket(s, lens, meta, progress, fuse = false)
            DriveMode.HDR_STACK -> if (hdr == null) bracket(s.copy(bracketEvs = listOf(-2f, 0f, 2f)), lens, meta, progress, fuse = true, faces = faces)
                else bracket(s.copy(bracketEvs = hdr.evs), lens, meta.copy(summary = meta.summary + "\nProcessing: HDR, ${hdr.note}"), progress, fuse = true, faces = faces,
                    base = hdr.iso to hdr.shutterNs, normalFrames = hdr.normalFrames, gainEv = hdr.gainEv)
            // At the camera's own exposure a very dark room stays dark and blotchy (S25, 29 Dec: ISO 7227, 1/25 s), so in
            // low light the frames and the brightness come from the same plan as every other photo's.
            DriveMode.NIGHT_STACK -> if (night != null) stack(s.copy(stackFrames = maxOf(s.stackFrames, night.frames)), lens, meta.copy(summary = meta.summary + "\nLow light: ${night.note}"), progress,
                    Stacker.Mode.DENOISE, frameExposure = night.iso to night.shutterNs, gainEv = night.gainEv, pickSharpest = night.pickSharpest)
                else stack(s, lens, meta, progress, Stacker.Mode.DENOISE)
            DriveMode.LONG_EXPOSURE_STACK -> longExposure(s, lens, meta, progress)
            DriveMode.INTERVAL -> interval(s, meta, progress)
        }
    }

    /** A dim photo taken and processed by the phone's own Night mode; the look's colours go on top. Throws when that fails. */
    private suspend fun phoneNight(s: CaptureSettings, meta: CaptureMeta, progress: (CaptureProgress) -> Unit): CaptureOutcome {
        progress(CaptureProgress.Processing("Night photo: hold still"))
        val f = File(media.tempDir(), "phone_night.jpg")
        val (times, bytes) = try {
            val t = meta.timer.camera(frames = 0) { camera.capturePhoneNight(f) { p -> progress(CaptureProgress.Processing(if (p < 100) "Night photo: hold still, $p%" else "Night photo: finishing")) } }
            t to f.readBytes()
        } finally { f.delete() }
        withContext(Dispatchers.Default) {
            val small = BitmapIO.toArgb(BitmapIO.decodeUpright(bytes, 128))
            check(small.pixels.any { p -> maxOf((p shr 16) and 255, (p shr 8) and 255, p and 255) > 12 }) { "the photo was black" }
        }
        val msg = "Night photo with the phone's own processing"
        // The phone has already reduced noise and sharpened: like a digital zoom, the look adds only its colours.
        val m = meta.copy(digitalZoom = maxOf(meta.digitalZoom, 2f), photoFinish = com.s25studio.engine.imaging.FinishPlan.NONE, summary = meta.summary +
            "\nProcessing: the phone's own Night processing (Android camera extension), $times; the phone chose the exposure, so the EV above was not used")
        val base = media.newBaseName("S25N")
        val save = saveScope.async { saveLock.withLock { meta.timer.startsAfterOthers(); CaptureOutcome(listOf(processAndSave(bytes, base, s.look, s.lookIntensity, m, null)), msg) } }
        return CaptureOutcome(emptyList(), msg, thumbOf(bytes, meta.finish.mirror), save, exposureChanged = true)
    }

    private suspend fun single(s: CaptureSettings, meta: CaptureMeta, dayMoon: MoonHint? = null): CaptureOutcome {
        val base = media.newBaseName()
        val jpeg = File(media.tempDir(), "$base.jpg")
        var rawUri: Uri? = null
        if (s.format.needsRaw && camera.state.value.supportsRawJpeg) {
            val rawOpts = ImageCapture.OutputFileOptions.Builder(
                media.context().contentResolver, MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY),
                media.mediaStoreValues("$base.dng", "image/x-adobe-dng"),
            ).build()
            rawUri = meta.timer.camera { camera.captureRawAndJpeg(rawOpts, jpeg) }
        } else {
            meta.timer.camera { camera.captureJpegToFile(jpeg) }
        }
        val bytes = jpeg.readBytes()
        jpeg.delete()
        val msg = if (s.format.needsRaw && rawUri == null) "Saved JPEG (RAW not supported by this camera configuration)" else if (rawUri != null) "Saved RAW + JPEG" else "Saved"
        val thumb = thumbOf(bytes, meta.finish.mirror && s.format != ImageFormat.ULTRA_HDR)
        val save = saveScope.async {
            saveLock.withLock {
                meta.timer.startsAfterOthers()
                val moon = dayMoon?.let { BitmapIO.toArgb(BitmapIO.decodeUpright(bytes, 4096)).takeIf { img -> liftDayMoon(img, dayMoon) } }
                val id = if (moon != null) saveProcessed(moon, bytes, base, s.look, s.lookIntensity, meta, Detail(), "day moon: more contrast on its disc", meta.digitalZoom)
                    else processAndSave(bytes, base, s.look, s.lookIntensity, meta, rawUri, passthrough = s.format == ImageFormat.ULTRA_HDR)
                CaptureOutcome(listOf(id), msg)
            }
        }
        return CaptureOutcome(emptyList(), msg, thumb, save)
    }

    /** A small preview from the camera's own JPEG, shown while the photo is still being finished. */
    private suspend fun thumbOf(bytes: ByteArray, mirror: Boolean): Bitmap? =
        withContext(Dispatchers.Default) { runCatching { BitmapIO.decodeUpright(bytes, 256).let { if (mirror) BitmapIO.mirror(it) else it } }.getOrNull() }

    /** Where the moon may be: the 35 mm focal length in use, which says how big it must be, and the lights in the live view of that size. */
    data class MoonHint(val focalEq35: Double, val spots: List<com.s25studio.core.model.LightSpot>)

    private fun liftDayMoon(img: ArgbImage, hint: MoonHint): Boolean =
        hint.spots.firstOrNull()?.let { MoonShot.pale(img, hint.focalEq35, it.x to it.y) } == true

    /**
     * The moon at its own exposure (see [MoonShot]): a first frame checks that it really is the moon, more of
     * them are merged. With only sky around it that is the photo; with roofs or a street in view, the moon goes
     * into the normal night merge. Null when the first frame doesn't show the moon; the shot then goes on as usual.
     */
    private suspend fun moon(s: CaptureSettings, lens: LensInfo, meta: CaptureMeta, night: com.s25studio.engine.exposure.HandheldNight.Plan?,
                             hint: MoonHint, progress: (CaptureProgress) -> Unit): CaptureOutcome? {
        val focalEq35 = hint.focalEq35
        val r = camera.state.value.readout
        val nightExposure = night?.let { it.iso to it.shutterNs } ?: r.iso?.let { i -> r.exposureNs?.let { i to it } }
        suspend fun frame(): Pair<ByteArray, ArgbImage> {
            val f = File(media.tempDir(), "moon.jpg")
            meta.timer.camera { camera.captureJpegToFile(f) }
            val bytes = f.readBytes(); f.delete()
            return bytes to withContext(Dispatchers.Default) { BitmapIO.toArgb(BitmapIO.decodeUpright(bytes, 4096)) }
        }
        val looks = ExposureEngine.moonLooks(lens, hint.spots, r.iso?.let { i -> r.exposureNs?.let { i * (it / 1e9) } })
        var iso = 0; var t = 0L
        val parts = mutableListOf<Pair<ArgbImage, MoonShot.Found>>()
        var first: Triple<ByteArray, ArgbImage, MoonShot.Found>? = null
        val foreground: Boolean
        // The user's own focus distance or white balance stays.
        val daylight = s.whiteBalance == com.s25studio.core.model.WhiteBalance.Auto
        val chooseFocus = lens.supportsManualFocus && s.focus !is com.s25studio.core.model.FocusStrategy.Manual
        camera.beginSequence()
        try {
            camera.moonOverride(infinity = if (chooseFocus) true else null, daylight = daylight)
            progress(CaptureProgress.Processing("Checking for the moon"))
            var found: Pair<Pair<ByteArray, ArgbImage>, MoonShot.Found>? = null
            var light = 0.0
            // A longer exposure is tried only while the frame stays dark there; anything else seen isn't the moon.
            val givenUp = mutableSetOf<com.s25studio.core.model.LightSpot?>()
            var tried = 0
            for (l in looks) {
                if (l.spot in givenUp) continue
                if (tried++ == MAX_MOON_LOOKS) break
                val (i, ns) = ExposureEngine.moonFrame(lens, l.light, focalEq35) ?: return null
                iso = i; t = ns; light = l.light
                camera.setExposureOverride(iso, t)
                meta.timer.camera(frames = 0) { delay(400) }
                val p = frame()
                val look = withContext(Dispatchers.Default) { MoonShot.look(p.second, focalEq35, l.spot?.let { it.x to it.y }) }
                if (look.moon?.let { p to it }.also { found = it } != null) break
                if (!look.dark) givenUp += l.spot
            }
            val (probe, at) = found ?: return null
            // From here on it is looked for where it was just seen.
            var last = at
            suspend fun find(img: ArgbImage) = withContext(Dispatchers.Default) { MoonShot.find(img, focalEq35, last.cx / img.width to last.cy / img.height) }?.also { last = it }
            // A low or hazy moon is dimmer than a high one: set the exposure by the moon just measured.
            val ev = MoonShot.correctionEv(at)
            if (abs(ev) > 0.3) {
                val next = ExposureEngine.moonFrame(lens, light * Math.pow(2.0, ev), focalEq35) ?: return null
                iso = next.first; t = next.second
                camera.setExposureOverride(iso, t)
                meta.timer.camera(frames = 0) { delay(400) }
            } else { first = Triple(probe.first, probe.second, at); parts += MoonShot.crop(probe.second, at) }
            var tries = 0
            val want = MoonShot.frames(iso)
            var autofocus = false; var compared = !chooseFocus
            while (parts.size < want && tries++ < want + 3) {
                // One frame with autofocus: where the lens' infinity mark is off, it is the sharper way, and the rest use it.
                if (!compared && parts.size == 1) { autofocus = true; compared = true; camera.moonOverride(infinity = false, daylight = daylight); meta.timer.camera(frames = 0) { delay(700) } }
                progress(CaptureProgress.Frames(parts.size, want, "Moon"))
                val (bytes, img) = frame()
                val f = find(img)
                if (f != null) { if (first == null) first = Triple(bytes, img, f); parts += MoonShot.crop(img, f) }
                if (autofocus && parts.size <= 2 && (f == null || MoonShot.sharpness(parts[1].first, parts[1].second) < MoonShot.sharpness(parts[0].first, parts[0].second) * 1.1f)) {
                    autofocus = false; camera.moonOverride(infinity = true, daylight = daylight); meta.timer.camera(frames = 0) { delay(400) }
                }
            }
            val f = first ?: return null
            foreground = if (nightExposure == null) false else {
                camera.setExposureOverride(nightExposure.first, nightExposure.second)
                meta.timer.camera(frames = 0) { delay(400) }
                val dark = frame().second
                withContext(Dispatchers.Default) { MoonShot.hasForeground(dark, f.third) || MoonShot.skyWorthKeeping(dark) }
            }
        } finally {
            camera.endSequence(s)
            // The next frames may show a street close by: let the lens come back from infinity first.
            if (chooseFocus) { camera.focusForShot(); delay(600) }
        }
        val (bytes, img, at) = first ?: return null
        val patch = withContext(Dispatchers.Default) { MoonShot.merge(MoonShot.sharpest(parts)) }
        val moonLight = iso * (t / 1e9)
        val note = "moon: ${parts.size} frames at its own exposure, ISO $iso, 1/${(1e9 / t).toInt()} s"
        // A moon in haze needs nearly the night's own exposure. The sky around it then comes from a merge as well:
        // at the moon's exposure when there is only sky, so it stays dark instead of a lifted, noisy grey.
        val dim = nightExposure != null && kotlin.math.log2(nightExposure.first * (nightExposure.second / 1e9) * Math.pow(2.0, night?.gainEv ?: 0.0) / moonLight) < MoonShot.DIM_STOPS
        if (!foreground && iso >= MoonShot.NOISY_ISO) return stack(s.copy(stackFrames = 4), lens, meta.copy(summary = meta.summary + "\nLow light: $note"), progress,
            Stacker.Mode.DENOISE, frameExposure = iso to t, moon = MoonPatch(at, patch, focalEq35, dim = true))
            .copy(message = "Moon: merged ${parts.size} frames at its own exposure")
        if (foreground) return stack(s.copy(stackFrames = night?.frames ?: s.stackFrames.coerceIn(4, 8)), lens,
            meta.copy(summary = meta.summary + "\nLow light: $note"), progress, Stacker.Mode.DENOISE,
            frameExposure = nightExposure, gainEv = night?.gainEv ?: 0.0, moon = MoonPatch(at, patch, focalEq35, dim))
            .copy(message = "Moon and night scene: each at its own exposure")
        progress(CaptureProgress.Processing("Merging the moon"))
        val out = withContext(Dispatchers.Default) { MoonShot.alone(img, at, patch) }
        val id = saveProcessed(out, bytes, media.newBaseName("S25MOON"), s.look, s.lookIntensity, meta.copy(photoFinish = com.s25studio.engine.imaging.FinishPlan.NONE), Detail(), note)
        return CaptureOutcome(listOf(id), "Moon: merged ${parts.size} frames at its own exposure")
    }

    private suspend fun burst(s: CaptureSettings, meta: CaptureMeta, progress: (CaptureProgress) -> Unit): CaptureOutcome {
        val n = s.burstCount.coerceIn(2, 30)
        val files = mutableListOf<Triple<String, File, PhotoTimer>>()
        for (i in 0 until n) {
            progress(CaptureProgress.Frames(i, n, "Burst"))
            val base = media.newBaseName("S25B")
            val f = File(media.tempDir(), "$base.jpg")
            // The first counts from the press, the others from their own turn.
            val timer = if (i == 0) meta.timer else PhotoTimer()
            timer.camera { camera.captureJpegToFile(f) }
            files += Triple(base, f, timer)
        }
        // Each frame is a full-resolution look render + JPEG encode, which takes a moment on the phone;
        // show a counter so a long burst doesn't look stuck.
        val ids = files.mapIndexed { i, (base, f, timer) ->
            timer.startsAfterOthers()
            progress(CaptureProgress.Frames(i, files.size, "Saving burst"))
            processAndSave(f.readBytes(), base, s.look, s.lookIntensity, meta.copy(timer = timer), null).also { f.delete() }
        }
        return CaptureOutcome(ids, "Saved $n burst frames")
    }

    private suspend fun bracket(s: CaptureSettings, lens: LensInfo, meta: CaptureMeta, progress: (CaptureProgress) -> Unit, fuse: Boolean,
                                faces: List<com.s25studio.engine.imaging.computational.FaceLift.Box> = emptyList(),
                                base: Pair<Int, Long>? = null, dayMoon: MoonHint? = null, message: String? = null,
                                /** The normal exposure is taken this many times and merged against noise, then lifted by [gainEv]. */
                                normalFrames: Int = 1, gainEv: Double = 0.0): CaptureOutcome {
        val asked = s.bracketEvs.ifEmpty { listOf(-2f, 0f, 2f) }
        val readout = camera.state.value.readout
        val baseIso = base?.first ?: s.iso ?: readout.iso
        val baseT = base?.second ?: s.shutterNs ?: readout.exposureNs
        val manual = lens.supportsManualSensor && baseIso != null && baseT != null
        // In bright light the fastest shutter stops the darkest frames from being any darker: each exposure is taken once.
        val evs = (if (fuse && manual) ExposureEngine.distinctBracket(baseT!!, asked, lens) else asked).toMutableList()
        val frames = mutableListOf<Pair<String, ByteArray>>()
        val moreNormal = mutableListOf<ByteArray>()
        camera.beginSequence()
        try {
            suspend fun take(i: Int, ev: Float): Pair<String, ByteArray> {
                progress(CaptureProgress.Frames(i, maxOf(evs.size, i + 1), if (fuse) "HDR bracket" else "Bracket %+.1f EV".format(ev)))
                if (manual) {
                    val t = ExposureEngine.bracketShutters(baseT!!, listOf(ev), lens).first()
                    camera.setExposureOverride(baseIso!!, t)
                } else camera.setEv(s.exposureCompensationEv + ev)
                meta.timer.camera(frames = 0) { delay(350) } // allow the new exposure to reach the sensor pipeline
                val base = media.newBaseName("S25BR")
                val f = File(media.tempDir(), "$base.jpg")
                meta.timer.camera { camera.captureJpegToFile(f) }
                val shot = base to f.readBytes(); f.delete()
                if (fuse && manual && ev == 0f) repeat(normalFrames - 1) {
                    val more = File(media.tempDir(), "hdr_normal.jpg")
                    meta.timer.camera { camera.captureJpegToFile(more) }
                    moreNormal += more.readBytes(); more.delete()
                }
                return shot
            }
            for (i in evs.indices) frames += take(i, evs[i])
            // Lit shops at night were white in the frame two stops down as well (S25, 28 Dec): then one more, darker still.
            if (fuse && manual) {
                val white = withContext(Dispatchers.Default) { HdrFusion.washedOut(BitmapIO.toArgb(BitmapIO.decodeUpright(frames[evs.indexOf(evs.min())].second, 512))) }
                HdrPlan.darker(evs, white, baseT!!, lens)?.let { ev -> frames.add(0, take(evs.size, ev)); evs.add(0, ev) }
            }
        } finally {
            camera.endSequence(s)
        }
        if (!fuse) {
            progress(CaptureProgress.Processing("Saving bracket"))
            // They were taken together, so each one's time includes the whole series and the ones saved before it.
            val ids = frames.map { (b, bytes) -> processAndSave(bytes, b, s.look, s.lookIntensity, meta, null) }
            return CaptureOutcome(ids, "Saved ${ids.size} bracketed frames" + if (!manual) " (exposure compensation bracketing)" else "")
        }
        val normalAt = evs.indexOfFirst { kotlin.math.abs(it) < 0.01f }
        val shown = frames[normalAt.takeIf { it >= 0 } ?: (frames.size / 2)].second
        val done = message ?: "HDR: merged ${frames.size} exposures"
        // Merging takes seconds, and needs nothing more from the camera: the next photo can be taken meanwhile.
        val save = saveScope.async { saveLock.withLock { meta.timer.startsAfterOthers(); CaptureOutcome(listOf(fuseAndSave(s, meta, frames, evs, normalAt, moreNormal, gainEv, faces, dayMoon)), done) } }
        return CaptureOutcome(emptyList(), done, thumbOf(shown, meta.finish.mirror), save, exposureChanged = true)
    }

    private suspend fun fuseAndSave(s: CaptureSettings, meta: CaptureMeta, frames: List<Pair<String, ByteArray>>, evs: List<Float>, normalAt: Int, moreNormal: List<ByteArray>, gainEv: Double,
                                    faces: List<com.s25studio.engine.imaging.computational.FaceLift.Box>, dayMoon: MoonHint?): Long {
        var faceNote = ""
        val fused = withContext(Dispatchers.Default) {
            fun read(b: ByteArray) = BitmapIO.toArgb(BitmapIO.decodeUpright(b, 4096))
            // First, while the other frames aren't in memory yet.
            val merged = if (moreNormal.isEmpty() || normalAt < 0) null else
                Stacker(Stacker.Mode.DENOISE, noiseSigma = 0.03f, maxFrames = moreNormal.size + 1).also { st -> st.add(read(frames[normalAt].second)); moreNormal.forEach { st.add(read(it)) } }
                    .result(gainEv)
            val imgs = frames.mapIndexed { i, f -> if (i == normalAt && merged != null) merged else read(f.second) }
            HdrFusion.fuse(imgs, normal = normalAt).also { out ->
                // Keep faces as bright as in the normal exposure (the merge can pull them down next to a window).
                val normal = imgs[normalAt.takeIf { it >= 0 } ?: (imgs.size / 2)]
                val g = com.s25studio.engine.imaging.computational.FaceLift.apply(out, normal, faces)
                if (g < 0.999) faceNote = ", faces lifted to their normal brightness"
                dayMoon?.let { liftDayMoon(out, it) }
            }
        }
        val id = saveProcessed(fused, frames[normalAt.takeIf { it >= 0 } ?: (frames.size / 2)].second, media.newBaseName("S25HDR"), s.look, s.lookIntensity,
            meta.copy(summary = meta.summary + faceNote.takeIf { it.isNotEmpty() }?.let { "\nProcessing: HDR$it" }.orEmpty()), Detail(), "HDR fusion of ${frames.size} exposures (${evs.joinToString { "%+.0f".format(it) }} EV)", frames = moreNormal.size + 1, gainEv = gainEv)
        return id
    }

    /**
     * Library "Merge HDR": fuses 2-5 saved photos of the same scene taken at different brightness
     * (aligned for small hand movement) into one new photo. The originals stay as they are.
     */
    suspend fun mergeSaved(sources: List<ByteArray>, stripLocation: Boolean, jpegQuality: Int): Long {
        val timer = PhotoTimer()
        require(sources.size in 2..5) { "Pick 2 to 5 photos" }
        val imgs = withContext(Dispatchers.Default) { sources.map { BitmapIO.toArgb(BitmapIO.decodeUpright(it, 4096)) } }
        val w = imgs[0].width; val h = imgs[0].height
        val sized = imgs.map { im ->
            if (im.width == w && im.height == h) im
            else {
                // Same shot at a different size is fine; a different shape means different photos.
                require(kotlin.math.abs(im.width.toFloat() / im.height - w.toFloat() / h) < 0.01f) { "The photos have different shapes; pick shots of the same scene" }
                com.s25studio.engine.imaging.Px.resize(im, w, h)
            }
        }
        val fused = withContext(Dispatchers.Default) { HdrFusion.fuse(sized) }
        val note = "HDR merge of ${sources.size} saved photos"
        val meta = CaptureMeta(CameraMode.HDR, null, note, stripLocation, keepOriginal = false, jpegQuality = jpegQuality, timer = timer)
        return saveProcessed(fused, sources[sources.size / 2], media.newBaseName("S25HDR"), LookId.NONE, 1f, meta, Detail(), note)
    }

    /** [dim]: the merged photo's exposure is close to the moon's own, so it shows no white disc. */
    private class MoonPatch(val at: MoonShot.Found, val patch: MoonShot.Patch, val focalEq35: Double, val dim: Boolean)

    private suspend fun stack(
        s: CaptureSettings, lens: LensInfo, meta: CaptureMeta, progress: (CaptureProgress) -> Unit, mode: Stacker.Mode,
        align: Boolean = true, frameExposure: Pair<Int, Long>? = null, gainEv: Double = 0.0,
        /** The moon, already merged from frames at its own exposure, and where it was in them. */
        moon: MoonPatch? = null,
        /** Take all frames first, then merge onto the sharpest and leave out the blurred ones. */
        pickSharpest: Boolean = false,
    ): CaptureOutcome {
        val n = s.stackFrames.coerceIn(2, Stacker.MAX_SUPPORTED_FRAMES)
        val stacker = Stacker(mode, align = align, noiseSigma = 0.03f, maxFrames = n)
        var firstBytes: ByteArray? = null
        val waiting = mutableListOf<ByteArray>()
        var blurred = 0
        var recoverHighlights = false
        var recoverKind: HighlightRecovery.Kind? = null
        var shortFrame: ByteArray? = null
        var shortStops = 0f
        camera.beginSequence()
        try {
            if (frameExposure != null) {
                camera.setExposureOverride(frameExposure.first, frameExposure.second)
                meta.timer.camera(frames = 0) { delay(400) } // let the manual exposure reach the sensor before the first frame
            } else camera.lockAutoExposure(true)
            for (i in 0 until n) {
                // A film on a TV: the other frames show other pictures, so waiting for more of them gains nothing.
                if (stacker.sceneKeepsChanging) break
                progress(CaptureProgress.Frames(i, n, when (mode) { Stacker.Mode.DENOISE -> "Hold steady"; Stacker.Mode.LONG_EXPOSURE -> "Long exposure"; Stacker.Mode.LIGHTEN, Stacker.Mode.TRAILS -> "Light trails" }))
                val f = File(media.tempDir(), "stack_$i.jpg")
                meta.timer.camera { camera.captureJpegToFile(f) }
                val bytes = f.readBytes(); f.delete()
                if (pickSharpest) { waiting += bytes; continue }
                if (firstBytes == null) firstBytes = bytes
                withContext(Dispatchers.Default) {
                    val img = BitmapIO.toArgb(BitmapIO.decodeUpright(bytes, 4096))
                    if (i == 0 && mode == Stacker.Mode.DENOISE && moon == null) { recoverKind = HighlightRecovery.kind(img); recoverHighlights = recoverKind != null }
                    stacker.add(img)
                }
            }
            val chosen = com.s25studio.engine.imaging.computational.SharpestFrames.order(waiting) { it.size }
            blurred = waiting.size - chosen.size
            for ((i, bytes) in chosen.withIndex()) {
                if (i == 0) firstBytes = bytes
                withContext(Dispatchers.Default) {
                    val img = BitmapIO.toArgb(BitmapIO.decodeUpright(bytes, 4096))
                    if (i == 0 && mode == Stacker.Mode.DENOISE && moon == null) { recoverKind = HighlightRecovery.kind(img); recoverHighlights = recoverKind != null }
                    stacker.add(img)
                }
            }
            // Its picture has changed by now: a shorter frame would put another picture's detail into the bright parts.
            if (stacker.sceneKeepsChanging) recoverHighlights = false
            // A small blown-out light (the moon, a lamp): one short frame keeps its detail.
            if (recoverHighlights && lens.supportsManualSensor && lens.isoRange != null) {
                val r = camera.state.value.readout
                val frameIso = frameExposure?.first ?: r.iso
                val frameT = frameExposure?.second ?: r.exposureNs
                if (frameIso != null && frameT != null) {
                    val iso: Int; val t: Long
                    if (recoverKind == HighlightRecovery.Kind.MOON_LIKE) {
                        // "Looney 11": the sunlit moon is right at f/11, 1/ISO s; scaled to this lens' aperture.
                        iso = lens.isoRange!!.lower
                        val n = lens.apertures.firstOrNull() ?: 1.8f
                        t = ((n / 11.0) * (n / 11.0) / iso * 1e9).toLong()
                    } else {
                        // A screen, window or lamp: a few stops shorter keeps its detail above the noise
                        // (11 stops short turned a TV into black noise on the S25).
                        iso = frameIso
                        t = (frameT / Math.pow(2.0, HighlightRecovery.BRIGHT_AREA_STOPS.toDouble())).toLong()
                    }
                    progress(CaptureProgress.Processing("Keeping a bright spot's detail: one shorter frame"))
                    camera.setExposureOverride(iso, t)
                    meta.timer.camera(frames = 0) { delay(400) }
                    val f = File(media.tempDir(), "stack_short.jpg")
                    meta.timer.camera { camera.captureJpegToFile(f) }
                    shortFrame = f.readBytes(); f.delete()
                    shortStops = kotlin.math.log2((frameIso.toDouble() * frameT) / (iso.toDouble() * t)).toFloat()
                }
            }
        } finally {
            if (frameExposure == null) camera.lockAutoExposure(false)
            // Manual frames (the low-light plan or the short highlight frame) hand back to the normal settings.
            camera.endSequence(if (frameExposure != null || recoverHighlights) s else null)
        }
        progress(CaptureProgress.Processing("Merging ${stacker.frames} frames"))
        val result = withContext(Dispatchers.Default) {
            stacker.result(gainEv).also { out ->
                moon?.let { MoonShot.into(out, it.at, it.patch, it.focalEq35, it.dim) }
                shortFrame?.let { sb ->
                    val short = BitmapIO.toArgb(BitmapIO.decodeUpright(sb, 4096))
                    if (short.width == out.width && short.height == out.height) {
                        if (recoverKind == HighlightRecovery.Kind.WIDE_AREA) HighlightRecovery.compress(out, short, shortStops + gainEv.toFloat())
                        else HighlightRecovery.blend(out, short, shortStops + gainEv.toFloat())
                    }
                }
            }
        }
        val detail = if (mode == Stacker.Mode.DENOISE) Detail(sharpening = 0.25f, noiseReduction = 0.1f, colorNoiseReduction = 0.3f) else Detail()
        val merged = "${mode.name.lowercase()} stack of ${stacker.frames - stacker.rejected} frames" +
            (if (stacker.rejected > 0) " (${stacker.rejected} shaken frame(s) left out)" else "") +
            (if (stacker.sceneKeepsChanging) ", the picture kept changing so the first frame leads" else "") +
            (if (shortFrame != null) ", bright-light detail from a %.0f-stop shorter frame".format(shortStops) else "")
        val shift = stacker.offsets.maxOfOrNull { maxOf(abs(it.dx), abs(it.dy)) } ?: 0
        val note = merged + (if (blurred > 0) ", $blurred blurred frame(s) left out" else "") + (if (pickSharpest) ", built on the sharpest frame" else "") +
            (if (gainEv >= 0.05) ", brightened by %.1f EV".format(gainEv) else "") + ", hand moved up to $shift px"
        val id = saveProcessed(result, firstBytes!!, media.newBaseName("S25ST"), s.look, s.lookIntensity, meta, detail, note, frames = stacker.frames - stacker.rejected, gainEv = gainEv)
        return CaptureOutcome(listOf(id), "Merged ${stacker.frames} frames" + if (mode == Stacker.Mode.DENOISE) " (~%.1fx less noise)".format(stacker.expectedNoiseReduction) else "")
    }

    /**
     * Long exposure. Native when the sensor allows the requested time; otherwise (the Galaxy S25
     * tops out at 1/4-1/7 s) frames are taken at the longest shutter the sensor allows, with ISO
     * matched to the live metering, and averaged. Frame count follows the requested duration.
     */
    private suspend fun longExposure(s: CaptureSettings, lens: LensInfo, meta: CaptureMeta, progress: (CaptureProgress) -> Unit): CaptureOutcome {
        val maxHw = lens.maxExposureNs ?: 0L
        val requested = s.shutterNs?.takeIf { it > maxHw } ?: s.shutterNs ?: DEFAULT_LONG_EXPOSURE_NS
        if (lens.supportsManualSensor && maxHw > 0 && requested <= maxHw && s.iso != null) {
            progress(CaptureProgress.Processing("Exposing for ${ShutterFormat.format(requested)}"))
            return single(s.copy(shutterNs = requested), meta).copy(message = "Native ${ShutterFormat.format(requested)} exposure")
        }
        if (meta.mode == CameraMode.ASTRO) return stack(s, lens, meta, progress, Stacker.Mode.DENOISE)
        if (!lens.supportsManualSensor || maxHw <= 0) {
            val out = stack(s.copy(stackFrames = s.stackFrames.coerceAtLeast(8)), lens, meta, progress, Stacker.Mode.LONG_EXPOSURE)
            return out.copy(message = "Simulated long exposure by averaging ${s.stackFrames.coerceAtLeast(8)} auto-exposed frames")
        }
        val r = camera.state.value.readout
        // Reference exposure: the metered scene (ISO 100 and the time that suits this aperture). A preset's
        // ISO may already sit at the sensor floor for the long time, which would hide how bright it is.
        val n = (lens.apertures.firstOrNull() ?: 1.8f).toDouble()
        val refT = meta.meteredEv100?.let { (n * n / Math.pow(2.0, it) * 1e9).toLong() }
        val plan = if (refT != null) LongExposurePlanner.plan(requested, maxHw, 100, refT, lens.isoRange, lens.exposureTimeRangeNs?.lower ?: 1L)
            else LongExposurePlanner.plan(requested, maxHw, s.iso ?: r.iso, if (s.iso != null) s.shutterNs else r.exposureNs, lens.isoRange, lens.exposureTimeRangeNs?.lower ?: 1L)
        // Fireworks and night traffic: lights must add up into bright lines, not average away.
        val dark = meta.meteredEv100?.let { it < 6.0 } ?: false
        val trails = meta.presetId == "night.fireworks" || dark
        val out = stack(s.copy(stackFrames = plan.frames), lens, meta, progress, if (trails) Stacker.Mode.TRAILS else Stacker.Mode.LONG_EXPOSURE,
            frameExposure = plan.iso?.let { it to plan.perFrameNs })
        val shortFrames = if (plan.perFrameNs < maxHw) " Bright scene: frames kept short for a correct exposure, motion blurred across them (no ND filter needed)." else ""
        val nd = if (plan.overexposureEv >= 1f) " Still %.0f stops too bright even at the fastest shutter.".format(plan.overexposureEv) else ""
        return out.copy(message = "Built ${ShutterFormat.format(requested)}: ${plan.frames} x ${ShutterFormat.format(plan.perFrameNs)} frames " +
            (if (trails) "with light trails added up" else "averaged") + " (sensor limit ${ShutterFormat.format(maxHw)}).$shortFrames$nd")
    }

    private suspend fun interval(s: CaptureSettings, meta: CaptureMeta, progress: (CaptureProgress) -> Unit): CaptureOutcome {
        val n = s.intervalCount.coerceIn(2, 999)
        val ids = mutableListOf<Long>()
        val trails = if (meta.presetId == "astro.startrails") Stacker(Stacker.Mode.LIGHTEN, align = false) else null
        var first: ByteArray? = null
        for (i in 0 until n) {
            progress(CaptureProgress.Frames(i, n, "Interval"))
            val base = media.newBaseName("S25I")
            val f = File(media.tempDir(), "$base.jpg")
            val timer = if (i == 0) meta.timer else PhotoTimer()
            timer.camera { camera.captureJpegToFile(f) }
            val bytes = f.readBytes(); f.delete()
            if (first == null) first = bytes
            ids += processAndSave(bytes, base, s.look, s.lookIntensity, meta.copy(timer = timer), null)
            trails?.let { st -> withContext(Dispatchers.Default) { st.add(BitmapIO.toArgb(BitmapIO.decodeUpright(bytes, 4096))) } }
            if (i < n - 1) delay(s.intervalSeconds * 1000L)
        }
        trails?.let { st ->
            progress(CaptureProgress.Processing("Compositing star trails"))
            ids += saveProcessed(withContext(Dispatchers.Default) { st.result() }, first!!, media.newBaseName("S25TR"), s.look, s.lookIntensity, meta.copy(timer = PhotoTimer()), Detail(), "Lighten composite of $n frames")
        }
        return CaptureOutcome(ids, "Captured $n interval frames")
    }

    // ---------------- Panorama ----------------

    private var panoFrames = mutableListOf<Panorama.Frame>()
    private var panoFirstBytes: ByteArray? = null
    private var panoLastYaw = 0f

    fun panoramaActive() = panoFrames.isNotEmpty()

    suspend fun panoramaStart() {
        panoFrames = mutableListOf(); panoFirstBytes = null
        motion.resetYaw(); panoLastYaw = 0f
        camera.lockAutoExposure(true)
        panoramaCaptureFrame()
    }

    /** Called repeatedly by the UI while panning; captures when the phone has rotated far enough. */
    suspend fun panoramaTick(hfovRad: Float): Boolean {
        val yaw = motion.yawRad
        if (abs(yaw - panoLastYaw) >= hfovRad * 0.55f && panoFrames.size < 10) {
            panoramaCaptureFrame(); panoLastYaw = yaw; return true
        }
        return false
    }

    private suspend fun panoramaCaptureFrame() {
        val f = File(media.tempDir(), "pano_${panoFrames.size}.jpg")
        camera.captureJpegToFile(f)
        val bytes = f.readBytes(); f.delete()
        if (panoFirstBytes == null) panoFirstBytes = bytes
        val img = withContext(Dispatchers.Default) { BitmapIO.toArgb(BitmapIO.decodeUpright(bytes, 1800)) }
        // Panning right produces negative gyro rate around the vertical axis.
        panoFrames += Panorama.Frame(img, -motion.yawRad)
    }

    suspend fun panoramaFinish(hfovRad: Float, s: CaptureSettings, meta: CaptureMeta): CaptureOutcome {
        camera.lockAutoExposure(false)
        val frames = panoFrames.toList(); panoFrames = mutableListOf()
        if (frames.size < 2) return CaptureOutcome(emptyList(), "Panorama needs at least 2 frames; pan slowly sideways")
        val pano = withContext(Dispatchers.Default) { Panorama.stitch(frames, hfovRad) }
        val id = saveProcessed(pano, panoFirstBytes!!, media.newBaseName("S25PANO"), s.look, s.lookIntensity, meta, Detail(), "Panorama of ${frames.size} frames")
        return CaptureOutcome(listOf(id), "Panorama stitched from ${frames.size} frames")
    }

    // ---------------- Saving ----------------

    private suspend fun processAndSave(bytes: ByteArray, base: String, look: LookId, intensity: Float, meta: CaptureMeta, rawUri: Uri?, passthrough: Boolean = false): Long =
        withContext(Dispatchers.Default) {
            val original = if (meta.keepOriginal) media.storeOriginal(base, bytes) else null
            val recipe = EditRecipe(look = look, lookIntensity = intensity, digitalZoom = meta.digitalZoom, grade = meta.grade)
            val outBytes: ByteArray
            val w: Int; val h: Int
            if (passthrough || (look == LookId.NONE && !meta.finish.needsFaces && !meta.finish.mirror)) {
                // Ultra HDR / no look: keep the camera's encoded file untouched (no recompression).
                outBytes = bytes
                val b = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
                android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, b)
                w = b.outWidth; h = b.outHeight
                // EXIF is rewritten in place (no recompression) so these photos also record their settings;
                // Ultra HDR files are left byte-for-byte, so their gain map can't be disturbed.
                return@withContext insert(base, outBytes, bytes, original, rawUri, w, h, look, recipe, meta, rewriteExif = !passthrough, inPlace = true)
            }
            val shot = BitmapIO.decodeUpright(bytes)
            val (inputs, finished) = finish(shot, null, recipe, meta, isoOf(bytes))
            val rendered = renderer.render(inputs, finished)
            val bmp = BitmapIO.toBitmap(rendered)
            outBytes = if (meta.png) BitmapIO.encodePng(bmp) else BitmapIO.encodeJpeg(bmp, meta.jpegQuality)
            w = bmp.width; h = bmp.height
            bmp.recycle()
            insert(base, outBytes, bytes, original, rawUri, w, h, look, finished, noted(meta, finished), rewriteExif = true)
        }

    private suspend fun saveProcessed(img: ArgbImage, exifSource: ByteArray, base: String, look: LookId, intensity: Float, meta: CaptureMeta, detail: Detail, note: String, digitalZoom: Float = 1f,
                                      /** How many frames went into it, and how much it was brightened: what is left of their grain. */
                                      frames: Int = 1, gainEv: Double = 0.0): Long =
        withContext(Dispatchers.Default) {
            val recipe = EditRecipe(look = look, lookIntensity = intensity, detail = detail, digitalZoom = digitalZoom, grade = meta.grade)
            val (inputs, finished) = finish(if (meta.finish.needsFaces) BitmapIO.toBitmap(img) else null, img, recipe, meta, isoOf(exifSource), frames, gainEv)
            val rendered = renderer.render(inputs, finished)
            val bmp = BitmapIO.toBitmap(rendered)
            val outBytes = if (meta.png) BitmapIO.encodePng(bmp) else BitmapIO.encodeJpeg(bmp, meta.jpegQuality)
            // The merged result becomes the "original" for later re-editing (recipe re-applies only the look).
            val originalBytes = BitmapIO.encodeJpeg(BitmapIO.toBitmap(img), 97)
            val original = if (meta.keepOriginal) media.storeOriginal(base, originalBytes) else null
            val id = insert(base, outBytes, exifSource, original, null, bmp.width, bmp.height, look, finished.copy(detail = Detail()), noted(meta, finished).let { it.copy(summary = it.summary + "\nProcessing: " + note) }, rewriteExif = true)
            bmp.recycle()
            id
        }

    /** Looks for people in the photo and adds what [CaptureMeta.finish] and [CaptureMeta.photoFinish] ask for to the recipe, with the masks to render it. */
    private suspend fun finish(shot: Bitmap?, pixels: ArgbImage?, base: EditRecipe, meta: CaptureMeta, iso: Int?, frames: Int = 1, gainEv: Double = 0.0): Pair<EditRenderer.Inputs, EditRecipe> {
        val f = meta.finish
        fun EditRecipe.finished() = copy(finish = meta.photoFinish.finish(look, digitalZoom, iso, frames, gainEv, faceLight = portrait.faceLight > 0f))
        val img = pixels ?: BitmapIO.toArgb(shot!!)
        if (shot == null || !f.needsFaces) return EditRenderer.Inputs(img) to f.recipe(base, img, emptyList(), null).finished()
        val small = BitmapIO.scaleToLongEdge(shot, 1600)
        if (small !== shot) shot.recycle()
        val faces = people.faces(small)
        // First without the mask, which takes most of the time: most photos turn out not to need it.
        val wantsMask = f.blurs(faces) || (faces.isNotEmpty() && f.recipe(base, img, faces, null).needsPerson)
        val person = if (wantsMask) people.person(small, faces) else null
        val recipe = f.recipe(base, img, faces, person).finished()
        val depth = if (recipe.needsDepth) models.depth(small) else null
        return EditRenderer.Inputs(img, person, null, depth, null, faces) to recipe
    }

    private fun isoOf(jpeg: ByteArray): Int? = runCatching {
        androidx.exifinterface.media.ExifInterface(java.io.ByteArrayInputStream(jpeg)).getAttributeInt(androidx.exifinterface.media.ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY, 0).takeIf { it > 0 }
    }.getOrNull()

    private fun noted(meta: CaptureMeta, r: EditRecipe): CaptureMeta = meta.copy(summary = meta.summary +
        meta.finish.note(r)?.let { "\nPeople: $it" }.orEmpty() + r.finish.note()?.let { "\nFinish: $it" }.orEmpty())

    private suspend fun insert(base: String, outBytes: ByteArray, exifSource: ByteArray, original: File?, rawUri: Uri?, w: Int, h: Int,
                               look: LookId, recipe: EditRecipe, meta: CaptureMeta, rewriteExif: Boolean, inPlace: Boolean = false): Long {
        // PNG output is detected from the bytes, so every save path handles it the same way.
        val png = outBytes.size > 8 && outBytes[0] == 0x89.toByte() && outBytes[1] == 'P'.code.toByte() && outBytes[2] == 'N'.code.toByte()
        val ext = if (png) "png" else "jpg"
        val tmp = File(media.tempDir(), "$base.out.$ext")
        tmp.writeBytes(outBytes)
        // Record the camera's actual values (from the EXIF the camera wrote into this very frame)
        // next to what the app asked for, so every photo says which preset and settings made it.
        val actual = actualSettings(exifSource)
        fun details() = listOfNotNull(actual?.let { "Camera used: $it" }, meta.summary.ifBlank { null }, meta.timer.line(),
            "Saved: $w x $h, " + if (png) "PNG" else if (inPlace || !rewriteExif) "the camera's own JPEG" else "JPEG quality ${meta.jpegQuality}").joinToString("\n")
        if (rewriteExif) {
            val write = { BitmapIO.copyExif(exifSource, tmp, meta.stripLocation, "S25 Camera Studio", BitmapIO.record(details()), inPlace = inPlace) }
            // A PNG without its record is better than no photo.
            if (png) { runCatching(write).onFailure { tmp.writeBytes(outBytes) } } else write()
        }
        val uri = meta.timer.saving { media.saveFile("$base.$ext", if (png) "image/png" else "image/jpeg", tmp) }
        tmp.delete()
        return photos.insert(PhotoEntity(
            displayUri = uri.toString(), originalPath = original?.absolutePath, rawUri = rawUri?.toString(),
            createdAt = System.currentTimeMillis(), width = w, height = h, mode = meta.mode.name, presetId = meta.presetId,
            look = look.name,
            // Without a kept original, the saved file already has everything in it: applying it again in the editor would double it.
            recipeJson = (if (original == null) EditRecipe.NONE else recipe).toJson(), summary = details(),
        ))
    }

    /** ISO, shutter, aperture, focal length, white balance, EV and flash as the camera recorded them. */
    private fun actualSettings(jpeg: ByteArray): String? = runCatching {
        val e = androidx.exifinterface.media.ExifInterface(java.io.ByteArrayInputStream(jpeg))
        val iso = e.getAttribute(androidx.exifinterface.media.ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY)
        val t = e.getAttributeDouble(androidx.exifinterface.media.ExifInterface.TAG_EXPOSURE_TIME, 0.0)
        val f = e.getAttributeDouble(androidx.exifinterface.media.ExifInterface.TAG_F_NUMBER, 0.0)
        val eq = e.getAttributeInt(androidx.exifinterface.media.ExifInterface.TAG_FOCAL_LENGTH_IN_35MM_FILM, 0)
        val wb = e.getAttributeInt(androidx.exifinterface.media.ExifInterface.TAG_WHITE_BALANCE, -1)
        val ev = e.getAttributeDouble(androidx.exifinterface.media.ExifInterface.TAG_EXPOSURE_BIAS_VALUE, Double.NaN)
        val flash = e.getAttributeInt(androidx.exifinterface.media.ExifInterface.TAG_FLASH, -1)
        listOfNotNull(
            iso?.let { "ISO $it" },
            t.takeIf { it > 0 }?.let { com.s25studio.core.model.ShutterFormat.format((it * 1e9).toLong()) },
            f.takeIf { it > 0 }?.let { "f/%.1f".format(it) },
            eq.takeIf { it > 0 }?.let { "$it mm eq" },
            when (wb) { 0 -> "WB auto"; 1 -> "WB manual"; else -> null },
            ev.takeIf { !it.isNaN() }?.let { "EV %+.1f".format(it) },
            when { flash < 0 -> null; flash and 1 == 1 -> "flash fired"; else -> "no flash" },
        ).joinToString(" · ").ifBlank { null }
    }.getOrNull()

    @Suppress("unused")
    private fun Bitmap.sizeLabel() = "${width}x$height"
}

/** Long exposure used when the mode has no shutter time set: 2 s smooths water and crowds. */
private const val DEFAULT_LONG_EXPOSURE_NS = 2_000_000_000L

/** Frames spent on looking for the moon before the shot goes on as a normal night photo. Each takes most of a second. */
private const val MAX_MOON_LOOKS = 3
