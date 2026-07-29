package com.lanvize.beauty.beauty

import com.qv.beauty.api.effects.BeautyEffectsType
import com.qv.beauty.api.face.BeautyFaceType
import com.qv.beauty.api.style.BeautyStyleType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BeautyConfigTest {

    @Test
    fun `all panel option lists are non-empty`() {
        assertTrue(BeautyConfig.faceOptions.isNotEmpty())
        assertTrue(BeautyConfig.styleOptions.isNotEmpty())
        assertTrue(BeautyConfig.effectsOptions.isNotEmpty())
        assertTrue(BeautyConfig.makeupCategories.isNotEmpty())
        BeautyConfig.makeupCategories.forEach { assertTrue(it.options.isNotEmpty()) }
    }

    @Test
    fun `face defaults match SDK semantics`() {
        val defaults = BeautyConfig.faceOptions.associate { it.type to it.default }
        assertEquals(0.3f, defaults[BeautyFaceType.Smooth])
        assertEquals(0.2f, defaults[BeautyFaceType.White])
        assertEquals(0.5f, defaults[BeautyFaceType.EyeDistance])
        assertEquals(0.5f, defaults[BeautyFaceType.NarrowFace])
        assertEquals(0f, defaults[BeautyFaceType.ThinFace])
    }

    @Test
    fun `style effects lists start with None`() {
        assertEquals(BeautyStyleType.None, BeautyConfig.styleOptions.first().type)
        assertEquals(BeautyEffectsType.None, BeautyConfig.effectsOptions.first().type)
    }

    @Test
    fun `every makeup category first option is a None subtype`() {
        BeautyConfig.makeupCategories.forEach { category ->
            assertTrue(
                "category ${category.mainType} should start with None",
                category.options.first().subType.isNone()
            )
        }
    }
}
