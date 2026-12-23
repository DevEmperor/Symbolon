package net.devemperor.symbolon.features

import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import kotlin.concurrent.thread
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import net.devemperor.symbolon.Feature
import net.devemperor.symbolon.Hub
import net.devemperor.symbolon.PcLink
import net.devemperor.symbolon.net.Message
import org.json.JSONArray
import org.json.JSONObject

/** A command the user has set up on the PC. */
data class PcCommand(val id: String, val name: String, val ask: Boolean)

/** What a command has written so far. [code] is there when it is over. */
data class CommandRun(val command: String, val text: String = "", val code: Int? = null)

/** What the PC can do with itself, and its commands. */
class PcControl(hub: Hub) : Feature(hub) {
    /** By the id of the PC. */
    val commands = MutableStateFlow<Map<String, List<PcCommand>>>(emptyMap())
    val run = MutableStateFlow<CommandRun?>(null)

    override fun received(pc: PcLink, message: Message): Boolean {
        val body = message.body
        when (message.type) {
            "commands" -> {
                val list = body.optJSONArray("commands") ?: JSONArray()
                commands.update { all ->
                    all + (pc.id to (0 until list.length()).map(list::getJSONObject).map { PcCommand(it.getString("id"), it.getString("name"), it.optBoolean("ask")) })
                }
            }
            "command-output" -> run.update { run ->
                if (run == null || run.command != body.optString("id")) run
                else run.copy(text = (run.text + body.optString("text")).takeLast(60_000), code = if (body.optBoolean("over")) body.optInt("code") else null)
            }
            else -> return false
        }
        return true
    }

    override fun disconnected(pc: PcLink) = commands.update { it - pc.id }

    fun start(pc: PcLink, command: PcCommand) {
        run.value = CommandRun(command.id)
        pc.send("run-command", JSONObject().put("id", command.id))
    }

    fun stop(pc: PcLink) {
        run.value?.let { pc.send("stop-command", JSONObject().put("id", it.command)) }
    }

    /** lock, unlock, screen-off, sleep, restart, shutdown */
    fun power(pc: PcLink, action: String) = pc.send("pc-power", JSONObject().put("action", action))

    /** Moves the light spot of a presentation. */
    fun laser(pc: PcLink, on: Boolean, dx: Float = 0f, dy: Float = 0f) = pc.send("laser", JSONObject().put("on", on).put("dx", dx.toDouble()).put("dy", dy.toDouble()))

    /** Wakes a PC that sleeps or is switched off, if its network card listens for it. */
    fun wake(macs: List<String>) = thread(name = "wake") {
        runCatching {
            DatagramSocket().use { socket ->
                socket.broadcast = true
                for (mac in macs) {
                    val address = mac.split(':').map { it.toInt(16).toByte() }.toByteArray()
                    if (address.size != 6) continue
                    val packet = ByteArray(6) { 0xff.toByte() } + ByteArray(96) { address[it % 6] }
                    for (to in hub.network.broadcasts() + InetAddress.getByName("255.255.255.255")) repeat(3) {
                        runCatching { socket.send(DatagramPacket(packet, packet.size, to, 9)) }
                    }
                }
            }
        }
    }.let { }
}
