package net.devemperor.symbolon.features

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.res.AssetFileDescriptor
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.os.PowerManager
import android.os.SystemClock
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import android.text.format.Formatter
import android.util.AtomicFile
import android.webkit.MimeTypeMap
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import java.io.Closeable
import java.io.File
import java.io.FileInputStream
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlin.math.min
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import net.devemperor.symbolon.AppIcon
import net.devemperor.symbolon.Feature
import net.devemperor.symbolon.Hub
import net.devemperor.symbolon.MainActivity
import net.devemperor.symbolon.Notes
import net.devemperor.symbolon.PcLink
import net.devemperor.symbolon.R
import net.devemperor.symbolon.Screen
import net.devemperor.symbolon.net.Message
import net.devemperor.symbolon.net.SecureSocket
import org.json.JSONArray
import org.json.JSONObject

/** So many files of a folder are sent at once at most. */
private const val MOST_FILES = 5000

/** A transfer as the screens show it. */
data class Transfer(
    val id: Int,
    val title: String,
    val incoming: Boolean,
    val total: Long,
    val done: Long = 0,
    val state: State = State.RUNNING,
    val error: String? = null,
    /** What was received. */
    val saved: List<Uri> = emptyList(),
    val mime: String? = null,
    /** The user has chosen a place for it. */
    val moved: Boolean = false,
    /** The name of the PC. */
    val pc: String = "",
    /** When it began, in ms since 1970. */
    val time: Long = 0,
) {
    enum class State { RUNNING, DONE, FAILED, CANCELLED }

    fun toJson(): JSONObject = JSONObject().put("id", id).put("title", title).put("incoming", incoming).put("total", total).put("state", state.name)
        .put("error", error).put("saved", JSONArray(saved.map { it.toString() })).put("mime", mime).put("moved", moved).put("pc", pc).put("time", time)

    companion object {
        const val MOST = 30

        /** One that was going on when the app was ended did not arrive. [lost] says so. */
        fun of(json: JSONObject, lost: String): Transfer? {
            val state = State.entries.find { it.name == json.optString("state") } ?: return null
            val total = json.optLong("total")
            val moved = json.optBoolean("moved")
            val files = json.optJSONArray("saved") ?: JSONArray()
            return Transfer(
                json.optInt("id"), json.optString("title"), json.optBoolean("incoming"), total, if (state == State.DONE) total else 0,
                if (state == State.RUNNING) State.FAILED else state, if (state == State.RUNNING) lost else json.optString("error").ifEmpty { null },
                // a place that the user has chosen may only be opened until the app ends
                if (moved) emptyList() else (0 until files.length()).map { Uri.parse(files.getString(it)) },
                json.optString("mime").ifEmpty { null }, moved, json.optString("pc"), json.optLong("time"),
            )
        }
    }
    val progress get() = if (total > 0) done.toFloat() / total else 0f
    /** A single file can be opened, several are found in their folder. */
    val uri get() = saved.singleOrNull()
    /** An intent cannot carry any number of files. */
    val movable get() = state == State.DONE && !moved && saved.size in 1..500
}

/** Files, links and text, in both directions. */
class Sharing(hub: Hub) : Feature(hub) {
    private val file = AtomicFile(File(context.filesDir, "transfers.json"))
    val transfers by lazy { MutableStateFlow(load()) }

    private val numbers = AtomicInteger(System.currentTimeMillis().toInt() and 0xffffff)
    private val streams = HashMap<Int, Closeable>()
    private val wakeLock = context.getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "symbolon:files")

    // --- links ----------------------------------------------------------------------------------------------

    override fun connected(pc: PcLink) = offer(pc)

    /** Offers the PC directly in the share sheet. */
    fun offer(pc: PcLink) {
        val shortcut = ShortcutInfoCompat.Builder(context, pc.id)
            .setShortLabel(pc.pc.name)
            .setIcon(AppIcon.pc(hub))
            .setIntent(Intent(context, MainActivity::class.java).setAction(Intent.ACTION_VIEW))
            .setCategories(setOf("net.devemperor.symbolon.PC"))
            .setLongLived(true)
            .build()
        runCatching { ShortcutManagerCompat.pushDynamicShortcut(context, shortcut) }
    }

    /** The PC was removed: the share sheet must not offer it any more. */
    fun forget(id: String) = runCatching { ShortcutManagerCompat.removeLongLivedShortcuts(context, listOf(id)) }.let { }

    override fun received(pc: PcLink, message: Message): Boolean {
        if (message.type == "ask-picture") return true.also { ask(pc, message.text("what")) }
        if (message.type != "link") return false
        val uri = Uri.parse(message.text("url"))
        val intent = when (uri.scheme?.lowercase()) {
            "http", "https", "geo" -> Intent(Intent.ACTION_VIEW, uri)
            "tel" -> Intent(Intent.ACTION_DIAL, uri)
            "sms", "mailto" -> Intent(Intent.ACTION_SENDTO, uri)
            else -> return true
        }
        open(pc, intent, context.getString(R.string.link_from, pc.pc.name), uri.schemeSpecificPart.removePrefix("//"))
        return true
    }

    /** Opens something the PC wants to have opened, or puts it into a notification if Android does not allow more. */
    fun open(pc: PcLink, intent: Intent, title: String, text: String): Boolean {
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        // in the background, Android only lets apps open something that may draw over others
        if (hub.settings.value.openLinks && (hub.visible || android.provider.Settings.canDrawOverlays(context))) {
            if (runCatching { context.startActivity(intent) }.isSuccess) return true
        }
        val open = PendingIntent.getActivity(context, numbers.incrementAndGet(), intent, PendingIntent.FLAG_IMMUTABLE)
        Notes.show(context, "link", Notes.builder(context, Notes.RECEIVED)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(open)
            .setAutoCancel(true)
            .addAction(0, context.getString(R.string.open), open)
            .build())
        return false
    }

    /** A link opens on the PC, any other text goes to its clipboard. */
    fun sendText(pc: PcLink, text: String) {
        val link = Regex("https?://\\S+").find(text)?.value
        // "Look at this: https://…" is what many apps share when the user shares a link
        val isLink = link != null && text.length < link.length + 300
        val type = if (isLink) "link" else "text"
        val body = if (isLink) JSONObject().put("url", link) else JSONObject().put("text", text.take(1_000_000))
        toast(when {
            pc.connected -> {
                pc.send(type, body)
                context.getString(if (isLink) R.string.link_opened else R.string.text_sent, pc.pc.name)
            }
            hub.outbox.keep(pc, type, body, if (isLink) link else text) -> context.getString(R.string.waiting_begun, pc.pc.name)
            else -> context.getString(R.string.not_connected)
        })
    }

    // --- sending --------------------------------------------------------------------------------------------

    class Source(val name: String, val size: Long, val time: Long, val file: AssetFileDescriptor) : Closeable {
        override fun close() = runCatching { file.close() }.let { }

        /** From its beginning, also for the second time. */
        fun open(): FileInputStream {
            val own = file.parcelFileDescriptor.dup()
            try {
                Os.lseek(own.fileDescriptor, file.startOffset, OsConstants.SEEK_SET)
            } catch (e: ErrnoException) {
                // a pipe only goes forward, and what comes out of it has its own beginning
                if (e.errno != OsConstants.ESPIPE) throw IOException(e).also { own.close() }
            }
            return ParcelFileDescriptor.AutoCloseInputStream(own)
        }
    }

    /** Opens the files at once: the permission to read them ends with the screen that shared them. Blocks. */
    fun openSources(uris: List<Uri>): List<Source> = uris.mapNotNull { uri ->
        // a path, or a file of this app, would be read with the rights of this app and not with those of the one that shares
        if (uri.scheme != "content" || uri.authority.orEmpty().substringAfterLast('@').startsWith(context.packageName)) return@mapNotNull null
        runCatching {
            var name = uri.lastPathSegment?.substringAfterLast('/') ?: "file"
            var time = 0L
            context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                if (!cursor.moveToFirst()) return@use
                cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME).takeIf { it >= 0 }?.let { cursor.getString(it) }?.let { name = it }
                cursor.getColumnIndex(MediaStore.MediaColumns.DATE_MODIFIED).takeIf { it >= 0 }?.let { time = cursor.getLong(it) * 1000 }
                if (time == 0L) cursor.getColumnIndex("last_modified").takeIf { it >= 0 }?.let { time = cursor.getLong(it) }
            }
            val picked = picked(uri)
            if (picked != null) {
                name = picked.name
                time = picked.time
            }
            if (!name.contains('.')) {
                context.contentResolver.getType(uri)?.let(MimeTypeMap.getSingleton()::getExtensionFromMimeType)?.let { name += ".$it" }
            }
            var file = context.contentResolver.openAssetFileDescriptor(uri, "r") ?: return@runCatching null
            // it was opened as it came, so the one who shares it may see it, and the original has not lost the place where it was taken
            if (picked != null) runCatching { context.contentResolver.openAssetFileDescriptor(picked.item, "r") }.getOrNull()?.let { original ->
                file.close()
                file = original
            }
            if (file.length >= 0) return@runCatching Source(name, file.length, time, file)
            // the app does not say how long the file is: copy it first
            val copy = File.createTempFile("share", null, context.cacheDir)
            file.use { from -> from.createInputStream().use { input -> copy.outputStream().use(input::copyTo) } }
            val opened = ParcelFileDescriptor.open(copy, ParcelFileDescriptor.MODE_READ_ONLY)
            copy.delete()
            Source(name, opened.statSize, time, AssetFileDescriptor(opened, 0, opened.statSize))
        }.getOrNull()
    }

    private class Picked(val item: Uri, val name: String, val time: Long)

    /**
     * What a picture from the picker of Android really is. The picker only gives it a number, such as "22.jpg", and takes the place out of it.
     * Whoever may see the pictures anyway can look it up. Null for everything else.
     */
    private fun picked(uri: Uri): Picked? {
        val path = uri.pathSegments
        if (uri.authority != MediaStore.AUTHORITY || path.size < 4 || !path[0].startsWith("picker") || path[path.size - 3] != "com.android.providers.media.photopicker") return null
        val item = ContentUris.withAppendedId(MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL), path.last().toLongOrNull() ?: return null)
        val columns = arrayOf(MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.DATE_MODIFIED)
        return runCatching {
            context.contentResolver.query(item, columns, null, null, null)?.use { if (it.moveToFirst()) it.getString(0)?.let { name -> Picked(item, name, it.getLong(1) * 1000) } else null }
        }.getOrNull()
    }

    /** Everything in a folder the user has chosen, with the names of the folders. Blocks. */
    fun openFolder(tree: Uri): List<Source> {
        val found = ArrayList<Source>()
        val resolver = context.contentResolver
        val columns = arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE, Document.COLUMN_LAST_MODIFIED)
        fun name(id: String) = resolver.query(DocumentsContract.buildDocumentUriUsingTree(tree, id), columns, null, null, null)?.use { if (it.moveToFirst()) it.getString(1) else null }
        val top = DocumentsContract.getTreeDocumentId(tree)
        val open = ArrayDeque(listOf(top to ((name(top) ?: "Folder").replace('/', ' ') + "/")))
        while (open.isNotEmpty() && found.size < MOST_FILES) runCatching {
            val (folder, path) = open.removeLast()
            resolver.query(DocumentsContract.buildChildDocumentsUriUsingTree(tree, folder), columns, null, null, null)?.use { cursor ->
                while (cursor.moveToNext() && found.size < MOST_FILES) {
                    val id = cursor.getString(0)
                    val child = path + (cursor.getString(1) ?: continue).replace('/', ' ')
                    if (cursor.getString(2) == Document.MIME_TYPE_DIR) open.addLast(id to "$child/")
                    else runCatching {
                        val file = resolver.openAssetFileDescriptor(DocumentsContract.buildDocumentUriUsingTree(tree, id), "r") ?: return@runCatching
                        if (file.length >= 0) found += Source(child, file.length, cursor.getLong(3), file) else file.close()
                    }
                }
            }
        }
        return found
    }

    /** What this app has made itself: a photo or a scan. Blocks. */
    fun sendOwn(pc: PcLink, files: List<File>) = send(pc, files.filter { it.length() > 0 }.map { source(it) }, asked = asked.also { asked = null } == pc.id)

    /** The file may be deleted right after this. */
    fun sendFile(pc: PcLink, file: File) = send(pc, listOf(source(file)))

    private fun source(file: File, name: String = file.name) =
        Source(name, file.length(), file.lastModified(), AssetFileDescriptor(ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY), 0, file.length()))

    /** The PC that waits for a photo or a scan. */
    @Volatile private var asked: String? = null

    /** Somebody at the PC wants to have something in front of the camera. */
    private fun ask(pc: PcLink, what: String) {
        val screen = if (what == "scan") Screen.SCAN else Screen.PHOTO
        val how = if (!hub.settings.value.casts) "off" else {
            asked = pc.id
            val intent = Intent(context, MainActivity::class.java).putExtra("pc", pc.id).putExtra("screen", screen.name)
            lightUp(context)
            if (open(pc, intent, context.getString(if (what == "scan") R.string.scan_asked else R.string.photo_asked, pc.pc.name), context.getString(R.string.asked_more))) "open" else "waiting"
        }
        pc.send("picture-asked", JSONObject().put("how", how))
    }

    /** What several files are called together: like the folder they are all in, if there is one. */
    private fun titleOf(names: List<String>): String =
        if (names.size == 1) names[0].substringAfterLast('/')
        else names.map { it.substringBefore('/', "") }.distinct().singleOrNull()?.ifEmpty { null } ?: context.resources.getQuantityString(R.plurals.files, names.size, names.size)

    /** Sends files, or keeps them until the PC is back. Blocks while they are copied for that. */
    fun send(pc: PcLink, sources: List<Source>, asked: Boolean = false) {
        if (sources.isEmpty()) return toast(context.getString(R.string.files_unreadable))
        val title = titleOf(sources.map { it.name })
        val patient = hub.outbox.patient
        if (!pc.connected) {
            val kept = hub.outbox.keep(pc, title, sources)
            return toast(if (kept) context.getString(R.string.waiting_begun, pc.pc.name) else context.getString(if (patient) R.string.phone_full else R.string.not_connected))
        }
        val transfer = begin(Transfer(number(), title, false, sources.sumOf { it.size }), pc.pc.name)
        thread(name = "send") {
            val end = run(transfer, patient) { write(pc, transfer, sources, asked, again = false) }
            if (end == End.LOST && patient) hub.outbox.keep(pc, title, sources, tries = 1)
            sources.forEach(Source::close)
        }
    }

    /** What has waited for the PC. Blocks until it is over. */
    fun sendWaiting(pc: PcLink, item: Waiting, files: List<Pair<String, File>>): End {
        val sources = runCatching { files.map { (name, file) -> source(file, name) } }.getOrElse { return End.REFUSED }
        val transfer = begin(Transfer(number(), item.title, false, sources.sumOf { it.size }), pc.pc.name)
        val end = run(transfer, item.tries + 1 < Waiting.MOST_TRIES) { write(pc, transfer, sources, asked = false, again = item.tries > 0) }
        sources.forEach(Source::close)
        return end
    }

    private fun write(pc: PcLink, transfer: Transfer, sources: List<Source>, asked: Boolean, again: Boolean): List<Uri> {
        val list = JSONArray()
        for (source in sources) list.put(JSONObject().put("name", source.name).put("size", source.size).put("time", source.time))
        pc.openStream(JSONObject().put("kind", "files").put("files", list).put("asked", asked).put("again", again)).use { stream ->
            hold(transfer.id, stream)
            val buffer = ByteArray(SecureSocket.PIECE)
            for (source in sources) source.open().use { input ->
                var left = source.size
                while (left > 0) {
                    val n = fill(input, buffer, left)
                    if (n <= 0) throw Refused(context.getString(R.string.files_unreadable))
                    try {
                        stream.write(buffer, n)
                    } catch (e: IOException) {
                        // a PC that does not want any more says why before it hangs up
                        val reason = runCatching { stream.readMessage().text("error") }.getOrDefault("")
                        throw if (reason.isEmpty()) e else Refused(reason)
                    }
                    left -= n
                    advance(transfer.id, n)
                }
            }
            val answer = stream.readMessage()
            if (!answer.body.optBoolean("ok")) throw Refused(answer.text("error"))
        }
        return emptyList()
    }

    private fun fill(input: InputStream, buffer: ByteArray, left: Long): Int {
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
        val title = titleOf(files.map { it.getString("name") })
        val total = files.sumOf { it.getLong("size") }
        val again = request.body.optBoolean("again")
        // the first try is no longer worth a word
        if (again) transfers.value.filter { it.incoming && it.state == Transfer.State.FAILED && it.title == title && it.total == total && it.pc == pc.pc.name }.forEach { old ->
            transfers.update { list -> list.filter { it.id != old.id } }
            Notes.cancel(context, "transfer-${old.id}")
        }
        val transfer = begin(Transfer(number(), title, true, total), pc.pc.name)
        run(transfer, patient = false) {
            hold(transfer.id, stream)
            val saved = runCatching { files.map { save(it, stream, transfer.id, again) } }.onFailure {
                runCatching { stream.writeMessage(Message(JSONObject().put("ok", false).put("error", reason(it, true)))) }
            }.getOrThrow()
            stream.writeMessage(Message(JSONObject().put("ok", true)))
            saved
        }
        return true
    }

    /** Moves received files to the [place] the user has chosen: the new file itself, or a folder for all of them. */
    fun move(id: Int, files: List<Uri>, place: Uri, folder: Boolean) = thread(name = "move") {
        val resolver = context.contentResolver
        val folders = HashMap<String, Uri>()
        if (folder) folders[""] = DocumentsContract.buildDocumentUriUsingTree(place, DocumentsContract.getTreeDocumentId(place))
        fun create(parent: Uri, type: String, name: String) =
            DocumentsContract.createDocument(resolver, parent, type, name) ?: throw IOException(context.getString(R.string.files_not_saved))
        fun folderFor(path: String): Uri = folders[path]
            ?: create(folderFor(path.substringBeforeLast('/', "")), DocumentsContract.Document.MIME_TYPE_DIR, path.substringAfterLast('/')).also { folders[path] = it }

        val moved = files.map { from ->
            runCatching {
                val to = if (!folder) place else {
                    val (name, below) = resolver.query(from, arrayOf(MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.RELATIVE_PATH), null, null, null)!!.use {
                        it.moveToFirst()
                        it.getString(0) to it.getString(1).removePrefix(Environment.DIRECTORY_DOWNLOADS).trim('/')
                    }
                    create(folderFor(below), mimeOf(name), name)
                }
                resolver.openInputStream(from)!!.use { input -> resolver.openOutputStream(to, "wt")!!.use { input.copyTo(it, 256 * 1024) } }
                runCatching { resolver.delete(from, null, null) }
                to
            }.getOrNull()
        }
        if (folder) runCatching { resolver.releasePersistableUriPermission(place, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION) }
        change(id) { transfer -> transfer.copy(saved = files.mapIndexed { i, old -> moved[i] ?: old }, moved = moved.any { it != null }) }
        keep()
        if (moved.all { it != null }) Notes.cancel(context, "transfer-$id")
        toast(context.getString(if (moved.all { it != null }) R.string.files_saved else R.string.files_not_saved))
    }

    /** [again]: the connection was lost the first time, and what has arrived by then does not need to be there twice. */
    private fun save(file: JSONObject, stream: SecureSocket, transfer: Int, again: Boolean): Uri {
        val path = file.getString("name").split('/').filter { it.isNotEmpty() && it != "." && it != ".." }
        val name = path.lastOrNull() ?: "file"
        val folder = (listOf(Environment.DIRECTORY_DOWNLOADS) + path.dropLast(1)).joinToString("/")
        val resolver = context.contentResolver
        forgetDeleted(folder, name)
        val known = if (again) known(folder, name).firstOrNull() else null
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
                    val piece = stream.readNext()
                    if (piece.isEmpty() || piece.size > left) throw IOException("Strange piece")
                    try {
                        output.write(piece)
                    } catch (_: IOException) {
                        throw Refused(context.getString(R.string.phone_full))
                    }
                    left -= piece.size
                    advance(transfer, piece.size)
                }
            }
            if (known != null && same(known, uri)) {
                resolver.delete(uri, null, null)
                return known
            }
            resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
            file.optLong("time").takeIf { it > 0 }?.let { date(uri, it) }
            return uri
        } catch (e: Throwable) {
            runCatching { resolver.delete(uri, null, null) }
            throw e
        }
    }

    /** A file keeps the date it had on the PC. Android does not take it from an app, only from the file itself. */
    private fun date(uri: Uri, time: Long) {
        runCatching {
            @Suppress("DEPRECATION")
            val path = context.contentResolver.query(uri, arrayOf(MediaStore.MediaColumns.DATA), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null } ?: return
            if (File(path).setLastModified(time)) MediaScannerConnection.scanFile(context, arrayOf(path), null, null)
        }
    }

    /** The files that are called like this, and that this app has saved. */
    private fun known(folder: String, name: String): List<Uri> {
        val downloads = MediaStore.Downloads.EXTERNAL_CONTENT_URI
        val columns = "${MediaStore.MediaColumns.RELATIVE_PATH}=? AND ${MediaStore.MediaColumns.DISPLAY_NAME}=?"
        return runCatching {
            context.contentResolver.query(downloads, arrayOf(MediaStore.MediaColumns._ID), columns, arrayOf("$folder/", name), null)!!.use { rows ->
                generateSequence { if (rows.moveToNext()) ContentUris.withAppendedId(downloads, rows.getLong(0)) else null }.toList()
            }
        }.getOrDefault(emptyList())
    }

    /** The same file, to the last byte? */
    private fun same(one: Uri, other: Uri): Boolean = runCatching {
        val resolver = context.contentResolver
        resolver.openInputStream(one)!!.use { a ->
            resolver.openInputStream(other)!!.use { b ->
                val first = ByteArray(256 * 1024)
                val second = ByteArray(256 * 1024)
                var same: Boolean
                do {
                    val n = fill(a, first, Long.MAX_VALUE)
                    same = n == fill(b, second, Long.MAX_VALUE) && first.contentEquals(second)
                } while (same && n == first.size)
                same
            }
        }
    }.getOrDefault(false)

    /** Some tools delete files without telling Android. Its list then blocks the name for the next file that is called the same. */
    private fun forgetDeleted(folder: String, name: String) {
        val resolver = context.contentResolver
        runCatching {
            for (uri in known(folder, name)) {
                val gone = runCatching { resolver.openFileDescriptor(uri, "r")?.close() }.exceptionOrNull() is FileNotFoundException
                if (gone) resolver.delete(uri, null, null)
            }
        }
    }

    private fun mimeOf(name: String) =
        MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substringAfterLast('.', "").lowercase()) ?: "application/octet-stream"

    // --- what is going on -----------------------------------------------------------------------------------

    private fun load(): List<Transfer> = runCatching {
        val all = JSONArray(file.readFully().toString(Charsets.UTF_8))
        (0 until all.length()).mapNotNull { Transfer.of(all.getJSONObject(it), context.getString(R.string.connection_lost)) }.distinctBy { it.id }
    }.getOrDefault(emptyList())

    /** After each change that matters, not for every piece. */
    private fun keep() {
        hub.scope.launch(Dispatchers.IO) {
            synchronized(file) {
                val text = JSONArray(transfers.value.map(Transfer::toJson)).toString().toByteArray()
                val out = runCatching { file.startWrite() }.getOrNull() ?: return@launch
                runCatching { out.write(text) }.onSuccess { file.finishWrite(out) }.onFailure { file.failWrite(out) }
            }
        }
    }

    /** A number that none of the earlier ones has. */
    private fun number(): Int {
        while (true) numbers.incrementAndGet().let { id -> if (transfers.value.none { it.id == id }) return id }
    }

    private fun begin(plain: Transfer, pcName: String): Transfer {
        val transfer = plain.copy(pc = pcName, time = System.currentTimeMillis())
        transfers.update { list -> listOf(transfer) + list.take(Transfer.MOST - 1) }
        keep()
        names[transfer.id] = pcName
        shown[transfer.id] = 0L
        notify(transfer)
        return transfer
    }

    private val names = java.util.concurrent.ConcurrentHashMap<Int, String>()
    private val shown = java.util.concurrent.ConcurrentHashMap<Int, Long>()
    /** When the last piece went over the network. */
    private val moved = java.util.concurrent.ConcurrentHashMap<Int, Long>()

    /** [LOST] is worth another try. */
    enum class End { DONE, CANCELLED, REFUSED, LOST }

    /** Does the work and notes how it ended. [work] returns what can be opened afterwards. If it is [patient], nothing is said about a lost connection, because it goes on later. */
    private fun run(transfer: Transfer, patient: Boolean, work: () -> List<Uri>): End {
        var end = End.DONE
        @Suppress("WakelockTimeout")
        wakeLock.acquire()
        moved[transfer.id] = SystemClock.elapsedRealtime()
        // writing to a PC that has gone away without a word would wait for a quarter of an hour, and keep the phone awake
        val watch = hub.scope.launch {
            while (SystemClock.elapsedRealtime() - (moved[transfer.id] ?: return@launch) < 60_000) delay(5_000)
            synchronized(streams) { streams[transfer.id] }?.close()
        }
        try {
            val saved = work()
            change(transfer.id) {
                // cancelled in the very last moment
                if (it.state == Transfer.State.CANCELLED) it.copy(saved = saved)
                else it.copy(state = Transfer.State.DONE, done = it.total, saved = saved, mime = if (saved.size == 1) mimeOf(transfer.title) else null)
            }
        } catch (e: Exception) {
            change(transfer.id) {
                if (it.state == Transfer.State.CANCELLED) it.also { end = End.CANCELLED }
                else it.copy(state = Transfer.State.FAILED, error = reason(e, it.incoming)).also { end = if (e is Refused || e !is IOException) End.REFUSED else End.LOST }
            }
            if (patient && end == End.LOST) {
                transfers.update { list -> list.filter { it.id != transfer.id } }
                Notes.cancel(context, "transfer-${transfer.id}")
            }
        } finally {
            watch.cancel()
            moved.remove(transfer.id)
            wakeLock.release()
            synchronized(streams) { streams.remove(transfer.id) }
            keep()
            transfers.value.find { it.id == transfer.id }?.let {
                notify(it)
                install(it)
            }
            shown.remove(transfer.id)
        }
        return end
    }

    /** An app that came from the PC: Android asks whether it may be installed. If it may not be asked now, the notification does. */
    private fun install(transfer: Transfer) {
        if (!transfer.incoming || transfer.state != Transfer.State.DONE || transfer.mime != "application/vnd.android.package-archive" || transfer.uri == null) return
        if (hub.settings.value.apps && (hub.visible || android.provider.Settings.canDrawOverlays(context))) runCatching { context.startActivity(openIntent(transfer)) }
    }

    /** Our own sentences are kept, everything else becomes one that says what it means for the user. */
    private fun reason(e: Throwable, incoming: Boolean): String {
        val known = listOf(R.string.files_unreadable, R.string.files_not_saved).map(context::getString)
        return when {
            e.message in known || e is Refused -> e.message.orEmpty()
            e !is IOException && incoming -> context.getString(R.string.files_not_saved)
            else -> context.getString(R.string.connection_lost)
        }
    }

    /** Carries a sentence that the user can read, from this phone or from the PC. */
    private class Refused(reason: String) : IOException(reason)

    /** From now on, the transfer can be cancelled. Perhaps it already was while the connection was being made. */
    private fun hold(id: Int, stream: Closeable) {
        synchronized(streams) { streams[id] = stream }
        moved[id] = SystemClock.elapsedRealtime()
        if (transfers.value.find { it.id == id }?.state == Transfer.State.CANCELLED) throw IOException("Cancelled")
    }

    private inline fun change(id: Int, crossinline change: (Transfer) -> Transfer) =
        transfers.update { list -> list.map { if (it.id == id) change(it) else it } }

    private fun advance(id: Int, bytes: Int) {
        change(id) { it.copy(done = it.done + bytes) }
        moved[id] = SystemClock.elapsedRealtime()
        val now = System.currentTimeMillis()
        if (now - (shown[id] ?: return) < 500) return
        shown[id] = now
        transfers.value.find { it.id == id }?.let(::notify)
    }

    fun cancel(id: Int) {
        change(id) { if (it.state == Transfer.State.RUNNING) it.copy(state = Transfer.State.CANCELLED) else it }
        synchronized(streams) { streams[id] }?.close()
    }

    fun clear() {
        transfers.update { list -> list.filter { it.state == Transfer.State.RUNNING } }
        keep()
    }

    /** From the list, where old ones may have been deleted in the meantime. */
    fun openReceived(transfer: Transfer) {
        val there = transfer.uri?.let { uri -> runCatching { context.contentResolver.openAssetFileDescriptor(uri, "r")!!.close() }.isSuccess } ?: true
        if (!there) return toast(context.getString(R.string.transfer_gone))
        runCatching { context.startActivity(openIntent(transfer)) }.onFailure { toast(context.getString(R.string.no_app)) }
    }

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
                val uri = transfer.uri
                if (uri != null) note.addAction(0, context.getString(R.string.open), open)
                if (transfer.movable) note.addAction(0, context.getString(R.string.save_to), PendingIntent.getActivity(context, transfer.id, SaveActivity.intent(context, transfer), PendingIntent.FLAG_IMMUTABLE))
                if (uri != null) {
                    val share = Intent.createChooser(Intent(Intent.ACTION_SEND).setType(transfer.mime).putExtra(Intent.EXTRA_STREAM, uri)
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), null)
                    note.addAction(0, context.getString(R.string.share), PendingIntent.getActivity(context, -transfer.id, share, PendingIntent.FLAG_IMMUTABLE))
                    if (transfer.mime?.startsWith("image/") == true) picture(uri)?.let {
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
