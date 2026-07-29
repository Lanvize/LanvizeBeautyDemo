package com.lanvize.beauty.render

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageFormat
import android.graphics.Rect
import android.graphics.YuvImage
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException

/**
 * Convert I420 (YUV420P) to image and save to gallery.
 */
object YuvToImageUtils {

    private fun i420ToNv21(i420Data: ByteArray, width: Int, height: Int): ByteArray {
        val frameSize = width * height
        val nv21 = ByteArray(frameSize * 3 / 2)

        System.arraycopy(i420Data, 0, nv21, 0, frameSize)

        val uStart = frameSize
        val vStart = frameSize + frameSize / 4
        val uvStart = frameSize
        var i = 0
        while (i < frameSize / 4) {
            nv21[uvStart + 2 * i] = i420Data[vStart + i] // V
            nv21[uvStart + 2 * i + 1] = i420Data[uStart + i] // U
            i++
        }
        return nv21
    }

    fun i420ToBitmap(i420Data: ByteArray, width: Int, height: Int): Bitmap? {
        val expectedLength = width * height * 3 / 2
        require(i420Data.size == expectedLength) {
            "I420 data length mismatch: expected $expectedLength, actual ${i420Data.size}"
        }

        return try {
            val nv21Data = i420ToNv21(i420Data, width, height)

            val yuvImage = YuvImage(nv21Data, ImageFormat.NV21, width, height, null)
            val outputStream = java.io.ByteArrayOutputStream()
            val compressSuccess = yuvImage.compressToJpeg(
                Rect(0, 0, width, height),
                100,
                outputStream
            )

            if (compressSuccess) {
                BitmapFactory.decodeByteArray(
                    outputStream.toByteArray(),
                    0,
                    outputStream.size()
                )
            } else {
                null
            }
        } catch (e: Exception) {
            e.printStackTrace()
            null
        }
    }

    suspend fun saveBitmapToGallery(
        context: Context,
        bitmap: Bitmap,
        fileName: String = "Beauty_${System.currentTimeMillis()}"
    ): Boolean = withContext(Dispatchers.IO) {
        val contentValues = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            put(MediaStore.Images.Media.SIZE, bitmap.byteCount)

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(
                    MediaStore.Images.Media.RELATIVE_PATH,
                    "${Environment.DIRECTORY_PICTURES}/LanvizeBeauty"
                )
                put(MediaStore.Images.Media.IS_PENDING, 1)
            } else {
                val saveDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES)
                    .resolve("LanvizeBeauty") ?: return@apply
                if (!saveDir.exists()) saveDir.mkdirs()
                val file = saveDir.resolve("$fileName.jpg")
                @Suppress("DEPRECATION")
                put(MediaStore.Images.Media.DATA, file.absolutePath)
            }
        }

        val contentResolver = context.contentResolver
        var uri: Uri? = null

        return@withContext try {
            uri = contentResolver.insert(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                contentValues
            ) ?: throw IOException("MediaStore insert failed")

            // close()/flush() must run inside try. Disk full often fails at flush/close after buffering;
            // finally would skip error handling and return success. use {} lets catch see close failures.
            contentResolver.openOutputStream(uri).use { stream ->
                val out = stream ?: throw IOException("Failed to open output stream")
                if (!bitmap.compress(Bitmap.CompressFormat.JPEG, 100, out)) {
                    throw IOException("Bitmap compress failed")
                }
                out.flush()
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                contentValues.clear()
                contentValues.put(MediaStore.Images.Media.IS_PENDING, 0)
                contentResolver.update(uri, contentValues, null, null)
            }

            MediaScannerConnection.scanFile(
                context,
                arrayOf(uri.path),
                arrayOf("image/jpeg")
            ) { _, _ -> }

            true
        } catch (e: Exception) {
            e.printStackTrace()
            // Write failed: remove incomplete MediaStore entry so gallery has no corrupt image
            uri?.let { runCatching { contentResolver.delete(it, null, null) } }
            false
        }
    }
}
