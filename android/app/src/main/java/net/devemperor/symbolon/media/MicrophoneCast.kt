package net.devemperor.symbolon.media

import kotlinx.coroutines.flow.MutableStateFlow
import net.devemperor.symbolon.Hub
import net.devemperor.symbolon.PcLink
import net.devemperor.symbolon.net.SecureSocket
import org.json.JSONObject

/** The microphone of this phone as one of the PC. */
class MicrophoneCast(hub: Hub, pc: PcLink, stream: SecureSocket, request: JSONObject) : Cast(hub, pc, stream, request) {
    override val source = Source.MICROPHONE

    /** Muted here or there. */
    val muted = MutableStateFlow(false)
    private var sound: SoundCapture? = null
    /** For speech, without echo and noise. */
    private var clear = request.optBoolean("clear", true)
    private var released = false

    val level get() = synchronized(this) { sound?.level ?: 0f }

    override fun goOn(before: Cast) {
        muted.value = (before as? MicrophoneCast)?.muted?.value ?: return
    }

    override fun begin(consent: Consent) {
        if (!listen()) end("busy")
    }

    @Synchronized
    private fun listen(): Boolean {
        sound?.close()
        sound = null
        if (released) return true
        val sound = SoundCapture.ofMicrophone(clear, { data, at -> sender.send(Kind.SOUND, data, at) }) { end("busy") } ?: return false
        sound.muted = muted.value
        this.sound = sound
        sender.format(JSONObject().put("sound", true).put("channels", 1))
        tell()
        return true
    }

    private fun tell() = sender.state(JSONObject().put("muted", muted.value).put("clear", clear))

    fun mute(on: Boolean) {
        muted.value = on
        synchronized(this) { sound?.muted = on }
        tell()
    }

    override fun change(what: JSONObject) {
        if (what.has("muted")) mute(what.getBoolean("muted"))
        val wanted = what.optBoolean("clear", clear)
        if (wanted == clear) return
        clear = wanted
        if (!listen()) end("busy")
    }

    override fun release() = synchronized(this) {
        released = true
        sound?.close()
        sound = null
    }
}
