package com.lanvize.beauty.ui.editor

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import com.lanvize.beauty.R
import com.lanvize.beauty.beauty.BeautyConfig
import com.lanvize.beauty.beauty.BeautyManager
import com.lanvize.beauty.render.VideoAudioPlayer
import com.lanvize.beauty.render.VideoBeautyDecoder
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
 * - Preview (loop) and export (re-encode) share the SDK beauty pipeline; cannot call `processI420` /
 *   `processImage` concurrently — stop preview before export, resume after.
 */
class VideoEditorViewModel internal constructor(
    private val delegate: BeautyCameraViewModel,
) : ViewModel(), BeautyPanelController {

    constructor() : this(BeautyCameraViewModel())

    override val panel: StateFlow<BeautyPanelUiState> = delegate.panel
    val authState = BeautyManager.authState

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

    // User geometry transform (stacked on SDK rotation/mirror; same for preview and export)
    private var rotationDeg = 0
    private var mirrored = false

    // Long-press compare state (decoder is recreated on preview restart; keep and restore in VM)
    private var comparing = false

    /** Long-press compare: forwarded to decoder so preview shows raw / beautified from next frame. */
    fun setComparing(enable: Boolean) {
        comparing = enable
        decoder?.setComparing(enable)
    }

    /**
     * Start preview: enable beauty + hydrate panel from SDK, output beautified frames via [onFrame] (worker thread).
     * Idempotent on repeat (e.g. recomposition): no restart if already previewing the same uri.
     */
    fun startPreview(context: Context, uri: Uri, onFrame: (ByteArray, Int, Int) -> Unit) {
        appContext = context.applicationContext
        frameSink = onFrame
        if (decoder?.isRunning() == true && currentUri == uri) return
        currentUri = uri
        BeautyManager.setBeautyEnable(true)
        delegate.hydrateFromSdk()
        // Start audio first (master clock), then video, so frames align to sound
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
            // Output frames at audio playback position to avoid drift; -1 without audio track → local throttle
            audioClockUs = { audioPlayer?.positionUs() ?: -1L },
        )
    }

    fun stopPreview() {
        decoder?.stop()
        decoder = null
        stopAudio()
    }

    /** Rotate 90° clockwise; restarts preview immediately (export uses current angle). */
    fun rotate() {
        rotationDeg = (rotationDeg + 90) % 360
        if (frameSink != null && currentUri != null) launchPreview()
    }

    /** Flip horizontally; restarts preview immediately (export uses current mirror). */
    fun flip() {
        mirrored = !mirrored
        if (frameSink != null && currentUri != null) launchPreview()
    }

    /**
     * Export: stop preview → per-frame beauty re-encode → save to gallery. Progress/result via [exportState]; resume preview on done or error.
     */
    fun export() {
        if (_exportState.value is ExportState.Exporting) return
        val ctx = appContext ?: return
        val uri = currentUri ?: return
        decoder?.stop()
        // Mute and stop preview during export to avoid contending with re-encode on SDK pipeline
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
        appContext = null
    }
}
