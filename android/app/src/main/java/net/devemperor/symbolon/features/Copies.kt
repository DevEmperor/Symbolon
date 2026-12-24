package net.devemperor.symbolon.features

import android.database.Cursor
import android.net.Uri
import android.provider.CallLog.Calls
import android.provider.ContactsContract.Contacts
import android.provider.Telephony.Sms
import android.util.Log
import java.io.File
import java.io.OutputStream
import java.io.Writer
import java.text.DateFormat
import java.util.Date
import java.util.concurrent.Executors
import net.devemperor.symbolon.Feature
import net.devemperor.symbolon.Hub
import net.devemperor.symbolon.PcLink
import net.devemperor.symbolon.Permission
import net.devemperor.symbolon.net.Message
import net.devemperor.symbolon.ui.ownFile
import org.json.JSONObject

/**
 * Contacts, messages and the list of calls as files for the PC. Contacts are a vCard, which any address book reads. Messages
 * and calls are written like the app "SMS Backup & Restore" does it, so that they can also get back onto a phone.
 */
class Copies(hub: Hub) : Feature(hub) {
    private val worker = Executors.newSingleThreadExecutor()
    private val resolver get() = context.contentResolver

    override fun received(pc: PcLink, message: Message): Boolean {
        if (message.type != "make-copy") return false
        val what = message.text("what")
        worker.execute {
            val error = runCatching { make(pc, what) }.onFailure { Log.w("Symbolon", "No copy of $what", it) }.getOrDefault("failed")
            pc.send("copy-made", JSONObject().put("what", what).put("error", error))
        }
        return true
    }

    /** The reason if there is none. */
    private fun make(pc: PcLink, what: String): String {
        val s = hub.settings.value
        val (needs, on) = when (what) {
            "contacts" -> Permission.CONTACTS to (s.messages || s.calls)
            "messages" -> Permission.SMS to s.messages
            "calls" -> Permission.CALLS to s.calls
            else -> return "failed"
        }
        if (!on) return "off"
        if (!needs.granted(context)) return "permission"
        val file = ownFile(context, what.replaceFirstChar(Char::uppercase), if (what == "contacts") ".vcf" else ".xml")
        try {
            val count = file.outputStream().buffered().use { out ->
                when (what) {
                    "contacts" -> contacts(out)
                    "messages" -> out.writer().run { messages(this).also { flush() } }
                    else -> out.writer().run { calls(this).also { flush() } }
                }
            }
            if (count == 0) return "empty"
            hub.sharing.sendOwn(pc, listOf(file))
            return ""
        } finally {
            // it is open already, and nobody else needs it here
            file.delete()
        }
    }

    private fun contacts(out: OutputStream): Int {
        val keys = resolver.query(Contacts.CONTENT_URI, arrayOf(Contacts.LOOKUP_KEY), null, null, Contacts.DISPLAY_NAME)
            ?.use { row -> buildList { while (row.moveToNext()) row.getString(0)?.let(::add) } }.orEmpty()
        // Android writes them, all in one go would be too much for it
        for (some in keys.chunked(40)) {
            val uri = Uri.withAppendedPath(Contacts.CONTENT_MULTI_VCARD_URI, Uri.encode(some.joinToString(":")))
            resolver.openAssetFileDescriptor(uri, "r")?.use { it.createInputStream().use { input -> input.copyTo(out) } }
        }
        return keys.size
    }

    private fun messages(out: Writer): Int {
        val columns = arrayOf("address", "date", "type", "body", "read", "status", "date_sent", "sub_id")
        return resolver.query(Sms.CONTENT_URI, columns, null, null, "date ASC")?.use { row ->
            write(out, "smses", "sms", row) {
                listOf(
                    "protocol" to "0", "address" to row.getString(0), "date" to row.getString(1), "type" to row.getString(2), "subject" to "null", "body" to row.getString(3),
                    "toa" to "null", "sc_toa" to "null", "service_center" to "null", "read" to row.getString(4), "status" to row.getString(5), "locked" to "0",
                    "date_sent" to row.getString(6), "sub_id" to row.getString(7), "readable_date" to readable(row.getLong(1)), "contact_name" to nameOf(row.getString(0).orEmpty()),
                )
            }
        } ?: 0
    }

    private fun calls(out: Writer): Int {
        val columns = arrayOf(Calls.NUMBER, Calls.DURATION, Calls.DATE, Calls.TYPE, Calls.NUMBER_PRESENTATION, Calls.PHONE_ACCOUNT_ID, Calls.CACHED_NAME)
        return resolver.query(Calls.CONTENT_URI, columns, null, null, "${Calls.DATE} ASC")?.use { row ->
            write(out, "calls", "call", row) {
                listOf(
                    "number" to row.getString(0), "duration" to row.getString(1), "date" to row.getString(2), "type" to row.getString(3), "presentation" to row.getString(4),
                    "subscription_id" to row.getString(5), "readable_date" to readable(row.getLong(2)), "contact_name" to row.getString(6).orEmpty().ifEmpty { nameOf(row.getString(0).orEmpty()) },
                )
            }
        } ?: 0
    }

    private fun write(out: Writer, all: String, one: String, row: Cursor, values: () -> List<Pair<String, String?>>): Int {
        out.write("<?xml version='1.0' encoding='UTF-8' standalone='yes' ?>\n<$all count=\"${row.count}\">\n")
        while (row.moveToNext()) out.write(xmlLine(one, values()))
        out.write("</$all>\n")
        return row.count
    }

    private val format = DateFormat.getDateTimeInstance()
    private fun readable(time: Long) = format.format(Date(time))

    private fun nameOf(number: String) = hub.messages.nameOf(number).takeIf { it != number } ?: "(Unknown)"
}

/** Like `<sms address="…" body="…" />`. What was not there is written as "null", as in the files this is made after. */
internal fun xmlLine(name: String, values: List<Pair<String, String?>>): String = values.joinToString("", "  <$name", " />\n") { (key, value) -> " $key=\"${xmlText(value ?: "null")}\"" }

private fun xmlText(text: String) = buildString(text.length + 16) {
    var i = 0
    while (i < text.length) {
        val c = text.codePointAt(i)
        i += Character.charCount(c)
        when {
            c == '&'.code -> append("&amp;")
            c == '<'.code -> append("&lt;")
            c == '>'.code -> append("&gt;")
            c == '"'.code -> append("&quot;")
            c == '\n'.code || c == '\r'.code || c == '\t'.code -> append("&#").append(c).append(';')
            // half of an emoji, or something no file of this kind may contain
            c < 0x20 || c in 0xd800..0xdfff || c == 0xfffe || c == 0xffff -> append('\ufffd')
            else -> appendCodePoint(c)
        }
    }
}
