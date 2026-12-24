package net.devemperor.symbolon.features

import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.provider.MediaStore
import android.util.Size

/** A file that came from a PC and still lies in the download folder. */
class ReceivedFile(val uri: Uri, val name: String, val mime: String, val size: Long, val time: Long) {
    val picture get() = mime.startsWith("image/") || mime.startsWith("video/")

    fun open(): Intent = Intent(Intent.ACTION_VIEW).setDataAndType(uri, mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
    fun share(): Intent = Intent.createChooser(Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), null)

    /** Blocks. */
    fun thumbnail(context: Context, size: Int): Bitmap? = if (picture) runCatching { context.contentResolver.loadThumbnail(uri, Size(size, size), null) }.getOrNull() else null

    companion object {
        /** The newest first. Android shows an app its own files without any permission. Blocks. */
        fun all(context: Context, most: Int = 200): List<ReceivedFile> = runCatching {
            val columns = arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.MIME_TYPE, MediaStore.MediaColumns.SIZE, MediaStore.MediaColumns.DATE_ADDED)
            val downloads = MediaStore.Downloads.EXTERNAL_CONTENT_URI
            context.contentResolver.query(
                downloads, columns, "${MediaStore.MediaColumns.OWNER_PACKAGE_NAME}=? AND ${MediaStore.MediaColumns.IS_PENDING}=0", arrayOf(context.packageName), "${MediaStore.MediaColumns.DATE_ADDED} DESC",
            )?.use { rows ->
                generateSequence { if (rows.moveToNext()) rows else null }.take(most).map {
                    ReceivedFile(ContentUris.withAppendedId(downloads, it.getLong(0)), it.getString(1).orEmpty(), it.getString(2) ?: "application/octet-stream", it.getLong(3), it.getLong(4) * 1000)
                }.toList()
            }
        }.getOrNull().orEmpty()
    }
}
