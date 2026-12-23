package net.devemperor.symbolon.features

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PersistableBundle
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.core.content.FileProvider
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import net.devemperor.symbolon.Feature
import net.devemperor.symbolon.Hub
import net.devemperor.symbolon.PcLink
import net.devemperor.symbolon.R
import net.devemperor.symbolon.net.Message
import org.json.JSONObject

/**
 * One clipboard for phone and PC. What is copied on the PC arrives here by itself. The other way needs the user:
 * Android only shows the clipboard to the app that is on the screen.
 */
class Clipboards(hub: Hub) : Feature(hub) {
    private val clipboard = context.getSystemService(ClipboardManager::class.java)
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var last = 0

    override fun received(pc: PcLink, message: Message): Boolean {
        when (message.type) {
            "clipboard" -> {
                // somebody has pressed a button for it, here or on the PC. The switch is about what comes by itself
                val asked = message.body.optBoolean("asked")
                if (asked || hub.settings.value.clipboardFromPc) take(message, asked)
            }
            "text" -> take(message, true)
            else -> return false
        }
        return true
    }

    private fun take(message: Message, tell: Boolean) {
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

    /** Only works while something of this app is in front. */
    fun send(to: PcLink? = null, onlyNew: Boolean = false, quiet: Boolean = false) {
        val links = to?.let(::listOf) ?: hub.links.value.filter { it.connected }
        if (links.isEmpty()) return if (quiet) Unit else toast(R.string.not_connected)
        val description = clipboard.primaryClipDescription
        val item = clipboard.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)
        if (onlyNew && description?.extras?.getBoolean(SENSITIVE) == true) return
        val image = item?.uri?.takeIf { uri -> context.contentResolver.getType(uri)?.startsWith("image/") == true }
        val text = if (image != null) "" else item?.coerceToText(context)?.toString().orEmpty()
        if (image == null && text.isEmpty()) return if (quiet) Unit else toast(R.string.clipboard_empty)
        if (image != null) return sendImage(links, image, quiet)
        val hash = text.hashCode()
        if (onlyNew && hash == last) return
        last = hash
        for (link in links) link.send("clipboard", JSONObject().put("text", text.take(1_000_000)).put("asked", !onlyNew))
        if (!quiet) toast(R.string.clipboard_sent)
    }

    private fun sendImage(links: List<PcLink>, uri: Uri, quiet: Boolean) {
        // opened at once, because the permission for it may end with the screen
        val input = runCatching { context.contentResolver.openInputStream(uri) }.getOrNull()
        // a photo takes a moment
        hub.scope.launch(Dispatchers.IO) {
            val raw = runCatching { input!!.use { it.readBytes() } }.getOrDefault(ByteArray(0))
            if (raw.contentHashCode() == last && quiet) return@launch
            last = raw.contentHashCode()
            val png = runCatching { toPng(raw) }.getOrNull()
            if (png != null) for (link in links) link.send("clipboard", JSONObject().put("image", "image/png").put("asked", !quiet), png)
            if (!quiet) main.post { toast(if (png != null) R.string.clipboard_sent else R.string.clipboard_unreadable) }
        }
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

    fun ask(from: PcLink) = from.send("clipboard-wanted")

    private fun toast(text: Int) = Toast.makeText(context, text, Toast.LENGTH_SHORT).show()

    private companion object {
        /** ClipDescription.EXTRA_IS_SENSITIVE, which has its name only since Android 13. */
        const val SENSITIVE = "android.content.extra.IS_SENSITIVE"
    }
}

/** Comes to the front for a moment, unseen, because only then the clipboard can be read. */
class ClipboardActivity : ComponentActivity() {
    private var allowed = false
    private var done = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setTitle(R.string.send_clipboard)
        Hub.of(this).lock.ask(this, refused = ::finish) {
            allowed = true
            send()
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        send()
    }

    private fun send() {
        if (!hasWindowFocus() || !allowed || done) return
        done = true
        Hub.of(this).clipboards.send()
        finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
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
        val intent = android.content.Intent(this, ClipboardActivity::class.java).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
        if (android.os.Build.VERSION.SDK_INT >= 34) {
            startActivityAndCollapse(android.app.PendingIntent.getActivity(this, 1, intent, android.app.PendingIntent.FLAG_IMMUTABLE))
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }
}
