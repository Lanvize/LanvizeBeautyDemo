package com.lanvize.beauty.render

import android.annotation.SuppressLint
import android.content.Context
import android.media.Image
import android.opengl.GLSurfaceView
import android.os.SystemClock
import android.widget.Toast
import com.lanvize.beauty.R
import com.lanvize.beauty.beauty.BeautyManager
import com.lanvize.beauty.render.BeautyRenderer.closeCamera
import com.lanvize.beauty.render.BeautyRenderer.init
import com.lanvize.beauty.render.BeautyRenderer.pause
import com.lanvize.beauty.render.BeautyRenderer.resume
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * Render pipeline: camera capture → SDK beauty → GL render → photo save.
 *
 * Lifecycle driven by Composable via [init]/[resume]/[pause]/[closeCamera];
 * beauty service from [BeautyManager].
 */
@SuppressLint("StaticFieldLeak")
object BeautyRenderer {
    /**
     * Camera preview layout switch:
     * - `true` (default): center crop full screen (no distortion).
     * - `false`: letterbox by frame aspect ratio (legacy behavior).
     * Toggle in source; not changed at runtime.
     */
    var isCameraFullScreen = true

    private var WIDTH = 1280
    private var HEIGHT = 720
    private var isInit: Boolean = false
    private var isImageRunning = false

    // Long-press compare: skip beauty and render raw frames; release restores applied settings.
    // Lightweight flag instead of setBeautyEnable (tears down pipeline async; rapid press/release races).
    @Volatile
    private var isComparing = false
    private var context: Context? = null
    private var view: GLSurfaceView? = null
    private var renderer: I420Renderer? = null
    private var cameraHelper: CameraHelper? = null
    private var renderData: ByteArray? = null
    private var executor: ExecutorService? = null
    private var onCameraOpen: ((width: Int, height: Int) -> Unit)? = null

    @Volatile
    private var outWidth = HEIGHT

    @Volatile
    private var outHeight = WIDTH

    fun updateCamera(width: Int, height: Int) {
        WIDTH = width
        HEIGHT = height
        outWidth = HEIGHT
        outHeight = WIDTH
    }

    fun init(view: GLSurfaceView) = runCatching {
        if (isInit) return@runCatching
        this.view = view
        this.context = view.context.applicationContext
        this.renderer = I420Renderer()
        this.executor = Executors.newSingleThreadExecutor()

        view.setEGLContextClientVersion(3)
        view.setEGLConfigChooser(false)
        view.setRenderer(renderer)
        view.renderMode = GLSurfaceView.RENDERMODE_WHEN_DIRTY

        cameraHelper = CameraHelper(context!!) { image, width, height, rotation, isFrontCamera ->
            runCatching { handleImage(image, width, height, rotation, isFrontCamera) }
        }

        isInit = true
    }

    @Synchronized
    private fun handleImage(image: Image, width: Int, height: Int, rotation: Int, isFrontCamera: Boolean) {
        // Drop frames that cannot keep up for real-time preview
        if (isImageRunning) return
        isImageRunning = true

        val i420Data = BeautyManager.getBeautyService().imageToI420(image, rotation, isFrontCamera)

        // Async beauty processing to avoid blocking capture thread
        executor?.execute {
            if (!isInit) {
                isImageRunning = false
                return@execute
            }

            // Width/height may swap after rotation
            val isSwapped = rotation == 90 || rotation == 270
            outWidth = if (isSwapped) height else width
            outHeight = if (isSwapped) width else height

            var isSuccess = false
            if (!isComparing && isBeautyEnable()) {
                isSuccess = beautyProcess(i420Data, outWidth, outHeight, 0)
            }

            // On failure, beauty off, or compare mode: render raw data
            if (!isSuccess) {
                renderData(i420Data, outWidth, outHeight)
            }
            isImageRunning = false
        }
    }

    private fun beautyProcess(i420Data: ByteArray, width: Int, height: Int, rotation: Int): Boolean {
        val timestampNs = SystemClock.elapsedRealtimeNanos()
        val uvSize = ((width + 1) shr 1) * ((height + 1) shr 1)
        val frame = BeautyManager.getBeautyService().processI420(i420Data, width, height, rotation, uvSize, timestampNs) ?: return false
        renderData(frame.outData, frame.outWidth, frame.outHeight)
        return true
    }

    @Synchronized
    fun openCamera(onOpen: (width: Int, height: Int) -> Unit) {
        onCameraOpen = onOpen
        cameraHelper?.startCamera(WIDTH, HEIGHT) {
            renderer?.updateCamera(isFrontCamera())
            onOpen(outWidth, outHeight)
        }
    }

    fun switchCamera() {
        cameraHelper?.toggleCamera(WIDTH, HEIGHT) {
            renderer?.updateCamera(isFrontCamera())
        }
    }

    fun isFrontCamera(): Boolean = cameraHelper?.isFrontCamera() ?: true

    @Synchronized
    fun takePhoto(context: Context) {
        val data = renderData ?: return
        val bitmap = YuvToImageUtils.i420ToBitmap(data, outWidth, outHeight) ?: return

        MainScope().launch {
            val fileName = "LanvizeBeauty_${System.currentTimeMillis()}"
            val success = YuvToImageUtils.saveBitmapToGallery(context, bitmap, fileName)
            Toast.makeText(context, context.getString(if (success) R.string.editor_saved_to_gallery else R.string.editor_save_failed), Toast.LENGTH_SHORT).show()
        }
    }

    @Synchronized
    fun closeCamera() {
        isInit = false
        isImageRunning = false
        isComparing = false
        cameraHelper?.release()
        cameraHelper = null
        renderer = null
        view = null
        renderData = null
        context = null
        onCameraOpen = null
        executor?.shutdownNow()
        executor = null
    }

    /**
     * Resume rendering and camera when page becomes visible.
     *
     * Camera may be reclaimed in background (CameraDevice onDisconnected/onError);
     * view.onResume() alone is not enough — reopen if camera is no longer active.
     */
    @Synchronized
    fun resume() {
        view?.onResume()
        isImageRunning = false
        // onCameraOpen != null means camera was opened once: resume only restores after background reclaim,
        // not before delayed first open (CameraPreview calls openCamera after nav animation).
        if (isInit && onCameraOpen != null && cameraHelper?.isCameraActive() != true) {
            val onOpen = onCameraOpen
            cameraHelper?.startCamera(WIDTH, HEIGHT) {
                renderer?.updateCamera(isFrontCamera())
                onOpen?.invoke(outWidth, outHeight)
            }
        }
    }

    fun pause() {
        view?.onPause()
    }

    fun setBeautyEnable(enable: Boolean) {
        BeautyManager.getBeautyService().setBeautyEnable(enable)
    }

    /** Long-press compare: true renders raw from next frame; false restores beauty. */
    fun setComparing(enable: Boolean) {
        isComparing = enable
    }

    fun isBeautyEnable(): Boolean = BeautyManager.getBeautyService().isBeautyEnable()

    @Synchronized
    private fun renderData(i420Data: ByteArray, width: Int, height: Int) {
        this.renderData = i420Data
        renderer?.updateData(i420Data, width, height)
        view?.requestRender()
    }
}
