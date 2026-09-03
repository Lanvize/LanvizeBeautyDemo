package com.lanvize.beauty.render

import android.content.ContentValues
import android.content.Context
import android.media.Image
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.SystemClock
import android.provider.MediaStore
import android.util.Log
import android.view.Surface
import com.lanvize.beauty.beauty.BeautyManager
import com.qv.beauty.api.BeautyService
import java.io.IOException
import java.nio.ByteBuffer
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit

/**
 * Video file beauty: decode → per-frame beauty → preview / re-encode export.
 *
 * Path is selected by [BeautyManager.useTexture]:
 * - `false`: [MediaCodec.getOutputImage] YUV_420_888 → [BeautyService.processImage] / [BeautyService.processI420].
 * - `true`: decode to a [Surface] (OES / SurfaceTexture); beauty runs on the GL thread via
 *   [com.qv.beauty.api.BeautyService.processTexture], not here.
 *
 * Beauty service is obtained from [BeautyManager].
 */
class VideoBeautyDecoder(private val context: Context) {
    companion object {
        private const val TAG = "VideoBeautyDecoder"
        private const val TIMEOUT_US = 10_000L

        // Bounded queue capacity between decode and beauty threads for backpressure
        private const val QUEUE_CAPACITY = 3

        // Poll timeout when waiting on the queue so stop() can be honored promptly
        private const val QUEUE_POLL_TIMEOUT_MS = 200L

        // Preview drop-frame bounds: based on source frame interval; drop when lag exceeds it.
        // Floor covers high frame rates (~60fps); ceiling avoids long no-drop periods on bad PTS.
        private const val FRAME_DROP_MIN_LATE_MS = 15L
        private const val FRAME_DROP_MAX_LATE_MS = 100L

        // When following the audio clock, video ahead of audio by more than this means audio wrapped to the next loop;
        // this frame is the previous loop tail — emit immediately (video EOS restart realigns with audio).
        private const val LOOP_WRAP_AHEAD_MS = 700L

        // Texture export: wait for SurfaceTexture.onFrameAvailable after releaseOutputBuffer(render=true).
        private const val SURFACE_FRAME_TIMEOUT_MS = 500L
    }

    /**
     * GL-side encoder hook (texture export). [onPrepare] / [onFrame] / [onFinish] run on the decode
     * thread and must block until the GL work completes.
     */
    interface EncodeHook {
        fun onPrepare(encoderInput: Surface)
        fun onFrame(ptsUs: Long)
        fun onFinish()
    }

    /** One frame from decode thread, consumed by beauty thread (copied I420, decoupled from MediaCodec buffer). */
    private class DecodedFrame(
        val i420: ByteArray,
        val width: Int,
        val height: Int,
        val ptsUs: Long,
    )

    @Volatile
    private var running = false
    private var workThread: Thread? = null

    // Long-press compare: when true, preview skips beauty and shows raw decoded frames. Preview only; export unchanged.
    @Volatile
    private var comparing = false

    private val frameLock = Object()
    private var frameGen = 0L
    private var waitGen = 0L

    fun isRunning(): Boolean = running

    /** SurfaceTexture.onFrameAvailable — any thread (texture path). */
    fun notifySurfaceFrame() {
        synchronized(frameLock) {
            frameGen++
            frameLock.notifyAll()
        }
    }

    fun resetSurfaceFrameGate() {
        synchronized(frameLock) {
            frameGen = 0
            waitGen = 0
        }
    }

    /** Long-press compare: true shows raw frames from next frame; false restores applied beauty. */
    fun setComparing(enable: Boolean) {
        comparing = enable
    }

    /**
     * Preview: per-frame beauty, then [onFrame] with I420 on a worker thread; loops playback.
     *
     * After each [decodeLoop] reaches EOS while still [running], decoding restarts from the beginning;
     * only [stop] setting [running] to false exits (not treated as playback finished).
     *
     * @param onSize Called after first decoded frame with output size (after rotation)
     * @param onComplete Called after the loop is stopped externally (cleanup / state reset)
     */
    fun startPreview(
        uri: Uri,
        rotation: Int = 0,
        mirror: Boolean = false,
        onSize: (width: Int, height: Int) -> Unit,
        onFrame: (i420: ByteArray, width: Int, height: Int) -> Unit,
        onComplete: () -> Unit,
        onError: (Throwable) -> Unit,
        audioClockUs: () -> Long = { -1L },
    ) {
        if (running) return
        running = true
        workThread = Thread {
            try {
                // Loop: restart from head after EOS unless stopped
                while (running) {
                    decodeLoop(uri, rotation, mirror, onSize, onFrame, pacing = true, audioClockUs = audioClockUs)
                }
                onComplete()
            } catch (e: Throwable) {
                Log.e(TAG, "preview error: ${e.message}")
                onError(e)
            } finally {
                running = false
            }
        }.also { it.start() }
    }

    /**
     * Export: per-frame beauty, re-encode to mp4 via MediaCodec, audio passthrough, save to gallery Movies/.
     * @param onProgress Progress 0f~1f
     * @param onComplete Called when export finishes (saved display name)
     */
    fun startExport(
        uri: Uri,
        rotation: Int = 0,
        mirror: Boolean = false,
        onProgress: (progress: Float) -> Unit,
        onComplete: (savedName: String) -> Unit,
        onError: (Throwable) -> Unit,
    ) {
        if (running) return
        running = true
        workThread = Thread {
            try {
                val name = exportInternal(uri, rotation, mirror, onProgress)
                onComplete(name)
            } catch (e: Throwable) {
                Log.e(TAG, "export error: ${e.message}", e)
                onError(e)
            } finally {
                running = false
            }
        }.also { it.start() }
    }

    /**
     * Texture preview: decode to [surface] (OES), loop + PTS pacing. Beauty is [processTexture] on the GL thread.
     */
    fun startPreview(
        uri: Uri,
        surface: Surface,
        onSize: (width: Int, height: Int, fileRotation: Int) -> Unit,
        onComplete: () -> Unit,
        onError: (Throwable) -> Unit,
        audioClockUs: () -> Long = { -1L },
    ) {
        if (running) return
        running = true
        workThread = Thread {
            try {
                while (running) {
                    decodeToSurface(
                        uri = uri,
                        surface = surface,
                        pacing = true,
                        awaitRendered = false,
                        onSize = onSize,
                        onRendered = null,
                        audioClockUs = audioClockUs,
                    )
                }
                onComplete()
            } catch (e: Throwable) {
                Log.e(TAG, "preview error: ${e.message}")
                onError(e)
            } finally {
                running = false
            }
        }.also { it.start() }
    }

    /**
     * Texture export: decode every frame to [decodeSurface], then [EncodeHook.onFrame] (GL draws into encoder Surface).
     */
    fun startExport(
        uri: Uri,
        decodeSurface: Surface,
        outputWidth: Int,
        outputHeight: Int,
        encodeHook: EncodeHook,
        onProgress: (progress: Float) -> Unit,
        onComplete: (savedName: String) -> Unit,
        onError: (Throwable) -> Unit,
    ) {
        if (running) return
        running = true
        workThread = Thread {
            try {
                val name = exportTextureInternal(uri, decodeSurface, outputWidth, outputHeight, encodeHook, onProgress)
                onComplete(name)
            } catch (e: Throwable) {
                Log.e(TAG, "export error: ${e.message}", e)
                onError(e)
            } finally {
                running = false
            }
        }.also { it.start() }
    }

    fun stop() {
        running = false
        synchronized(frameLock) { frameLock.notifyAll() }
        runCatching { workThread?.join(1000) }
        workThread = null
    }

    // ------------------------------------------------------------------
    // Decode + beauty (preview reuse; export takes each frame via frameSink)
    // ------------------------------------------------------------------

    /**
     * Preview pipeline: decode thread (producer) fetches frames, copies each to standalone I420, enqueues;
     * beauty thread (consumer) dequeues, applies beauty, paces by PTS, then outputs.
     *
     * Decode is not blocked by beauty callbacks — next decode and current beauty run in parallel; full queue backpressures.
     */
    private fun decodeLoop(
        uri: Uri,
        userRotation: Int,
        mirror: Boolean,
        onSize: (width: Int, height: Int) -> Unit,
        onFrame: (i420: ByteArray, width: Int, height: Int) -> Unit,
        pacing: Boolean,
        audioClockUs: () -> Long = { -1L },
    ) {
        val queue = ArrayBlockingQueue<DecodedFrame>(QUEUE_CAPACITY)
        // End sentinel compared by reference identity
        val eos = DecodedFrame(ByteArray(0), 0, 0, 0)
        val consumerError = java.util.concurrent.atomic.AtomicReference<Throwable?>(null)

        val consumer = Thread {
            try {
                beautyConsumeLoop(queue, eos, onFrame, pacing, audioClockUs)
            } catch (e: Throwable) {
                consumerError.set(e)
                running = false
            }
        }.also { it.start() }

        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        val beautyService = requireService()
        try {
            extractor.setDataSource(context, uri, null)
            val trackIndex = selectTrack(extractor, "video/")
            require(trackIndex >= 0) { "Video track not found" }
            extractor.selectTrack(trackIndex)

            val format = extractor.getTrackFormat(trackIndex)
            val mime = format.getString(MediaFormat.KEY_MIME)!!
            val metaRotation = if (format.containsKey(MediaFormat.KEY_ROTATION)) format.getInteger(MediaFormat.KEY_ROTATION) else 0
            // Apply user rotation: SDK rotates/mirrors in imageToI420; preview and export stay consistent
            val rotation = (metaRotation + userRotation % 360 + 360) % 360

            codec = MediaCodec.createDecoderByType(mime)
            codec.configure(format, null, null, 0)
            codec.start()

            val bufferInfo = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
            var sizeNotified = false

            while (!outputDone && running) {
                if (!inputDone) {
                    val inIndex = codec.dequeueInputBuffer(TIMEOUT_US)
                    if (inIndex >= 0) {
                        val inputBuffer = codec.getInputBuffer(inIndex)!!
                        val sampleSize = extractor.readSampleData(inputBuffer, 0)
                        if (sampleSize < 0) {
                            codec.queueInputBuffer(inIndex, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            codec.queueInputBuffer(inIndex, 0, sampleSize, extractor.sampleTime, 0)
                            extractor.advance()
                        }
                    }
                }

                val outIndex = codec.dequeueOutputBuffer(bufferInfo, TIMEOUT_US)
                if (outIndex >= 0) {
                    if (bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) {
                        outputDone = true
                    }
                    if (bufferInfo.size > 0) {
                        val image = runCatching { codec.getOutputImage(outIndex) }.getOrNull()
                        if (image != null) {
                            val isSwapped = rotation == 90 || rotation == 270
                            val outW = if (isSwapped) image.height else image.width
                            val outH = if (isSwapped) image.width else image.height
                            if (!sizeNotified) {
                                onSize(outW, outH)
                                sizeNotified = true
                            }
                            // Copy pixels before releasing buffer so decode can continue without waiting on beauty
                            val i420 = beautyService.imageToI420(image, rotation, mirror).copyOf()
                            image.close()
                            // Release to decoder so the next frame need not wait for beauty
                            codec.releaseOutputBuffer(outIndex, false)
                            enqueueFrame(queue, DecodedFrame(i420, outW, outH, bufferInfo.presentationTimeUs))
                            continue
                        }
                    }
                    codec.releaseOutputBuffer(outIndex, false)
                }
            }
        } finally {
            // Signal consumer EOS and wait for exit
            signalEos(queue, eos, consumer)
            runCatching { consumer.join() }
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { extractor.release() }
        }

        // Propagate consumer failure to trigger onError when decode thread succeeded
        consumerError.get()?.let { throw it }
    }

    /** Backpressure enqueue: poll while full; after stop(), drop frame and return. */
    private fun enqueueFrame(queue: ArrayBlockingQueue<DecodedFrame>, frame: DecodedFrame) {
        while (running) {
            if (queue.offer(frame, QUEUE_POLL_TIMEOUT_MS, TimeUnit.MILLISECONDS)) return
        }
    }

    /** Post EOS sentinel; skip if consumer already exited (queue full and thread dead). */
    private fun signalEos(queue: ArrayBlockingQueue<DecodedFrame>, eos: DecodedFrame, consumer: Thread) {
        while (consumer.isAlive) {
            if (queue.offer(eos, QUEUE_POLL_TIMEOUT_MS, TimeUnit.MILLISECONDS)) return
        }
    }

    /**
     * Beauty consume loop: dequeue -> PTS pacing (wait if early / drop if late) -> beauty -> output.
     *
     * When beauty is slower than real-time, **drop lagging frames** to keep playback near source speed
     * instead of processing every frame and slowing down. Lag threshold is source frame interval;
     * drops happen before beauty to skip work on frames that cannot catch up.
     */
    private fun beautyConsumeLoop(
        queue: ArrayBlockingQueue<DecodedFrame>,
        eos: DecodedFrame,
        onFrame: (i420: ByteArray, width: Int, height: Int) -> Unit,
        pacing: Boolean,
        audioClockUs: () -> Long = { -1L },
    ) {
        var startMs = -1L
        var firstPtsUs = -1L
        var lastPtsUs = -1L
        while (running) {
            val frame = queue.poll(QUEUE_POLL_TIMEOUT_MS, TimeUnit.MILLISECONDS) ?: continue
            if (frame === eos) break

            // Pace in preview; export (pacing=false) processes every frame, no drops
            if (pacing) {
                // Estimate source frame interval from adjacent PTS delta as max allowed lag
                val frameIntervalMs = if (lastPtsUs >= 0) {
                    ((frame.ptsUs - lastPtsUs) / 1000)
                        .coerceIn(FRAME_DROP_MIN_LATE_MS, FRAME_DROP_MAX_LATE_MS)
                } else {
                    FRAME_DROP_MIN_LATE_MS
                }
                lastPtsUs = frame.ptsUs

                val masterUs = audioClockUs()
                if (masterUs >= 0) {
                    // Audio master clock: align output to actual playback position to avoid A/V drift
                    val diffMs = (frame.ptsUs - masterUs) / 1000
                    when {
                        // More than one frame behind audio: drop to catch up
                        diffMs < -frameIntervalMs -> continue
                        // Far ahead (audio wrapped to next loop, this frame is previous tail): emit now; EOS restart realigns
                        diffMs > LOOP_WRAP_AHEAD_MS -> Unit
                        // Slightly ahead: wait until audio reaches this frame's time
                        diffMs > 0 -> runCatching { Thread.sleep(diffMs.coerceAtMost(FRAME_DROP_MAX_LATE_MS)) }
                    }
                } else {
                    // No audio: fall back to local system clock pacing
                    if (startMs < 0) {
                        startMs = System.currentTimeMillis()
                        firstPtsUs = frame.ptsUs
                    }
                    val expectedMs = (frame.ptsUs - firstPtsUs) / 1000
                    val actualMs = System.currentTimeMillis() - startMs
                    val sleepMs = expectedMs - actualMs
                    when {
                        sleepMs < -frameIntervalMs -> continue
                        sleepMs in 1..500 -> runCatching { Thread.sleep(sleepMs) }
                    }
                }
            }

            val out = beautyOrFallback(frame)
            onFrame(out, frame.width, frame.height)
        }
    }

    /** Beauty on one I420 frame; fall back to raw I420 when comparing, disabled, or on failure. */
    private fun beautyOrFallback(frame: DecodedFrame): ByteArray {
        if (comparing) return frame.i420
        val uvSize = ((frame.width + 1) shr 1) * ((frame.height + 1) shr 1)
        val result = BeautyManager.getBeautyService().processI420(
            frame.i420, frame.width, frame.height, 0, uvSize, SystemClock.elapsedRealtimeNanos(),
        )
        return result?.outData?.copyOf() ?: frame.i420
    }

    /** Process one frame and return beautified I420 (raw data on beauty failure). */
    private fun processOneFrame(
        service: BeautyService,
        image: Image,
        rotation: Int,
        mirror: Boolean,
        onFrame: (i420: ByteArray, width: Int, height: Int) -> Unit,
    ) {
        val frame = service.processImage(image, rotation, mirror)
        if (frame != null) {
            onFrame(frame.outData.copyOf(), frame.outWidth, frame.outHeight)
            return
        }

        val isSwapped = rotation == 90 || rotation == 270
        val outW = if (isSwapped) image.height else image.width
        val outH = if (isSwapped) image.width else image.height
        onFrame(service.imageToI420(image, rotation, mirror).copyOf(), outW, outH)
    }

    // ------------------------------------------------------------------
    // Texture decode: MediaCodec → Surface (OES). Beauty is processTexture on the GL thread.
    // ------------------------------------------------------------------

    private fun decodeToSurface(
        uri: Uri,
        surface: Surface,
        pacing: Boolean,
        awaitRendered: Boolean,
        onSize: (width: Int, height: Int, fileRotation: Int) -> Unit,
        onRendered: ((ptsUs: Long) -> Unit)?,
        audioClockUs: () -> Long,
    ) {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            extractor.setDataSource(context, uri, null)
            val trackIndex = selectTrack(extractor, "video/")
            require(trackIndex >= 0) { "Video track not found" }
            extractor.selectTrack(trackIndex)

            val format = extractor.getTrackFormat(trackIndex)
            val mime = format.getString(MediaFormat.KEY_MIME)!!
            val fileRotation = readRotation(format)
            if (format.containsKey(MediaFormat.KEY_ROTATION)) {
                format.setInteger(MediaFormat.KEY_ROTATION, 0)
            }
            val (srcW, srcH) = videoPixelSize(format)
            onSize(srcW, srcH, fileRotation)

            codec = MediaCodec.createDecoderByType(mime)
            codec.configure(format, surface, null, 0)
            codec.start()

            val bufferInfo = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
            var startMs = -1L
            var firstPtsUs = -1L
            var lastPtsUs = -1L

            while (!outputDone && running) {
                if (!inputDone) {
                    val inIndex = codec.dequeueInputBuffer(TIMEOUT_US)
                    if (inIndex >= 0) {
                        val inputBuffer = codec.getInputBuffer(inIndex)!!
                        val sampleSize = extractor.readSampleData(inputBuffer, 0)
                        if (sampleSize < 0) {
                            codec.queueInputBuffer(inIndex, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            codec.queueInputBuffer(inIndex, 0, sampleSize, extractor.sampleTime, 0)
                            extractor.advance()
                        }
                    }
                }

                val outIndex = codec.dequeueOutputBuffer(bufferInfo, TIMEOUT_US)
                if (outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    val out = codec.outputFormat
                    val (w, h) = videoPixelSize(out)
                    onSize(w, h, fileRotation)
                    continue
                }
                if (outIndex < 0) continue

                val eos = bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                if (eos) outputDone = true
                if (bufferInfo.size <= 0) {
                    codec.releaseOutputBuffer(outIndex, false)
                    continue
                }

                var render = true
                if (pacing) {
                    val frameIntervalMs = if (lastPtsUs >= 0) {
                        ((bufferInfo.presentationTimeUs - lastPtsUs) / 1000)
                            .coerceIn(FRAME_DROP_MIN_LATE_MS, FRAME_DROP_MAX_LATE_MS)
                    } else {
                        FRAME_DROP_MIN_LATE_MS
                    }
                    lastPtsUs = bufferInfo.presentationTimeUs
                    val masterUs = audioClockUs()
                    if (masterUs >= 0) {
                        val diffMs = (bufferInfo.presentationTimeUs - masterUs) / 1000
                        when {
                            diffMs < -frameIntervalMs -> render = false
                            diffMs > LOOP_WRAP_AHEAD_MS -> Unit
                            diffMs > 0 -> runCatching {
                                Thread.sleep(diffMs.coerceAtMost(FRAME_DROP_MAX_LATE_MS))
                            }
                        }
                    } else {
                        if (startMs < 0) {
                            startMs = System.currentTimeMillis()
                            firstPtsUs = bufferInfo.presentationTimeUs
                        }
                        val expectedMs = (bufferInfo.presentationTimeUs - firstPtsUs) / 1000
                        val actualMs = System.currentTimeMillis() - startMs
                        val sleepMs = expectedMs - actualMs
                        when {
                            sleepMs < -frameIntervalMs -> render = false
                            sleepMs in 1..500 -> runCatching { Thread.sleep(sleepMs) }
                        }
                    }
                }

                if (!running) {
                    codec.releaseOutputBuffer(outIndex, false)
                    break
                }
                codec.releaseOutputBuffer(outIndex, render)
                if (render && awaitRendered) {
                    if (!awaitSurfaceFrame(SURFACE_FRAME_TIMEOUT_MS)) {
                        Log.w(TAG, "surface frame timeout pts=${bufferInfo.presentationTimeUs}")
                    }
                    onRendered?.invoke(bufferInfo.presentationTimeUs)
                }
            }
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { extractor.release() }
        }
    }

    private fun awaitSurfaceFrame(timeoutMs: Long): Boolean {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        synchronized(frameLock) {
            while (frameGen <= waitGen && running) {
                val left = deadline - SystemClock.uptimeMillis()
                if (left <= 0L) return false
                frameLock.wait(left)
            }
            if (frameGen > waitGen) {
                waitGen = frameGen
                return true
            }
            return false
        }
    }

    private fun exportTextureInternal(
        uri: Uri,
        decodeSurface: Surface,
        outputWidth: Int,
        outputHeight: Int,
        encodeHook: EncodeHook,
        onProgress: (Float) -> Unit,
    ): String {
        val extractor = MediaExtractor()
        extractor.setDataSource(context, uri, null)
        val videoTrack = selectTrack(extractor, "video/")
        require(videoTrack >= 0) { "Video track not found" }
        val inFormat = extractor.getTrackFormat(videoTrack)
        val durationUs = if (inFormat.containsKey(MediaFormat.KEY_DURATION)) {
            inFormat.getLong(MediaFormat.KEY_DURATION)
        } else {
            0L
        }
        val frameRate = if (inFormat.containsKey(MediaFormat.KEY_FRAME_RATE)) {
            inFormat.getInteger(MediaFormat.KEY_FRAME_RATE)
        } else {
            30
        }
        extractor.release()

        val fileName = "LanvizeBeauty_${System.currentTimeMillis()}.mp4"
        val cacheFile = java.io.File(context.cacheDir, fileName)
        encodeBeautyVideoToSurface(
            uri,
            cacheFile.absolutePath,
            decodeSurface,
            align2(outputWidth),
            align2(outputHeight),
            frameRate,
            durationUs,
            encodeHook,
            onProgress,
        )

        if (!cacheFile.exists() || cacheFile.length() == 0L) {
            runCatching { cacheFile.delete() }
            throw IOException("Video encode failed: storage may be full")
        }
        return saveVideoToGallery(cacheFile, fileName).also {
            runCatching { cacheFile.delete() }
        }
    }

    private fun encodeBeautyVideoToSurface(
        uri: Uri,
        outputPath: String,
        decodeSurface: Surface,
        outputWidth: Int,
        outputHeight: Int,
        frameRate: Int,
        durationUs: Long,
        encodeHook: EncodeHook,
        onProgress: (Float) -> Unit,
    ) {
        var encoder: MediaCodec? = null
        muxer = null
        muxerStarted = false
        videoTrackIndex = -1
        audioExtractor = null
        audioFormat = null
        audioMuxTrack = -1
        resetSurfaceFrameGate()

        try {
            muxer = MediaMuxer(outputPath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            prepareAudioTrack(uri)

            encoder = createSurfaceEncoder(outputWidth, outputHeight, frameRate)
            val encoderInput = encoder.createInputSurface()
            encoder.start()
            encodeHook.onPrepare(encoderInput)

            val encInfo = MediaCodec.BufferInfo()
            decodeToSurface(
                uri = uri,
                surface = decodeSurface,
                pacing = false,
                awaitRendered = true,
                onSize = { _, _, _ -> },
                onRendered = { ptsUs ->
                    encodeHook.onFrame(ptsUs)
                    drainEncoder(encoder!!, encInfo, endOfStream = false)
                    if (durationUs > 0) {
                        onProgress((ptsUs.toFloat() / durationUs).coerceIn(0f, 0.99f))
                    }
                },
                audioClockUs = { -1L },
            )

            encoder.signalEndOfInputStream()
            drainEncoder(encoder, encInfo, endOfStream = true)
            if (muxerStarted) {
                writeAudioSamples()
            }
            onProgress(1f)
        } finally {
            runCatching { encodeHook.onFinish() }
            runCatching { encoder?.stop() }
            runCatching { encoder?.release() }
            runCatching { if (muxerStarted) muxer?.stop() }
            runCatching { muxer?.release() }
            muxer = null
            runCatching { audioExtractor?.release() }
            audioExtractor = null
            audioFormat = null
            audioMuxTrack = -1
        }
    }

    private fun createSurfaceEncoder(width: Int, height: Int, frameRate: Int): MediaCodec {
        val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_BIT_RATE, estimateBitrate(width, height))
            setInteger(MediaFormat.KEY_FRAME_RATE, if (frameRate > 0) frameRate else 30)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
        }
        return MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC).apply {
            configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        }
    }

    // ------------------------------------------------------------------
    // Export: decode -> beauty -> encode -> mux (audio passthrough)
    // ------------------------------------------------------------------

    private fun exportInternal(uri: Uri, rotation: Int, mirror: Boolean, onProgress: (Float) -> Unit): String {
        val extractor = MediaExtractor()
        extractor.setDataSource(context, uri, null)
        val videoTrack = selectTrack(extractor, "video/")
        require(videoTrack >= 0) { "Video track not found" }
        val inFormat = extractor.getTrackFormat(videoTrack)
        val durationUs = if (inFormat.containsKey(MediaFormat.KEY_DURATION)) inFormat.getLong(MediaFormat.KEY_DURATION) else 0L
        val frameRate = if (inFormat.containsKey(MediaFormat.KEY_FRAME_RATE)) inFormat.getInteger(MediaFormat.KEY_FRAME_RATE) else 30
        extractor.release()

        val fileName = "LanvizeBeauty_${System.currentTimeMillis()}.mp4"
        val cacheFile = java.io.File(context.cacheDir, fileName)

        // Decode and encode beautified I420 per frame to temp mp4 (audio passthrough follows)
        encodeBeautyVideo(uri, cacheFile.absolutePath, frameRate, durationUs, rotation, mirror, onProgress)

        // Validate output: mux may produce missing/empty files when storage is full — block false success
        if (!cacheFile.exists() || cacheFile.length() == 0L) {
            runCatching { cacheFile.delete() }
            throw IOException("Video encode failed: storage may be full")
        }

        // Save to gallery
        return saveVideoToGallery(cacheFile, fileName).also {
            runCatching { cacheFile.delete() }
        }
    }

    // Muxer state for the current export session
    private var muxer: MediaMuxer? = null
    private var muxerStarted = false
    private var videoTrackIndex = -1
    // Audio passthrough: addTrack must happen before muxer.start(), so prepare early
    private var audioExtractor: MediaExtractor? = null
    private var audioFormat: MediaFormat? = null
    private var audioMuxTrack = -1

    private fun encodeBeautyVideo(
        uri: Uri,
        outputPath: String,
        frameRate: Int,
        durationUs: Long,
        userRotation: Int,
        mirror: Boolean,
        onProgress: (Float) -> Unit,
    ) {
        val extractor = MediaExtractor()
        var decoder: MediaCodec? = null
        var encoder: MediaCodec? = null

        muxer = null
        muxerStarted = false
        videoTrackIndex = -1
        audioExtractor = null
        audioFormat = null
        audioMuxTrack = -1

        val beautyService = requireService()

        try {
            extractor.setDataSource(context, uri, null)
            val vTrack = selectTrack(extractor, "video/")
            require(vTrack >= 0) { "Video track not found" }
            extractor.selectTrack(vTrack)
            val inFormat = extractor.getTrackFormat(vTrack)
            val mime = inFormat.getString(MediaFormat.KEY_MIME)!!
            val metaRotation = if (inFormat.containsKey(MediaFormat.KEY_ROTATION)) inFormat.getInteger(MediaFormat.KEY_ROTATION) else 0
            // Apply user rotation; SDK rotates/mirrors inside processImage
            val rotation = (metaRotation + userRotation % 360 + 360) % 360

            decoder = MediaCodec.createDecoderByType(mime)
            decoder.configure(inFormat, null, null, 0)
            decoder.start()

            muxer = MediaMuxer(outputPath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)

            // Prepare audio track early: addTrack must complete before muxer.start()
            prepareAudioTrack(uri)

            val bufferInfo = MediaCodec.BufferInfo()
            val encInfo = MediaCodec.BufferInfo()
            var inputDone = false
            var decodeDone = false

            while (!decodeDone && running) {
                if (!inputDone) {
                    val inIndex = decoder.dequeueInputBuffer(TIMEOUT_US)
                    if (inIndex >= 0) {
                        val inputBuffer = decoder.getInputBuffer(inIndex)!!
                        val sampleSize = extractor.readSampleData(inputBuffer, 0)
                        if (sampleSize < 0) {
                            decoder.queueInputBuffer(inIndex, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            decoder.queueInputBuffer(inIndex, 0, sampleSize, extractor.sampleTime, 0)
                            extractor.advance()
                        }
                    }
                }

                val outIndex = decoder.dequeueOutputBuffer(bufferInfo, TIMEOUT_US)
                if (outIndex >= 0) {
                    val eos = bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                    if (bufferInfo.size > 0) {
                        val image = runCatching { decoder.getOutputImage(outIndex) }.getOrNull()
                        if (image != null) {
                            // Create encoder after first frame establishes size
                            if (encoder == null) {
                                val isSwapped = rotation == 90 || rotation == 270
                                val outW = align2(if (isSwapped) image.height else image.width)
                                val outH = align2(if (isSwapped) image.width else image.height)
                                encoder = createEncoder(outW, outH, frameRate).also { it.start() }
                            }

                            val enc = encoder!!
                            processOneFrame(beautyService, image, rotation, mirror) { i420, w, h ->
                                feedEncoder(enc, i420, w, h, bufferInfo.presentationTimeUs)
                            }
                            image.close()

                            drainEncoder(enc, encInfo, endOfStream = false)

                            if (durationUs > 0) {
                                onProgress((bufferInfo.presentationTimeUs.toFloat() / durationUs).coerceIn(0f, 0.99f))
                            }
                        }
                    }
                    decoder.releaseOutputBuffer(outIndex, false)
                    if (eos) decodeDone = true
                }
            }

            // Signal encoder EOS and drain remaining output
            encoder?.let { enc ->
                signalEncoderEos(enc)
                drainEncoder(enc, encInfo, endOfStream = true)
            }

            // Passthrough audio track (track added before muxer.start())
            if (muxerStarted) {
                writeAudioSamples()
            }
            onProgress(1f)
        } finally {
            runCatching { decoder?.stop() }
            runCatching { decoder?.release() }
            runCatching { encoder?.stop() }
            runCatching { encoder?.release() }
            runCatching { if (muxerStarted) muxer?.stop() }
            runCatching { muxer?.release() }
            muxer = null
            runCatching { audioExtractor?.release() }
            audioExtractor = null
            audioFormat = null
            audioMuxTrack = -1
            runCatching { extractor.release() }
        }
    }

    private fun createEncoder(width: Int, height: Int, frameRate: Int): MediaCodec {
        val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
            setInteger(MediaFormat.KEY_BIT_RATE, estimateBitrate(width, height))
            setInteger(MediaFormat.KEY_FRAME_RATE, if (frameRate > 0) frameRate else 30)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
        }
        return MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC).apply {
            configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        }
    }

    private fun feedEncoder(encoder: MediaCodec, i420: ByteArray, width: Int, height: Int, ptsUs: Long) {
        val inIndex = encoder.dequeueInputBuffer(TIMEOUT_US)
        if (inIndex < 0) return
        val image = encoder.getInputImage(inIndex)
        if (image == null) {
            encoder.queueInputBuffer(inIndex, 0, 0, ptsUs, 0)
            return
        }
        writeI420ToImage(image, i420, width, height)
        val size = width * height * 3 / 2
        encoder.queueInputBuffer(inIndex, 0, size, ptsUs, 0)
    }

    /**
     * Drain encoder output into muxer; on first output format, add video track and start muxer.
     */
    private fun drainEncoder(encoder: MediaCodec, info: MediaCodec.BufferInfo, endOfStream: Boolean) {
        val mux = muxer ?: return
        loop@ while (true) {
            val index = encoder.dequeueOutputBuffer(info, if (endOfStream) TIMEOUT_US else 0)
            when {
                index == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                    if (!endOfStream) break@loop
                }
                index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    if (!muxerStarted) {
                        videoTrackIndex = mux.addTrack(encoder.outputFormat)
                        // Audio track must be added before start()
                        audioFormat?.let { audioMuxTrack = mux.addTrack(it) }
                        mux.start()
                        muxerStarted = true
                    }
                }
                index >= 0 -> {
                    val encoded = encoder.getOutputBuffer(index)!!
                    if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) info.size = 0
                    if (info.size > 0 && muxerStarted) {
                        encoded.position(info.offset)
                        encoded.limit(info.offset + info.size)
                        mux.writeSampleData(videoTrackIndex, encoded, info)
                    }
                    encoder.releaseOutputBuffer(index, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break@loop
                }
            }
        }
    }

    private fun signalEncoderEos(encoder: MediaCodec) {
        val inIndex = encoder.dequeueInputBuffer(TIMEOUT_US)
        if (inIndex >= 0) {
            encoder.queueInputBuffer(inIndex, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
        }
    }

    /**
     * Open and select source audio track, record format for [drainEncoder] to addTrack before muxer.start().
     * Skips silently if no audio (video-only export).
     */
    private fun prepareAudioTrack(uri: Uri) {
        try {
            val extractor = MediaExtractor()
            extractor.setDataSource(context, uri, null)
            val audioTrack = selectTrack(extractor, "audio/")
            if (audioTrack < 0) {
                extractor.release()
                return
            }
            extractor.selectTrack(audioTrack)
            audioExtractor = extractor
            audioFormat = extractor.getTrackFormat(audioTrack)
        } catch (e: Exception) {
            Log.e(TAG, "prepareAudioTrack error: ${e.message}", e)
            runCatching { audioExtractor?.release() }
            audioExtractor = null
            audioFormat = null
        }
    }

    /**
     * Passthrough selected audio samples into muxer. Track already added before muxer.start(); copy data only.
     */
    private fun writeAudioSamples() {
        val mux = muxer ?: return
        val extractor = audioExtractor ?: return
        val format = audioFormat ?: return
        if (audioMuxTrack < 0) return
        try {
            val maxSize = if (format.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) format.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE) else 256 * 1024
            val buffer = ByteBuffer.allocate(maxSize)
            val info = MediaCodec.BufferInfo()

            while (running) {
                val size = extractor.readSampleData(buffer, 0)
                if (size < 0) break
                info.offset = 0
                info.size = size
                info.presentationTimeUs = extractor.sampleTime
                info.flags = if (extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0
                mux.writeSampleData(audioMuxTrack, buffer, info)
                extractor.advance()
            }
        } catch (e: Exception) {
            Log.e(TAG, "writeAudioSamples error: ${e.message}", e)
        }
    }

    // ------------------------------------------------------------------
    // Utilities
    // ------------------------------------------------------------------

    private fun requireService(): BeautyService = BeautyManager.getBeautyService()

    private fun selectTrack(extractor: MediaExtractor, prefix: String): Int {
        for (i in 0 until extractor.trackCount) {
            val mime = extractor.getTrackFormat(i).getString(MediaFormat.KEY_MIME) ?: continue
            if (mime.startsWith(prefix)) return i
        }
        return -1
    }

    private fun readRotation(format: MediaFormat): Int {
        return if (format.containsKey(MediaFormat.KEY_ROTATION)) {
            ((format.getInteger(MediaFormat.KEY_ROTATION) % 360) + 360) % 360
        } else {
            0
        }
    }

    private fun videoPixelSize(format: MediaFormat): Pair<Int, Int> {
        var width = format.getInteger(MediaFormat.KEY_WIDTH)
        var height = format.getInteger(MediaFormat.KEY_HEIGHT)
        if (format.containsKey("crop-left") && format.containsKey("crop-right") &&
            format.containsKey("crop-top") && format.containsKey("crop-bottom")
        ) {
            width = format.getInteger("crop-right") - format.getInteger("crop-left") + 1
            height = format.getInteger("crop-bottom") - format.getInteger("crop-top") + 1
        }
        return width to height
    }

    private fun align2(value: Int): Int = value and 1.inv()

    private fun estimateBitrate(width: Int, height: Int): Int {
        // ~0.2 bpp @30fps rule of thumb
        return (width.toLong() * height * 30 * 2 / 10).toInt().coerceIn(1_000_000, 20_000_000)
    }

    /**
     * Write I420 into encoder input Image planes, adapting to rowStride/pixelStride (I420 / semi-planar).
     */
    private fun writeI420ToImage(image: Image, i420: ByteArray, width: Int, height: Int) {
        val ySize = width * height
        val uvW = (width + 1) shr 1
        val uvH = (height + 1) shr 1
        val uSize = uvW * uvH

        val planes = image.planes

        // Y plane
        copyPlane(planes[0].buffer, planes[0].rowStride, planes[0].pixelStride, i420, 0, width, height)
        // U plane (U before V in I420)
        copyPlane(planes[1].buffer, planes[1].rowStride, planes[1].pixelStride, i420, ySize, uvW, uvH)
        // V plane
        copyPlane(planes[2].buffer, planes[2].rowStride, planes[2].pixelStride, i420, ySize + uSize, uvW, uvH)
    }

    private fun copyPlane(
        dst: ByteBuffer,
        rowStride: Int,
        pixelStride: Int,
        src: ByteArray,
        srcOffset: Int,
        width: Int,
        height: Int,
    ) {
        val capacity = dst.capacity()
        if (pixelStride == 1 && rowStride == width) {
            dst.position(0)
            dst.put(src, srcOffset, minOf(width * height, capacity))
            return
        }
        if (pixelStride == 1) {
            for (row in 0 until height) {
                val pos = row * rowStride
                if (pos >= capacity) break
                dst.position(pos)
                dst.put(src, srcOffset + row * width, minOf(width, capacity - pos))
            }
            return
        }
        // Semi-planar (pixelStride > 1): absolute per-pixel writes to avoid last-row overrun
        for (row in 0 until height) {
            val rowBase = row * rowStride
            if (rowBase >= capacity) break
            val srcRow = srcOffset + row * width
            for (col in 0 until width) {
                val dstIndex = rowBase + col * pixelStride
                if (dstIndex >= capacity) break
                dst.put(dstIndex, src[srcRow + col])
            }
        }
    }

    private fun saveVideoToGallery(file: java.io.File, displayName: String): String {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, displayName)
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.Video.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MOVIES}/LanvizeBeauty")
                put(MediaStore.Video.Media.IS_PENDING, 1)
            }
        }

        val collection = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        } else {
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        }

        val uri = resolver.insert(collection, values) ?: throw IllegalStateException("MediaStore insert failed")
        try {
            resolver.openOutputStream(uri).use { out ->
                requireNotNull(out) { "Failed to open output stream" }
                // Disk full: copy/flush/close may throw IOException; caught by outer handler
                file.inputStream().use { it.copyTo(out) }
                out.flush()
            }
        } catch (e: Exception) {
            // Write failed: delete stale (empty/incomplete) MediaStore entry to avoid corrupt gallery item, then rethrow
            runCatching { resolver.delete(uri, null, null) }
            throw e
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            values.clear()
            values.put(MediaStore.Video.Media.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
        }
        return displayName
    }
}
