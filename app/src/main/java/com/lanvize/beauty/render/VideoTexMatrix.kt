package com.lanvize.beauty.render

import android.graphics.Matrix

/**
 * Encoded frame size after [rotation] (90/270 swap width/height). Pure; safe for JVM tests.
 */
fun videoOutputSize(width: Int, height: Int, rotation: Int): Pair<Int, Int> {
    val swap = ((rotation % 360) + 360) % 360 % 180 != 0
    return if (swap) height to width else width to height
}

/**
 * Video-file OES sampling: [android.graphics.SurfaceTexture] matrix + display rotation/mirror.
 *
 * Same convention as camera/RTC [OesTexMatrix]: bake orientation into the sample matrix,
 * pass swapped output size into [com.qv.beauty.api.BeautyService.processTexture] with rotation=0.
 */
object VideoTexMatrix {
    private val cameraTransform = Matrix()
    private val sampleWork = Matrix()
    private val oesWork = Matrix()
    private val verticalFlip = Matrix().apply { setScale(1f, -1f, 0.5f, 0.5f) }

    fun outputSize(width: Int, height: Int, rotation: Int): Pair<Int, Int> =
        videoOutputSize(width, height, rotation)

    /**
     * processTexture sample matrix: ST × rotate/mirror × verticalFlip.
     */
    fun buildSampleMatrix(
        stMatrix4x4: FloatArray,
        rotation: Int,
        mirror: Boolean,
        out: Matrix = sampleWork,
    ): Matrix {
        out.set(OesTexMatrix.fromGlTexMatrix4x4(stMatrix4x4))
        out.preConcat(buildRotateMirror(rotation, mirror))
        out.preConcat(verticalFlip)
        return out
    }

    /**
     * OES preview matrix (no verticalFlip — OES shader uses ST coords).
     */
    fun buildOesPreviewMatrix(
        stMatrix4x4: FloatArray,
        rotation: Int,
        mirror: Boolean,
        out: Matrix = oesWork,
    ): Matrix {
        out.set(OesTexMatrix.fromGlTexMatrix4x4(stMatrix4x4))
        out.preConcat(buildRotateMirror(rotation, mirror))
        return out
    }

    fun toGlTexMatrix4x4(matrix: Matrix, out: FloatArray = FloatArray(16)): FloatArray {
        return OesTexMatrix.toGlTexMatrix4x4(matrix, out)
    }

    private fun buildRotateMirror(rotation: Int, mirror: Boolean): Matrix {
        cameraTransform.reset()
        cameraTransform.preTranslate(0.5f, 0.5f)
        val degrees = ((rotation % 360) + 360) % 360
        if (degrees != 0) {
            cameraTransform.preRotate(degrees.toFloat())
        }
        if (mirror) {
            cameraTransform.preScale(-1f, 1f)
        }
        cameraTransform.preTranslate(-0.5f, -0.5f)
        return cameraTransform
    }
}
