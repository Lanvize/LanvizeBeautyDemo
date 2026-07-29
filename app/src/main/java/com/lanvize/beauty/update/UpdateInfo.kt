package com.lanvize.beauty.update

import org.json.JSONObject

/**
 * Version update info. No local version compare; [hasNewVersion] comes from the server.
 *
 * @param hasNewVersion Whether a newer version exists (server decision)
 * @param isForceUpdate Force update (hide Skip, dialog not dismissible)
 * @param newVersion New version string
 * @param desc Release notes
 * @param url APK download URL
 */
data class UpdateInfo(
    val hasNewVersion: Boolean,
    val isForceUpdate: Boolean,
    val newVersion: String,
    val desc: String,
    val url: String,
) {
    companion object {
        /** Parse server JSON. Missing fields use safe defaults; parse failure returns null. Pure function for JVM tests. */
        fun fromJson(json: String): UpdateInfo? = runCatching {
            val obj = JSONObject(json)
            UpdateInfo(
                hasNewVersion = obj.optBoolean("hasNewVersion", false),
                isForceUpdate = obj.optBoolean("isForceUpdate", false),
                newVersion = obj.optString("newVersion"),
                desc = obj.optString("desc"),
                url = obj.optString("url"),
            )
        }.getOrNull()
    }
}
