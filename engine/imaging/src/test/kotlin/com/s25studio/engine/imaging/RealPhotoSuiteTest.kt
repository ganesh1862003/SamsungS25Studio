package com.s25studio.engine.imaging

import com.s25studio.core.model.LookId
import com.s25studio.engine.imaging.computational.FaceLift
import com.s25studio.engine.imaging.computational.HdrFusion
import org.junit.Assume.assumeTrue
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import javax.imageio.ImageIO
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * Real photos through the app's own image code: every look on real skin and highlights, and the
 * HDR merge with face lift on real backlit and indoor scenes.
 *
 * The photos are from Google's HDR+ Burst Photography Dataset (CC-BY-SA 4.0, https://hdrplusdata.org),
 * listed in resources/realphotos/manifest.txt with face boxes. They are downloaded by
 * scripts/fetch-real-photos.sh into the folder named by S25_REAL_PHOTOS and never committed.
 * Without that folder the test is skipped.
 */
class RealPhotoSuiteTest {
    private data class Photo(val id: String, val tags: String, val faces: List<FaceLift.Box>, val img: ArgbImage)

    private val photos: List<Photo> by lazy {
        val env = System.getenv("S25_REAL_PHOTOS") ?: return@lazy emptyList()
        // CI sets the folder: then the photos must be there, so a failed download can't pass silently.
        val dir = File(env).takeIf { it.isDirectory && (it.list()?.isNotEmpty() == true) } ?: error("S25_REAL_PHOTOS=$env has no photos")
        javaClass.getResource("/realphotos/manifest.txt")!!.readText().lines().filter { it.isNotBlank() && !it.startsWith("#") }.mapNotNull { line ->
            val (id, tags, fb) = line.split("|").let { Triple(it[0], it[1], it.getOrElse(2) { "" }) }
            val f = File(dir, "$id.jpg").takeIf { it.exists() } ?: return@mapNotNull null
            val faces = fb.split(";").filter { it.isNotBlank() }.map { b -> b.split(",").map(String::toFloat).let { FaceLift.Box(it[0], it[1], it[2], it[3]) } }
            Photo(id, tags, faces, load(f, 1024))
        }
    }

    private fun load(f: File, maxDim: Int): ArgbImage {
        val src = ImageIO.read(f)
        val k = maxDim.toDouble() / maxOf(src.width, src.height)
        val w = (src.width * k).toInt(); val h = (src.height * k).toInt()
        val dst = java.awt.image.BufferedImage(w, h, java.awt.image.BufferedImage.TYPE_INT_RGB)
        dst.createGraphics().apply {
            setRenderingHint(java.awt.RenderingHints.KEY_INTERPOLATION, java.awt.RenderingHints.VALUE_INTERPOLATION_BILINEAR)
            drawImage(src, 0, 0, w, h, null); dispose()
        }
        val px = IntArray(w * h); dst.getRGB(0, 0, w, h, px, 0, w)
        for (i in px.indices) px[i] = px[i] or (0xFF shl 24)
        return ArgbImage(w, h, px)
    }

    /** Skin inside the face boxes: mean hue (degrees), Oklab chroma and luma (0..1), from skin-coloured pixels only. */
    private data class Skin(val hue: Double, val sat: Double, val luma: Double, val n: Int)

    private fun skinMask(img: ArgbImage, boxes: List<FaceLift.Box>): BooleanArray {
        val m = BooleanArray(img.pixels.size)
        for (b in boxes) {
            // The middle of the box: cheeks, nose and forehead, not hair or background.
            val cx = (b.left + b.right) / 2; val cy = (b.top + b.bottom) / 2; val hw = (b.right - b.left) * 0.3f; val hh = (b.bottom - b.top) * 0.3f
            for (y in ((cy - hh) * img.height).toInt() until ((cy + hh) * img.height).toInt()) for (x in ((cx - hw) * img.width).toInt() until ((cx + hw) * img.width).toInt()) {
                val p = img.pixels[y * img.width + x]
                val r = (p shr 16) and 255; val g = (p shr 8) and 255; val bl = p and 255
                val cb = 128 - 0.168736 * r - 0.331264 * g + 0.5 * bl; val cr = 128 + 0.5 * r - 0.418688 * g - 0.081312 * bl
                if (cb in 77.0..127.0 && cr in 133.0..173.0 && r > 40) m[y * img.width + x] = true
            }
        }
        return m
    }

    private fun skin(img: ArgbImage, mask: BooleanArray): Skin {
        var sx = 0.0; var sy = 0.0; var ss = 0.0; var sl = 0.0; var n = 0
        for (i in mask.indices) if (mask[i]) {
            val p = img.pixels[i]
            val r = ((p shr 16) and 255) / 255.0; val g = ((p shr 8) and 255) / 255.0; val b = (p and 255) / 255.0
            val mx = maxOf(r, g, b); val mn = minOf(r, g, b); val d = mx - mn
            val h = if (d < 1e-6) 0.0 else when (mx) { r -> 60 * (((g - b) / d) % 6); g -> 60 * ((b - r) / d + 2); else -> 60 * ((r - g) / d + 4) }
            val rad = Math.toRadians(h); sx += Math.cos(rad); sy += Math.sin(rad)
            // Oklab chroma: how colourful the skin looks, independent of how light it is.
            val lab = com.s25studio.engine.color.ColorMath.linearSrgbToOklab(com.s25studio.engine.color.Rgb(
                com.s25studio.engine.color.ColorMath.srgbToLinear(r.toFloat()), com.s25studio.engine.color.ColorMath.srgbToLinear(g.toFloat()),
                com.s25studio.engine.color.ColorMath.srgbToLinear(b.toFloat())), com.s25studio.engine.color.Rgb())
            ss += com.s25studio.engine.color.ColorMath.chroma(lab.g, lab.b); sl += 0.2126 * r + 0.7152 * g + 0.0722 * b; n++
        }
        if (n == 0) return Skin(0.0, 0.0, 0.0, 0)
        return Skin((Math.toDegrees(atan2(sy, sx)) + 360) % 360, ss / n, sl / n, n)
    }

    private fun clipped(img: ArgbImage): Double = img.pixels.count { p -> ((p shr 16) and 255) >= 254 && ((p shr 8) and 255) >= 254 && (p and 255) >= 254 }.toDouble() / img.pixels.size

    @Test fun everyLookKeepsSkinNaturalAndHighlights() {
        assumeTrue("set S25_REAL_PHOTOS (scripts/fetch-real-photos.sh)", photos.isNotEmpty())
        val renderer = EditRenderer()
        val problems = mutableListOf<String>()
        val table = StringBuilder("look | photos | hue shift (mean, worst) | colourfulness x (mean, worst) | brightness (mean) | extra white (worst)\n")
        for (look in LookId.entries.filter { it != LookId.NONE }) {
            val hueShifts = mutableListOf<Double>(); val satRatios = mutableListOf<Double>(); val lumaD = mutableListOf<Double>(); var worstClip = 0.0
            for (p in photos) {
                val out = renderer.render(EditRenderer.Inputs(p.img), EditRecipe(look = look))
                worstClip = maxOf(worstClip, clipped(out) - clipped(p.img))
                if (p.faces.isEmpty() || look == LookId.FILM_MONO) continue
                val mask = skinMask(p.img, p.faces)
                val a = skin(p.img, mask); if (a.n < 200) continue
                val b = skin(out, mask)
                var dh = b.hue - a.hue; if (dh > 180) dh -= 360; if (dh < -180) dh += 360
                hueShifts += dh; satRatios += b.sat / a.sat.coerceAtLeast(0.02); lumaD += b.luma - a.luma
            }
            if (hueShifts.isNotEmpty()) {
                val worstHue = hueShifts.maxBy { abs(it) }; val worstSat = satRatios.max()
                table.append("%s | %d | %+.1f, %+.1f | %.2f, %.2f | %+.3f | %.1f%%\n".format(look.code, hueShifts.size, hueShifts.average(), worstHue, satRatios.average(), worstSat, lumaD.average(), worstClip * 100))
                // A real face must still look like skin: no more than about 8 degrees of hue shift (towards orange or
                // pink), no more than 30% more colourful (Oklab chroma), and not darker on average.
                if (abs(worstHue) > 8) problems += "${look.code}: skin hue shifts by %+.1f degrees on a real face".format(worstHue)
                if (worstSat > 1.3) problems += "${look.code}: skin %.2fx as colourful on a real face (orange skin)".format(worstSat)
                if (lumaD.average() < -0.05) problems += "${look.code}: faces %.0f%% darker on average".format(-lumaD.average() * 100)
            } else table.append("%s | 0 | - | - | - | %.1f%%\n".format(look.code, worstClip * 100))
            if (worstClip > 0.02) problems += "${look.code}: up to %.1f%% more of a photo turns pure white".format(worstClip * 100)
        }
        println(table); problems.forEach { println("  PROBLEM $it") }
        assertTrue(problems.joinToString("\n"), problems.isEmpty())
    }

    /** What every new photo gets before its look: faces as natural and at least as bright, nothing turned white, no dark edges to grey. */
    @Test fun lightBalanceKeepsRealPhotosNatural() {
        assumeTrue("set S25_REAL_PHOTOS (scripts/fetch-real-photos.sh)", photos.isNotEmpty())
        val problems = mutableListOf<String>()
        for (p in photos) {
            val out = p.img.copy(); LocalLight.apply(out, 1f)
            if (clipped(out) - clipped(p.img) > 0.002) problems += "${p.id}: %.2f%% more pure white".format((clipped(out) - clipped(p.img)) * 100)
            fun dark(i: ArgbImage) = i.pixels.map { Px.g(it) }.sorted()[i.pixels.size / 200]
            if (dark(out) > dark(p.img) + 12) problems += "${p.id}: black ${dark(p.img)} turned grey ${dark(out)}"
            if (p.faces.isEmpty()) continue
            val mask = skinMask(p.img, p.faces); val a = skin(p.img, mask); if (a.n < 200) continue
            val b = skin(out, mask)
            if (abs(b.hue - a.hue).let { minOf(it, 360 - it) } > 4) problems += "${p.id}: skin hue %+.1f degrees".format(b.hue - a.hue)
            if (b.luma < a.luma - 0.05) problems += "${p.id}: face darker, %.2f to %.2f".format(a.luma, b.luma)
        }
        problems.forEach { println("  PROBLEM $it") }
        assertTrue(problems.joinToString("\n"), problems.isEmpty())
    }

    @Test fun hdrMergeOnRealScenesKeepsFacesAndRecoversHighlights() {
        assumeTrue("set S25_REAL_PHOTOS (scripts/fetch-real-photos.sh)", photos.isNotEmpty())
        val problems = mutableListOf<String>()
        val srgbToLin = DoubleArray(256) { val v = it / 255.0; if (v <= 0.04045) v / 12.92 else ((v + 0.055) / 1.055).pow(2.4) }
        fun enc(l: Double): Int { val v = if (l <= 0.0031308) 12.92 * l else 1.055 * l.pow(1 / 2.4) - 0.055; return (v.coerceIn(0.0, 1.0) * 255 + 0.5).toInt() }
        var scenes = 0
        for (p in photos.filter { it.faces.isNotEmpty() || it.tags in setOf("backlit", "window", "sky", "sunset", "landscape") }) {
            // Treat the finished photo as the scene, 1.5 stops brighter than the normal frame can hold:
            // the brightest parts (sky, windows, white clothes) clip in the normal frame, as they would on the phone.
            val lum = p.img.pixels.map { srgbToLin[(it shr 8) and 255] }.sorted()
            val k = 0.9 / lum[(lum.size * 0.88).toInt()].coerceAtLeast(1e-3) // the brightest 12% clip
            fun frame(ev: Double) = ArgbImage(p.img.width, p.img.height, IntArray(p.img.pixels.size) { i ->
                val q = p.img.pixels[i]; val s = k * 2.0.pow(ev)
                (0xFF shl 24) or (enc(srgbToLin[(q shr 16) and 255] * s) shl 16) or (enc(srgbToLin[(q shr 8) and 255] * s) shl 8) or enc(srgbToLin[q and 255] * s)
            })
            val normal = frame(0.0)
            val fused = HdrFusion.fuse(listOf(frame(-2.0), frame(-1.0), normal), HdrFusion.Params(align = false))
            FaceLift.apply(fused, normal, p.faces)
            scenes++
            // Highlights the normal frame lost must come back.
            var lost = 0; var back = 0
            for (i in normal.pixels.indices) if ((normal.pixels[i] shr 8 and 255) >= 254) { lost++; if ((fused.pixels[i] shr 8 and 255) < 250) back++ }
            if (lost > 100 && back < lost * 0.6) problems += "${p.id}: only ${back * 100 / lost}% of the blown-out area came back"
            // Faces as bright as in the normal frame (within 3 levels).
            if (p.faces.isNotEmpty()) {
                val fn = FaceLift.faceLuma(normal, p.faces)!!; val ff = FaceLift.faceLuma(fused, p.faces)!!
                if (ff < fn - 3 / 255.0) problems += "${p.id}: face %.0f -> %.0f after the merge".format(fn * 255, ff * 255)
            }
        }
        println("HDR on $scenes real scenes"); problems.forEach { println("  PROBLEM $it") }
        assertTrue(problems.joinToString("\n"), problems.isEmpty())
    }
}
