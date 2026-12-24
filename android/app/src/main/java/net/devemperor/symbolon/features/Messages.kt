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
import android.os.Handler
import android.os.Looper
import android.provider.ContactsContract
import android.provider.Telephony
import android.util.Log
import android.webkit.MimeTypeMap
import androidx.core.content.ContextCompat
import java.io.ByteArrayOutputStream
import java.io.File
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
            "sms-save" -> ({ save(pc, body.getLong("part")) })
            "sms-part" -> ({ keep(pc, message.text("id"), MmsPart(message.text("kind"), message.text("name"), message.blob)) })
            "sms-send" -> ({
                val to = body.getJSONArray("to").strings()
                val text = body.optString("text")
                val sim = body.optInt("sim", -1)
                val wanted = body.optJSONArray("parts")?.strings().orEmpty()
                val files = synchronized(waiting) { waiting.remove(pc.id) }.orEmpty().let { all -> wanted.mapNotNull(all::get) }
                val done = { error: String? -> pc.send("sms-sent", JSONObject().put("ok", error == null).put("error", error ?: "")).let { } }
                when {
                    files.size < wanted.size -> done("The files did not arrive completely, try it again")
                    files.isEmpty() && !body.optBoolean("group") -> sendText(to, text, sim, done)
                    to.isNotEmpty() -> mms.send(sim, to, text, files, done)
                }
            })
            "contacts" -> ({ pc.send("contacts", JSONObject().put("query", body.optString("query")).put("contacts", contacts(body.optString("query")))) })
            else -> return false
        }
        // the names have a permission of their own, but belong to the same switch
        if (if (message.type == "contacts") !hub.settings.value.messages else !ready) return true
        worker.execute { runCatching(work).onFailure { Log.w("Symbolon", "${message.type} failed", it) } }
        return true
    }

    // --- files that go out ----------------------------------------------------------------------------------

    private val mms = MmsSender(hub)
    /** What the PCs have sent for their next message, by the id of the PC and their own. */
    private val waiting = HashMap<String, LinkedHashMap<String, MmsPart>>()

    private fun keep(pc: PcLink, id: String, part: MmsPart) = synchronized(waiting) {
        val parts = waiting.getOrPut(pc.id, ::LinkedHashMap)
        // a PC that never sends the message must not fill the memory
        if (parts.size >= MOST_PARTS || parts.values.sumOf { it.data.size } + part.data.size > MOST_BYTES) parts.clear()
        parts[id] = part
    }

    override fun disconnected(pc: PcLink) {
        synchronized(waiting) { waiting.remove(pc.id) }
    }

    /** What fits into one picture message, for the PC. */
    fun mmsLimit() = mms.limit(hub.sims.writer(-1))

    private fun JSONArray.strings() = List(length()) { getString(it) }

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
            // Android only knows the subject of a picture message. Looking into it takes a moment, so only for the ones on top
            val text = row.getString(2).orEmpty().ifEmpty { if (result.length() < 40) newestMms(row.getLong(0)) else "" }
            result.put(JSONObject().put("id", row.getLong(0)).put("time", row.getLong(1)).put("text", text)
                .put("unread", row.getInt(4) == 0).put("name", to.joinToString { nameOf(it) }).put("to", JSONArray(to)))
        }
        return result
    }

    private class Entry(val time: Long, val body: JSONObject)

    private fun messages(thread: Long, before: Long, count: Int): JSONArray {
        val sms = resolver.query(
            Telephony.Sms.CONTENT_URI, arrayOf("_id", "address", "body", "date", "type", "sub_id"), "thread_id = ? AND date < ?",
            arrayOf(thread.toString(), before.toString()), "date DESC LIMIT $count",
        ).rows { row ->
            val type = row.getInt(4)
            Entry(row.getLong(3), JSONObject().put("id", "s${row.getLong(0)}").put("sim", if (row.isNull(5)) -1 else row.getInt(5)).put("text", row.getString(2).orEmpty())
                .put("mine", type != Telephony.Sms.MESSAGE_TYPE_INBOX).put("failed", type == Telephony.Sms.MESSAGE_TYPE_FAILED)
                .put("from", if (type == Telephony.Sms.MESSAGE_TYPE_INBOX) nameOf(row.getString(1).orEmpty()) else ""))
        }
        // 128 was sent, 132 was received. Android does not show the ones that are not loaded yet
        val mms = resolver.query(
            Telephony.Mms.CONTENT_URI, arrayOf("_id", "date", "msg_box", "sub", "sub_cs", "sub_id"), "thread_id = ? AND date < ? AND m_type IN (128, 132)",
            arrayOf(thread.toString(), (if (before == Long.MAX_VALUE) before else (before + 999) / 1000).toString()), "date DESC LIMIT $count",
        ).rows { row ->
            val box = row.getInt(2)
            val entry = Entry(row.getLong(1) * 1000, content(row.getLong(0), box != Telephony.Mms.MESSAGE_BOX_INBOX, subject(row.getString(3), row.getInt(4))))
            entry.body.put("sim", if (row.isNull(5)) -1 else row.getInt(5)).put("failed", box == Telephony.Mms.MESSAGE_BOX_FAILED)
            entry
        }.filter { it.time < before }
        val newest = (sms + mms).sortedByDescending { it.time }.take(count).reversed()
        return JSONArray(newest.map { it.body.put("time", it.time) })
    }

    /** The database keeps the bytes of the subject as if they were Latin letters. */
    private fun subject(raw: String?, charset: Int): String {
        val text = raw?.toByteArray(Charsets.ISO_8859_1)?.toString(if (charset == 0 || charset == 106) Charsets.UTF_8 else Charsets.ISO_8859_1)?.trim().orEmpty()
        // some phones write that there is none
        return if (text.lowercase().filter(Char::isLetter) == "nosubject") "" else text
    }

    /** What is in a picture message. */
    private fun content(id: Long, mine: Boolean, subject: String = ""): JSONObject {
        val text = StringBuilder(subject)
        val pictures = JSONArray()
        val others = JSONArray()
        resolver.query(Uri.parse("content://mms/part"), arrayOf("_id", "ct", "text", "name", "cl", "_data"), "mid = ?", arrayOf(id.toString()), "seq").rows { part ->
            val type = part.getString(1).orEmpty()
            when {
                type == "text/plain" -> {
                    if (text.isNotEmpty()) text.append('\n')
                    text.append(part.getString(2) ?: if (part.isNull(5)) "" else runCatching { read(part.getLong(0))?.decodeToString() }.getOrNull().orEmpty())
                }
                type.startsWith("image/") -> pictures.put(part.getLong(0))
                type != "application/smil" -> others.put(
                    JSONObject().put("part", part.getLong(0)).put("kind", type).put("name", (part.getString(3) ?: part.getString(4)).orEmpty()),
                )
            }
        }
        var from = ""
        if (!mine) resolver.query(Uri.parse("content://mms/$id/addr"), arrayOf("address"), "type = 137", null, null).rows { from = nameOf(it.getString(0).orEmpty()) }
        return JSONObject().put("id", "m$id").put("text", text.toString()).put("mine", mine).put("from", from).put("pictures", pictures).put("others", others)
    }

    /** In one line, for the list of the conversations. */
    private fun newestMms(thread: Long): String {
        val (id, subject) = resolver.query(
            Telephony.Mms.CONTENT_URI, arrayOf("_id", "sub", "sub_cs"), "thread_id = ? AND m_type IN (128, 132)", arrayOf(thread.toString()), "date DESC LIMIT 1",
        ).rows { it.getLong(0) to subject(it.getString(1), it.getInt(2)) }.firstOrNull() ?: return ""
        val content = content(id, mine = true, subject)
        return content.getString("text").ifEmpty {
            when {
                content.getJSONArray("pictures").length() > 1 -> "Pictures"
                content.getJSONArray("pictures").length() == 1 -> "Picture"
                content.getJSONArray("others").length() > 0 -> "Attachment"
                else -> "Picture message"
            }
        }
    }

    private fun part(id: Long): Uri = Uri.parse("content://mms/part/$id")
    private fun read(id: Long): ByteArray? = resolver.openInputStream(part(id))?.use { it.readBytes() }

    /** Sends the whole file to the PC, as any other file. */
    private fun save(pc: PcLink, id: Long) {
        val (type, given) = resolver.query(part(id), arrayOf("ct", "name", "cl"), null, null, null).rows { it.getString(0).orEmpty() to (it.getString(1) ?: it.getString(2)).orEmpty() }.firstOrNull() ?: return
        val end = given.substringAfterLast('.', "").takeIf { it.length in 2..5 && it.all(Char::isLetterOrDigit) }
            ?: MimeTypeMap.getSingleton().getExtensionFromMimeType(type) ?: type.substringAfter('/').filter(Char::isLetterOrDigit)
        val stem = given.substringAfterLast('/').substringBeforeLast('.').ifBlank { type.substringBefore('/') }
        val file = File(File(context.cacheDir, "mms").apply { mkdirs() }, "$stem.$end")
        file.writeBytes(read(id) ?: return)
        // what is open can be read even when it is gone
        hub.sharing.sendFile(pc, file)
        file.delete()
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

    /** [sim] as in [Sims], -1 for the usual one. [done] gets the reason if it did not work. */
    fun sendText(to: List<String>, text: String, sim: Int = -1, done: (String?) -> Unit = {}) {
        if (to.isEmpty() || text.isBlank()) return
        if (!Permission.SMS.granted(context)) return done("Symbolon may not send messages on the phone")
        val manager = hub.sims.writer(sim) ?: return done("This phone cannot send messages")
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

    private companion object {
        const val MOST_PARTS = 10
        const val MOST_BYTES = 40 * 1024 * 1024
    }
}
