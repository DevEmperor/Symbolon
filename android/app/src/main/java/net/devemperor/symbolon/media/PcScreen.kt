package net.devemperor.symbolon.media

import android.os.Handler
import android.os.Looper
import android.util.Log
import android.util.Size
import android.view.Surface
import java.io.IOException
import java.nio.ByteBuffer
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import net.devemperor.symbolon.Feature
import net.devemperor.symbolon.Hub
import net.devemperor.symbolon.PcLink
import net.devemperor.symbolon.core.ScreenSink
import net.devemperor.symbolon.net.SecureSocket
import net.devemperor.symbolon.net.take
import org.json.JSONObject

data class PcMonitor(val name: String, val width: Int, val height: Int)

/** What this phone shows of a PC, or plays of it. */
data class PcView(
    /** The id of the PC. */
    val pc: String,
    val what: What = What.SCREEN,
    val phase: Phase = Phase.ASKING,
    /** Why it is over: a word both sides know, or a sentence of the PC. */
    val error: String = "",
    /** Or cameras. */
    val monitors: List<PcMonitor> = emptyList(),
    val monitor: Int = 0,
    val sound: Boolean = false,
    /** The PC takes the pointer from here. */
    val canPoint: Boolean = false,
    /** Something can be seen. */
    val visible: Boolean = false,
) {
    enum class What { SCREEN, /** Not one of its monitors, but one that only exists on this phone. */ SECOND, CAMERA }
    enum class Phase { /** Somebody may have to agree at the PC. */ ASKING, RUNNING, OVER }

    val second get() = what == What.SECOND
}

/** The screen, the camera and the sound of a PC on this phone. The PC opens nothing by itself: this phone asks for it. */
class PcScreen(hub: Hub) : Feature(hub) {
    /** What the page shows. */
    val shown = MutableStateFlow<PcView?>(null)
    /** Only the sound, which goes on while the app is not on the screen. */
    val heard = MutableStateFlow<PcView?>(null)

    @Volatile private var viewer: Viewer? = null
    @Volatile private var listener: Viewer? = null
    @Volatile private var surface: Surface? = null
    private var lostAt = 0L
    private val rest = Handler(Looper.getMainLooper())
    @Volatile private var resting = false

    // --- the picture ----------------------------------------------------------------------------------------

    /** [longest] is how many pixels the longer side should have. */
    @Synchronized
    fun show(pc: PcLink, longest: Int, monitor: Int = 0, what: PcView.What = PcView.What.SCREEN) {
        viewer?.close()
        val camera = what == PcView.What.CAMERA
        val sound = hub.settings.value.screenSound && !camera
        shown.value = PcView(pc.id, what, monitor = monitor, sound = sound)
        val size = STEPS.firstOrNull { it >= longest } ?: STEPS.last()
        val request = JSONObject().put("kind", if (camera) "pc-camera" else "pc-screen").put("size", size).put("fps", if (camera) 30 else 60).put("rate", 16_000_000).put("sound", sound)
            .put("monitor", monitor).put("second", what == PcView.What.SECOND)
        viewer = Viewer(pc, request, shown, size).apply { begin() }
    }

    @Synchronized
    fun leave() {
        rest.removeCallbacksAndMessages(null)
        viewer?.close()
        viewer = null
        shown.value = null
    }

    /** Where to draw. After null, nothing draws on the old one any more. */
    fun drawOn(surface: Surface?) {
        this.surface = surface
        viewer?.startAfresh()
    }

    /** Nobody looks at the moment. If that lasts, the PC does not have to stay ready for it. */
    fun pause(on: Boolean) {
        resting = on
        rest.removeCallbacksAndMessages(null)
        if (on) rest.postDelayed({ viewer?.lost() }, 120_000)
        viewer?.change(JSONObject().put("pause", on))
    }

    fun choose(monitor: Int) {
        shown.update { it?.copy(monitor = monitor) }
        viewer?.change(JSONObject().put("monitor", monitor))
    }

    fun setSound(on: Boolean) {
        hub.change(hub.settings.value.copy(screenSound = on))
        shown.update { it?.copy(sound = on) }
        viewer?.change(JSONObject().put("sound", on))
    }

    /** So many pixels of the longer side can be seen, now that somebody has come closer. */
    fun need(longest: Int) = viewer?.need(longest)

    /** The pointer goes the same way as the picture comes. */
    val pointer: ScreenSink = object : ScreenSink {
        /** In front of a camera, the fingers only bring the picture closer. */
        private val pointed get() = viewer?.takeIf { shown.value?.canPoint == true }

        override fun move(x: Double, y: Double) { pointed?.input(MOVE, true) { putShort((x * 65535).roundToInt().toShort()).putShort((y * 65535).roundToInt().toShort()) } }
        override fun button(button: Int, down: Boolean) { pointed?.input(BUTTON) { put(button.toByte()).put(if (down) 1 else 0) } }
        override fun wheel(vertical: Int, horizontal: Int) { pointed?.input(WHEEL) { putShort(vertical.coerceIn(-32000, 32000).toShort()).putShort(horizontal.coerceIn(-32000, 32000).toShort()) } }
        override fun looked() {}
        override fun held() {}
    }

    // --- only the sound -------------------------------------------------------------------------------------

    @Synchronized
    fun listen(pc: PcLink) {
        listener?.close()
        heard.value = PcView(pc.id, sound = true)
        listener = Viewer(pc, JSONObject().put("kind", "pc-sound"), heard, 0).apply { begin() }
        // it has to begin while the app is on the screen
        hub.casts.keepGoing()
    }

    @Synchronized
    fun silence() {
        listener?.close()
        listener = null
        heard.value = null
        hub.casts.keepGoing()
    }

    /** What is playing here, for the notification. */
    val source: PcLink? get() = heard.value?.takeIf { it.phase != PcView.Phase.OVER }?.let { hub.link(it.pc) }

    // --- the connection to the PC ---------------------------------------------------------------------------

    /** The Wi-Fi was away for a moment. */
    override fun connected(pc: PcLink) {
        if (System.nanoTime() - lostAt > 60_000_000_000) return
        val lost = { view: PcView? -> view?.pc == pc.id && view.phase == PcView.Phase.OVER && view.error == "lost" }
        shown.value?.takeIf { !resting && lost(it) }?.let { show(pc, viewer?.asked ?: 0, it.monitor, it.what) }
        if (lost(heard.value)) listen(pc)
    }

    override fun disconnected(pc: PcLink) {
        lostAt = System.nanoTime()
        // a PC that has gone to sleep does not say anything any more
        viewer?.takeIf { it.pc == pc }?.lost()
        listener?.takeIf { it.pc == pc }?.lost()
    }

    private inner class Viewer(val pc: PcLink, private val request: JSONObject, private val state: MutableStateFlow<PcView?>, @Volatile var asked: Int) {
        private val outgoing = LinkedBlockingQueue<ByteArray>()
        private val input = ByteBuffer.allocate(4096)
        private var lastMove = -1
        private var stream: SecureSocket? = null
        private var player: SoundPlayer? = null
        @Volatile private var running = false
        private var closed = false

        // everything below belongs to whoever holds this
        private val pictures = Any()
        private var decoder: VideoDecoder? = null
        private var size = Size(0, 0)
        @Volatile private var needsKey = true
        @Volatile private var broken = false
        private var failures = 0

        private fun tell(change: (PcView) -> PcView) = synchronized(this) { if (!closed) state.update { it?.let(change) } }

        fun begin() {
            thread(name = "pc-screen") { run() }
        }

        private fun run() {
            var why = "lost"
            try {
                val stream = pc.openStream(request)
                synchronized(this) {
                    if (closed) return stream.close()
                    this.stream = stream
                }
                stream.setTimeout(135_000)
                thread(name = "pc-screen-write") { write(stream) }
                val answer = stream.readMessage().body
                if (answer.optBoolean("ok")) {
                    running = true
                    stream.setTimeout(15_000)
                    tell { it.copy(phase = PcView.Phase.RUNNING) }
                    why = read(stream)
                } else {
                    why = answer.optString("error")
                }
            } catch (_: IOException) {
            } catch (e: RuntimeException) {
                Log.w("Symbolon", "Screen of the PC failed", e)
                why = "damaged"
            }
            tell { it.copy(phase = PcView.Phase.OVER, error = why) }
            if (why == "lost") lostAt = System.nanoTime()
            end()
            if (state === heard) hub.casts.keepGoing()
        }

        /** Why it has ended. */
        private fun read(stream: SecureSocket): String {
            while (true) {
                val packet = ByteBuffer.wrap(stream.read())
                val kind = packet.get().toInt()
                val number = packet.getInt()
                packet.getInt()
                when (kind) {
                    Kind.FORMAT -> format(JSONObject(packet.take(packet.remaining()).decodeToString()))
                    Kind.PICTURE, Kind.KEY -> {
                        picture(kind == Kind.KEY, packet.take(packet.remaining()))
                        if (failures > 3) return "decoder"
                        outgoing += ByteBuffer.allocate(5).put(Kind.SEEN.toByte()).putInt(number).array()
                    }
                    Kind.SOUND -> synchronized(this) { if (!closed) player ?: SoundPlayer().also { player = it } else null }?.play(packet.take(packet.remaining()))
                    Kind.END -> return packet.take(packet.remaining()).decodeToString()
                }
            }
        }

        private fun format(what: JSONObject) {
            val monitors = what.optJSONArray("monitors")
            val list = (0 until (monitors?.length() ?: 0)).map { monitors!!.getJSONObject(it) }.map { PcMonitor(it.optString("name"), it.optInt("width"), it.optInt("height")) }
            synchronized(pictures) { size = Size(what.optInt("width"), what.optInt("height")) }
            tell { it.copy(monitors = list, monitor = what.optInt("monitor"), sound = what.optBoolean("sound", true), canPoint = what.optBoolean("point")) }
        }

        private fun picture(key: Boolean, data: ByteArray) = synchronized(pictures) {
            val target = surface
            if (broken) forget()
            if (target == null || !key && needsKey) return
            if (key) {
                // the size may be another one, and nobody is sure that a decoder follows it
                if (decoder != null && size != decoderSize) forget()
                if (decoder == null) decoder = try {
                    decoderSize = size
                    VideoDecoder(target, size, data) { broken = true }
                } catch (e: Exception) {
                    Log.w("Symbolon", "No decoder", e)
                    failures++
                    return
                }
                needsKey = false
            }
            if (decoder!!.feed(data)) {
                if (key) failures = 0
                tell { if (it.visible) it else it.copy(visible = true) }
            } else forget()
        }

        private var decoderSize = Size(0, 0)

        private fun forget() {
            decoder?.close()
            decoder = null
            broken = false
            needsKey = true
        }

        /** There is another place to draw on, or none. */
        fun startAfresh() {
            synchronized(pictures) { forget() }
            if (surface != null && running) outgoing += byteArrayOf(Kind.WANT_KEY.toByte())
        }

        fun need(longest: Int) {
            if (longest <= asked * 1.15) return
            asked = STEPS.firstOrNull { it >= longest } ?: STEPS.last()
            change(JSONObject().put("size", asked))
        }

        fun change(what: JSONObject) {
            outgoing += byteArrayOf(Kind.CHANGE.toByte()) + what.toString().toByteArray()
        }

        /** Of several movements that have not been sent yet, only the last one counts. */
        inline fun input(kind: Byte, replaces: Boolean = false, content: ByteBuffer.() -> Unit) {
            synchronized(input) {
                if (replaces && lastMove >= 0) input.position(lastMove)
                if (input.remaining() < 5) return
                val first = input.position() == 0
                lastMove = if (replaces) input.position() else -1
                input.put(kind)
                input.content()
                if (first) outgoing += INPUT_WAITS
            }
        }

        private fun write(stream: SecureSocket) {
            var asked = 0L
            try {
                while (true) {
                    val packet = outgoing.poll(if (needsKey) 1000 else 5000, TimeUnit.MILLISECONDS)
                    if (packet === END_OF_QUEUE) return
                    stream.write(when {
                        packet === INPUT_WAITS -> synchronized(input) {
                            byteArrayOf(Kind.INPUT.toByte()) + input.array().copyOf(input.position()).also {
                                input.clear()
                                lastMove = -1
                            }
                        }
                        packet != null -> packet
                        else -> byteArrayOf(Kind.ALIVE.toByte())
                    })
                    // a decoder can break down at any time, and without a new start nothing would be seen any more
                    if (needsKey && running && surface != null && System.nanoTime() - asked > 800_000_000) {
                        asked = System.nanoTime()
                        stream.write(byteArrayOf(Kind.WANT_KEY.toByte()))
                    }
                }
            } catch (_: IOException) {
                stream.close()
            }
        }

        fun lost() {
            synchronized(this) { stream }?.let { thread(name = "pc-screen-close") { it.close() } }
        }

        private fun end() {
            outgoing += END_OF_QUEUE
            synchronized(pictures) { forget() }
            val stream = synchronized(this) {
                player?.close()
                player = null
                stream
            }
            stream?.close()
        }

        fun close() {
            synchronized(this) { closed = true }
            thread(name = "pc-screen-close") { end() }
        }
    }

    private companion object {
        val STEPS = listOf(1280, 1920, 2560, 3840)
        const val MOVE: Byte = 0
        const val BUTTON: Byte = 1
        const val WHEEL: Byte = 2
        val INPUT_WAITS = ByteArray(0)
        val END_OF_QUEUE = ByteArray(0)
    }
}
