package com.lanvize.beauty.ui.editor

import android.content.Context
import android.net.Uri
import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.view.Surface
import androidx.lifecycle.ViewModel
import com.lanvize.beauty.R
import com.lanvize.beauty.beauty.BeautyConfig
import com.lanvize.beauty.beauty.BeautyManager
import com.lanvize.beauty.render.TextureRenderer
import com.lanvize.beauty.render.VideoAudioPlayer
import com.lanvize.beauty.render.VideoBeautyDecoder
import com.lanvize.beauty.render.VideoEncodeEgl
import com.lanvize.beauty.render.VideoTextureProcessor
import com.lanvize.beauty.ui.beauty.BeautyPanelController
import com.lanvize.beauty.ui.beauty.BeautyPanelUiState
import com.lanvize.beauty.ui.camera.BeautyCameraViewModel
import com.qv.beauty.api.color.BeautyColorType
import com.qv.beauty.api.effects.BeautyEffectsType
import com.qv.beauty.api.face.BeautyFaceType
import com.qv.beauty.api.makeup.MakeupMainType
import com.qv.beauty.api.makeup.MakeupSubType
import com.qv.beauty.api.style.BeautyStyleType
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/** Video export state: idle / exporting (with progress) / done (saved name) / error (message). */
sealed interface ExportState {
    data object Idle : ExportState
    data class Exporting(val progress: Float) : ExportState
    data class Done(val savedName: String) : ExportState
    data class Error(val message: String) : ExportState
}

/**
 * Video editor ViewModel: reuses camera panel wiring ([delegate]), manages [VideoBeautyDecoder]
 * preview / export lifecycle.
 *
 * - Panel state and eight capabilities reuse [BeautyCameraViewModel] (same [BeautyManager] singleton);
 *   video reads SDK global params per frame; panel changes apply on next frame — **no** static reprocess like photos.
 * - I/O path follows [BeautyManager.useTexture]:
 *   - `false`: I420 buffer in/out (`processI420` / `processImage`).
 *   - `true`: SurfaceTexture OES → `processTexture` on the GL thread.
 * - Preview and export share the SDK beauty pipeline — stop preview before export, resume after.
 */
class VideoEditorViewModel internal constructor(
    private val delegate: BeautyCameraViewModel,
) : ViewModel(), BeautyPanelController {

    constructor() : this(BeautyCameraViewModel())

    override val panel: StateFlow<BeautyPanelUiState> = delegate.panel
    val authState = BeautyManager.authState
    val textureProcessor: VideoTextureProcessor by lazy { VideoTextureProcessor() }

    private val _previewSize = MutableStateFlow<Pair<Int, Int>?>(null)
    val previewSize: StateFlow<Pair<Int, Int>?> = _previewSize.asStateFlow()

    private val _exportState = MutableStateFlow<ExportState>(ExportState.Idle)
    val exportState: StateFlow<ExportState> = _exportState.asStateFlow()

    private var decoder: VideoBeautyDecoder? = null
    // Preview audio (loops with video); separate from decode — rotate/flip do not affect sound.
    private var audioPlayer: VideoAudioPlayer? = null
    private var appContext: Context? = null
    private var currentUri: Uri? = null
    private var frameSink: ((ByteArray, Int, Int) -> Unit)? = null
    private var decodeSurface: Surface? = null
    private var glView: GLSurfaceView? = null
    private var textureRenderer: TextureRenderer? = null
    private val exportTexMatrix = FloatArray(16)
    @Volatile
    private var exporting = false

    // User geometry transform (stacked on file/SDK rotation/mirror; same for preview and export)
    private var rotationDeg = 0
    private var mirrored = false
    private var fileRotation = 0

    // Long-press compare state (decoder is recreated on preview restart; keep and restore in VM)
    private var comparing = false

    private fun useTexture(): Boolean = BeautyManager.useTexture()

    fun isExporting(): Boolean = exporting

    fun notifySurfaceFrame() {
        decoder?.notifySurfaceFrame()
    }

    /** Long-press compare: texture skips processTexture; buffer shows raw I420 from next frame. */
    fun setComparing(enable: Boolean) {
        comparing = enable
        if (useTexture()) {
            textureProcessor.comparing = enable
            glView?.requestRender()
        } else {
            decoder?.setComparing(enable)
        }
    }

    /**
     * Buffer preview: enable beauty + hydrate panel, output beautified I420 via [onFrame] (worker thread).
     * Idempotent on repeat (e.g. recomposition): no restart if already previewing the same uri.
     */
    fun startPreview(context: Context, uri: Uri, onFrame: (ByteArray, Int, Int) -> Unit) {
        appContext = context.applicationContext
        frameSink = onFrame
        if (decoder?.isRunning() == true && currentUri == uri) return
        currentUri = uri
        BeautyManager.setBeautyEnable(true)
        delegate.hydrateFromSdk()
        startAudio()
        launchPreview()
    }

    /**
     * Texture preview: decode to [surface] (OES), beauty on the GL thread via [textureProcessor].
     * Idempotent on repeat if the same uri + surface is already running.
     */
    fun startPreview(
        context: Context,
        uri: Uri,
        surface: Surface,
        glView: GLSurfaceView,
        renderer: TextureRenderer,
    ) {
        appContext = context.applicationContext
        this.glView = glView
        this.textureRenderer = renderer
        if (decoder?.isRunning() == true && currentUri == uri && decodeSurface === surface) return
        currentUri = uri
        decodeSurface = surface
        BeautyManager.setBeautyEnable(true)
        delegate.hydrateFromSdk()
        startAudio()
        launchPreview()
    }

    /** Start preview audio (loops with video, master A/V sync clock); idempotent if already playing. */
    private fun startAudio() {
        val ctx = appContext ?: return
        val uri = currentUri ?: return
        if (audioPlayer == null) audioPlayer = VideoAudioPlayer(ctx)
        audioPlayer?.start(uri)
    }

    private fun stopAudio() {
        audioPlayer?.stop()
    }

    private fun launchPreview() {
        if (useTexture()) launchTexturePreview() else launchBufferPreview()
    }

    private fun launchBufferPreview() {
        val ctx = appContext ?: return
        val uri = currentUri ?: return
        val sink = frameSink ?: return
        decoder?.stop()
        val dec = VideoBeautyDecoder(ctx)
        decoder = dec
        dec.setComparing(comparing)
        dec.startPreview(
            uri = uri,
            rotation = rotationDeg,
            mirror = mirrored,
            onSize = { w, h -> _previewSize.value = w to h },
            onFrame = sink,
            onComplete = {},
            onError = { /* Preview failure is silent: keep current frame; errors surface via export path */ },
            audioClockUs = { audioPlayer?.positionUs() ?: -1L },
        )
    }

    private fun launchTexturePreview() {
        val ctx = appContext ?: return
        val uri = currentUri ?: return
        val surface = decodeSurface ?: return
        decoder?.stop()
        val dec = VideoBeautyDecoder(ctx)
        decoder = dec
        textureProcessor.comparing = comparing
        applyGeometry()
        dec.startPreview(
            uri = uri,
            surface = surface,
            onSize = { w, h, fileRot ->
                fileRotation = fileRot
                applyGeometry()
                textureProcessor.frameWidth = w
                textureProcessor.frameHeight = h
                _previewSize.value = textureProcessor.outputSize()
            },
            onComplete = {},
            onError = { /* Preview failure is silent: keep current frame; errors surface via export path */ },
            audioClockUs = { audioPlayer?.positionUs() ?: -1L },
        )
    }

    fun stopPreview() {
        decoder?.stop()
        decoder = null
        stopAudio()
    }

    /** Rotate 90° clockwise. Texture bakes orientation into the matrix; buffer restarts decode. */
    fun rotate() {
        rotationDeg = (rotationDeg + 90) % 360
        if (useTexture()) {
            applyGeometry()
            _previewSize.value = textureProcessor.outputSize().takeIf { it.first > 0 }
            glView?.requestRender()
        } else if (frameSink != null && currentUri != null) {
            launchPreview()
        }
    }

    /** Flip horizontally. Texture bakes into the matrix; buffer restarts decode. */
    fun flip() {
        mirrored = !mirrored
        if (useTexture()) {
            applyGeometry()
            glView?.requestRender()
        } else if (frameSink != null && currentUri != null) {
            launchPreview()
        }
    }

    private fun applyGeometry() {
        textureProcessor.rotation = (fileRotation + rotationDeg) % 360
        textureProcessor.mirror = mirrored
    }

    /**
     * Export: stop preview → per-frame beauty re-encode → gallery.
     * Progress/result via [exportState]; resume preview on done or error.
     */
    fun export() {
        if (_exportState.value is ExportState.Exporting) return
        if (useTexture()) exportTexture() else exportBuffer()
    }

    private fun exportBuffer() {
        val ctx = appContext ?: return
        val uri = currentUri ?: return
        decoder?.stop()
        stopAudio()
        _exportState.value = ExportState.Exporting(0f)
        val dec = VideoBeautyDecoder(ctx)
        decoder = dec
        dec.startExport(
            uri = uri,
            rotation = rotationDeg,
            mirror = mirrored,
            onProgress = { p -> _exportState.value = ExportState.Exporting(p) },
            onComplete = { name ->
                _exportState.value = ExportState.Done(name)
                startAudio()
                launchPreview()
            },
            onError = { e ->
                _exportState.value = ExportState.Error(e.message ?: ctx.getString(R.string.editor_export_failed_unknown))
                startAudio()
                launchPreview()
            },
        )
    }

    private fun exportTexture() {
        val ctx = appContext ?: return
        val uri = currentUri ?: return
        val surface = decodeSurface ?: return
        val view = glView ?: return
        val renderer = textureRenderer ?: return
        val (rawW, rawH) = textureProcessor.outputSize()
        val outW = rawW and 1.inv()
        val outH = rawH and 1.inv()
        if (outW <= 0 || outH <= 0) return

        decoder?.stop()
        stopAudio()
        exporting = true
        renderer.latchTexImageOnDraw = false
        runCatching { runOnGl(view) { } }
        _exportState.value = ExportState.Exporting(0f)
        val dec = VideoBeautyDecoder(ctx)
        decoder = dec
        var encodeEgl: VideoEncodeEgl? = null
        dec.startExport(
            uri = uri,
            decodeSurface = surface,
            outputWidth = outW,
            outputHeight = outH,
            encodeHook = object : VideoBeautyDecoder.EncodeHook {
                override fun onPrepare(encoderInput: Surface) {
                    runOnGl(view) {
                        encodeEgl = VideoEncodeEgl().also { it.attach(encoderInput) }
                    }
                }

                override fun onFrame(ptsUs: Long) {
                    val egl = encodeEgl ?: return
                    runOnGl(view) {
                        renderer.updateTexImage(exportTexMatrix)
                        val processed = textureProcessor.processExport(renderer.oesTextureId(), exportTexMatrix)
                        egl.makeEncoderCurrent()
                        GLES20.glViewport(0, 0, outW, outH)
                        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
                        if (processed != null && processed.drawOes) {
                            renderer.drawOesFill(processed.textureId, processed.oesMatrix4x4 ?: exportTexMatrix)
                        } else if (processed != null && processed.textureId != 0) {
                            renderer.drawRgbFill(processed.textureId)
                        } else {
                            renderer.drawOesFill(renderer.oesTextureId(), exportTexMatrix)
                        }
                        egl.setPresentationTimeNs(ptsUs * 1000)
                        egl.swapBuffers()
                        egl.restorePreview()
                    }
                }

                override fun onFinish() {
                    runCatching {
                        runOnGl(view) { encodeEgl?.release() }
                    }
                    encodeEgl = null
                }
            },
            onProgress = { p -> _exportState.value = ExportState.Exporting(p) },
            onComplete = { name ->
                exporting = false
                renderer.latchTexImageOnDraw = true
                _exportState.value = ExportState.Done(name)
                startAudio()
                launchPreview()
            },
            onError = { e ->
                exporting = false
                renderer.latchTexImageOnDraw = true
                _exportState.value = ExportState.Error(e.message ?: ctx.getString(R.string.editor_export_failed_unknown))
                startAudio()
                launchPreview()
            },
        )
    }

    private fun runOnGl(view: GLSurfaceView, block: () -> Unit) {
        val latch = CountDownLatch(1)
        val error = AtomicReference<Throwable?>(null)
        view.queueEvent {
            try {
                block()
            } catch (t: Throwable) {
                error.set(t)
            } finally {
                latch.countDown()
            }
        }
        if (!latch.await(10, TimeUnit.SECONDS)) {
            throw IllegalStateException("GL timeout")
        }
        error.get()?.let { throw it }
    }

    /** Consume export result once (reset to Idle after Done/Error toast shown). */
    fun consumeExportResult() {
        _exportState.value = ExportState.Idle
    }

    // ---- BeautyPanelController: delegate to camera wiring (video applies per frame, no reprocess) ----

    override fun openPanel(tab: BeautyConfig.PanelTab) = delegate.openPanel(tab)
    override fun closePanel() = delegate.closePanel()
    override fun selectTab(tab: BeautyConfig.PanelTab) = delegate.selectTab(tab)

    override fun setFaceEnabled(enabled: Boolean) = delegate.setFaceEnabled(enabled)
    override fun selectFace(type: BeautyFaceType) = delegate.selectFace(type)
    override fun setFaceLevel(value: Float) = delegate.setFaceLevel(value)
    override fun resetFace() = delegate.resetFace()

    override fun setFilterEnabled(enabled: Boolean) = delegate.setFilterEnabled(enabled)
    override fun loadFilters() = delegate.loadFilters()
    override fun selectFilter(id: String?) = delegate.selectFilter(id)
    override fun setFilterIntensity(value: Float) = delegate.setFilterIntensity(value)

    override fun setStyleEnabled(enabled: Boolean) = delegate.setStyleEnabled(enabled)
    override fun selectStyle(type: BeautyStyleType) = delegate.selectStyle(type)
    override fun setStyleMakeupIntensity(value: Float) = delegate.setStyleMakeupIntensity(value)
    override fun setStyleFilterIntensity(value: Float) = delegate.setStyleFilterIntensity(value)

    override fun setEffectsEnabled(enabled: Boolean) = delegate.setEffectsEnabled(enabled)
    override fun selectEffects(type: BeautyEffectsType) = delegate.selectEffects(type)

    override fun setMakeupEnabled(enabled: Boolean) = delegate.setMakeupEnabled(enabled)
    override fun selectMakeupCategory(mainType: MakeupMainType<*>) = delegate.selectMakeupCategory(mainType)
    override fun selectMakeupSub(mainType: MakeupMainType<*>, subType: MakeupSubType) =
        delegate.selectMakeupSub(mainType, subType)
    override fun setMakeupLevel(value: Float) = delegate.setMakeupLevel(value)
    override fun resetMakeup() = delegate.resetMakeup()

    override fun setColorEnabled(enabled: Boolean) = delegate.setColorEnabled(enabled)
    override fun selectColor(type: BeautyColorType) = delegate.selectColor(type)
    override fun setColorLevel(value: Float) = delegate.setColorLevel(value)
    override fun resetColor() = delegate.resetColor()

    override fun setVirtualEnabled(enabled: Boolean) = delegate.setVirtualEnabled(enabled)
    override fun selectVirtual(option: BeautyConfig.VirtualOption) = delegate.selectVirtual(option)
    override fun setVirtualBlurIntensity(value: Float) = delegate.setVirtualBlurIntensity(value)
    override fun loadCustomVirtuals(context: Context) = delegate.loadCustomVirtuals(context)
    override fun addCustomVirtual(context: Context, uri: Uri) = delegate.addCustomVirtual(context, uri)
    override fun removeCustomVirtual(context: Context, option: BeautyConfig.VirtualOption) =
        delegate.removeCustomVirtual(context, option)

    override fun setStickerEnabled(enabled: Boolean) = delegate.setStickerEnabled(enabled)
    override fun loadStickers() = delegate.loadStickers()
    override fun selectSticker(id: String?) = delegate.selectSticker(id)

    override fun onCleared() {
        super.onCleared()
        decoder?.stop()
        decoder = null
        stopAudio()
        audioPlayer = null
        frameSink = null
        decodeSurface = null
        glView = null
        textureRenderer = null
        appContext = null
    }
}
