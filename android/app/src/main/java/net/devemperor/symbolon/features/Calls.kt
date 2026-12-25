package net.devemperor.symbolon.features

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.net.Uri
import android.os.SystemClock
import android.provider.CallLog
import android.provider.ContactsContract
import android.telecom.TelecomManager
import android.telephony.TelephonyManager
import android.util.Log
import androidx.core.content.edit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import net.devemperor.symbolon.Feature
import net.devemperor.symbolon.Hub
import net.devemperor.symbolon.PcLink
import net.devemperor.symbolon.Permission
import net.devemperor.symbolon.net.Message
import org.json.JSONObject

/** Shows calls on the PC, where they can be accepted, declined and silenced. */
class Calls(hub: Hub) : Feature(hub) {
    private enum class State { IDLE, RINGING, TALKING }

    @Volatile private var state = State.IDLE
    private var rangAt = 0L
    private var declined = false  // by a PC
    private var number = ""
    private var last: Message? = null
    private var silenced = false
    private var missedAt = 0L

    /** The PC has just been told about a missed call. The phone app says the same again in a notification of its own. */
    fun alreadyTold(app: String) = SystemClock.elapsedRealtime() - missedAt < 20_000 && missedAt > 0 &&
        app == context.getSystemService(TelecomManager::class.java).defaultDialerPackage

    /** Android sends every change twice, once without the number. */
    class Receiver : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action != TelephonyManager.ACTION_PHONE_STATE_CHANGED) return
            @Suppress("DEPRECATION") val number = intent.getStringExtra(TelephonyManager.EXTRA_INCOMING_NUMBER)
            Hub.of(context).calls.changed(intent.getStringExtra(TelephonyManager.EXTRA_STATE), number)
        }
    }

    /** If the app ended while a call was silenced, the ring tone would stay off for good. */
    override fun start() {
        if (hub.store.getBoolean(SILENCED, false) && !silenced && state == State.IDLE) {
            silenced = true
            silence(false)
        }
    }

    /** The switch has been moved, perhaps in the middle of a call. */
    @Synchronized
    fun switched() {
        if (hub.settings.value.calls) return
        if (state != State.IDLE) hub.broadcast("call", JSONObject().put("state", "over").put("number", number))
        state = State.IDLE
        last = null
        number = ""
        silence(false)
    }

    @Synchronized
    fun changed(now: String?, from: String?) {
        if (!hub.settings.value.calls) return
        val before = state
        state = when (now) {
            TelephonyManager.EXTRA_STATE_RINGING -> State.RINGING
            TelephonyManager.EXTRA_STATE_OFFHOOK -> State.TALKING
            else -> State.IDLE
        }
        if (!from.isNullOrEmpty()) number = from
        if (state == State.RINGING && before != State.RINGING) {
            rangAt = System.currentTimeMillis()
            declined = false
        }
        // with the permission for the call list the number follows in a second broadcast
        if (from == null && state == State.RINGING && Permission.CALLS.granted(context)) return
        if (before == state && state != State.RINGING) return
        val missed = before == State.RINGING && state == State.IDLE && !declined
        val asks = missed && Permission.CALLS.granted(context)
        val name = when (state) {
            State.RINGING -> "ringing"
            State.TALKING -> "talking"
            State.IDLE -> if (missed && !asks) "missed" else "over"
        }
        if (missed) missedAt = SystemClock.elapsedRealtime()
        val (person, picture) = who(number)
        val message = Message(JSONObject().put("state", name).put("number", number).put("name", person).put("time", System.currentTimeMillis()), picture)
        // there is nothing to silence then
        if (state == State.RINGING && context.getSystemService(AudioManager::class.java).ringerMode != AudioManager.RINGER_MODE_NORMAL) message.body.put("quiet", true)
        last =message.takeIf { state != State.IDLE }
        hub.broadcast("call", message.body, message.blob)
        if (asks) {
            val since = rangAt
            hub.scope.launch(Dispatchers.IO) { if (nobodyTookIt(since) && state == State.IDLE) hub.broadcast("call", JSONObject(message.body.toString()).put("state", "missed"), message.blob) }
        }
        if (state != State.RINGING) silence(false)
        if (state == State.IDLE) number = ""
    }

    /** Only the call list tells a missed call from one that was declined on the phone or taken on another device. Its entry comes a moment later. */
    private suspend fun nobodyTookIt(since: Long): Boolean {
        repeat(6) {
            delay(350)
            val kind = runCatching {
                context.contentResolver.query(CallLog.Calls.CONTENT_URI, arrayOf(CallLog.Calls.TYPE), "${CallLog.Calls.DATE} > ?", arrayOf((since - 5000).toString()), "${CallLog.Calls.DATE} DESC")
                    ?.use { if (it.moveToFirst()) it.getInt(0) else null }
            }.getOrNull()
            if (kind != null) return kind == CallLog.Calls.MISSED_TYPE || kind == CallLog.Calls.VOICEMAIL_TYPE
        }
        return true
    }

    override fun connected(pc: PcLink) {
        last?.let { pc.send("call", JSONObject(it.body.toString()), it.blob) }
    }

    private fun who(number: String): Pair<String, ByteArray> {
        if (number.isEmpty() || !Permission.CONTACTS.granted(context)) return "" to ByteArray(0)
        return runCatching {
            val uri = Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(number))
            context.contentResolver.query(uri, arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME, ContactsContract.PhoneLookup.PHOTO_THUMBNAIL_URI), null, null, null)?.use { row ->
                if (!row.moveToFirst()) return@use null
                val photo = row.getString(1)?.let { photo -> context.contentResolver.openInputStream(Uri.parse(photo))?.use { it.readBytes() } }
                row.getString(0).orEmpty() to (photo ?: ByteArray(0))
            }
        }.getOrNull() ?: ("" to ByteArray(0))
    }

    @SuppressLint("MissingPermission")
    @Suppress("DEPRECATION")
    @Synchronized
    override fun received(pc: PcLink, message: Message): Boolean {
        if (message.type != "call-action") return false
        if (!hub.settings.value.calls || state == State.IDLE) return true
        val telecom = context.getSystemService(TelecomManager::class.java)
        val action = message.text("action")
        // the call may have been answered or lost while the PC still showed it
        if (action != "decline" && state != State.RINGING) return true
        try {
            if (action.startsWith("decline")) declined = true
            when (action) {
                "accept" -> telecom.acceptRingingCall()
                "decline" -> telecom.endCall()
                "silence" -> silence(true)
                "decline-with-text" -> if (hub.settings.value.messages) {
                    val to = number
                    telecom.endCall()
                    if (to.isNotEmpty()) hub.messages.sendText(listOf(to), message.text("text"))
                }
            }
        } catch (e: SecurityException) {
            Log.w("Symbolon", "Call action not allowed", e)
        }
        return true
    }

    private fun silence(on: Boolean) {
        if (on == silenced) return
        val audio = context.getSystemService(AudioManager::class.java)
        // a phone that only vibrates would ring aloud after the call, because that is what taking back the silence means to Android
        if (on && audio.ringerMode != AudioManager.RINGER_MODE_NORMAL) return
        runCatching { audio.adjustStreamVolume(AudioManager.STREAM_RING, if (on) AudioManager.ADJUST_MUTE else AudioManager.ADJUST_UNMUTE, 0) }
            .onSuccess {
                silenced = on
                hub.store.edit { putBoolean(SILENCED, on) }
            }
            .onFailure { Log.w("Symbolon", "The ring tone cannot be changed", it) }
    }

    private companion object {
        const val SILENCED = "callSilenced"
    }
}
