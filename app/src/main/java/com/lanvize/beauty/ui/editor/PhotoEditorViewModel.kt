package com.lanvize.beauty.ui.editor

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.lanvize.beauty.beauty.BeautyConfig
import com.lanvize.beauty.beauty.BeautyManager
import com.lanvize.beauty.render.YuvToImageUtils
import com.lanvize.beauty.ui.beauty.BeautyPanelController
import com.lanvize.beauty.ui.beauty.BeautyPanelUiState
import com.lanvize.beauty.ui.camera.BeautyCameraViewModel
import com.qv.beauty.api.BeautyListener
import com.qv.beauty.api.color.BeautyColorType
import com.qv.beauty.api.effects.BeautyEffectsType
import com.qv.beauty.api.face.BeautyFaceType
import com.qv.beauty.api.makeup.MakeupMainType
import com.qv.beauty.api.makeup.MakeupSubType
import com.qv.beauty.api.style.BeautyStyleType
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Photo editor image loading state. */
enum class EditorImageState { Loading, Ready, Failed }

/**
 * Photo editor ViewModel: reuses camera panel wiring ([delegate]) and reprocesses static images on beauty param changes (throttled).
 *
 * - Panel state and seven capability wires reuse [BeautyCameraViewModel] (same [BeautyManager] singleton, KTD#5);
 *   panel actions only write SDK params; reprocess is driven by [BeautyListener.onBeautyChanged]
 *   — any beauty change (including filter/sticker async download re-apply) triggers
 *   [throttle] then `processBitmap` (KTD#4).
 * - Rotate/flip/reset/first load don't change SDK params (or paths don't guarantee callback), so explicit [throttle].request();
 *   rotate/flip apply to [sourceBitmap] (EXIF-corrected original), rebuild [transformedSource], then reprocess (KTD#6).
 * - When `processBitmap` returns null (SDK not ready/auth failed), fall back to [transformedSource] (R10).
 */
class PhotoEditorViewModel internal constructor(
    private val delegate: BeautyCameraViewModel,
    dispatcher: CoroutineDispatcher,
) : ViewModel(), BeautyPanelController {

    constructor() : this(BeautyCameraViewModel(), Dispatchers.Default)

    override val panel: StateFlow<BeautyPanelUiState> = delegate.panel
    val authState = BeautyManager.authState

    private val _displayBitmap = MutableStateFlow<Bitmap?>(null)
    val displayBitmap: StateFlow<Bitmap?> = _displayBitmap.asStateFlow()

    /** Current (rotated/flipped) original bitmap for long-press compare. */
    private val _sourceBitmapState = MutableStateFlow<Bitmap?>(null)
    val sourceBitmapState: StateFlow<Bitmap?> = _sourceBitmapState.asStateFlow()

    private val _comparing = MutableStateFlow(false)
    val comparing: StateFlow<Boolean> = _comparing.asStateFlow()

    private val _imageState = MutableStateFlow(EditorImageState.Loading)
    val imageState: StateFlow<EditorImageState> = _imageState.asStateFlow()

    private var sourceBitmap: Bitmap? = null
    private var transformedSource: Bitmap? = null
    private var rotationDeg = 0
    private var mirrored = false

    /**
     * Pending recycle queue for old Bitmaps: rotate/flip/reprocess creates new large images and drops old ones;
     * without recycle, native pixels pile up (GC can't keep up on rapid clicks). Cannot recycle the same frame
     * being drawn by Compose — defer one generation: [flushPendingRecycle] on next replace, and [canRecycle]
     * ensures no live state still references the bitmap.
     */
    private val pendingRecycle = mutableListOf<Bitmap>()

    private val throttle = ReprocessThrottle(viewModelScope, dispatcher) { performReprocess() }

    /**
     * Beauty change listener: any param change (including filter/sticker re-apply after async download)
     * fires [BeautyListener.onBeautyChanged] on main thread (SDK merges within 50ms), then reprocesses
     * static image via [throttle]. Panel actions only delegate to SDK; no per-action reprocess trigger.
     */
    private val beautyListener = object : BeautyListener {
        override fun onBeautyChanged() {
            throttle.request()
        }
    }

    init {
        BeautyManager.addListener(beautyListener)
    }

    /**
     * Decode image → show original → enable beauty + hydrate → first reprocess.
     *
     * When re-picking from gallery (existing image), keep showing old image until new decode completes,
     * avoiding Loading flash/blank (Loading only on first entry with no image).
     */
    fun loadImage(context: Context, uri: Uri) {
        val isFirstLoad = sourceBitmap == null
        if (isFirstLoad) _imageState.value = EditorImageState.Loading
        viewModelScope.launch {
            val bmp = EditorImageLoader.decode(context.applicationContext, uri)
            if (bmp == null) {
                if (isFirstLoad) _imageState.value = EditorImageState.Failed
                return@launch
            }
            val oldSource = sourceBitmap
            val oldTransformed = transformedSource
            val oldDisplay = _displayBitmap.value
            sourceBitmap = bmp
            rotationDeg = 0
            mirrored = false
            transformedSource = bmp
            _sourceBitmapState.value = bmp
            _displayBitmap.value = bmp
            _imageState.value = EditorImageState.Ready
            retire(oldSource, oldTransformed, oldDisplay)

            BeautyManager.setBeautyEnable(true)
            delegate.hydrateFromSdk()
            throttle.request()
        }
    }

    private suspend fun performReprocess() {
        val src = transformedSource ?: return
        val result = withContext(Dispatchers.IO) {
            runCatching { BeautyManager.processBitmap(src) }.getOrNull() ?: src
        }
        val old = _displayBitmap.value
        _displayBitmap.value = result
        retire(old)
    }

    private fun rebuildTransformed() {
        val src = sourceBitmap ?: return
        var b = src
        if (rotationDeg % 360 != 0) b = EditorImageLoader.rotate(b, rotationDeg.toFloat())
        if (mirrored) b = EditorImageLoader.flipHorizontal(b)
        val old = transformedSource
        transformedSource = b
        _sourceBitmapState.value = b
        retire(old)
    }

    /**
     * Defers old Bitmaps to pending recycle: flush previous generation ([flushPendingRecycle]),
     * then queue this batch. Never queue [sourceBitmap] (lifecycle tied to the whole pick session).
     */
    private fun retire(vararg olds: Bitmap?) {
        flushPendingRecycle()
        for (b in olds) {
            if (b != null && b !== sourceBitmap && b !in pendingRecycle) pendingRecycle.add(b)
        }
    }

    /** Recycles off-screen Bitmaps in pending queue; keeps any still referenced for next round. */
    private fun flushPendingRecycle() {
        val it = pendingRecycle.iterator()
        while (it.hasNext()) {
            val b = it.next()
            if (canRecycle(b)) {
                b.recycle()
                it.remove()
            }
        }
    }

    /** Safe to recycle [b] only if not recycled and not equal to any live reference (source/transform/display/compare). */
    private fun canRecycle(b: Bitmap): Boolean =
        !b.isRecycled &&
            b !== sourceBitmap &&
            b !== transformedSource &&
            b !== _displayBitmap.value &&
            b !== _sourceBitmapState.value

    /** Long-press compare original toggle. */
    fun setComparing(value: Boolean) {
        _comparing.value = value
    }

    /** Rotate 90° clockwise. */
    fun rotate() {
        rotationDeg = (rotationDeg + 90) % 360
        rebuildTransformed()
        throttle.request()
    }

    /** Flip horizontally. */
    fun flip() {
        mirrored = !mirrored
        rebuildTransformed()
        throttle.request()
    }

    /** Reset: clear makeup/style/filter/effects/virtual background, reset face/color, reprocess to base look. */
    fun reset() {
        delegate.resetFace()
        delegate.resetColor()
        delegate.resetMakeup()
        delegate.selectFilter(null)
        delegate.selectStyle(BeautyStyleType.None)
        delegate.selectEffects(BeautyEffectsType.None)
        delegate.selectVirtual(BeautyConfig.builtinVirtualOptions.first())
        delegate.selectSticker(null)
        throttle.request()
    }

    /** Saves current beautified image to the system gallery. */
    suspend fun saveToGallery(context: Context): Boolean {
        val bmp = _displayBitmap.value ?: return false
        return YuvToImageUtils.saveBitmapToGallery(context.applicationContext, bmp)
    }

    // ---- BeautyPanelController: pure delegate to camera wiring; reprocess via BeautyListener.onBeautyChanged ----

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
        BeautyManager.removeListener(beautyListener)
        val toRecycle = buildSet {
            sourceBitmap?.let { add(it) }
            transformedSource?.let { add(it) }
            _displayBitmap.value?.let { add(it) }
            _sourceBitmapState.value?.let { add(it) }
            addAll(pendingRecycle)
        }
        sourceBitmap = null
        transformedSource = null
        _displayBitmap.value = null
        _sourceBitmapState.value = null
        pendingRecycle.clear()
        toRecycle.forEach { if (!it.isRecycled) it.recycle() }
    }
}
