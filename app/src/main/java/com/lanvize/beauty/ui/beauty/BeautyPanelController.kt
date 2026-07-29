package com.lanvize.beauty.ui.beauty

import android.content.Context
import android.net.Uri
import com.lanvize.beauty.beauty.BeautyConfig
import com.qv.beauty.api.color.BeautyColorType
import com.qv.beauty.api.effects.BeautyEffectsType
import com.qv.beauty.api.face.BeautyFaceType
import com.qv.beauty.api.makeup.MakeupMainType
import com.qv.beauty.api.makeup.MakeupSubType
import com.qv.beauty.api.style.BeautyStyleType
import kotlinx.coroutines.flow.StateFlow

/**
 * Beauty panel host: narrows [BeautyPanelSheet] / [BeautyPanelItems] dependency on a concrete ViewModel
 * so camera ([com.lanvize.beauty.ui.camera.BeautyCameraViewModel]) and editor
 * ([com.lanvize.beauty.ui.editor.PhotoEditorViewModel]) share the same panel UI and state model.
 *
 * Signatures match the existing camera ViewModel (no behavior change): camera set* applies to preview immediately;
 * editor set* additionally triggers throttled static-image reprocess.
 */
interface BeautyPanelController {

    /** Panel UI state. */
    val panel: StateFlow<BeautyPanelUiState>

    // ---- Panel visibility / Tab ----
    fun openPanel(tab: BeautyConfig.PanelTab)
    fun closePanel()
    fun selectTab(tab: BeautyConfig.PanelTab)

    // ---- Face ----
    fun setFaceEnabled(enabled: Boolean)
    fun selectFace(type: BeautyFaceType)
    fun setFaceLevel(value: Float)
    fun resetFace()

    // ---- Filter ---- (same shape as stickers: network assets, async list, auto-download on select)
    fun setFilterEnabled(enabled: Boolean)
    /** Fetch filter list (local cache + network refresh). Idempotent; call when entering filter tab. */
    fun loadFilters()
    /** Select filter ([id] null = None / clear). SDK auto-downloads missing assets before apply. */
    fun selectFilter(id: String?)
    fun setFilterIntensity(value: Float)

    // ---- Style ----
    fun setStyleEnabled(enabled: Boolean)
    fun selectStyle(type: BeautyStyleType)
    fun setStyleMakeupIntensity(value: Float)
    fun setStyleFilterIntensity(value: Float)

    // ---- Effects ----
    fun setEffectsEnabled(enabled: Boolean)
    fun selectEffects(type: BeautyEffectsType)

    // ---- Makeup ----
    fun setMakeupEnabled(enabled: Boolean)
    fun selectMakeupCategory(mainType: MakeupMainType<*>)
    fun selectMakeupSub(mainType: MakeupMainType<*>, subType: MakeupSubType)
    fun setMakeupLevel(value: Float)
    fun resetMakeup()

    // ---- Color ----
    fun setColorEnabled(enabled: Boolean)
    fun selectColor(type: BeautyColorType)
    fun setColorLevel(value: Float)
    fun resetColor()

    // ---- Virtual background ----
    /** Header toggle: off disables virtual background; on re-applies current selection. */
    fun setVirtualEnabled(enabled: Boolean)
    fun selectVirtual(option: BeautyConfig.VirtualOption)
    fun setVirtualBlurIntensity(value: Float)
    /** Load user custom virtual backgrounds (local persistence) and merge with built-ins. Idempotent on tab enter. */
    fun loadCustomVirtuals(context: Context)
    /** Add custom virtual background: copy [uri] to internal storage, add to list, auto-select. */
    fun addCustomVirtual(context: Context, uri: Uri)
    /** Remove a custom virtual background ([BeautyConfig.VirtualOption.deletable] only). */
    fun removeCustomVirtual(context: Context, option: BeautyConfig.VirtualOption)

    // ---- Sticker ----
    fun setStickerEnabled(enabled: Boolean)
    /** Fetch sticker list (local cache + network refresh). Idempotent; call when entering sticker tab. */
    fun loadStickers()
    /** Select sticker ([id] null = None / clear). SDK auto-downloads missing assets before apply. */
    fun selectSticker(id: String?)
}
