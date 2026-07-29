package com.lanvize.beauty.beauty

import org.junit.Assert.assertEquals
import org.junit.Test

class BeautyManagerTest {

    @Test
    fun `success callback reduces to Success`() {
        val state = BeautyManager.reduceAuthResult(isSuccess = true, code = 0, desc = "ok")
        assertEquals(AuthState.Success, state)
    }

    @Test
    fun `failed callback reduces to Failed with code and desc`() {
        val state = BeautyManager.reduceAuthResult(isSuccess = false, code = 1001, desc = "invalid cert")
        assertEquals(AuthState.Failed(1001, "invalid cert"), state)
    }
}
