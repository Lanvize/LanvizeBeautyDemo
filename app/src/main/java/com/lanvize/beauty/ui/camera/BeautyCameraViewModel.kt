package com.lanvize.beauty.ui.camera

import android.content.Context
import android.net.Uri
import android.widget.Toast
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.lanvize.beauty.App
import com.lanvize.beauty.R
import com.lanvize.beauty.beauty.BeautyConfig
import com.lanvize.beauty.beauty.BeautyManager
import com.lanvize.beauty.beauty.VirtualBackgroundStore
import com.lanvize.beauty.ui.beauty.BeautyPanelController
import com.lanvize.beauty.ui.beauty.BeautyPanelUiState
import com.lanvize.beauty.ui.beauty.FilterUi
import com.lanvize.beauty.ui.beauty.StickerUi
import com.qv.beauty.api.color.BeautyColor
import com.qv.beauty.api.color.BeautyColorType
import com.qv.beauty.api.effects.BeautyEffectsType
import com.qv.beauty.api.face.BeautyFaceType
import com.qv.beauty.api.filter.BeautyFilterType
import com.qv.beauty.api.filter.Filter
import com.qv.beauty.api.makeup.MakeupMainType
import com.qv.beauty.api.makeup.MakeupSubType
import com.qv.beauty.api.sticker.BeautyStickerType
import com.qv.beauty.api.sticker.Sticker
import com.qv.beauty.api.style.BeautyStyleType
import com.qv.beauty.api.virtual.BeautyVirtual
import com.qv.beauty.api.virtual.BeautyVirtualType
import com.qv.beauty.api.virtual.VirtualSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Camera page ViewModel: holds beauty panel UI state and wires user actions to [BeautyManager] capabilities.
 *
 * Style makeup and spot makeup are mutually exclusive in the SDK; UI clears the other side's selection on switch.
 *
 * Color / virtual background SDK access is provider-injected for JVM tests with fakes (production uses [BeautyManager]).
 */
class BeautyCameraViewModel(
    private val colorProvider: () -> BeautyColor = { BeautyManager.color() },
    private val virtualProvider: () -> BeautyVirtual = { BeautyManager.virtual() },
) : ViewModel(), BeautyPanelController {

    private val _panel = MutableStateFlow(BeautyPanelUiState())
    override val panel: StateFlow<BeautyPanelUiState> = _panel.asStateFlow()

    val authState = BeautyManager.authState

    /** Fetched SDK sticker objects (by id), used to trigger download / register download callbacks. */
    private var sdkStickers: Map<String, Sticker> = emptyMap()

    /** Fetched SDK filter objects (by id), used to trigger download / register download callbacks. */
    private var sdkFilters: Map<String, Filter> = emptyMap()

    /**
     * Whether sticker / filter list loading has settled (success or confirmed failure).
     *
     * SDK `getAllStickers`/`getAllFilters` return immediately when auth (`isVerifyAvailable`) is not ready,
     * calling neither onSuccess nor onError; auth usually becomes ready after the first panel fetch.
     * Retry at a fixed interval if callbacks never fire, so the UI does not stay stuck on loading.
     */
    private var stickersSettled = false
    private var filtersSettled = false

    // ---- Panel visibility / Tab ----

    override fun openPanel(tab: BeautyConfig.PanelTab) {
        _panel.update { it.copy(visible = true, tab = tab) }
    }

    override fun closePanel() {
        _panel.update { it.copy(visible = false) }
    }

    override fun selectTab(tab: BeautyConfig.PanelTab) {
        _panel.update { it.copy(tab = tab) }
    }

    // ---- Face ----

    override fun setFaceEnabled(enabled: Boolean) {
        BeautyManager.face().setEnable(enabled)
        _panel.update { it.copy(faceEnabled = enabled) }
    }

    override fun selectFace(type: BeautyFaceType) {
        BeautyManager.face().setEnable(true)
        _panel.update { it.copy(faceEnabled = true, selectedFace = type) }
    }

    override fun setFaceLevel(value: Float) {
        val type = _panel.value.selectedFace ?: return
        BeautyManager.face().setLevel(type, value)
        _panel.update { it.copy(faceLevels = it.faceLevels + (type to value)) }
    }

    override fun resetFace() {
        BeautyManager.face().reset()
        _panel.update {
            it.copy(
                selectedFace = null,
                faceLevels = BeautyConfig.faceOptions.associate { o -> o.type to o.default },
            )
        }
    }

    // ---- Filter ---- (network assets: async list fetch; SDK auto-downloads when selecting undownloaded items)

    override fun setFilterEnabled(enabled: Boolean) {
        val filter = BeautyManager.filter()
        filter.setEnable(enabled)
        if (enabled) {
            // Enable: sync UI from SDK current filter (after disable/re-enable SDK is None, so no selection)
            loadFilters()
            val current = filter.getFilter()
            _panel.update {
                it.copy(
                    filterEnabled = true,
                    selectedFilterId = (current as? BeautyFilterType.Remote)?.id,
                    filterIntensity = filter.getIntensity(current),
                )
            }
        } else {
            // Disable: clear UI selection (SDK sets None internally on setEnable(false))
            _panel.update { it.copy(filterEnabled = false, selectedFilterId = null) }
        }
    }

    override fun loadFilters() {
        // Ignore duplicate triggers while loading (not yet settled) to avoid stacked retry chains
        if (_panel.value.filtersLoading && !filtersSettled) return
        filtersSettled = false
        _panel.update { it.copy(filtersLoading = true) }
        attemptLoadFilters(0)
    }

    private fun attemptLoadFilters(attempt: Int) {
        val filter = BeautyManager.filter()
        filter.getAllFilters(
            onSuccess = { list ->
                filtersSettled = true
                sdkFilters = list.associateBy { it.id }
                list.forEach { registerFilterDownloadCallback(it) }
                _panel.update { state ->
                    state.copy(
                        filtersLoading = false,
                        filters = list.map { f ->
                            FilterUi(
                                id = f.id,
                                name = f.name,
                                thumb = f.thumb,
                                downloading = f.isDownloading(),
                                downloaded = f.isDownloaded(),
                            )
                        },
                    )
                }
            },
            onError = { _, _ ->
                filtersSettled = true
                _panel.update { it.copy(filtersLoading = false) }
            },
        )
        // If auth is not ready, callbacks above never fire; retry at fixed interval until settled or max attempts
        viewModelScope.launch {
            delay(LIST_RETRY_DELAY_MS)
            if (filtersSettled) return@launch
            if (attempt < LIST_MAX_RETRY) attemptLoadFilters(attempt + 1)
            else _panel.update { it.copy(filtersLoading = false) }
        }
    }

    private fun registerFilterDownloadCallback(filter: Filter) {
        filter.setDownloadCallback(
            onDownload = { f, progress, success ->
                _panel.update { state ->
                    state.copy(filters = state.filters.map {
                        if (it.id == f.id) {
                            it.copy(downloading = !success, progress = progress, downloaded = success || it.downloaded)
                        } else it
                    })
                }
                // After download, SDK re-applies selected filter at current intensity (FilterImpl.switchFilter),
                // which fires BeautyListener.onBeautyChanged; editor reprocesses from that, no explicit notify here.
            },
            onError = { f, e ->
                Toast.makeText(App.getContext(), App.getContext().getString(R.string.panel_filter_download_failed, e.message ?: ""), Toast.LENGTH_SHORT).show()
                _panel.update { state ->
                    state.copy(filters = state.filters.map {
                        if (it.id == f.id) it.copy(downloading = false) else it
                    })
                }
            },
        )
    }

    override fun selectFilter(id: String?) {
        val filter = BeautyManager.filter()
        if (id == null) {
            filter.setFilter(BeautyFilterType.None)
            _panel.update { it.copy(selectedFilterId = null) }
            return
        }
        val filterType = BeautyFilterType.Remote(id)
        // On filter switch, read per-filter intensity from SDK so the slider shows this filter's level
        val intensity = filter.getIntensity(filterType)
        // Enable capability first; undownloaded assets download inside setFilter and apply when ready
        filter.apply {
            setEnable(true)
            setFilter(filterType, intensity)
        }
        _panel.update { it.copy(filterEnabled = true, selectedFilterId = id, filterIntensity = intensity) }
    }

    override fun setFilterIntensity(value: Float) {
        val id = _panel.value.selectedFilterId ?: return
        BeautyManager.filter().setFilter(BeautyFilterType.Remote(id), value)
        _panel.update { it.copy(filterIntensity = value) }
    }

    // ---- Style ----

    override fun setStyleEnabled(enabled: Boolean) {
        val style = BeautyManager.style()
        style.setEnable(enabled)
        if (enabled) {
            // Enable: sync UI from SDK current style (after disable/re-enable SDK is None, shows "None")
            val current = style.getStyle()
            _panel.update {
                it.copy(
                    styleEnabled = true,
                    selectedStyle = current,
                    styleMakeupIntensity = style.getMakeupIntensity(current),
                    styleFilterIntensity = style.getFilterIntensity(current),
                )
            }
        } else {
            // Disable: clear UI selection (SDK sets None internally on setEnable(false))
            _panel.update { it.copy(styleEnabled = false, selectedStyle = BeautyStyleType.None) }
        }
    }

    override fun selectStyle(type: BeautyStyleType) {
        val style = BeautyManager.style()
        style.apply {
            setEnable(true)
            setStyle(type)
        }
        // On style switch, read per-style makeup/filter intensity from SDK for the sliders
        val makeupIntensity = if (type.isNone()) _panel.value.styleMakeupIntensity
        else style.getMakeupIntensity(type)
        val filterIntensity = if (type.isNone()) _panel.value.styleFilterIntensity
        else style.getFilterIntensity(type)
        _panel.update {
            // Mutual exclusion: selecting a non-None style clears spot makeup selection
            val clearMakeup = if (!type.isNone()) emptyMap() else it.makeupSelected
            it.copy(
                styleEnabled = true,
                selectedStyle = type,
                styleMakeupIntensity = makeupIntensity,
                styleFilterIntensity = filterIntensity,
                makeupSelected = clearMakeup,
            )
        }
    }

    override fun setStyleMakeupIntensity(value: Float) {
        val type = _panel.value.selectedStyle
        if (type.isNone()) return
        BeautyManager.style().setMakeupIntensity(type, value)
        _panel.update { it.copy(styleMakeupIntensity = value) }
    }

    override fun setStyleFilterIntensity(value: Float) {
        val type = _panel.value.selectedStyle
        if (type.isNone()) return
        BeautyManager.style().setFilterIntensity(type, value)
        _panel.update { it.copy(styleFilterIntensity = value) }
    }

    // ---- Effects ----

    override fun setEffectsEnabled(enabled: Boolean) {
        val effects = BeautyManager.effects()
        effects.setEnable(enabled)
        if (enabled) {
            // Enable: sync UI from SDK current effect (after disable/re-enable SDK is None, shows "None")
            val current = effects.getEffects()
            _panel.update { it.copy(effectsEnabled = true, selectedEffects = current) }
        } else {
            // Disable: clear UI selection (SDK sets None internally on setEnable(false))
            _panel.update { it.copy(effectsEnabled = false, selectedEffects = BeautyEffectsType.None) }
        }
    }

    override fun selectEffects(type: BeautyEffectsType) {
        BeautyManager.effects().apply {
            setEnable(true)
            setEffects(type)
        }
        _panel.update { it.copy(effectsEnabled = true, selectedEffects = type) }
    }

    // ---- Makeup ----

    override fun setMakeupEnabled(enabled: Boolean) {
        BeautyManager.makeup().setEnable(enabled)
        _panel.update { it.copy(makeupEnabled = enabled) }
    }

    override fun selectMakeupCategory(mainType: MakeupMainType<*>) {
        _panel.update { it.copy(makeupMainType = mainType) }
    }

    override fun selectMakeupSub(mainType: MakeupMainType<*>, subType: MakeupSubType) {
        val makeupType = subType.toMakeupType()
        val makeup = BeautyManager.makeup()
        makeup.setEnable(true)
        // On sub-shade switch, read per-shade intensity from SDK (stored by makeupType);
        // if never applied (reads 0), use default so the effect is visible and the slider matches
        val level = if (subType.isNone()) {
            0f
        } else {
            makeup.getLevel(makeupType).takeIf { it > 0f } ?: DEFAULT_MAKEUP_LEVEL
        }
        makeup.setLevel(makeupType, level)
        _panel.update {
            // Mutual exclusion: selecting non-None makeup clears style selection
            val clearStyle = if (!subType.isNone()) BeautyStyleType.None else it.selectedStyle
            it.copy(
                makeupEnabled = true,
                makeupSelected = it.makeupSelected + (mainType to subType),
                makeupLevels = if (subType.isNone()) it.makeupLevels else it.makeupLevels + (mainType to level),
                selectedStyle = clearStyle,
            )
        }
    }

    override fun setMakeupLevel(value: Float) {
        val mainType = _panel.value.makeupMainType
        val subType = _panel.value.makeupSelected[mainType] ?: return
        if (subType.isNone()) return
        BeautyManager.makeup().setLevel(subType.toMakeupType(), value)
        _panel.update { it.copy(makeupLevels = it.makeupLevels + (mainType to value)) }
    }

    override fun resetMakeup() {
        // SDK module reset also clears the makeup sub-type selection map
        BeautyManager.makeup().reset()
        _panel.update { it.copy(makeupSelected = emptyMap(), makeupLevels = emptyMap()) }
    }

    // ---- Color ----

    override fun setColorEnabled(enabled: Boolean) {
        colorProvider().setEnable(enabled)
        _panel.update { it.copy(colorEnabled = enabled) }
    }

    override fun selectColor(type: BeautyColorType) {
        val color = colorProvider()
        // Only call setEnable(true) when color is disabled: repeating setEnable(true) re-pushes all color levels,
        // and Shadow + Hierarchy share HighlightShadowFilter.shadows; Hierarchy default 0 overwrites Shadow on re-push.
        if (!color.isEnable()) color.setEnable(true)
        // Initial level from SDK (neutral values are non-zero)
        val level = color.getLevel(type)
        _panel.update {
            it.copy(
                colorEnabled = true,
                selectedColor = type,
                colorLevels = it.colorLevels + (type to level),
            )
        }
    }

    override fun setColorLevel(value: Float) {
        val type = _panel.value.selectedColor ?: return
        colorProvider().setLevel(type, value)
        _panel.update { it.copy(colorLevels = it.colorLevels + (type to value)) }
    }

    override fun resetColor() {
        val color = colorProvider()
        color.reset()
        // After reset, sync all levels from SDK
        val levels = BeautyConfig.colorOptions.associate { o -> o.type to color.getLevel(o.type) }
        _panel.update { it.copy(selectedColor = null, colorLevels = levels) }
    }

    // ---- Virtual background ---- (header toggle + option list, including user custom items)

    override fun setVirtualEnabled(enabled: Boolean) {
        if (enabled) {
            // Enable: sync UI from SDK current type (after disable/re-enable SDK is None, shows "None")
            virtualProvider().setEnable(true)
            syncVirtualSelectionFromSdk()
        } else {
            // Disable: stop SDK and clear UI selection (SDK sets None on setEnable(false))
            virtualProvider().apply {
                setVirtualType(BeautyVirtualType.None)
                setEnable(false)
            }
            _panel.update {
                it.copy(virtualEnabled = false, selectedVirtualId = BeautyConfig.virtualNoneId)
            }
        }
    }

    /** Reads SDK current virtual background type and syncs UI selection (when opening the toggle). */
    private fun syncVirtualSelectionFromSdk() {
        val current = virtualProvider().getVirtualType()
        _panel.update {
            it.copy(
                virtualEnabled = true,
                selectedVirtualId = matchVirtualOption(current)?.id ?: BeautyConfig.virtualNoneId,
                virtualBlurIntensity = (current as? BeautyVirtualType.Blur)?.intensity
                    ?: it.virtualBlurIntensity,
            )
        }
    }

    override fun selectVirtual(option: BeautyConfig.VirtualOption) {
        // Any selection (including "None") enables the capability and turns the toggle on (same as effects/style "None")
        val type = option.makeType(_panel.value.virtualBlurIntensity)
        virtualProvider().apply {
            setEnable(true)
            setVirtualType(type)
        }
        _panel.update { it.copy(selectedVirtualId = option.id, virtualEnabled = true) }
    }

    override fun setVirtualBlurIntensity(value: Float) {
        // Rebuild Blur only when "Blur" is selected; other options have no intensity
        val type = _panel.value.selectedVirtual.makeType(value)
        if (type !is BeautyVirtualType.Blur) return
        virtualProvider().setVirtualType(type)
        _panel.update { it.copy(virtualBlurIntensity = value) }
    }

    override fun loadCustomVirtuals(context: Context) {
        val appContext = context.applicationContext
        viewModelScope.launch {
            val options = buildVirtualOptions(appContext)
            _panel.update { it.copy(virtualOptions = options) }
        }
    }

    override fun addCustomVirtual(context: Context, uri: Uri) {
        val appContext = context.applicationContext
        viewModelScope.launch {
            val entry = withContext(Dispatchers.IO) { VirtualBackgroundStore.add(appContext, uri) }
                ?: return@launch
            val options = buildVirtualOptions(appContext)
            _panel.update { it.copy(virtualOptions = options) }
            options.firstOrNull { it.id == entry.id }?.let { newOption ->
                selectVirtual(newOption)
            }
        }
    }

    override fun removeCustomVirtual(context: Context, option: BeautyConfig.VirtualOption) {
        if (!option.deletable) return
        val appContext = context.applicationContext
        viewModelScope.launch {
            // Drop the SDK's reference to this background before deleting its file: the SDK re-applies its
            // current source on every setEnable/setVirtualType, and decoding a deleted file would crash it.
            if (_panel.value.selectedVirtualId == option.id) {
                selectVirtual(BeautyConfig.builtinVirtualOptions.first())
            }
            withContext(Dispatchers.IO) { VirtualBackgroundStore.remove(appContext, option.id) }
            val options = buildVirtualOptions(appContext)
            _panel.update { it.copy(virtualOptions = options) }
        }
    }

    /** Loads persisted custom backgrounds, decodes thumb bitmaps, merges with built-in options. */
    private suspend fun buildVirtualOptions(context: Context): List<BeautyConfig.VirtualOption> =
        withContext(Dispatchers.IO) {
            val custom = VirtualBackgroundStore.loadEntries(context).mapNotNull { entry ->
                if (!File(entry.file).exists()) return@mapNotNull null
                BeautyConfig.VirtualOption(
                    id = entry.id,
                    name = entry.name,
                    thumbFile = entry.file,
                    deletable = true,
                    filled = true,
                ) { BeautyVirtualType.Custom(VirtualSource.create { VirtualBackgroundStore.decodeSourceBitmap(entry.file) }) }
            }
            BeautyConfig.builtinVirtualOptions + custom
        }

    // ---- Sticker ----

    override fun setStickerEnabled(enabled: Boolean) {
        val sticker = BeautyManager.sticker()
        sticker.setEnable(enabled)
        if (enabled) {
            // Enable: sync UI from SDK current sticker (after disable/re-enable SDK is None, so no selection)
            loadStickers()
            val type = sticker.getStickerType()
            _panel.update {
                it.copy(
                    stickerEnabled = true,
                    selectedStickerId = (type as? BeautyStickerType.Remote)?.id,
                )
            }
        } else {
            // Disable: clear UI selection (SDK sets None internally on setEnable(false))
            _panel.update { it.copy(stickerEnabled = false, selectedStickerId = null) }
        }
    }

    override fun loadStickers() {
        // Ignore duplicate triggers while loading (not yet settled) to avoid stacked retry chains
        if (_panel.value.stickersLoading && !stickersSettled) return
        stickersSettled = false
        _panel.update { it.copy(stickersLoading = true) }
        attemptLoadStickers(0)
    }

    private fun attemptLoadStickers(attempt: Int) {
        val sticker = BeautyManager.sticker()
        sticker.getAllStickers(
            onSuccess = { list ->
                stickersSettled = true
                sdkStickers = list.associateBy { it.id }
                list.forEach { registerDownloadCallback(it) }
                _panel.update { state ->
                    val prev = state.stickers.associateBy { it.id }
                    state.copy(
                        stickersLoading = false,
                        stickers = list.map { s ->
                            // Prefer SDK live query; OR with last known state so rebuilt Sticker instances
                            // are not misclassified as undownloaded.
                            val downloaded = s.isDownloaded() || prev[s.id]?.downloaded == true
                            val downloading = !downloaded &&
                                (s.isDownloading() || prev[s.id]?.downloading == true)
                            StickerUi(
                                id = s.id,
                                name = s.name,
                                thumb = s.thumb,
                                downloading = downloading,
                                downloaded = downloaded,
                            )
                        },
                    )
                }
            },
            onError = { _, _ ->
                stickersSettled = true
                _panel.update { it.copy(stickersLoading = false) }
            },
        )
        // If auth is not ready, callbacks above never fire; retry at fixed interval until settled or max attempts
        viewModelScope.launch {
            delay(LIST_RETRY_DELAY_MS)
            if (stickersSettled) return@launch
            if (attempt < LIST_MAX_RETRY) attemptLoadStickers(attempt + 1)
            else _panel.update { it.copy(stickersLoading = false) }
        }
    }

    private fun registerDownloadCallback(sticker: Sticker) {
        sticker.setDownloadCallback(
            onDownload = { s, progress, success ->
                _panel.update { state ->
                    state.copy(stickers = state.stickers.map {
                        if (it.id == s.id) {
                            it.copy(downloading = !success, progress = progress, downloaded = success || it.downloaded)
                        } else it
                    })
                }
                // After download, SDK re-applies current sticker (StickerImpl.switchSticker),
                // which fires BeautyListener.onBeautyChanged; editor reprocesses from that, no explicit notify here.
            },
            onError = { s, e ->
                Toast.makeText(App.getContext(), App.getContext().getString(R.string.panel_sticker_download_failed, e.message ?: ""), Toast.LENGTH_SHORT).show()
                _panel.update { state ->
                    state.copy(stickers = state.stickers.map {
                        if (it.id == s.id) it.copy(downloading = false) else it
                    })
                }
            },
        )
    }

    override fun selectSticker(id: String?) {
        val sticker = BeautyManager.sticker()
        if (id == null) {
            sticker.setStickerType(BeautyStickerType.None)
            _panel.update { it.copy(selectedStickerId = null) }
            return
        }
        // Enable capability first; undownloaded assets download inside setStickerType and apply when ready
        sticker.apply {
            setEnable(true)
            setStickerType(BeautyStickerType.Remote(id))
        }
        _panel.update { it.copy(stickerEnabled = true, selectedStickerId = id) }
    }

    /**
     * Global reset for the editors' reset button: clear every capability via SDK `resetAll()` (each module's
     * `reset()`), then sync panel state from SDK readback.
     *
     * [hydrateFromSdk] cannot tell which item was highlighted, so the two UI-only selections are cleared
     * explicitly; capability enable switches are kept (SDK reset does not turn capabilities off).
     */
    fun resetAll() {
        BeautyManager.resetAll()
        _panel.update { it.copy(selectedFace = null, selectedColor = null) }
        hydrateFromSdk()
    }

    /**
     * On camera entry, fill UiState from SDK readback of each capability (KTD#5).
     *
     * With nav-compose, ViewModel scope is NavBackStackEntry — each deep link creates a new instance (default UiState),
     * while [BeautyManager] is a process singleton and effects persist.
     */
    fun hydrateFromSdk() {
        // Sync SDK readbacks on a background thread to avoid blocking first frame on main thread;
        // StateFlow.update is thread-safe; Compose still collects on main.
        viewModelScope.launch(Dispatchers.Default) { hydrateFromSdkInternal() }
    }

    private fun hydrateFromSdkInternal() {
        val face = BeautyManager.face()
        val faceLevels = BeautyConfig.faceOptions.associate { o -> o.type to face.getLevel(o.type) }
        _panel.update { it.copy(faceEnabled = face.isEnable(), faceLevels = faceLevels) }

        val filter = BeautyManager.filter()
        val currentFilter = filter.getFilter()
        _panel.update {
            it.copy(
                filterEnabled = filter.isEnable(),
                selectedFilterId = (currentFilter as? BeautyFilterType.Remote)?.id,
                filterIntensity = filter.getIntensity(currentFilter),
            )
        }

        val style = BeautyManager.style()
        val currentStyle = style.getStyle()
        _panel.update {
            it.copy(
                styleEnabled = style.isEnable(),
                selectedStyle = currentStyle,
                styleMakeupIntensity = style.getMakeupIntensity(currentStyle),
                styleFilterIntensity = style.getFilterIntensity(currentStyle),
            )
        }

        val effects = BeautyManager.effects()
        _panel.update { it.copy(effectsEnabled = effects.isEnable()) }

        val makeup = BeautyManager.makeup()
        // Per category (lip/blush/...), read selected sub-type from SDK; None when not applied;
        // read intensity only for real shades so panel highlight and slider match SDK state.
        val makeupSelected = mutableMapOf<MakeupMainType<*>, MakeupSubType>()
        val makeupLevels = mutableMapOf<MakeupMainType<*>, Float>()
        BeautyConfig.makeupCategories.forEach { category ->
            val sub = makeup.getSubType(category.mainType)
            makeupSelected[category.mainType] = sub
            if (!sub.isNone()) {
                makeupLevels[category.mainType] = makeup.getLevel(sub.toMakeupType())
            }
        }
        _panel.update {
            it.copy(
                makeupEnabled = makeup.isEnable(),
                makeupSelected = makeupSelected,
                makeupLevels = makeupLevels,
            )
        }

        val color = colorProvider()
        val colorLevels = BeautyConfig.colorOptions.associate { o -> o.type to color.getLevel(o.type) }
        _panel.update { it.copy(colorEnabled = color.isEnable(), colorLevels = colorLevels) }

        val virtual = virtualProvider()
        val currentVirtual = virtual.getVirtualType()
        _panel.update {
            it.copy(
                virtualEnabled = virtual.isEnable(),
                selectedVirtualId = matchVirtualOption(currentVirtual)?.id ?: it.selectedVirtualId,
                virtualBlurIntensity = (currentVirtual as? BeautyVirtualType.Blur)?.intensity
                    ?: it.virtualBlurIntensity,
            )
        }

        val sticker = BeautyManager.sticker()
        val stickerType = sticker.getStickerType()
        _panel.update {
            it.copy(
                stickerEnabled = sticker.isEnable(),
                selectedStickerId = (stickerType as? BeautyStickerType.Remote)?.id,
            )
        }
    }

    private fun matchVirtualOption(type: BeautyVirtualType): BeautyConfig.VirtualOption? = when (type) {
        is BeautyVirtualType.None -> BeautyConfig.builtinVirtualOptions.first()
        is BeautyVirtualType.Blur -> BeautyConfig.builtinVirtualOptions.firstOrNull { it.makeType(0f) is BeautyVirtualType.Blur }
        // Custom/VirtualSource equality is unreliable; cannot map back to an option — keep current selection
        is BeautyVirtualType.Custom -> null
    }

    companion object {
        private const val DEFAULT_MAKEUP_LEVEL = 0.6f

        /** Sticker / filter list retry interval and max attempts (wait for auth, ~8s self-heal). */
        private const val LIST_RETRY_DELAY_MS = 1000L
        private const val LIST_MAX_RETRY = 8
    }
}
