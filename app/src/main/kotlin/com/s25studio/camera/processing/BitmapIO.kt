package com.s25studio.camera.processing

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import com.s25studio.engine.imaging.ArgbImage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream

/** Conversions between Android bitmaps/JPEG bytes and the engine's [ArgbImage]. */
object BitmapIO {

    fun toArgb(bmp: Bitmap): ArgbImage {
        val src = if (bmp.config == Bitmap.Config.ARGB_8888) bmp else bmp.copy(Bitmap.Config.ARGB_8888, false)
        val px = IntArray(src.width * src.height)
        src.getPixels(px, 0, src.width, 0, 0, src.width, src.height)
        return ArgbImage(src.width, src.height, px)
    }

    fun toBitmap(img: ArgbImage): Bitmap = Bitmap.createBitmap(img.pixels, img.width, img.height, Bitmap.Config.ARGB_8888)

    fun encodeJpeg(bmp: Bitmap, quality: Int): ByteArray =
        ByteArrayOutputStream(bmp.width * bmp.height / 3).also { bmp.compress(Bitmap.CompressFormat.JPEG, quality.coerceIn(1, 100), it) }.toByteArray()

    fun encodePng(bmp: Bitmap): ByteArray = ByteArrayOutputStream().also { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()

    /** EXIF orientation of encoded bytes, in degrees. */
    fun exifRotation(bytes: ByteArray): Int = runCatching {
        ExifInterface(ByteArrayInputStream(bytes)).rotationDegrees
    }.getOrDefault(0)

    /** Decode JPEG bytes upright (EXIF rotation applied), optionally downsampled so the long edge <= maxDim. */
    fun decodeUpright(bytes: ByteArray, maxDim: Int = Int.MAX_VALUE): Bitmap {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
        val sample = sampleSize(opts.outWidth, opts.outHeight, maxDim)
        val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply {
            inSampleSize = sample; inPreferredConfig = Bitmap.Config.ARGB_8888; inMutable = false
        }) ?: error("Could not decode image")
        return rotate(bmp, exifRotation(bytes))
    }

    fun decodeUprightFromUri(context: Context, uri: Uri, maxDim: Int = Int.MAX_VALUE): Bitmap {
        val bytes = readAll(context, uri)
        return decodeUpright(bytes, maxDim)
    }

    fun decodeUprightFromFile(path: String, maxDim: Int = Int.MAX_VALUE): Bitmap = decodeUpright(File(path).readBytes(), maxDim)

    fun readAll(context: Context, uri: Uri): ByteArray =
        context.contentResolver.openInputStream(uri)?.use(InputStream::readBytes) ?: error("Cannot open $uri")

    fun rotate(bmp: Bitmap, degrees: Int): Bitmap {
        if (degrees % 360 == 0) return bmp
        val m = Matrix().apply { postRotate(degrees.toFloat()) }
        val out = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
        if (out !== bmp) bmp.recycle()
        return out
    }

    /** Left and right swapped, as in the selfie preview. */
    fun mirror(bmp: Bitmap): Bitmap = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, Matrix().apply { postScale(-1f, 1f) }, true)

    fun sampleSize(w: Int, h: Int, maxDim: Int): Int {
        var s = 1
        while (maxOf(w, h) / (s * 2) >= maxDim) s *= 2
        return s
    }

    /** Scale (not crop) so the long edge equals [longEdge]. */
    fun scaleToLongEdge(bmp: Bitmap, longEdge: Int): Bitmap {
        val l = maxOf(bmp.width, bmp.height)
        if (l <= longEdge) return bmp
        val s = longEdge.toFloat() / l
        return Bitmap.createScaledBitmap(bmp, (bmp.width * s).toInt().coerceAtLeast(1), (bmp.height * s).toInt().coerceAtLeast(1), true)
    }

    /** How a photo was made, as one plain line for its EXIF comment. */
    fun record(details: String): String = "S25 Camera Studio | " + details.replace("\n", " | ").replace(" · ", ", ").replace("×", "x")

    /** True when the JPEG carries a gain map (Ultra HDR), whose position a rewritten header would break. */
    fun hasGainMap(jpeg: ByteArray): Boolean = String(jpeg, 0, minOf(jpeg.size, 200_000), Charsets.ISO_8859_1).contains("hdrgm")

    /**
     * Copy photographic EXIF from the source JPEG to the processed JPEG, set orientation to normal
     * (pixels are already upright) and optionally strip GPS.
     */
    /** [inPlace]: [dstFile] holds the camera's own file, still unrotated, so its orientation tag is kept. */
    fun copyExif(srcBytes: ByteArray, dstFile: File, stripLocation: Boolean, software: String, extraComment: String? = null, inPlace: Boolean = false) {
        val src = runCatching { ExifInterface(ByteArrayInputStream(srcBytes)) }.getOrNull() ?: return
        val dst = ExifInterface(dstFile.absolutePath)
        val tags = listOf(
            ExifInterface.TAG_DATETIME, ExifInterface.TAG_DATETIME_ORIGINAL, ExifInterface.TAG_DATETIME_DIGITIZED,
            ExifInterface.TAG_OFFSET_TIME, ExifInterface.TAG_OFFSET_TIME_ORIGINAL, ExifInterface.TAG_SUBSEC_TIME_ORIGINAL,
            ExifInterface.TAG_MAKE, ExifInterface.TAG_MODEL, ExifInterface.TAG_F_NUMBER, ExifInterface.TAG_EXPOSURE_TIME,
            ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY, ExifInterface.TAG_FOCAL_LENGTH, ExifInterface.TAG_FOCAL_LENGTH_IN_35MM_FILM,
            ExifInterface.TAG_EXPOSURE_BIAS_VALUE, ExifInterface.TAG_WHITE_BALANCE, ExifInterface.TAG_FLASH,
            ExifInterface.TAG_METERING_MODE, ExifInterface.TAG_EXPOSURE_PROGRAM, ExifInterface.TAG_APERTURE_VALUE,
            ExifInterface.TAG_SHUTTER_SPEED_VALUE, ExifInterface.TAG_LENS_MAKE, ExifInterface.TAG_LENS_MODEL,
            ExifInterface.TAG_DIGITAL_ZOOM_RATIO, ExifInterface.TAG_COLOR_SPACE,
        )
        val gps = listOf(
            ExifInterface.TAG_GPS_LATITUDE, ExifInterface.TAG_GPS_LATITUDE_REF, ExifInterface.TAG_GPS_LONGITUDE,
            ExifInterface.TAG_GPS_LONGITUDE_REF, ExifInterface.TAG_GPS_ALTITUDE, ExifInterface.TAG_GPS_ALTITUDE_REF,
            ExifInterface.TAG_GPS_TIMESTAMP, ExifInterface.TAG_GPS_DATESTAMP,
        )
        for (t in tags + if (stripLocation) emptyList() else gps) src.getAttribute(t)?.let { dst.setAttribute(t, it) }
        if (stripLocation) for (t in gps) dst.setAttribute(t, null)
        if (!inPlace) dst.setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL.toString())
        dst.setAttribute(ExifInterface.TAG_SOFTWARE, software)
        extraComment?.let { dst.setAttribute(ExifInterface.TAG_USER_COMMENT, it) }
        dst.saveAttributes()
    }
}
