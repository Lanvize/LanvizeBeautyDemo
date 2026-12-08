package com.lanvize.beauty.ui.camera

import com.lanvize.beauty.beauty.BeautyConfig
import com.qv.beauty.api.color.BeautyColor
import com.qv.beauty.api.color.BeautyColorConfig
import com.qv.beauty.api.color.BeautyColorType
import com.qv.beauty.api.common.BeautyModule
import com.qv.beauty.api.common.BeautyParam
import com.qv.beauty.api.virtual.BeautyVirtual
import com.qv.beauty.api.virtual.BeautyVirtualType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Fake [BeautyColor] that records calls; getLevel returns preset values. */
private class FakeBeautyColor(
    private val levels: MutableMap<BeautyColorType, Float> = mutableMapOf(),
) : BeautyColor {
    val setLevelCalls = mutableListOf<Pair<BeautyColorType, Float>>()
    var resetCount = 0
    private var enabled = false

    fun preset(type: BeautyColorType, value: Float) { levels[type] = value }

    // Reset via reset() (matches production resetColor); only counts calls, does not change preset levels
    private val config = object : BeautyColorConfig() {
        override fun getParam(type: BeautyColorType): BeautyParam<BeautyColorType> =
            throw NotImplementedError("unused in tests")
        override fun getDefaultValue(type: BeautyColorType): Float = 0f
        override fun getCurrentValue(type: BeautyColorType): Float = levels[type] ?: 0f
        override fun updateDefaultValue(type: BeautyColorType, defaultValue: Float) {}
        override fun updateCurrentValue(type: BeautyColorType, currentValue: Float) {}
        override fun updateValue(type: BeautyColorType, defaultValue: Float, currentValue: Float) {}
        override fun reset(type: BeautyColorType) {}
        override fun resetAll() { resetCount++ }
    }

    override fun setLevel(type: BeautyColorType, value: Float) {
        setLevelCalls += type to value
        levels[type] = value
    }
    override fun getLevel(type: BeautyColorType): Float = levels[type] ?: 0f
    override fun getConfig(): BeautyColorConfig = config
    override fun reset() { config.resetAll() }
    override val module = BeautyModule.BeautyColor
    override fun isAllowed(): Boolean = true
    override fun allowedTypes(): Set<BeautyColorType> = BeautyColorType.entries.toSet()
    override fun isAllowedType(type: BeautyColorType): Boolean = true
    override fun setEnable(enable: Boolean, onSuccess: (() -> Unit)?, onError: ((code: Int, desc: String) -> Unit)?) {
        enabled = enable
        onSuccess?.invoke()
    }
    override fun isEnable(): Boolean = enabled
}

private class FakeBeautyVirtual : BeautyVirtual {
    val setTypeCalls = mutableListOf<BeautyVirtualType>()
    private var enabled = false
    private var current: BeautyVirtualType = BeautyVirtualType.None

    override fun setVirtualType(type: BeautyVirtualType) { setTypeCalls += type; current = type }
    override fun getVirtualType(): BeautyVirtualType = current
    override fun reset() { setVirtualType(BeautyVirtualType.None) }
    override val module = BeautyModule.BeautyVirtual
    override fun isAllowed(): Boolean = true
    override fun allowBlur(): Boolean = true
    override fun allowCustom(): Boolean = true
    override fun setEnable(enable: Boolean, onSuccess: (() -> Unit)?, onError: ((code: Int, desc: String) -> Unit)?) {
        enabled = enable
        if (enable) setVirtualType(current) else setVirtualType(BeautyVirtualType.None)
        onSuccess?.invoke()
    }
    override fun isEnable(): Boolean = enabled
}

class BeautyCameraViewModelColorVirtualTest {

    private fun vmWith(
        color: BeautyColor = FakeBeautyColor(),
        virtual: BeautyVirtual = FakeBeautyVirtual(),
    ) = BeautyCameraViewModel({ color }, { virtual })

    @Test
    fun `setColorLevel dispatches to selected type only`() {
        val fake = FakeBeautyColor()
        val vm = vmWith(color = fake)

        vm.selectColor(BeautyColorType.Exposure)
        vm.setColorLevel(0.7f)

        assertEquals(1, fake.setLevelCalls.size)
        assertEquals(BeautyColorType.Exposure to 0.7f, fake.setLevelCalls.last())

        // After switching items, the previous one no longer receives setLevel
        vm.selectColor(BeautyColorType.Contrast)
        vm.setColorLevel(0.4f)
        assertEquals(BeautyColorType.Contrast to 0.4f, fake.setLevelCalls.last())
        assertTrue(fake.setLevelCalls.none { it.first == BeautyColorType.Exposure && it.second == 0.4f })
    }

    @Test
    fun `selectColor initial level reads from getLevel (neutral non-zero)`() {
        val fake = FakeBeautyColor().apply { preset(BeautyColorType.Contrast, 0.25f) }
        val vm = vmWith(color = fake)

        vm.selectColor(BeautyColorType.Contrast)

        assertEquals(0.25f, vm.panel.value.selectedColorLevel)
        assertEquals(0.25f, vm.panel.value.colorLevels[BeautyColorType.Contrast])
    }

    @Test
    fun `resetColor calls reset and re-reads levels from sdk`() {
        val fake = FakeBeautyColor().apply {
            preset(BeautyColorType.Saturation, 0.5f)
            preset(BeautyColorType.Contrast, 0.25f)
        }
        val vm = vmWith(color = fake)

        vm.selectColor(BeautyColorType.Saturation)
        vm.resetColor()

        assertEquals(1, fake.resetCount)
        assertNull(vm.panel.value.selectedColor)
        assertEquals(0.5f, vm.panel.value.colorLevels[BeautyColorType.Saturation])
        assertEquals(0.25f, vm.panel.value.colorLevels[BeautyColorType.Contrast])
    }

    @Test
    fun `color level boundaries 0 and 1 are dispatched`() {
        val fake = FakeBeautyColor()
        val vm = vmWith(color = fake)
        vm.selectColor(BeautyColorType.Brightness)

        vm.setColorLevel(0f)
        vm.setColorLevel(1f)

        assertTrue(fake.setLevelCalls.contains(BeautyColorType.Brightness to 0f))
        assertTrue(fake.setLevelCalls.contains(BeautyColorType.Brightness to 1f))
    }

    @Test
    fun `select blur option dispatches Blur with current intensity and enables`() {
        val fake = FakeBeautyVirtual()
        val vm = vmWith(virtual = fake)
        val blurOption = BeautyConfig.builtinVirtualOptions.first { it.makeType(0f) is BeautyVirtualType.Blur }

        vm.selectVirtual(blurOption)

        val last = fake.setTypeCalls.last()
        assertTrue(last is BeautyVirtualType.Blur)
        assertEquals(0.3f, (last as BeautyVirtualType.Blur).intensity)
        assertEquals(blurOption.id, vm.panel.value.selectedVirtualId)
        // Selecting any non-None option turns the switch on
        assertTrue(vm.panel.value.virtualEnabled)
    }

    @Test
    fun `select none option clears background and turns switch on`() {
        val fake = FakeBeautyVirtual()
        val vm = vmWith(virtual = fake)
        val noneOption = BeautyConfig.builtinVirtualOptions.first()

        // Switch starts off; tap None directly
        assertEquals(false, vm.panel.value.virtualEnabled)
        vm.selectVirtual(noneOption)

        // None dispatches None to clear background and enables capability (switch opens if off; same as effects/style None)
        assertTrue(fake.setTypeCalls.last() is BeautyVirtualType.None)
        assertEquals(noneOption.id, vm.panel.value.selectedVirtualId)
        assertTrue(vm.panel.value.virtualEnabled)
        assertTrue(fake.isEnable())
    }

    @Test
    fun `setVirtualEnabled off clears selection, on re-reads None from sdk`() {
        val fake = FakeBeautyVirtual()
        val vm = vmWith(virtual = fake)
        val blurOption = BeautyConfig.builtinVirtualOptions.first { it.makeType(0f) is BeautyVirtualType.Blur }
        vm.selectVirtual(blurOption)

        // Off: UI selection cleared, SDK None and disabled
        vm.setVirtualEnabled(false)
        assertEquals(false, vm.panel.value.virtualEnabled)
        assertEquals(BeautyConfig.virtualNoneId, vm.panel.value.selectedVirtualId)
        assertTrue(fake.getVirtualType() is BeautyVirtualType.None)
        assertEquals(false, fake.isEnable())

        fake.setTypeCalls.clear()
        // On again: re-read None from SDK; does not restore previous selection (blur)
        vm.setVirtualEnabled(true)
        assertTrue(vm.panel.value.virtualEnabled)
        assertEquals(BeautyConfig.virtualNoneId, vm.panel.value.selectedVirtualId)
        assertTrue(fake.isEnable())
        assertTrue(fake.setTypeCalls.none { it is BeautyVirtualType.Blur })
    }

    @Test
    fun `setVirtualBlurIntensity dispatches Blur only when blur selected`() {
        val fake = FakeBeautyVirtual()
        val vm = vmWith(virtual = fake)
        val blurOption = BeautyConfig.builtinVirtualOptions.first { it.makeType(0f) is BeautyVirtualType.Blur }

        vm.selectVirtual(blurOption)
        fake.setTypeCalls.clear()
        vm.setVirtualBlurIntensity(0.8f)

        assertEquals(1, fake.setTypeCalls.size)
        assertEquals(0.8f, (fake.setTypeCalls.last() as BeautyVirtualType.Blur).intensity)
        assertEquals(0.8f, vm.panel.value.virtualBlurIntensity)

        // After switching to None, blur intensity calls are not dispatched
        vm.selectVirtual(BeautyConfig.builtinVirtualOptions.first())
        fake.setTypeCalls.clear()
        vm.setVirtualBlurIntensity(0.5f)
        assertTrue(fake.setTypeCalls.isEmpty())
    }

    @Test
    fun `selecting a scene option keeps stable id selection key`() {
        val fake = FakeBeautyVirtual()
        val vm = vmWith(virtual = fake)
        val sceneOption = BeautyConfig.builtinVirtualOptions.last()

        vm.selectVirtual(sceneOption)

        assertEquals(sceneOption.id, vm.panel.value.selectedVirtualId)
        assertEquals(sceneOption, vm.panel.value.selectedVirtual)
    }

    @Test
    fun `default state has None virtual option and 0_3 blur intensity`() {
        val vm = vmWith()
        assertEquals(BeautyConfig.virtualNoneId, vm.panel.value.selectedVirtualId)
        assertEquals(BeautyConfig.builtinVirtualOptions.first(), vm.panel.value.selectedVirtual)
        assertEquals(0.3f, vm.panel.value.virtualBlurIntensity)
        assertEquals(false, vm.panel.value.virtualEnabled)
    }
}
