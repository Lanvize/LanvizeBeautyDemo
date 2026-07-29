package com.lanvize.beauty.ui.home

import com.lanvize.beauty.beauty.BeautyConfig
import com.qv.beauty.api.style.BeautyStyleType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeContentTest {

    @Test
    fun `grid has 8 items with sticker at 5th position deep-linking to sticker panel`() {
        assertEquals(8, HomeContent.gridItems.size)
        val fifth = HomeContent.gridItems[4]
        assertEquals(BeautyConfig.PanelTab.Sticker, fifth.panel)
    }

    @Test
    fun `grid order matches design`() {
        val expected = listOf(
            BeautyConfig.PanelTab.Face,
            BeautyConfig.PanelTab.Makeup,
            BeautyConfig.PanelTab.Style,
            BeautyConfig.PanelTab.Filter,
            BeautyConfig.PanelTab.Sticker,
            BeautyConfig.PanelTab.Effects,
            BeautyConfig.PanelTab.Color,
            BeautyConfig.PanelTab.Virtual,
        )
        assertEquals(expected, HomeContent.gridItems.map { it.panel })
    }

    @Test
    fun `all grid items deep-link to valid panels`() {
        val panels = HomeContent.gridItems.mapNotNull { it.panel }
        assertTrue(panels.contains(BeautyConfig.PanelTab.Color))
        assertTrue(panels.contains(BeautyConfig.PanelTab.Virtual))
        assertTrue(panels.contains(BeautyConfig.PanelTab.Sticker))
        // All 8 grid items deep-link
        assertEquals(8, panels.size)
    }

    @Test
    fun `style entries are non-empty, exclude None, and map to styleOptions`() {
        assertTrue(HomeContent.styleEntries.isNotEmpty())
        HomeContent.styleEntries.forEach { entry ->
            assertTrue("should not contain None", entry.type != BeautyStyleType.None)
            assertTrue(
                "type ${entry.type} should exist in styleOptions",
                BeautyConfig.styleOptions.any { it.type == entry.type },
            )
        }
    }

    @Test
    fun `style entries only expose the curated home subset`() {
        assertEquals(
            listOf(
                BeautyStyleType.FairSkinned,
                BeautyStyleType.Sweet,
                BeautyStyleType.Temperament,
                BeautyStyleType.PaleColored,
            ),
            HomeContent.styleEntries.map { it.type },
        )
    }
}
