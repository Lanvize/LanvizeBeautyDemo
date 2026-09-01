package com.lanvize.beauty.render

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.ImageFormat
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.media.Image
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.view.Surface
import android.view.WindowManager

/**
 * Camera2 capture helper.
 *
 * - Default: [ImageReader] YUV_420_888 for the I420 buffer beauty camera.
 * - When a [SurfaceTexture] is passed, frames go to an OES preview Surface for the texture camera.
 */
@SuppressLint("MissingPermission")
class CameraHelper(
    private val context: Context,
    private val onImage: (image: Image, width: Int, height: Int, rotation: Int, isFrontCamera: Boolean) -> Unit
) {

    private var cameraManager: CameraManager? = null
    private var cameraDevice: CameraDevice? = null
    private var captureSession: CameraCaptureSession? = null
    private var imageReader: ImageReader? = null
    private var handlerThread: HandlerThread? = null
    private var handler: Handler? = null
    private var cameraId: String = ""
    private var rotation = 0
    /** Raw [CameraCharacteristics.SENSOR_ORIENTATION] (90/270), for WebRTC-style ST undo. */
    private var sensorOrientation = 90
    private var isFrontCamera = true
    private var previewSurface: Surface? = null
    private var previewTexture: SurfaceTexture? = null
    private var captureWidth = 0
    private var captureHeight = 0

    init {
        cameraManager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
        handlerThread = HandlerThread("CameraThread")
        handlerThread?.start()
        handler = Handler(handlerThread?.looper!!)
    }

    /**
     * Open camera. Heavy sync work (enumerate, characteristics, resolution, ImageReader) runs on
     * camera [HandlerThread] to avoid blocking main thread during page enter + nav animation.
     */
    fun startCamera(
        requestedWidth: Int,
        requestedHeight: Int,
        previewTexture: SurfaceTexture? = null,
        onOpen: () -> Unit,
    ) {
        handler?.post { startCameraInternal(requestedWidth, requestedHeight, previewTexture, onOpen) }
    }

    private fun startCameraInternal(
        requestedWidth: Int,
        requestedHeight: Int,
        previewTexture: SurfaceTexture?,
        onOpen: () -> Unit,
    ) {
        try {
            // Clear stale session/ImageReader (e.g. after system reclaim left cameraDevice null) to avoid leaks
            stopCamera()
            val cameraIds = cameraManager?.cameraIdList ?: return

            for (id in cameraIds) {
                val characteristics = cameraManager?.getCameraCharacteristics(id)!!
                val facing = characteristics.get(CameraCharacteristics.LENS_FACING)
                if (facing == if (isFrontCamera) CameraCharacteristics.LENS_FACING_FRONT else CameraCharacteristics.LENS_FACING_BACK) {
                    cameraId = id
                    break
                }
            }

            if (cameraId.isEmpty()) {
                cameraId = cameraIds[0]
            }
            // Write orientation first so preview is not sideways if WindowManager fails before onOpened.
            sensorOrientation = readSensorOrientation(cameraId)
            rotation = getFinalRotation(cameraId)

            val desiredWidth = requestedWidth
            val desiredHeight = requestedHeight

            val characteristics = cameraManager?.getCameraCharacteristics(cameraId)!!
            this.previewTexture = previewTexture
            val streamConfigurations =
                characteristics.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)!!
            val outputSizes = if (previewTexture != null) {
                streamConfigurations.getOutputSizes(SurfaceTexture::class.java)
                    ?: streamConfigurations.getOutputSizes(ImageFormat.YUV_420_888)
            } else {
                streamConfigurations.getOutputSizes(ImageFormat.YUV_420_888)
            }

            var selectedSize = outputSizes[0]
            var minDiff = Int.MAX_VALUE
            for (size in outputSizes) {
                val diff = Math.abs(size.width - desiredWidth) + Math.abs(size.height - desiredHeight)
                if (diff < minDiff) {
                    minDiff = diff
                    selectedSize = size
                }
            }

            val width = selectedSize.width
            val height = selectedSize.height
            captureWidth = width
            captureHeight = height

            if (previewTexture != null) {
                previewTexture.setDefaultBufferSize(width, height)
                previewSurface = Surface(previewTexture)
            } else {
                imageReader = ImageReader.newInstance(width, height, ImageFormat.YUV_420_888, 1)
                imageReader?.setOnImageAvailableListener({ reader ->
                    val image = reader.acquireLatestImage()
                    if (image != null) {
                        try {
                            onImage(image, image.width, image.height, rotation, isFrontCamera)
                        } finally {
                            image.close()
                        }
                    }
                }, handler)
            }

            cameraManager?.openCamera(cameraId, object : CameraDevice.StateCallback() {
                override fun onOpened(camera: CameraDevice) {
                    rotation = getFinalRotation(cameraId)
                    cameraDevice = camera
                    createCaptureSession()
                    onOpen.invoke()
                }

                override fun onDisconnected(camera: CameraDevice) {
                    camera.close()
                    cameraDevice = null
                }

                override fun onError(camera: CameraDevice, error: Int) {
                    camera.close()
                    cameraDevice = null
                }
            }, handler)
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    private fun createCaptureSession() {
        val camera = cameraDevice ?: return
        val surface = previewSurface ?: imageReader?.surface ?: return

        try {
            camera.createCaptureSession(
                listOf(surface),
                object : CameraCaptureSession.StateCallback() {
                    override fun onConfigured(session: CameraCaptureSession) {
                        try {
                            captureSession = session
                            val captureRequestBuilder =
                                camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW)
                            captureRequestBuilder.addTarget(surface)
                            session.setRepeatingRequest(
                                captureRequestBuilder.build(),
                                null,
                                handler
                            )
                        } catch (e: Exception) {
                            e.printStackTrace()
                            session.close()
                            captureSession = null
                        }
                    }

                    override fun onConfigureFailed(session: CameraCaptureSession) {
                        session.close()
                        captureSession = null
                    }
                },
                handler
            )
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    fun toggleCamera(
        width: Int,
        height: Int,
        previewTexture: SurfaceTexture? = null,
        onOpen: () -> Unit,
    ) {
        isFrontCamera = !isFrontCamera
        startCamera(width, height, previewTexture, onOpen)
    }

    fun stopCamera() {
        captureSession?.close()
        captureSession = null
        cameraDevice?.close()
        cameraDevice = null
        imageReader?.close()
        imageReader = null
        previewSurface?.release()
        previewSurface = null
        previewTexture = null
    }

    fun isFrontCamera(): Boolean = isFrontCamera

    fun getRotation(): Int = rotation

    /** Raw sensor orientation degrees (not combined with display rotation). */
    fun getSensorOrientation(): Int = sensorOrientation

    fun getCaptureSize(): Pair<Int, Int>? =
        if (captureWidth > 0 && captureHeight > 0) captureWidth to captureHeight else null

    /** Whether camera is still open. System reclaim clears it via onDisconnected/onError. */
    fun isCameraActive(): Boolean = cameraDevice != null

    fun release() {
        // Close camera and quit looper on camera thread to avoid main-thread join() ANR.
        // Re-entering page creates a new HandlerThread; old thread exits cleanly.
        val thread = handlerThread
        val h = handler
        handlerThread = null
        handler = null
        if (thread != null && h != null) {
            h.post {
                stopCamera()
                thread.quitSafely()
            }
        } else {
            stopCamera()
        }
    }

    private fun readSensorOrientation(cameraId: String): Int {
        return try {
            val cameraManager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
            val characteristics = cameraManager.getCameraCharacteristics(cameraId)
            characteristics.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90
        } catch (e: Exception) {
            e.printStackTrace()
            90
        }
    }

    /**
     * Final rotation for preview/capture, adjusted for screen orientation.
     * Matches WebRTC Camera2Session.getFrameOrientation().
     */
    private fun getFinalRotation(cameraId: String): Int {
        return try {
            val cameraManager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
            val characteristics = cameraManager.getCameraCharacteristics(cameraId)
            val sensorOrientation = characteristics.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90
            val displayRotation = currentDisplayRotation()
            val isFront =
                characteristics.get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_FRONT
            if (isFront) {
                (sensorOrientation + displayRotation) % 360
            } else {
                (sensorOrientation - displayRotation + 360) % 360
            }
        } catch (e: Exception) {
            e.printStackTrace()
            90
        }
    }

    private fun currentDisplayRotation(): Int {
        return try {
            val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
            @Suppress("DEPRECATION")
            when (windowManager.defaultDisplay.rotation) {
                Surface.ROTATION_0 -> 0
                Surface.ROTATION_90 -> 90
                Surface.ROTATION_180 -> 180
                Surface.ROTATION_270 -> 270
                else -> 0
            }
        } catch (_: Exception) {
            0
        }
    }
}
