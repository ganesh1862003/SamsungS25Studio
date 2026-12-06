package com.s25studio.engine.imaging

import kotlinx.serialization.Serializable

@Serializable
enum class ExportFormat(val ext: String, val mime: String) {
    JPEG("jpg", "image/jpeg"), PNG("png", "image/png"), DNG("dng", "image/x-adobe-dng"),
}

@Serializable
enum class SocialTarget(val label: String, val width: Int, val height: Int) {
    INSTAGRAM_PORTRAIT("Instagram portrait 4:5", 1080, 1350),
    INSTAGRAM_SQUARE("Instagram square 1:1", 1080, 1080),
    INSTAGRAM_STORY("Story / Reel 9:16", 1080, 1920),
    FACEBOOK("Facebook 2048", 2048, 0),
    X_POST("X / Twitter 16:9", 1600, 900),
    LINKEDIN("LinkedIn 1.91:1", 1200, 627),
    WHATSAPP("WhatsApp HD", 2560, 0),
}

@Serializable
data class ExportOptions(
    val format: ExportFormat = ExportFormat.JPEG,
    val quality: Int = 95,
    /** Null = original resolution. */
    val longEdge: Int? = null,
    val social: SocialTarget? = null,
    /** Custom aspect ratio w:h; null keeps the edited crop. */
    val aspectW: Int? = null,
    val aspectH: Int? = null,
    val keepMetadata: Boolean = true,
    val stripLocation: Boolean = true,
    val keepRawAlongside: Boolean = true,
)

data class ExportPlanResult(
    val outWidth: Int,
    val outHeight: Int,
    /** Centre crop (normalised) applied for aspect/social targets. */
    val crop: NormRect,
    /** True when the original encoded file can be copied byte-for-byte (no recompression). */
    val passthrough: Boolean,
)

/** Export Engine sizing logic. Pure maths so it can be unit tested. */
object ExportPlanner {
    fun plan(srcW: Int, srcH: Int, recipe: EditRecipe, opts: ExportOptions, srcIsJpeg: Boolean): ExportPlanResult {
        val (aw, ah) = when {
            opts.social != null && opts.social.height > 0 -> opts.social.width to opts.social.height
            opts.aspectW != null && opts.aspectH != null -> opts.aspectW to opts.aspectH
            else -> null to null
        }
        var crop = NormRect()
        var w = srcW; var h = srcH
        if (aw != null && ah != null) {
            val target = aw.toFloat() / ah
            val cur = srcW.toFloat() / srcH
            crop = if (cur > target) {
                val nw = target / cur
                NormRect((1 - nw) / 2, 0f, (1 + nw) / 2, 1f)
            } else {
                val nh = cur / target
                NormRect(0f, (1 - nh) / 2, 1f, (1 + nh) / 2)
            }
            w = (srcW * crop.width).toInt(); h = (srcH * crop.height).toInt()
        }
        val longEdge = opts.social?.width?.let { sw -> if (opts.social.height > 0) maxOf(sw, opts.social.height) else sw } ?: opts.longEdge
        if (longEdge != null && maxOf(w, h) > longEdge) {
            val s = longEdge.toFloat() / maxOf(w, h)
            w = (w * s).toInt(); h = (h * s).toInt()
        }
        if (opts.social != null && opts.social.height > 0) { w = opts.social.width; h = opts.social.height }
        val passthrough = srcIsJpeg && opts.format == ExportFormat.JPEG && recipe == EditRecipe.NONE &&
            crop.isFull && w == srcW && h == srcH && opts.keepMetadata && !opts.stripLocation
        return ExportPlanResult(w, h, crop, passthrough)
    }
}
