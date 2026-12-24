package net.devemperor.symbolon.media

import android.media.MediaCodec
import android.media.MediaCodecInfo.CodecCapabilities
import android.media.MediaCodecInfo.VideoCapabilities
import android.media.MediaCodecList
import android.media.MediaFormat
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.util.Size
import android.view.Surface

/** Turns what is drawn on its [surface] into H.264. */
class VideoEncoder(val size: Size, fps: Int, rate: Int, keyEvery: Int, private val out: (kind: Int, data: ByteArray, microseconds: Long) -> Unit, private val failed: () -> Unit) {
    private val thread = HandlerThread("encoder").apply { start() }
    private val codec: MediaCodec
    val surface: Surface

    /** What a decoder needs before the first picture. It comes only once, so it goes in front of every key picture. */
    private var start = ByteArray(0)
    private var asked = 0L
    @Volatile private var closed = false

    /** When the last picture came out. */
    @Volatile var last = 0L
        private set

    init {
        val full = format(fps, rate, keyEvery, true)
        val (opened, input) = try {
            open(full)
        } catch (_: Exception) {
            // some devices refuse a wish they do not know instead of ignoring it
            open(format(fps, rate, keyEvery, false))
        }
        codec = opened
        surface = input
    }

    private fun format(fps: Int, rate: Int, keyEvery: Int, full: Boolean) = MediaFormat.createVideoFormat(TYPE, size.width, size.height).apply {
        setInteger(MediaFormat.KEY_COLOR_FORMAT, CodecCapabilities.COLOR_FormatSurface)
        setInteger(MediaFormat.KEY_BIT_RATE, rate)
        setInteger(MediaFormat.KEY_FRAME_RATE, fps)
        setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, keyEvery)
        // a screen on which nothing moves gives no pictures, and the last one would stay blurred
        setLong(MediaFormat.KEY_REPEAT_PREVIOUS_FRAME_AFTER, 100_000)
        if (!full) return@apply
        setInteger(MediaFormat.KEY_COLOR_STANDARD, MediaFormat.COLOR_STANDARD_BT709)
        setInteger(MediaFormat.KEY_COLOR_RANGE, MediaFormat.COLOR_RANGE_LIMITED)
        setInteger(MediaFormat.KEY_COLOR_TRANSFER, MediaFormat.COLOR_TRANSFER_SDR_VIDEO)
        setInteger(MediaFormat.KEY_PRIORITY, 0)
        setInteger(MediaFormat.KEY_MAX_B_FRAMES, 0)
        setFloat(MediaFormat.KEY_MAX_FPS_TO_ENCODER, fps.toFloat())
        if (Build.VERSION.SDK_INT >= 30) setInteger(MediaFormat.KEY_LATENCY, 1)
    }

    private fun open(format: MediaFormat): Pair<MediaCodec, Surface> {
        val codec = MediaCodec.createEncoderByType(TYPE)
        try {
            codec.setCallback(object : MediaCodec.Callback() {
                override fun onInputBufferAvailable(codec: MediaCodec, index: Int) {}
                override fun onOutputFormatChanged(codec: MediaCodec, format: MediaFormat) {}
                override fun onError(codec: MediaCodec, e: MediaCodec.CodecException) {
                    if (!closed) failed()
                }

                override fun onOutputBufferAvailable(codec: MediaCodec, index: Int, info: MediaCodec.BufferInfo) {
                    if (closed) return
                    val data = try {
                        val buffer = codec.getOutputBuffer(index)!!
                        ByteArray(info.size).also {
                            buffer.position(info.offset)
                            buffer.get(it)
                        }.also { codec.releaseOutputBuffer(index, false) }
                    } catch (_: IllegalStateException) {
                        return
                    }
                    if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) {
                        start = data
                        return
                    }
                    last = SystemClock.uptimeMillis()
                    val key = info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME != 0
                    out(if (key) Kind.KEY else Kind.PICTURE, if (key) start + data else data, info.presentationTimeUs)
                }
            }, Handler(thread.looper))
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            val input = codec.createInputSurface()
            codec.start()
            return codec to input
        } catch (e: Exception) {
            codec.release()
            throw e
        }
    }

    /** At most twice a second: on a slow connection, one key picture after the other would make it even slower. */
    fun wantKey(): Boolean {
        val now = SystemClock.uptimeMillis()
        if (closed || now - asked < 500) return false
        asked = now
        return runCatching { codec.setParameters(Bundle().apply { putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0) }) }.isSuccess
    }

    fun setRate(bits: Int) {
        if (!closed) runCatching { codec.setParameters(Bundle().apply { putInt(MediaCodec.PARAMETER_KEY_VIDEO_BITRATE, bits) }) }
    }

    fun close() {
        if (closed) return
        closed = true
        runCatching { codec.stop() }
        codec.release()
        surface.release()
        thread.quitSafely()
    }

    companion object {
        const val TYPE = MediaFormat.MIMETYPE_VIDEO_AVC

        /** The largest size of this shape that is at most [longest] long and that the phone can encode. */
        fun fit(width: Int, height: Int, longest: Int): Size {
            val can = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.filter { it.isEncoder && TYPE in it.supportedTypes }
                .mapNotNull { it.getCapabilitiesForType(TYPE).videoCapabilities }
            return fit(width, height, longest) { w, h -> can.any { it.takes(w, h) } }
        }

        private fun VideoCapabilities.takes(width: Int, height: Int) = runCatching { isSizeSupported(width, height) }.getOrDefault(false)

        fun fit(width: Int, height: Int, longest: Int, takes: (Int, Int) -> Boolean): Size {
            var long = minOf(longest, maxOf(width, height))
            while (long >= 320) {
                val part = long.toDouble() / maxOf(width, height)
                // exact is better than round, but not every encoder takes every size
                for (step in intArrayOf(2, 16)) {
                    val w = (width * part / step).toInt() * step
                    val h = (height * part / step).toInt() * step
                    if (takes(w, h)) return Size(w, h)
                }
                long -= 16
            }
            return Size(320, 320 * height / width / 16 * 16)
        }
    }
}
