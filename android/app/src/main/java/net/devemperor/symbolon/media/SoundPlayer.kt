package net.devemperor.symbolon.media

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Process
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** Plays sound that arrives in packets of ten milliseconds: 48 kHz, 16 bit, stereo. Nothing arrives while it is silent. */
class SoundPlayer {
    private val waiting = ArrayBlockingQueue<ByteArray>(MOST)
    @Volatile private var running = true

    private val thread = thread(name = "sound") {
        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
        val format = AudioFormat.Builder().setSampleRate(RATE).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).build()
        val least = AudioTrack.getMinBufferSize(RATE, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT)
        val track = try {
            AudioTrack.Builder()
                .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    // the PC may be playing the sound of this phone at the same time, and it would go round in circles
                    .setAllowedCapturePolicy(AudioAttributes.ALLOW_CAPTURE_BY_NONE).build())
                .setAudioFormat(format)
                .setBufferSizeInBytes(maxOf(least, RESERVE.size * 2))
                .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
                .build()
        } catch (_: RuntimeException) {
            return@thread
        }
        try {
            track.play()
            var played = 0L
            while (running) {
                val packet = waiting.poll(300, TimeUnit.MILLISECONDS) ?: continue
                // after a break, a little silence in front bridges what the network needs from time to time
                if (System.nanoTime() - played > 60_000_000) track.write(RESERVE, 0, RESERVE.size)
                track.write(packet, 0, packet.size)
                played = System.nanoTime()
            }
        } catch (_: InterruptedException) {
            // closed
        } catch (_: IllegalStateException) {
            // Android has taken the output away
        } finally {
            track.release()
        }
    }

    /** If more is waiting than the ear forgives, the oldest is left out. */
    fun play(packet: ByteArray) {
        while (running && !waiting.offer(packet)) waiting.poll()
    }

    fun close() {
        running = false
        thread.interrupt()
    }

    private companion object {
        const val RATE = 48_000
        const val MOST = 12
        val RESERVE = ByteArray(RATE / 1000 * 40 * 4)
    }
}
