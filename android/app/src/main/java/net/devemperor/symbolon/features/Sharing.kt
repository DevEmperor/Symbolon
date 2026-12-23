package net.devemperor.symbolon.features

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.res.AssetFileDescriptor
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Environment
import android.os.PowerManager
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.text.format.Formatter
import android.webkit.MimeTypeMap
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import java.io.Closeable
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlin.math.min
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import net.devemperor.symbolon.Feature
import net.devemperor.symbolon.Hub
import net.devemperor.symbolon.MainActivity
import net.devemperor.symbolon.Notes
import net.devemperor.symbolon.PcLink
import net.devemperor.symbolon.R
import net.devemperor.symbolon.net.Message
import net.devemperor.symbolon.net.SecureSocket
import org.json.JSONArray
import org.json.JSONObject

/** A transfer as the screens show it. */
data class Transfer(
    val id: Int,
    val title: String,
    val incoming: Boolean,
    val total: Long,
    val done: Long = 0,
    val state: State = State.RUNNING,
    val error: String? = null,
    /** What was received, to open it. */
    val uri: Uri? = null,
    val mime: String? = null,
) {
    enum class State { RUNNING, DONE, FAILED, CANCELLED }
    val progress get() = if (total > 0) done.toFloat() / total else 0f
}

/** Files, links and text, in both directions. */
class Sharing(hub: Hub) : Feature(hub) {
    val transfers = MutableStateFlow<List<Transfer>>(emptyList())

    private val numbers = AtomicInteger(System.currentTimeMillis().toInt() and 0xffffff)
    private val streams = HashMap<Int, Closeable>()
    private val wakeLock = context.getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "symbolon:files")

    // --- links ----------------------------------------------------------------------------------------------

    override fun connected(pc: PcLink) {
        // offers the PC directly in the share sheet
        val shortcut = ShortcutInfoCompat.Builder(context, pc.id)
            .setShortLabel(pc.pc.name)
            .setIcon(IconCompat.createWithResource(context, R.mipmap.ic_shortcut_pc))
            .setIntent(Intent(context, MainActivity::class.java).setAction(Intent.ACTION_VIEW))
            .setCategories(setOf("net.devemperor.symbolon.PC"))
            .setLongLived(true)
            .build()
        runCatching { ShortcutManagerCompat.pushDynamicShortcut(context, shortcut) }
    }

    override fun received(pc: PcLink, message: Message): Boolean {
        if (message.type != "link") return false
        val uri = Uri.parse(message.text("url"))
        val intent = when (uri.scheme?.lowercase()) {
            "http", "https", "geo" -> Intent(Intent.ACTION_VIEW, uri)
            "tel" -> Intent(Intent.ACTION_DIAL, uri)
            "sms", "mailto" -> Intent(Intent.ACTION_SENDTO, uri)
            else -> return true
        }.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        // in the background, Android only lets apps open something that may draw over others
        if (hub.visible || hub.settings.value.openLinks && android.provider.Settings.canDrawOverlays(context)) {
            if (runCatching { context.startActivity(intent) }.isSuccess) return true
        }
        val open = PendingIntent.getActivity(context, numbers.incrementAndGet(), intent, PendingIntent.FLAG_IMMUTABLE)
        Notes.show(context, "link", Notes.builder(context, Notes.RECEIVED)
            .setContentTitle(context.getString(R.string.link_from, pc.pc.name))
            .setContentText(uri.schemeSpecificPart.removePrefix("//"))
            .setContentIntent(open)
            .setAutoCancel(true)
            .addAction(0, context.getString(R.string.open), open)
            .build())
        return true
    }

    /** A link opens on the PC, any other text goes to its clipboard. */
    fun sendText(pc: PcLink, text: String) {
        val link = Regex("https?://\\S+").find(text)?.value
        // "Look at this: https://…" is what many apps share when the user shares a link
        if (link != null && text.length < link.length + 300) {
            pc.send("link", JSONObject().put("url", link))
            toast(context.getString(R.string.link_opened, pc.pc.name))
        } else {
            pc.send("text", JSONObject().put("text", text.take(1_000_000)))
            toast(context.getString(R.string.text_sent, pc.pc.name))
        }
    }

    // --- sending --------------------------------------------------------------------------------------------

    class Source(val name: String, val size: Long, val time: Long, val file: AssetFileDescriptor) : Closeable {
        override fun close() = runCatching { file.close() }.let { }
    }

    /** Opens the files at once: the permission to read them ends with the screen that shared them. Blocks. */
    fun openSources(uris: List<Uri>): List<Source> = uris.mapNotNull { uri ->
        runCatching {
            var name = uri.lastPathSegment?.substringAfterLast('/') ?: "file"
            var time = 0L
            context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                if (!cursor.moveToFirst()) return@use
                cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME).takeIf { it >= 0 }?.let { cursor.getString(it) }?.let { name = it }
                cursor.getColumnIndex(MediaStore.MediaColumns.DATE_MODIFIED).takeIf { it >= 0 }?.let { time = cursor.getLong(it) * 1000 }
                if (time == 0L) cursor.getColumnIndex("last_modified").takeIf { it >= 0 }?.let { time = cursor.getLong(it) }
            }
            if (!name.contains('.')) {
                context.contentResolver.getType(uri)?.let(MimeTypeMap.getSingleton()::getExtensionFromMimeType)?.let { name += ".$it" }
            }
            val file = context.contentResolver.openAssetFileDescriptor(uri, "r") ?: return@runCatching null
            if (file.length >= 0) return@runCatching Source(name, file.length, time, file)
            // the app does not say how long the file is: copy it first
            val copy = File.createTempFile("share", null, context.cacheDir)
            file.use { from -> from.createInputStream().use { input -> copy.outputStream().use(input::copyTo) } }
            val opened = android.os.ParcelFileDescriptor.open(copy, android.os.ParcelFileDescriptor.MODE_READ_ONLY)
            copy.delete()
            Source(name, opened.statSize, time, AssetFileDescriptor(opened, 0, opened.statSize))
        }.getOrNull()
    }

    fun send(pc: PcLink, sources: List<Source>) {
        if (sources.isEmpty()) return toast(context.getString(R.string.files_unreadable))
        val title = if (sources.size == 1) sources[0].name else context.resources.getQuantityString(R.plurals.files, sources.size, sources.size)
        val transfer = begin(Transfer(numbers.incrementAndGet(), title, false, sources.sumOf { it.size }), pc.pc.name)
        thread(name = "send") {
            run(transfer) {
                val list = JSONArray()
                for (source in sources) list.put(JSONObject().put("name", source.name).put("size", source.size).put("time", source.time))
                pc.openStream(JSONObject().put("kind", "files").put("files", list)).use { stream ->
                    hold(transfer.id, stream)
                    val buffer = ByteArray(SecureSocket.PIECE)
                    for (source in sources) source.file.createInputStream().use { input ->
                        var left = source.size
                        while (left > 0) {
                            val n = fill(input, buffer, left)
                            if (n <= 0) throw IOException(context.getString(R.string.files_unreadable))
                            stream.write(buffer, n)
                            left -= n
                            advance(transfer.id, n)
                        }
                    }
                    val answer = stream.readMessage()
                    if (!answer.body.optBoolean("ok")) throw IOException(answer.text("error"))
                }
                null
            }
            sources.forEach(Source::close)
        }
    }

    private fun fill(input: FileInputStream, buffer: ByteArray, left: Long): Int {
        var at = 0
        val most = min(buffer.size.toLong(), left).toInt()
        while (at < most) {
            val n = input.read(buffer, at, most - at)
            if (n < 0) break
            at += n
        }
        return at
    }

    // --- receiving ------------------------------------------------------------------------------------------

    override fun serveStream(pc: PcLink, request: Message, stream: SecureSocket): Boolean {
        if (request.text("kind") != "files") return false
        val list = request.body.getJSONArray("files")
        val files = (0 until list.length()).map(list::getJSONObject)
        val title = if (files.size == 1) files[0].getString("name").substringAfterLast('/') else context.resources.getQuantityString(R.plurals.files, files.size, files.size)
        val transfer = begin(Transfer(numbers.incrementAndGet(), title, true, files.sumOf { it.getLong("size") }), pc.pc.name)
        run(transfer) {
            hold(transfer.id, stream)
            var last: Uri? = null
            for (file in files) last = save(file, stream, transfer.id)
            stream.writeMessage(Message(JSONObject().put("ok", true)))
            // several files: the folder they are in
            if (files.size == 1) last else null
        }
        return true
    }

    private fun save(file: JSONObject, stream: SecureSocket, transfer: Int): Uri {
        val path = file.getString("name").split('/').filter { it.isNotEmpty() && it != "." && it != ".." }
        val name = path.lastOrNull() ?: "file"
        val folder = (listOf(Environment.DIRECTORY_DOWNLOADS) + path.dropLast(1)).joinToString("/")
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.RELATIVE_PATH, folder)
            put(MediaStore.MediaColumns.MIME_TYPE, mimeOf(name))
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: throw IOException(context.getString(R.string.files_not_saved))
        try {
            (resolver.openOutputStream(uri) ?: throw IOException(context.getString(R.string.files_not_saved))).use { output ->
                var left = file.getLong("size")
                while (left > 0) {
                    val piece = stream.read()
                    if (piece.isEmpty() || piece.size > left) throw IOException("Strange piece")
                    output.write(piece)
                    left -= piece.size
                    advance(transfer, piece.size)
                }
            }
            resolver.update(uri, ContentValues().apply {
                put(MediaStore.MediaColumns.IS_PENDING, 0)
                file.optLong("time").takeIf { it > 0 }?.let { put(MediaStore.MediaColumns.DATE_MODIFIED, it / 1000) }
            }, null, null)
            return uri
        } catch (e: Throwable) {
            runCatching { resolver.delete(uri, null, null) }
            throw e
        }
    }

    private fun mimeOf(name: String) =
        MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substringAfterLast('.', "").lowercase()) ?: "application/octet-stream"

    // --- what is going on -----------------------------------------------------------------------------------

    private fun begin(transfer: Transfer, pcName: String): Transfer {
        transfers.update { list -> listOf(transfer) + list.take(19) }
        names[transfer.id] = pcName
        shown[transfer.id] = 0L
        notify(transfer)
        return transfer
    }

    private val names = java.util.concurrent.ConcurrentHashMap<Int, String>()
    private val shown = java.util.concurrent.ConcurrentHashMap<Int, Long>()

    /** Does the work and notes how it ended. [work] returns what can be opened afterwards. */
    private fun run(transfer: Transfer, work: () -> Uri?) {
        @Suppress("WakelockTimeout")
        wakeLock.acquire()
        try {
            val uri = work()
            change(transfer.id) { it.copy(state = Transfer.State.DONE, done = it.total, uri = uri, mime = uri?.let { mimeOf(transfer.title) }) }
        } catch (e: Exception) {
            change(transfer.id) {
                if (it.state == Transfer.State.CANCELLED) it
                else it.copy(state = Transfer.State.FAILED, error = e.message?.takeIf { text -> e is IOException && text.contains(' ') } ?: context.getString(R.string.connection_lost))
            }
        } finally {
            wakeLock.release()
            synchronized(streams) { streams.remove(transfer.id) }
            transfers.value.find { it.id == transfer.id }?.let(::notify)
            shown.remove(transfer.id)
        }
    }

    private fun hold(id: Int, stream: Closeable) = synchronized(streams) { streams[id] = stream }.let { }

    private inline fun change(id: Int, crossinline change: (Transfer) -> Transfer) =
        transfers.update { list -> list.map { if (it.id == id) change(it) else it } }

    private fun advance(id: Int, bytes: Int) {
        change(id) { it.copy(done = it.done + bytes) }
        val now = System.currentTimeMillis()
        if (now - (shown[id] ?: return) < 500) return
        shown[id] = now
        transfers.value.find { it.id == id }?.let(::notify)
    }

    fun cancel(id: Int) {
        change(id) { if (it.state == Transfer.State.RUNNING) it.copy(state = Transfer.State.CANCELLED) else it }
        synchronized(streams) { streams[id] }?.close()
    }

    fun clear() = transfers.update { list -> list.filter { it.state == Transfer.State.RUNNING } }

    fun openIntent(transfer: Transfer): Intent = if (transfer.uri != null) {
        Intent(Intent.ACTION_VIEW).setDataAndType(transfer.uri, transfer.mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
    } else {
        Intent(android.app.DownloadManager.ACTION_VIEW_DOWNLOADS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    private fun notify(transfer: Transfer) {
        val tag = "transfer-${transfer.id}"
        val pcName = names[transfer.id].orEmpty()
        if (transfer.state == Transfer.State.CANCELLED || transfer.state == Transfer.State.DONE && !transfer.incoming) return Notes.cancel(context, tag)
        val note = Notes.builder(context, if (transfer.state == Transfer.State.DONE) Notes.RECEIVED else Notes.FILES).setContentTitle(transfer.title)
        when (transfer.state) {
            Transfer.State.RUNNING -> {
                val cancel = PendingIntent.getBroadcast(context, transfer.id, Intent(context, Cancel::class.java).putExtra("id", transfer.id), PendingIntent.FLAG_IMMUTABLE)
                note.setContentText(context.getString(if (transfer.incoming) R.string.receiving_from else R.string.sending_to, pcName))
                    .setProgress(1000, (transfer.progress * 1000).toInt(), false)
                    .setOngoing(true).setOnlyAlertOnce(true)
                    .setCategory(NotificationCompat.CATEGORY_PROGRESS)
                    .addAction(0, context.getString(R.string.cancel), cancel)
            }
            Transfer.State.FAILED -> note.setContentText(transfer.error)
            else -> {
                val open = PendingIntent.getActivity(context, transfer.id, openIntent(transfer), PendingIntent.FLAG_IMMUTABLE)
                note.setContentText(context.getString(R.string.received_from, pcName) + ", " + Formatter.formatShortFileSize(context, transfer.total))
                    .setContentIntent(open).setAutoCancel(true)
                if (transfer.uri != null) {
                    val share = Intent.createChooser(Intent(Intent.ACTION_SEND).setType(transfer.mime).putExtra(Intent.EXTRA_STREAM, transfer.uri)
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), null)
                    note.addAction(0, context.getString(R.string.open), open)
                    note.addAction(0, context.getString(R.string.share), PendingIntent.getActivity(context, -transfer.id, share, PendingIntent.FLAG_IMMUTABLE))
                    if (transfer.mime?.startsWith("image/") == true) picture(transfer.uri)?.let {
                        note.setLargeIcon(it).setStyle(NotificationCompat.BigPictureStyle().bigPicture(it).bigLargeIcon(null as Bitmap?))
                    }
                }
            }
        }
        Notes.show(context, tag, note.build())
    }

    private fun picture(uri: Uri): Bitmap? = runCatching {
        val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, size) }
        val options = BitmapFactory.Options().apply { inSampleSize = maxOf(1, maxOf(size.outWidth, size.outHeight) / 1000) }
        context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
    }.getOrNull()

    class Cancel : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = Hub.of(context).sharing.cancel(intent.getIntExtra("id", 0))
    }

    private fun toast(text: String) = android.os.Handler(android.os.Looper.getMainLooper()).post { Toast.makeText(context, text, Toast.LENGTH_SHORT).show() }.let { }
}
