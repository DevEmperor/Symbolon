package net.devemperor.symbolon.features

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Handler
import android.os.HandlerThread
import android.os.ParcelFileDescriptor
import android.os.RemoteException
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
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
 * The helper that a PC has started by cable, see [HelperMain]. It runs outside of this app until the phone restarts or USB
 * debugging is switched off, and opens apps in windows of the PC and switches what Android keeps from apps.
 */
class Helper(hub: Hub) : Feature(hub) {
    /** Null while there is none. */
    val running = MutableStateFlow<IHelper?>(null)

    @Volatile private var able = emptySet<String>()

    /** Whether it runs and this phone lets it do that: "dark" or "sound", see [IHelper.able]. */
    fun can(what: String) = running.value != null && what in able

    /** There was one before, so whoever misses it knows what it is. */
    val known get() = hub.store.getBoolean(KNOWN, false)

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
        running.value = helper
        hub.permissionsChanged()
        screenAtOnce()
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

    /** One of the switches that Android keeps from apps. */
    fun set(what: String, on: Boolean, done: (Boolean) -> Unit) = switching.post { done(runCatching { running.value!!.set(what, on) }.getOrDefault(false)) }.let { }

    fun stopHelper() = work.post {
        // whoever stops it here does not want to be reminded of it
        hub.store.edit { remove(KNOWN) }
        runCatching { running.value?.stop() }
    }.let { }

    override fun received(pc: PcLink, message: Message): Boolean {
        if (message.type != "helper-wanted") return false
        pc.send("helper-secret", JSONObject().put("secret", secret))
        return true
    }

    private companion object {
        const val SECRET = "helperSecret"
        const val KNOWN = "helperKnown"
    }
}
