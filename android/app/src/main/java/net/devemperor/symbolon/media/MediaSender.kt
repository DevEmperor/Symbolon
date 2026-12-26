package net.devemperor.symbolon.media

import java.io.IOException
import java.nio.ByteBuffer
import kotlin.concurrent.thread
import net.devemperor.symbolon.net.SecureSocket
import net.devemperor.symbolon.net.take
import org.json.JSONObject

/** What a packet of a media stream is, see docs/PROTOCOL.md. */
object Kind {
    const val FORMAT = 0
    const val PICTURE = 1
    /** A picture that can be shown without the ones before it. */
    const val KEY = 2
    const val SOUND = 3
    const val SEEN = 4
    const val WANT_KEY = 5
    const val CHANGE = 6
    const val END = 7
    const val ALIVE = 8
    /** What the fingers do on the screen of the PC. */
    const val INPUT = 9
    /** How a camera or a microphone is set at the moment, as JSON. */
    const val STATE = 10

    const val HEAD = 9
}

/** Sends pictures and sound. The other side confirms each packet, so this one always knows how much is still on the way. */
class MediaSender(private val stream: SecureSocket, rate: Int, private val listener: Listener) {
    interface Listener {
        /** The next picture has to stand on its own. */
        fun wantKey()
        /** The connection carries less or more than before. */
        fun rate(bits: Int)
        /** The other side wants something else. */
        fun change(what: JSONObject)
        /** Called once, from any thread. */
        fun over(reason: String?)
    }

    private val queue = SendQueue(rate, stream.outside)
    private var ended = false

    /** Once both sides agree. Before that, only the end of the connection is noticed. */
    fun begin() {
        thread(name = "media-write") { write() }
    }

    fun listen() {
        stream.setTimeout(20_000)
        thread(name = "media-read") {
            var reason: String? = null
            try {
                while (true) {
                    val packet = ByteBuffer.wrap(stream.read())
                    when (packet.get().toInt()) {
                        Kind.SEEN -> {
                            queue.seen(packet.getInt())
                            queue.newRate()?.let(listener::rate)
                            if (queue.waitsForKey) listener.wantKey()
                        }
                        Kind.WANT_KEY -> listener.wantKey()
                        Kind.CHANGE -> listener.change(JSONObject(packet.take(packet.remaining()).decodeToString()))
                        Kind.END -> break
                    }
                }
            } catch (_: IOException) {
                reason = "lost"
            } catch (_: RuntimeException) {
                reason = "damaged"
            }
            end(reason, false)
            stream.close()
        }
    }

    private fun write() {
        val head = ByteBuffer.allocate(Kind.HEAD)
        var buffer = ByteArray(64 * 1024)
        try {
            while (true) {
                val packet = queue.take() ?: break
                val length = Kind.HEAD + packet.data.size
                if (buffer.size < length) buffer = ByteArray(length * 3 / 2)
                head.clear()
                head.put(packet.kind.toByte()).putInt(packet.number).putInt(packet.time)
                head.array().copyInto(buffer)
                packet.data.copyInto(buffer, Kind.HEAD)
                queue.sent(packet)
                stream.write(buffer, length)
            }
        } catch (_: IOException) {
            end("lost", false)
        }
    }

    /** The bits per second to begin with, if so many are wanted. */
    fun wish(bits: Int) = queue.wish(bits)

    fun format(what: JSONObject) = queue.offer(Kind.FORMAT, what.toString().toByteArray(), 0).let { }

    fun state(what: JSONObject) = queue.offer(Kind.STATE, what.toString().toByteArray(), 0).let { }

    /** [microseconds] of any clock that does not jump. */
    fun send(kind: Int, data: ByteArray, microseconds: Long) {
        if (!queue.offer(kind, data, microseconds.toInt())) listener.wantKey()
    }

    fun end(reason: String?, tell: Boolean = true) {
        synchronized(this) {
            if (ended) return
            ended = true
        }
        queue.close()
        if (!tell) {
            stream.close()
            return listener.over(reason)
        }
        // whoever taps on "Stop" does so in the thread of the window, and Android lets that one send nothing
        thread(name = "media-end") {
            // the PC closes the connection once it knows why, and the thread that reads notices that
            runCatching { stream.write(ByteBuffer.allocate(Kind.HEAD + (reason?.length ?: 0)).put(Kind.END.toByte()).putLong(0).put(reason.orEmpty().toByteArray()).array()) }
            stream.finish()
            listener.over(reason)
        }
    }
}
