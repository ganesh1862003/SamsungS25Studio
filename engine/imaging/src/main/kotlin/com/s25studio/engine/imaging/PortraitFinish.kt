package com.s25studio.engine.imaging

import com.s25studio.core.model.CameraMode
import com.s25studio.core.model.DriveMode
import com.s25studio.core.model.LookId
import com.s25studio.engine.imaging.computational.FaceLift

/** How strongly Portrait mode blurs the background (Settings). */
enum class PortraitBlur(val title: String, val amount: Float) { OFF("Off", 0f), LIGHT("Light", 0.25f), MEDIUM("Medium", 0.45f), STRONG("Strong", 0.75f) }

/** How skin is finished in new photos (Settings). */
enum class SkinFinish(val title: String) { NATURAL("Natural"), SOFT("Soft") }

/**
 * What a new photo with people in it gets as it is saved: background blur in Portrait mode, light on
 * a backlit face, softer skin if chosen, and a mirrored selfie if chosen. All of it goes into the
 * photo's recipe, so the editor can change or undo each part; the original stays as shot.
 */
data class PortraitFinish(
    val blur: Float = 0f,
    val skin: SkinFinish = SkinFinish.NATURAL,
    val mirror: Boolean = false,
    /** Brighten a face that the light behind it turned dark. */
    val faceLight: Boolean = false,
    /** The blur is Auto Scene's own idea, so the saved photo has to show one or two people up close as well. */
    val auto: Boolean = false,
) {
    /** True when the photo has to be searched for people before it is saved. */
    val needsFaces: Boolean get() = blur > 0f || skin != SkinFinish.NATURAL || faceLight

    /** True when the photo with these [faces] gets the background blur, and so needs the people mask. */
    fun blurs(faces: List<FaceLift.Box>): Boolean {
        if (blur <= 0f || !auto) return blur > 0f
        val areas = faces.map { (it.right - it.left) * (it.bottom - it.top) }
        val main = areas.maxOrNull() ?: return false
        return main >= AUTO_FACE && areas.count { it >= main * 0.3f } <= 2
    }

    /** [img], [faces] and [person] are the photo as shot (not mirrored). */
    fun recipe(base: EditRecipe, img: ArgbImage, faces: List<FaceLift.Box>, person: FloatPlane?): EditRecipe {
        var r = if (mirror) base.copy(geometry = base.geometry.copy(flipHorizontal = !base.geometry.flipHorizontal)) else base
        if (blurs(faces) && person != null) r = r.copy(lensBlur = LensBlur(amount = blur, transition = 0f, bokeh = 0.3f, focus = FocusArea.SUBJECT))
        if (faces.isEmpty()) return r
        val soft = skin == SkinFinish.SOFT
        val light = if (faceLight) FaceRegions.backlitFaceLight(img, faces, person) else 0f
        if (soft || light > 0f) r = r.copy(portrait = PortraitSettings(if (soft) 0.35f else 0f, if (soft) 0.3f else 0f, light))
        return r
    }

    /** For the photo's record: what was done, or null if nothing. */
    fun note(r: EditRecipe): String? = listOfNotNull(
        if (r.lensBlur.active) "background blur ${(r.lensBlur.amount * 100).toInt()}%" else if (blur > 0f && !auto) "no background blur (no person found)" else null,
        if (r.portrait.faceLight > 0f) "backlit face brightened ${(r.portrait.faceLight * 100).toInt()}%" else null,
        if (r.portrait.skinSmoothing > 0f) "soft skin" else null,
        if (mirror) "mirrored as in the preview" else null,
    ).joinToString(", ").ifBlank { null }

    companion object {
        /** Presets shot in Portrait mode that are about the place or the whole group, so everything stays sharp. */
        private val DEEP_FOCUS = setOf("portrait.environmental", "portrait.group", "wildlife.pets")

        /** Same face size as the live view has to show, with room for a small move before the press. */
        private const val AUTO_FACE = 0.015f

        /** [autoPortrait]: Auto Scene sees a selfie or a portrait, which gets the light blur at most. */
        fun plan(mode: CameraMode, presetId: String?, drive: DriveMode, look: LookId, front: Boolean, blur: PortraitBlur, skin: SkinFinish, mirrorSelfies: Boolean, autoPortrait: Boolean = false): PortraitFinish {
            if (mode == CameraMode.PANORAMA) return PortraitFinish()
            // A burst is many full-size photos: the blur would take over a second for each.
            val oneShot = drive == DriveMode.SINGLE || drive == DriveMode.TIMER || drive == DriveMode.HDR_STACK || drive == DriveMode.NIGHT_STACK
            val auto = autoPortrait && mode == CameraMode.AUTO_SCENE && presetId == null
            return PortraitFinish(
                blur = when {
                    !oneShot || look == LookId.NONE && auto -> 0f
                    auto -> minOf(blur.amount, PortraitBlur.LIGHT.amount)
                    mode == CameraMode.PORTRAIT && presetId !in DEEP_FOCUS -> blur.amount
                    else -> 0f
                },
                auto = auto,
                skin = skin,
                mirror = front && mirrorSelfies,
                // No look means the camera's own picture, and Pro Manual the user's own exposure.
                faceLight = look != LookId.NONE && mode != CameraMode.PRO_MANUAL && mode != CameraMode.RAW_STUDIO,
            )
        }
    }
}
