package com.lanvize.beauty.update

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateDecisionTest {

    private fun info(hasNew: Boolean, version: String = "1.5.4") = UpdateInfo(
        hasNewVersion = hasNew,
        isForceUpdate = false,
        newVersion = version,
        desc = "",
        url = "",
    )

    @Test
    fun `auto shows when has new version and not skipped`() {
        assertTrue(UpdateDecision.shouldShowOnAuto(info(true), skippedVersion = null))
        assertTrue(UpdateDecision.shouldShowOnAuto(info(true, "2.0"), skippedVersion = "1.9"))
    }

    @Test
    fun `auto hidden when no new version`() {
        assertFalse(UpdateDecision.shouldShowOnAuto(info(false), skippedVersion = null))
    }

    @Test
    fun `auto hidden when the new version was skipped`() {
        assertFalse(UpdateDecision.shouldShowOnAuto(info(true, "1.5.4"), skippedVersion = "1.5.4"))
    }

    @Test
    fun `manual ignores skip and only checks has new version`() {
        assertTrue(UpdateDecision.shouldShowOnManual(info(true)))
        assertFalse(UpdateDecision.shouldShowOnManual(info(false)))
    }
}
