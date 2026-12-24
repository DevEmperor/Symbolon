package net.devemperor.symbolon.features

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.database.ContentObserver
import android.database.Cursor
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.ContactsContract
import android.provider.Telephony
import android.telephony.SmsManager
import android.util.Log
import androidx.core.content.ContextCompat
import java.io.ByteArrayOutputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import net.devemperor.symbolon.Feature
import net.devemperor.symbolon.Hub
import net.devemperor.symbolon.PcLink
import net.devemperor.symbolon.Permission
import net.devemperor.symbolon.net.Message
import org.json.JSONArray
import org.json.JSONObject

/** Text messages: the PC asks for what it shows, nothing is copied to it in advance. */
class Messages(hub: Hub) : Feature(hub) {
    private val worker = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private val resolver get() = context.contentResolver
    private val names = ConcurrentHashMap<String, String>()
    private var watching = false

    private val changed = Runnable {
        names.clear()
        hub.broadcast("sms-changed")
    }
    private val observer = object : ContentObserver(main) {
        override fun onChange(selfChange: Boolean) {
            // one message causes several changes
            main.removeCallbacks(changed)
            main.postDelayed(changed, 400)
        }
    }

    private val ready get() = hub.settings.value.messages && Permission.SMS.granted(context)

    override fun start() = watch()
    override fun appeared() = watch()

    private fun watch() {
        if (watching || !ready) return
        watching = runCatching { resolver.registerContentObserver(Uri.parse("content://mms-sms/"), true, observer) }.isSuccess
        // names of the people in the list may change
        runCatching { resolver.registerContentObserver(ContactsContract.Contacts.CONTENT_URI, true, observer) }
    }

    /** Who wrote the newest message and what, if it has only just arrived. */
    fun justArrived(): Pair<String, String>? = if (!ready) null else runCatching {
        resolver.query(
            Telephony.Sms.Inbox.CONTENT_URI, arrayOf("address", "body"), "date > ?", arrayOf((System.currentTimeMillis() - 60_000).toString()), "date DESC LIMIT 1",
        ).rows { nameOf(it.getString(0).orEmpty()) to it.getString(1).orEmpty() }.firstOrNull()
    }.getOrNull()

    override fun stop() {
        if (watching) resolver.unregisterContentObserver(observer)
        watching = false
    }

    override fun received(pc: PcLink, message: Message): Boolean {
        val body = message.body
        val work: () -> Unit = when (message.type) {
            "sms-threads" -> ({ pc.send("sms-threads", JSONObject().put("threads", threads())) })
            "sms-messages" -> ({
                val thread = body.getLong("thread")
                val before = body.optLong("before", Long.MAX_VALUE)
                val list = messages(thread, before, 40)
                pc.send("sms-messages", JSONObject().put("thread", thread).put("older", body.has("before")).put("more", list.length() >= 40).put("messages", list))
            })
            "sms-picture" -> ({ picture(body.getLong("part"))?.let { pc.send("sms-picture", JSONObject().put("part", body.getLong("part")), it) } })
            "sms-send" -> ({
                val to = body.getJSONArray("to").let { list -> (0 until list.length()).map(list::getString) }
                sendText(to, body.getString("text")) { error -> pc.send("sms-sent", JSONObject().put("ok", error == null).put("error", error ?: "")) }
            })
            "contacts" -> ({ pc.send("contacts", JSONObject().put("query", body.optString("query")).put("contacts", contacts(body.optString("query")))) })
            else -> return false
        }
        // the names have a permission of their own, but belong to the same switch
        if (if (message.type == "contacts") !hub.settings.value.messages else !ready) return true
        worker.execute { runCatching(work).onFailure { Log.w("Symbolon", "${message.type} failed", it) } }
        return true
    }

    // --- conversations --------------------------------------------------------------------------------------

    private inline fun <T> Cursor?.rows(row: (Cursor) -> T): List<T> = this?.use { cursor ->
        buildList { while (cursor.moveToNext()) add(row(cursor)) }
    }.orEmpty()

    private fun threads(): JSONArray {
        val result = JSONArray()
        val all = Uri.parse("content://mms-sms/conversations").buildUpon().appendQueryParameter("simple", "true").build()
        val columns = arrayOf("_id", "date", "snippet", "recipient_ids", "read")
        val numbers = HashMap<String, String>()
        resolver.query(Uri.parse("content://mms-sms/canonical-addresses"), arrayOf("_id", "address"), null, null, null).rows { numbers[it.getString(0)] = it.getString(1).orEmpty() }
        resolver.query(all, columns, "message_count > 0", null, "date DESC LIMIT 300").rows { row ->
            val to = row.getString(3).orEmpty().split(' ').mapNotNull(numbers::get).filter { it.isNotEmpty() }
            if (to.isEmpty()) return@rows
            result.put(JSONObject().put("id", row.getLong(0)).put("time", row.getLong(1)).put("text", row.getString(2).orEmpty())
                .put("unread", row.getInt(4) == 0).put("name", to.joinToString { nameOf(it) }).put("to", JSONArray(to)))
        }
        return result
    }

    private class Entry(val time: Long, val body: JSONObject)

    private fun messages(thread: Long, before: Long, count: Int): JSONArray {
        val sms = resolver.query(
            Telephony.Sms.CONTENT_URI, arrayOf("_id", "address", "body", "date", "type"), "thread_id = ? AND date < ?",
            arrayOf(thread.toString(), before.toString()), "date DESC LIMIT $count",
        ).rows { row ->
            val type = row.getInt(4)
            Entry(row.getLong(3), JSONObject().put("id", "s${row.getLong(0)}").put("text", row.getString(2).orEmpty())
                .put("mine", type != Telephony.Sms.MESSAGE_TYPE_INBOX).put("failed", type == Telephony.Sms.MESSAGE_TYPE_FAILED)
                .put("from", if (type == Telephony.Sms.MESSAGE_TYPE_INBOX) nameOf(row.getString(1).orEmpty()) else ""))
        }
        val mms = resolver.query(
            Telephony.Mms.CONTENT_URI, arrayOf("_id", "date", "msg_box", "sub"), "thread_id = ? AND date < ? AND m_type IN (128, 132)",
            arrayOf(thread.toString(), (if (before == Long.MAX_VALUE) before else (before + 999) / 1000).toString()), "date DESC LIMIT $count",
        ).rows { row -> mms(row.getLong(0), row.getLong(1) * 1000, row.getInt(2) != Telephony.Mms.MESSAGE_BOX_INBOX) }.filter { it.time < before }
        val newest = (sms + mms).sortedByDescending { it.time }.take(count).reversed()
        return JSONArray(newest.map { it.body.put("time", it.time) })
    }

    private fun mms(id: Long, time: Long, mine: Boolean): Entry {
        val text = StringBuilder()
        val pictures = JSONArray()
        val others = JSONArray()
        resolver.query(Uri.parse("content://mms/part"), arrayOf("_id", "ct", "text", "name"), "mid = ?", arrayOf(id.toString()), null).rows { part ->
            val type = part.getString(1).orEmpty()
            when {
                type == "text/plain" -> text.append(part.getString(2).orEmpty())
                type.startsWith("image/") -> pictures.put(part.getLong(0))
                type != "application/smil" -> others.put(type.substringBefore('/'))
            }
        }
        var from = ""
        if (!mine) resolver.query(Uri.parse("content://mms/$id/addr"), arrayOf("address"), "type = 137", null, null).rows { from = nameOf(it.getString(0).orEmpty()) }
        return Entry(time, JSONObject().put("id", "m$id").put("text", text.toString()).put("mine", mine).put("from", from).put("pictures", pictures).put("others", others))
    }

    private fun picture(part: Long): ByteArray? {
        val uri = Uri.parse("content://mms/part/$part")
        val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, size) }
        val options = BitmapFactory.Options().apply { inSampleSize = maxOf(1, maxOf(size.outWidth, size.outHeight) / 1200) }
        val bitmap = resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) } ?: return null
        return ByteArrayOutputStream().also { bitmap.compress(android.graphics.Bitmap.CompressFormat.JPEG, 86, it) }.toByteArray()
    }

    // --- people ---------------------------------------------------------------------------------------------

    /** The number itself if nobody is known by it. */
    fun nameOf(number: String): String = names.getOrPut(number) {
        if (number.isEmpty() || !Permission.CONTACTS.granted(context)) return@getOrPut number
        val uri = Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(number))
        runCatching { resolver.query(uri, arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME), null, null, null).rows { it.getString(0) }.firstOrNull() }.getOrNull() ?: number
    }

    private fun contacts(query: String): JSONArray {
        val result = JSONArray()
        if (!Permission.CONTACTS.granted(context)) return result
        val phone = ContactsContract.CommonDataKinds.Phone.CONTENT_FILTER_URI
        val columns = arrayOf(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER, ContactsContract.CommonDataKinds.Phone.TYPE)
        val seen = HashSet<String>()
        val order = "${ContactsContract.CommonDataKinds.Phone.TIMES_CONTACTED} DESC, ${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME}"
        val uri = if (query.isBlank()) ContactsContract.CommonDataKinds.Phone.CONTENT_URI else Uri.withAppendedPath(phone, Uri.encode(query))
        resolver.query(uri, columns, null, null, order).rows { row ->
            val number = row.getString(1).orEmpty()
            if (result.length() < 30 && seen.add(row.getString(0) + number.filter(Char::isDigit).takeLast(8))) {
                val type = context.getString(ContactsContract.CommonDataKinds.Phone.getTypeLabelResource(row.getInt(2)))
                result.put(JSONObject().put("name", row.getString(0).orEmpty()).put("number", number).put("kind", type))
            }
        }
        return result
    }

    // --- sending --------------------------------------------------------------------------------------------

    /** [done] gets the reason if it did not work. */
    fun sendText(to: List<String>, text: String, done: (String?) -> Unit = {}) {
        if (to.isEmpty() || text.isBlank()) return
        if (!Permission.SMS.granted(context)) return done("Symbolon may not send messages on the phone")
        @Suppress("DEPRECATION")
        val manager = (if (Build.VERSION.SDK_INT >= 31) context.getSystemService(SmsManager::class.java) else SmsManager.getDefault())
            ?: return done("This phone cannot send messages")
        val action = "${context.packageName}.SENT.${System.nanoTime()}"
        val parts = manager.divideMessage(text)
        var open = parts.size * to.size
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (open <= 0) return
                open = if (resultCode != android.app.Activity.RESULT_OK) 0 else open - 1
                if (open > 0) return
                runCatching { context.unregisterReceiver(this) }
                done(if (resultCode == android.app.Activity.RESULT_OK) null else "The mobile network did not take the message")
            }
        }
        ContextCompat.registerReceiver(context, receiver, IntentFilter(action), ContextCompat.RECEIVER_NOT_EXPORTED)
        val sent = PendingIntent.getBroadcast(context, 0, Intent(action).setPackage(context.packageName), PendingIntent.FLAG_IMMUTABLE)
        try {
            for (number in to) manager.sendMultipartTextMessage(number, null, parts, ArrayList(parts.map { sent }), null)
        } catch (e: Exception) {
            Log.w("Symbolon", "Sending failed", e)
            open = 0
            runCatching { context.unregisterReceiver(receiver) }
            done("The phone could not send the message")
        }
    }
}
