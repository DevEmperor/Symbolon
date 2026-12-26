package net.devemperor.symbolon.features

import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import net.devemperor.symbolon.Feature
import net.devemperor.symbolon.Hub
import net.devemperor.symbolon.PcLink
import net.devemperor.symbolon.net.Door
import net.devemperor.symbolon.net.Message
import org.json.JSONObject

/**
 * Agrees with the PCs that they are reached over the internet as well. They have to be connected for that, usually at home: each side
 * tells the other one by which name to call it. Whoever switches it on or off on one side does not have to do it on the other one.
 */
class Internet(hub: Hub) : Feature(hub) {
    enum class Answer { READY, STARTING, OFF, IMPOSSIBLE }

    /** What the PCs have said, for as long as the app runs. One with an older program says nothing. */
    val answers = MutableStateFlow<Map<String, Answer>>(emptyMap())

    /** PCs that have not said anything about it since it was switched here. They were away, or have an older program. */
    private var late: Set<String>
        get() = hub.store.getStringSet("farLate", emptySet())!!
        set(ids) = hub.store.edit { putStringSet("farLate", ids) }

    /** While this phone does what somebody has chosen on a PC. */
    private var following = false

    override fun connected(pc: PcLink) = tell(pc)

    /** How things stand here, and whether the PC should do the same. */
    private fun tell(pc: PcLink) {
        val far = hub.network.far
        val on = hub.settings.value.far && far.possible
        val body = JSONObject().put("on", on).put("possible", far.possible)
        if (on) body.put("id", far.id)
        if (pc.id in late) body.put("now", true)
        pc.send("far", body)
    }

    /** Somebody has switched it, here or on a PC. */
    @Synchronized
    fun switched() {
        val links = hub.links.value
        if (!following) late = late + links.map { it.id }
        // what they have said before does not count any more, because they follow as soon as they are back
        answers.update { it - links.filter { pc -> !pc.connected }.map { pc -> pc.id }.toSet() }
        links.forEach(::tell)
    }

    /** A PC was paired just now. It does the same as the others. */
    fun welcome(id: String) {
        if (hub.settings.value.far) late = late + id
    }

    fun forget(id: String) {
        late = late - id
        answers.update { it - id }
    }

    override fun received(pc: PcLink, message: Message): Boolean {
        if (message.type != "far") return false
        val body = message.body
        val on = body.optBoolean("on")
        val door = if (on) Door.of(message.text("id"), message.text("relay"), message.text("own")) else null
        // while the PC gets ready, it does not know its relay yet. What it has said before is still good then
        if (door != null || !on) pc.move(door)
        answers.update { it + (pc.id to if (!body.optBoolean("possible", true)) Answer.IMPOSSIBLE else if (!on) Answer.OFF else if (door == null) Answer.STARTING else Answer.READY) }
        synchronized(this) {
            // it knows this message, so it also does what it has been told
            if (pc.id in late) late = late - pc.id
            if (!body.optBoolean("now")) return true
            // the other PCs may still need it
            val wanted = on || hub.links.value.any { it !== pc && it.pc.door != null }
            if (!hub.network.far.possible || hub.settings.value.far == wanted) {
                tell(pc)
            } else {
                following = true
                hub.change(hub.settings.value.copy(far = wanted))
                following = false
            }
        }
        return true
    }
}
