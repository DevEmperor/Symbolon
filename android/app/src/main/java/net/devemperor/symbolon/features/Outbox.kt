package net.devemperor.symbolon.features

import android.util.AtomicFile
import java.io.File
import java.io.IOException
import java.util.UUID
import kotlin.concurrent.thread
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import net.devemperor.symbolon.Feature
import net.devemperor.symbolon.Hub
import net.devemperor.symbolon.Notes
import net.devemperor.symbolon.PcLink
import net.devemperor.symbolon.R
import org.json.JSONArray
import org.json.JSONObject

/** Something that waits until its PC is back: files, or a message with a text or a link. [since] is in ms since 1970. */
data class Waiting(val key: String, val pc: String, val title: String, val size: Long, val message: JSONObject?, val since: Long, val tries: Int) {
    fun toJson(): JSONObject = JSONObject().put("key", key).put("pc", pc).put("title", title).put("size", size).put("message", message).put("since", since).put("tries", tries)

    fun expired(now: Long, hours: Int) = hours >= 0 && now - since > hours * 3_600_000L

    companion object {
        fun of(json: JSONObject): Waiting? {
            val key = json.optString("key")
            // it is the name of a folder as well
            if (!key.matches(Regex("[0-9a-f-]{1,64}"))) return null
            return Waiting(key, json.optString("pc"), json.optString("title"), json.optLong("size"), json.optJSONObject("message"), json.optLong("since"), json.optInt("tries"))
        }

        const val MOST = 200
        const val MOST_TRIES = 5
    }
}

/** What was sent while the PC was away. Files are copied, because the app that has shared them does not lend them for long. */
class Outbox(hub: Hub) : Feature(hub) {
    private val folder = File(context.filesDir, "waiting")
    private val file = AtomicFile(File(context.filesDir, "waiting.json"))
    private val state by lazy { MutableStateFlow(load()) }
    val items: StateFlow<List<Waiting>> get() = state
    /** Those that are being sent right now. */
    val sending = MutableStateFlow<Set<String>>(emptySet())

    val patient get() = hub.settings.value.waitFor != 0 && state.value.size < Waiting.MOST

    override fun start() {
        hub.scope.launch {
            // what nobody knows any more, for example because the app was ended while it was copying
            val known = state.value.map { it.key }
            folder.listFiles()?.filter { it.name !in known && System.currentTimeMillis() - it.lastModified() > 3_600_000 }?.forEach { it.deleteRecursively() }
            expire()
        }
    }

    override fun connected(pc: PcLink) {
        hub.scope.launch {
            delay(700)
            flush(pc)
        }
    }

    /** Copies the files and closes the sources. Blocks. */
    fun keep(pc: PcLink, title: String, sources: List<Sharing.Source>, tries: Int = 0): Boolean {
        val key = UUID.randomUUID().toString()
        val place = File(folder, key)
        val size = sources.sumOf { it.size }
        val done = patient && size < folder.apply { mkdirs() }.usableSpace - LEFT && runCatching {
            place.mkdirs()
            sources.forEachIndexed { i, source ->
                // each in a folder of its own, two may have the same name
                val name = source.name.split('/').filter { it.isNotEmpty() && it != "." && it != ".." }.joinToString("/").ifEmpty { "file" }
                val copy = File(File(place, "%05d".format(i)), name)
                copy.parentFile!!.mkdirs()
                source.open().use { input -> copy.outputStream().use { input.copyTo(it, 256 * 1024) } }
                if (copy.length() != source.size) throw IOException("Changed")
                if (source.time > 0) copy.setLastModified(source.time)
            }
        }.isSuccess
        sources.forEach { it.close() }
        if (!done) {
            place.deleteRecursively()
            return false
        }
        add(Waiting(key, pc.id, title, size, null, System.currentTimeMillis(), tries))
        // it may have come back while the files were being copied
        if (pc.connected) connected(pc)
        return true
    }

    fun keep(pc: PcLink, type: String, body: JSONObject, title: String): Boolean {
        if (!patient) return false
        add(Waiting(UUID.randomUUID().toString(), pc.id, title.replace(Regex("\\s+"), " ").trim().take(120), 0, JSONObject(body.toString()).put("type", type), System.currentTimeMillis(), 0))
        return true
    }

    fun remove(key: String) {
        state.update { list -> list.filter { it.key != key } }
        File(folder, key).deleteRecursively()
        save()
    }

    /** The PC was removed. */
    fun forget(pc: String) = state.value.filter { it.pc == pc }.forEach { remove(it.key) }

    private fun add(item: Waiting) {
        state.update { it + item }
        save()
    }

    private fun expire() {
        for (item in state.value.filter { it.expired(System.currentTimeMillis(), hub.settings.value.waitFor) }) {
            if (item.key in sending.value) continue
            remove(item.key)
            val name = hub.links.value.find { it.id == item.pc }?.pc?.name ?: continue
            Notes.show(context, "late-${item.key}", Notes.builder(context, Notes.RECEIVED).setContentTitle(context.getString(R.string.waiting_late, item.title))
                .setContentText(context.getString(R.string.waiting_late_more, name)).setAutoCancel(true).build())
        }
    }

    /** The oldest first, and files one after the other. */
    private fun flush(pc: PcLink) {
        expire()
        for (item in state.value.filter { it.pc == pc.id }) {
            if (!pc.connected) return
            if (item.key in sending.getAndUpdate { it + item.key }) continue
            if (item.message != null) {
                pc.send(item.message.getString("type"), item.message)
                remove(item.key)
                sending.update { it - item.key }
                continue
            }
            val files = File(folder, item.key).listFiles().orEmpty().sortedBy { it.name }.mapNotNull { place ->
                place.walkTopDown().firstOrNull { it.isFile }?.let { it.relativeTo(place).path to it }
            }
            state.update { list -> list.map { if (it.key == item.key) it.copy(tries = it.tries + 1) else it } }
            save()
            thread(name = "waiting") {
                val end = if (files.isEmpty()) Sharing.End.REFUSED else hub.sharing.sendWaiting(pc, item, files)
                val give = end != Sharing.End.LOST || item.tries + 1 >= Waiting.MOST_TRIES
                if (give) remove(item.key)
                sending.update { it - item.key }
                hub.scope.launch {
                    if (!give) delay(4000)
                    if (pc.connected) flush(pc)
                }
            }
            return
        }
    }

    private fun load(): List<Waiting> = runCatching {
        val list = JSONArray(file.readFully().decodeToString())
        (0 until list.length()).mapNotNull { Waiting.of(list.getJSONObject(it)) }
    }.getOrDefault(emptyList())

    @Synchronized
    private fun save() {
        val list = JSONArray()
        for (item in state.value) list.put(item.toJson())
        runCatching {
            val out = file.startWrite()
            out.write(list.toString().toByteArray())
            file.finishWrite(out)
        }
    }

    private companion object {
        /** So much of the phone stays free. */
        const val LEFT = 300_000_000L
    }
}
