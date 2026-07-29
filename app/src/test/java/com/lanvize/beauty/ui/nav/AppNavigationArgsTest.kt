package com.lanvize.beauty.ui.nav

import com.lanvize.beauty.beauty.BeautyConfig
import com.qv.beauty.api.style.BeautyStyleType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AppNavigationArgsTest {

    @Test
    fun `parsePanelArg resolves valid enum name`() {
        assertEquals(BeautyConfig.PanelTab.Color, parsePanelArg("Color"))
        assertEquals(BeautyConfig.PanelTab.Style, parsePanelArg("Style"))
    }

    @Test
    fun `parsePanelArg returns null for invalid or blank`() {
        assertNull(parsePanelArg("xxx"))
        assertNull(parsePanelArg(""))
        assertNull(parsePanelArg(null))
    }

    @Test
    fun `parseStyleArg resolves enum name to style type`() {
        assertEquals(BeautyStyleType.Sweet, parseStyleArg("Sweet"))
    }

    @Test
    fun `parseStyleArg returns null for invalid or blank`() {
        assertNull(parseStyleArg("NotAStyle"))
        assertNull(parseStyleArg(""))
        assertNull(parseStyleArg(null))
    }

    @Test
    fun `camera route builder encodes params`() {
        assertEquals("camera", Routes.camera())
        assertEquals("camera?panel=Color", Routes.camera(panel = BeautyConfig.PanelTab.Color))
        assertEquals(
            "camera?panel=Style&style=Sweet",
            Routes.camera(panel = BeautyConfig.PanelTab.Style, style = BeautyStyleType.Sweet),
        )
    }
}
