package net.devemperor.symbolon.media

import android.media.MediaCodec
import android.media.MediaCodecInfo.CodecCapabilities
import android.media.MediaFormat
import android.os.Build
import android.util.Size
import android.view.Surface
import java.nio.ByteBuffer
import kotlin.concurrent.thread

/** Shows H.264 on a [surface], every picture as soon as it is there. It begins with [key], a picture that stands on its own. */
class VideoDecoder(surface: Surface, size: Size, key: ByteArray, private val failed: () -> Unit) {
    private val codec = MediaCodec.createDecoderByType(TYPE)
    @Volatile private var closed = false
    private val thread: Thread

    init {
        try {
            configure(surface, size, key)
            codec.start()
        } catch (e: Exception) {
            codec.release()
            throw e
        }
        thread = thread(name = "decoder") { show() }
    }

    private fun configure(surface: Surface, size: Size, key: ByteArray) {
        val format = MediaFormat.createVideoFormat(TYPE, size.width, size.height)
        beginning(key)?.let { format.setByteBuffer("csd-0", ByteBuffer.wrap(it)) }
        format.setInteger(MediaFormat.KEY_PRIORITY, 0)
        if (Build.VERSION.SDK_INT >= 30) {
            // otherwise some decoders keep several pictures back
            val able = runCatching { codec.codecInfo.getCapabilitiesForType(TYPE).isFeatureSupported(CodecCapabilities.FEATURE_LowLatency) }.getOrDefault(false)
            if (able) format.setInteger(MediaFormat.KEY_LOW_LATENCY, 1)
        }
        codec.configure(format, surface, null, 0)
    }

    /** False if it cannot take it. Then the next one has to be a key picture. */
    fun feed(data: ByteArray): Boolean {
        repeat(30) {
            synchronized(this) {
                if (closed) return false
                try {
                    val index = codec.dequeueInputBuffer(5_000)
                    if (index >= 0) {
                        codec.getInputBuffer(index)!!.apply { clear() }.put(data)
                        codec.queueInputBuffer(index, 0, data.size, System.nanoTime() / 1000, 0)
                        return true
                    }
                } catch (_: RuntimeException) {
                    broken()
                    return false
                }
            }
        }
        return false
    }

    private fun show() {
        val info = MediaCodec.BufferInfo()
        while (!closed) {
            try {
                var index = codec.dequeueOutputBuffer(info, 8_000)
                // only the newest counts
                while (index >= 0) {
                    val next = codec.dequeueOutputBuffer(info, 0)
                    codec.releaseOutputBuffer(index, next < 0)
                    index = next
                }
            } catch (_: IllegalStateException) {
                broken()
                return
            }
        }
    }

    private fun broken() {
        if (!closed) failed()
    }

    /** The surface may be taken away after this. */
    fun close() {
        synchronized(this) {
            if (closed) return
            closed = true
        }
        if (Thread.currentThread() != thread) thread.join(500)
        runCatching { codec.stop() }
        codec.release()
    }

    private companion object {
        const val TYPE = MediaFormat.MIMETYPE_VIDEO_AVC

        /** What describes the pictures (SPS and PPS), which stands in front of every key picture. */
        fun beginning(key: ByteArray): ByteArray? {
            var i = 0
            while (i + 3 < key.size) {
                if (key[i] == 0.toByte() && key[i + 1] == 0.toByte() && key[i + 2] == 1.toByte()) {
                    val type = key[i + 3].toInt() and 0x1f
                    if (type != SPS && type != PPS && type != DELIMITER) {
                        val end = if (i > 0 && key[i - 1] == 0.toByte()) i - 1 else i
                        return if (end > 0) key.copyOf(end) else null
                    }
                    i += 3
                }
                i++
            }
            return null
        }

        const val SPS = 7
        const val PPS = 8
        const val DELIMITER = 9
    }
}
