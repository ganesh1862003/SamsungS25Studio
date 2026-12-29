package com.s25studio.camera.processing

import com.s25studio.camera.graph

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetectorOptions
import com.google.mlkit.vision.segmentation.Segmentation
import com.google.mlkit.vision.segmentation.selfie.SelfieSegmenterOptions
import com.s25studio.camera.data.MediaRepository
import com.s25studio.camera.data.PhotoEntity
import com.s25studio.engine.imaging.EditRecipe
import com.s25studio.engine.imaging.EditRenderer
import com.s25studio.engine.imaging.ExportFormat
import com.s25studio.engine.imaging.ExportOptions
import com.s25studio.engine.imaging.ExportPlanner
import com.s25studio.engine.imaging.FloatPlane
import com.s25studio.engine.imaging.GeometryOps
import com.s25studio.engine.imaging.Px
import com.s25studio.engine.imaging.computational.FaceLift
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.ByteOrder

/** Export Engine: renders the non-destructive recipe at full resolution and writes the requested format. */
class Exporter(private val context: Context, private val media: MediaRepository) {
    private val renderer = EditRenderer()

    data class Result(val uri: Uri, val width: Int, val height: Int, val passthrough: Boolean, val bytes: Long)

    fun sourceBytes(photo: PhotoEntity): ByteArray =
        photo.originalPath?.let { p -> File(p).takeIf { it.exists() }?.readBytes() } ?: BitmapIO.readAll(context, Uri.parse(photo.displayUri))

    /** The kept original of a merged photo has no camera data of its own; the saved photo has it. */
    private fun exifSource(photo: PhotoEntity, original: ByteArray): ByteArray {
        val has = runCatching { androidx.exifinterface.media.ExifInterface(java.io.ByteArrayInputStream(original)).getAttribute(androidx.exifinterface.media.ExifInterface.TAG_DATETIME) }.getOrNull() != null
        return if (has) original else runCatching { BitmapIO.readAll(context, Uri.parse(photo.displayUri)) }.getOrDefault(original)
    }

    /** An exported copy keeps the record of how the photo was taken, not only the edit. */
    private fun comment(photo: PhotoEntity, recipe: EditRecipe?): String =
        BitmapIO.record(listOfNotNull(photo.summary.ifBlank { null }, recipe?.let { "Edited: ${it.look.code}" }).joinToString("\n"))

    suspend fun export(photo: PhotoEntity, recipe: EditRecipe, opts: ExportOptions, subjectMask: FloatPlane? = null, lut: com.s25studio.engine.color.Lut3D? = null,
               depth: FloatPlane? = null, sky: FloatPlane? = null, faces: List<FaceLift.Box>? = null): Result = withContext(Dispatchers.Default) {
        val base = media.newBaseName("S25EX")
        if (opts.format == ExportFormat.DNG) {
            val raw = photo.rawUri ?: error("This photo has no RAW file")
            val bytes = BitmapIO.readAll(context, Uri.parse(raw))
            val uri = media.saveImage("$base.dng", ExportFormat.DNG.mime) { it.write(bytes) }
            return@withContext Result(uri, photo.width, photo.height, true, bytes.size.toLong())
        }
        val src = sourceBytes(photo)
        val plan = ExportPlanner.plan(photo.width, photo.height, recipe, opts, srcIsJpeg = true)
        if (plan.passthrough && photo.originalPath != null) {
            // The pixels stay as they are; only the record of how the photo was made is added.
            val copy = File(media.tempDir(), "$base.jpg").apply { writeBytes(src) }
            if (opts.keepMetadata && !BitmapIO.hasGainMap(src))
                runCatching { BitmapIO.copyExif(exifSource(photo, src), copy, opts.stripLocation, "S25 Camera Studio", comment(photo, null), inPlace = true) }.onFailure { copy.writeBytes(src) }
            val uri = media.saveFile("$base.jpg", "image/jpeg", copy)
            copy.delete()
            return@withContext Result(uri, photo.width, photo.height, true, src.size.toLong())
        }
        val decoded = BitmapIO.decodeUpright(src)
        // Batch exports have no editor session: run the models here when the recipe needs them.
        val d = depth ?: if (recipe.needsDepth) context.graph.sceneModels.depth(decoded) else null
        val sk = sky ?: if (recipe.needsSky) context.graph.sceneModels.sky(decoded) else null
        val fc = faces ?: if (recipe.needsFaces || recipe.needsPerson) context.graph.people.faces(decoded) else emptyList()
        val person = subjectMask ?: if (recipe.needsPerson) context.graph.people.person(decoded, fc) else null
        val img = BitmapIO.toArgb(decoded)
        var out = renderer.render(EditRenderer.Inputs(img, person, lut, d, sk, fc), recipe)
        if (!plan.crop.isFull) out = GeometryOps.crop(out, plan.crop)
        var bmp = BitmapIO.toBitmap(out)
        if (bmp.width != plan.outWidth || bmp.height != plan.outHeight) {
            bmp = Bitmap.createScaledBitmap(bmp, plan.outWidth.coerceAtLeast(1), plan.outHeight.coerceAtLeast(1), true)
        }
        val (bytes, mime, ext) = when (opts.format) {
            ExportFormat.PNG -> Triple(BitmapIO.encodePng(bmp), "image/png", "png")
            else -> Triple(BitmapIO.encodeJpeg(bmp, opts.quality), "image/jpeg", "jpg")
        }
        val tmp = File(media.tempDir(), "$base.$ext").apply { writeBytes(bytes) }
        if (opts.keepMetadata) {
            val write = { BitmapIO.copyExif(exifSource(photo, src), tmp, opts.stripLocation, "S25 Camera Studio", comment(photo, recipe)) }
            if (ext == "jpg") write() else runCatching(write).onFailure { tmp.writeBytes(bytes) }
        }
        val uri = media.saveFile("$base.$ext", mime, tmp)
        val len = tmp.length(); tmp.delete()
        Result(uri, bmp.width, bmp.height, false, len)
    }
}

/**
 * Finds people in a finished photo, on the phone: faces (ML Kit) and a mask of whole people. MODNet
 * draws the mask, down to the hair; ML Kit's rougher segmenter confirms that there is a person when no
 * face shows, and stands in if MODNet can't run. Geometry only: nobody is recognised.
 */
class PeopleFinder(private val models: SceneModels) {
    private val seg by lazy { Segmentation.getClient(SelfieSegmenterOptions.Builder().setDetectorMode(SelfieSegmenterOptions.SINGLE_IMAGE_MODE).build()) }
    private val detector by lazy { FaceDetection.getClient(FaceDetectorOptions.Builder()
        .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_ACCURATE).setMinFaceSize(0.06f).build()) }

    /** Faces in the photo's normalised coordinates; empty if none. */
    suspend fun faces(bmp: Bitmap): List<FaceLift.Box> = withContext(Dispatchers.Default) {
        val small = BitmapIO.scaleToLongEdge(bmp, 1024)
        runCatching { Tasks.await(detector.process(InputImage.fromBitmap(small, 0))) }.getOrDefault(emptyList()).map { f ->
            val b = f.boundingBox
            FaceLift.Box(b.left.toFloat() / small.width, b.top.toFloat() / small.height, b.right.toFloat() / small.width, b.bottom.toFloat() / small.height)
        }
    }

    /** The people in the photo, or null if there are none. Pass [faces] if they are known already. */
    suspend fun person(bmp: Bitmap, faces: List<FaceLift.Box>? = null): FloatPlane? {
        val rough = if (faces.isNullOrEmpty()) rough(bmp) ?: return null else null
        return models.person(bmp)?.takeIf { p -> p.data.count { it > 0.5f } > p.data.size / 200 } ?: rough ?: rough(bmp)
    }

    private suspend fun rough(bmp: Bitmap): FloatPlane? = withContext(Dispatchers.Default) {
        val small = BitmapIO.scaleToLongEdge(bmp, 512)
        val mask = runCatching { Tasks.await(seg.process(InputImage.fromBitmap(small, 0))) }.getOrNull() ?: return@withContext null
        val buf = mask.buffer.order(ByteOrder.nativeOrder())
        buf.rewind()
        val w = mask.width; val h = mask.height
        val data = FloatArray(w * h) { buf.float }
        FloatPlane(w, h, data).takeIf { p -> p.data.any { it > 0.5f } }
    }
}

@Suppress("unused")
private fun lumaOf(p: Int) = Px.luma(p)
