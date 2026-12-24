package net.devemperor.symbolon.features

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import net.devemperor.symbolon.Hub
import net.devemperor.symbolon.MainActivity
import net.devemperor.symbolon.PcLink
import net.devemperor.symbolon.R
import net.devemperor.symbolon.TapActivity

/** What one tap on the home screen can do. [title] is for lists, [label] for the button. */
enum class Tool(val group: Group, val title: Int, val label: Int, val icon: Int) {
    TOUCHPAD(Group.OPEN, R.string.tab_touchpad, R.string.tab_touchpad, R.drawable.ic_tool_touchpad),
    AIR(Group.OPEN, R.string.tab_air, R.string.tab_air, R.drawable.ic_tool_air),
    KEYBOARD(Group.OPEN, R.string.tab_keyboard, R.string.tab_keyboard, R.drawable.ic_tool_keyboard),
    REMOTE(Group.OPEN, R.string.tab_remote, R.string.tab_remote, R.drawable.ic_tool_remote),
    TERMINAL(Group.OPEN, R.string.terminal, R.string.terminal, R.drawable.ic_tool_terminal),
    PC_FILES(Group.OPEN, R.string.pc_files, R.string.tool_pc_files, R.drawable.ic_tool_folder),
    TABLET(Group.OPEN, R.string.tablet, R.string.tool_tablet, R.drawable.ic_tool_tablet),
    DECK(Group.OPEN, R.string.commands, R.string.commands, R.drawable.ic_deck),
    GAMEPAD(Group.OPEN, R.string.gamepad, R.string.tool_gamepad, R.drawable.ic_game),
    DESK(Group.OPEN, R.string.desk, R.string.desk_short, R.drawable.ic_clock),
    SEND_FILES(Group.SEND, R.string.tool_send_files, R.string.tool_send_files, R.drawable.ic_tool_send_files),
    PHOTO(Group.SEND, R.string.home_camera, R.string.tool_photo, R.drawable.ic_camera),
    SCAN(Group.SEND, R.string.scan, R.string.tool_scan, R.drawable.ic_scan),
    SEND_CLIPBOARD(Group.SEND, R.string.send_clipboard, R.string.send_clipboard, R.drawable.ic_tool_clipboard_send),
    GET_CLIPBOARD(Group.SEND, R.string.get_clipboard, R.string.get_clipboard, R.drawable.ic_tool_clipboard_get),
    LOCK(Group.PC, R.string.pc_lock, R.string.tool_lock, R.drawable.ic_tool_lock),
    UNLOCK(Group.PC, R.string.pc_unlock, R.string.tool_unlock, R.drawable.ic_tool_unlock),
    SCREEN_OFF(Group.PC, R.string.power_screen_off, R.string.tool_screen_off, R.drawable.ic_tool_screen_off),
    SLEEP(Group.PC, R.string.power_sleep, R.string.power_sleep, R.drawable.ic_tool_sleep),
    WAKE(Group.PC, R.string.overlay_wake, R.string.tool_wake, R.drawable.ic_tool_power),
    RING(Group.PC, R.string.pc_ring, R.string.tool_ring, R.drawable.ic_tool_ring),
    RESTART(Group.PC, R.string.power_restart, R.string.power_restart, R.drawable.ic_tool_restart),
    SHUTDOWN(Group.PC, R.string.power_shutdown, R.string.power_shutdown, R.drawable.ic_tool_power),
    PLAY(Group.MUSIC, R.string.remote_play_pause, R.string.remote_play_pause, R.drawable.ic_play),
    NEXT(Group.MUSIC, R.string.remote_track_next, R.string.remote_track_next, R.drawable.ic_next),
    PREVIOUS(Group.MUSIC, R.string.remote_track_previous, R.string.remote_track_previous, R.drawable.ic_previous),
    LOUDER(Group.MUSIC, R.string.remote_volume_up, R.string.remote_volume_up, R.drawable.ic_tool_volume_up),
    QUIETER(Group.MUSIC, R.string.remote_volume_down, R.string.remote_volume_down, R.drawable.ic_tool_volume_down),
    MUTE(Group.MUSIC, R.string.remote_mute, R.string.remote_mute, R.drawable.ic_tool_volume_off);

    enum class Group(val title: Int) { OPEN(R.string.tools_open), SEND(R.string.widget_send), PC(R.string.pc_more), MUSIC(R.string.remote_media) }

    /** The page of the app it leads to, for those that need one. */
    fun page(context: Context): Intent? = Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).run {
        when (this@Tool) {
            TOUCHPAD, KEYBOARD -> putExtra("tab", "TOUCHPAD").putExtra("keyboard", this@Tool == KEYBOARD)
            AIR -> putExtra("tab", "AIR")
            REMOTE -> putExtra("tab", "REMOTE")
            TERMINAL -> putExtra("screen", "TERMINAL")
            PC_FILES -> putExtra("tab", "FILES")
            TABLET, GAMEPAD, DECK, DESK, PHOTO, SCAN -> putExtra("screen", name)
            else -> null
        }
    }

    /** Has something to show or to ask in any case. */
    val needsScreen get() = this == SEND_FILES || this == SEND_CLIPBOARD || this == UNLOCK || this == RESTART || this == SHUTDOWN

    /** What the PC calls it. */
    val power get() = when (this) {
        LOCK -> "lock"
        UNLOCK -> "unlock"
        SCREEN_OFF -> "screen-off"
        SLEEP -> "sleep"
        RESTART -> "restart"
        SHUTDOWN -> "shutdown"
        else -> null
    }

    /** Does what needs no screen. */
    fun act(hub: Hub, link: PcLink) {
        val info = hub.pcStatus.info.value[link.id] ?: PcInfo()
        when (this) {
            GET_CLIPBOARD -> hub.clipboards.ask(link)
            RING -> hub.pcStatus.ring(link, !info.ringing)
            WAKE -> if (link.pc.macs.isEmpty()) tell(hub, R.string.tool_impossible, link) else {
                hub.pcControl.wake(link.pc.macs)
                if (!link.connected) tell(hub, R.string.overlay_waking, link)
            }
            PLAY, NEXT, PREVIOUS -> {
                val player = hub.media.players.value[link.id]?.firstOrNull() ?: return tell(hub, R.string.media_nothing, link)
                hub.media.control(link, player, if (this == PLAY) "play-pause" else if (this == NEXT) "next" else "previous")
            }
            LOUDER, QUIETER, MUTE -> {
                val output = hub.media.sound.value[link.id]?.output ?: return tell(hub, R.string.tool_impossible, link)
                if (this == MUTE) hub.media.setVolume(link, output, muted = !output.muted)
                else hub.media.setVolume(link, output, volume = (output.volume + if (this == LOUDER) STEP else -STEP).coerceIn(0, 100), muted = false.takeIf { output.muted })
            }
            else -> {
                val action = power ?: return
                if (this != LOCK && action !in info.power) tell(hub, R.string.tool_impossible, link) else hub.pcControl.power(link, action)
            }
        }
    }

    companion object {
        /** Of the volume, in percent. */
        private const val STEP = 5

        fun named(name: String?) = entries.find { it.name == name }
        fun tell(hub: Hub, text: Int, link: PcLink) = Toast.makeText(hub.app, hub.app.getString(text, link.pc.name), Toast.LENGTH_SHORT).show()
    }
}

/** One tap on a widget: a tool, or a command of the PC. */
class Tap(val tool: Tool?, val command: String? = null) {
    /** Whoever may play music on the PC from the lock screen may do so from the home screen as well. */
    val free get() = tool?.group == Tool.Group.MUSIC

    /** Everything that can be done without a screen is, so that nothing flashes up. */
    fun on(context: Context): PendingIntent {
        val hub = Hub.of(context)
        val quiet = tool?.needsScreen != true && (free || !hub.settings.value.lock) && (tool == Tool.WAKE || hub.links.value.firstOrNull()?.connected == true)
        // the address only keeps the buttons apart
        val address = Uri.fromParts("tap", tool?.name ?: command, null)
        val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        tool?.page(context)?.let { return PendingIntent.getActivity(context, 0, it.setData(address), flags) }
        if (quiet) return PendingIntent.getBroadcast(context, 0, fill(Intent(context, TapReceiver::class.java)).setData(address), flags)
        return PendingIntent.getActivity(context, 0, screen(context).setData(address), flags)
    }

    private fun fill(intent: Intent) = intent.putExtra("tool", tool?.name).putExtra("command", command)
    fun screen(context: Context): Intent = fill(Intent(context, TapActivity::class.java)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    fun act(hub: Hub, link: PcLink) {
        if (tool != null) return tool.act(hub, link)
        hub.pcControl.remembered(link.id).find { it.id == command }?.let { hub.pcControl.start(link, it) }
    }

    companion object {
        fun of(intent: Intent) = Tap(Tool.named(intent.getStringExtra("tool")), intent.getStringExtra("command"))
    }
}

/** A tap that needs no screen. */
class TapReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val hub = Hub.of(context)
        val tap = Tap.of(intent)
        val link = hub.links.value.firstOrNull() ?: return
        if (!tap.free && !hub.lock.isOpen) return Widgets.refresh(context)
        if (link.connected || tap.tool == Tool.WAKE) return tap.act(hub, link)
        // it has gone away just now
        Tool.tell(hub, R.string.widget_not_connected, link)
        Widgets.refresh(context)
    }
}
