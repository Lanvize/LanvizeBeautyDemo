package com.lanvize.beauty

import android.content.Context
import android.content.res.Configuration
import android.os.Build
import java.util.Locale

/**
 * In-app language preference.
 *
 * A manual selection (Chinese / English) always wins over the system locale;
 * without a manual selection the app follows the system language.
 */
object AppLanguage {
    const val ZH = "zh-CN"
    const val EN = "en"

    private const val PREFS_NAME = "app_language"
    private const val KEY_MANUAL_TAG = "manual_language_tag"

    /** Manually selected language tag, or null when following the system locale. */
    fun manualTag(context: Context): String? =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_MANUAL_TAG, null)

    /** Persist the manual language selection. */
    fun setManualTag(context: Context, tag: String) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_MANUAL_TAG, tag)
            .apply()
    }

    /**
     * Wrap the base context with the manual locale when one is selected.
     * Returns [base] untouched when no manual selection exists (system locale applies).
     */
    fun wrapContext(base: Context): Context {
        val tag = manualTag(base) ?: return base
        val locale = Locale.forLanguageTag(tag)
        val config = Configuration(base.resources.configuration)
        config.setLocale(locale)
        return base.createConfigurationContext(config)
    }

    /** Current effective app language: manual selection if present, else the system language (zh → Chinese, else English). */
    fun effectiveLanguage(context: Context): String {
        val tag = manualTag(context)
        if (tag != null) return if (tag.startsWith("zh")) ZH else EN
        val configuration = context.resources.configuration
        val locale = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            configuration.locales[0]
        } else {
            @Suppress("DEPRECATION")
            configuration.locale
        }
        return if (locale.language.startsWith("zh")) ZH else EN
    }
}
