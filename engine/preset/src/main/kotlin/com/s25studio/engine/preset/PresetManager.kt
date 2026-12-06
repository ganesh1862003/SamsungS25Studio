package com.s25studio.engine.preset

import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import kotlinx.serialization.json.Json
import java.io.ByteArrayOutputStream
import java.util.Base64
import java.util.UUID
import java.util.zip.Deflater
import java.util.zip.Inflater

/** Persistence abstraction for user presets (implemented with Room on Android, in-memory in tests). */
interface PresetStore {
    suspend fun userPresets(): List<Preset>
    suspend fun upsert(p: Preset)
    suspend fun delete(id: String)
    suspend fun favourites(): Set<String>
    suspend fun setFavourite(id: String, fav: Boolean)
    suspend fun clearUser()
}

class InMemoryPresetStore : PresetStore {
    private val map = LinkedHashMap<String, Preset>()
    private val favs = mutableSetOf<String>()
    override suspend fun userPresets() = map.values.toList()
    override suspend fun upsert(p: Preset) { map[p.id] = p }
    override suspend fun delete(id: String) { map.remove(id); favs.remove(id) }
    override suspend fun favourites() = favs.toSet()
    override suspend fun setFavourite(id: String, fav: Boolean) { if (fav) favs += id else favs -= id }
    override suspend fun clearUser() { map.clear(); favs.clear() }
}

data class PresetDiff(val field: String, val a: String, val b: String)

/** User-facing preset library operations. */
class PresetManager(private val store: PresetStore, private val clock: () -> Long = System::currentTimeMillis) {

    suspend fun all(): List<Preset> {
        val favs = store.favourites()
        return (PresetLibrary.all + store.userPresets()).map { it.copy(favourite = it.id in favs) }
    }

    suspend fun get(id: String): Preset? = all().firstOrNull { it.id == id }

    /** Save a user preset (built-ins are immutable: saving one creates a variant). */
    suspend fun save(p: Preset): Preset {
        val toSave = if (p.builtIn) p.copy(id = newId(), builtIn = false, parentId = p.id, createdAt = clock()) else p
        val v = PresetValidator.validate(toSave)
        require(v.isEmpty()) { "Invalid preset: ${v.joinToString()}" }
        val saved = toSave.copy(updatedAt = clock(), createdAt = if (toSave.createdAt == 0L) clock() else toSave.createdAt)
        store.upsert(saved)
        return saved
    }

    suspend fun duplicate(id: String, newName: String? = null): Preset {
        val src = requireNotNull(get(id)) { "No preset $id" }
        return save(src.copy(id = newId(), name = newName ?: "${src.name} copy", builtIn = false, parentId = src.id, favourite = false, createdAt = 0L))
    }

    /** Variant with custom tweaks, linked to its parent. */
    suspend fun createVariant(id: String, name: String, transform: (Preset) -> Preset): Preset {
        val src = requireNotNull(get(id))
        return save(transform(src).copy(id = newId(), name = name, builtIn = false, parentId = src.id, createdAt = 0L))
    }

    suspend fun rename(id: String, name: String): Preset {
        val p = requireNotNull(store.userPresets().firstOrNull { it.id == id }) { "Only user presets can be renamed" }
        require(name.isNotBlank())
        return save(p.copy(name = name.trim()))
    }

    suspend fun delete(id: String) {
        require(PresetLibrary.byId(id) == null) { "Built-in presets cannot be deleted" }
        store.delete(id)
    }

    suspend fun setFavourite(id: String, fav: Boolean) = store.setFavourite(id, fav)

    /** Restore defaults: removes all user presets and favourites. */
    suspend fun restoreDefaults() = store.clearUser()

    suspend fun compare(aId: String, bId: String): List<PresetDiff> {
        val a = requireNotNull(get(aId)); val b = requireNotNull(get(bId))
        return compare(a, b)
    }

    fun compare(a: Preset, b: Preset): List<PresetDiff> {
        val out = mutableListOf<PresetDiff>()
        fun d(name: String, x: Any?, y: Any?) { if (x != y) out += PresetDiff(name, x.toString(), y.toString()) }
        d("Category", a.category.title, b.category.title)
        d("Mode", a.mode.title, b.mode.title)
        d("Lighting", a.lighting.label, b.lighting.label)
        d("Lens", "${a.lens.minEquivMm.toInt()}-${a.lens.maxEquivMm.toInt()}mm", "${b.lens.minEquivMm.toInt()}-${b.lens.maxEquivMm.toInt()}mm")
        d("Max shutter", a.capture.maxShutterS?.let { "1/${(1 / it).toInt()}" }, b.capture.maxShutterS?.let { "1/${(1 / it).toInt()}" })
        d("Max ISO", a.capture.maxIso, b.capture.maxIso)
        d("EV bias", a.capture.evBias, b.capture.evBias)
        d("White balance", a.capture.whiteBalanceK ?: "Auto", b.capture.whiteBalanceK ?: "Auto")
        d("Metering", a.capture.metering.label, b.capture.metering.label)
        d("Format", a.capture.format.label, b.capture.format.label)
        d("Drive", a.capture.drive, b.capture.drive)
        d("Look", a.look.title, b.look.title)
        d("Look intensity", a.lookIntensity, b.lookIntensity)
        d("Intensity", a.intensity, b.intensity)
        d("Colour profile", a.colour, b.colour)
        d("Export", a.output.export, b.output.export)
        return out
    }

    // ---- Import / export ----

    fun exportJson(presets: List<Preset>): String = json.encodeToString(PresetBundle.serializer(), PresetBundle(presets = presets))

    /** Imports a bundle; ids are regenerated to avoid collisions; returns the imported presets. */
    suspend fun importJson(text: String): List<Preset> {
        val bundle = json.decodeFromString(PresetBundle.serializer(), text)
        require(bundle.schema <= PresetBundle.SCHEMA_VERSION) { "Bundle schema ${bundle.schema} is newer than supported" }
        return bundle.presets.map { save(it.copy(id = newId(), builtIn = false, favourite = false, createdAt = 0L)) }
    }

    private fun newId() = "user." + UUID.randomUUID().toString().take(12)

    companion object {
        val json = Json { ignoreUnknownKeys = true; encodeDefaults = false; prettyPrint = true }
        private val compactJson = Json { ignoreUnknownKeys = true; encodeDefaults = false }
        const val QR_PREFIX = "S25P1:"

        /** Compact, deflated, base64url payload for QR sharing. */
        fun toSharePayload(p: Preset): String {
            // Category adaptation tables are regenerated on import, so only overrides travel.
            val defaults = Adaptations.forCategory(p.category)
            val slim = p.copy(adaptations = p.adaptations.filter { (k, v) -> defaults[k] != v }, favourite = false)
            val bytes = compactJson.encodeToString(Preset.serializer(), slim).toByteArray()
            val def = Deflater(Deflater.BEST_COMPRESSION)
            def.setInput(bytes); def.finish()
            val buf = ByteArray(bytes.size + 64)
            val n = def.deflate(buf); def.end()
            return QR_PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(buf.copyOf(n))
        }

        fun fromSharePayload(s: String): Preset {
            require(s.startsWith(QR_PREFIX)) { "Not an S25 Camera Studio preset code" }
            val raw = Base64.getUrlDecoder().decode(s.removePrefix(QR_PREFIX))
            val inf = Inflater(); inf.setInput(raw)
            val out = ByteArrayOutputStream(); val tmp = ByteArray(4096)
            while (!inf.finished()) { val n = inf.inflate(tmp); if (n == 0 && inf.needsInput()) break; out.write(tmp, 0, n) }
            inf.end()
            val p = compactJson.decodeFromString(Preset.serializer(), out.toString(Charsets.UTF_8))
            return p.copy(adaptations = Adaptations.forCategory(p.category) + p.adaptations, builtIn = false)
        }

        /** QR matrix (true = dark module) for the share payload. Rendered to a Bitmap by the app. */
        fun qrMatrix(payload: String, size: Int = 512): Array<BooleanArray> {
            val m = QRCodeWriter().encode(payload, BarcodeFormat.QR_CODE, size, size,
                mapOf(EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.L, EncodeHintType.MARGIN to 2))
            return Array(m.height) { y -> BooleanArray(m.width) { x -> m.get(x, y) } }
        }
    }
}

object PresetValidator {
    fun validate(p: Preset): List<String> {
        val e = mutableListOf<String>()
        if (p.id.isBlank()) e += "id is blank"
        if (p.name.isBlank()) e += "name is blank"
        if (p.lookIntensity !in 0f..1.5f) e += "lookIntensity out of range"
        if (p.intensity !in 0f..1.5f) e += "intensity out of range"
        if (p.capture.maxIso !in 25..409600) e += "maxIso out of range"
        if (p.capture.evBias !in -5f..5f) e += "evBias out of range"
        p.capture.maxShutterS?.let { if (it <= 0 || it > 60) e += "maxShutterS out of range" }
        p.capture.minShutterS?.let { if (it <= 0 || it > 60) e += "minShutterS out of range" }
        if (p.capture.minShutterS != null && p.capture.maxShutterS != null && p.capture.minShutterS > p.capture.maxShutterS) e += "minShutterS > maxShutterS"
        p.capture.whiteBalanceK?.let { if (it !in 1500..15000) e += "whiteBalanceK out of range" }
        if (p.lens.minEquivMm > p.lens.maxEquivMm) e += "lens range inverted"
        if (p.output.export.quality !in 50..100) e += "export quality out of range"
        return e
    }

    fun validateLibrary(list: List<Preset>): List<String> {
        val e = mutableListOf<String>()
        val dup = list.groupBy { it.id }.filterValues { it.size > 1 }.keys
        if (dup.isNotEmpty()) e += "duplicate ids: $dup"
        list.forEach { p -> validate(p).forEach { e += "${p.id}: $it" } }
        val missing = PresetCategory.entries.filter { c -> list.none { it.category == c } }
        if (missing.isNotEmpty()) e += "categories without presets: $missing"
        return e
    }
}
