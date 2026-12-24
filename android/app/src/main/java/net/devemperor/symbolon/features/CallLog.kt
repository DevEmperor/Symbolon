package net.devemperor.symbolon.features

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.CallLog.Calls
import android.provider.ContactsContract
import android.telecom.TelecomManager
import android.util.Log
import java.util.concurrent.Executors
import net.devemperor.symbolon.Feature
import net.devemperor.symbolon.Hub
import net.devemperor.symbolon.PcLink
import net.devemperor.symbolon.Permission
import net.devemperor.symbolon.R
import net.devemperor.symbolon.net.Message
import org.json.JSONArray
import org.json.JSONObject

/** The calls there were, for the page of the PC that shows them, and new ones that are begun there. */
class CallLog(hub: Hub) : Feature(hub) {
    private val worker = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private val names = HashMap<String, String>()
    private var watching = false

    private val changed = Runnable { hub.broadcast("calls-changed") }
    private val observer = object : ContentObserver(main) {
        override fun onChange(selfChange: Boolean) {
            worker.execute { names.clear() }
            main.removeCallbacks(changed)
            main.postDelayed(changed, 500)
        }
    }

    private val ready get() = hub.settings.value.calls && Permission.CALLS.granted(context)

    override fun start() = watch()
    override fun appeared() = watch()

    private fun watch() {
        if (watching || !ready) return
        watching = runCatching { context.contentResolver.registerContentObserver(Calls.CONTENT_URI, true, observer) }.isSuccess
    }

    override fun stop() {
        if (watching) context.contentResolver.unregisterContentObserver(observer)
        watching = false
    }

    override fun received(pc: PcLink, message: Message): Boolean {
        val body = message.body
        val work: () -> Unit = when (message.type) {
            "call-log" -> ({
                val list = calls(body.optLong("before", Long.MAX_VALUE))
                pc.send("call-log", JSONObject().put("calls", list).put("older", body.has("before")).put("more", list.length() >= PAGE))
            })
            "face" -> ({ pc.send("face", JSONObject().put("number", body.getString("number")), face(body.getString("number"))) })
            "dial" -> ({ pc.send("dialled", JSONObject().put("how", dial(pc, body.getString("number"), body.optInt("sim", -1)))) })
            else -> return false
        }
        // without the permission, the number can still be put into the phone app
        if (if (message.type == "dial") !hub.settings.value.calls else !ready) return true
        worker.execute { runCatching(work).onFailure { Log.w("Symbolon", "${message.type} failed", it) } }
        return true
    }

    private fun calls(before: Long): JSONArray {
        val result = JSONArray()
        val some = Calls.CONTENT_URI.buildUpon().appendQueryParameter(Calls.LIMIT_PARAM_KEY, PAGE.toString()).build()
        val columns = arrayOf(Calls._ID, Calls.NUMBER, Calls.CACHED_NAME, Calls.TYPE, Calls.DATE, Calls.DURATION, Calls.NUMBER_PRESENTATION)
        context.contentResolver.query(some, columns, "${Calls.DATE} < ?", arrayOf(before.toString()), "${Calls.DATE} DESC")?.use { row ->
            while (row.moveToNext()) {
                val number = if (row.getInt(6) == Calls.PRESENTATION_ALLOWED) row.getString(1).orEmpty() else ""
                val kind = when (row.getInt(3)) {
                    Calls.OUTGOING_TYPE -> "out"
                    Calls.MISSED_TYPE, Calls.VOICEMAIL_TYPE -> "missed"
                    Calls.REJECTED_TYPE -> "declined"
                    Calls.BLOCKED_TYPE -> "blocked"
                    else -> "in"
                }
                val name = row.getString(2).orEmpty().ifEmpty { nameOf(number) }
                result.put(JSONObject().put("id", row.getLong(0)).put("number", number).put("name", name).put("kind", kind).put("time", row.getLong(4)).put("seconds", row.getLong(5)))
            }
        }
        return result
    }

    private fun nameOf(number: String): String = if (number.isEmpty() || !Permission.CONTACTS.granted(context)) "" else names.getOrPut(number) {
        look(number, ContactsContract.PhoneLookup.DISPLAY_NAME).orEmpty()
    }

    private fun look(number: String, column: String): String? = runCatching {
        val uri = Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(number))
        context.contentResolver.query(uri, arrayOf(column), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
    }.getOrNull()

    private fun face(number: String): ByteArray {
        if (!Permission.CONTACTS.granted(context)) return ByteArray(0)
        val photo = look(number, ContactsContract.PhoneLookup.PHOTO_THUMBNAIL_URI) ?: return ByteArray(0)
        return context.contentResolver.openInputStream(Uri.parse(photo))?.use { it.readBytes() } ?: ByteArray(0)
    }

    /** "calling", or "ready" if the number only stands in the phone app, or "failed". */
    @SuppressLint("MissingPermission")
    private fun dial(pc: PcLink, number: String, sim: Int): String {
        val uri = Uri.fromParts("tel", number, null)
        // codes such as *#06# or *21*…# change something at the phone or at the network: only a person at the phone sends them off
        val plain = number.none { it == '*' || it == '#' }
        if (plain && context.checkSelfPermission(Manifest.permission.CALL_PHONE) == PackageManager.PERMISSION_GRANTED) {
            val telecom = context.getSystemService(TelecomManager::class.java)
            val more = Bundle().apply { hub.sims.caller(sim)?.let { putParcelable(TelecomManager.EXTRA_PHONE_ACCOUNT_HANDLE, it) } }
            if (runCatching { telecom.placeCall(uri, more) }.onFailure { Log.w("Symbolon", "The call did not begin", it) }.isSuccess) return "calling"
        }
        hub.sharing.open(pc, Intent(Intent.ACTION_DIAL, uri), context.getString(R.string.number_from, pc.pc.name), number)
        return "ready"
    }

    private companion object {
        const val PAGE = 80
    }
}
