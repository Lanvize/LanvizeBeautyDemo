package com.lanvize.beauty.update

import android.content.Context

/**
 * Persist "skip this version". Stores only the latest skipped version (not a map); auto-check skips prompting for that version again.
 */
class UpdatePrefs(context: Context) {

    private val sp = context.applicationContext
        .getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)

    /** Mark a version as skipped. */
    fun skip(version: String) {
        sp.edit().putString(KEY_SKIPPED_VERSION, version).apply()
    }

    /** Currently skipped version, or null if none skipped. */
    fun skippedVersion(): String? = sp.getString(KEY_SKIPPED_VERSION, null)

    companion object {
        private const val PREF_NAME = "app_update_prefs"
        private const val KEY_SKIPPED_VERSION = "skipped_version"
    }
}
