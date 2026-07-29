package com.lanvize.beauty.render

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.util.Log

/**
 * Video preview audio: decode source audio to PCM via [AudioTrack], loop playback.
 *
 * Also serves as **A/V sync master clock**: [positionUs] derives in-loop position from
 * [AudioTrack] playback head (hardware samples played), so [VideoBeautyDecoder] aligns video to audio
 * and avoids drift from separate clocks. Returns -1 with no audio track; video falls back to local pacing.
 */
class VideoAudioPlayer(private val context: Context) {

    companion object {
        private const val TAG = "VideoAudioPlayer"
        private const val TIMEOUT_US = 10_000L
    }

    @Volatile
    private var running = false
    private var thread: Thread? = null

    // ---- Master clock state (read by video thread) ----
    @Volatile
    private var audioTrack: AudioTrack? = null
    @Volatile
    private var sampleRate = 0
    @Volatile
    private var clockReady = false
    // Total frames per loop (per channel). Measured after first loop for modulo position.
    @Volatile
    private var framesPerLoop = -1L

    fun isRunning(): Boolean = running

    /**
     * Current audio position in microseconds within one loop (0..duration). <0 if clock unavailable (no track / not started).
     *
     * From [AudioTrack.getPlaybackHeadPosition] (includes buffer/hardware latency);
     * [framesPerLoop] modulo wraps loop restarts without edge cases.
     */
    fun positionUs(): Long {
        if (!clockReady) return -1L
        val track = audioTrack ?: return -1L
        val rate = sampleRate
        if (rate <= 0) return -1L
        val head = track.playbackHeadPosition.toLong() and 0xFFFFFFFFL
        val fpl = framesPerLoop
        val pos = if (fpl > 0) head % fpl else head
        return pos * 1_000_000L / rate
    }

    /** Start loop playback; no-op if already playing. */
    fun start(uri: Uri) {
        if (running) return
        running = true
        thread = Thread {
            try {
                playLoop(uri)
            } catch (e: Throwable) {
                Log.e(TAG, "audio play error: ${e.message}")
            } finally {
                running = false
                clockReady = false
            }
        }.also { it.start() }
    }

    fun stop() {
        running = false
        runCatching { thread?.join(800) }
        thread = null
        clockReady = false
        audioTrack = null
        framesPerLoop = -1L
    }

    private fun playLoop(uri: Uri) {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        var track: AudioTrack? = null
        try {
            extractor.setDataSource(context, uri, null)
            val trackIndex = selectAudioTrack(extractor)
            if (trackIndex < 0) {
                // No audio track: exit quietly (positionUs stays -1; video self-paces)
                return
            }
            extractor.selectTrack(trackIndex)

            val format = extractor.getTrackFormat(trackIndex)
            val mime = format.getString(MediaFormat.KEY_MIME) ?: return
            val rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            val channelCount = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            val bytesPerFrame = channelCount * 2 // PCM 16-bit

            track = createAudioTrack(rate, channelCount)
            track.play()
            audioTrack = track
            sampleRate = rate
            clockReady = true

            codec = MediaCodec.createDecoderByType(mime)
            codec.configure(format, null, null, 0)
            codec.start()

            val info = MediaCodec.BufferInfo()
            var firstLoop = true
            // Outer loop: seek to start after each full pass until stop()
            while (running) {
                extractor.seekTo(0, MediaExtractor.SEEK_TO_CLOSEST_SYNC)
                codec.flush()
                var inputDone = false
                var outputDone = false
                var bytesWritten = 0L
                while (!outputDone && running) {
                    if (!inputDone) {
                        val inIndex = codec.dequeueInputBuffer(TIMEOUT_US)
                        if (inIndex >= 0) {
                            val inputBuffer = codec.getInputBuffer(inIndex)!!
                            val size = extractor.readSampleData(inputBuffer, 0)
                            if (size < 0) {
                                codec.queueInputBuffer(inIndex, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                inputDone = true
                            } else {
                                codec.queueInputBuffer(inIndex, 0, size, extractor.sampleTime, 0)
                                extractor.advance()
                            }
                        }
                    }

                    val outIndex = codec.dequeueOutputBuffer(info, TIMEOUT_US)
                    if (outIndex >= 0) {
                        if (info.size > 0) {
                            val outBuffer = codec.getOutputBuffer(outIndex)!!
                            val chunk = ByteArray(info.size)
                            outBuffer.position(info.offset)
                            outBuffer.get(chunk)
                            outBuffer.clear()
                            // Blocking write; AudioTrack buffer naturally paces real-time playback
                            track.write(chunk, 0, chunk.size)
                            if (firstLoop) bytesWritten += info.size
                        }
                        codec.releaseOutputBuffer(outIndex, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
                    }
                }
                // After first loop, frames per loop for modulo (constant across loops)
                if (firstLoop && bytesWritten > 0 && bytesPerFrame > 0) {
                    framesPerLoop = bytesWritten / bytesPerFrame
                    firstLoop = false
                }
            }
        } finally {
            audioTrack = null
            clockReady = false
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { track?.stop() }
            runCatching { track?.release() }
            runCatching { extractor.release() }
        }
    }

    private fun createAudioTrack(sampleRate: Int, channelCount: Int): AudioTrack {
        val channelConfig = if (channelCount >= 2) {
            AudioFormat.CHANNEL_OUT_STEREO
        } else {
            AudioFormat.CHANNEL_OUT_MONO
        }
        val minBufferSize = AudioTrack.getMinBufferSize(
            sampleRate, channelConfig, AudioFormat.ENCODING_PCM_16BIT,
        )
        val bufferSize = if (minBufferSize > 0) minBufferSize * 2 else sampleRate * channelCount * 2
        return AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
                    .build(),
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(sampleRate)
                    .setChannelMask(channelConfig)
                    .build(),
            )
            .setBufferSizeInBytes(bufferSize)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
    }

    private fun selectAudioTrack(extractor: MediaExtractor): Int {
        for (i in 0 until extractor.trackCount) {
            val mime = extractor.getTrackFormat(i).getString(MediaFormat.KEY_MIME) ?: continue
            if (mime.startsWith("audio/")) return i
        }
        return -1
    }
}
