package com.lanvize.beauty.ui.editor

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import android.util.Log
import androidx.exifinterface.media.ExifInterface
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Photo editor image loading and geometry helpers: decode with downscaling (long edge ≤ [MAX_SIZE]),
 * EXIF orientation correction, and rotate/flip.
 *
 * Pure Bitmap transforms for easy unit testing.
 */
object EditorImageLoader {

    private const val TAG = "EditorImageLoader"
    const val MAX_SIZE = 1920

    /**
     * Decodes [uri] to a Bitmap: downscales large images so the long edge ≤ [maxSize], then applies EXIF orientation. Returns null on failure.
     */
    suspend fun decode(context: Context, uri: Uri, maxSize: Int = MAX_SIZE): Bitmap? =
        withContext(Dispatchers.IO) {
            runCatching {
                val resolver = context.contentResolver

                // Note: with inJustDecodeBounds=true, decodeStream intentionally returns null;
                // do not null-check its return value (that would always fail), only check the opened stream.
                val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                val boundsStream = resolver.openInputStream(uri) ?: return@runCatching null
                boundsStream.use { BitmapFactory.decodeStream(it, null, boundsOpts) }

                val opts = BitmapFactory.Options().apply {
                    inSampleSize = computeInSampleSize(boundsOpts.outWidth, boundsOpts.outHeight, maxSize)
                }
                val bitmap = resolver.openInputStream(uri)?.use {
                    BitmapFactory.decodeStream(it, null, opts)
                } ?: return@runCatching null

                val orientation = resolver.openInputStream(uri)?.use {
                    ExifInterface(it).getAttributeInt(
                        ExifInterface.TAG_ORIENTATION,
                        ExifInterface.ORIENTATION_NORMAL,
                    )
                } ?: ExifInterface.ORIENTATION_NORMAL

                applyExifOrientation(bitmap, orientation)
            }.onFailure { Log.w(TAG, "decode failed for $uri", it) }.getOrNull()
        }

    /** Computes a power-of-2 sample size so the long edge after sampling ≤ [maxSize]. */
    fun computeInSampleSize(width: Int, height: Int, maxSize: Int): Int {
        if (width <= 0 || height <= 0) return 1
        var sample = 1
        while (width / sample > maxSize || height / sample > maxSize) {
            sample *= 2
        }
        return sample
    }

    /** Applies EXIF orientation via Matrix rotate/mirror; returns the original bitmap if no transform is needed or on failure. */
    fun applyExifOrientation(bitmap: Bitmap, orientation: Int): Bitmap {
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
            else -> return bitmap
        }
        return runCatching {
            Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
        }.getOrDefault(bitmap)
    }

    /** Rotates clockwise by [degrees] degrees. */
    fun rotate(bitmap: Bitmap, degrees: Float): Bitmap {
        if (degrees % 360f == 0f) return bitmap
        val matrix = Matrix().apply { postRotate(degrees) }
        return runCatching {
            Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
        }.getOrDefault(bitmap)
    }

    /** Flips horizontally (mirror). */
    fun flipHorizontal(bitmap: Bitmap): Bitmap {
        val matrix = Matrix().apply { postScale(-1f, 1f) }
        return runCatching {
            Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
        }.getOrDefault(bitmap)
    }
}
