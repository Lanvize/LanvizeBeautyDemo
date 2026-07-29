package com.lanvize.beauty.ui.editor

import org.junit.Assert.assertEquals
import org.junit.Test

class EditorImageLoaderTest {

    @Test
    fun `large image downsamples below max size`() {
        // 4000x3000, max 1920 → sample 4 (4000/4=1000 ≤ 1920)
        assertEquals(4, EditorImageLoader.computeInSampleSize(4000, 3000, 1920))
    }

    @Test
    fun `image at exactly max size keeps sample 1`() {
        assertEquals(1, EditorImageLoader.computeInSampleSize(1920, 1080, 1920))
    }

    @Test
    fun `small image keeps sample 1`() {
        assertEquals(1, EditorImageLoader.computeInSampleSize(800, 600, 1920))
    }

    @Test
    fun `very large image picks power of two sample`() {
        // 8000 long edge: 1→8000, 2→4000, 4→2000, 8→1000 ≤1920 → 8
        assertEquals(8, EditorImageLoader.computeInSampleSize(8000, 6000, 1920))
    }

    @Test
    fun `zero dimensions fall back to sample 1`() {
        assertEquals(1, EditorImageLoader.computeInSampleSize(0, 0, 1920))
    }
}
