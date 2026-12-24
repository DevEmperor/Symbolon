package net.devemperor.symbolon.media

import android.annotation.SuppressLint
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.AutomaticGainControl
import android.media.projection.MediaProjection
import android.os.Process
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.concurrent.thread
import kotlin.math.abs

/** Records sound in packets of ten milliseconds: 48 kHz, 16 bit, little-endian. Silence is not sent. */
class SoundCapture private constructor(private val record: AudioRecord, private val channels: Int, private val out: (data: ByteArray, microseconds: Long) -> Unit, private val failed: () -> Unit) {
    @Volatile private var running = true
    /** Nothing is sent meanwhile, but the microphone stays open. */
    @Volatile var muted = false
    /** How loud it was at last, 0 to 1. */
    @Volatile var level = 0f
        private set

    private val thread = thread(name = "sound") {
        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
        val packet = ByteArray(RATE / 100 * 2 * channels)
        val samples = ByteBuffer.wrap(packet).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        var quiet = 0
        var failures = 0
        runCatching { record.startRecording() }.onFailure { failures = MOST_FAILURES }
        while (running) {
            val got = if (failures < MOST_FAILURES) record.read(packet, 0, packet.size) else -1
            if (got != packet.size) {
                if (++failures > MOST_FAILURES) {
                    if (running) failed()
                    break
                }
                Thread.sleep(10)
                continue
            }
            failures = 0
            var loudest = 0
            for (i in 0 until samples.capacity()) loudest = maxOf(loudest, abs(samples[i].toInt()))
            level = loudest / 32768f
            quiet = if (loudest <= 2 || muted) quiet + 1 else 0
            if (quiet < 50 && !muted) out(packet.copyOf(), System.nanoTime() / 1000)
        }
        runCatching { record.stop() }
        record.release()
    }

    fun close() {
        running = false
        if (Thread.currentThread() !== thread) thread.join(500)
    }

    companion object {
        const val RATE = 48_000
        private const val MOST_FAILURES = 50

        private fun format(channels: Int) = AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(RATE)
            .setChannelMask(if (channels == 2) AudioFormat.CHANNEL_IN_STEREO else AudioFormat.CHANNEL_IN_MONO).build()

        /** What the apps of the phone play. Some of them do not allow that. */
        @SuppressLint("MissingPermission")  // it fails without, and the caller goes on without sound
        fun ofPhone(projection: MediaProjection, out: (ByteArray, Long) -> Unit, failed: () -> Unit): SoundCapture? = runCatching {
            val what = AudioPlaybackCaptureConfiguration.Builder(projection)
                .addMatchingUsage(AudioAttributes.USAGE_MEDIA).addMatchingUsage(AudioAttributes.USAGE_GAME).addMatchingUsage(AudioAttributes.USAGE_UNKNOWN).build()
            val record = AudioRecord.Builder().setAudioFormat(format(2)).setBufferSizeInBytes(RATE / 100 * 4 * 8).setAudioPlaybackCaptureConfig(what).build()
            SoundCapture(record, 2, out, failed)
        }.getOrNull()

        @SuppressLint("MissingPermission")
        fun ofMicrophone(clear: Boolean, out: (ByteArray, Long) -> Unit, failed: () -> Unit): SoundCapture? = runCatching {
            // for speech, Android takes the echo and the noise away; for music that would do harm
            val source = if (clear) MediaRecorder.AudioSource.VOICE_COMMUNICATION else MediaRecorder.AudioSource.MIC
            val least = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
            val record = AudioRecord.Builder().setAudioSource(source).setAudioFormat(format(1)).setBufferSizeInBytes(maxOf(least, RATE / 100 * 2 * 8)).build()
            if (clear) {
                if (AcousticEchoCanceler.isAvailable()) AcousticEchoCanceler.create(record.audioSessionId)?.enabled = true
                if (AutomaticGainControl.isAvailable()) AutomaticGainControl.create(record.audioSessionId)?.enabled = true
            }
            SoundCapture(record, 1, out, failed)
        }.getOrNull()
    }
}
