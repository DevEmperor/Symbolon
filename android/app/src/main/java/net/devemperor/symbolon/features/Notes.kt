package net.devemperor.symbolon.features

import android.util.AtomicFile
import java.io.File
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import net.devemperor.symbolon.Feature
import net.devemperor.symbolon.Hub
import net.devemperor.symbolon.PcLink
import net.devemperor.symbolon.net.Message
import org.json.JSONArray
import org.json.JSONObject

/** [made] says where it lies, [time] is the last change. One that is [gone] is kept for a while, so that the others hear about it. */
data class Note(val id: String, val text: String, val hue: String, val pinned: Boolean, val gone: Boolean, val made: Long, val time: Long) {
    /** A line of a list to tick off begins with "- [ ]" or "- [x]". */
    data class Line(val text: String, val check: Boolean, val done: Boolean)

    val lines get() = text.split('\n').map { line ->
        TICK.matchEntire(line)?.let { Line(it.groupValues[2], true, it.groupValues[1] != " ") } ?: Line(line, check = false, done = false)
    }

    fun ticked(line: Int): String = text.split('\n').mapIndexed { index, words ->
        if (index != line || !TICK.matches(words)) return@mapIndexed words
        val box = words.indexOf('[') + 1
        words.replaceRange(box, box + 1, if (words[box] == ' ') "x" else " ")
    }.joinToString("\n")

    fun toJson(): JSONObject = JSONObject().put("id", id).put("time", time).also {
        if (gone) it.put("gone", true) else it.put("text", text).put("hue", hue).put("pinned", pinned).put("made", made)
    }

    companion object {
        private val TICK = Regex("""\s*[-*]\s*\[([ xX])]\s?(.*)""")

        fun of(json: JSONObject, now: Long): Note? {
            val id = json.optString("id")
            // a clock that runs ahead does not win for ever
            val time = json.optLong("time").coerceAtMost(now + 60_000)
            if (id.isEmpty() || id.length > 64 || time <= 0) return null
            return Note(
                id, json.optString("text").take(MOST_TEXT), json.optString("hue").take(16), json.optBoolean("pinned"), json.optBoolean("gone"),
                json.optLong("made", time).coerceAtMost(time), time,
            )
        }

        const val MOST_TEXT = 20_000
    }
}

/** Notes that lie on this phone and on the PCs. Everybody has all of them, and whatever was changed last wins. */
class Notes(hub: Hub) : Feature(hub) {
    private val file = AtomicFile(File(context.filesDir, "notes.json"))
    private val state by lazy { MutableStateFlow(load()) }
    val all: StateFlow<Map<String, Note>> get() = state
    /** The one that is written on. */
    var open: String? = null
    private var saving: Job? = null

    override fun connected(pc: PcLink) = tell(state.value.values, only = pc)

    override fun received(pc: PcLink, message: Message): Boolean {
        if (message.type != "notes") return false
        val list = message.body.optJSONArray("notes") ?: return true
        val now = System.currentTimeMillis()
        val news = synchronized(this) {
            val known = state.value
            val news = (0 until list.length()).mapNotNull { list.optJSONObject(it)?.let { json -> Note.of(json, now) } }
                .filter { note -> known[note.id]?.let { it.time < note.time } ?: (known.size < MOST) }
            state.value = known + news.associateBy { it.id }
            news
        }
        if (news.isNotEmpty()) {
            save()
            tell(news, except = pc)
        }
        return true
    }

    fun add(text: String, hue: String): String {
        val now = System.currentTimeMillis()
        val note = Note(UUID.randomUUID().toString(), text.take(Note.MOST_TEXT), hue, pinned = false, gone = false, made = now, time = now)
        put(note)
        return note.id
    }

    fun change(id: String, how: (Note) -> Note) {
        val old = state.value[id] ?: return
        val new = how(old)
        // later than the last change, whatever the clocks say
        if (new != old) put(new.copy(time = maxOf(System.currentTimeMillis(), old.time + 1)))
    }

    fun write(id: String, text: String) = change(id) { it.copy(text = text.take(Note.MOST_TEXT), gone = text.isBlank()) }

    /** The text stays here for "Undo", the others only hear that it is gone. */
    fun remove(id: String) = change(id) { it.copy(gone = true) }
    fun restore(id: String) = change(id) { it.copy(gone = false) }

    private fun put(note: Note) {
        synchronized(this) { state.value += note.id to note }
        save()
        tell(listOf(note))
    }

    private fun tell(notes: Collection<Note>, only: PcLink? = null, except: PcLink? = null) {
        // in parts, a message has a largest size
        for (part in notes.chunked(100)) {
            val body = JSONObject().put("notes", JSONArray(part.map { it.toJson() }))
            for (link in hub.links.value) if (link != except && (only == null || link == only)) link.send("notes", body)
        }
    }

    private fun load(): Map<String, Note> {
        val now = System.currentTimeMillis()
        val list = runCatching { JSONArray(file.readFully().decodeToString()) }.getOrNull() ?: return emptyMap()
        return (0 until list.length()).mapNotNull { list.optJSONObject(it)?.let { json -> Note.of(json, now) } }.filterNot { it.gone && it.time < now - FORGET }.associateBy { it.id }
    }

    @Synchronized
    private fun save() {
        saving?.cancel()
        saving = hub.scope.launch(Dispatchers.IO) {
            delay(500)
            synchronized(file) {
                val out = file.startWrite()
                runCatching { out.write(JSONArray(state.value.values.map { it.toJson() }).toString().encodeToByteArray()) }
                    .onSuccess { file.finishWrite(out) }.onFailure { file.failWrite(out) }
            }
        }
    }

    private companion object {
        const val MOST = 1000
        const val FORGET = 60L * 24 * 3600 * 1000
    }
}
