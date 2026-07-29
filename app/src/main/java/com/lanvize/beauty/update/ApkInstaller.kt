package com.lanvize.beauty.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.util.Log
import androidx.core.content.FileProvider
import java.io.File

/**
 * APK install. Builds content:// URI via [FileProvider] (Android 7+).
 * On Android 8+, if "Install unknown apps" is not granted, opens system settings first.
 */
object ApkInstaller {

    private const val TAG = "ApkInstaller"
    private const val MIME_APK = "application/vnd.android.package-archive"

    fun install(context: Context, apkPath: String) {
        val file = File(apkPath)
        if (!file.exists()) {
            Log.e(TAG, "install: apk not found -> $apkPath")
            return
        }

        // Android 8+ requires install-unknown-apps permission; otherwise guide user to system settings
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            !context.packageManager.canRequestPackageInstalls()
        ) {
            val settingsIntent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}")
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            runCatching { context.startActivity(settingsIntent) }
                .onFailure { Log.e(TAG, "install: open unknown-source settings failed", it) }
            return
        }

        val uri: Uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            file
        )
        val installIntent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, MIME_APK)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(installIntent) }
            .onFailure { Log.e(TAG, "install: start install failed", it) }
    }
}
