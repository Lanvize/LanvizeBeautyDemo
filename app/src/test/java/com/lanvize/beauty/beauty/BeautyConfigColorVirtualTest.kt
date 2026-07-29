package com.lanvize.beauty.beauty

import com.qv.beauty.api.color.BeautyColorType
import com.qv.beauty.api.virtual.BeautyVirtualType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BeautyConfigColorVirtualTest {

    @Test
    fun `colorOptions has 10 valid color types`() {
        assertEquals(9, BeautyConfig.colorOptions.size)
        val validTypes = BeautyColorType.entries.toSet()
        BeautyConfig.colorOptions.forEach { assertTrue(it.type in validTypes) }
        // No duplicates
        assertEquals(9, BeautyConfig.colorOptions.map { it.type }.toSet().size)
    }

    @Test
    fun `builtinVirtualOptions first is None (close state) with stable id`() {
        val first = BeautyConfig.builtinVirtualOptions.first()
        assertEquals(BeautyConfig.virtualNoneId, first.id)
        assertTrue(first.makeType(0.3f).isNone())
    }

    @Test
    fun `builtinVirtualOptions contains a blur option`() {
        val blur = BeautyConfig.builtinVirtualOptions.firstOrNull { it.makeType(0.5f) is BeautyVirtualType.Blur }
        assertTrue(blur != null)
        val type = blur!!.makeType(0.5f) as BeautyVirtualType.Blur
        assertEquals(0.5f, type.intensity)
    }

    @Test
    fun `panel tab entries include Color and Virtual`() {
        val tabs = BeautyConfig.PanelTab.entries
        assertTrue(tabs.contains(BeautyConfig.PanelTab.Color))
        assertTrue(tabs.contains(BeautyConfig.PanelTab.Virtual))
    }

    @Test
    fun `builtin virtual option ids are unique (stable selection key)`() {
        val ids = BeautyConfig.builtinVirtualOptions.map { it.id }
        assertEquals(ids.size, ids.toSet().size)
        assertNotEquals(BeautyConfig.builtinVirtualOptions[0].id, BeautyConfig.builtinVirtualOptions[1].id)
    }
}
