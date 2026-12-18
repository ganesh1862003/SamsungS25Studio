package com.s25studio.camera.data

import android.content.Context
import com.s25studio.engine.color.Lut3D
import com.s25studio.engine.imaging.EditRecipe
import com.s25studio.engine.imaging.SavedLook
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

/** An imported .cube LUT stored in app storage. */
data class StoredLut(val id: String, val name: String, val size: Int)

/**
 * The user's saved looks and imported LUTs. Stored as small files in app-private storage (no
 * database migration needed, nothing leaves the phone).
 */
class LookStore(context: Context) {
    private val looksDir = File(context.filesDir, "looks").apply { mkdirs() }
    private val lutDir = File(context.filesDir, "luts").apply { mkdirs() }
    private val lutCache = HashMap<String, Lut3D>()

    private val _looks = MutableStateFlow<List<SavedLook>>(emptyList())
    val looks: StateFlow<List<SavedLook>> = _looks.asStateFlow()
    private val _luts = MutableStateFlow<List<StoredLut>>(emptyList())
    val luts: StateFlow<List<StoredLut>> = _luts.asStateFlow()

    /** Edits copied with "Copy edits", pasted on other photos (kept for the session). */
    @Volatile var clipboard: EditRecipe? = null

    suspend fun refresh() = withContext(Dispatchers.IO) {
        _looks.value = looksDir.listFiles { f -> f.name.endsWith(".json") }.orEmpty()
            .mapNotNull { runCatching { SavedLook.fromJson(it.readText()) }.getOrNull() }.sortedByDescending { it.createdAt }
        _luts.value = lutDir.listFiles { f -> f.name.endsWith(".cube") }.orEmpty().mapNotNull { f ->
            val name = File(lutDir, f.nameWithoutExtension + ".name").takeIf { it.exists() }?.readText() ?: f.nameWithoutExtension
            val size = runCatching { f.useLines { l -> l.firstOrNull { it.startsWith("LUT_3D_SIZE") }?.split(Regex("\\s+"))?.get(1)?.toInt() } }.getOrNull() ?: 0
            StoredLut(f.nameWithoutExtension, name, size)
        }.sortedBy { it.name.lowercase() }
    }

    suspend fun saveLook(name: String, recipe: EditRecipe): SavedLook = withContext(Dispatchers.IO) {
        val look = SavedLook.from(UUID.randomUUID().toString().take(12), name, recipe)
        File(looksDir, "${look.id}.json").writeText(look.toJson())
        refresh(); look
    }

    suspend fun importLookCode(code: String): SavedLook = withContext(Dispatchers.IO) {
        val l = SavedLook.fromShareCode(code)
        val fresh = l.copy(id = UUID.randomUUID().toString().take(12), createdAt = System.currentTimeMillis())
        File(looksDir, "${fresh.id}.json").writeText(fresh.toJson())
        refresh(); fresh
    }

    suspend fun renameLook(id: String, name: String) = withContext(Dispatchers.IO) {
        val f = File(looksDir, "$id.json")
        runCatching { SavedLook.fromJson(f.readText()) }.getOrNull()?.let { f.writeText(it.copy(name = name.trim().ifEmpty { it.name }).toJson()) }
        refresh()
    }

    suspend fun deleteLook(id: String) = withContext(Dispatchers.IO) { File(looksDir, "$id.json").delete(); refresh() }

    /** Validates and stores a .cube file. Throws with a readable message if it is not a 3D LUT. */
    suspend fun importLut(name: String, text: String): StoredLut = withContext(Dispatchers.IO) {
        val lut = runCatching { Lut3D.parseCube(text) }.getOrElse { throw IllegalArgumentException("Not a 3D .cube LUT (${it.message})") }
        require(lut.size in 2..129) { "LUT size ${lut.size} is not supported" }
        val id = UUID.randomUUID().toString().take(12)
        File(lutDir, "$id.cube").writeText(text)
        File(lutDir, "$id.name").writeText(name.removeSuffix(".cube").ifBlank { "LUT" })
        lutCache[id] = lut
        refresh()
        _luts.value.first { it.id == id }
    }

    suspend fun deleteLut(id: String) = withContext(Dispatchers.IO) {
        File(lutDir, "$id.cube").delete(); File(lutDir, "$id.name").delete(); lutCache.remove(id); refresh()
    }

    /** The table for a recipe's LUT reference, or null if it was deleted. */
    fun lut(id: String?): Lut3D? {
        if (id == null) return null
        synchronized(lutCache) {
            lutCache[id]?.let { return it }
            val f = File(lutDir, "$id.cube").takeIf { it.exists() } ?: return null
            return runCatching { Lut3D.parseCube(f.readText()) }.getOrNull()?.also { lutCache[id] = it }
        }
    }
}
