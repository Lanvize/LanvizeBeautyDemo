package com.lanvize.beauty.render

import android.graphics.SurfaceTexture
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.opengl.GLSurfaceView
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.IntBuffer
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10

/**
 * GL draw path: camera OES → beauty RGB (or raw OES fallback).
 *
 * [onSurfaceReady] runs on the GL thread after SurfaceTexture is created (Camera2 preview target).
 * [onProcessFrame] must call [com.qv.beauty.api.BeautyService.processTexture] on the GL thread
 * with a current EGL context.
 */
class TextureRenderer(
    private val fullScreenCrop: Boolean = true,
    private val onSurfaceReady: (surfaceTexture: SurfaceTexture, width: Int, height: Int) -> Unit,
    private val onProcessFrame: (oesTextureId: Int, stMatrix4x4: FloatArray) -> ProcessResult?,
) : GLSurfaceView.Renderer {

    data class ProcessResult(
        val textureId: Int,
        val width: Int,
        val height: Int,
        val drawOes: Boolean = false,
        val oesMatrix4x4: FloatArray? = null,
        /** Preview quad rotation (0/90/180/270) for landscape sensor frames on a portrait view. */
        val displayRotation: Int = 0,
        val mirror: Boolean = false,
    )

    private var oesProgram = 0
    private var rgbProgram = 0
    private var oesTextureId = 0
    private var surfaceTexture: SurfaceTexture? = null
    private var bufferWidth = 0
    private var bufferHeight = 0
    private var viewWidth = 0
    private var viewHeight = 0
    private var drawWidth = 0
    private var drawHeight = 0

    private val stMatrix4x4 = FloatArray(16)
    private val vertices = floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f)
    private val displayVertexBuffer = directFloats(vertices)
    private val cropTexCoordBuffer = directFloats(floatArrayOf(0f, 1f, 1f, 1f, 0f, 0f, 1f, 0f))
    private val fillTexCoordBuffer = directFloats(floatArrayOf(0f, 1f, 1f, 1f, 0f, 0f, 1f, 0f))
    private val fillVertexBuffer = directFloats(vertices)

    // Aspect-fit vertex cache (fullScreenCrop=false): letterbox instead of stretch.
    private var fitFrameWidth = 0
    private var fitFrameHeight = 0
    private var fitViewWidth = 0
    private var fitViewHeight = 0

    @Volatile
    var pendingCapture: ((android.graphics.Bitmap) -> Unit)? = null

    /** When false, onDrawFrame does not call updateTexImage (export owns the latch). */
    @Volatile
    var latchTexImageOnDraw: Boolean = true

    fun setBufferSize(width: Int, height: Int) {
        bufferWidth = width
        bufferHeight = height
        surfaceTexture?.setDefaultBufferSize(width, height)
    }

    fun oesTextureId(): Int = oesTextureId

    /**
     * GL thread: latch the latest OES frame and write ST matrix into [outMatrix4x4].
     */
    fun updateTexImage(outMatrix4x4: FloatArray) {
        val st = surfaceTexture ?: return
        st.updateTexImage()
        st.getTransformMatrix(outMatrix4x4)
    }

    /**
     * Draw RGB texture filling the current viewport (no aspect-fit). Used by Surface encode.
     */
    fun drawRgbFill(textureId: Int) {
        if (rgbProgram == 0 || textureId == 0) return
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
        GLES20.glUseProgram(rgbProgram)
        bindQuad(rgbProgram, fillVertexBuffer, fillTexCoordBuffer)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textureId)
        GLES20.glUniform1i(GLES20.glGetUniformLocation(rgbProgram, "uTexture"), 0)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
        unbindQuad(rgbProgram)
    }

    /**
     * Draw OES texture filling the current viewport with [texMatrix]. Used by Surface encode fallback.
     */
    fun drawOesFill(textureId: Int, texMatrix: FloatArray) {
        if (oesProgram == 0 || textureId == 0) return
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
        GLES20.glUseProgram(oesProgram)
        val matrixHandle = GLES20.glGetUniformLocation(oesProgram, "uTexMatrix")
        GLES20.glUniformMatrix4fv(matrixHandle, 1, false, texMatrix, 0)
        bindQuad(oesProgram, fillVertexBuffer, fillTexCoordBuffer)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, textureId)
        GLES20.glUniform1i(GLES20.glGetUniformLocation(oesProgram, "uTexture"), 0)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, 0)
        unbindQuad(oesProgram)
    }

    fun releaseGl() {
        surfaceTexture?.release()
        surfaceTexture = null
        if (oesTextureId != 0) {
            GLES20.glDeleteTextures(1, intArrayOf(oesTextureId), 0)
            oesTextureId = 0
        }
        if (oesProgram != 0) {
            GLES20.glDeleteProgram(oesProgram)
            oesProgram = 0
        }
        if (rgbProgram != 0) {
            GLES20.glDeleteProgram(rgbProgram)
            rgbProgram = 0
        }
    }

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        GLES20.glClearColor(0f, 0f, 0f, 1f)
        oesProgram = linkProgram(OES_VERTEX, OES_FRAGMENT)
        rgbProgram = linkProgram(RGB_VERTEX, RGB_FRAGMENT)
        oesTextureId = createOesTexture()
        val st = SurfaceTexture(oesTextureId)
        if (bufferWidth > 0 && bufferHeight > 0) {
            st.setDefaultBufferSize(bufferWidth, bufferHeight)
        }
        surfaceTexture = st
        onSurfaceReady(st, bufferWidth, bufferHeight)
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        GLES20.glViewport(0, 0, width, height)
        viewWidth = width
        viewHeight = height
    }

    override fun onDrawFrame(gl: GL10?) {
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
        val st = surfaceTexture ?: return
        if (oesTextureId == 0) return
        if (!latchTexImageOnDraw) return
        st.updateTexImage()
        st.getTransformMatrix(stMatrix4x4)

        val processed = onProcessFrame(oesTextureId, stMatrix4x4)
        // processTexture sets the viewport to the output texture size (often 1280x720); restore preview.
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
        if (viewWidth > 0 && viewHeight > 0) {
            GLES20.glViewport(0, 0, viewWidth, viewHeight)
        }
        if (processed != null && processed.drawOes) {
            drawWidth = processed.width
            drawHeight = processed.height
            applyDisplayVertices(processed.width, processed.height)
            drawOes(
                processed.textureId,
                processed.oesMatrix4x4 ?: stMatrix4x4,
                processed.displayRotation,
                processed.mirror,
                processed.width,
                processed.height,
            )
        } else if (processed != null && processed.textureId != 0) {
            drawWidth = processed.width
            drawHeight = processed.height
            applyDisplayVertices(processed.width, processed.height)
            drawRgb(
                processed.textureId,
                processed.width,
                processed.height,
                processed.displayRotation,
                processed.mirror,
            )
        } else {
            drawWidth = if (bufferWidth > 0) bufferWidth else viewWidth
            drawHeight = if (bufferHeight > 0) bufferHeight else viewHeight
            applyDisplayVertices(drawWidth, drawHeight)
            drawOes(oesTextureId, stMatrix4x4, 0, false, drawWidth, drawHeight)
        }
        pendingCapture?.let { callback ->
            pendingCapture = null
            readFramebuffer()?.let(callback)
        }
    }

    private fun drawRgb(
        textureId: Int,
        frameW: Int,
        frameH: Int,
        displayRotation: Int,
        mirror: Boolean,
    ) {
        if (rgbProgram == 0) return
        // Orientation is applied on UVs; fit mode already scaled the quad, crop mode fills then crops UVs.
        updateOrientedTexCoords(frameW, frameH, displayRotation, mirror, oesStyleV = false)
        GLES20.glUseProgram(rgbProgram)
        bindQuad(rgbProgram, displayVertexBuffer, cropTexCoordBuffer)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textureId)
        GLES20.glUniform1i(GLES20.glGetUniformLocation(rgbProgram, "uTexture"), 0)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
        unbindQuad(rgbProgram)
    }

    private fun drawOes(
        textureId: Int,
        texMatrix: FloatArray,
        displayRotation: Int,
        mirror: Boolean,
        frameW: Int,
        frameH: Int,
    ) {
        if (oesProgram == 0) return
        updateOrientedTexCoords(frameW, frameH, displayRotation, mirror, oesStyleV = true)
        GLES20.glUseProgram(oesProgram)
        val matrixHandle = GLES20.glGetUniformLocation(oesProgram, "uTexMatrix")
        GLES20.glUniformMatrix4fv(matrixHandle, 1, false, texMatrix, 0)
        bindQuad(oesProgram, displayVertexBuffer, cropTexCoordBuffer)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, textureId)
        GLES20.glUniform1i(GLES20.glGetUniformLocation(oesProgram, "uTexture"), 0)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, 0)
        unbindQuad(oesProgram)
    }

    private fun applyDisplayVertices(frameW: Int, frameH: Int) {
        if (fullScreenCrop) {
            displayVertexBuffer.clear()
            displayVertexBuffer.asFloatBuffer().put(vertices).position(0)
            return
        }
        updateFitVertices(frameW, frameH)
    }

    private fun updateFitVertices(frameW: Int, frameH: Int) {
        val viewW = viewWidth
        val viewH = viewHeight
        if (frameW <= 0 || frameH <= 0 || viewW <= 0 || viewH <= 0) {
            displayVertexBuffer.clear()
            displayVertexBuffer.asFloatBuffer().put(vertices).position(0)
            return
        }
        if (frameW == fitFrameWidth && frameH == fitFrameHeight &&
            viewW == fitViewWidth && viewH == fitViewHeight
        ) {
            return
        }
        fitFrameWidth = frameW
        fitFrameHeight = frameH
        fitViewWidth = viewW
        fitViewHeight = viewH
        val frameAspect = frameW.toFloat() / frameH
        val viewAspect = viewW.toFloat() / viewH
        var sx = 1f
        var sy = 1f
        if (frameAspect > viewAspect) {
            sy = viewAspect / frameAspect
        } else {
            sx = frameAspect / viewAspect
        }
        val scaled = floatArrayOf(-sx, -sy, sx, -sy, -sx, sy, sx, sy)
        displayVertexBuffer.clear()
        displayVertexBuffer.asFloatBuffer().put(scaled).position(0)
    }

    /**
     * Center-crop + UV rotation. 90/270 crop uses the swapped portrait aspect.
     */
    private fun updateOrientedTexCoords(
        frameW: Int,
        frameH: Int,
        displayRotation: Int,
        mirror: Boolean,
        oesStyleV: Boolean,
    ) {
        val viewW = viewWidth
        val viewH = viewHeight
        if (frameW <= 0 || frameH <= 0 || viewW <= 0 || viewH <= 0) return

        var uLeft = 0f
        var uRight = 1f
        var v0 = 0f
        var v1 = 1f
        val rot = ((displayRotation % 360) + 360) % 360
        if (fullScreenCrop && BeautyRenderer.isCameraFullScreen) {
            val viewAspect = viewW.toFloat() / viewH
            val contentAspect = if (rot % 180 != 0) {
                frameH.toFloat() / frameW
            } else {
                frameW.toFloat() / frameH
            }
            if (contentAspect > viewAspect) {
                val scale = viewAspect / contentAspect
                val inset = (1f - scale) / 2f
                if (rot % 180 != 0) {
                    v0 = inset
                    v1 = 1f - inset
                } else {
                    uLeft = inset
                    uRight = 1f - inset
                }
            } else {
                val scale = contentAspect / viewAspect
                val inset = (1f - scale) / 2f
                if (rot % 180 != 0) {
                    uLeft = inset
                    uRight = 1f - inset
                } else {
                    v0 = inset
                    v1 = 1f - inset
                }
            }
        }
        // RGB: v=1 at bottom; OES: v=0 at bottom (then multiplied by ST).
        val vBottom = if (oesStyleV) v0 else v1
        val vTop = if (oesStyleV) v1 else v0
        fun mapU(u: Float) = uLeft + (uRight - uLeft) * u
        fun mapV(v: Float) = vTop + (vBottom - vTop) * v
        val unit: FloatArray = when (rot) {
            90 -> floatArrayOf(
                0f, 0f, 0f, 1f, 1f, 0f, 1f, 1f,
            )
            180 -> floatArrayOf(
                1f, 0f, 0f, 0f, 1f, 1f, 0f, 1f,
            )
            270 -> floatArrayOf(
                1f, 1f, 1f, 0f, 0f, 1f, 0f, 0f,
            )
            else -> floatArrayOf(
                0f, 1f, 1f, 1f, 0f, 0f, 1f, 0f,
            )
        }
        var blU = mapU(unit[0]); var blV = mapV(unit[1])
        var brU = mapU(unit[2]); var brV = mapV(unit[3])
        var tlU = mapU(unit[4]); var tlV = mapV(unit[5])
        var trU = mapU(unit[6]); var trV = mapV(unit[7])
        if (mirror) {
            val s = blU; blU = brU; brU = s
            val t = tlU; tlU = trU; trU = t
        }
        val coords = floatArrayOf(blU, blV, brU, brV, tlU, tlV, trU, trV)
        cropTexCoordBuffer.clear()
        cropTexCoordBuffer.asFloatBuffer().put(coords).position(0)
    }

    private fun bindQuad(program: Int, positions: ByteBuffer, coords: ByteBuffer) {
        val pos = GLES20.glGetAttribLocation(program, "aPosition")
        val tex = GLES20.glGetAttribLocation(program, "aTextureCoord")
        GLES20.glVertexAttribPointer(pos, 2, GLES20.GL_FLOAT, false, 0, positions)
        GLES20.glEnableVertexAttribArray(pos)
        GLES20.glVertexAttribPointer(tex, 2, GLES20.GL_FLOAT, false, 0, coords)
        GLES20.glEnableVertexAttribArray(tex)
    }

    private fun unbindQuad(program: Int) {
        GLES20.glDisableVertexAttribArray(GLES20.glGetAttribLocation(program, "aPosition"))
        GLES20.glDisableVertexAttribArray(GLES20.glGetAttribLocation(program, "aTextureCoord"))
    }

    private fun readFramebuffer(): android.graphics.Bitmap? {
        val w = viewWidth
        val h = viewHeight
        if (w <= 0 || h <= 0) return null
        val pixels = IntArray(w * h)
        val buffer = IntBuffer.wrap(pixels)
        GLES20.glReadPixels(0, 0, w, h, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, buffer)
        val bitmap = android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888)
        val argb = IntArray(w * h)
        for (y in 0 until h) {
            for (x in 0 until w) {
                val src = pixels[(h - 1 - y) * w + x]
                val r = src and 0xff
                val g = src shr 8 and 0xff
                val b = src shr 16 and 0xff
                val a = src shr 24 and 0xff
                argb[y * w + x] = (a shl 24) or (r shl 16) or (g shl 8) or b
            }
        }
        bitmap.setPixels(argb, 0, w, 0, 0, w, h)
        return bitmap
    }

    private fun createOesTexture(): Int {
        val textures = IntArray(1)
        GLES20.glGenTextures(1, textures, 0)
        val id = textures[0]
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, id)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, 0)
        return id
    }

    private fun linkProgram(vertex: String, fragment: String): Int {
        val vs = loadShader(GLES20.GL_VERTEX_SHADER, vertex)
        val fs = loadShader(GLES20.GL_FRAGMENT_SHADER, fragment)
        if (vs == 0 || fs == 0) return 0
        val program = GLES20.glCreateProgram()
        GLES20.glAttachShader(program, vs)
        GLES20.glAttachShader(program, fs)
        GLES20.glLinkProgram(program)
        val status = IntArray(1)
        GLES20.glGetProgramiv(program, GLES20.GL_LINK_STATUS, status, 0)
        if (status[0] != GLES20.GL_TRUE) {
            GLES20.glDeleteProgram(program)
            return 0
        }
        return program
    }

    private fun loadShader(type: Int, source: String): Int {
        val shader = GLES20.glCreateShader(type)
        if (shader == 0) return 0
        GLES20.glShaderSource(shader, source)
        GLES20.glCompileShader(shader)
        val compiled = IntArray(1)
        GLES20.glGetShaderiv(shader, GLES20.GL_COMPILE_STATUS, compiled, 0)
        if (compiled[0] == 0) {
            GLES20.glDeleteShader(shader)
            return 0
        }
        return shader
    }

    private fun directFloats(values: FloatArray): ByteBuffer {
        return ByteBuffer.allocateDirect(values.size * 4).apply {
            order(ByteOrder.nativeOrder())
            asFloatBuffer().put(values).position(0)
        }
    }

    companion object {
        private const val RGB_VERTEX = """
            attribute vec4 aPosition;
            attribute vec2 aTextureCoord;
            varying vec2 vTextureCoord;
            void main() {
                gl_Position = aPosition;
                vTextureCoord = aTextureCoord;
            }
        """

        private const val RGB_FRAGMENT = """
            precision mediump float;
            varying vec2 vTextureCoord;
            uniform sampler2D uTexture;
            void main() {
                gl_FragColor = texture2D(uTexture, vTextureCoord);
            }
        """

        private const val OES_VERTEX = """
            uniform mat4 uTexMatrix;
            attribute vec4 aPosition;
            attribute vec2 aTextureCoord;
            varying vec2 vTextureCoord;
            void main() {
                gl_Position = aPosition;
                vTextureCoord = (uTexMatrix * vec4(aTextureCoord, 0.0, 1.0)).xy;
            }
        """

        private const val OES_FRAGMENT = """
            #extension GL_OES_EGL_image_external : require
            precision mediump float;
            varying vec2 vTextureCoord;
            uniform samplerExternalOES uTexture;
            void main() {
                gl_FragColor = texture2D(uTexture, vTextureCoord);
            }
        """
    }
}
