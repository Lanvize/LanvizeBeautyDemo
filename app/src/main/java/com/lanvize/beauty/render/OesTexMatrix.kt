package com.lanvize.beauty.render

import android.graphics.Matrix

/**
 * OES sample-matrix helpers shared with the texture beauty camera.
 *
 * Bake order: SurfaceTexture matrix → camera rotation / front-camera mirror → verticalFlip.
 * [com.qv.beauty.api.BeautyService.processTexture] is called with rotation=0 and swapped
 * width/height when the frame is 90/270.
 */
object OesTexMatrix {
    private val cameraTransform = Matrix()
    private val combinedWork = Matrix()
    private val androidValues = FloatArray(9)
    private val verticalFlip = Matrix().apply { setScale(1f, -1f, 0.5f, 0.5f) }

    fun buildCameraTransform(
        rotation: Int,
        isHorizontalMirror: Boolean,
        isVerticalMirror: Boolean = false,
    ): Matrix {
        cameraTransform.reset()
        cameraTransform.preTranslate(0.5f, 0.5f)
        val degrees = ((rotation % 360) + 360) % 360
        if (degrees != 0) {
            cameraTransform.preRotate(degrees.toFloat())
        }
        cameraTransform.preScale(
            if (isHorizontalMirror) -1f else 1f,
            if (isVerticalMirror) -1f else 1f,
        )
        cameraTransform.preTranslate(-0.5f, -0.5f)
        return cameraTransform
    }

    /** SurfaceTexture 4x4 (column-major) → Android [Matrix]. */
    fun fromGlTexMatrix4x4(gl4x4: FloatArray): Matrix {
        val matrix = Matrix()
        if (gl4x4.size < 16) return matrix
        androidValues[0] = gl4x4[0]
        androidValues[1] = gl4x4[4]
        androidValues[2] = gl4x4[12]
        androidValues[3] = gl4x4[1]
        androidValues[4] = gl4x4[5]
        androidValues[5] = gl4x4[13]
        androidValues[6] = gl4x4[3]
        androidValues[7] = gl4x4[7]
        androidValues[8] = gl4x4[15]
        matrix.setValues(androidValues)
        return matrix
    }

    fun combineWithCamera(
        surfaceTransform: Matrix,
        rotation: Int,
        isHorizontalMirror: Boolean,
        isVerticalMirror: Boolean = false,
    ): Matrix {
        buildCameraTransform(rotation, isHorizontalMirror, isVerticalMirror)
        return Matrix(surfaceTransform).apply { preConcat(cameraTransform) }
    }

    fun withVerticalFlip(matrix: Matrix): Matrix {
        combinedWork.set(matrix)
        combinedWork.preConcat(verticalFlip)
        return combinedWork
    }

    /** Android [Matrix] → column-major 4x4 for the OES shader / processTexture. */
    fun toGlTexMatrix4x4(matrix: Matrix, out: FloatArray = FloatArray(16)): FloatArray {
        matrix.getValues(androidValues)
        val values = androidValues
        out[0] = values[0]
        out[1] = values[3]
        out[2] = 0f
        out[3] = values[6]
        out[4] = values[1]
        out[5] = values[4]
        out[6] = 0f
        out[7] = values[7]
        out[8] = 0f
        out[9] = 0f
        out[10] = 1f
        out[11] = 0f
        out[12] = values[2]
        out[13] = values[5]
        out[14] = 0f
        out[15] = values[8]
        return out
    }
}
