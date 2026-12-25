package net.devemperor.symbolon.features

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.PersistableBundle
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.widget.Toast
import androidx.core.content.FileProvider
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import net.devemperor.symbolon.Feature
import net.devemperor.symbolon.Hub
import net.devemperor.symbolon.PcLink
import net.devemperor.symbolon.R
import net.devemperor.symbolon.net.Message
import org.json.JSONObject

/**
 * One clipboard for phone and PC. What is copied on the PC arrives here by itself. The other way needs the helper, because
 * Android only shows the clipboard to the app that is on the screen. Without it, that happens as soon as this app is opened.
 */
class Clipboards(hub: Hub) : Feature(hub) {
    private val clipboard = context.getSystemService(ClipboardManager::class.java)
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var last = 0

    /** What was copied on this phone last, until something newer comes from a PC. */
    private class Copy(val text: String, val png: ByteArray?, val at: Long)
    @Volatile private var own: Copy? = null
    /** When that was copied which is on the clipboard now, on whichever side. */
    @Volatile private var since: Long? = null
    /** When that was which each PC has got, by its id. */
    private val sent = ConcurrentHashMap<String, Long>()

    override fun received(pc: PcLink, message: Message): Boolean {
        when (message.type) {
            "clipboard" -> {
                // somebody has pressed a button for it, here or on the PC. The switch is about what comes by itself
                val asked = message.body.optBoolean("asked")
                val news = newer(message.body.optLong("age"), since?.let { System.currentTimeMillis() - it })
                if (asked || hub.settings.value.clipboardFromPc && news) take(message, asked)
            }
            "text" -> take(message, true)
            else -> return false
        }
        return true
    }

    /** Copied while the two were apart, and the PC has nothing newer. */
    override fun connected(pc: PcLink) {
        own?.let { if (hub.settings.value.clipboardToPc && sent[pc.pc.id] != it.at) share(pc, it) }
    }

    private fun take(message: Message, tell: Boolean) {
        own = null
        since = System.currentTimeMillis() - maxOf(0, message.body.optLong("age"))
        val text = message.text("text")
        val clip = if (text.isNotEmpty()) {
            last = text.hashCode()
            ClipData.newPlainText("Symbolon", text)
        } else {
            if (message.blob.isEmpty()) return
            last = message.blob.contentHashCode()
            val file = File(context.cacheDir, "clipboard").apply { mkdirs() }.resolve("clipboard.png")
            file.writeBytes(message.blob)
            ClipData.newUri(context.contentResolver, "Symbolon", FileProvider.getUriForFile(context, "${context.packageName}.files", file))
        }
        // from a password manager: Android then does not show it when it is copied
        if (message.body.optBoolean("secret")) clip.description.extras = PersistableBundle().apply { putBoolean(SENSITIVE, true) }
        main.post {
            runCatching { clipboard.setPrimaryClip(clip) }
            if (tell) toast(R.string.clipboard_received)
        }
    }

    /** What is on the clipboard now, as a text or as a picture. Only works while something of this app is in front. */
    private fun read(): Pair<String, Uri?> {
        val item = clipboard.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)
        val image = item?.uri?.takeIf { uri -> context.contentResolver.getType(uri)?.startsWith("image/") == true }
        return (if (image != null) "" else item?.coerceToText(context)?.toString().orEmpty()) to image
    }

    /** Somebody has pressed a button for it. */
    fun send(to: PcLink? = null) {
        val links = to?.let(::listOf) ?: hub.links.value.filter { it.connected }
        if (links.isEmpty()) return toast(R.string.not_connected)
        val (text, image) = read()
        if (image != null) return open(image) { raw ->
            last = raw.contentHashCode()
            val png = runCatching { toPng(raw) }.getOrNull()
            if (png != null) for (link in links) link.send("clipboard", JSONObject().put("image", "image/png").put("asked", true), png)
            main.post { toast(if (png != null) R.string.clipboard_sent else R.string.clipboard_unreadable) }
        }
        if (text.isEmpty()) return toast(R.string.clipboard_empty)
        last = text.hashCode()
        for (link in links) link.send("clipboard", JSONObject().put("text", text.take(1_000_000)).put("asked", true))
        toast(R.string.clipboard_sent)
    }

    /** This app is in front, and sees what was copied in the meantime. */
    fun look() {
        if (!hub.settings.value.clipboardToPc) return
        val description = clipboard.primaryClipDescription ?: return
        if (description.extras?.getBoolean(SENSITIVE) == true) return
        val at = description.timestamp.takeIf { it > 0 } ?: return
        if (own?.at == at) return
        val (text, image) = read()
        if (image == null) copied(text, false, at)
        else if (image.authority != "${context.packageName}.files") open(image) { copied(it, at) }
    }

    private fun open(uri: Uri, then: (ByteArray) -> Unit) {
        // at once, because the permission for it may end with the screen
        val input = runCatching { context.contentResolver.openInputStream(uri) }.getOrNull()
        // a photo takes a moment
        hub.scope.launch(Dispatchers.IO) { then(runCatching { input!!.use { it.readBytes() } }.getOrDefault(ByteArray(0))) }
    }

    /** Every program on the PC can paste PNG. Large photos are made smaller until they fit into one message. */
    private fun toPng(raw: ByteArray): ByteArray {
        var longest = 4000
        while (true) {
            val image = ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(raw))) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val shrink = maxOf(1f, maxOf(info.size.width, info.size.height) / longest.toFloat())
                decoder.setTargetSize((info.size.width / shrink).toInt().coerceAtLeast(1), (info.size.height / shrink).toInt().coerceAtLeast(1))
            }
            val png = ByteArrayOutputStream().also { image.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
            image.recycle()
            if (png.size <= 7_000_000) return png
            longest = longest * 2 / 3
        }
    }

    /** The helper sees it at once, wherever it was copied. */
    fun copied(text: String, secret: Boolean, at: Long = System.currentTimeMillis()) {
        if (!hub.settings.value.clipboardToPc || secret || text.isEmpty() || text.hashCode() == last) return
        last = text.hashCode()
        keep(Copy(text.take(1_000_000), null, at))
    }

    fun copied(image: ParcelFileDescriptor) {
        val at = System.currentTimeMillis()
        hub.scope.launch(Dispatchers.IO) { copied(runCatching { ParcelFileDescriptor.AutoCloseInputStream(image).use { it.readBytes() } }.getOrDefault(ByteArray(0)), at) }
    }

    private fun copied(image: ByteArray, at: Long) {
        if (!hub.settings.value.clipboardToPc || image.isEmpty() || image.contentHashCode() == last) return
        last = image.contentHashCode()
        runCatching { toPng(image) }.onSuccess { keep(Copy("", it, at)) }
    }

    private fun keep(copy: Copy) {
        own = copy
        since = copy.at
        for (link in hub.links.value) if (link.connected) share(link, copy)
    }

    /** By itself, so the PC is told how long ago that was: it may have something newer. */
    private fun share(link: PcLink, copy: Copy) {
        sent[link.pc.id] = copy.at
        val body = JSONObject().put("asked", false).put("age", maxOf(0, System.currentTimeMillis() - copy.at))
        if (copy.png != null) link.send("clipboard", body.put("image", "image/png"), copy.png) else link.send("clipboard", body.put("text", copy.text))
    }

    /** Copied in a window on this PC, so that is where it is wanted. */
    fun give(pc: PcLink, text: String) {
        if (text.isEmpty()) return
        last = text.hashCode()
        pc.send("clipboard", JSONObject().put("text", text).put("asked", true))
    }

    /** Only on the way into a text field here. */
    fun lend(text: String) {
        last = text.hashCode()
        runCatching { clipboard.setPrimaryClip(ClipData.newPlainText("Symbolon", text)) }
    }

    fun ask(from: PcLink) = from.send("clipboard-wanted")

    private fun toast(text: Int) = Toast.makeText(context, text, Toast.LENGTH_SHORT).show()

    companion object {
        /** ClipDescription.EXTRA_IS_SENSITIVE, which has its name only since Android 13. */
        private const val SENSITIVE = "android.content.extra.IS_SENSITIVE"

        /**
         * Whether something that was copied on the other side [age] milliseconds ago takes the place of what is here. [own] is the
         * age of that. If nobody knows it, only something fresh does.
         */
        fun newer(age: Long, own: Long?) = age < (own ?: 600_000)
    }
}

/** "Send clipboard" in the quick settings. */
class ClipboardTile : TileService() {
    override fun onStartListening() {
        qsTile?.apply {
            state = if (Hub.of(this@ClipboardTile).links.value.any { it.connected }) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
            updateTile()
        }
    }

    @android.annotation.SuppressLint("StartActivityAndCollapseDeprecated")
    override fun onClick() {
        val tap = Tap(Tool.SEND_CLIPBOARD)
        if (android.os.Build.VERSION.SDK_INT >= 34) {
            startActivityAndCollapse(tap.on(this))
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(tap.screen(this))
        }
    }
}
