package net.devemperor.symbolon.features

import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.core.content.edit
import java.io.File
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

/** A button of the deck that the user has set up on the PC. */
data class PcCommand(
    val id: String, val name: String, val ask: Boolean, /** Names from the PC. */ val icon: String = "command", val colour: String = "rose",
    val page: String = "", /** A command of the PC that says something. The others press keys, open programs … */ val speaks: Boolean = true,
    /** A picture of the user instead of the icon, by the name of its content. */ val picture: String = "",
)

data class DeckPage(val id: String, val name: String)

/** What a command has written so far. [code] is there when it is over. */
data class CommandRun(val command: String, val text: String = "", val code: Int? = null)

/** What the PC can do with itself, and its commands. */
class PcControl(hub: Hub) : Feature(hub) {
    /** By the id of the PC. */
    val commands = MutableStateFlow<Map<String, List<PcCommand>>>(emptyMap())
    val run = MutableStateFlow<CommandRun?>(null)
    /** The pages of the deck, by the id of the PC. */
    val pages = MutableStateFlow<Map<String, List<DeckPage>>>(emptyMap())
    /** The buttons that are switched on, by the id of the PC. */
    val lit = MutableStateFlow<Map<String, Set<String>>>(emptyMap())
    /** The id of a command that was tapped on the home screen and has to be confirmed first. */
    val asked = MutableStateFlow<String?>(null)
    private val main = Handler(Looper.getMainLooper())
    private val showWidget = Runnable { Widgets.refresh(context) }
    @Volatile private var ended = 0L

    override fun received(pc: PcLink, message: Message): Boolean {
        val body = message.body
        when (message.type) {
            "commands" -> {
                val list = body.optJSONArray("commands") ?: JSONArray()
                commands.update { it + (pc.id to read(list)) }
                val names = body.optJSONArray("pages") ?: JSONArray()
                pages.update { all -> all + (pc.id to (0 until names.length()).map(names::getJSONObject).map { DeckPage(it.optString("id"), it.optString("name")) }) }
                // the widget shows them before the PC is connected again
                hub.store.edit { putString("commands ${pc.id}", list.toString()) }
                main.post(showWidget)
                fetchPictures(pc)
            }
            "deck-picture" -> {
                val name = body.optString("name")
                val picture = Notifications.picture(message.blob, 512) ?: return true
                if (!PICTURE.matches(name) || message.blob.size > 1_000_000) return true
                runCatching { folder.mkdirs(); File(folder, name).writeBytes(message.blob) }
                pictures.update { it + (name to picture) }
            }
            "lit" -> {
                val on = body.optJSONArray("on") ?: JSONArray()
                lit.update { it + (pc.id to (0 until on.length()).map(on::getString).toSet()) }
            }
            "command-output" -> {
                run.update { run ->
                    if (run == null || run.command != body.optString("id")) run
                    else run.copy(text = (run.text + body.optString("text")).takeLast(60_000), code = if (body.optBoolean("over")) body.optInt("code") else null)
                }
                if (body.optBoolean("over")) {
                    ended = SystemClock.elapsedRealtime()
                    main.post(showWidget)
                    main.postDelayed(showWidget, NEWS + 200)
                }
            }
            else -> return false
        }
        return true
    }

    private fun read(list: JSONArray) =
        (0 until list.length()).map(list::getJSONObject).map {
            PcCommand(it.getString("id"), it.getString("name"), it.optBoolean("ask"), it.optString("icon", "command"), it.optString("hue"), it.optString("page"), it.optString("kind", "command") == "command", it.optString("picture"))
        }

    /** The pictures on the buttons, by their names. They stay on the phone, so that the PC sends each of them only once. */
    val pictures = MutableStateFlow<Map<String, Bitmap>>(emptyMap())
    private val folder by lazy { File(context.filesDir, "deck") }

    private fun fetchPictures(pc: PcLink) {
        val names = commands.value[pc.id].orEmpty().map { it.picture }.filter(PICTURE::matches).toSet()
        val here = names.filter { it !in pictures.value }.mapNotNull { name ->
            runCatching { File(folder, name).readBytes() }.getOrNull()?.let { Notifications.picture(it, 512) }?.let { name to it }
        }
        if (here.isNotEmpty()) pictures.update { it + here }
        val missing = names - pictures.value.keys
        if (missing.isNotEmpty()) pc.send("deck-pictures", JSONObject().put("names", JSONArray(missing.toList())))
        // whatever no button of any PC shows any more
        val used = hub.links.value.flatMap { remembered(it.id) }.map { it.picture }.toSet()
        folder.listFiles()?.filter { it.name !in used }?.forEach(File::delete)
        pictures.update { all -> all.filterKeys(used::contains) }
    }

    override fun disconnected(pc: PcLink) = commands.update { it - pc.id }

    /** The commands of a PC as it named them last, connected or not. */
    fun remembered(pc: String) = commands.value[pc] ?: runCatching { read(JSONArray(hub.store.getString("commands $pc", "[]"))) }.getOrDefault(emptyList())

    /** What the widget says about a command: that it runs, and for a moment how it ended. */
    fun news(command: PcCommand) = run.value?.takeIf { it.command == command.id && (it.code == null || SystemClock.elapsedRealtime() < ended + NEWS) }

    fun start(pc: PcLink, command: PcCommand) {
        if (!hub.lock.isOpen) return
        if (command.speaks) run.value = CommandRun(command.id)
        pc.send("run-command", JSONObject().put("id", command.id))
        main.post(showWidget)
    }

    fun stop(pc: PcLink) {
        run.value?.let { pc.send("stop-command", JSONObject().put("id", it.command)) }
    }

    /** lock, unlock, screen-off, sleep, restart, shutdown */
    fun power(pc: PcLink, action: String) {
        if (hub.lock.isOpen) pc.send("pc-power", JSONObject().put("action", action))
    }

    /** The PC does it by itself after so many minutes, and with 0 not any more. Besides what [power] knows, there is "pause" for the music. */
    fun plan(pc: PcLink, action: String, minutes: Int) {
        if (hub.lock.isOpen) pc.send("pc-power", JSONObject().put("action", action).put("minutes", minutes))
    }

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

    private companion object {
        /** How long the widget says how a command ended, in ms. */
        const val NEWS = 8000L
        /** These become names of files. */
        val PICTURE = Regex("[0-9a-f]{8,128}")
    }
}
