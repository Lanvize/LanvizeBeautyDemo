package com.lanvize.beauty.update

/**
 * Whether to show an update prompt. Pure functions for JVM tests:
 * - Auto check: show only when a new version exists and it was not skipped;
 * - Manual check: show whenever a new version exists (skip state ignored).
 */
object UpdateDecision {

    fun shouldShowOnAuto(info: UpdateInfo, skippedVersion: String?): Boolean =
        info.hasNewVersion && info.newVersion != skippedVersion

    fun shouldShowOnManual(info: UpdateInfo): Boolean = info.hasNewVersion
}
