package com.lanvize.beauty.update.download

import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.RandomAccessFile
import java.net.SocketException
import java.net.SocketTimeoutException
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * Download task: one file per task. Supports HTTP Range resume and retry on recoverable errors.
 */
class DownloadTask(
    val url: String,
    private val destination: String,
    private val client: OkHttpClient,
    private val listener: DownloadListener,
    val priority: Priority = Priority.MEDIUM
) : Runnable, Comparable<DownloadTask> {

    private val lock = ReentrantLock()
    private val pauseCondition = lock.newCondition()
    @Volatile private var paused = false
    @Volatile private var cancelled = false
    @Volatile private var status: DownloadStatus = DownloadStatus.PENDING

    fun pause() {
        lock.withLock {
            paused = true
            status = DownloadStatus.PAUSED
            UIHandler.run { listener.onStatusChange(status) }
        }
    }

    fun resume() {
        lock.withLock {
            paused = false
            status = DownloadStatus.RESUMED
            UIHandler.run { listener.onStatusChange(status) }
            pauseCondition.signal()
        }
    }

    override fun run() {
        val file = File(destination)

        try {
            if (!file.exists()) {
                file.parentFile?.mkdirs()
                file.createNewFile()
            }

            status = DownloadStatus.STARTED
            UIHandler.run { listener.onStatusChange(status) }

            var attempt = 0
            while (true) {
                try {
                    // true = finished or cancelled; no further retry
                    if (downloadOnce(file)) return
                    return
                } catch (e: Exception) {
                    if (cancelled) return
                    // Recoverable errors (network jitter, read timeout): retry with Range resume
                    if (attempt < MAX_RETRIES && isRetryable(e)) {
                        attempt++
                        try {
                            Thread.sleep(RETRY_DELAY_MS)
                        } catch (ignored: InterruptedException) {
                            Thread.currentThread().interrupt()
                            throw e
                        }
                        continue
                    }
                    throw e
                }
            }
        } catch (e: Exception) {
            status = DownloadStatus.FAILED
            UIHandler.run {
                listener.onStatusChange(status)
                listener.onError(e)
            }
        }
    }

    /**
     * Single download attempt.
     * @return true if download finished or was cancelled (no retry);
     *         throws on retryable/non-retryable errors; caller decides whether to retry.
     */
    private fun downloadOnce(file: File): Boolean {
        val downloadedBytes = file.length()

        val request = Request.Builder()
            .url(url)
            .header("Range", "bytes=$downloadedBytes-")
            .build()

        val response = client.newCall(request).execute()
        response.use {
            if (response.code == 416) {
                status = DownloadStatus.COMPLETED
                UIHandler.run {
                    listener.onStatusChange(status)
                    listener.onComplete()
                }
                return true
            }

            if (!response.isSuccessful) throw DownloadException("Failed to download file: ${response.message}")

            val inputStream: InputStream? = response.body?.byteStream()
            val outputStream = RandomAccessFile(file, "rw")
            outputStream.seek(downloadedBytes)

            inputStream.use { input ->
                outputStream.use { output ->
                    val buffer = ByteArray(4096)
                    var lastTime = 0L
                    var bytesRead: Int
                    var totalBytesRead = downloadedBytes
                    val fileSize = response.body?.contentLength()?.let { it + downloadedBytes } ?: -1

                    while (input?.read(buffer).also { bytesRead = it ?: -1 } != -1) {
                        lock.withLock {
                            while (paused) {
                                pauseCondition.await()
                            }
                            if (cancelled) {
                                status = DownloadStatus.CANCELLED
                                UIHandler.run { listener.onStatusChange(status) }
                                return true
                            }
                        }
                        output.write(buffer, 0, bytesRead)
                        totalBytesRead += bytesRead

                        val curTime = System.currentTimeMillis()
                        if (curTime - lastTime > 1000) {
                            lastTime = curTime
                            UIHandler.run { listener.onProgress(totalBytesRead, fileSize) }
                        }
                    }

                    status = DownloadStatus.COMPLETED
                    UIHandler.run {
                        listener.onProgress(totalBytesRead, fileSize)
                        listener.onStatusChange(status)
                        listener.onComplete()
                    }
                }
            }
        }
        return true
    }

    private fun isRetryable(e: Throwable): Boolean {
        return e is SocketTimeoutException || e is SocketException || e is IOException
    }

    override fun compareTo(other: DownloadTask): Int {
        return other.priority.ordinal - this.priority.ordinal
    }

    companion object {
        private const val MAX_RETRIES = 3
        private const val RETRY_DELAY_MS = 2000L
    }
}
