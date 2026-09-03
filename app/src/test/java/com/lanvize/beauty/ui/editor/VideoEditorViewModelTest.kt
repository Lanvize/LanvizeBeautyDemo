package com.lanvize.beauty.ui.editor

import com.lanvize.beauty.beauty.BeautyConfig
import com.lanvize.beauty.ui.camera.BeautyCameraViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * VideoEditorViewModel tests: panel ops delegate to shared [BeautyCameraViewModel],
 * and export state defaults/reset. Preview/export use MediaCodec (buffer or processTexture,
 * gated by BeautyManager.useTexture) — manual device testing only, not JVM.
 */
class VideoEditorViewModelTest {

    private fun newVm(): VideoEditorViewModel = VideoEditorViewModel()

    @Test
    fun `panel state is shared with delegate`() {
        val delegate = BeautyCameraViewModel()
        val vm = VideoEditorViewModel(delegate)
        assertSame(delegate.panel, vm.panel)
    }

    @Test
    fun `openPanel delegates to shared panel state`() {
        val vm = newVm()
        vm.openPanel(BeautyConfig.PanelTab.Filter)
        assertTrue(vm.panel.value.visible)
        assertEquals(BeautyConfig.PanelTab.Filter, vm.panel.value.tab)
    }

    @Test
    fun `selectTab delegates and updates panel`() {
        val vm = newVm()
        vm.selectTab(BeautyConfig.PanelTab.Filter)
        assertEquals(BeautyConfig.PanelTab.Filter, vm.panel.value.tab)
    }

    @Test
    fun `export state defaults to Idle`() {
        val vm = newVm()
        assertEquals(ExportState.Idle, vm.exportState.value)
    }

    @Test
    fun `consumeExportResult resets to Idle`() {
        val vm = newVm()
        vm.consumeExportResult()
        assertEquals(ExportState.Idle, vm.exportState.value)
    }

    @Test
    fun `preview size defaults to null before any frame`() {
        val vm = newVm()
        assertEquals(null, vm.previewSize.value)
    }
}
