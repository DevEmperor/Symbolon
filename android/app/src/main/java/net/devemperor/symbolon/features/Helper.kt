package net.devemperor.symbolon.features

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Handler
import android.os.HandlerThread
import android.os.ParcelFileDescriptor
import android.os.RemoteException
import android.os.SystemClock
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import net.devemperor.symbolon.BuildConfig
import net.devemperor.symbolon.Feature
import net.devemperor.symbolon.Hub
import net.devemperor.symbolon.PcLink
import net.devemperor.symbolon.helper.HelperMain
import net.devemperor.symbolon.helper.IHelper
import net.devemperor.symbolon.helper.IHelperClient
import net.devemperor.symbolon.media.Cast
import net.devemperor.symbolon.media.Casts
import net.devemperor.symbolon.net.Crypto
import net.devemperor.symbolon.net.Message
import net.devemperor.symbolon.net.toHex
import org.json.JSONObject

/**
 * The helper that a PC has started, see [HelperMain]. It runs outside of this app and opens apps in windows of the PC and
 * switches what Android keeps from apps. It ends with USB debugging: when the phone restarts, when somebody switches it off,
 * and whenever Android begins it anew because the phone offers something else on the cable. If it offers its files by
 * default, that happens each time it is locked and unlocked. See [stay] and [Wireless] for what helps.
 */
class Helper(hub: Hub) : Feature(hub) {
    /** Null while there is none. */
    val running = MutableStateFlow<IHelper?>(null)

    @Volatile private var able = emptySet<String>()

    /** Whether it runs and this phone lets it do that: "dark" or "sound", see [IHelper.able]. */
    fun can(what: String) = running.value != null && what in able

    /** There was one before, so whoever misses it knows what it is. */
    val known get() = hub.store.getBoolean(KNOWN, false)

    /** Whether locking the phone ends it. Null if there is nothing to choose. */
    val stays = MutableStateFlow(if (hub.store.contains(USB_BEFORE)) true else null)

    private val wireless = Wireless(context, hub.store, hub.network)

    /** A PC may start it over the Wi-Fi. Null if Android does not have that. */
    val fromAfar get() = if (!wireless.possible) null else hub.settings.value.helperWireless && wireless.permitted

    /** With it, the helper shows that it was started for this app. */
    private val secret: String
        get() = hub.store.getString(SECRET, null) ?: Crypto.randomBytes(16).toHex().also { hub.store.edit { putString(SECRET, it) } }

    private val thread = HandlerThread("helper").apply { start() }
    private val work = Handler(thread.looper)

    private val client = object : IHelperClient.Stub() {
        override fun copied(text: String, secret: Boolean) = hub.clipboards.copied(text, secret)
        override fun copiedImage(image: ParcelFileDescriptor) = hub.clipboards.copied(image)
    }

    init {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (intent.getStringExtra("secret") != secret) return
                val binder = intent.extras?.getBinder("helper") ?: return
                val now = running.value?.asBinder()
                if (now == binder) return
                val helper = IHelper.Stub.asInterface(binder)
                // after an update, the old helper and the PC may both have started one
                if (now?.pingBinder() == true) runCatching { helper.stop() } else came(helper)
            }
        }
        ContextCompat.registerReceiver(context, receiver, IntentFilter(HelperMain.HERE), HelperMain.RIGHT, work, ContextCompat.RECEIVER_EXPORTED)
    }

    private fun came(helper: IHelper) {
        try {
            if (helper.version() != BuildConfig.VERSION_CODE) return helper.renew(context.packageCodePath)
            helper.asBinder().linkToDeath({ work.post { gone(helper) } }, 0)
            helper.watch(client)
        } catch (e: RemoteException) {
            return Log.w("Symbolon", "The helper has gone again", e).let { }
        }
        hub.store.edit { putBoolean(KNOWN, true) }
        able = emptySet()
        lookAtUsb(helper)
        running.value = helper
        hub.permissionsChanged()
        screenAtOnce()
        // it goes on without the way it has come on
        afar.removeCallbacksAndMessages(wireless)
        afar.postDelayed(wireless::close, 1500)
        // it has to try that first, which takes a moment
        able = runCatching { helper.able() }.getOrDefault("").split(' ').toSet()
        hub.tellPermissions()
    }

    /** Tells Android what the switch for it says. It remembers that, also without the helper. */
    fun screenAtOnce() = switching.post {
        val on = hub.settings.value.screenAtOnce
        if (on == Casts.unasked(context)) return@post
        runCatching { running.value?.screenAtOnce(on) }
        hub.tellPermissions()
    }.let { }

    private fun gone(helper: IHelper) {
        if (running.value != helper) return
        running.value = null
        // its displays are gone as well, and with them the apps
        for (cast in hub.casts.all.value) if (cast.source == Cast.Source.APP) cast.end("helper")
        hub.permissionsChanged()
    }

    private val switching = HandlerThread("helper-switch").apply { start() }.let { Handler(it.looper) }

    /** Waits for Android and for whoever has to answer it, which may take a minute. */
    private val afar = HandlerThread("helper-afar").apply { start() }.let { Handler(it.looper) }

    /** One of the switches that Android keeps from apps. */
    fun set(what: String, on: Boolean, done: (Boolean) -> Unit) = switching.post { done(runCatching { running.value!!.set(what, on) }.getOrDefault(false)) }.let { }

    fun stopHelper() = work.post {
        // whoever stops it here does not want to be reminded of it
        hub.store.edit { remove(KNOWN) }
        runCatching { running.value?.stop() }
    }.let { }

    private fun lookAtUsb(helper: IHelper) {
        val offers = runCatching { helper.usbDefault() }.getOrDefault(-1)
        // somebody may have changed it in the settings of Android since then
        if (offers > 0) hub.store.edit { remove(USB_BEFORE) }
        stays.value = if (offers > 0) false else if (hub.store.contains(USB_BEFORE)) true else null
    }

    /** From now on, the phone only charges on a cable until somebody chooses something else there. Or as it was before. */
    fun stay(on: Boolean) = switching.post {
        val helper = running.value ?: return@post
        val offers = runCatching { helper.usbDefault() }.getOrDefault(-1)
        if (on && offers > 0) hub.store.edit(commit = true) { putLong(USB_BEFORE, offers) }
        val next = if (on) 0 else hub.store.getLong(USB_BEFORE, 0)
        if (!on) hub.store.edit(commit = true) { remove(USB_BEFORE) }
        stays.value = on
        // the helper may end with this, and then a PC starts it again
        runCatching { helper.setUsbDefault(next) }
        hub.tellPermissions()
    }.let { }

    /** Whether a PC may start it over the Wi-Fi. Android asks whether that is all right in this network. [done] hears how it went. */
    fun startFromAfar(on: Boolean, done: (Boolean) -> Unit = {}) = afar.post {
        var worked = true
        if (on) {
            worked = (wireless.permitted || runCatching { running.value!!.allowSettings() }.getOrDefault(false)) && wireless.open(ASKING) != null
            wireless.close()
        }
        if (worked) {
            wireless.remember(on)
            hub.scope.launch(Dispatchers.Main) { hub.change(hub.settings.value.copy(helperWireless = on)) }
        }
        done(worked)
    }.let { }

    override fun received(pc: PcLink, message: Message): Boolean {
        when (message.type) {
            "helper-wanted" -> if (message.body.optBoolean("wireless")) open(pc, message.body.optBoolean("quiet")) else pc.send("helper-secret", JSONObject().put("secret", secret))
            // the PC shows these two next to the helper, but only while there is one
            "helper-change" -> if (running.value != null) {
                val on = message.body.optBoolean("on")
                when (message.body.optString("what")) {
                    "stay" -> stay(on)
                    "wireless" -> startFromAfar(on) { worked -> if (!worked) pc.send("helper-refused") }
                }
            }
            else -> return false
        }
        return true
    }

    /** Lets this PC in for a moment. Without anybody who waits for it, only in a network where Android does not ask. */
    private fun open(pc: PcLink, quiet: Boolean) = afar.post {
        val port = if (fromAfar == true && (!quiet || wireless.known)) wireless.open(if (quiet) UNASKED else ASKING) else null
        pc.send("helper-secret", JSONObject().put("secret", secret).put("port", port ?: 0))
        if (port != null) afar.postAtTime(wireless::close, wireless, SystemClock.uptimeMillis() + OPEN)
    }.let { }

    private companion object {
        const val SECRET = "helperSecret"
        const val KNOWN = "helperKnown"
        const val USB_BEFORE = "helperUsbBefore"

        // in milliseconds
        const val ASKING = 60_000L
        const val UNASKED = 15_000L
        const val OPEN = 30_000L
    }
}
