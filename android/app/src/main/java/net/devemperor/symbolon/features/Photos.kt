package net.devemperor.symbolon.features

import android.content.ContentUris
import android.content.ContentValues
import android.database.ContentObserver
import android.graphics.ImageDecoder
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.provider.MediaStore.Files.FileColumns
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.Executors
import kotlin.math.max
import kotlin.math.roundToInt
import net.devemperor.symbolon.Feature
import net.devemperor.symbolon.Hub
import net.devemperor.symbolon.Permission
import org.json.JSONArray
import org.json.JSONObject

/** One photo or video, as the media library of Android knows it. */
class Photo(val id: Long, val path: String, val time: Long, val size: Long, val video: Boolean, val length: Long, val width: Int, val height: Int, val album: String, val albumName: String) {
    fun describe() = JSONObject().put("path", path).put("name", path.substringAfterLast('/')).put("time", time).put("size", size).put("video", video)
        .put("length", length).put("width", width).put("height", height)
}

/** The photos and videos of the phone, for the page of the PC that shows them and for its backup. */
class Photos(hub: Hub) : Feature(hub) {
    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()
    private val files: Uri = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL)
    private var watching = false

    /** Everything there is, the latest first, until something changes. */
    private var library: List<Photo>? = null
    private var newest = 0L

    private val changed = Runnable {
        worker.execute { runCatching(::tell) }
    }
    private val observer = object : ContentObserver(main) {
        override fun onChange(selfChange: Boolean) {
            synchronized(this@Photos) { library = null }
            // a new picture is announced several times until it is complete
            main.removeCallbacks(changed)
            main.postDelayed(changed, 1200)
        }
    }

    private val ready get() = hub.settings.value.browsing && Permission.FILES.granted(context)

    override fun start() = watch()
    override fun appeared() = watch()

    private fun watch() {
        if (watching || !ready) return
        watching = runCatching {
            context.contentResolver.registerContentObserver(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, true, observer)
            context.contentResolver.registerContentObserver(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, true, observer)
        }.isSuccess
        worker.execute { runCatching { newest = highest() } }
    }

    override fun stop() {
        if (watching) context.contentResolver.unregisterContentObserver(observer)
        watching = false
    }

    private fun highest() = context.contentResolver.query(files, arrayOf(FileColumns._ID), null, null, "${FileColumns._ID} DESC")?.use { if (it.moveToFirst()) it.getLong(0) else 0 } ?: 0

    /** Tells the PCs that there is something else to see, and which picture is new. */
    private fun tell() {
        if (!ready || hub.links.value.none { it.connected }) return
        val before = newest
        val new = all().filter { it.id > before }
        newest = max(before, highest())
        val body = JSONObject()
        // one that was just taken, not a hundred that some app has copied
        new.singleOrNull()?.takeIf { System.currentTimeMillis() - it.time < 90_000 }?.let {
            body.put("new", it.describe().put("screenshot", it.path.contains("screenshot", ignoreCase = true)))
        }
        hub.broadcast("photos-changed", body)
    }

    private val forget = Runnable { synchronized(this) { library = null } }

    @Synchronized
    private fun all(): List<Photo> {
        // there may be tens of thousands, which nobody needs any more once the page is closed
        main.removeCallbacks(forget)
        main.postDelayed(forget, 120_000)
        return library ?: load().also { library = it }
    }

    private fun load(): List<Photo> {
        val columns = arrayOf(
            FileColumns._ID, FileColumns.DATA, "datetaken", FileColumns.DATE_MODIFIED, FileColumns.SIZE, FileColumns.MEDIA_TYPE, "duration",
            FileColumns.WIDTH, FileColumns.HEIGHT, "bucket_id", "bucket_display_name", "orientation",
        )
        val kinds = "media_type IN (${FileColumns.MEDIA_TYPE_IMAGE}, ${FileColumns.MEDIA_TYPE_VIDEO})"
        val list = ArrayList<Photo>()
        context.contentResolver.query(files, columns, kinds, null, null)?.use { row ->
            while (row.moveToNext()) {
                val path = row.getString(1) ?: continue
                val time = row.getLong(2).takeIf { it > 0 } ?: (row.getLong(3) * 1000)
                // most phones store a picture that was taken upright lying on its side
                val turned = row.getInt(11) % 180 != 0
                list += Photo(row.getLong(0), path, time, row.getLong(4), row.getInt(5) == FileColumns.MEDIA_TYPE_VIDEO, row.getLong(6),
                    row.getInt(if (turned) 8 else 7), row.getInt(if (turned) 7 else 8), row.getString(9).orEmpty(), row.getString(10).orEmpty())
            }
        }
        list.sortByDescending { it.time }
        return list
    }

    /** The folders with pictures; the one with the latest comes first. */
    fun albums(): JSONArray {
        val list = JSONArray()
        for ((id, photos) in all().groupBy { it.album }) {
            val cover = photos.firstOrNull { File(it.path).exists() } ?: continue
            list.put(JSONObject().put("id", id).put("name", cover.albumName.ifEmpty { "Phone storage" }).put("count", photos.size).put("cover", cover.path))
        }
        return list
    }

    /** [count] of them, beginning with the one at [from]. An empty album stands for all. */
    fun page(album: String, from: Int, count: Int): JSONObject {
        val photos = all().let { all -> if (album.isEmpty()) all else all.filter { it.album == album } }
        val list = JSONArray()
        for (photo in photos.drop(from).take(count.coerceIn(1, 1000))) if (File(photo.path).exists()) list.put(photo.describe())
        return JSONObject().put("entries", list).put("next", from + count).put("more", from + count < photos.size).put("count", photos.size)
    }

    /** Into the trash of the phone, where they stay for 30 days. Before Android 11 there is none. */
    fun trash(paths: List<String>): String? {
        val photos = synchronized(this) { all() }.associateBy { it.path }
        var problem: String? = null
        for (path in paths) {
            val photo = photos[path]
            val done = runCatching {
                if (photo == null) return@runCatching false
                val collection = if (photo.video) MediaStore.Video.Media.EXTERNAL_CONTENT_URI else MediaStore.Images.Media.EXTERNAL_CONTENT_URI
                val item = ContentUris.withAppendedId(collection, photo.id)
                if (Build.VERSION.SDK_INT >= 30) context.contentResolver.update(item, ContentValues().apply { put(MediaStore.MediaColumns.IS_TRASHED, 1) }, null, null) > 0
                else File(path).delete().also { if (it) context.contentResolver.delete(item, null, null) }
            }.getOrDefault(false)
            if (!done) problem = "Not everything could be deleted"
        }
        synchronized(this) { library = null }
        return problem
    }

    companion object {
        /** The picture itself, upright and with sides of at most [size]. Also reads what a PC may not know, such as HEIC. */
        fun large(file: File, size: Int): ByteArray {
            val bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(file)) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val scale = size.toDouble() / max(info.size.width, info.size.height)
                if (scale < 1) decoder.setTargetSize(max(1, (info.size.width * scale).roundToInt()), max(1, (info.size.height * scale).roundToInt()))
            }
            val clear = bitmap.hasAlpha()
            return ByteArrayOutputStream().also { bitmap.compress(if (clear) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG, 90, it) }.toByteArray()
        }
    }
}
