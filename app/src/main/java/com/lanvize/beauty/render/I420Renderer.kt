package com.lanvize.beauty.render

import android.opengl.GLES20
import android.opengl.GLSurfaceView
import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10

/**
 * I420 (YUV420P) GL renderer.
 *
 * @param fullScreenCrop Whether center-crop fill is allowed (camera preview default; still gated by
 *   [BeautyRenderer.isCameraFullScreen]); video editor preview passes false for aspect-fit without crop.
 */
class I420Renderer(private val fullScreenCrop: Boolean = true) : GLSurfaceView.Renderer {
    private var program: Int = 0
    private var positionHandle: Int = 0
    private var textureCoordHandle: Int = 0
    private var yTextureHandle: Int = 0
    private var uTextureHandle: Int = 0
    private var vTextureHandle: Int = 0
    private var yTexture: Int = 0
    private var uTexture: Int = 0
    private var vTexture: Int = 0

    private var width: Int = 0
    private var height: Int = 0
    private val mLock = Any()
    private var isFrontCamera = true
    private var mirrorHorizontally = false

    // GLSurfaceView pixel size (from onSurfaceChanged) for center-crop aspect math
    private var viewWidth: Int = 0
    private var viewHeight: Int = 0

    // Last center-crop texture coord inputs; avoids rebuilding ByteBuffer every frame
    private var cropFrameWidth: Int = 0
    private var cropFrameHeight: Int = 0
    private var cropViewWidth: Int = 0
    private var cropViewHeight: Int = 0

    // Last aspect-fit vertex inputs (fullScreenCrop=false only); avoids per-frame ByteBuffer rebuild
    private var fitFrameWidth: Int = 0
    private var fitFrameHeight: Int = 0
    private var fitViewWidth: Int = 0
    private var fitViewHeight: Int = 0

    // Direct ByteBuffer cache for Y/U/V planes;
    // avoids HeapByteBuffer + GetPrimitiveArrayCritical CheckJNI abort under GC pressure
    private var yBuffer: ByteBuffer? = null
    private var uBuffer: ByteBuffer? = null
    private var vBuffer: ByteBuffer? = null

    private val vertices = floatArrayOf(
        -1.0f, -1.0f,
        1.0f, -1.0f,
        -1.0f, 1.0f,
        1.0f, 1.0f,
    )

    private val textureCoords = floatArrayOf(
        0.0f, 1.0f,
        1.0f, 1.0f,
        0.0f, 0.0f,
        1.0f, 0.0f,
    )

    private val mirrorTextureCoords = floatArrayOf(
        1.0f, 1.0f,
        0.0f, 1.0f,
        1.0f, 0.0f,
        0.0f, 0.0f,
    )

    private val vertexBuffer = ByteBuffer.allocateDirect(vertices.size * 4).apply {
        order(ByteOrder.nativeOrder())
        asFloatBuffer().put(vertices).position(0)
    }

    // Fit mode (fullScreenCrop=false) vertex buffer: scale quad by frame/view aspect;
    // letterbox when mismatch instead of stretch. Full quad by default; updateFitVertices recomputes on demand.
    private val fitVertexBuffer = ByteBuffer.allocateDirect(vertices.size * 4).apply {
        order(ByteOrder.nativeOrder())
        asFloatBuffer().put(vertices).position(0)
    }

    private val textureCoordBuffer = ByteBuffer.allocateDirect(textureCoords.size * 4).apply {
        order(ByteOrder.nativeOrder())
        asFloatBuffer().put(textureCoords).position(0)
    }

    private val mirrorTextureCoordBuffer = ByteBuffer.allocateDirect(mirrorTextureCoords.size * 4).apply {
        order(ByteOrder.nativeOrder())
        asFloatBuffer().put(mirrorTextureCoords).position(0)
    }

    companion object {
        private const val VERTEX_SHADER_CODE = """
            attribute vec4 aPosition;
            attribute vec2 aTextureCoord;
            varying vec2 vTextureCoord;
            void main() {
                gl_Position = aPosition;
                vTextureCoord = aTextureCoord;
            }
        """

        private const val FRAGMENT_SHADER_CODE = """
            precision mediump float;
            varying vec2 vTextureCoord;
            uniform sampler2D yTexture;
            uniform sampler2D uTexture;
            uniform sampler2D vTexture;
            void main() {
                float y = texture2D(yTexture, vTextureCoord).r;
                float u = texture2D(uTexture, vTextureCoord).r - 0.5;
                float v = texture2D(vTexture, vTextureCoord).r - 0.5;

                float r = y + 1.402 * v;
                float g = y - 0.344 * u - 0.714 * v;
                float b = y + 1.772 * u;

                gl_FragColor = vec4(r, g, b, 1.0);
            }
        """
    }

    fun updateCamera(isFrontCamera: Boolean) {
        this.isFrontCamera = isFrontCamera
    }

    /**
     * Recompute center-crop texture sampling from frame and view size
     * so the image fills GLSurfaceView without distortion.
     * Rebuilds ByteBuffer only when inputs change.
     */
    private fun updateCropCoordinates(frameW: Int, frameH: Int) {
        val viewW = viewWidth
        val viewH = viewHeight
        if (frameW <= 0 || frameH <= 0 || viewW <= 0 || viewH <= 0) return
        if (frameW == cropFrameWidth && frameH == cropFrameHeight &&
            viewW == cropViewWidth && viewH == cropViewHeight
        ) {
            return
        }
        cropFrameWidth = frameW
        cropFrameHeight = frameH
        cropViewWidth = viewW
        cropViewHeight = viewH

        val frameAspect = frameW.toFloat() / frameH
        val viewAspect = viewW.toFloat() / viewH

        // Default: sample full texture (u: 0~1, v: 0~1).
        // Non-fullscreen keeps full sample (legacy stretch-to-viewport when view matches frame aspect).
        var uLeft = 0f
        var uRight = 1f
        var vTop = 0f
        var vBottom = 1f

        if (fullScreenCrop && BeautyRenderer.isCameraFullScreen) {
            if (frameAspect > viewAspect) {
                // Frame wider than view → crop left/right
                val scale = viewAspect / frameAspect
                uLeft = (1f - scale) / 2f
                uRight = 1f - uLeft
            } else {
                // Frame taller than view → crop top/bottom
                val scale = frameAspect / viewAspect
                vTop = (1f - scale) / 2f
                vBottom = 1f - vTop
            }
        }

        // Vertex order: BL, BR, TL, TR (v=1 bottom, v=0 top)
        val coords = floatArrayOf(
            uLeft, vBottom,
            uRight, vBottom,
            uLeft, vTop,
            uRight, vTop,
        )
        val mirrorCoords = floatArrayOf(
            uRight, vBottom,
            uLeft, vBottom,
            uRight, vTop,
            uLeft, vTop,
        )

        textureCoordBuffer.clear()
        textureCoordBuffer.asFloatBuffer().put(coords).position(0)
        mirrorTextureCoordBuffer.clear()
        mirrorTextureCoordBuffer.asFloatBuffer().put(mirrorCoords).position(0)
    }

    /**
     * Fit mode: scale draw quad by frame/view aspect (aspect-fit):
     * letterbox top/bottom or left/right instead of stretch. Rebuilds ByteBuffer only when inputs change.
     *
     * Steady state: outer layer sizes GLSurfaceView to frame ratio (scale 1, no bars);
     * during rotation before layout resize, this keeps correct aspect for one frame.
     */
    private fun updateFitVertices(frameW: Int, frameH: Int) {
        val viewW = viewWidth
        val viewH = viewHeight
        if (frameW <= 0 || frameH <= 0 || viewW <= 0 || viewH <= 0) return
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
            // Frame wider than view → fit width, letterbox vertically
            sy = viewAspect / frameAspect
        } else {
            // Frame taller than view → fit height, letterbox horizontally
            sx = frameAspect / viewAspect
        }

        val scaled = floatArrayOf(
            -sx, -sy,
            sx, -sy,
            -sx, sy,
            sx, sy,
        )
        fitVertexBuffer.clear()
        fitVertexBuffer.asFloatBuffer().put(scaled).position(0)
    }

    fun setMirror(mirror: Boolean) {
        this.mirrorHorizontally = mirror
    }

    fun updateData(data: ByteArray, width: Int, height: Int) {
        if (width <= 0 || height <= 0) return

        val ySize = width * height
        val uvW = (width + 1) shr 1
        val uvH = (height + 1) shr 1
        val uvSize = uvW * uvH
        val needed = ySize + uvSize * 2
        if (data.size < needed) return

        synchronized(mLock) {
            val yBuf = yBuffer?.takeIf { it.capacity() >= ySize }
                ?: ByteBuffer.allocateDirect(ySize).order(ByteOrder.nativeOrder()).also { yBuffer = it }
            val uBuf = uBuffer?.takeIf { it.capacity() >= uvSize }
                ?: ByteBuffer.allocateDirect(uvSize).order(ByteOrder.nativeOrder()).also { uBuffer = it }
            val vBuf = vBuffer?.takeIf { it.capacity() >= uvSize }
                ?: ByteBuffer.allocateDirect(uvSize).order(ByteOrder.nativeOrder()).also { vBuffer = it }

            yBuf.clear()
            yBuf.put(data, 0, ySize)
            yBuf.position(0).limit(ySize)

            uBuf.clear()
            uBuf.put(data, ySize, uvSize)
            uBuf.position(0).limit(uvSize)

            vBuf.clear()
            vBuf.put(data, ySize + uvSize, uvSize)
            vBuf.position(0).limit(uvSize)

            this.width = width
            this.height = height
        }
    }

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        GLES20.glClearColor(0.0f, 0.0f, 0.0f, 1.0f)

        val vertexShader = loadShader(GLES20.GL_VERTEX_SHADER, VERTEX_SHADER_CODE)
        val fragmentShader = loadShader(GLES20.GL_FRAGMENT_SHADER, FRAGMENT_SHADER_CODE)
        if (vertexShader == 0 || fragmentShader == 0) {
            program = 0
            return
        }

        val p = GLES20.glCreateProgram()
        GLES20.glAttachShader(p, vertexShader)
        GLES20.glAttachShader(p, fragmentShader)
        GLES20.glLinkProgram(p)

        val linkStatus = IntArray(1)
        GLES20.glGetProgramiv(p, GLES20.GL_LINK_STATUS, linkStatus, 0)
        if (linkStatus[0] != GLES20.GL_TRUE) {
            GLES20.glDeleteProgram(p)
            program = 0
            return
        }
        program = p

        positionHandle = GLES20.glGetAttribLocation(program, "aPosition")
        textureCoordHandle = GLES20.glGetAttribLocation(program, "aTextureCoord")
        yTextureHandle = GLES20.glGetUniformLocation(program, "yTexture")
        uTextureHandle = GLES20.glGetUniformLocation(program, "uTexture")
        vTextureHandle = GLES20.glGetUniformLocation(program, "vTexture")

        yTexture = createTexture()
        uTexture = createTexture()
        vTexture = createTexture()
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        GLES20.glViewport(0, 0, width, height)
        viewWidth = width
        viewHeight = height
    }

    override fun onDrawFrame(gl: GL10?) {
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)

        if (program == 0) return
        GLES20.glUseProgram(program)

        synchronized(mLock) {
            val yBuf = yBuffer ?: return
            val uBuf = uBuffer ?: return
            val vBuf = vBuffer ?: return
            val w = width
            val h = height
            if (w <= 0 || h <= 0) return

            val uvW = (w + 1) shr 1
            val uvH = (h + 1) shr 1

            updateTexture(yTexture, yBuf, w, h)
            updateTexture(uTexture, uBuf, uvW, uvH)
            updateTexture(vTexture, vBuf, uvW, uvH)

            updateCropCoordinates(w, h)
            if (!fullScreenCrop) updateFitVertices(w, h)
        }

        // Fit: aspect-fit vertices (avoids stretch on rotation transition); full screen: full quad + texture crop
        val positionBuffer = if (fullScreenCrop) vertexBuffer else fitVertexBuffer
        GLES20.glVertexAttribPointer(
            positionHandle, 2, GLES20.GL_FLOAT, false, 0, positionBuffer
        )
        GLES20.glEnableVertexAttribArray(positionHandle)

        val coordBuffer = if (mirrorHorizontally) mirrorTextureCoordBuffer else textureCoordBuffer
        GLES20.glVertexAttribPointer(textureCoordHandle, 2, GLES20.GL_FLOAT, false, 0, coordBuffer)
        GLES20.glEnableVertexAttribArray(textureCoordHandle)

        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, yTexture)
        GLES20.glUniform1i(yTextureHandle, 0)

        GLES20.glActiveTexture(GLES20.GL_TEXTURE1)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, uTexture)
        GLES20.glUniform1i(uTextureHandle, 1)

        GLES20.glActiveTexture(GLES20.GL_TEXTURE2)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, vTexture)
        GLES20.glUniform1i(vTextureHandle, 2)

        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)

        GLES20.glDisableVertexAttribArray(positionHandle)
        GLES20.glDisableVertexAttribArray(textureCoordHandle)
    }

    private fun loadShader(type: Int, shaderCode: String): Int {
        val shader = GLES20.glCreateShader(type)
        if (shader == 0) return 0
        GLES20.glShaderSource(shader, shaderCode)
        GLES20.glCompileShader(shader)
        val compiled = IntArray(1)
        GLES20.glGetShaderiv(shader, GLES20.GL_COMPILE_STATUS, compiled, 0)
        if (compiled[0] == 0) {
            GLES20.glDeleteShader(shader)
            return 0
        }
        return shader
    }

    private fun createTexture(): Int {
        val textures = IntArray(1)
        GLES20.glGenTextures(1, textures, 0)
        val texture = textures[0]
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texture)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        return texture
    }

    private fun updateTexture(texture: Int, buffer: ByteBuffer, width: Int, height: Int) {
        if (texture == 0 || width <= 0 || height <= 0) return
        val length = width * height
        if (buffer.capacity() < length) return

        buffer.position(0)
        buffer.limit(length)

        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texture)
        GLES20.glPixelStorei(GLES20.GL_UNPACK_ALIGNMENT, 1)
        GLES20.glTexImage2D(
            GLES20.GL_TEXTURE_2D, 0, GLES20.GL_LUMINANCE, width, height, 0,
            GLES20.GL_LUMINANCE, GLES20.GL_UNSIGNED_BYTE, buffer
        )
    }
}
