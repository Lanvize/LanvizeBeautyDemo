package com.lanvize.beauty.render

import org.junit.Assert.assertEquals
import org.junit.Test

class VideoTexMatrixTest {

    @Test
    fun `output size unchanged on 0 and 180`() {
        assertEquals(1920 to 1080, videoOutputSize(1920, 1080, 0))
        assertEquals(1920 to 1080, videoOutputSize(1920, 1080, 180))
    }

    @Test
    fun `output size swaps on 90 and 270`() {
        assertEquals(1080 to 1920, videoOutputSize(1920, 1080, 90))
        assertEquals(1080 to 1920, videoOutputSize(1920, 1080, 270))
    }

    @Test
    fun `negative rotation normalizes before swap`() {
        assertEquals(1080 to 1920, videoOutputSize(1920, 1080, -90))
        assertEquals(1920 to 1080, videoOutputSize(1920, 1080, -180))
    }
}
