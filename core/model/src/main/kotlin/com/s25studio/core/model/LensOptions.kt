package com.s25studio.core.model

import kotlin.math.abs

/** A lens shortcut in the viewfinder. [optical] is true only when the ratio maps to a physical lens. */
data class LensOption(val label: String, val zoomRatio: Float, val optical: Boolean, val detail: String)

/**
 * Builds the lens shortcuts for the camera the app binds, from runtime capabilities only.
 *
 * A physical lens is offered as an optical shortcut only when the bound camera is a logical
 * multi-camera that lists it as one of its physical cameras: only then does setting the zoom
 * ratio actually switch to that lens. Separate cameras that are not part of the bound logical
 * camera (for example a second front camera id) are never presented as zoom steps.
 */
object LensOptions {
    fun forCamera(device: DeviceCapabilities, base: LensInfo): List<LensOption> {
        val baseEq = base.equivalentFocalLength35mm.takeIf { it > 0f } ?: return listOf(LensOption("1x", 1f, true, "Main"))
        val range = base.zoomRatioRange
        val out = mutableListOf<LensOption>()
        val members = if (base.isLogicalMultiCamera) base.physicalCameraIds.mapNotNull(device::lens) else emptyList()
        members.filter { it.equivalentFocalLength35mm > 0f }.sortedBy { it.equivalentFocalLength35mm }.forEach { l ->
            val r = l.equivalentFocalLength35mm / baseEq
            if (r in (range.lower - 0.05f)..(range.upper + 0.05f) && out.none { abs(it.zoomRatio - r) < 0.15f }) {
                // Snap near-integer ratios (2.98 -> 3) so the label matches what the phone shows.
                val snapped = if (abs(r - Math.round(r)) < 0.15f && r >= 1f) Math.round(r).toFloat() else r
                out += LensOption(fmt(snapped), snapped.coerceIn(range.lower, range.upper), true,
                    "${l.role.label} · ${l.equivalentFocalLength35mm.toInt()}mm eq · optical")
            }
        }
        if (out.none { abs(it.zoomRatio - 1f) < 0.1f }) out += LensOption("1x", 1f, true, "${base.role.label} · ${baseEq.toInt()}mm eq")
        // Selfie cameras have one lens; 2x and 8x there are only crops of a small sensor (seen on the
        // S25 front camera). Offer only what the lens really is; pinch still zooms if wanted.
        if (base.facing == LensFacing.FRONT && members.isEmpty()) return out.sortedBy { it.zoomRatio }
        if (range.upper >= 2f && out.none { abs(it.zoomRatio - 2f) < 0.2f }) {
            out += LensOption("2x", 2f, false, "${(baseEq * 2).toInt()}mm eq · digital crop (not a separate lens)")
        }
        val maxOptical = out.filter { it.optical }.maxOfOrNull { it.zoomRatio } ?: 1f
        if (range.upper > maxOptical * 2.5f) {
            val r = minOf(range.upper, 10f)
            out += LensOption(fmt(r), r, false, "${(baseEq * r).toInt()}mm eq · digital zoom")
        }
        return out.sortedBy { it.zoomRatio }
    }

    fun fmt(r: Float) = if (r < 1f) "%.1fx".format(r) else if (r % 1f < 0.05f) "${r.toInt()}x" else "%.1fx".format(r)
}
