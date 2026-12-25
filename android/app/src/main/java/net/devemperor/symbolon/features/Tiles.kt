package net.devemperor.symbolon.features

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import net.devemperor.symbolon.Hub
import net.devemperor.symbolon.MainActivity
import net.devemperor.symbolon.R

/** One of the tools in the quick settings of the phone. */
abstract class ToolTile(private val tool: Tool) : TileService() {
    override fun onStartListening() {
        val link = Hub.of(this).links.value.firstOrNull()
        qsTile?.apply {
            state = if (link?.connected == true) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
            subtitle = link?.pc?.name
            updateTile()
        }
    }

    override fun onClick() {
        val hub = Hub.of(this)
        val tap = Tap(tool)
        val link = hub.links.value.firstOrNull()
        if (link?.connected == true && !tool.needsScreen && tool.page(this) == null && (tap.free || hub.lock.isOpen)) tool.act(hub, link)
        else open(tap.on(this), tool.page(this) ?: tap.screen(this))
    }
}

/** With one of these, the panel closes. Which of them is allowed depends on the version of Android. */
@SuppressLint("StartActivityAndCollapseDeprecated")
private fun TileService.open(later: PendingIntent, now: Intent) {
    if (Build.VERSION.SDK_INT >= 34) return startActivityAndCollapse(later)
    @Suppress("DEPRECATION")
    startActivityAndCollapse(now)
}

class ClipboardTile : ToolTile(Tool.SEND_CLIPBOARD)
class LockTile : ToolTile(Tool.LOCK)
class PlayTile : ToolTile(Tool.PLAY)
class TouchpadTile : ToolTile(Tool.TOUCHPAD)

/** Disconnects the PC and connects it again. */
class ConnectionTile : TileService() {
    override fun onStartListening() = show()

    private fun show() {
        val link = Hub.of(this).links.value.firstOrNull()
        qsTile?.apply {
            state = if (link == null) Tile.STATE_UNAVAILABLE else if (link.pc.apart) Tile.STATE_INACTIVE else Tile.STATE_ACTIVE
            label = link?.pc?.name ?: getString(R.string.app_name)
            subtitle = getString(if (link == null) R.string.widget_apart else if (link.pc.apart) R.string.status_apart else if (link.connected) R.string.status_connected else R.string.status_connecting)
            updateTile()
        }
    }

    override fun onClick() {
        val hub = Hub.of(this)
        val link = hub.links.value.firstOrNull() ?: return
        if (!hub.lock.isOpen) {
            val app = Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            return open(PendingIntent.getActivity(this, 0, app, PendingIntent.FLAG_IMMUTABLE), app)
        }
        hub.part(link, !link.pc.apart)
        show()
    }
}
