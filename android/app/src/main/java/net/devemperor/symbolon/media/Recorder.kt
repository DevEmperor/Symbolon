package net.devemperor.symbolon.media

import android.content.Context
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.os.Build
import android.os.SystemClock
import android.util.Log
import java.io.File
import kotlin.math.sqrt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** One voice memo, from the first word until it is sent or thrown away. Everything here belongs to the main thread. */
class Recorder(private val context: Context, private val scope: CoroutineScope) {
    enum class Phase { EMPTY, RUNNING, PAUSED, DONE }

    /** [length] and [position] in milliseconds. [heard] counts the [levels], so that a picture of them knows when to be drawn again. */
    data class State(val phase: Phase = Phase.EMPTY, val length: Long = 0, val heard: Int = 0, val playing: Boolean = false, val position: Long = 0, val failed: Boolean = false)

    private val mutableState = MutableStateFlow(State())
    val state: StateFlow<State> = mutableState

    /** How loud it was, from 0 to 1, [PER_SECOND] times a second. */
    val levels = ArrayList<Float>()
    var file: File? = null
        private set

    private var recorder: MediaRecorder? = null
    private var player: MediaPlayer? = null
    private var ticker: Job? = null
    private var before = 0L  // what had been recorded until the last pause
    private var since = 0L

    fun start(into: File) {
        discard()
        file = into
        try {
            @Suppress("DEPRECATION")
            recorder = (if (Build.VERSION.SDK_INT >= 31) MediaRecorder(context) else MediaRecorder()).apply {
                setAudioSource(MediaRecorder.AudioSource.MIC)
                setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                setAudioSamplingRate(44_100)
                setAudioEncodingBitRate(128_000)
                setOutputFile(into)
                setOnErrorListener { _, _, _ -> stop() }
                prepare()
                start()
            }
        } catch (e: Exception) {
            // another app may hold the microphone, or the storage is full
            Log.w("Symbolon", "recording failed", e)
            discard()
            mutableState.value = State(failed = true)
            return
        }
        since = SystemClock.elapsedRealtime()
        mutableState.value = State(Phase.RUNNING)
        ticker = scope.launch {
            while (isActive) {
                delay(1000L / PER_SECOND)
                if (state.value.phase != Phase.RUNNING) continue
                val loud = runCatching { recorder?.maxAmplitude }.getOrNull() ?: 0
                levels += sqrt(loud / 32767f).coerceIn(0f, 1f)
                mutableState.value = state.value.copy(length = length(), heard = levels.size)
            }
        }
    }

    private fun length() = before + if (state.value.phase == Phase.RUNNING) SystemClock.elapsedRealtime() - since else 0

    fun pause() {
        if (state.value.phase != Phase.RUNNING || runCatching { recorder?.pause() }.isFailure) return
        before = length()
        mutableState.value = state.value.copy(phase = Phase.PAUSED, length = before)
    }

    fun goOn() {
        if (state.value.phase != Phase.PAUSED || runCatching { recorder?.resume() }.isFailure) return
        since = SystemClock.elapsedRealtime()
        mutableState.value = state.value.copy(phase = Phase.RUNNING)
    }

    fun stop() {
        if (recorder == null) return
        val length = length()
        // it complains if nothing has been heard yet
        val fine = runCatching { recorder?.stop() }.isSuccess
        release()
        if (fine && file?.length() ?: 0 > 0) mutableState.value = State(Phase.DONE, length, levels.size)
        else discard()
    }

    private fun release() {
        ticker?.cancel()
        ticker = null
        recorder?.release()
        recorder = null
        before = 0
    }

    fun play() {
        val file = file?.takeIf { state.value.phase == Phase.DONE } ?: return
        if (player == null) player = runCatching {
            MediaPlayer().apply {
                setDataSource(file.path)
                setOnCompletionListener { hush() }
                prepare()
            }
        }.getOrNull() ?: return
        player?.start()
        mutableState.value = state.value.copy(playing = true)
        ticker = scope.launch {
            while (isActive) {
                delay(40)
                val position = runCatching { player?.currentPosition }.getOrNull() ?: break
                mutableState.value = state.value.copy(position = position.toLong())
            }
        }
    }

    /** Stops listening to it. The next time, it begins anew. */
    fun hush() {
        if (player == null) return
        ticker?.cancel()
        player?.release()
        player = null
        mutableState.value = state.value.copy(playing = false, position = 0)
    }

    /** Hands the file over, and is empty again. */
    fun take(): File? {
        hush()
        val taken = file?.takeIf { state.value.phase == Phase.DONE } ?: return null
        file = null
        discard()
        return taken
    }

    fun discard() {
        hush()
        release()
        file?.delete()
        file = null
        levels.clear()
        mutableState.value = State()
    }

    companion object {
        const val PER_SECOND = 20
    }
}
