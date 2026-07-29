package com.lanvize.beauty.ui.home

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import com.lanvize.beauty.R
import com.lanvize.beauty.beauty.BeautyConfig
import com.qv.beauty.api.style.BeautyStyleType

/**
 * Home screen content data (hard-coded for this phase): 8-grid items and a horizontal style-makeup section.
 *
 * Grid render order follows the design: Face / Single makeup / Full style / Filter / Sticker / Effects / Color / Virtual background.
 * Every grid item deep-links to the matching camera panel. Display names use `@StringRes`; UI renders them with `stringResource`.
 */
object HomeContent {

    /**
     * Grid item. Non-null [panel] deep-links to the matching camera panel (all items deep-link today).
     * [icon] is the grid icon from design assets (project res). Non-null [badgeRes] shows a top-right badge.
     */
    data class GridItem(
        @StringRes val nameRes: Int,
        val panel: BeautyConfig.PanelTab?,
        @param:DrawableRes val icon: Int,
        @StringRes val badgeRes: Int? = null,
    )

    /** Horizontal style-makeup entry: reuses style enum and icons from the camera style panel. */
    data class StyleEntry(
        @StringRes val nameRes: Int,
        val type: BeautyStyleType,
        @param:DrawableRes val icon: Int,
    )

    val gridItems: List<GridItem> = listOf(
        GridItem(R.string.home_grid_face, BeautyConfig.PanelTab.Face, R.drawable.ic_home_beauty_face, badgeRes = R.string.home_badge_new),
        GridItem(R.string.home_grid_makeup_single, BeautyConfig.PanelTab.Makeup, R.drawable.ic_home_beauty_makeup),
        GridItem(R.string.home_grid_style, BeautyConfig.PanelTab.Style, R.drawable.ic_home_beauty_style, badgeRes = R.string.home_badge_new),
        GridItem(R.string.home_grid_filter, BeautyConfig.PanelTab.Filter, R.drawable.ic_home_beauty_filter),
        GridItem(R.string.home_grid_sticker, BeautyConfig.PanelTab.Sticker, R.drawable.ic_home_beauty_sticker),
        GridItem(R.string.home_grid_effects, BeautyConfig.PanelTab.Effects, R.drawable.ic_home_beauty_effect),
        GridItem(R.string.home_grid_color, BeautyConfig.PanelTab.Color, R.drawable.ic_home_beauty_color),
        GridItem(R.string.home_grid_virtual, BeautyConfig.PanelTab.Virtual, R.drawable.ic_home_beauty_virtual),
    )

    /** Style-makeup subset shown on home (design picks: FairSkinned / Sweet / Temperament / PaleColored). */
    private val homeStyleTypes = listOf(
        BeautyStyleType.FairSkinned, BeautyStyleType.Sweet,
        BeautyStyleType.Temperament, BeautyStyleType.PaleColored,
    )

    /** Style-makeup entries from [BeautyConfig.styleOptions], filtered to [homeStyleTypes]. */
    val styleEntries: List<StyleEntry> = BeautyConfig.styleOptions
        .filter { !it.type.isNone() && it.type in homeStyleTypes }
        .map { StyleEntry(it.nameRes, it.type, it.icon) }

    /** Fun-sticker item: [image] is a design sample thumbnail (project res). Tap deep-links to the camera sticker panel. */
    data class FunSticker(
        @StringRes val nameRes: Int,
        @param:DrawableRes val image: Int,
    )

    /** Horizontal fun-sticker section. */
    val funStickers: List<FunSticker> = listOf(
        FunSticker(R.string.home_sticker_christmas_hat, R.drawable.pic_christmas_hat),
        FunSticker(R.string.home_sticker_butterfly, R.drawable.pic_butterfly),
        FunSticker(R.string.home_sticker_little_devil, R.drawable.pic_koakuma),
        FunSticker(R.string.home_sticker_dance_hostess, R.drawable.pic_dance_hostess),
    )
}
