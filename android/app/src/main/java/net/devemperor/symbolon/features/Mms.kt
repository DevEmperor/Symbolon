package net.devemperor.symbolon.features

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.ConnectivityManager
import android.os.Handler
import android.os.Looper
import android.telephony.SmsManager
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.graphics.scale
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import net.devemperor.symbolon.Hub

/** A file in a picture message. */
class MmsPart(val type: String, val name: String, val data: ByteArray)

/**
 * A picture message the way the mobile network wants to have it: an "M-Send.req" of the OMA specification "MMS Encapsulation
 * Protocol", in the binary headers of WAP. Android sends it, but does not offer to write it.
 */
object MmsWriter {
    private const val TEXT = "text.txt"

    fun write(id: String, to: List<String>, text: String, files: List<MmsPart>): ByteArray {
        val out = Wsp()
        out.byte(0x8c).byte(0x80)                                  // a message to be sent
        out.byte(0x98).text(id)
        out.byte(0x8d).byte(0x92)                                  // version 1.2
        out.byte(0x89).byte(1).byte(0x81)                          // the network knows from whom
        for (number in to) out.byte(0x97).text(address(number))
        out.byte(0x8a).byte(0x80)                                  // from a person
        out.byte(0x86).byte(0x81)                                  // without a report of its delivery
        out.byte(0x90).byte(0x81)                                  // nor of its reading
        // several parts, of which the first one says how to show the others
        out.byte(0x84).measured(Wsp().byte(0xb3).byte(0x8a).text("<smil>").byte(0x89).text("application/smil"))

        val parts = buildList {
            add(MmsPart("application/smil", "smil.xml", smil(text.isNotEmpty(), files).toByteArray()) to "smil")
            files.forEachIndexed { i, file -> add(file to "part$i") }
            if (text.isNotEmpty()) add(MmsPart("text/plain", TEXT, text.toByteArray()) to "text")
        }
        out.number(parts.size)
        for ((part, name) in parts) {
            val kind = Wsp().text(part.type)
            if (part.type == "text/plain") kind.byte(0x81).byte(0xea)   // UTF-8
            kind.byte(0x85).text(part.name)
            val head = Wsp().measured(kind).byte(0xc0).quoted("<$name>").byte(0x8e).text(part.name)
            out.number(head.size).number(part.data.size).bytes(head).bytes(part.data)
        }
        return out.toByteArray()
    }

    /** A phone number without everything that is only there to be read, or an address of e-mail. */
    internal fun address(to: String): String =
        if ('@' in to) to.trim() else to.filter { it.isDigit() || it == '+' || it == '*' || it == '#' } + "/TYPE=PLMN"

    /** Names that every phone understands, and none twice. */
    fun names(files: List<MmsPart>): List<MmsPart> = files.mapIndexed { i, file ->
        val end = file.name.substringAfterLast('.', "").lowercase().filter { it in 'a'..'z' || it in '0'..'9' }.take(5)
        MmsPart(file.type, "${file.type.substringBefore('/')}_${i + 1}" + if (end.isEmpty()) "" else ".$end", file.data)
    }

    private fun smil(text: Boolean, files: List<MmsPart>): String {
        val pages = files.mapIndexed { i, file ->
            val kind = when (file.type.substringBefore('/')) {
                "image" -> "img"
                "video" -> "video"
                "audio" -> "audio"
                else -> "ref"
            }
            val words = if (text && i == 0) """<text src="$TEXT" region="Text"/>""" else ""
            """<par dur="5000ms"><$kind src="${file.name}"${if (kind == "audio") "" else " region=\"Image\""}/>$words</par>"""
        }.ifEmpty { listOf("""<par dur="5000ms"><text src="$TEXT" region="Text"/></par>""") }
        return """<smil><head><layout><root-layout/><region id="Image" top="0" left="0" height="80%" width="100%" fit="meet"/>""" +
            """<region id="Text" top="80%" left="0" height="20%" width="100%" fit="scroll"/></layout></head><body>${pages.joinToString("")}</body></smil>"""
    }

    /** The binary headers of WAP. */
    private class Wsp : ByteArrayOutputStream() {
        val size get() = count
        fun byte(value: Int) = apply { write(value) }
        fun bytes(value: ByteArray) = apply { write(value, 0, value.size) }
        fun bytes(value: Wsp) = bytes(value.toByteArray())

        fun text(value: String) = apply {
            val raw = value.replace("\u0000", "").toByteArray()
            // so that nobody takes the first letter for a number
            if (raw.isNotEmpty() && raw[0] < 0) write(0x7f)
            bytes(raw).byte(0)
        }

        fun quoted(value: String) = byte('"'.code).bytes(value.toByteArray()).byte(0)

        /** Seven bits in each byte, the highest first. */
        fun number(value: Int): Wsp = apply {
            for (shift in 28 downTo 7 step 7) if (value ushr shift != 0) write((value ushr shift and 0x7f) or 0x80)
            write(value and 0x7f)
        }

        fun measured(value: Wsp) = apply {
            if (value.size > 30) byte(31).number(value.size) else byte(value.size)
            bytes(value)
        }
    }
}

/** Sends picture messages and messages to groups. */
class MmsSender(private val hub: Hub) {
    private val context: Context get() = hub.app

    /** What fits into one message, 0 if this phone cannot send any. */
    fun limit(manager: SmsManager?): Int {
        val rules = runCatching { manager?.carrierConfigValues }.getOrNull() ?: return USUAL
        if (!rules.getBoolean(SmsManager.MMS_CONFIG_MMS_ENABLED, true)) return 0
        return rules.getInt(SmsManager.MMS_CONFIG_MAX_MESSAGE_SIZE, USUAL).takeIf { it > 0 }?.coerceAtMost(4 * 1024 * 1024) ?: USUAL
    }

    /** Blocks while the pictures are made small enough. [done] gets the reason if it did not work. */
    fun send(sim: Int, to: List<String>, text: String, files: List<MmsPart>, done: (String?) -> Unit) {
        val manager = hub.sims.writer(sim)
        val limit = limit(manager)
        if (manager == null || limit == 0) return done("This phone cannot send picture messages")
        val fitting = fit(files, limit - text.toByteArray().size - ROOM)
            ?: return done("Together this is too large for a message, which holds ${limit / 1024} KB")
        val number = System.nanoTime()
        val folder = File(context.cacheDir, "mms").apply { mkdirs() }
        // what was left when the phone was switched off in between
        folder.listFiles()?.filter { it.lastModified() < System.currentTimeMillis() - 86_400_000 }?.forEach(File::delete)
        val file = File(folder, "$number.pdu")
        val action = "${context.packageName}.MMS_SENT.$number"
        val open = AtomicBoolean(true)
        lateinit var receiver: BroadcastReceiver
        fun end(problem: String?) {
            if (!open.getAndSet(false)) return
            runCatching { context.unregisterReceiver(receiver) }
            file.delete()
            done(problem)
        }
        receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) = end(problem(resultCode))
        }
        ContextCompat.registerReceiver(context, receiver, IntentFilter(action), ContextCompat.RECEIVER_NOT_EXPORTED)
        try {
            file.writeBytes(MmsWriter.write("T${number.toString(16)}", to, text, MmsWriter.names(fitting)))
            val sent = PendingIntent.getBroadcast(context, 0, Intent(action).setPackage(context.packageName), PendingIntent.FLAG_IMMUTABLE)
            // Android lets the service that sends it read the file, and puts the message into the conversation
            manager.sendMultimediaMessage(context, FileProvider.getUriForFile(context, "${context.packageName}.files", file), null, null, sent)
            // Android tries several times, but the PC must not wait for ever
            Handler(Looper.getMainLooper()).postDelayed({ end("The phone does not say whether the message went out. Look into the conversation there.") }, PATIENCE)
        } catch (e: Exception) {
            Log.w("Symbolon", "Sending a picture message failed", e)
            end("The phone could not send the message")
        }
    }

    private fun problem(result: Int): String? = when (result) {
        android.app.Activity.RESULT_OK -> null
        SmsManager.MMS_ERROR_NO_DATA_NETWORK, MMS_ERROR_DATA_DISABLED -> "Switch on mobile data on the phone, picture messages need it"
        SmsManager.MMS_ERROR_INVALID_APN, SmsManager.MMS_ERROR_CONFIGURATION_ERROR -> "The phone does not know how to send picture messages in this network"
        else -> if (context.getSystemService(ConnectivityManager::class.java).activeNetwork == null) "The phone has no connection to the network" else "The mobile network did not take the message"
    }

    /** Pictures share what the other files leave. Null if that is not enough. */
    private fun fit(files: List<MmsPart>, limit: Int): List<MmsPart>? {
        fun shrinks(file: MmsPart) = file.type.startsWith("image/") && file.type != "image/gif"
        var left = limit - files.filterNot(::shrinks).sumOf { it.data.size }
        // the small ones first, what they do not need is for the others
        val done = HashMap<MmsPart, MmsPart>()
        val pictures = files.filter(::shrinks).sortedBy { it.data.size }
        pictures.forEachIndexed { i, picture ->
            val small = shrink(picture, left / (pictures.size - i)) ?: return null
            left -= small.data.size
            done[picture] = small
        }
        return if (left < 0) null else files.map { done[it] ?: it }
    }

    private fun shrink(picture: MmsPart, limit: Int): MmsPart? {
        if (picture.data.size <= limit && picture.type in listOf("image/jpeg", "image/png")) return picture
        val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(picture.data, 0, picture.data.size, size)
        val longest = maxOf(size.outWidth, size.outHeight)
        for (edge in listOf(1600, 1200, 900, 640, 400)) {
            if (edge > longest && edge != 400) continue
            val options = BitmapFactory.Options().apply { inSampleSize = maxOf(1, Integer.highestOneBit(maxOf(1, longest / edge))) }
            val read = BitmapFactory.decodeByteArray(picture.data, 0, picture.data.size, options) ?: return null
            val part = edge.toFloat() / maxOf(read.width, read.height)
            val bitmap = if (part < 1) read.scale(maxOf(1, (read.width * part).toInt()), maxOf(1, (read.height * part).toInt())) else read
            for (quality in listOf(86, 72, 58)) {
                val data = ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.JPEG, quality, it) }.toByteArray()
                if (data.size <= limit) return MmsPart("image/jpeg", picture.name.substringBeforeLast('.') + ".jpg", data)
            }
        }
        return null
    }

    private companion object {
        /** What every network takes. */
        const val USUAL = 300 * 1024
        /** For the headers. */
        const val ROOM = 6 * 1024
        const val PATIENCE = 6 * 60_000L
        /** SmsManager has it only since Android 11. */
        const val MMS_ERROR_DATA_DISABLED = 11
    }
}
