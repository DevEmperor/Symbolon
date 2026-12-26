package net.devemperor.symbolon.media

import android.app.KeyguardManager
import android.content.Context
import android.graphics.Point
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.AudioManager
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Handler
import android.os.HandlerThread
import android.os.PowerManager
import android.util.Size
import android.view.Display
import androidx.core.content.edit
import net.devemperor.symbolon.Hub
import net.devemperor.symbolon.PcLink
import net.devemperor.symbolon.net.SecureSocket
import org.json.JSONObject

/** The screen of this phone, with what it plays, in a window of the PC. */
class ScreenCast(hub: Hub, pc: PcLink, stream: SecureSocket, request: JSONObject) : Cast(hub, pc, stream, request) {
    override val source = Source.SCREEN

    // everything below belongs to this thread
    private val thread = HandlerThread("screen").apply { start() }
    private val work = Handler(thread.looper)
    private val displays = context.getSystemService(DisplayManager::class.java)
    private var projection: MediaProjection? = null
    private var display: VirtualDisplay? = null
    private var encoder: VideoEncoder? = null
    private var sound: SoundCapture? = null
    private var screen = Point()
    private var longest = request.optInt("size", 1920).coerceIn(480, 3200)
    private var fps = request.optInt("fps", 60).coerceIn(5, 120)
    private var most = request.optInt("rate", 8_000_000).coerceIn(500_000, 60_000_000)
    private var rate = sender.wish(most)
    private var paused = false
    private var released = false

    /** Nobody touches the phone while it is used from the PC, and it would switch its screen off. */
    @Suppress("DEPRECATION")
    private val lit = context.getSystemService(PowerManager::class.java).newWakeLock(PowerManager.SCREEN_DIM_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP, "symbolon:screen").apply { setReferenceCounted(false) }

    private val turned = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(id: Int) {}
        override fun onDisplayRemoved(id: Int) {}
        override fun onDisplayChanged(id: Int) {
            if (id == Display.DEFAULT_DISPLAY && size() != screen) build()
        }
    }

    private var dark = request.optBoolean("dark")
    private var isDark = false

    /** Only the light goes off, and nobody next to the phone sees what the PC does there. The helper gives it back if this app is gone. */
    private fun darken() {
        val on = dark && !paused && !released
        if (on == isDark) return
        if (hub.helper.can("dark") && runCatching { hub.helper.running.value?.dark(on) }.getOrNull() == true) isDark = on
    }

    /** A dark screen would be switched off soon after, and then the phone is locked. */
    private fun stayLit() {
        if (!paused && (dark || request.optBoolean("awake", true))) lit.acquire(12 * 60 * 60 * 1000L) else if (lit.isHeld) lit.release()
    }

    @Suppress("DEPRECATION")
    private fun size() = Point().also { displays.getDisplay(Display.DEFAULT_DISPLAY).getRealSize(it) }

    override fun begin(consent: Consent) = work.post {
        try {
            val projection = context.getSystemService(MediaProjectionManager::class.java).getMediaProjection(consent.code, consent.token!!)!!
            this.projection = projection
            projection.registerCallback(object : MediaProjection.Callback() {
                override fun onStop() = end(if (context.getSystemService(KeyguardManager::class.java).isKeyguardLocked) "locked" else "stopped")
            }, work)
            if (request.optBoolean("sound")) listen(true)
            stayLit()
            displays.registerDisplayListener(turned, work)
            build()
            darken()
        } catch (e: Exception) {
            android.util.Log.w("Symbolon", "Screen failed", e)
            end("failed")
        }
    }.let { }

    /** The sound of the phone. It stays off if Android does not allow it, and the next format says so. */
    private fun listen(on: Boolean) {
        if (on == (sound != null)) return
        if (on) {
            if (!hub.casts.takeSound(this)) return
            sound = SoundCapture.ofPhone(projection!!, { data, at -> sender.send(Kind.SOUND, data, at) }) { }
            if (sound != null) Quiet.begin(context) else hub.casts.leaveSound(this)
        } else {
            sound?.close()
            sound = null
            Quiet.end(context)
            hub.casts.leaveSound(this)
        }
    }

    private fun tellFormat(size: Size) =
        sender.format(JSONObject().put("width", size.width).put("height", size.height).put("screenWidth", screen.x).put("screenHeight", screen.y).put("sound", sound != null))

    /** Once in the beginning, and again when the phone is turned or the PC wants another size. */
    private fun build() {
        if (released) return
        screen = size()
        val size = VideoEncoder.fit(screen.x, screen.y, longest)
        val fresh = VideoEncoder(size, fps, rate, 10, sender::send) { work.post { retry() } }
        val old = encoder
        encoder = fresh
        // the decoder has to know the new size before the first picture of it
        tellFormat(size)
        val density = context.resources.displayMetrics.densityDpi
        val known = display
        if (known == null) {
            display = projection!!.createVirtualDisplay("Symbolon", size.width, size.height, density, DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, fresh.surface, null, work)
        } else {
            // one consent is good for one display, so this one is used again
            known.resize(size.width, size.height, density)
            known.surface = if (paused) null else fresh.surface
            // Android turns its screen with an animation, and sometimes a picture out of the middle of it was the last one
            for (wait in longArrayOf(700, 1800)) work.postDelayed({ if (encoder === fresh) redraw() }, wait)
        }
        old?.close()
    }

    /** A surface that is set anew is drawn at once, even while nothing moves. */
    private fun redraw() {
        if (released || paused) return
        display?.surface = null
        display?.surface = encoder?.surface
    }

    private var retries = 0

    /** Android can take the encoder away for something it finds more important. */
    private fun retry() {
        if (released) return
        if (retries++ > 3) return end("failed")
        try { build() } catch (_: Exception) { end("failed") }
    }

    override fun wantKey() = work.post {
        val encoder = encoder ?: return@post
        if (paused || !encoder.wantKey()) return@post
        // while nothing moves, no picture comes that could be a key picture
        val before = encoder.last
        work.postDelayed({ if (this.encoder === encoder && encoder.last == before) redraw() }, 120)
    }.let { }

    override fun rate(bits: Int) = work.post {
        rate = bits
        encoder?.setRate(bits)
    }.let { }

    override fun change(what: JSONObject) = work.post {
        if (released) return@post
        if (what.has("pause") && what.getBoolean("pause") != paused) {
            paused = what.getBoolean("pause")
            display?.surface = if (paused) null else encoder?.surface
            stayLit()
            darken()
            if (!paused) wantKey()
        }
        if (what.has("dark")) {
            dark = what.getBoolean("dark")
            stayLit()
            darken()
        }
        if (what.has("sound")) {
            listen(what.getBoolean("sound"))
            encoder?.let { tellFormat(it.size) }
            // after a format, the PC waits for a picture that stands on its own
            wantKey()
        }
        val size = what.optInt("size", longest).coerceIn(480, 3200)
        val frames = what.optInt("fps", fps).coerceIn(5, 120)
        val bits = what.optInt("rate", most).coerceIn(500_000, 60_000_000)
        if (size == longest && frames == fps && bits == most) return@post
        longest = size
        fps = frames
        most = bits
        rate = sender.wish(bits)
        try { build() } catch (_: Exception) { end("failed") }
    }.let { }

    override fun release() {
        work.post {
            released = true
            darken()
            displays.unregisterDisplayListener(turned)
            listen(false)
            display?.release()
            encoder?.close()
            projection?.stop()
            if (lit.isHeld) lit.release()
        }
        thread.quitSafely()
    }
}

/** While the PC plays the sound of this phone, the phone itself is silent. The capture is taken before the volume, so that works. */
object Quiet {
    private const val KEY = "volumeBefore"

    fun begin(context: Context) {
        val audio = context.getSystemService(AudioManager::class.java)
        val store = Hub.of(context).store
        val now = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
        // it is written down, since the app may not live to give it back
        if (!store.contains(KEY)) store.edit { putInt(KEY, now) }
        runCatching { audio.setStreamVolume(AudioManager.STREAM_MUSIC, 0, 0) }
    }

    fun end(context: Context) = restore(context)

    fun restore(context: Context) {
        val store = Hub.of(context).store
        if (!store.contains(KEY)) return
        val audio = context.getSystemService(AudioManager::class.java)
        // somebody has changed it here meanwhile
        if (audio.getStreamVolume(AudioManager.STREAM_MUSIC) == 0) runCatching { audio.setStreamVolume(AudioManager.STREAM_MUSIC, store.getInt(KEY, 0), 0) }
        store.edit { remove(KEY) }
    }
}
