package net.devemperor.symbolon.features

import android.app.NotificationManager
import android.app.WallpaperManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.graphics.Bitmap
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.hardware.display.DisplayManager
import android.media.AudioManager
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.PowerManager
import android.provider.Settings as System
import android.provider.Settings.System as Android
import android.view.Display
import android.view.RoundedCorner
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.toBitmap
import java.io.ByteArrayOutputStream
import kotlin.math.roundToInt
import net.devemperor.symbolon.Feature
import net.devemperor.symbolon.Hub
import net.devemperor.symbolon.PcLink
import net.devemperor.symbolon.Permission
import net.devemperor.symbolon.core.Brightness
import net.devemperor.symbolon.core.changes
import net.devemperor.symbolon.net.Message
import org.json.JSONObject

/** The switches and sliders of this phone, for the PC: torch, ringer, do not disturb, volumes, brightness … */
class Controls(hub: Hub) : Feature(hub) {
    private val audio = context.getSystemService(AudioManager::class.java)
    private val cameras = context.getSystemService(CameraManager::class.java)
    private val notifications = context.getSystemService(NotificationManager::class.java)
    private val power = context.getSystemService(PowerManager::class.java)
    private val streams = mapOf(
        "music" to AudioManager.STREAM_MUSIC, "ring" to AudioManager.STREAM_RING, "notification" to AudioManager.STREAM_NOTIFICATION, "alarm" to AudioManager.STREAM_ALARM,
    )

    private var thread: HandlerThread? = null
    private var handler: Handler? = null
    /** The camera whose light works as a torch. */
    private var torch: String? = null
    private var torchOn = false
    /** Holds the screen on, for as long as the PC wants it. */
    @Suppress("DEPRECATION")
    private val awake = power.newWakeLock(PowerManager.SCREEN_DIM_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP, "symbolon:awake").apply { setReferenceCounted(false) }
    private var awakeFor: PcLink? = null
    /** What the PCs know. */
    private var told: Map<String, Any>? = null
    private var toldCan: Map<String, String>? = null

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = soon()
    }
    private var observer: ContentObserver? = null
    private val torches = object : CameraManager.TorchCallback() {
        override fun onTorchModeChanged(camera: String, on: Boolean) {
            if (camera != torch) return
            torchOn = on
            soon()
        }
    }

    // --- looking --------------------------------------------------------------------------------------------

    override fun start() {
        if (thread != null) return
        val thread = HandlerThread("controls").also { it.start() }
        this.thread = thread
        val handler = Handler(thread.looper)
        this.handler = handler
        val filter = IntentFilter().apply {
            addAction("android.media.VOLUME_CHANGED_ACTION")
            addAction("android.media.STREAM_MUTE_CHANGED_ACTION")
            addAction(AudioManager.RINGER_MODE_CHANGED_ACTION)
            addAction(NotificationManager.ACTION_INTERRUPTION_FILTER_CHANGED)
            addAction(NotificationManager.ACTION_NOTIFICATION_POLICY_ACCESS_GRANTED_CHANGED)
            addAction(WifiManager.WIFI_STATE_CHANGED_ACTION)
            addAction(HOTSPOT)
        }
        ContextCompat.registerReceiver(context, receiver, filter, null, handler, ContextCompat.RECEIVER_NOT_EXPORTED)
        observer = object : ContentObserver(handler) {
            override fun onChange(self: Boolean, uri: Uri?) = soon()
        }.also {
            for (name in listOf(Android.SCREEN_BRIGHTNESS, Android.SCREEN_BRIGHTNESS_MODE, Android.ACCELEROMETER_ROTATION)) context.contentResolver.registerContentObserver(Android.getUriFor(name), false, it)
            context.contentResolver.registerContentObserver(System.Global.getUriFor(System.Global.BLUETOOTH_ON), false, it)
        }
        handler.post {
            torch = runCatching {
                val lit = cameras.cameraIdList.filter { cameras.getCameraCharacteristics(it)[CameraCharacteristics.FLASH_INFO_AVAILABLE] == true }
                lit.find { cameras.getCameraCharacteristics(it)[CameraCharacteristics.LENS_FACING] == CameraCharacteristics.LENS_FACING_BACK } ?: lit.firstOrNull()
            }.getOrNull()
            if (torch != null) runCatching { cameras.registerTorchCallback(torches, handler) }
        }
    }

    override fun stop() {
        if (thread == null) return
        context.unregisterReceiver(receiver)
        observer?.let(context.contentResolver::unregisterContentObserver)
        runCatching { cameras.unregisterTorchCallback(torches) }
        keepAwake(null)
        thread?.quitSafely()
        thread = null
        handler = null
        told = null
        toldCan = null
    }

    private val report = Runnable { report() }

    /** Moving a slider changes something many times in a row. */
    private fun soon() {
        val handler = handler ?: return
        if (!handler.hasCallbacks(report)) handler.postDelayed(report, 70)
    }

    fun switched() = soon()
    override fun appeared() = soon()

    private fun volume(stream: Int): Int {
        val least = if (Build.VERSION.SDK_INT >= 28) audio.getStreamMinVolume(stream) else 0
        val most = audio.getStreamMaxVolume(stream)
        return ((audio.getStreamVolume(stream) - least) * 100f / (most - least).coerceAtLeast(1)).roundToInt().coerceIn(0, 100)
    }

    private fun can(): Map<String, String> {
        if (!hub.settings.value.switches) return emptyMap()
        val settings = if (Permission.SETTINGS.granted(context)) "yes" else Permission.SETTINGS.key
        val quiet = if (Permission.QUIET.granted(context)) "yes" else Permission.QUIET.key
        return buildMap {
            for (name in streams.keys) put(name, "yes")
            if (audio.isVolumeFixed) keys.removeAll(streams.keys)
            put("ringer", "yes")
            put("dnd", quiet)
            put("rotate", settings)
            put("brightness", settings)
            put("autoBrightness", settings)
            put("awake", "yes")
            if (torch != null) put("torch", "yes")
            // Android keeps these from apps. Whoever has never had the helper does not see them
            val helper = if (hub.helper.running.value != null) "yes" else if (hub.helper.known) "helper" else return@buildMap
            put("wifi", helper)
            if (bluetooth) put("bluetooth", helper)
            if (Build.VERSION.SDK_INT >= 30) put("hotspot", helper)
        }
    }

    private val wifi = context.getSystemService(WifiManager::class.java)
    private val bluetooth = context.packageManager.hasSystemFeature(PackageManager.FEATURE_BLUETOOTH)

    /** Android tells it to everybody who asks, but has no public name for it. */
    private fun hotspotOn() = context.registerReceiver(null, IntentFilter(HOTSPOT))?.getIntExtra("wifi_state", 0) in 12..13

    private fun state(): Map<String, Any> = if (!hub.settings.value.switches) emptyMap() else buildMap {
        for ((name, stream) in streams) put(name, volume(stream))
        put("ringer", when (audio.ringerMode) {
            AudioManager.RINGER_MODE_SILENT -> "silent"
            AudioManager.RINGER_MODE_VIBRATE -> "vibrate"
            else -> "normal"
        })
        put("dnd", quiet)
        val resolver = context.contentResolver
        put("rotate", Android.getInt(resolver, Android.ACCELEROMETER_ROTATION, 0) == 1)
        put("brightness", Brightness.percent(Android.getInt(resolver, Android.SCREEN_BRIGHTNESS, 128)))
        put("autoBrightness", Android.getInt(resolver, Android.SCREEN_BRIGHTNESS_MODE, 0) == Android.SCREEN_BRIGHTNESS_MODE_AUTOMATIC)
        put("awake", awake.isHeld)
        if (torch != null) put("torch", hub.casts.camera?.state?.value?.torch ?: torchOn)
        if (hub.helper.known) {
            put("wifi", wifi.isWifiEnabled)
            if (bluetooth) put("bluetooth", System.Global.getInt(resolver, System.Global.BLUETOOTH_ON, 0) == 1)
            if (Build.VERSION.SDK_INT >= 30) put("hotspot", hotspotOn())
        }
    }

    /** Only what has changed since the last time. */
    private fun report() {
        val state = state()
        val can = can()
        val body = JSONObject()
        val changed = changes(told, state)
        if (changed.isNotEmpty()) body.put("state", JSONObject(changed))
        if (can != toldCan) body.put("can", JSONObject(can))
        told = state
        toldCan = can
        if (body.length() > 0) hub.broadcast("controls", body)
        // the wallpaper may be seen from now on
        if (mayPicture && !pictured) for (pc in hub.links.value) if (pc.connected) sendShape(pc)
        pictured = mayPicture
    }

    /** Android only gives the wallpaper to apps that may see all files. */
    private val mayPicture get() = hub.settings.value.browsing && Permission.FILES.granted(context)
    private var pictured = false

    override fun connected(pc: PcLink) {
        // whoever has just arrived knows nothing yet
        handler?.post {
            pc.send("controls", JSONObject().put("state", JSONObject(state())).put("can", JSONObject(can())))
            sendShape(pc)
            pictured = mayPicture
        }
    }

    override fun disconnected(pc: PcLink) {
        if (awakeFor == pc) keepAwake(null)
    }

    // --- changing -------------------------------------------------------------------------------------------

    override fun received(pc: PcLink, message: Message): Boolean {
        if (message.type != "control") return false
        val what = message.text("what")
        val value = message.body.opt("value") ?: return true
        handler?.post {
            val reason = can()[what]
            val done = reason == "yes" && runCatching { set(pc, what, value) }.getOrDefault(false)
            if (!done) pc.send("control-refused", JSONObject().put("what", what).put("reason", reason?.takeIf { it != "yes" } ?: if (what == "ringer" || what in streams) Permission.QUIET.key else ""))
            soon()
        }
        return true
    }

    private fun set(pc: PcLink, what: String, value: Any): Boolean {
        val resolver = context.contentResolver
        val on = value == true
        when (what) {
            in streams -> {
                val stream = streams.getValue(what)
                val least = if (Build.VERSION.SDK_INT >= 28) audio.getStreamMinVolume(stream) else 0
                val most = audio.getStreamMaxVolume(stream)
                val percent = (value as? Number)?.toFloat()?.coerceIn(0f, 100f) ?: return false
                // the smallest step above silence is not silence
                val step = (least + percent / 100 * (most - least)).roundToInt().let { if (percent > 0) it.coerceAtLeast(least + 1) else it }
                audio.setStreamVolume(stream, step.coerceIn(least, most), 0)
            }
            "ringer" -> audio.ringerMode = when (value) {
                "silent" -> AudioManager.RINGER_MODE_SILENT
                "vibrate" -> AudioManager.RINGER_MODE_VIBRATE
                "normal" -> AudioManager.RINGER_MODE_NORMAL
                else -> return false
            }
            "dnd" -> {
                notifications.setInterruptionFilter(if (on) NotificationManager.INTERRUPTION_FILTER_PRIORITY else NotificationManager.INTERRUPTION_FILTER_ALL)
                if (!on) handler?.postDelayed({ endQuiet(pc) }, 300)
            }
            // while the PC uses the camera, its light belongs to that
            "torch" -> hub.casts.camera?.change(JSONObject().put("torch", on)) ?: cameras.setTorchMode(torch ?: return false, on)
            "rotate" -> return Android.putInt(resolver, Android.ACCELEROMETER_ROTATION, if (on) 1 else 0)
            "autoBrightness" -> return Android.putInt(resolver, Android.SCREEN_BRIGHTNESS_MODE, if (on) Android.SCREEN_BRIGHTNESS_MODE_AUTOMATIC else Android.SCREEN_BRIGHTNESS_MODE_MANUAL)
            "brightness" -> {
                val percent = (value as? Number)?.toInt()?.coerceIn(0, 100) ?: return false
                // Android would overrule it at once
                Android.putInt(resolver, Android.SCREEN_BRIGHTNESS_MODE, Android.SCREEN_BRIGHTNESS_MODE_MANUAL)
                return Android.putInt(resolver, Android.SCREEN_BRIGHTNESS, Brightness.value(percent))
            }
            "awake" -> keepAwake(pc.takeIf { on })
            // the hotspot takes a while, and the sliders shall not wait for it
            "wifi", "bluetooth", "hotspot" -> hub.helper.set(what, on) { worked ->
                if (!worked) pc.send("control-refused", JSONObject().put("what", what).put("reason", ""))
                soon()
            }
            else -> return false
        }
        return true
    }

    private val quiet get() = notifications.currentInterruptionFilter !in listOf(NotificationManager.INTERRUPTION_FILTER_ALL, NotificationManager.INTERRUPTION_FILTER_UNKNOWN)

    /** An app only ends the quiet that it has begun itself. What was switched on at the phone takes the helper. */
    private fun endQuiet(pc: PcLink) {
        fun refuse(reason: String) = pc.send("control-refused", JSONObject().put("what", "dnd").put("reason", reason))
        if (!quiet) return
        if (hub.helper.running.value == null) return refuse("phone").let { }
        hub.helper.set("dnd", false) {
            // it can still be on because of a plan or a mode
            handler?.postDelayed({
                if (quiet) refuse("mode")
                soon()
            }, 300)
        }
    }

    @Synchronized
    private fun keepAwake(pc: PcLink?) {
        awakeFor = pc
        if (pc != null) awake.acquire(12 * 60 * 60 * 1000L) else if (awake.isHeld) awake.release()
    }

    // --- what the phone looks like --------------------------------------------------------------------------

    /** The PC draws a small picture of this phone, with its wallpaper if the files may be seen. */
    private fun sendShape(pc: PcLink) {
        val display = context.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY) ?: return
        val mode = display.mode
        val corner = if (Build.VERSION.SDK_INT >= 31) runCatching { display.getRoundedCorner(RoundedCorner.POSITION_TOP_LEFT)?.radius }.getOrNull() ?: 0 else 0
        val shape = JSONObject().put("width", mode.physicalWidth).put("height", mode.physicalHeight).put("corner", corner)
        pc.send("phone-shape", shape, runCatching { wallpaper(mode.physicalWidth, mode.physicalHeight) }.getOrNull() ?: ByteArray(0))
    }

    private fun wallpaper(width: Int, height: Int): ByteArray? {
        if (!mayPicture) return null
        val manager = WallpaperManager.getInstance(context)
        val picture = manager.wallpaperInfo?.loadThumbnail(context.packageManager) ?: manager.drawable ?: return null
        val (w, h) = picture.intrinsicWidth to picture.intrinsicHeight
        if (w <= 0 || h <= 0) return null
        // the middle of it, in the shape of the screen
        val part = minOf(w.toFloat() / width, h.toFloat() / height)
        val scale = WALLPAPER / (width * part)
        val whole = picture.toBitmap((w * scale).roundToInt().coerceAtLeast(WALLPAPER), (h * scale).roundToInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        val tall = (WALLPAPER.toFloat() * height / width).roundToInt().coerceIn(1, whole.height)
        val cut = Bitmap.createBitmap(whole, (whole.width - WALLPAPER) / 2, (whole.height - tall) / 2, WALLPAPER, tall)
        val out = ByteArrayOutputStream()
        cut.compress(Bitmap.CompressFormat.JPEG, 82, out)
        return out.toByteArray()
    }

    companion object {
        private const val WALLPAPER = 300
        private const val HOTSPOT = "android.net.wifi.WIFI_AP_STATE_CHANGED"
    }
}
