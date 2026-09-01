package com.lanvize.beauty.render

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.opengl.GLSurfaceView
import android.util.Log
import android.widget.Toast
import com.lanvize.beauty.R
import com.lanvize.beauty.beauty.BeautyManager
import com.qv.core.api.TextureType
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch

/**
 * Camera2 SurfaceTexture → OES texture in/out → GL preview.
 *
 * Sibling of [BeautyRenderer] (I420 buffer). Shares [OesTexMatrix] and
 * [com.qv.beauty.api.BeautyService.processTexture].
 */
@SuppressLint("StaticFieldLeak")
object TextureBeautyRenderer {
    private const val TAG = "TextureBeauty"
    private const val DEFAULT_WIDTH = 1280
    private const val DEFAULT_HEIGHT = 720

    private var WIDTH = DEFAULT_WIDTH
    private var HEIGHT = DEFAULT_HEIGHT
    private var isInit = false
    private var context: Context? = null
    private var view: GLSurfaceView? = null
    private var renderer: TextureRenderer? = null
    private var cameraHelper: CameraHelper? = null
    private var previewTexture: SurfaceTexture? = null
    private val cameraTransformMatrix = Matrix()
    private val webrtcUndoMatrix = Matrix()
    private val sampleMatrix = Matrix()
    private val verticalFlipMatrix = Matrix().apply { setScale(1f, -1f, 0.5f, 0.5f) }
    private val oesDisplayMatrix4x4 = FloatArray(16)
    private var onCameraOpen: ((width: Int, height: Int) -> Unit)? = null

    @Volatile
    private var isComparing = false
    @Volatile
    private var frameWidth = DEFAULT_WIDTH
    @Volatile
    private var frameHeight = DEFAULT_HEIGHT
    @Volatile
    private var sensorRotation = 0
    @Volatile
    private var sensorOrientationDeg = 90

    fun updateCamera(width: Int, height: Int) {
        WIDTH = width
        HEIGHT = height
    }

    fun init(view: GLSurfaceView) = runCatching {
        if (isInit && this.view !== view) {
            Log.w(TAG, "init: new GLSurfaceView, drop old binding")
            releaseInternal()
        }
        if (isInit) return@runCatching
        this.view = view
        this.context = view.context.applicationContext
        this.renderer = TextureRenderer(
            fullScreenCrop = true,
            onSurfaceReady = { surfaceTexture, _, _ ->
                bindPreviewTexture(surfaceTexture)
                tryStartCamera()
            },
            onProcessFrame = { oesId, stMatrix -> processFrame(oesId, stMatrix) },
        )
        view.setEGLContextClientVersion(3)
        view.setEGLConfigChooser(false)
        view.setPreserveEGLContextOnPause(true)
        view.setRenderer(renderer)
        view.renderMode = GLSurfaceView.RENDERMODE_WHEN_DIRTY
        cameraHelper = CameraHelper(this.context!!) { _, _, _, _, _ -> }
        isInit = true
    }

    @Synchronized
    fun openCamera(onOpen: (width: Int, height: Int) -> Unit) {
        onCameraOpen = onOpen
        tryStartCamera()
    }

    fun switchCamera() {
        cameraHelper?.toggleCamera(WIDTH, HEIGHT, previewTexture) {
            onPreviewOpened()
        }
    }

    fun isFrontCamera(): Boolean = cameraHelper?.isFrontCamera() ?: true

    @Synchronized
    fun takePhoto(context: Context) {
        val glView = view ?: return
        renderer?.pendingCapture = { bitmap ->
            MainScope().launch {
                val fileName = "LanvizeBeauty_${System.currentTimeMillis()}"
                val success = YuvToImageUtils.saveBitmapToGallery(context, bitmap, fileName)
                Toast.makeText(
                    context,
                    context.getString(
                        if (success) R.string.editor_saved_to_gallery else R.string.editor_save_failed,
                    ),
                    Toast.LENGTH_SHORT,
                ).show()
            }
        }
        glView.requestRender()
    }

    @Synchronized
    fun closeCamera() {
        releaseInternal()
    }

    fun resume() {
        view?.onResume()
        if (isInit && onCameraOpen != null && cameraHelper?.isCameraActive() != true) {
            tryStartCamera()
        }
    }

    fun pause() {
        view?.onPause()
    }

    fun setComparing(enable: Boolean) {
        isComparing = enable
    }

    private fun bindPreviewTexture(surfaceTexture: SurfaceTexture) {
        val width = if (frameWidth > 0) frameWidth else WIDTH
        val height = if (frameHeight > 0) frameHeight else HEIGHT
        surfaceTexture.setDefaultBufferSize(width, height)
        renderer?.setBufferSize(width, height)
        previewTexture = surfaceTexture
        surfaceTexture.setOnFrameAvailableListener {
            view?.requestRender()
        }
    }

    private fun tryStartCamera() {
        if (onCameraOpen == null) return
        val helper = cameraHelper ?: return
        val texture = previewTexture ?: return
        helper.startCamera(WIDTH, HEIGHT, texture) {
            onPreviewOpened()
        }
    }

    private fun onPreviewOpened() {
        sensorRotation = cameraHelper?.getRotation() ?: 90
        sensorOrientationDeg = cameraHelper?.getSensorOrientation() ?: 90
        val capture = cameraHelper?.getCaptureSize()
        if (capture != null) {
            frameWidth = capture.first
            frameHeight = capture.second
            renderer?.setBufferSize(frameWidth, frameHeight)
        }
        val rotation = frameRotation()
        this.sensorRotation = rotation
        val isRotated = rotation % 180 != 0
        val outW = if (isRotated) frameHeight else frameWidth
        val outH = if (isRotated) frameWidth else frameHeight
        Log.i(
            TAG,
            "preview opened ${frameWidth}x${frameHeight} sensorOrient=$sensorOrientationDeg " +
                "frameRot=$rotation out=${outW}x${outH}",
        )
        onCameraOpen?.invoke(outW, outH)
    }

    private fun processFrame(oesTextureId: Int, stMatrix4x4: FloatArray): TextureRenderer.ProcessResult? {
        // Align with WebRTC Camera2Session + processTexture:
        // 1) Undo front-camera mirror + rotate(-SENSOR_ORIENTATION) on ST
        // 2) Bake VideoFrame.rotation + front-camera mirror + verticalFlip
        // 3) Swap width/height for 90/270; processTexture rotation=0
        // 4) Preview no longer rotates (orientation is already in pixels)
        val width = if (frameWidth > 0) frameWidth else WIDTH
        val height = if (frameHeight > 0) frameHeight else HEIGHT
        val frameRot = frameRotation()
        val isRotated = frameRot % 180 != 0
        val outputWidth = if (isRotated) height else width
        val outputHeight = if (isRotated) width else height
        renderer?.setBufferSize(width, height)
        val front = isFrontCamera()
        val sensorOrient = cameraHelper?.getSensorOrientation() ?: sensorOrientationDeg

        buildRtcSampleMatrix(stMatrix4x4, sensorOrient, frameRot, isHorizontalMirror = front)

        if (isComparing || !BeautyManager.getBeautyService().isBeautyEnable()) {
            buildOesPreviewMatrix4x4(stMatrix4x4, sensorOrient, frameRot, isHorizontalMirror = front)
            return TextureRenderer.ProcessResult(
                textureId = oesTextureId,
                width = outputWidth,
                height = outputHeight,
                drawOes = true,
                oesMatrix4x4 = oesDisplayMatrix4x4,
                displayRotation = 0,
                mirror = false,
            )
        }

        val beautyTexture = BeautyManager.getBeautyService().processTexture(
            TextureType.OES,
            oesTextureId,
            outputWidth,
            outputHeight,
            0,
            sampleMatrix,
        )
        if (beautyTexture == null) {
            buildOesPreviewMatrix4x4(stMatrix4x4, sensorOrient, frameRot, isHorizontalMirror = front)
            return TextureRenderer.ProcessResult(
                textureId = oesTextureId,
                width = outputWidth,
                height = outputHeight,
                drawOes = true,
                oesMatrix4x4 = oesDisplayMatrix4x4,
                displayRotation = 0,
                mirror = false,
            )
        }
        return TextureRenderer.ProcessResult(
            beautyTexture.textureId,
            beautyTexture.width,
            beautyTexture.height,
            displayRotation = 0,
            mirror = false,
        )
    }

    /**
     * WebRTC Camera2Session: ST × (mirror + rotate(-sensorOrientation)),
     * then × (frameRotation + mirror) × verticalFlip.
     */
    private fun buildRtcSampleMatrix(
        stMatrix4x4: FloatArray,
        sensorOrient: Int,
        frameRot: Int,
        isHorizontalMirror: Boolean,
    ) {
        val surface = OesTexMatrix.fromGlTexMatrix4x4(stMatrix4x4)
        webrtcUndoMatrix.reset()
        webrtcUndoMatrix.preTranslate(0.5f, 0.5f)
        if (isHorizontalMirror) {
            webrtcUndoMatrix.preScale(-1f, 1f)
        }
        val undoDeg = ((-sensorOrient) % 360 + 360) % 360
        if (undoDeg != 0) {
            webrtcUndoMatrix.preRotate(undoDeg.toFloat())
        }
        webrtcUndoMatrix.preTranslate(-0.5f, -0.5f)
        sampleMatrix.set(surface)
        sampleMatrix.preConcat(webrtcUndoMatrix)

        cameraTransformMatrix.reset()
        cameraTransformMatrix.preTranslate(0.5f, 0.5f)
        val degrees = ((frameRot % 360) + 360) % 360
        if (degrees != 0) {
            cameraTransformMatrix.preRotate(degrees.toFloat())
        }
        cameraTransformMatrix.preScale(if (isHorizontalMirror) -1f else 1f, 1f)
        cameraTransformMatrix.preTranslate(-0.5f, -0.5f)
        sampleMatrix.preConcat(cameraTransformMatrix)
        sampleMatrix.preConcat(verticalFlipMatrix)
    }

    /** Raw OES preview: same undo + frameRotation + mirror, without verticalFlip. */
    private fun buildOesPreviewMatrix4x4(
        stMatrix4x4: FloatArray,
        sensorOrient: Int,
        frameRot: Int,
        isHorizontalMirror: Boolean,
    ) {
        val surface = OesTexMatrix.fromGlTexMatrix4x4(stMatrix4x4)
        webrtcUndoMatrix.reset()
        webrtcUndoMatrix.preTranslate(0.5f, 0.5f)
        if (isHorizontalMirror) {
            webrtcUndoMatrix.preScale(-1f, 1f)
        }
        val undoDeg = ((-sensorOrient) % 360 + 360) % 360
        if (undoDeg != 0) {
            webrtcUndoMatrix.preRotate(undoDeg.toFloat())
        }
        webrtcUndoMatrix.preTranslate(-0.5f, -0.5f)
        sampleMatrix.set(surface)
        sampleMatrix.preConcat(webrtcUndoMatrix)

        cameraTransformMatrix.reset()
        cameraTransformMatrix.preTranslate(0.5f, 0.5f)
        val degrees = ((frameRot % 360) + 360) % 360
        if (degrees != 0) {
            cameraTransformMatrix.preRotate(degrees.toFloat())
        }
        cameraTransformMatrix.preScale(if (isHorizontalMirror) -1f else 1f, 1f)
        cameraTransformMatrix.preTranslate(-0.5f, -0.5f)
        sampleMatrix.preConcat(cameraTransformMatrix)
        OesTexMatrix.toGlTexMatrix4x4(sampleMatrix, oesDisplayMatrix4x4)
    }

    /** WebRTC VideoFrame.rotation / Camera2Session.getFrameOrientation. */
    private fun frameRotation(): Int {
        val fromCamera = cameraHelper?.getRotation() ?: sensorRotation
        val norm = ((fromCamera % 360) + 360) % 360
        if (norm % 180 != 0) return norm
        return if (isFrontCamera()) 270 else 90
    }

    private fun releaseInternal() {
        isInit = false
        isComparing = false
        cameraHelper?.release()
        cameraHelper = null
        previewTexture = null
        val glRenderer = renderer
        val glView = view
        renderer = null
        view = null
        glView?.queueEvent { glRenderer?.releaseGl() }
        context = null
        onCameraOpen = null
    }
}
