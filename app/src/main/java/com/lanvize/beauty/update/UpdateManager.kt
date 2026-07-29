package com.lanvize.beauty.update

import android.content.Context
import android.util.Log
import com.lanvize.beauty.BuildConfig
import com.lanvize.beauty.update.download.DownloadListener
import com.lanvize.beauty.update.download.DownloadManager
import com.lanvize.beauty.update.download.DownloadStatus
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File

/** Update dialog UI state. */
sealed interface UpdateUiState {
    /** No update / dismissed; dialog hidden. */
    data object Idle : UpdateUiState

    /** Update available; show release notes and actions. */
    data class Available(val info: UpdateInfo) : UpdateUiState

    /** Download in progress; [progress] is 0~100. */
    data class Downloading(val info: UpdateInfo, val progress: Int) : UpdateUiState
}

/**
 * In-app update orchestration. Exposes [state] for Compose; dialog is Compose-based.
 */
object UpdateManager {

    private const val TAG = "UpdateManager"

    private val _state = MutableStateFlow<UpdateUiState>(UpdateUiState.Idle)
    val state: StateFlow<UpdateUiState> = _state.asStateFlow()

    /** Auto-check runs once per process so returning home does not re-fetch every time. */
    @Volatile
    private var autoChecked = false

    /**
     * Auto check: once per process; show dialog when a new version exists and was not skipped.
     */
    fun autoCheckUpdate(context: Context) {
        if (autoChecked) return
        autoChecked = true
        val appContext = context.applicationContext
        UpdateRepository.queryAppUpdate { info ->
            info ?: return@queryAppUpdate
            val skipped = UpdatePrefs(appContext).skippedVersion()
            if (UpdateDecision.shouldShowOnAuto(info, skipped)) {
                _state.value = UpdateUiState.Available(info)
            }
        }
    }

    /**
     * Manual check: show dialog whenever a new version exists; [onNoUpdate] when none (for UI toast).
     */
    fun manualCheckUpdate(context: Context, onNoUpdate: () -> Unit) {
        UpdateRepository.queryAppUpdate { info ->
            if (info == null || !UpdateDecision.shouldShowOnManual(info)) {
                onNoUpdate()
                return@queryAppUpdate
            }
            _state.value = UpdateUiState.Available(info)
        }
    }

    /** Start APK download; launch install when complete. */
    fun startDownload(context: Context, info: UpdateInfo) {
        val appContext = context.applicationContext
        val dir = File(appContext.getExternalFilesDir(null), "download").apply { mkdirs() }
        val fileName = "${appName(appContext)}_${info.newVersion}.apk"
        val savePath = File(dir, fileName).absolutePath

        _state.value = UpdateUiState.Downloading(info, 0)

        DownloadManager.instance.download(info.url, savePath, object : DownloadListener {
            override fun onStart() {
                _state.value = UpdateUiState.Downloading(info, 0)
            }

            override fun onProgress(downloaded: Long, total: Long) {
                val progress = if (total > 0) (downloaded * 100.0 / total).toInt() else 0
                _state.value = UpdateUiState.Downloading(info, progress.coerceIn(0, 100))
            }

            override fun onComplete() {
                _state.value = UpdateUiState.Idle
                ApkInstaller.install(appContext, savePath)
            }

            override fun onError(exception: Exception) {
                Log.e(TAG, "download failed", exception)
                // Return to Available so the user can retry
                _state.value = UpdateUiState.Available(info)
            }

            override fun onStatusChange(status: DownloadStatus) {
                Log.d(TAG, "download status: $status")
            }
        })
    }

    /** Skip this version: persist version and close; auto-check will not prompt again for it. */
    fun skip(context: Context, info: UpdateInfo) {
        UpdatePrefs(context.applicationContext).skip(info.newVersion)
        _state.value = UpdateUiState.Idle
    }

    /** Dismiss dialog (non-force updates only). */
    fun dismiss() {
        _state.value = UpdateUiState.Idle
    }

    private fun appName(context: Context): String =
        runCatching {
            context.applicationInfo.loadLabel(context.packageManager).toString()
        }.getOrDefault("app")
}
