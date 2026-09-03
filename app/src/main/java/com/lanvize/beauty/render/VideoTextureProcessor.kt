package com.lanvize.beauty.render

import android.graphics.Matrix
import com.lanvize.beauty.beauty.BeautyManager
import com.qv.core.api.TextureType

/**
 * Video editor texture beauty: OES from MediaCodec Surface → [com.qv.beauty.api.BeautyService.processTexture] → RGB.
 *
 * Rotation/mirror are baked into the sample matrix (same as camera/RTC); output size swaps on 90/270.
 */
class VideoTextureProcessor {
    @Volatile
    var frameWidth: Int = 0
    @Volatile
    var frameHeight: Int = 0
    @Volatile
    var rotation: Int = 0
    @Volatile
    var mirror: Boolean = false
    @Volatile
    var comparing: Boolean = false

    private val sampleMatrix = Matrix()
    private val oesMatrix = Matrix()
    private val oesDisplayMatrix4x4 = FloatArray(16)

    fun outputSize(): Pair<Int, Int> = videoOutputSize(frameWidth, frameHeight, rotation)

    fun processPreview(oesTextureId: Int, stMatrix4x4: FloatArray): TextureRenderer.ProcessResult? {
        if (frameWidth <= 0 || frameHeight <= 0 || oesTextureId == 0) return null
        val (outW, outH) = outputSize()
        if (comparing || !BeautyManager.getBeautyService().isBeautyEnable()) {
            return oesFallback(oesTextureId, stMatrix4x4, outW, outH)
        }
        val beauty = BeautyManager.getBeautyService().processTexture(
            TextureType.OES,
            oesTextureId,
            outW,
            outH,
            0,
            VideoTexMatrix.buildSampleMatrix(stMatrix4x4, rotation, mirror, sampleMatrix),
        )
        if (beauty == null) {
            return oesFallback(oesTextureId, stMatrix4x4, outW, outH)
        }
        return TextureRenderer.ProcessResult(
            textureId = beauty.textureId,
            width = beauty.width,
            height = beauty.height,
            displayRotation = 0,
            mirror = false,
        )
    }

    /**
     * Export one frame on the GL thread. Returns RGB result, or OES fallback (drawOes=true).
     */
    fun processExport(oesTextureId: Int, stMatrix4x4: FloatArray): TextureRenderer.ProcessResult? {
        val savedComparing = comparing
        comparing = false
        return try {
            processPreview(oesTextureId, stMatrix4x4)
        } finally {
            comparing = savedComparing
        }
    }

    private fun oesFallback(
        oesTextureId: Int,
        stMatrix4x4: FloatArray,
        outW: Int,
        outH: Int,
    ): TextureRenderer.ProcessResult {
        VideoTexMatrix.buildOesPreviewMatrix(stMatrix4x4, rotation, mirror, oesMatrix)
        VideoTexMatrix.toGlTexMatrix4x4(oesMatrix, oesDisplayMatrix4x4)
        return TextureRenderer.ProcessResult(
            textureId = oesTextureId,
            width = outW,
            height = outH,
            drawOes = true,
            oesMatrix4x4 = oesDisplayMatrix4x4,
            displayRotation = 0,
            mirror = false,
        )
    }
}
