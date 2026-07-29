package com.lanvize.beauty.update.download

/**
 * Download task controller (pause/resume).
 */
class DownloadController(private val downloadTask: DownloadTask) {
    fun pause() {
        downloadTask.pause()
    }

    fun resume() {
        downloadTask.resume()
    }
}
