package com.lanvize.beauty.ui.beauty

import com.lanvize.beauty.beauty.BeautyConfig
import com.qv.beauty.api.color.BeautyColorType
import com.qv.beauty.api.effects.BeautyEffectsType
import com.qv.beauty.api.face.BeautyFaceType
import com.qv.beauty.api.makeup.MakeupMainType
import com.qv.beauty.api.makeup.MakeupSubType
import com.qv.beauty.api.style.BeautyStyleType

/**
 * Sticker UI model (maps SDK [com.qv.beauty.api.Sticker]).
 *
 * [thumb] is remote thumbnail URL (Coil async load); [downloading]/[progress] reflect asset download;
 * [downloaded] is local readiness. SDK auto-downloads on select; effect applies after download completes.
 */
data class StickerUi(
    val id: String,
    val name: String,
    val thumb: String,
    val downloading: Boolean = false,
    val progress: Int = 0,
    val downloaded: Boolean = false,
)

/**
 * Filter UI model (maps SDK [com.qv.beauty.api.Filter]).
 *
 * Same shape as [StickerUi]: network asset, async list, remote thumb, SDK auto-download on select.
 */
data class FilterUi(
    val id: String,
    val name: String,
    val thumb: String,
    val downloading: Boolean = false,
    val progress: Int = 0,
    val downloaded: Boolean = false,
)

/**
 * Beauty panel UI state: visibility, current tab, and per-capability enable / selection / intensity.
 */
data class BeautyPanelUiState(
    val visible: Boolean = false,
    val tab: BeautyConfig.PanelTab = BeautyConfig.PanelTab.Face,

    // Face
    val faceEnabled: Boolean = true,
    val selectedFace: BeautyFaceType? = null,
    val faceLevels: Map<BeautyFaceType, Float> =
        BeautyConfig.faceOptions.associate { it.type to it.default },

    // Filter: async list (like stickers); selectedFilterId null = None
    val filterEnabled: Boolean = true,
    val filtersLoading: Boolean = false,
    val filters: List<FilterUi> = emptyList(),
    val selectedFilterId: String? = null,
    val filterIntensity: Float = 1f,

    // Style
    val styleEnabled: Boolean = true,
    val selectedStyle: BeautyStyleType = BeautyStyleType.None,
    val styleMakeupIntensity: Float = 0.6f,
    val styleFilterIntensity: Float = 0.6f,

    // Effects
    val effectsEnabled: Boolean = true,
    val selectedEffects: BeautyEffectsType = BeautyEffectsType.None,

    // Makeup
    val makeupEnabled: Boolean = true,
    val makeupMainType: MakeupMainType<*> = MakeupMainType.Lipstick,
    val makeupSelected: Map<MakeupMainType<*>, MakeupSubType> = emptyMap(),
    val makeupLevels: Map<MakeupMainType<*>, Float> = emptyMap(),

    // Color: neutral != 0; initial values hydrated from SDK on panel open, not in default constructor
    val colorEnabled: Boolean = true,
    val selectedColor: BeautyColorType? = null,
    val colorLevels: Map<BeautyColorType, Float> = emptyMap(),

    // Virtual background: header toggle + options (built-in + custom); stable id for selection (default None)
    val virtualEnabled: Boolean = false,
    val virtualOptions: List<BeautyConfig.VirtualOption> = BeautyConfig.builtinVirtualOptions,
    val selectedVirtualId: String = BeautyConfig.virtualNoneId,
    val virtualBlurIntensity: Float = 0.3f,

    // Sticker: async list (default off); selectedStickerId null = None
    val stickerEnabled: Boolean = false,
    val stickersLoading: Boolean = false,
    val stickers: List<StickerUi> = emptyList(),
    val selectedStickerId: String? = null,
) {
    /** Intensity of the selected face item (0 when none selected). */
    val selectedFaceLevel: Float
        get() = selectedFace?.let { faceLevels[it] } ?: 0f

    /** Intensity of the selected color item (0 when none selected). */
    val selectedColorLevel: Float
        get() = selectedColor?.let { colorLevels[it] } ?: 0f

    /** Selected virtual background (lookup by [selectedVirtualId]; falls back to first None option). */
    val selectedVirtual: BeautyConfig.VirtualOption
        get() = virtualOptions.firstOrNull { it.id == selectedVirtualId } ?: virtualOptions.first()
}
