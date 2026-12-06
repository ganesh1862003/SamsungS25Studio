package com.s25studio.camera.data

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Storage Manager: writes finished images to the shared gallery via MediaStore (no storage
 * permission needed on Android 10+) and keeps untouched originals in app-private storage so edits
 * stay non-destructive.
 */
class MediaRepository(private val context: Context) {
    private val albumPath = "Pictures/S25 Camera Studio"
    private val nameFmt = SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US)

    fun context(): Context = context

    fun newBaseName(prefix: String = "S25"): String = "${prefix}_${nameFmt.format(Date())}"

    /** Insert a pending MediaStore entry, let [write] fill it, then publish it. */
    fun saveImage(displayName: String, mime: String, write: (java.io.OutputStream) -> Unit): Uri {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, displayName)
            put(MediaStore.Images.Media.MIME_TYPE, mime)
            put(MediaStore.Images.Media.DATE_TAKEN, System.currentTimeMillis())
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.Images.Media.RELATIVE_PATH, albumPath)
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
        }
        val collection = MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val uri = resolver.insert(collection, values) ?: error("MediaStore insert failed")
        try {
            resolver.openOutputStream(uri)?.use(write) ?: error("Cannot open output stream")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                resolver.update(uri, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null)
            }
        } catch (t: Throwable) {
            resolver.delete(uri, null, null)
            throw t
        }
        return uri
    }

    fun saveFile(displayName: String, mime: String, file: File): Uri = saveImage(displayName, mime) { out -> file.inputStream().use { it.copyTo(out) } }

    /** ContentValues for CameraX OutputFileOptions targeting MediaStore (used for DNG output). */
    fun mediaStoreValues(displayName: String, mime: String) = ContentValues().apply {
        put(MediaStore.Images.Media.DISPLAY_NAME, displayName)
        put(MediaStore.Images.Media.MIME_TYPE, mime)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) put(MediaStore.Images.Media.RELATIVE_PATH, albumPath)
    }

    fun originalsDir(): File = File(context.filesDir, "originals").apply { mkdirs() }
    fun tempDir(): File = File(context.cacheDir, "work").apply { mkdirs() }
    fun shareDir(): File = File(context.cacheDir, "share").apply { mkdirs() }

    fun storeOriginal(baseName: String, bytes: ByteArray): File = File(originalsDir(), "$baseName.jpg").apply { writeBytes(bytes) }

    fun delete(uri: Uri): Boolean = runCatching { context.contentResolver.delete(uri, null, null) > 0 }.getOrDefault(false)
}
