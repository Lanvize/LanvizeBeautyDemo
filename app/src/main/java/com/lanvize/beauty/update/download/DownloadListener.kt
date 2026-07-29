package com.lanvize.beauty.update.download

/**
 * Download callbacks.
 * Note: [onStart] is not invoked by [DownloadTask]; use [onProgress] for progress.
 */
interface DownloadListener {
    fun onStart()
    fun onProgress(downloaded: Long, total: Long)
    fun onComplete()
    fun onError(exception: Exception)
    fun onStatusChange(status: DownloadStatus)
}
