package com.s25studio.engine.imaging

import com.s25studio.engine.color.ColorMath
import com.s25studio.engine.color.ColorPipeline
import com.s25studio.engine.color.GlobalGrade
import com.s25studio.engine.color.Lut3D
import com.s25studio.engine.color.Parallel
import com.s25studio.engine.color.Rgb
import com.s25studio.engine.color.SignatureLooks
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sqrt

/** The editor's preview is under 2 MP; a full photo is rendered once and not kept. */
private const val CACHE_MAX_PIXELS = 3_000_000

/**
 * Editor Engine renderer. Applies an [EditRecipe] to an image:
 *
 *  geometry -> grain cleaning -> healing -> dehaze -> light balance -> global grade (look + user, via 3D LUT) -> local masks
 *   -> luminance detail (NR, clarity, texture, sharpening) + chroma NR -> vignette -> grain
 *
 * Spatial operations run in horizontal bands with overlap margins so a 50 MP export needs only a
 * few band-sized float buffers, not full-frame float copies.
 */
class EditRenderer(private val bandHeight: Int = 256) {

    data class Inputs(
        val image: ArgbImage,
        /** Optional subject probability mask (any resolution; sampled in normalised coords). */
        val subjectMask: FloatPlane? = null,
        /** The table for [EditRecipe.lut], loaded by the app (null if none or missing). */
        val lut: Lut3D? = null,
        /** Depth map from the on-device depth model, 0 far .. 1 near (any resolution, source coordinates). */
        val depth: FloatPlane? = null,
        /** Sky probability from the on-device sky model (any resolution, source coordinates). */
        val skyMask: FloatPlane? = null,
        /** Faces found in the photo (normalised source coordinates); empty if none or not looked for. */
        val faces: List<com.s25studio.engine.imaging.computational.FaceLift.Box> = emptyList(),
    )

    /**
     * The last cleaned picture of small images: the editor renders the same one again for every move of any slider,
     * and cleaning is the slowest step.
     */
    private class Cleaned(val source: java.lang.ref.WeakReference<ArgbImage>, val geometry: Geometry, val amount: Float, val image: ArgbImage)
    @Volatile private var lastCleaned: Cleaned? = null

    private fun cleaned(source: ArgbImage, recipe: EditRecipe, img: ArgbImage): ArgbImage {
        if (img.pixels.size > CACHE_MAX_PIXELS) return NoiseCleaner.apply(img, recipe.finish.clean)
        lastCleaned?.takeIf { it.source.get() === source && it.geometry == recipe.geometry && it.amount == recipe.finish.clean }?.let { return it.image.copy() }
        val out = NoiseCleaner.apply(img, recipe.finish.clean)
        lastCleaned = Cleaned(java.lang.ref.WeakReference(source), recipe.geometry, recipe.finish.clean, out.copy())
        return out
    }

    fun render(inputs: Inputs, recipe: EditRecipe): ArgbImage {
        var img = GeometryOps.apply(inputs.image, recipe.geometry)
        if (img === inputs.image) img = img.copy()
        val subject = inputs.subjectMask?.let { transformMask(it, inputs.image.width, inputs.image.height, recipe.geometry) }
        val tr = { m: FloatPlane -> transformMask(m, inputs.image.width, inputs.image.height, recipe.geometry) }
        // Found on the photo as shot, before any colour change.
        val regions = if (recipe.needsFaces && inputs.faces.isNotEmpty()) FaceRegions.find(inputs.image, inputs.faces, inputs.subjectMask)?.let { FaceRegions(tr(it.skin), tr(it.light)) } else null
        // Grain goes first: everything after it (light, contrast, sharpening) would make it stronger. A digital zoom is already smoothed.
        if (recipe.finish.clean > 0f && recipe.digitalZoom < 2f) img = cleaned(inputs.image, recipe, img)
        if (recipe.heals.isNotEmpty()) Healing.apply(img, recipe.heals)
        if (recipe.erases.isNotEmpty()) Erase.apply(img, recipe.erases)
        val depth = if (recipe.needsDepth) inputs.depth?.let { transformMask(it, inputs.image.width, inputs.image.height, recipe.geometry) } else null
        val skyMask = if (recipe.needsSky) inputs.skyMask?.let { transformMask(it, inputs.image.width, inputs.image.height, recipe.geometry) } else null
        if (skyMask != null) DepthSky.replaceSky(img, skyMask, recipe.sky)
        if (recipe.effects.dehaze != 0f) Dehaze.apply(img, recipe.effects.dehaze)

        if (recipe.finish.light > 0f) LocalLight.apply(img, recipe.finish.light)

        val lookGrade = SignatureLooks.gradeAt(recipe.look, recipe.lookIntensity)
        val lookFinish = SignatureLooks.finishAt(recipe.look, recipe.lookIntensity)
        val en = recipe.enhance
        // One-tap Enhance is measured from the photo as it stands (after crop, heal and dehaze).
        val accent = Enhance.accentGrade(img, en.accent)
        val grade = GlobalGrade.stack(GlobalGrade.stack(accent, lookGrade), recipe.grade)
        if (grade != GlobalGrade.NEUTRAL) Lut3D.bake(grade).applyArgb(img.pixels)
        if (depth != null) DepthSky.relight(img, depth, recipe.relight)
        Enhance.applyColour(img, en)
        val userLut = inputs.lut
        val lutRef = recipe.lut
        if (userLut != null && lutRef != null && lutRef.intensity > 0f) applyUserLut(img, userLut, lutRef.intensity.coerceIn(0f, 1f))

        val masks = recipe.masks.filter { it.enabled && it.amount > 0f }
        val maskLuts = masks.map { m -> Lut3D.bake(GlobalGrade.lerp(GlobalGrade.NEUTRAL, m.grade, m.amount.coerceIn(0f, 1f))) }
        var clarityMap: FloatPlane? = null
        if (masks.isNotEmpty()) {
            val needClarity = masks.any { it.clarity != 0f }
            if (needClarity) clarityMap = FloatPlane(img.width, img.height)
            applyMasks(img, masks, maskLuts, subject, clarityMap, skyMask)
        }

        Enhance.applyStructure(img, Enhance.totalStructure(en))
        Portrait.apply(img, recipe.portrait, regions)

        val d = recipe.detail
        // Digital zoom: the look's detail finishing fades out (gone by a 2x crop); the user's own edits stay.
        val crop = ((recipe.digitalZoom - 1f) / 1f).coerceIn(0f, 1f)
        val keep = 1f - crop
        val detail = d.copy(
            clarity = (d.clarity + lookFinish.clarity * keep).coerceIn(-1f, 1f),
            texture = (d.texture + lookFinish.texture * keep).coerceIn(-1f, 1f),
            sharpening = (d.sharpening + lookFinish.sharpenAmount * keep).coerceIn(0f, 1.5f),
            noiseReduction = (d.noiseReduction + lookFinish.noiseReduction * keep).coerceIn(0f, 1f),
        )
        val e = recipe.effects
        val effects = e.copy(
            vignette = (e.vignette - lookFinish.vignette).coerceIn(-1f, 1f),
            grain = (e.grain + lookFinish.grain).coerceIn(0f, 1f),
            grainSize = if (e.grain == 0f && lookFinish.grain > 0f) lookFinish.grainSize else e.grainSize,
            halation = (e.halation + lookFinish.halation).coerceIn(0f, 1f),
            bloom = (e.bloom + lookFinish.bloom).coerceIn(0f, 1f),
        )
        // The look's own finishing, held back on skin: sharpening is for eyes, hair and clothes, not pores.
        val hold = regions?.skin?.let { SkinHold(it,
            share(d.clarity, detail.clarity), share(d.texture, detail.texture), share(d.sharpening, detail.sharpening)) }
        val out = if (needsDetail(detail) || clarityMap != null) detailPass(img, detail, clarityMap, hold) else img
        if (OpticalEffects.needed(recipe.lensBlur, recipe.motionBlur, effects)) OpticalEffects.apply(out, recipe.lensBlur, recipe.motionBlur, effects, subject, depth, regions?.light)
        if (effects.vignette != 0f || effects.grain > 0f) finishPass(out, effects)
        return out
    }

    /** How much each detail step keeps on full skin (1 = all of it): the user's own part stays, most of the look's goes. */
    private class SkinHold(val skin: FloatPlane, val clarity: Float, val texture: Float, val sharpening: Float)

    private fun share(own: Float, total: Float): Float = if (total <= 0f || own >= total) 1f else (own.coerceAtLeast(0f) + (total - own.coerceAtLeast(0f)) * 0.2f) / total

    private fun applyUserLut(img: ArgbImage, lut: Lut3D, t: Float) {
        Parallel.forRanges(img.pixels.size, minChunk = 65_536) { a, b ->
            val o = Rgb()
            for (i in a until b) {
                val p = img.pixels[i]
                val r = Px.r(p) * Px.INV255; val g = Px.g(p) * Px.INV255; val bl = Px.b(p) * Px.INV255
                lut.apply(r, g, bl, o)
                img.pixels[i] = Px.packF(Px.a(p), r + (o.r - r) * t, g + (o.g - g) * t, bl + (o.b - bl) * t)
            }
        }
    }

    private fun needsDetail(d: Detail) = d.clarity != 0f || d.texture != 0f || d.sharpening > 0f || d.noiseReduction > 0f || d.colorNoiseReduction > 0f

    private fun transformMask(m: FloatPlane, srcW: Int, srcH: Int, g: Geometry): FloatPlane {
        if (g.isIdentity) return m
        // A mirrored selfie is the common case after that, and needs no resampling either.
        if (g.copy(flipHorizontal = false).isIdentity) return FloatPlane(m.width, m.height, FloatArray(m.data.size) { m.data[it / m.width * m.width + m.width - 1 - it % m.width] })
        // Resample to source size as grey image, run through the same geometry, back to plane.
        val grey = ArgbImage(srcW, srcH)
        for (y in 0 until srcH) for (x in 0 until srcW) {
            val v = (m.sample(x.toFloat() / srcW * m.width, y.toFloat() / srcH * m.height).coerceIn(0f, 1f) * 255f).toInt()
            grey.pixels[y * srcW + x] = Px.pack(255, v, v, v)
        }
        val t = GeometryOps.apply(grey, g)
        return FloatPlane(t.width, t.height, FloatArray(t.width * t.height) { Px.g(t.pixels[it]) * Px.INV255 })
    }

    private fun applyMasks(img: ArgbImage, masks: List<MaskAdjustment>, luts: List<Lut3D>, subject: FloatPlane?, clarityMap: FloatPlane?, skyModel: FloatPlane?) {
        val w = img.width; val h = img.height
        val skyHint = MaskEvaluator.skyPrior(img)
        Parallel.forRanges(h, minChunk = 16) { ya, yb ->
        val tmp = Rgb(); val lin = Rgb(); val lab = Rgb()
        for (y in ya until yb) {
            val yn = (y + 0.5f) / h
            for (x in 0 until w) {
                val i = y * w + x
                var p = img.pixels[i]
                val xn = (x + 0.5f) / w
                for (k in masks.indices) {
                    val m = masks[k]
                    var wgt = MaskEvaluator.weight(m.shape, xn, yn, p, subject, skyHint, lin, lab, skyModel)
                    if (m.invert) wgt = 1f - wgt
                    if (wgt <= 0.001f) continue
                    clarityMap?.let { it.data[i] += m.clarity * wgt }
                    luts[k].apply(Px.r(p) * Px.INV255, Px.g(p) * Px.INV255, Px.b(p) * Px.INV255, tmp)
                    val r = ColorMath.lerp(Px.r(p) * Px.INV255, tmp.r, wgt)
                    val g = ColorMath.lerp(Px.g(p) * Px.INV255, tmp.g, wgt)
                    val b = ColorMath.lerp(Px.b(p) * Px.INV255, tmp.b, wgt)
                    p = Px.packF(255, r, g, b)
                }
                img.pixels[i] = p
            }
        }
        }
    }

    /** Luminance detail + chroma noise reduction, band by band. */
    private fun detailPass(img: ArgbImage, d: Detail, clarityMap: FloatPlane?, hold: SkinHold? = null): ArgbImage {
        val w = img.width; val h = img.height
        val scale = max(w, h) / 4000f
        val sigClarity = (0.012f * max(w, h)).coerceAtLeast(3f)
        val sigTexture = (6f * scale).coerceAtLeast(1.5f)
        val sigSharp = (d.sharpenRadius * scale).coerceIn(0.6f, 4f)
        val sigChroma = (3f * scale).coerceAtLeast(1f)
        val nrRadius = (2f * scale).toInt().coerceAtLeast(1)
        val needClarity = d.clarity != 0f || clarityMap != null
        // Clarity is a very wide blur (sigma ~50 px at 12 MP). Computing it at full resolution meant
        // every band also processed ~150 rows of margin above and below. It is smooth by nature, so it
        // is computed once on a downscaled luma image and sampled back bilinearly: same result to the
        // eye, a fraction of the work, and the bands only need the small detail margins.
        val clarityDown = maxOf(1, (sigClarity / 6f).toInt())
        val clarityBase: FloatPlane? = if (needClarity) {
            val dw = (w + clarityDown - 1) / clarityDown; val dh = (h + clarityDown - 1) / clarityDown
            val small = FloatPlane(dw, dh)
            Parallel.forRanges(dh, minChunk = 8) { ya, yb ->
                for (sy in ya until yb) for (sx in 0 until dw) {
                    var acc = 0f; var n = 0
                    val x0 = sx * clarityDown; val y0 = sy * clarityDown
                    for (yy in y0 until minOf(h, y0 + clarityDown)) for (xx in x0 until minOf(w, x0 + clarityDown)) { acc += Px.luma(img.pixels[yy * w + xx]); n++ }
                    small.data[sy * dw + sx] = acc / n
                }
            }
            Blur.gaussianApprox(small, sigClarity / clarityDown)
        } else null
        val margin = maxOf(
            Blur.reach(sigTexture), Blur.reach(sigSharp), Blur.reach(sigChroma), nrRadius * 2 + 2,
        )
        val out = ArgbImage(w, h)
        // Bands are independent (read img, write disjoint rows of out), so they run on all cores,
        // as many at once as the heap allows (~14 float planes per band in flight).
        val bandBytes = w.toLong() * (bandHeight + 2 * margin) * 4L * 12L
        val rt = Runtime.getRuntime()
        val free = rt.maxMemory() - (rt.totalMemory() - rt.freeMemory())
        val threads = (free / 2 / bandBytes.coerceAtLeast(1)).toInt().coerceIn(1, Parallel.cores)
        val bands = (h + bandHeight - 1) / bandHeight
        Parallel.forEach(bands, threads) { band ->
            val y0 = band * bandHeight
            val y1 = minOf(h, y0 + bandHeight)
            val a0 = maxOf(0, y0 - margin); val a1 = minOf(h, y1 + margin)
            val bh = a1 - a0
            val L = Px.lumaPlane(img, a0, a1)
            val cr = FloatPlane(w, bh); val cb = FloatPlane(w, bh)
            for (yy in 0 until bh) for (x in 0 until w) {
                val p = img.pixels[(yy + a0) * w + x]; val i = yy * w + x
                cr.data[i] = Px.r(p) * Px.INV255 - L.data[i]
                cb.data[i] = Px.b(p) * Px.INV255 - L.data[i]
            }
            val l1 = if (d.noiseReduction > 0f) {
                val eps = (0.002f + 0.03f * d.noiseReduction).let { it * it }
                val g = Blur.guidedSelf(L, nrRadius, eps)
                FloatPlane(w, bh, FloatArray(w * bh) { ColorMath.lerp(L.data[it], g.data[it], d.noiseReduction) })
            } else L
            val bt = if (d.texture != 0f) Blur.gaussianApprox(l1, sigTexture) else null
            val bs1 = if (d.texture != 0f) Blur.gaussianApprox(l1, 1f * scale.coerceAtLeast(1f)) else null
            val bs = if (d.sharpening > 0f) Blur.gaussianApprox(l1, sigSharp) else null
            val crB = if (d.colorNoiseReduction > 0f) Blur.gaussianApprox(cr, sigChroma) else null
            val cbB = if (d.colorNoiseReduction > 0f) Blur.gaussianApprox(cb, sigChroma) else null

            for (y in y0 until y1) {
                val yy = y - a0
                for (x in 0 until w) {
                    val i = yy * w + x
                    val lv = l1.data[i]
                    var ln = lv
                    val sk = hold?.skin?.let { s -> s.sample((x + 0.5f) / w * s.width - 0.5f, (y + 0.5f) / h * s.height - 0.5f) } ?: 0f
                    if (clarityBase != null) {
                        val amount = d.clarity * (if (hold != null) 1f - sk * (1f - hold.clarity) else 1f) + (clarityMap?.data?.get(y * w + x) ?: 0f)
                        // Midtone-weighted local contrast; halo-limited by clamping the detail term.
                        val mid = 1f - abs(lv - 0.5f) * 2f
                        val blurred = clarityBase.sample((x + 0.5f) / clarityDown - 0.5f, (y + 0.5f) / clarityDown - 0.5f)
                        val det = (lv - blurred).coerceIn(-0.25f, 0.25f)
                        ln += det * amount * 0.9f * (0.35f + 0.65f * mid)
                    }
                    if (bt != null && bs1 != null) ln += (bs1.data[i] - bt.data[i]) * d.texture * 1.2f * (if (hold != null) 1f - sk * (1f - hold.texture) else 1f)
                    if (bs != null) {
                        val det = lv - bs.data[i]
                        val edge = ColorMath.smoothstep(d.sharpenMasking * 0.02f, d.sharpenMasking * 0.02f + 0.02f, abs(det) * 4f)
                        ln += det * d.sharpening * 1.6f * edge * (if (hold != null) 1f - sk * (1f - hold.sharpening) else 1f)
                    }
                    var crv = cr.data[i]; var cbv = cb.data[i]
                    if (crB != null && cbB != null) {
                        crv = ColorMath.lerp(crv, crB.data[i], d.colorNoiseReduction)
                        cbv = ColorMath.lerp(cbv, cbB.data[i], d.colorNoiseReduction)
                    }
                    val lOrig = L.data[i]
                    val r = ln + crv
                    val b = ln + cbv
                    // Reconstruct G from Rec.709 luma: L = 0.2126R + 0.7152G + 0.0722B
                    val g = (ln - 0.2126f * r - 0.0722f * b) / 0.7152f
                    val a = Px.a(img.pixels[y * w + x])
                    out.pixels[y * w + x] = if (ln == lOrig && crB == null) img.pixels[y * w + x]
                    else Px.packF(a, r.coerceIn(0f, 1f), g.coerceIn(0f, 1f), b.coerceIn(0f, 1f))
                }
            }
        }
        return out
    }

    private fun finishPass(img: ArgbImage, e: Effects) {
        val w = img.width; val h = img.height
        val cx = w / 2f; val cy = h / 2f
        val rmax = sqrt(cx * cx + cy * cy)
        val grainScale = e.grainSize.coerceIn(0.5f, 3f) * max(1f, max(w, h) / 4000f)
        Parallel.forRanges(h, minChunk = 16) { ya, yb -> for (y in ya until yb) for (x in 0 until w) {
            val i = y * w + x
            val p = img.pixels[i]
            var r = Px.r(p) * Px.INV255; var g = Px.g(p) * Px.INV255; var b = Px.b(p) * Px.INV255
            if (e.vignette != 0f) {
                val d = sqrt((x - cx) * (x - cx) + (y - cy) * (y - cy)) / rmax
                val f = ColorMath.smoothstep(e.vignetteMidpoint * 0.8f, 1.15f, d)
                if (e.vignette < 0f) { val k = 1f + e.vignette * 0.85f * f; r *= k; g *= k; b *= k }
                else { val k = e.vignette * 0.7f * f; r += (1 - r) * k; g += (1 - g) * k; b += (1 - b) * k }
            }
            if (e.grain > 0f) {
                val n = Grain.noise((x / grainScale).toInt(), (y / grainScale).toInt(), e.grainSeed)
                val l = 0.2126f * r + 0.7152f * g + 0.0722f * b
                // Film grain is strongest in the midtones.
                val amt = e.grain * 0.09f * (1f - abs(l - 0.5f) * 1.6f).coerceAtLeast(0.15f)
                r += n * amt; g += n * amt; b += n * amt
            }
            img.pixels[i] = Px.packF(Px.a(p), r.coerceIn(0f, 1f), g.coerceIn(0f, 1f), b.coerceIn(0f, 1f))
        } }
    }
}

internal object Grain {
    /** Deterministic hash noise in -1..1 (reproducible exports). */
    fun noise(x: Int, y: Int, seed: Int): Float {
        var h = x * 374761393 + y * 668265263 + seed * 2147483647.toInt()
        h = (h xor (h ushr 13)) * 1274126177
        h = h xor (h ushr 16)
        return ((h and 0xFFFF) / 32767.5f) - 1f
    }
}

/** Mask weight evaluation shared by the renderer. */
object MaskEvaluator {
    fun weight(shape: MaskShape, xn: Float, yn: Float, p: Int, subject: FloatPlane?, sky: FloatArray?, lin: Rgb, lab: Rgb, skyModel: FloatPlane? = null): Float = when (shape) {
        is MaskShape.Linear -> {
            val dx = shape.x1 - shape.x0; val dy = shape.y1 - shape.y0
            val len2 = (dx * dx + dy * dy).coerceAtLeast(1e-6f)
            val t = ((xn - shape.x0) * dx + (yn - shape.y0) * dy) / len2
            1f - ColorMath.smoothstep(0f, 1f, t)
        }
        is MaskShape.Radial -> {
            val ex = (xn - shape.cx) / shape.rx.coerceAtLeast(1e-3f)
            val ey = (yn - shape.cy) / shape.ry.coerceAtLeast(1e-3f)
            val d = sqrt(ex * ex + ey * ey)
            val inner = (1f - shape.feather).coerceIn(0f, 0.999f)
            1f - ColorMath.smoothstep(inner, 1f, d)
        }
        is MaskShape.LuminanceRange -> {
            val l = Px.luma(p)
            val s = shape.smoothness.coerceAtLeast(0.001f)
            ColorMath.smoothstep(shape.low - s, shape.low, l) * (1f - ColorMath.smoothstep(shape.high, shape.high + s, l))
        }
        is MaskShape.ColorRange -> {
            lin.set(Px.SRGB_TO_LINEAR[Px.r(p)], Px.SRGB_TO_LINEAR[Px.g(p)], Px.SRGB_TO_LINEAR[Px.b(p)])
            ColorMath.linearSrgbToOklab(lin, lab)
            val c = ColorMath.chroma(lab.g, lab.b)
            val hd = abs(ColorMath.hueDistance(ColorMath.hueDeg(lab.g, lab.b), shape.hueDeg))
            ColorMath.smoothstep(shape.minChroma * 0.5f, shape.minChroma, c) *
                (1f - ColorMath.smoothstep(shape.toleranceDeg * 0.6f, shape.toleranceDeg, hd))
        }
        MaskShape.Subject -> subject?.sample(xn * subject.width - 0.5f, yn * subject.height - 0.5f) ?: 0f
        MaskShape.Background -> 1f - (subject?.sample(xn * subject.width - 0.5f, yn * subject.height - 0.5f) ?: 0f)
        // The sky model's mask when it has run; otherwise the colour-and-position estimate.
        MaskShape.Sky -> if (skyModel != null) DepthSky.skyWeight(skyModel, xn, yn) else skyWeight(xn, yn, p, sky, lin, lab)
    }

    /** Returns [brightness threshold] from the image's upper area, or null if no sky-like region. */
    fun skyPrior(img: ArgbImage): FloatArray? {
        var sum = 0f; var n = 0
        val step = maxOf(1, img.width / 64)
        for (y in 0 until img.height / 3 step step) for (x in 0 until img.width step step) { sum += Px.luma(img.pixels[y * img.width + x]); n++ }
        if (n == 0) return null
        return floatArrayOf(sum / n)
    }

    private fun skyWeight(xn: Float, yn: Float, p: Int, prior: FloatArray?, lin: Rgb, lab: Rgb): Float {
        val topBias = 1f - ColorMath.smoothstep(0.35f, 0.75f, yn)
        if (topBias <= 0f) return 0f
        val l = Px.luma(p)
        val bright = ColorMath.smoothstep((prior?.get(0) ?: 0.5f) * 0.6f, (prior?.get(0) ?: 0.5f) * 0.9f, l)
        lin.set(Px.SRGB_TO_LINEAR[Px.r(p)], Px.SRGB_TO_LINEAR[Px.g(p)], Px.SRGB_TO_LINEAR[Px.b(p)])
        ColorMath.linearSrgbToOklab(lin, lab)
        val c = ColorMath.chroma(lab.g, lab.b)
        val h = ColorMath.hueDeg(lab.g, lab.b)
        // Blue sky or neutral overcast.
        val blue = if (c < 0.03f) 0.8f else (1f - ColorMath.smoothstep(30f, 60f, abs(ColorMath.hueDistance(h, 240f))))
        return topBias * bright * blue
    }
}

/** Dark-channel-prior dehaze (He, Sun, Tang 2009), with transmission estimated on a proxy. */
object Dehaze {
    fun apply(img: ArgbImage, amount: Float) {
        val proxy = Pxs.fit(img, 320)
        val pw = proxy.width; val ph = proxy.height
        val dark = FloatPlane(pw, ph, FloatArray(pw * ph) { val p = proxy.pixels[it]; minOf(Px.r(p), Px.g(p), Px.b(p)) * Px.INV255 })
        val dc = Blur.minFilter(dark, 4)
        // Atmospheric light: mean colour of the brightest 0.2% of the dark channel.
        val idx = dc.data.indices.sortedByDescending { dc.data[it] }.take(maxOf(1, pw * ph / 500))
        val A = FloatArray(3)
        idx.forEach { val p = proxy.pixels[it]; A[0] += Px.r(p) * Px.INV255; A[1] += Px.g(p) * Px.INV255; A[2] += Px.b(p) * Px.INV255 }
        for (k in 0..2) A[k] = (A[k] / idx.size).coerceIn(0.3f, 1f)
        val norm = FloatPlane(pw, ph, FloatArray(pw * ph) { val p = proxy.pixels[it]
            minOf(Px.r(p) * Px.INV255 / A[0], Px.g(p) * Px.INV255 / A[1], Px.b(p) * Px.INV255 / A[2]) })
        val t0 = Blur.minFilter(norm, 4)
        val omega = 0.95f * abs(amount)
        val t = FloatPlane(pw, ph, FloatArray(pw * ph) { 1f - omega * t0.data[it] })
        val tRef = Blur.guidedSelf(t, 6, 1e-3f)
        val w = img.width; val h = img.height
        Parallel.forRanges(h, minChunk = 16) { ya, yb -> for (y in ya until yb) {
            val py = (y + 0.5f) / h * ph - 0.5f
            for (x in 0 until w) {
                val px = (x + 0.5f) / w * pw - 0.5f
                val tv = tRef.sample(px, py).coerceIn(0.15f, 1f)
                val i = y * w + x; val p = img.pixels[i]
                var r = Px.r(p) * Px.INV255; var g = Px.g(p) * Px.INV255; var b = Px.b(p) * Px.INV255
                if (amount > 0f) {
                    r = (r - A[0]) / tv + A[0]; g = (g - A[1]) / tv + A[1]; b = (b - A[2]) / tv + A[2]
                } else {
                    val k = -amount * 0.45f * (1f - tv * 0.5f)
                    r += (A[0] - r) * k; g += (A[1] - g) * k; b += (A[2] - b) * k
                }
                img.pixels[i] = Px.packF(Px.a(p), r.coerceIn(0f, 1f), g.coerceIn(0f, 1f), b.coerceIn(0f, 1f))
            }
        } }
    }
}

/** Convenience: run only the colour pipeline on a single colour (used for swatches and tests). */
fun previewColor(grade: GlobalGrade, r: Float, g: Float, b: Float): Rgb = ColorPipeline(grade).processSrgb(r, g, b, Rgb())
