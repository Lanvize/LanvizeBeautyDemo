package com.lanvize.beauty.beauty

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import com.lanvize.beauty.BuildConfig
import com.lanvize.beauty.R
import com.qv.beauty.api.color.BeautyColorType
import com.qv.beauty.api.effects.BeautyEffectsType
import com.qv.beauty.api.face.BeautyFaceType
import com.qv.beauty.api.makeup.MakeupBlusherType
import com.qv.beauty.api.makeup.MakeupEyeLashType
import com.qv.beauty.api.makeup.MakeupEyeLineType
import com.qv.beauty.api.makeup.MakeupEyeShadowType
import com.qv.beauty.api.makeup.MakeupEyebrowType
import com.qv.beauty.api.makeup.MakeupLipstickType
import com.qv.beauty.api.makeup.MakeupMainType
import com.qv.beauty.api.makeup.MakeupSubType
import com.qv.beauty.api.virtual.BeautyVirtualType
import com.qv.beauty.api.virtual.VirtualSource
import com.qv.beauty.api.style.BeautyStyleType

/**
 * SDK integration config: AppId, beauty certificate, and panel option models (mapped from SDK enums).
 *
 * Certificate values are injected into `BuildConfig` via `local.properties` (or Gradle properties), not hardcoded:
 * ```
 * SDK_APP_ID=yourAppId
 * SDK_BEAUTY_CERT=yourBeautyCertificate
 * ```
 *
 * Data class field order: SDK type first, then display resources (`@StringRes`) and icons.
 * All labels use string resources; UI renders via `stringResource` for i18n.
 */
object BeautyConfig {
    val sdkAppId: String get() = BuildConfig.SDK_APP_ID
    val beautyCertificate: String get() = BuildConfig.SDK_BEAUTY_CERT

    /** Beauty capability tab (fine-grained; maps 1:1 to SDK sub-capabilities; state/wiring key only, not shown in UI). */
    enum class PanelTab {
        Face, Makeup, Style, Filter, Sticker, Effects, Color, Virtual,
    }

    /**
     * Bottom bar entries (design groups): each maps to one or more sub-tabs in the panel (see [subTabsOf]); grouping key only.
     * Face: Basic/Advanced; Makeup: single/style; Effects: sticker/effects/virtual bg; Filter: filter/color grading.
     */
    enum class PanelEntry {
        Face, Makeup, Filter, Effects, Color,
    }

    /**
     * Camera bottom toolbar (fixed 4 entries per camera-main design: Face / Makeup / Filter / Sticker+Effects).
     * Icons use `ic_detail_beauty_*` (white line art on dark bar); tap opens panel for [tab].
     */
    data class CameraTool(
        val tab: PanelTab,
        @StringRes val titleRes: Int,
        @param:DrawableRes val icon: Int,
    )

    val cameraTools: List<CameraTool> = listOf(
        CameraTool(PanelTab.Face, R.string.cfg_tab_face, R.drawable.ic_detail_beauty_face),
        CameraTool(PanelTab.Makeup, R.string.cfg_tab_makeup, R.drawable.ic_detail_beauty_style),
        CameraTool(PanelTab.Filter, R.string.cfg_tab_filter, R.drawable.ic_detail_beauty_filter),
        CameraTool(PanelTab.Effects, R.string.cfg_tab_effects, R.drawable.ic_detail_beauty_sticker),
    )

    /** In-panel sub-tab (switches content under the same entry). */
    enum class PanelSubTab(@StringRes val titleRes: Int) {
        FaceBasic(R.string.cfg_subtab_face_basic),
        FaceAdvanced(R.string.cfg_subtab_face_advanced),
        MakeupSingle(R.string.cfg_subtab_makeup_single),
        MakeupStyle(R.string.cfg_subtab_makeup_style),
        Filter(R.string.cfg_subtab_filter),
        Color(R.string.cfg_subtab_color),
        Sticker(R.string.cfg_subtab_sticker),
        Effects(R.string.cfg_subtab_effects),
        Virtual(R.string.cfg_subtab_virtual),
    }

    /** Resolve parent entry from a fine-grained tab (used to render sub-tabs when panel opens). */
    fun entryOf(tab: PanelTab): PanelEntry = when (tab) {
        PanelTab.Face -> PanelEntry.Face
        PanelTab.Makeup, PanelTab.Style -> PanelEntry.Makeup
        PanelTab.Filter -> PanelEntry.Filter
        PanelTab.Sticker, PanelTab.Effects, PanelTab.Virtual -> PanelEntry.Effects
        PanelTab.Color -> PanelEntry.Color
    }

    /** Sub-tab list per entry (empty = no sub-tabs). */
    fun subTabsOf(entry: PanelEntry): List<PanelSubTab> = when (entry) {
        PanelEntry.Face -> listOf(PanelSubTab.FaceBasic, PanelSubTab.FaceAdvanced)
        PanelEntry.Makeup -> listOf(PanelSubTab.MakeupSingle, PanelSubTab.MakeupStyle)
        PanelEntry.Effects -> listOf(PanelSubTab.Sticker, PanelSubTab.Effects, PanelSubTab.Virtual)
        PanelEntry.Filter, PanelEntry.Color -> listOf(PanelSubTab.Filter, PanelSubTab.Color)
    }

    /** Face beauty options with defaults; aligned with [com.qv.beauty.api.BeautyFaceConfig]. */
    data class FaceOption(
        val type: BeautyFaceType,
        @StringRes val nameRes: Int,
        val default: Float,
        @param:DrawableRes val icon: Int,
    )

    /** Style makeup options. */
    data class StyleOption(
        val type: BeautyStyleType,
        @StringRes val nameRes: Int,
        @param:DrawableRes val icon: Int,
    )

    /** Effects options. */
    data class EffectsOption(
        val type: BeautyEffectsType,
        @StringRes val nameRes: Int,
        @param:DrawableRes val icon: Int,
    )

    /**
     * Color grading options. Neutral values are not hardcoded here — defined by SDK [com.qv.beauty.api.BeautyColorConfig]
     * (temperature/exposure/saturation/brightness=0.5, contrast=0.25, rest=0); UI initial/reset reads via `getLevel`/`getConfig` in ViewModel.
     */
    data class ColorOption(
        val type: BeautyColorType,
        @StringRes val nameRes: Int,
        @param:DrawableRes val icon: Int,
    )

    /**
     * Virtual background option. Factory [makeType] builds [BeautyVirtualType] on demand (`Blur` must be rebuilt with current intensity;
     * `Custom`/`VirtualSource` are unreliable for equality). Selection highlight uses stable [id] (fixed string for built-ins,
     * persisted entry id for custom) instead of closure/Bitmap instance equality.
     *
     * Display name: built-ins use [nameRes] (`@StringRes`); custom items use runtime [name] when `nameRes=0`.
     *
     * Thumbnail: built-ins use [icon] (`@DrawableRes`, e.g. `ic_bg_*`/`ic_none`); custom items use [thumbFile]
     * (internal storage path, loaded by Coil). [filled]=true crops thumbnail to circle; false centers symbol icon
     * (e.g. None/add/edit). [deletable]=true for user custom items only; shows delete X in edit mode.
     */
    data class VirtualOption(
        val id: String,
        @StringRes val nameRes: Int = 0,
        val name: String = "",
        @param:DrawableRes val icon: Int? = null,
        val thumbFile: String? = null,
        val deletable: Boolean = false,
        val filled: Boolean = true,
        val makeType: (intensity: Float) -> BeautyVirtualType,
    )

    /** Stable id for the "None" option (off state / reset fallback). */
    const val virtualNoneId: String = "virtual_none"

    /** Single-point makeup sub-option (shade/style). */
    data class MakeupSubOption(
        val subType: MakeupSubType,
        @StringRes val nameRes: Int,
        @param:DrawableRes val icon: Int,
    )

    /** Single-point makeup category (lipstick/blush/...). */
    data class MakeupCategory(
        val mainType: MakeupMainType<*>,
        @StringRes val nameRes: Int,
        val options: List<MakeupSubOption>,
    )

    val faceOptions: List<FaceOption> = listOf(
        FaceOption(BeautyFaceType.Smooth, R.string.cfg_face_smooth, 0.3f, R.drawable.ic_beauty_smooth),
        FaceOption(BeautyFaceType.White, R.string.cfg_face_white, 0.2f, R.drawable.ic_beauty_white),
        FaceOption(BeautyFaceType.Ruddy, R.string.cfg_face_ruddy, 0f, R.drawable.ic_beauty_ruddy),
        FaceOption(BeautyFaceType.ThinFace, R.string.cfg_face_thin_face, 0f, R.drawable.ic_beauty_thin_face),
        FaceOption(BeautyFaceType.BigEye, R.string.cfg_face_big_eye, 0f, R.drawable.ic_beauty_bigeye),
        FaceOption(BeautyFaceType.EyeDistance, R.string.cfg_face_eye_distance, 0.5f, R.drawable.ic_beauty_eye_distance),
        FaceOption(BeautyFaceType.NarrowFace, R.string.cfg_face_narrow_face, 0.5f, R.drawable.ic_beauty_narrow_face),
        FaceOption(BeautyFaceType.ThinChin, R.string.cfg_face_thin_chin, 0.5f, R.drawable.ic_beauty_thin_chin),
        FaceOption(BeautyFaceType.ThinNose, R.string.cfg_face_thin_nose, 0.5f, R.drawable.ic_beauty_thin_nose),
        FaceOption(BeautyFaceType.LongNose, R.string.cfg_face_long_nose, 0.5f, R.drawable.ic_beauty_long_nose),
        FaceOption(BeautyFaceType.MouthSize, R.string.cfg_face_mouth_size, 0.5f, R.drawable.ic_beauty_mouth_size),
        FaceOption(BeautyFaceType.TeethWhitening, R.string.cfg_face_teeth_whitening, 0f, R.drawable.ic_beauty_teeth),
    )

    /** Face beauty "Basic" group (smooth/whiten/ruddy) per beauty-panel-face design. */
    val faceBasicOptions: List<FaceOption> = faceOptions.take(3)

    /** Face beauty "Advanced" group (clarity/thin face/big eyes/eye distance/narrow face/chin/nose/mouth/teeth). */
    val faceAdvancedOptions: List<FaceOption> = faceOptions.drop(3)

    val styleOptions: List<StyleOption> = listOf(
        StyleOption(BeautyStyleType.None, R.string.cfg_common_none, R.drawable.ic_none),
        StyleOption(BeautyStyleType.FairSkinned, R.string.cfg_style_fair_skinned, R.drawable.ic_beauty_white_skinned),
        StyleOption(BeautyStyleType.Sweet, R.string.cfg_style_sweet, R.drawable.ic_beauty_sweet),
        StyleOption(BeautyStyleType.Temperament, R.string.cfg_style_temperament, R.drawable.ic_beauty_temperament),
        StyleOption(BeautyStyleType.Flicker, R.string.cfg_style_flicker, R.drawable.ic_beauty_flicker),
        StyleOption(BeautyStyleType.PaleColored, R.string.cfg_style_pale_colored, R.drawable.ic_beauty_pale_colored),
        StyleOption(BeautyStyleType.SmokyEyes, R.string.cfg_style_smoky_eyes, R.drawable.ic_beauty_smoky_eyes),
    )

    val effectsOptions: List<EffectsOption> = listOf(
        EffectsOption(BeautyEffectsType.None, R.string.cfg_common_none, R.drawable.ic_none),
        EffectsOption(BeautyEffectsType.Mirror, R.string.cfg_effect_mirror, R.drawable.ic_effect_mirror),
        EffectsOption(BeautyEffectsType.SoulOut, R.string.cfg_effect_soul_out, R.drawable.ic_effect_soulout),
        EffectsOption(BeautyEffectsType.Shake, R.string.cfg_effect_shake, R.drawable.ic_effect_shake),
        EffectsOption(BeautyEffectsType.ShineWhite, R.string.cfg_effect_shine_white, R.drawable.ic_effect_shinewhite),
        EffectsOption(BeautyEffectsType.Glitch, R.string.cfg_effect_glitch, R.drawable.ic_effect_glitch),
        EffectsOption(BeautyEffectsType.Moire, R.string.cfg_effect_moire, R.drawable.ic_effect_moire),
        EffectsOption(BeautyEffectsType.Zoom, R.string.cfg_effect_zoom, R.drawable.ic_effect_zoom),
        EffectsOption(BeautyEffectsType.ZoomBlur, R.string.cfg_effect_zoom_blur, R.drawable.ic_effect_zoomblur),
        EffectsOption(BeautyEffectsType.Mosaic, R.string.cfg_effect_mosaic, R.drawable.ic_effect_mosaic),
        EffectsOption(BeautyEffectsType.Sketch, R.string.cfg_effect_sketch, R.drawable.ic_effect_sketch),
        EffectsOption(BeautyEffectsType.Toon, R.string.cfg_effect_toon, R.drawable.ic_effect_toon),
        EffectsOption(BeautyEffectsType.SmoothToon, R.string.cfg_effect_smooth_toon, R.drawable.ic_effect_smoothtoon),
        EffectsOption(BeautyEffectsType.EdgeDetection, R.string.cfg_effect_edge_detection, R.drawable.ic_effect_edgedetection),
        EffectsOption(BeautyEffectsType.SplitScreen3, R.string.cfg_effect_split3, R.drawable.ic_effect_screen3),
        EffectsOption(BeautyEffectsType.SplitScreen4, R.string.cfg_effect_split4, R.drawable.ic_effect_screen4),
        EffectsOption(BeautyEffectsType.SplitScreen6, R.string.cfg_effect_split6, R.drawable.ic_effect_screen6),
        EffectsOption(BeautyEffectsType.SplitScreen9, R.string.cfg_effect_split9, R.drawable.ic_effect_screen9),
        EffectsOption(BeautyEffectsType.Nostalgia, R.string.cfg_effect_nostalgia, R.drawable.ic_effect_nostalgia),
    )

    /** Ten color grading items (hue/tint/temperature/exposure/contrast/saturation/brightness/shadow/hierarchy/vignette). */
    val colorOptions: List<ColorOption> = listOf(
        ColorOption(BeautyColorType.ColorHue, R.string.cfg_color_hue, R.drawable.ic_hue),
        ColorOption(BeautyColorType.ColorTint, R.string.cfg_color_tint, R.drawable.ic_hue),
        ColorOption(BeautyColorType.ColorTemperature, R.string.cfg_color_temperature, R.drawable.ic_temperature),
        ColorOption(BeautyColorType.Exposure, R.string.cfg_color_exposure, R.drawable.ic_exposure),
        ColorOption(BeautyColorType.Contrast, R.string.cfg_color_contrast, R.drawable.ic_contrast),
        ColorOption(BeautyColorType.Saturation, R.string.cfg_color_saturation, R.drawable.ic_saturation),
        ColorOption(BeautyColorType.Brightness, R.string.cfg_color_brightness, R.drawable.ic_brightness),
        ColorOption(BeautyColorType.Shadow, R.string.cfg_color_shadow, R.drawable.ic_shadow),
        ColorOption(BeautyColorType.Vignette, R.string.cfg_color_vignette, R.drawable.ic_vignette),
    )

    /**
     * Built-in virtual background options: first "None" = off (only off path), then "Blur" (with intensity), then real backgrounds
     * (office/cafe/parlor/night via `VirtualSource.resourceCreate` + `img_bg_*`).
     * Merged at runtime with user custom entries (see `BeautyPanelUiState.virtualOptions`).
     */
    val builtinVirtualOptions: List<VirtualOption> = listOf(
        VirtualOption(virtualNoneId, nameRes = R.string.cfg_common_none, icon = R.drawable.ic_none, filled = false) { BeautyVirtualType.None },
        VirtualOption("virtual_blur", nameRes = R.string.cfg_virtual_blur, icon = R.drawable.ic_bg_blur) { intensity -> BeautyVirtualType.Blur(intensity) },
        VirtualOption("virtual_office", nameRes = R.string.cfg_virtual_office, icon = R.drawable.ic_bg_office) { BeautyVirtualType.Custom(VirtualSource.resourceCreate(R.drawable.img_bg_office)) },
        VirtualOption("virtual_cafe", nameRes = R.string.cfg_virtual_cafe, icon = R.drawable.ic_bg_cafe) { BeautyVirtualType.Custom(VirtualSource.resourceCreate(R.drawable.img_bg_cafe)) },
        VirtualOption("virtual_parlor", nameRes = R.string.cfg_virtual_parlor, icon = R.drawable.ic_bg_parlor) { BeautyVirtualType.Custom(VirtualSource.resourceCreate(R.drawable.img_bg_parlor)) },
        VirtualOption("virtual_night", nameRes = R.string.cfg_virtual_night, icon = R.drawable.ic_bg_night) { BeautyVirtualType.Custom(VirtualSource.resourceCreate(R.drawable.img_bg_night)) },
    )

    val makeupCategories: List<MakeupCategory> = listOf(
        MakeupCategory(MakeupMainType.Lipstick, R.string.cfg_makeup_cat_lipstick, listOf(
            MakeupSubOption(MakeupLipstickType.None, R.string.cfg_common_none, R.drawable.ic_none),
            MakeupSubOption(MakeupLipstickType.RoseBean, R.string.cfg_makeup_sub_rose_bean, R.drawable.ic_lipstick_rosebean),
            MakeupSubOption(MakeupLipstickType.Coral, R.string.cfg_makeup_sub_coral, R.drawable.ic_lipstick_coral),
            MakeupSubOption(MakeupLipstickType.VelvetRed, R.string.cfg_makeup_sub_velvet_red, R.drawable.ic_lipstick_velvetred),
            MakeupSubOption(MakeupLipstickType.SweetOrange, R.string.cfg_makeup_sub_sweet_orange, R.drawable.ic_lipstick_sweetorange),
            MakeupSubOption(MakeupLipstickType.RustRed, R.string.cfg_makeup_sub_rust_red, R.drawable.ic_lipstick_rustred),
        )),
        MakeupCategory(MakeupMainType.Blusher, R.string.cfg_makeup_cat_blusher, listOf(
            MakeupSubOption(MakeupBlusherType.None, R.string.cfg_common_none, R.drawable.ic_none),
            MakeupSubOption(MakeupBlusherType.ApricotPink, R.string.cfg_makeup_sub_apricot_pink, R.drawable.ic_blusher_apricotpink),
            MakeupSubOption(MakeupBlusherType.MilkOrange, R.string.cfg_makeup_sub_milk_orange, R.drawable.ic_blusher_milkorange),
            MakeupSubOption(MakeupBlusherType.Peach, R.string.cfg_makeup_sub_peach, R.drawable.ic_blusher_peach),
            MakeupSubOption(MakeupBlusherType.Tipsy, R.string.cfg_makeup_sub_tipsy, R.drawable.ic_blusher_tipsy),
            MakeupSubOption(MakeupBlusherType.SweetOrange, R.string.cfg_makeup_sub_sweet_orange, R.drawable.ic_blusher_sweetorange),
        )),
        MakeupCategory(MakeupMainType.Eyebrow, R.string.cfg_makeup_cat_eyebrow, listOf(
            MakeupSubOption(MakeupEyebrowType.None, R.string.cfg_common_none, R.drawable.ic_none),
            MakeupSubOption(MakeupEyebrowType.Natural, R.string.cfg_makeup_sub_eyebrow_natural, R.drawable.ic_eyebrow_natural),
            MakeupSubOption(MakeupEyebrowType.ThickFlat, R.string.cfg_makeup_sub_eyebrow_thick_flat, R.drawable.ic_eyebrow_thickflat),
            MakeupSubOption(MakeupEyebrowType.DownTail, R.string.cfg_makeup_sub_eyebrow_down_tail, R.drawable.ic_eyebrow_downtail),
            MakeupSubOption(MakeupEyebrowType.Distant, R.string.cfg_makeup_sub_eyebrow_distant, R.drawable.ic_eyebrow_distant),
            MakeupSubOption(MakeupEyebrowType.Sword, R.string.cfg_makeup_sub_eyebrow_sword, R.drawable.ic_eyebrow_sword),
            MakeupSubOption(MakeupEyebrowType.Feather, R.string.cfg_makeup_sub_eyebrow_feather, R.drawable.ic_eyebrow_feather),
        )),
        MakeupCategory(MakeupMainType.EyeLine, R.string.cfg_makeup_cat_eyeline, listOf(
            MakeupSubOption(MakeupEyeLineType.None, R.string.cfg_common_none, R.drawable.ic_none),
            MakeupSubOption(MakeupEyeLineType.Natural, R.string.cfg_makeup_sub_eyeline_natural, R.drawable.ic_eyeline_natural),
            MakeupSubOption(MakeupEyeLineType.Playful, R.string.cfg_makeup_sub_eyeline_playful, R.drawable.ic_eyeline_playful),
            MakeupSubOption(MakeupEyeLineType.Sly, R.string.cfg_makeup_sub_eyeline_sly, R.drawable.ic_eyeline_sly),
            MakeupSubOption(MakeupEyeLineType.Elegant, R.string.cfg_makeup_sub_eyeline_elegant, R.drawable.ic_eyeline_elegant),
            MakeupSubOption(MakeupEyeLineType.Wild, R.string.cfg_makeup_sub_eyeline_wild, R.drawable.ic_eyeline_wild),
            MakeupSubOption(MakeupEyeLineType.ShadowPlume, R.string.cfg_makeup_sub_eyeline_shadow_plume, R.drawable.ic_eyeline_shadowplume),
        )),
        MakeupCategory(MakeupMainType.EyeShadow, R.string.cfg_makeup_cat_eyeshadow, listOf(
            MakeupSubOption(MakeupEyeShadowType.None, R.string.cfg_common_none, R.drawable.ic_none),
            MakeupSubOption(MakeupEyeShadowType.MistPink, R.string.cfg_makeup_sub_shadow_mist_pink, R.drawable.ic_eyeshadow_mistpink),
            MakeupSubOption(MakeupEyeShadowType.MochaBrown, R.string.cfg_makeup_sub_shadow_mocha_brown, R.drawable.ic_eyeshadow_mochabrown),
            MakeupSubOption(MakeupEyeShadowType.GlowHoney, R.string.cfg_makeup_sub_shadow_glow_honey, R.drawable.ic_eyeshadow_glowhoney),
            MakeupSubOption(MakeupEyeShadowType.WarmTea, R.string.cfg_makeup_sub_shadow_warm_tea, R.drawable.ic_eyeshadow_warmtea),
            MakeupSubOption(MakeupEyeShadowType.EnergyOrange, R.string.cfg_makeup_sub_shadow_energy_orange, R.drawable.ic_eyeshadow_energyorange),
            MakeupSubOption(MakeupEyeShadowType.Violet, R.string.cfg_makeup_sub_shadow_violet, R.drawable.ic_eyeshadow_violet),
            MakeupSubOption(MakeupEyeShadowType.DelicateRose, R.string.cfg_makeup_sub_shadow_delicate_rose, R.drawable.ic_eyeshadow_delicaterose),
        )),
        MakeupCategory(MakeupMainType.EyeLash, R.string.cfg_makeup_cat_eyelash, listOf(
            MakeupSubOption(MakeupEyeLashType.None, R.string.cfg_common_none, R.drawable.ic_none),
            MakeupSubOption(MakeupEyeLashType.Natural, R.string.cfg_makeup_sub_lash_natural, R.drawable.ic_eyelash_natural),
            MakeupSubOption(MakeupEyeLashType.Gentle, R.string.cfg_makeup_sub_lash_gentle, R.drawable.ic_eyelash_gentle),
            MakeupSubOption(MakeupEyeLashType.Curled, R.string.cfg_makeup_sub_lash_curled, R.drawable.ic_eyelash_curled),
            MakeupSubOption(MakeupEyeLashType.Long, R.string.cfg_makeup_sub_lash_long, R.drawable.ic_eyelash_long),
            MakeupSubOption(MakeupEyeLashType.Dense, R.string.cfg_makeup_sub_lash_dense, R.drawable.ic_eyelash_dense),
        )),
    )
}
