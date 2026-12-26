package net.devemperor.symbolon.media

import android.app.KeyguardManager
import android.content.ComponentName
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import android.util.Size
import kotlin.math.roundToInt
import net.devemperor.symbolon.Hub
import net.devemperor.symbolon.PcLink
import net.devemperor.symbolon.helper.IHelper
import net.devemperor.symbolon.net.SecureSocket
import org.json.JSONObject

/** One app of this phone in a window of the PC. It runs on a display of its own that the helper has made, and not on the screen. */
class AppCast(hub: Hub, pc: PcLink, stream: SecureSocket, request: JSONObject) : Cast(hub, pc, stream, request) {
    override val source = Source.APP
    val app: String = request.optString("app")

    // everything below belongs to this thread
    private val thread = HandlerThread("window").apply { start() }
    private val work = Handler(thread.looper)
    private val helper: IHelper? = hub.helper.running.value
    private var display = -1
    private var encoder: VideoEncoder? = null
    private var fingers: Fingers? = null
    private var width = request.optInt("width", 420).coerceIn(LEAST, MOST)
    private var height = request.optInt("height", 860).coerceIn(LEAST, MOST)
    private var density = request.optInt("density", 160).coerceIn(80, 640)
    private var rate = sender.wish(request.optInt("rate", 12_000_000).coerceIn(500_000, 60_000_000))
    private var fps = request.optInt("fps", 60).coerceIn(5, 120)
    private var paused = false
    private var released = false
    private var retries = 0

    override fun begin(consent: Consent) = work.post {
        try {
            build()
            if (display < 0) return@post end("failed")
            if (!hub.apps.startOn(helper!!, app, display)) return@post end("notHere")
            listen()
            work.postDelayed(::look, 3000)
        } catch (e: Exception) {
            Log.w("Symbolon", "The window failed", e)
            end("failed")
        }
    }.let { }

    /** Once in the beginning, and again for every other size of the window. */
    private fun build() {
        if (released) return
        val size = VideoEncoder.fit(width, height, MOST)
        val fresh = VideoEncoder(size, fps, rate, 10, sender::send) { work.post { retry() } }
        val old = encoder
        encoder = fresh
        tellFormat(size)
        if (display < 0) {
            display = helper!!.open(fresh.surface, size.width, size.height, dots(size), "Symbolon")
            fingers = Fingers(helper, display, size, hub.clipboards, work)
        } else {
            draw(if (paused) null else fresh)
            fingers?.size = size
        }
        old?.close()
    }

    /** A smaller picture shows the same, only not as sharp. */
    private fun dots(size: Size) = (density * size.width.toFloat() / width).roundToInt().coerceAtLeast(60)

    private fun draw(on: VideoEncoder?) {
        val size = encoder?.size ?: return
        helper!!.resize(display, size.width, size.height, dots(size), on?.surface)
    }

    private fun tellFormat(size: Size) = sender.format(JSONObject().put("width", size.width).put("height", size.height).put("sound", sound != null))

    private var sound: SoundCapture? = null
    private var wantsSound = request.optBoolean("sound")
    /** It did not work, and will not the next time. */
    private var deaf = false

    /** Somebody else has begun or ended with the sound of the phone. */
    fun checkSound() = work.post(::listen).let { }

    /** Android cannot tell the sound of one display from the others, so one window gets all of it. */
    private fun listen() {
        val on = wantsSound && !released && !deaf && hub.helper.can("sound") && hub.casts.takeSound(this)
        if (on == (sound != null)) return
        if (on) {
            sound = SoundCapture.ofHelper(helper!!, { data, at -> sender.send(Kind.SOUND, data, at) }) {
                work.post {
                    deaf = true
                    listen()
                }
            }
            if (sound == null) {
                deaf = true
                return hub.casts.leaveSound(this)
            }
        } else {
            sound?.close()
            sound = null
            hub.casts.leaveSound(this)
        }
        if (released) return
        encoder?.let { tellFormat(it.size) }
        // after a format, the PC waits for a picture that stands on its own
        wantKey()
    }

    private fun retry() {
        if (released) return
        if (retries++ > 3) return end("failed")
        try { build() } catch (_: Exception) { end("failed") }
    }

    private var empty = 0

    /** When somebody goes back out of the app, nothing is left on its display. */
    private fun look() {
        if (released) return
        empty = if (runCatching { helper!!.count(display) }.getOrDefault(-1) == 0) empty + 1 else 0
        if (empty >= 2) return end("closed")
        work.postDelayed(::look, 700)
    }

    override fun wantKey() = work.post {
        val encoder = encoder ?: return@post
        if (paused || !encoder.wantKey()) return@post
        // while nothing moves, no picture comes that could be a key picture
        val before = encoder.last
        work.postDelayed({ if (!released && this.encoder === encoder && encoder.last == before) redraw() }, 120)
    }.let { }

    /** A surface that is set anew is drawn at once, even while nothing moves. */
    private fun redraw() {
        if (paused || display < 0) return
        runCatching {
            draw(null)
            draw(encoder)
        }
    }

    override fun rate(bits: Int) = work.post {
        rate = bits
        encoder?.setRate(bits)
    }.let { }

    override fun change(what: JSONObject) = work.post {
        if (released) return@post
        what.optJSONObject("input")?.let { return@post runCatching { fingers?.input(pc, it) }.let { } }
        if (what.has("pause") && what.getBoolean("pause") != paused) {
            paused = what.getBoolean("pause")
            runCatching { draw(if (paused) null else encoder) }
            if (!paused) wantKey()
        }
        if (what.has("sound")) {
            wantsSound = what.getBoolean("sound")
            listen()
        }
        val w = what.optInt("width", width).coerceIn(LEAST, MOST)
        val h = what.optInt("height", height).coerceIn(LEAST, MOST)
        val d = what.optInt("density", density).coerceIn(80, 640)
        if (w == width && h == height && d == density) return@post
        width = w
        height = h
        density = d
        try { build() } catch (_: Exception) { end("failed") }
    }.let { }

    override fun release() {
        work.post {
            released = true
            listen()
            if (display >= 0) runCatching { helper?.close(display) }
            encoder?.close()
        }
        thread.quitSafely()
    }

    companion object {
        const val LEAST = 160
        const val MOST = 2560
        /** Each of them has an encoder of its own, and a phone does not have many. */
        const val AT_ONCE = 5

        /** Why it cannot begin, or null. */
        fun problem(hub: Hub, request: JSONObject): String? = when {
            !hub.settings.value.windows -> "off"
            hub.helper.running.value == null -> "helper"
            ComponentName.unflattenFromString(request.optString("app").substringBefore('#')) == null -> "notHere"
            // the PC does not open what the lock of the phone protects
            !hub.settings.value.windowsLocked && hub.app.getSystemService(KeyguardManager::class.java).isDeviceLocked -> "locked"
            else -> null
        }
    }
}
