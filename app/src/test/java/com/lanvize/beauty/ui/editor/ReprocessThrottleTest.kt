package com.lanvize.beauty.ui.editor

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ReprocessThrottleTest {

    @Test
    fun `single request runs action once`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        var count = 0
        val throttle = ReprocessThrottle(this, dispatcher) { count++ }

        throttle.request()
        advanceUntilIdle()

        assertEquals(1, count)
    }

    @Test
    fun `request during processing coalesces to one extra run`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        var count = 0
        lateinit var throttle: ReprocessThrottle
        throttle = ReprocessThrottle(this, dispatcher) {
            count++
            // Simulate a new request while processing: should run exactly one more time
            if (count == 1) throttle.request()
        }

        throttle.request()
        advanceUntilIdle()

        assertEquals(2, count)
    }

    @Test
    fun `many requests during processing still coalesce to one extra run`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        var count = 0
        lateinit var throttle: ReprocessThrottle
        throttle = ReprocessThrottle(this, dispatcher) {
            count++
            // Many requests while processing still coalesce to one extra run
            if (count == 1) repeat(5) { throttle.request() }
        }

        throttle.request()
        advanceUntilIdle()

        assertEquals(2, count)
    }

    @Test
    fun `requests after completion run again`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        var count = 0
        val throttle = ReprocessThrottle(this, dispatcher) { count++ }

        throttle.request()
        advanceUntilIdle()
        throttle.request()
        advanceUntilIdle()

        assertEquals(2, count)
    }
}
