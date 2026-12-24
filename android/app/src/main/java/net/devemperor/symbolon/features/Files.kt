package net.devemperor.symbolon.features

import android.content.ContentUris
import android.content.ContentValues
import android.graphics.Bitmap
import android.media.MediaScannerConnection
import android.media.ThumbnailUtils
import android.os.Build
import android.os.Environment
import android.os.storage.StorageManager
import android.provider.MediaStore
import android.util.Size
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.security.MessageDigest
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.min
import kotlinx.coroutines.flow.MutableStateFlow
import net.devemperor.symbolon.Feature
import net.devemperor.symbolon.Hub
import net.devemperor.symbolon.PcLink
import net.devemperor.symbolon.Permission
import net.devemperor.symbolon.net.Message
import net.devemperor.symbolon.net.SecureSocket
import org.json.JSONArray
import org.json.JSONObject

/** A file or folder, here or on the PC. */
data class FileEntry(val name: String, val path: String, val folder: Boolean, val size: Long, val time: Long)

/**
 * Lets the PC look at the files of the phone. The PC opens a connection for it and asks one question after the other;
 * docs/PROTOCOL.md describes them.
 */
class Files(hub: Hub) : Feature(hub) {
    override fun serveStream(pc: PcLink, request: Message, stream: SecureSocket): Boolean {
        if (request.text("kind") != "browse") return false
        if (!allowed) {
            stream.writeMessage(Message(JSONObject().put("ok", false).put("error", "The phone does not allow this")))
            return true
        }
        stream.writeMessage(Message(JSONObject().put("ok", true)))
        try {
            while (true) {
                val question = stream.readMessage().body
                // the switch may have been moved while the PC still had the folder open
                if (!allowed) break
                answer(question, stream)
            }
        } catch (_: IOException) {
            // the PC is done
        }
        return true
    }

    private val allowed get() = hub.settings.value.browsing && Permission.FILES.granted(context)

    private fun answer(question: JSONObject, stream: SecureSocket) {
        fun fine(body: JSONObject = JSONObject(), blob: ByteArray = ByteArray(0)) = stream.writeMessage(Message(body.put("ok", true), blob))
        fun wrong(reason: String) = stream.writeMessage(Message(JSONObject().put("ok", false).put("error", reason)))
        val path = question.optString("path")
        if (question.optString("op") !in setOf("roots", "recent", "albums", "photos", "trash") && !allowed(path)) return wrong("Not found")
        val file = File(path)
        when (question.optString("op")) {
            "roots" -> fine(JSONObject().put("entries", roots()))
            "recent" -> fine(hub.photos.page("", 0, question.optInt("count", 200)))
            "albums" -> fine(JSONObject().put("entries", hub.photos.albums()))
            "photos" -> fine(hub.photos.page(question.optString("album"), question.optInt("from"), question.optInt("count", 200)))
            "trash" -> {
                val paths = question.getJSONArray("paths")
                hub.photos.trash((0 until paths.length()).map(paths::getString))?.let { wrong(it) } ?: fine()
            }
            "list" -> {
                val all = file.listFiles() ?: return wrong(if (file.isDirectory) "This folder cannot be read" else "Not found")
                val list = JSONArray()
                for (child in all) if (question.optBoolean("hidden") || !child.name.startsWith('.')) list.put(describe(child))
                fine(JSONObject().put("entries", list))
            }
            "stat" -> if (file.exists()) fine(JSONObject().put("entry", describe(file))) else wrong("Not found")
            "read" -> read(file, question.optLong("offset"), question.optLong("length", Long.MAX_VALUE), stream) { wrong(it) }
            "write" -> {
                val was = question.optJSONObject("was")
                var changed = false
                write(file, question.getLong("size"), question.optLong("time"), stream, { was == null || same(file, was).also { changed = !it } }) { error ->
                    if (error == null) fine(JSONObject().put("time", file.lastModified()))
                    else stream.writeMessage(Message(JSONObject().put("ok", false).put("error", error).put("changed", changed)))
                }
            }
            "mkdir" -> if (file.isDirectory || (if (question.optBoolean("parents")) file.mkdirs() else file.mkdir())) fine() else wrong("The folder could not be created")
            "tree" -> tree(file, question, stream)
            "sum" -> runCatching {
                val sum = MessageDigest.getInstance("SHA-256")
                file.inputStream().use { input -> val buffer = ByteArray(1 shl 18); while (true) { val n = input.read(buffer); if (n < 0) break; sum.update(buffer, 0, n) } }
                sum.digest().joinToString("") { "%02x".format(it) }
            }.fold({ fine(JSONObject().put("sum", it)) }, { wrong("This file cannot be read") })
            "discard" -> when {
                !file.exists() -> fine()
                !same(file, question) -> stream.writeMessage(Message(JSONObject().put("ok", false).put("error", "The file has changed").put("changed", true)))
                !discard(file) -> wrong("The trash of the phone does not take it")
                else -> {
                    // folders that are empty now, but never the one everything is in
                    val top = File(question.optString("below"))
                    var folder = file.parentFile
                    while (question.has("below") && folder != null && folder != top && folder.startsWith(top) && folder.list()?.isEmpty() == true && folder.delete()) folder = folder.parentFile
                    fine()
                }
            }
            "delete" -> {
                val gone = file.walkTopDown().filter { it.isFile }.map { it.path }.take(2000).toList()
                if (file.deleteRecursively()) fine() else wrong("Not everything could be deleted")
                scan(gone)
            }
            "move", "copy" -> {
                val to = File(question.optString("to"))
                val move = question.optString("op") == "move"
                when {
                    !allowed(to.path) || !file.exists() -> wrong("Not found")
                    to.exists() -> wrong("There is already something with this name")
                    to.startsWith(file) -> wrong("A folder cannot be put into itself")
                    move && file.renameTo(to) || runCatching { file.copyRecursively(to) }.getOrDefault(false) && (!move || file.deleteRecursively()) -> {
                        fine()
                        scan(listOf(file.path) + to.walkTopDown().filter { it.isFile }.map { it.path }.take(2000))
                    }
                    else -> wrong(if (move) "It could not be moved" else "It could not be copied")
                }
            }
            "thumb" -> thumbnail(file, question.optInt("size", 256))?.let { fine(blob = it) } ?: wrong("No picture")
            else -> wrong("Unknown question")
        }
    }

    /** Nothing has happened to it since the PC looked. A size of -1 means that there was nothing. */
    private fun same(file: File, was: JSONObject): Boolean =
        if (was.getLong("size") < 0) !file.exists() else file.isFile && file.length() == was.getLong("size") && file.lastModified() == was.optLong("time")

    /** The last folder that was looked through, which is asked for piece by piece. */
    private class Tree(val path: String, val hidden: Boolean) {
        val files = ArrayList<JSONObject>()
        val blind = JSONArray()
    }

    private val trees = java.util.WeakHashMap<SecureSocket, Tree>()

    /** Every file below a folder, with its path from there. Folders that cannot be read are named, so that nobody takes them for empty ones. */
    private fun tree(top: File, question: JSONObject, stream: SecureSocket) {
        val from = question.optInt("from")
        val hidden = question.optBoolean("hidden")
        if (!top.isDirectory) return stream.writeMessage(Message(JSONObject().put("ok", false).put("missing", true).put("error", "Not found")))
        val tree = synchronized(trees) { trees[stream]?.takeIf { from > 0 && it.path == top.path && it.hidden == hidden } } ?: Tree(top.path, hidden).also { tree ->
            val open = ArrayDeque(listOf(top to ""))
            while (open.isNotEmpty()) {
                val (folder, name) = open.removeLast()
                val children = folder.listFiles()
                if (children == null) {
                    if (name.isEmpty()) return stream.writeMessage(Message(JSONObject().put("ok", false).put("error", "This folder cannot be read")))
                    tree.blind.put(name.dropLast(1))
                    continue
                }
                for (child in children) {
                    if (child.name.startsWith('.') && (!hidden || child.name.startsWith(".thumbnails") || child.name.startsWith(".trashed-"))) continue
                    if (child.isDirectory) open.addLast(child to "$name${child.name}/")
                    else tree.files += JSONObject().put("name", name + child.name).put("size", child.length()).put("time", child.lastModified())
                }
            }
            synchronized(trees) { trees[stream] = tree }
        }
        val end = min(tree.files.size, from + question.optInt("count", 4000).coerceIn(1, 10_000))
        val more = end < tree.files.size
        stream.writeMessage(Message(JSONObject().put("ok", true).put("entries", JSONArray(tree.files.subList(min(from, end), end))).put("blind", tree.blind).put("next", end).put("more", more)))
        if (!more) synchronized(trees) { trees.remove(stream) }
    }

    /** Into the trash of Android, which also takes what is no picture. */
    private fun discard(file: File): Boolean {
        if (Build.VERSION.SDK_INT < 30) return false
        val files = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL)
        fun find() = context.contentResolver.query(files, arrayOf("_id"), "${MediaStore.MediaColumns.DATA} = ?", arrayOf(file.path), null)?.use { if (it.moveToFirst()) it.getLong(0) else null }
        fun hide(id: Long) = runCatching {
            context.contentResolver.update(ContentUris.withAppendedId(files, id), ContentValues().apply { put(MediaStore.MediaColumns.IS_TRASHED, 1) }, null, null) > 0
        }.getOrDefault(false)
        find()?.let { if (hide(it)) return true }
        // Android has not heard of it yet
        val known = CountDownLatch(1)
        MediaScannerConnection.scanFile(context, arrayOf(file.path), null) { _, _ -> known.countDown() }
        known.await(5, TimeUnit.SECONDS)
        return find()?.let(::hide) ?: false
    }

    private fun volumes(): List<Pair<String, File>> = context.getSystemService(StorageManager::class.java).storageVolumes.mapNotNull { volume ->
        val folder = if (android.os.Build.VERSION.SDK_INT >= 30) volume.directory else Environment.getExternalStorageDirectory().takeIf { volume.isPrimary }
        folder?.let { volume.getDescription(context) to it }
    }

    /** Only what the user sees as storage, without the detour over "..". */
    private fun allowed(path: String): Boolean {
        val real = runCatching { File(path).canonicalPath }.getOrNull() ?: return false
        return volumes().any { (_, root) -> root.canonicalPath.let { real == it || real.startsWith("$it/") } }
    }

    private fun roots() = JSONArray(volumes().map { (name, folder) ->
        describe(folder).put("name", if (folder == Environment.getExternalStorageDirectory()) "Phone storage" else name)
            .put("total", folder.totalSpace).put("free", folder.usableSpace)
    })

    private fun describe(file: File) = JSONObject().put("name", file.name).put("path", file.path).put("folder", file.isDirectory)
        .put("size", if (file.isDirectory) 0 else file.length()).put("time", file.lastModified())

    private fun read(file: File, offset: Long, length: Long, stream: SecureSocket, wrong: (String) -> Unit) {
        val input = try {
            RandomAccessFile(file, "r")
        } catch (_: IOException) {
            return wrong("This file cannot be read")
        }
        input.use {
            val size = it.length()
            var left = min(length, (size - offset).coerceAtLeast(0))
            stream.writeMessage(Message(JSONObject().put("ok", true).put("size", size).put("length", left)))
            it.seek(offset)
            val buffer = ByteArray(SecureSocket.PIECE)
            while (left > 0) {
                val n = it.read(buffer, 0, min(left, buffer.size.toLong()).toInt())
                // the file has become shorter; the PC is waiting for the rest, so the connection has to end
                if (n <= 0) throw IOException("File changed")
                stream.write(buffer, n)
                left -= n
            }
        }
    }

    /** [still] is asked at the last moment whether the file may take this place. */
    private fun write(file: File, size: Long, time: Long, stream: SecureSocket, still: () -> Boolean, done: (String?) -> Unit) {
        val part = File(file.path + ".part")
        var problem: String? = null
        val output = runCatching { part.outputStream() }.onFailure {
            problem = if (file.name.any { c -> c in "\"*:<>?\\|" || c < ' ' }) "The phone does not allow this name" else "This folder cannot be written"
        }.getOrNull()
        var left = size
        try {
            // what was announced has to be taken off the line in any case
            while (left > 0) {
                val piece = stream.read()
                left -= piece.size
                if (problem == null) runCatching { output?.write(piece) }.onFailure { problem = "There is not enough space on the phone" }
            }
        } catch (e: IOException) {
            output?.close()
            part.delete()
            throw e
        }
        runCatching { output?.close() }
        if (problem == null && !still()) problem = "The file has changed"
        if (problem == null && !part.renameTo(file)) problem = "This file could not be saved"
        if (problem != null) part.delete()
        else {
            if (time > 0) file.setLastModified(time)
            scan(listOf(file.path))
        }
        done(problem)
    }

    private fun scan(paths: List<String>) {
        if (paths.isNotEmpty()) MediaScannerConnection.scanFile(context, paths.toTypedArray(), null, null)
    }

    private fun thumbnail(file: File, size: Int): ByteArray? = runCatching {
        val name = file.name.lowercase()
        // what Android has stored is too small for it
        if (size > 512 && name.endsWithAny("jpg", "jpeg", "png", "webp", "gif", "heic", "heif", "bmp", "avif")) return Photos.large(file, size.coerceAtMost(4096))
        val bounds = Size(size, size)
        val bitmap = when {
            name.endsWithAny("jpg", "jpeg", "png", "webp", "gif", "heic", "heif", "bmp", "avif") -> stored(file, bounds) ?: ThumbnailUtils.createImageThumbnail(file, bounds, null)
            name.endsWithAny("mp4", "mkv", "webm", "3gp", "mov") -> stored(file, bounds) ?: ThumbnailUtils.createVideoThumbnail(file, bounds, null)
            name.endsWithAny("mp3", "m4a", "ogg", "opus", "flac") -> ThumbnailUtils.createAudioThumbnail(file, bounds, null)
            else -> return null
        }
        ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.JPEG, 82, it) }.toByteArray()
    }.getOrNull()

    /** Android keeps small pictures of its own, which are there much faster. */
    private fun stored(file: File, size: Size): Bitmap? = runCatching {
        val files = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL)
        val id = context.contentResolver.query(files, arrayOf("_id"), "${MediaStore.MediaColumns.DATA} = ?", arrayOf(file.path), null)?.use {
            if (it.moveToFirst()) it.getLong(0) else null
        } ?: return null
        context.contentResolver.loadThumbnail(ContentUris.withAppendedId(files, id), size, null)
    }.getOrNull()

    private fun String.endsWithAny(vararg ends: String) = substringAfterLast('.', "") in ends
}

/** What the page with the files of the PC shows. Nothing above [root] can be seen. */
data class PcFolder(
    val path: String = "", val root: String = "", val entries: List<FileEntry> = emptyList(), val loading: Boolean = false, val error: String? = null,
)

/** The files of the PC, as far as it allows. Every function blocks. */
class PcFiles(private val hub: Hub) {
    val folder = MutableStateFlow(PcFolder())

    /** The connection works, but the PC does not do what it was asked. It says why. */
    private class Refused(reason: String) : IOException(reason)

    /** A connection that asks the PC questions. */
    private class Session(val stream: SecureSocket) : Closeable {
        fun ask(op: String, body: JSONObject = JSONObject()): Message {
            stream.writeMessage(Message(body.put("op", op)))
            val answer = stream.readMessage()
            if (!answer.body.optBoolean("ok")) throw Refused(answer.text("error"))
            return answer
        }

        override fun close() = stream.close()
    }

    private fun open(pc: PcLink): Session {
        val stream = pc.openStream(JSONObject().put("kind", "browse"))
        val answer = stream.readMessage()
        if (!answer.body.optBoolean("ok")) {
            stream.close()
            throw Refused(answer.text("error"))
        }
        return Session(stream)
    }

    private var session: Pair<String, Session>? = null

    /** The connection of the last question, if it is still open. */
    @Synchronized
    private fun <T> ask(pc: PcLink, work: (Session) -> T): T {
        session?.let { (id, old) ->
            if (id == pc.id) try {
                return work(old)
            } catch (e: Refused) {
                throw e
            } catch (_: IOException) {
                // it was left open for too long, a fresh one works
                old.close()
                session = null
            }
        }
        val fresh = open(pc)
        session?.second?.close()
        session = pc.id to fresh
        return work(fresh)
    }

    @Synchronized
    fun close() {
        session?.second?.close()
        session = null
    }

    /** Another folder is on its way. */
    fun begin() {
        folder.value = folder.value.copy(loading = true, error = null)
    }

    /** An empty path is where the PC wants to begin. */
    fun show(pc: PcLink, path: String) {
        begin()
        folder.value = try {
            val answer = ask(pc) { it.ask("list", JSONObject().put("path", path)) }.body
            val list = answer.getJSONArray("entries")
            val entries = (0 until list.length()).map(list::getJSONObject).map {
                FileEntry(it.getString("name"), it.getString("path"), it.optBoolean("folder"), it.optLong("size"), it.optLong("time"))
            }
            PcFolder(answer.getString("path"), answer.getString("root"), entries.sortedWith(compareBy({ !it.folder }, { it.name.lowercase() })))
        } catch (e: Exception) {
            val reason = (e as? Refused)?.message.orEmpty()
            PcFolder(path, folder.value.root, error = reason.ifEmpty { hub.app.getString(net.devemperor.symbolon.R.string.connection_lost) })
        }
    }

    /** Lets the PC send it like any other file, so that it shows up in the transfers. */
    fun fetch(pc: PcLink, entry: FileEntry) = pc.send("want-file", JSONObject().put("path", entry.path))
}
