package com.s25studio.camera.ui

import android.graphics.Bitmap
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.s25studio.camera.AppGraph
import com.s25studio.camera.data.AppSettings
import com.s25studio.camera.data.PhotoEntity
import com.s25studio.camera.processing.AiStatus
import com.s25studio.camera.processing.BitmapIO
import com.s25studio.camera.processing.PhotoAi
import com.s25studio.camera.processing.PhotoAiException
import com.s25studio.core.model.LookId
import com.s25studio.engine.color.Lut3D
import com.s25studio.engine.color.SignatureLooks
import com.s25studio.engine.imaging.ArgbImage
import com.s25studio.engine.imaging.CoachAdvice
import com.s25studio.engine.imaging.CoachEdit
import com.s25studio.engine.imaging.EditRecipe
import com.s25studio.engine.imaging.EditRenderer
import com.s25studio.engine.imaging.ExportOptions
import com.s25studio.engine.imaging.FloatPlane
import com.s25studio.engine.imaging.GeometryOps
import com.s25studio.engine.imaging.PhotoCoach
import com.s25studio.engine.preset.Preset
import com.s25studio.engine.preset.PresetCategory
import com.s25studio.engine.preset.PresetDiff
import com.s25studio.engine.preset.PresetManager
import com.s25studio.engine.preset.PresetValidator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

// ---------------------------------------------------------------- Presets

data class PresetsUiState(
    val all: List<Preset> = emptyList(),
    val category: PresetCategory? = null,
    val favouritesOnly: Boolean = false,
    val query: String = "",
    val compare: Pair<Preset, Preset>? = null,
    val diffs: List<PresetDiff> = emptyList(),
    val message: String? = null,
) {
    val visible: List<Preset> get() = all.filter { p ->
        (category == null || p.category == category) && (!favouritesOnly || p.favourite) &&
            (query.isBlank() || p.name.contains(query, true) || p.tags.any { it.contains(query, true) })
    }
}

class PresetsViewModel(private val g: AppGraph) : ViewModel() {
    private val pm: PresetManager = g.presetManager
    private val _ui = MutableStateFlow(PresetsUiState())
    val ui: StateFlow<PresetsUiState> = _ui.asStateFlow()

    init { refresh() }

    fun refresh() = viewModelScope.launch { _ui.update { it.copy(all = pm.all()) } }
    fun setCategory(c: PresetCategory?) = _ui.update { it.copy(category = c) }
    fun setFavouritesOnly(v: Boolean) = _ui.update { it.copy(favouritesOnly = v) }
    fun setQuery(q: String) = _ui.update { it.copy(query = q) }
    fun consumeMessage() = _ui.update { it.copy(message = null) }
    fun availability(p: Preset) = g.compatibility.evaluate(p.mode)

    private fun op(msg: String, block: suspend () -> Unit) = viewModelScope.launch {
        val r = runCatching { block() }
        _ui.update { it.copy(all = pm.all(), message = r.exceptionOrNull()?.let { e -> "Failed: ${e.message}" } ?: msg) }
    }

    fun favourite(p: Preset) = op(if (p.favourite) "Removed from favourites" else "Added to favourites") { pm.setFavourite(p.id, !p.favourite) }
    fun duplicate(p: Preset) = op("Duplicated “${p.name}”") { pm.duplicate(p.id) }
    fun rename(p: Preset, name: String) = op("Renamed") { pm.rename(p.id, name) }
    fun delete(p: Preset) = op("Deleted “${p.name}”") { pm.delete(p.id) }
    fun restoreDefaults() = op("Built-in presets restored; your presets were removed") { pm.restoreDefaults() }
    fun variant(p: Preset, name: String, intensity: Float, lookIntensity: Float, evBias: Float) = op("Variant “$name” saved") {
        pm.createVariant(p.id, name) { it.copy(intensity = intensity, lookIntensity = lookIntensity, capture = it.capture.copy(evBias = evBias)) }
    }
    fun saveEdited(p: Preset) = op("Saved “${p.name}”") {
        val errs = PresetValidator.validate(p)
        require(errs.isEmpty()) { errs.joinToString("; ") }
        pm.save(p)
    }

    fun compare(a: Preset, b: Preset) = _ui.update { it.copy(compare = a to b, diffs = pm.compare(a, b)) }
    fun closeCompare() = _ui.update { it.copy(compare = null, diffs = emptyList()) }

    fun exportTo(uri: Uri, presets: List<Preset>) = op("Exported ${presets.size} preset(s)") {
        withContext(Dispatchers.IO) {
            g.context.contentResolver.openOutputStream(uri)?.use { it.write(pm.exportJson(presets).toByteArray()) } ?: error("Cannot write file")
        }
    }

    fun importFrom(uri: Uri) = viewModelScope.launch {
        val r = runCatching {
            val text = withContext(Dispatchers.IO) { g.context.contentResolver.openInputStream(uri)?.use { it.readBytes().toString(Charsets.UTF_8) } ?: error("Cannot read file") }
            pm.importJson(text)
        }
        _ui.update { it.copy(all = pm.all(), message = r.fold({ l -> "Imported ${l.size} preset(s)" }, { e -> "Import failed: ${e.message}" })) }
    }

    fun importCode(code: String) = op("Preset imported from code") { pm.save(PresetManager.fromSharePayload(code.trim()).copy(id = "")) }

    fun shareCode(p: Preset): String = PresetManager.toSharePayload(p)

    suspend fun qrBitmap(p: Preset): Bitmap? = withContext(Dispatchers.Default) {
        runCatching {
            val m = PresetManager.qrMatrix(shareCode(p), 720)
            val h = m.size; val w = m[0].size
            val px = IntArray(w * h) { i -> if (m[i / w][i % w]) 0xFF000000.toInt() else 0xFFFFFFFF.toInt() }
            Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
        }.getOrNull()
    }

    /** Writes a .s25preset.json to the share cache for the system share sheet. */
    fun shareFile(p: Preset): File = File(g.media.shareDir(), "${p.name.replace(Regex("[^A-Za-z0-9_-]+"), "_")}.s25preset.json")
        .apply { writeText(pm.exportJson(listOf(p))) }
}

// ---------------------------------------------------------------- Settings

class SettingsViewModel(private val g: AppGraph) : ViewModel() {
    fun update(change: (AppSettings) -> AppSettings) = viewModelScope.launch { g.settings.update(change) }

    // ---- My looks and imported LUTs (shown on the Looks screen)
    val savedLooks get() = g.looks.looks
    val luts get() = g.looks.luts
    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()
    fun consumeMessage() { _message.value = null }

    init { viewModelScope.launch { g.looks.refresh() } }

    fun shareCode(l: com.s25studio.engine.imaging.SavedLook): String = l.toShareCode()
    fun copied(l: com.s25studio.engine.imaging.SavedLook) { _message.value = "Code for “${l.name}” copied. Paste it in S25 Camera Studio on another phone." }

    fun importLookCode(code: String) = viewModelScope.launch {
        val r = runCatching { g.looks.importLookCode(code.trim()) }
        _message.value = r.fold({ "Imported look “${it.name}”" }, { "That code is not a S25 look" })
    }

    fun deleteLook(l: com.s25studio.engine.imaging.SavedLook) = viewModelScope.launch {
        g.looks.deleteLook(l.id); _message.value = "Deleted look “${l.name}”"
    }

    fun renameLook(l: com.s25studio.engine.imaging.SavedLook, name: String) = viewModelScope.launch { g.looks.renameLook(l.id, name) }

    fun importLut(uri: Uri, name: String) = viewModelScope.launch {
        val r = runCatching {
            val text = withContext(Dispatchers.IO) { g.context.contentResolver.openInputStream(uri)?.use { it.readBytes().toString(Charsets.UTF_8) } ?: error("Cannot read file") }
            g.looks.importLut(name, text)
        }
        _message.value = r.fold({ "Imported LUT “${it.name}”" }, { "Import failed: ${it.message}" })
    }

    fun deleteLut(l: com.s25studio.camera.data.StoredLut) = viewModelScope.launch {
        g.looks.deleteLut(l.id); _message.value = "Deleted LUT “${l.name}”"
    }

    /** Writes a .cube file for a signature look so it can be used in other editors. */
    fun exportCube(uri: Uri, look: LookId, intensity: Float) = viewModelScope.launch(Dispatchers.Default) {
        val cube = Lut3D.bake(SignatureLooks.gradeAt(look, intensity)).toCube("S25 Studio ${look.title} ${(intensity * 100).toInt()}%")
        withContext(Dispatchers.IO) { g.context.contentResolver.openOutputStream(uri)?.use { it.write(cube.toByteArray()) } }
    }
}

// ---------------------------------------------------------------- Library

class LibraryViewModel(private val g: AppGraph) : ViewModel() {
    // The flow outlives the screen by 5 s; if the database is closed in that time (tests close it after
    // each case) the query must end quietly instead of crashing the app's main thread.
    val photos: StateFlow<List<PhotoEntity>> = g.db.photos().observeAll()
        .catch { e -> android.util.Log.w("Library", "photo list query ended", e) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    private val thumbs = HashMap<Long, Bitmap>()
    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    suspend fun thumb(p: PhotoEntity): Bitmap? {
        thumbs[p.id]?.let { return it }
        return withContext(Dispatchers.IO) {
            runCatching { BitmapIO.decodeUprightFromUri(g.context, Uri.parse(p.displayUri), 360) }.getOrNull()
        }?.also { thumbs[p.id] = it }
    }

    fun toggleFavourite(p: PhotoEntity) = viewModelScope.launch { g.db.photos().update(p.copy(favourite = !p.favourite)) }

    fun delete(p: PhotoEntity) = viewModelScope.launch(Dispatchers.IO) {
        // Imported photos belong to the user's gallery: only our private copy and the record go.
        if (!p.imported) {
            g.media.delete(Uri.parse(p.displayUri))
            p.rawUri?.let { g.media.delete(Uri.parse(it)) }
        }
        p.originalPath?.let { File(it).delete() }
        g.db.photos().delete(p.id)
        thumbs.remove(p.id)
        _message.value = if (p.imported) "Removed from library" else "Photo deleted"
    }

    /** Imports a gallery image for editing. The source stays where it is; only a reference is stored. */
    fun import(uri: Uri, onDone: (Long) -> Unit) = viewModelScope.launch {
        val r = runCatching {
            withContext(Dispatchers.IO) {
                runCatching { g.context.contentResolver.takePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION) }
                val bytes = BitmapIO.readAll(g.context, uri)
                val bmp = BitmapIO.decodeUpright(bytes, 4096)
                // Keep a private copy so edits survive the source moving.
                val base = g.media.newBaseName("IMPORT")
                val orig = g.media.storeOriginal(base, bytes)
                g.db.photos().insert(PhotoEntity(
                    displayUri = uri.toString(), originalPath = orig.absolutePath, createdAt = System.currentTimeMillis(),
                    width = bmp.width, height = bmp.height, mode = "IMPORT", look = LookId.NONE.name,
                    recipeJson = EditRecipe.NONE.toJson(), summary = "Imported", imported = true,
                ))
            }
        }
        r.onSuccess(onDone).onFailure { _message.value = "Import failed: ${it.message}" }
    }

    // ---- Batch editing: long-press selects; the bar applies one action to every selected photo.

    val savedLooks get() = g.looks.looks
    val hasClipboard: Boolean get() = g.looks.clipboard != null
    private val _selection = MutableStateFlow<Set<Long>>(emptySet())
    val selection: StateFlow<Set<Long>> = _selection.asStateFlow()
    /** Batch progress as done/total, or null when idle. */
    private val _progress = MutableStateFlow<Pair<Int, Int>?>(null)
    val progress: StateFlow<Pair<Int, Int>?> = _progress.asStateFlow()

    init { viewModelScope.launch { g.looks.refresh() } }

    fun toggleSelect(id: Long) = _selection.update { if (id in it) it - id else it + id }
    fun selectAll(ids: List<Long>) = _selection.update { ids.toSet() }
    fun clearSelection() { _selection.value = emptySet() }

    private fun batch(verb: String, block: suspend (PhotoEntity) -> Unit) = viewModelScope.launch {
        val ids = _selection.value.toList()
        if (ids.isEmpty()) return@launch
        var ok = 0
        _progress.value = 0 to ids.size
        ids.forEachIndexed { i, id ->
            val p = g.db.photos().get(id)
            if (p != null && runCatching { block(p) }.isSuccess) ok++
            _progress.value = (i + 1) to ids.size
        }
        _progress.value = null
        _selection.value = emptySet()
        _message.value = if (ok == ids.size) "$verb $ok photo${if (ok == 1) "" else "s"}" else "$verb $ok of ${ids.size} photos"
    }

    private suspend fun editRecipe(p: PhotoEntity, change: (EditRecipe) -> EditRecipe) {
        val r = change(runCatching { EditRecipe.fromJson(p.recipeJson) }.getOrDefault(EditRecipe.NONE))
        g.db.photos().update(p.copy(recipeJson = r.toJson(), look = r.look.name))
    }

    fun batchLook(look: LookId, intensity: Float) = batch("${look.title} applied to") { p ->
        editRecipe(p) { it.copy(look = look, lookIntensity = intensity) }
    }

    fun batchSavedLook(l: com.s25studio.engine.imaging.SavedLook) = batch("“${l.name}” applied to") { p ->
        editRecipe(p) { com.s25studio.engine.imaging.RecipeTransfer.paste(l.recipe, it) }
    }

    fun batchPaste() {
        val c = g.looks.clipboard ?: run { _message.value = "Copy edits in the editor first"; return }
        batch("Edits pasted to") { p -> editRecipe(p) { com.s25studio.engine.imaging.RecipeTransfer.paste(c, it) } }
    }

    fun batchFavourite() = viewModelScope.launch {
        val sel = photos.value.filter { it.id in _selection.value }
        // If every selected photo is already a favourite, the action removes them; otherwise it adds.
        val add = sel.any { !it.favourite }
        sel.forEach { g.db.photos().update(it.copy(favourite = add)) }
        _selection.value = emptySet()
        _message.value = if (add) "Added ${sel.size} to favourites" else "Removed ${sel.size} from favourites"
    }

    fun batchDelete() = batch("Deleted") { p -> deleteNow(p) }

    /** Merges the 2-5 selected photos (the same scene at different exposures) into a new HDR photo. */
    fun mergeHdr() = viewModelScope.launch {
        val sel = photos.value.filter { it.id in _selection.value }.sortedBy { it.createdAt }
        if (sel.size !in 2..5) { _message.value = "Select 2 to 5 photos of the same scene to merge"; return@launch }
        _progress.value = 0 to 1
        val s = g.settings.settings.first()
        val r = runCatching {
            val bytes = withContext(Dispatchers.IO) { sel.map { g.exporter.sourceBytes(it) } }
            g.pipeline.mergeSaved(bytes, s.stripLocation, 95)
        }
        _progress.value = null
        _selection.value = emptySet()
        _message.value = r.fold({ "Merged ${sel.size} photos into a new HDR photo" }, { "HDR merge failed: ${it.message}" })
    }

    fun batchExport() = batch("Exported") { p ->
        val r = runCatching { EditRecipe.fromJson(p.recipeJson) }.getOrDefault(EditRecipe.NONE)
        g.exporter.export(p, r, ExportOptions(), null, g.looks.lut(r.lut?.id))
    }

    private suspend fun deleteNow(p: PhotoEntity) = withContext(Dispatchers.IO) {
        if (!p.imported) {
            g.media.delete(Uri.parse(p.displayUri))
            p.rawUri?.let { g.media.delete(Uri.parse(it)) }
        }
        p.originalPath?.let { File(it).delete() }
        g.db.photos().delete(p.id)
        thumbs.remove(p.id)
    }

    fun consumeMessage() { _message.value = null }
}

// ---------------------------------------------------------------- Editor

/** The AI coach for the open photo. */
data class CoachUi(
    /** Null until the first check. */
    val status: AiStatus? = null,
    val downloadedMb: Long? = null,
    val model: String? = null,
    /** What the model is doing now, or null when idle. */
    val busy: String? = null,
    val advice: CoachAdvice? = null,
    /** For each suggestion used, the recipe just before it: it counts as applied while that is in the undo list. */
    val appliedFrom: Map<Int, EditRecipe> = emptyMap(),
    val error: String? = null,
    val seconds: Float? = null,
)

/** State of an on-device model run for the open photo. */
enum class ModelState { NOT_RUN, RUNNING, READY, NOT_FOUND }

data class EditorUiState(
    val photo: PhotoEntity? = null,
    val recipe: EditRecipe = EditRecipe.NONE,
    val saved: EditRecipe = EditRecipe.NONE,
    val preview: Bitmap? = null,
    val original: Bitmap? = null,
    val showOriginal: Boolean = false,
    val rendering: Boolean = false,
    val subjectMaskReady: Boolean = false,
    val segmenting: Boolean = false,
    /** Depth model (lens blur by depth, Relight). */
    val depth: ModelState = ModelState.NOT_RUN,
    /** Sky model (Sky mask, sky replacement). NOT_FOUND = no sky in this photo. */
    val sky: ModelState = ModelState.NOT_RUN,
    val exporting: Boolean = false,
    val message: String? = null,
    val undo: List<EditRecipe> = emptyList(),
    val redo: List<EditRecipe> = emptyList(),
    /** The Faves row: pinned tools, then the most used (see engine Faves). */
    val faves: List<com.s25studio.engine.imaging.EditorTool> = com.s25studio.engine.imaging.EditorTool.DEFAULT_FAVES,
    val pinned: List<com.s25studio.engine.imaging.EditorTool> = emptyList(),
    val hasClipboard: Boolean = false,
    val coach: CoachUi = CoachUi(),
) {
    val dirty get() = recipe != saved
    /** True while suggestion [i] is part of the current edit (undo makes it available again). */
    fun coachApplied(i: Int) = recipe != EditRecipe.NONE && coach.appliedFrom[i]?.let { b -> undo.any { it === b } } == true
}

class EditorViewModel(private val g: AppGraph, private val ai: PhotoAi = g.photoAi) : ViewModel() {
    private val _ui = MutableStateFlow(EditorUiState())
    val ui: StateFlow<EditorUiState> = _ui.asStateFlow()
    private val renderer = EditRenderer()
    private var proxy: ArgbImage? = null
    private var subjectMask: FloatPlane? = null
    private var depthMap: FloatPlane? = null
    private var skyMask: FloatPlane? = null
    private var renderJob: Job? = null
    /** Faces in the open photo; null until looked for. */
    private var faces: List<com.s25studio.engine.imaging.computational.FaceLift.Box>? = null
    private var facesTried = false
    val savedLooks = g.looks.looks
    val luts = g.looks.luts
    private var usage: Map<com.s25studio.engine.imaging.EditorTool, Int> = emptyMap()

    init {
        viewModelScope.launch { g.looks.refresh() }
        viewModelScope.launch {
            g.settings.settings.collect { s ->
                usage = com.s25studio.engine.imaging.Faves.decode(s.editorUsage)
                val pinned = com.s25studio.engine.imaging.Faves.decodePinned(s.editorPinned)
                _ui.update { it.copy(pinned = pinned, faves = com.s25studio.engine.imaging.Faves.rank(usage, pinned), hasClipboard = g.looks.clipboard != null) }
            }
        }
    }

    /** Counts a tool opening, so the Faves row learns what this person uses. */
    fun noteToolUse(t: com.s25studio.engine.imaging.EditorTool) = viewModelScope.launch {
        g.settings.update { s ->
            val u = com.s25studio.engine.imaging.Faves.decode(s.editorUsage).toMutableMap()
            u[t] = (u[t] ?: 0) + 1
            s.copy(editorUsage = com.s25studio.engine.imaging.Faves.encode(u))
        }
    }

    fun togglePin(t: com.s25studio.engine.imaging.EditorTool) = viewModelScope.launch {
        g.settings.update { s ->
            val p = com.s25studio.engine.imaging.Faves.decodePinned(s.editorPinned)
            val n = if (t in p) p - t else (p + t).takeLast(5)
            s.copy(editorPinned = com.s25studio.engine.imaging.Faves.encodePinned(n))
        }
        _ui.update { it.copy(message = if (t in it.pinned) "${t.label} removed from Faves" else "${t.label} pinned to Faves") }
    }

    // ---- Apply to, auto, history ----

    fun editGrade(target: com.s25studio.engine.imaging.ApplyTarget, commit: Boolean = true, change: (com.s25studio.engine.color.GlobalGrade) -> com.s25studio.engine.color.GlobalGrade) {
        if (target.needsPersonMask) segmentSubject()
        edit(commit) { com.s25studio.engine.imaging.ApplyTarget.withGrade(it, target, change) }
    }

    fun autoLight(target: com.s25studio.engine.imaging.ApplyTarget) {
        val img = proxy ?: return
        viewModelScope.launch(Dispatchers.Default) {
            val auto = com.s25studio.engine.imaging.AutoAdjust.light(img, com.s25studio.engine.color.GlobalGrade.NEUTRAL)
            editGrade(target) { it.copy(exposureEv = auto.exposureEv, contrast = auto.contrast, highlights = auto.highlights, shadows = auto.shadows) }
            _ui.update { it.copy(message = "Auto light: %+.1f EV".format(auto.exposureEv)) }
        }
    }

    fun autoColour(target: com.s25studio.engine.imaging.ApplyTarget) {
        val img = proxy ?: return
        viewModelScope.launch(Dispatchers.Default) {
            val auto = com.s25studio.engine.imaging.AutoAdjust.colour(img, com.s25studio.engine.color.GlobalGrade.NEUTRAL)
            editGrade(target) { it.copy(temperature = auto.temperature, tint = auto.tint) }
            _ui.update { it.copy(message = "Auto colour balance applied") }
        }
    }

    fun removeStep(step: com.s25studio.engine.imaging.RecipeStep) {
        edit { com.s25studio.engine.imaging.RecipeStep.remove(it, step) }
        _ui.update { it.copy(message = "Removed ${step.label}") }
    }

    // ---- Looks, LUTs, copy and paste ----

    fun copyEdits() {
        g.looks.clipboard = _ui.value.recipe
        _ui.update { it.copy(hasClipboard = true, message = "Edits copied. Paste them here or on several photos in the library.") }
    }

    fun pasteEdits() {
        val c = g.looks.clipboard ?: return
        edit { com.s25studio.engine.imaging.RecipeTransfer.paste(c, it) }
        _ui.update { it.copy(message = "Edits pasted (crop and spot fixes kept)") }
    }

    fun saveLook(name: String) = viewModelScope.launch {
        val r = runCatching { g.looks.saveLook(name, _ui.value.recipe) }
        _ui.update { it.copy(message = r.fold({ l -> "Saved look “${l.name}”" }, { e -> "Could not save: ${e.message}" })) }
    }

    fun applySavedLook(l: com.s25studio.engine.imaging.SavedLook) = edit { com.s25studio.engine.imaging.RecipeTransfer.paste(l.recipe, it) }

    fun setLut(l: com.s25studio.camera.data.StoredLut?, intensity: Float = 1f) =
        edit { it.copy(lut = l?.let { x -> com.s25studio.engine.imaging.LutRef(x.id, x.name, intensity) }) }

    fun importLut(uri: Uri, name: String) = viewModelScope.launch {
        val r = runCatching {
            val text = withContext(Dispatchers.IO) { g.context.contentResolver.openInputStream(uri)?.use { it.readBytes().toString(Charsets.UTF_8) } ?: error("Cannot read file") }
            g.looks.importLut(name, text)
        }
        r.onSuccess { setLut(it) }
        _ui.update { it.copy(message = r.fold({ l -> "Imported LUT “${l.name}”" }, { e -> "Import failed: ${e.message}" })) }
    }

    fun open(id: Long) = viewModelScope.launch {
        val p = g.db.photos().get(id) ?: run { _ui.update { it.copy(message = "Photo not found") }; return@launch }
        val recipe = runCatching { EditRecipe.fromJson(p.recipeJson) }.getOrDefault(EditRecipe.NONE)
        subjectMask = null
        segmentTried = false
        faces = null; facesTried = false
        depthMap = null; skyMask = null
        coachJob?.cancel()
        val coach = _ui.value.coach
        _ui.value = EditorUiState(photo = p, recipe = recipe, saved = recipe, rendering = true,
            faves = _ui.value.faves, pinned = _ui.value.pinned, hasClipboard = g.looks.clipboard != null,
            coach = CoachUi(status = coach.status, downloadedMb = coach.downloadedMb, model = coach.model))
        val bmp = withContext(Dispatchers.IO) {
            runCatching { BitmapIO.decodeUpright(g.exporter.sourceBytes(p), PROXY_DIM) }.getOrNull()
        } ?: run { _ui.update { it.copy(rendering = false, message = "Cannot open image") }; return@launch }
        proxy = BitmapIO.toArgb(bmp)
        _ui.update { it.copy(original = bmp) }
        if (recipe.needsPerson) segmentSubject(quiet = true)
        render()
    }

    /** Edit with undo history; slider drags can pass [commit]=false and commit on release. */
    private var anchor: EditRecipe? = null

    fun edit(commit: Boolean = true, change: (EditRecipe) -> EditRecipe) {
        if (!commit && anchor == null) anchor = _ui.value.recipe
        _ui.update { s ->
            val n = change(s.recipe)
            if (n == s.recipe) s else s.copy(recipe = n, undo = if (commit) (s.undo + s.recipe).takeLast(50) else s.undo, redo = if (commit) emptyList() else s.redo)
        }
        render()
    }

    /** Ends a slider drag: records the state before the drag as one undo step. */
    fun commitGesture() {
        val a = anchor ?: return
        anchor = null
        _ui.update { s -> if (a == s.recipe) s else s.copy(undo = (s.undo + a).takeLast(50), redo = emptyList()) }
    }

    fun undo() { _ui.update { s -> s.undo.lastOrNull()?.let { s.copy(recipe = it, undo = s.undo.dropLast(1), redo = s.redo + s.recipe) } ?: s }; render() }
    fun redo() { _ui.update { s -> s.redo.lastOrNull()?.let { s.copy(recipe = it, redo = s.redo.dropLast(1), undo = s.undo + s.recipe) } ?: s }; render() }
    fun reset() = edit { EditRecipe.NONE }
    /** Aspect ratio (w/h) of the image after quarter turns, used for crop presets. */
    fun aspect(): Float {
        val o = _ui.value.original ?: return 1f
        val turned = _ui.value.recipe.geometry.quarterTurns % 2 == 1
        return if (turned) o.height.toFloat() / o.width else o.width.toFloat() / o.height
    }

    fun setShowOriginal(v: Boolean) = _ui.update { it.copy(showOriginal = v) }
    fun consumeMessage() = _ui.update { it.copy(message = null) }

    fun autoStraighten() {
        val img = proxy ?: return
        viewModelScope.launch(Dispatchers.Default) {
            val deg = GeometryOps.estimateTilt(img)
            edit { it.copy(geometry = it.geometry.copy(straightenDeg = -deg)) }
            _ui.update { it.copy(message = if (kotlin.math.abs(deg) < 0.2f) "Horizon already level" else "Straightened by %.1f°".format(-deg)) }
        }
    }

    private var segmentTried = false

    /** Erase tool brush radius (fraction of the photo's short side), chosen in the Erase panel. */
    @Volatile var eraseRadius: Float = 0.03f

    fun segmentSubject(quiet: Boolean = false) {
        // Once per photo: a photo without a person must not re-run the model on every slider move.
        if (subjectMask != null || _ui.value.segmenting || segmentTried) return
        segmentTried = true
        val bmp = _ui.value.original ?: return
        _ui.update { it.copy(segmenting = true) }
        viewModelScope.launch {
            val found = g.people.person(bmp)
            if (_ui.value.original !== bmp) return@launch // another photo was opened meanwhile
            subjectMask = found
            _ui.update { it.copy(segmenting = false, subjectMaskReady = subjectMask != null,
                message = if (subjectMask == null && !quiet) "No person found. Subject masks currently detect people only." else it.message) }
            render()
        }
    }

    /** Looks for faces once per photo, so the look and the Portrait tool treat skin as skin. */
    private fun findFaces() {
        if (facesTried) return
        val bmp = _ui.value.original ?: return
        facesTried = true
        viewModelScope.launch {
            val found = g.people.faces(bmp)
            if (_ui.value.original !== bmp) return@launch // another photo was opened meanwhile
            faces = found
            if (found.isNotEmpty()) render()
        }
    }

    /** Runs the depth model once per photo (about a second on the phone). */
    fun runDepth() {
        if (_ui.value.depth != ModelState.NOT_RUN) return
        val bmp = _ui.value.original ?: return
        _ui.update { it.copy(depth = ModelState.RUNNING) }
        viewModelScope.launch {
            val found = g.sceneModels.depth(bmp)
            if (_ui.value.original !== bmp) return@launch // another photo was opened meanwhile
            depthMap = found
            _ui.update { it.copy(depth = if (depthMap != null) ModelState.READY else ModelState.NOT_FOUND,
                message = if (depthMap == null) "Depth could not be estimated for this photo." else null) }
            render()
        }
    }

    /** Runs the sky model once per photo. */
    fun runSky() {
        if (_ui.value.sky != ModelState.NOT_RUN) return
        val bmp = _ui.value.original ?: return
        _ui.update { it.copy(sky = ModelState.RUNNING) }
        viewModelScope.launch {
            val found = g.sceneModels.sky(bmp)
            if (_ui.value.original !== bmp) return@launch // another photo was opened meanwhile
            skyMask = found
            _ui.update { it.copy(sky = if (skyMask != null) ModelState.READY else ModelState.NOT_FOUND) }
            render()
        }
    }

    // ---- AI coach (Gemini Nano on the phone) ----

    private var coachJob: Job? = null
    private var coachDownload: Job? = null

    private fun coach(change: (CoachUi) -> CoachUi) = _ui.update { it.copy(coach = change(it.coach)) }

    /** Asks Android whether the model can be used on this phone, and loads it if it can. */
    fun checkCoach() {
        if (coachDownload?.isActive == true) return
        viewModelScope.launch {
            val st = ai.status()
            val name = if (st == AiStatus.Ready) ai.modelName() else null
            coach { it.copy(status = st, model = name) }
            if (st == AiStatus.Ready) ai.warmUp()
            // Android is already fetching it: follow along until it is done.
            if (st == AiStatus.Downloading) downloadCoach()
        }
    }

    fun downloadCoach() {
        if (coachDownload?.isActive == true) return
        coach { it.copy(status = AiStatus.Downloading, downloadedMb = null, error = null) }
        coachDownload = viewModelScope.launch {
            val failed = try {
                ai.download().collect { bytes -> coach { it.copy(downloadedMb = bytes / 1_000_000) } }
                null
            } catch (e: PhotoAiException) { e.message }
            val st = ai.status()
            val name = if (st == AiStatus.Ready) ai.modelName() else null
            // Still "downloading" after a failure would leave the panel waiting for nothing.
            coach { it.copy(status = if (failed != null && st == AiStatus.Downloading) AiStatus.NeedsDownload else st, error = failed, model = name) }
        }
    }

    /** Runs one question about the photo as it looks now; a new question or photo replaces it. */
    private fun askModel(what: String, prompt: (com.s25studio.core.model.FrameStats) -> String, onAnswer: suspend (String, com.s25studio.core.model.FrameStats) -> Unit) {
        val s = _ui.value
        val bmp = s.preview ?: s.original ?: return
        if (s.coach.busy != null) return
        coach { it.copy(busy = what, error = null) }
        coachJob = viewModelScope.launch {
            val t0 = System.nanoTime()
            try {
                val (small, stats) = withContext(Dispatchers.Default) {
                    val b = BitmapIO.scaleToLongEdge(bmp, COACH_DIM)
                    b to com.s25studio.engine.imaging.FrameStatistics().analyzeArgb(BitmapIO.toArgb(b))
                }
                val answer = ai.ask(prompt(stats), small)
                coach { it.copy(seconds = (System.nanoTime() - t0) / 1e9f) }
                onAnswer(answer, stats)
                coach { it.copy(busy = null) }
            } catch (e: PhotoAiException) {
                coach { it.copy(busy = null, error = e.message) }
            }
        }
    }

    fun coachPhoto() = askModel("Looking at your photo…",
        { PhotoCoach.coachPrompt(PhotoCoach.facts(it, _ui.value.photo?.summary.orEmpty())) }) { answer, stats ->
        // Only offer edits that can do something here: no sky edits without a sky, no subject edits without a person.
        val a = PhotoCoach.parseAdvice(answer, stats).let { x -> x.copy(edits = x.edits.filter { hasArea(it.area) }) }
        coach { if (a.isEmpty) it.copy(error = "The model gave no usable advice for this photo. Try again.") else it.copy(advice = a, appliedFrom = emptyMap()) }
    }

    fun applyCoachEdit(i: Int) {
        val e = _ui.value.coach.advice?.edits?.getOrNull(i) ?: return
        if (_ui.value.coachApplied(i)) return
        val before = _ui.value.recipe
        applyCoachEdits(listOf(e))
        coach { it.copy(appliedFrom = it.appliedFrom + (i to before)) }
    }

    /** An edit asked for in the person's own words, applied as one undo step. */
    fun askForEdit(request: String) {
        if (PhotoCoach.cleanRequest(request).isEmpty()) return
        askModel("Working out the edit…", { PhotoCoach.editPrompt(request) }) { answer, _ ->
            val r = PhotoCoach.parseEdits(answer)
            if (r.edits.isEmpty()) coach { it.copy(error = r.refusal?.let { why -> "Not possible with these tools: $why" } ?: "I couldn't turn that into an edit. Try other words, such as “brighter” or “warmer sky”.") }
            else {
                val (usable, missing) = r.edits.partition { hasArea(it.area) }
                if (usable.isNotEmpty()) {
                    applyCoachEdits(usable)
                    _ui.update { it.copy(message = "Applied " + usable.joinToString(", ") { e -> e.label } + ". Undo takes it back.") }
                }
                if (missing.isNotEmpty()) coach { it.copy(error = (if (missing.any { e -> e.area == com.s25studio.engine.imaging.ApplyTarget.SKY }) "No sky was found in this photo"
                    else "No person was found in this photo") + ", so this was not applied: " + missing.joinToString(", ") { e -> e.label } + ".") }
            }
        }
    }

    private fun applyCoachEdits(edits: List<CoachEdit>) {
        edit { r -> edits.fold(r) { x, e -> e.applyTo(x) } }
    }

    /** Waits for the person or sky model, and says whether [t] exists in this photo. */
    private suspend fun hasArea(t: com.s25studio.engine.imaging.ApplyTarget): Boolean = when {
        t.needsPersonMask -> { segmentSubject(quiet = true); _ui.first { !it.segmenting }; subjectMask != null }
        t == com.s25studio.engine.imaging.ApplyTarget.SKY -> { runSky(); _ui.first { it.sky == ModelState.READY || it.sky == ModelState.NOT_FOUND }.sky == ModelState.READY }
        else -> true
    }

    private fun render() {
        val img = proxy ?: return
        val recipe = _ui.value.recipe
        if (recipe.needsDepth) runDepth()
        if (recipe.needsSky) runSky()
        if (recipe.needsFaces) findFaces()
        renderJob?.cancel()
        renderJob = viewModelScope.launch(Dispatchers.Default) {
            delay(30) // coalesce rapid slider changes
            _ui.update { it.copy(rendering = true) }
            val out = runCatching { renderer.render(EditRenderer.Inputs(img, subjectMask, g.looks.lut(recipe.lut?.id), depthMap, skyMask, faces.orEmpty()), recipe) }.getOrNull()
            if (out != null) _ui.update { it.copy(preview = BitmapIO.toBitmap(out), rendering = false) }
            else _ui.update { it.copy(rendering = false, message = "Render failed") }
        }
    }

    fun save() = viewModelScope.launch {
        val s = _ui.value; val p = s.photo ?: return@launch
        val np = p.copy(recipeJson = s.recipe.toJson(), look = s.recipe.look.name)
        g.db.photos().update(np)
        _ui.update { it.copy(photo = np, saved = s.recipe, message = "Edits saved (original untouched)") }
    }

    fun export(opts: ExportOptions, onDone: (Uri) -> Unit = {}) = viewModelScope.launch {
        val s = _ui.value; val p = s.photo ?: return@launch
        _ui.update { it.copy(exporting = true) }
        // Full-resolution subject mask is sampled from the proxy mask in normalised coordinates.
        val r = runCatching { g.exporter.export(p, s.recipe, opts, subjectMask, g.looks.lut(s.recipe.lut?.id), depthMap, skyMask, faces) }
        _ui.update { it.copy(exporting = false, message = r.fold(
            { res -> "Exported ${res.width}×${res.height}" + if (res.passthrough) " (original file, no recompression)" else "" },
            { e -> "Export failed: ${e.message}" })) }
        r.onSuccess { onDone(it.uri) }
    }

    override fun onCleared() { ai.close() }

    companion object {
        const val PROXY_DIM = 1600
        /** Long edge of the picture shown to the language model: enough to judge a photo, quick to read. */
        const val COACH_DIM = 768
    }
}
