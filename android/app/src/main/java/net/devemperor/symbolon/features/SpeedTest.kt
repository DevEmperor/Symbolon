package net.devemperor.symbolon.features

import java.io.IOException
import kotlin.concurrent.thread
import kotlinx.coroutines.flow.MutableStateFlow
import net.devemperor.symbolon.Feature
import net.devemperor.symbolon.Hub
import net.devemperor.symbolon.PcLink
import net.devemperor.symbolon.net.Message
import net.devemperor.symbolon.net.SecureSocket
import org.json.JSONObject

/** How good the way between phone and PC is. Either side may ask, the other one answers; it takes about four seconds. */
class SpeedTest(hub: Hub) : Feature(hub) {
    /** [delay] in milliseconds there and back, the others in megabits per second. */
    data class Result(val pc: String, val state: State, val delay: Double = 0.0, val sending: Double = 0.0, val receiving: Double = 0.0)
    enum class State { MEASURING, DONE, FAILED }

    val result = MutableStateFlow<Result?>(null)

    fun measure(pc: PcLink) {
        if (result.value?.state == State.MEASURING) return
        result.value = Result(pc.id, State.MEASURING)
        thread(name = "speed") {
            result.value = try {
                pc.openStream(JSONObject().put("kind", "speed")).use { measure(pc.id, it) }
            } catch (_: IOException) {
                Result(pc.id, State.FAILED)
            }
        }
    }

    private fun measure(id: String, stream: SecureSocket): Result {
        stream.setTimeout(8000)
        val delays = List(12) {
            val start = System.nanoTime()
            stream.say("ping")
            stream.readMessage()
            since(start)
        }
        var start = System.nanoTime()
        pour(stream, LENGTH)
        val sending = megabits(stream.readMessage().body.optLong("bytes"), since(start))
        start = System.nanoTime()
        stream.writeMessage(Message(JSONObject().put("what", "give").put("ms", LENGTH)))
        val receiving = megabits(drain(stream), since(start))
        // the first ones wake up the radio
        return Result(id, State.DONE, delays.sorted()[delays.size / 2], sending, receiving)
    }

    override fun serveStream(pc: PcLink, request: Message, stream: SecureSocket): Boolean {
        if (request.text("kind") != "speed") return false
        stream.setTimeout(8000)
        try {
            while (true) {
                val question = stream.readMessage()
                when (question.text("what")) {
                    "ping" -> stream.say("ping")
                    "take" -> stream.writeMessage(Message(JSONObject().put("what", "took").put("bytes", question.blob.size + drain(stream))))
                    "give" -> pour(stream, question.body.optInt("ms").coerceIn(0, 3000))
                    else -> return true
                }
            }
        } catch (_: IOException) {
            // the PC knows enough
        }
        return true
    }

    /** Sends for a while, and says when it is over. */
    private fun pour(stream: SecureSocket, milliseconds: Int) {
        val piece = Message(JSONObject().put("what", "take"), ByteArray(PIECE))
        val start = System.nanoTime()
        while (since(start) < milliseconds) stream.writeMessage(piece)
        stream.say("over")
    }

    private fun drain(stream: SecureSocket): Long {
        var bytes = 0L
        while (true) {
            val message = stream.readMessage()
            if (message.text("what") != "take") return bytes
            bytes += message.blob.size
        }
    }

    private fun SecureSocket.say(what: String) = writeMessage(Message(JSONObject().put("what", what)))

    private companion object {
        const val LENGTH = 1500
        /** A slow way takes seconds for more. */
        const val PIECE = 64 * 1024
        fun since(start: Long) = (System.nanoTime() - start) / 1e6
        fun megabits(bytes: Long, milliseconds: Double) = if (milliseconds > 0) bytes * 8 / 1000.0 / milliseconds else 0.0
    }
}
