package net.devemperor.symbolon.features

import android.app.Notification
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.drawable.Icon
import android.media.MediaMetadata
import android.media.VolumeProvider
import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import net.devemperor.symbolon.Feature
import net.devemperor.symbolon.Hub
import net.devemperor.symbolon.MainActivity
import net.devemperor.symbolon.Notes
import net.devemperor.symbolon.PcLink
import net.devemperor.symbolon.R
import net.devemperor.symbolon.net.Message
import org.json.JSONArray
import org.json.JSONObject

/** Something on the PC that plays music or a video. Times are milliseconds. */
data class Player(
    val id: String,
    val name: String,
    val title: String,
    val artist: String,
    val album: String,
    val playing: Boolean,
    val length: Long,
    /** Where it was at the time [since] of the clock that counts since the phone was started. */
    val position: Long,
    val since: Long,
    val canNext: Boolean,
    val canPrevious: Boolean,
    val canSeek: Boolean,
    /** The PC counts jumps by itself. Older ones have to be told where to go. */
    val canSkip: Boolean,
    /** The page of a video, to go on watching here. */
    val url: String?,
    val art: String,
    /** It plays, but stands still until more of it has been loaded. */
    val waiting: Boolean = false,
) {
    val moves get() = playing && !waiting
    val now get() = at(SystemClock.elapsedRealtime())
    fun at(clock: Long) = (if (moves) position + clock - since else position).coerceIn(0, if (length > 0) length else Long.MAX_VALUE)
    /** A film or an episode. Where there is room for three buttons, these are 10 seconds back and forward instead of previous and next. */
    val lengthy get() = canSeek && (length >= 10 * 60_000 || !canNext && !canPrevious)
}

/** A loudspeaker or headphone of the PC. */
data class Output(val id: String, val name: String, val volume: Int, val muted: Boolean, val chosen: Boolean)

/** A program of the PC that plays something. */
data class Program(val id: String, val name: String, val volume: Int, val muted: Boolean)

data class Sound(val outputs: List<Output> = emptyList(), val microphone: Boolean? = null, val programs: List<Program> = emptyList()) {
    /** The one that is being used. */
    val output get() = outputs.firstOrNull { it.chosen } ?: outputs.firstOrNull()
}

/** The music of the PC here and on the lock screen, and the music of the phone on the PC. */
class Media(hub: Hub) : Feature(hub) {
    /** By the id of the PC. */
    val players = MutableStateFlow<Map<String, List<Player>>>(emptyMap())
    val sound = MutableStateFlow<Map<String, Sound>>(emptyMap())
    /** Covers by their name. */
    val covers = MutableStateFlow<Map<String, Bitmap>>(emptyMap())
    /** Of programs that play something. */
    val icons = MutableStateFlow<Map<String, Bitmap>>(emptyMap())

    private val main = Handler(Looper.getMainLooper())

    override fun received(pc: PcLink, message: Message): Boolean {
        when (message.type) {
            "players" -> {
                val list = message.body.optJSONArray("players") ?: return true
                val now = SystemClock.elapsedRealtime()
                val all = (0 until list.length()).map(list::getJSONObject).map { p ->
                    Player(
                        p.getString("id"), p.optString("name"), p.optString("title"), p.optString("artist"), p.optString("album"), p.optBoolean("playing"),
                        p.optLong("length"), p.optLong("position"), now, p.optBoolean("next"), p.optBoolean("previous"), p.optBoolean("seek"),
                        p.optBoolean("skip"), p.optString("url").ifEmpty { null }, p.optString("art"), p.optBoolean("waiting"),
                    )
                }
                main.post {
                    said[pc.id] = all
                    for (player in all) wishes[pc.id to player.id]?.let { if (player.playing == it.playing) it.until = minOf(it.until, now + SETTLING) }
                    show(pc.id)
                }
                return true
            }
            "cover" -> {
                val cover = Notifications.picture(message.blob, 1200) ?: return true
                val used = players.value.values.flatten().map { it.art }.toSet() + message.text("art")
                covers.update { known -> known.filterKeys(used::contains) + (message.text("art") to cover) }
                main.post(::showSession)
            }
            "volume" -> {
                val list = message.body.optJSONArray("outputs") ?: return true
                val outputs = (0 until list.length()).map(list::getJSONObject).map {
                    Output(it.getString("id"), it.optString("name"), it.optInt("volume"), it.optBoolean("muted"), it.optBoolean("default"))
                }
                val microphone = if (message.body.has("microphoneMuted")) message.body.getBoolean("microphoneMuted") else null
                // an older PC program says nothing about them
                val playing = message.body.optJSONArray("programs") ?: JSONArray()
                val programs = (0 until playing.length()).map(playing::getJSONObject).map {
                    Program(it.getString("id"), it.optString("name"), it.optInt("volume"), it.optBoolean("muted"))
                }
                sound.update { it + (pc.id to Sound(outputs, microphone, programs)) }
                main.post(::showSession)
            }
            "program-icon" -> {
                val icon = Notifications.picture(message.blob, 96) ?: return true
                icons.update { it + (message.text("id") to icon) }
                return true
            }
            "phone-media-action" -> main.post { phoneAction(message.text("action"), message.body.optLong("value")) }
            else -> return false
        }
        Widgets.refresh(context)
        return true
    }

    override fun disconnected(pc: PcLink) {
        sound.update { it - pc.id }
        main.post {
            said -= pc.id
            wishes.keys.removeAll { it.first == pc.id }
            players.update { it - pc.id }
            showSession()
        }
    }

    /** What a press on play or pause should lead to. The clock [until] counts since the phone was started. */
    class Wish(val playing: Boolean, var until: Long)

    // both only on the main thread: what the PCs have said last, and the wishes by PC and player
    private val said = HashMap<String, List<Player>>()
    private val wishes = HashMap<Pair<String, String>, Wish>()

    /** Many players start and stop several times until they have settled. The button follows the finger, and not each of these steps. */
    private fun show(pc: String) {
        val now = SystemClock.elapsedRealtime()
        val all = said[pc] ?: return
        players.update { it + (pc to all.map { player -> wished(player, wishes[pc to player.id], now) }) }
        main.removeCallbacks(settled)
        wishes.values.minOfOrNull { it.until }?.let { main.postDelayed(settled, (it - now).coerceAtLeast(0) + 1) }
        showSession()
        Widgets.refresh(context)
    }

    private val settled: Runnable = Runnable {
        val now = SystemClock.elapsedRealtime()
        val over = wishes.filterValues { it.until <= now }.keys
        wishes -= over
        over.map { it.first }.distinct().forEach(::show)
    }

    override fun connected(pc: PcLink) = main.post { tellPhoneMedia(pc) }.let { }

    /** One of the two switches has been moved. */
    fun switched() = main.post {
        posted = null
        showSession()
        tell.run()
    }.let { }

    fun control(pc: PcLink, player: Player, action: String, value: Long = 0) {
        pc.send("player", JSONObject().put("id", player.id).put("action", action).put("value", value))
        if (action == "play-pause") main.post {
            val shown = players.value[pc.id]?.find { it.id == player.id } ?: player
            wishes[pc.id to player.id] = Wish(!shown.playing, SystemClock.elapsedRealtime() + PATIENCE)
            show(pc.id)
        }
    }

    /** 10 seconds back or forward. */
    fun skip(pc: PcLink, player: Player, forward: Boolean) {
        val by = if (forward) SKIP else -SKIP
        val target = (player.now + by).coerceIn(0, if (player.length > 0) player.length else Long.MAX_VALUE)
        if (player.canSkip) control(pc, player, "skip", by) else control(pc, player, "position", target)
        // the line moves at once, and the PC corrects it a moment later
        val since = SystemClock.elapsedRealtime()
        main.post {
            said[pc.id] = said[pc.id].orEmpty().map { if (it.id == player.id) it.copy(position = target, since = since) else it }
            show(pc.id)
        }
    }

    /** Where the volume keys are going, and when the last one was pressed. The PC may still be telling about the one before. */
    private var going = 0
    private var pressed = 0L

    /** One press of a volume key. The PC shows it on its screen, like that of a key of its own. */
    fun step(pc: PcLink, louder: Boolean) {
        val output = sound.value[pc.id]?.output ?: return
        val now = SystemClock.elapsedRealtime()
        val from = if (now - pressed < 400) going else output.volume
        going = stepped(from, louder)
        pressed = now
        setVolume(pc, output, volume = going.takeIf { it != output.volume }, muted = false.takeIf { output.muted }, show = true)
    }

    /** [show]: a sign for it appears on the screen of the PC. */
    fun setVolume(pc: PcLink, output: Output, volume: Int? = null, muted: Boolean? = null, show: Boolean = false) {
        val body = JSONObject().put("id", output.id)
        volume?.let { body.put("volume", it) }
        muted?.let { body.put("muted", it) }
        if (show) body.put("show", true)
        // the slider must not jump back until the PC answers
        sound.update { all ->
            val old = all[pc.id] ?: return@update all
            all + (pc.id to old.copy(outputs = old.outputs.map { if (it.id == output.id) it.copy(volume = volume ?: it.volume, muted = muted ?: it.muted) else it }))
        }
        pc.send("set-volume", body)
    }

    fun setVolume(pc: PcLink, program: Program, volume: Int? = null, muted: Boolean? = null) {
        val body = JSONObject().put("program", program.id)
        volume?.let { body.put("volume", it) }
        muted?.let { body.put("muted", it) }
        sound.update { all ->
            val old = all[pc.id] ?: return@update all
            all + (pc.id to old.copy(programs = old.programs.map { if (it.id == program.id) it.copy(volume = volume ?: it.volume, muted = muted ?: it.muted) else it }))
        }
        pc.send("set-volume", body)
    }

    fun choose(pc: PcLink, output: Output) = pc.send("set-volume", JSONObject().put("id", output.id).put("default", true))
    fun muteMicrophone(pc: PcLink, muted: Boolean) = pc.send("set-microphone", JSONObject().put("muted", muted))

    // --- the PC's music in the notification area and on the lock screen -------------------------------------

    private var session: MediaSession? = null
    private var shown: Pair<String, Player>? = null
    /** All that the notification was made of. Android draws it again each time it comes, which can be seen. */
    private var posted: List<Any?>? = null
    private var volume: Slider? = null

    /** The slider of Android, which has the same steps as its keys. */
    private inner class Slider(val pc: PcLink, val output: String, percent: Int) : VolumeProvider(VOLUME_CONTROL_ABSOLUTE, 100 / STEP, steps(percent)) {
        private val now get() = sound.value[pc.id]?.outputs?.find { it.id == output }
        override fun onSetVolumeTo(volume: Int) {
            now?.let { setVolume(pc, it, volume = volume * STEP) }
        }
        override fun onAdjustVolume(direction: Int) {
            if (direction != 0) step(pc, direction > 0)
        }
    }

    private fun showVolume(session: MediaSession, pc: PcLink) {
        val output = sound.value[pc.id]?.output ?: return
        val slider = volume
        if (slider != null && slider.pc === pc && slider.output == output.id) {
            if (slider.currentVolume != steps(output.volume)) slider.currentVolume = steps(output.volume)
        } else {
            volume = Slider(pc, output.id, output.volume).also(session::setPlaybackToRemote)
        }
    }

    private val callback = object : MediaSession.Callback() {
        override fun onPlay() = act("play-pause")
        override fun onPause() = act("play-pause")
        override fun onSkipToNext() = act("next")
        override fun onSkipToPrevious() = act("previous")
        override fun onStop() = act("stop")
        override fun onSeekTo(position: Long) = act("position", position)
        override fun onCustomAction(action: String, extras: Bundle?) = act(action)
    }

    /** What the PC calls it, or [BACK] and [FORWARD]. */
    private fun act(action: String, value: Long = 0) {
        val (id, old) = shown ?: return
        val pc = hub.link(id) ?: return
        // after a jump, it is somewhere else than when it was shown
        val player = players.value[id]?.find { it.id == old.id } ?: old
        if (action == BACK || action == FORWARD) skip(pc, player, action == FORWARD) else control(pc, player, action, value)
    }

    /** What plays now, or what was shown last and is only paused. */
    private fun choice(): Pair<String, Player>? {
        // during a talk the volume keys belong to the slides
        if (!hub.settings.value.mediaNotification || hub.slides.pc.value != null) return null
        val all = players.value.flatMap { (pc, list) -> list.map { pc to it } }
        return all.firstOrNull { it.second.playing } ?: shown?.let { old -> all.firstOrNull { it.first == old.first && it.second.id == old.second.id } }
    }

    fun showSession() {
        val choice = choice()
        shown = choice
        if (choice == null) {
            session?.release()
            session = null
            posted = null
            volume = null
            return Notes.cancel(context, "media")
        }
        val (pcId, player) = choice
        val pc = hub.link(pcId) ?: return
        val session = session ?: MediaSession(context, "Symbolon").also {
            it.setCallback(callback, main)
            session = it
        }
        val cover = covers.value[player.art]
        val parts = with(player) { listOf(pc.pc.name, id, name, title, artist, album, length, playing, canNext, canPrevious, canSeek, cover) }
        val changed = parts != posted
        posted = parts
        if (changed) session.setMetadata(MediaMetadata.Builder()
            .putString(MediaMetadata.METADATA_KEY_TITLE, player.title.ifEmpty { player.name })
            .putString(MediaMetadata.METADATA_KEY_ARTIST, player.artist)
            .putString(MediaMetadata.METADATA_KEY_ALBUM, player.album)
            .putLong(MediaMetadata.METADATA_KEY_DURATION, if (player.length > 0) player.length else -1)
            .putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, cover)
            .build())
        var actions = PlaybackState.ACTION_PLAY_PAUSE or PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_STOP
        // Android puts previous and next right beside the play button, and what is an app's own on the places that are left
        if (player.canNext && !player.lengthy) actions = actions or PlaybackState.ACTION_SKIP_TO_NEXT
        if (player.canPrevious && !player.lengthy) actions = actions or PlaybackState.ACTION_SKIP_TO_PREVIOUS
        if (player.canSeek) actions = actions or PlaybackState.ACTION_SEEK_TO
        val state = PlaybackState.Builder().setActions(actions)
        fun own(name: String, text: Int, icon: Int) = state.addCustomAction(PlaybackState.CustomAction.Builder(name, context.getString(text), icon).build())
        if (player.canSeek) {
            own(BACK, R.string.remote_back_10, R.drawable.ic_back_10)
            own(FORWARD, R.string.remote_forward_10, R.drawable.ic_forward_10)
        }
        if (player.canPrevious && player.lengthy) own("previous", R.string.remote_track_previous, R.drawable.ic_previous)
        if (player.canNext && player.lengthy) own("next", R.string.remote_track_next, R.drawable.ic_next)
        session.setPlaybackState(state
            .setState(if (player.playing) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED, player.position, if (player.moves) 1f else 0f, player.since)
            .build())
        showVolume(session, pc)
        if (!session.isActive) session.isActive = true
        if (!changed) return

        fun action(icon: Int, name: Int, what: String) = Notification.Action.Builder(
            Icon.createWithResource(context, icon), context.getString(name),
            PendingIntent.getBroadcast(context, what.hashCode(), Intent(context, Button::class.java).putExtra("action", what), PendingIntent.FLAG_IMMUTABLE),
        ).build()
        val note = Notification.Builder(context, Notes.MEDIA)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(player.title.ifEmpty { player.name })
            .setContentText(player.artist)
            .setSubText(pc.pc.name)
            .setLargeIcon(cover)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setOngoing(player.playing)
            .setShowWhen(false)
            .setContentIntent(PendingIntent.getActivity(context, Notes.OPEN_MEDIA, Intent(context, MainActivity::class.java).putExtra("tab", "REMOTE"), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
        // up to Android 12, the buttons come from here, and three of them are there when it is small
        val buttons = ArrayList<Notification.Action>()
        val small = ArrayList<Int>()
        fun add(there: Boolean, isSmall: Boolean, icon: Int, name: Int, what: String) {
            if (there && isSmall) small += buttons.size
            if (there) buttons += action(icon, name, what)
        }
        add(player.canPrevious, !player.lengthy, R.drawable.ic_previous, R.string.remote_track_previous, "previous")
        add(player.canSeek, player.lengthy, R.drawable.ic_back_10, R.string.remote_back_10, BACK)
        if (player.playing) add(true, true, R.drawable.ic_pause, R.string.remote_pause, "play-pause") else add(true, true, R.drawable.ic_play, R.string.remote_play, "play-pause")
        add(player.canSeek, player.lengthy, R.drawable.ic_forward_10, R.string.remote_forward_10, FORWARD)
        add(player.canNext, !player.lengthy, R.drawable.ic_next, R.string.remote_track_next, "next")
        buttons.forEach(note::addAction)
        note.style = Notification.MediaStyle().setMediaSession(session.sessionToken).setShowActionsInCompactView(*small.toIntArray())
        Notes.show(context, "media", note.build())
    }

    class Button : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = Hub.of(context).media.act(intent.getStringExtra("action").orEmpty())
    }

    // --- the phone's music on the PC ------------------------------------------------------------------------

    private var sessions: MediaSessionManager? = null
    private var controller: MediaController? = null
    private var lastCover = 0

    private val controllers = MediaSessionManager.OnActiveSessionsChangedListener { list -> follow(list.orEmpty()) }
    private val watcher = object : MediaController.Callback() {
        override fun onPlaybackStateChanged(state: PlaybackState?) = later()
        override fun onMetadataChanged(metadata: MediaMetadata?) = later()
        override fun onAudioInfoChanged(info: MediaController.PlaybackInfo) = later()
        override fun onSessionDestroyed() = refresh()
    }
    private val tell = Runnable { hub.links.value.filter { it.connected }.forEach { tellPhoneMedia(it) } }

    /** Several changes come at once when the next piece begins. */
    private fun later() {
        main.removeCallbacks(tell)
        main.postDelayed(tell, 120)
    }

    /** The permission for notifications also opens the media sessions of the other apps. */
    fun listening(on: Boolean) = main.post {
        val manager = context.getSystemService(MediaSessionManager::class.java)
        sessions?.removeOnActiveSessionsChangedListener(controllers)
        sessions = manager.takeIf { on }
        if (on) runCatching { manager.addOnActiveSessionsChangedListener(controllers, ComponentName(context, NotificationListener::class.java), main) }
        refresh()
    }.let { }

    fun refresh() = follow(runCatching { sessions?.getActiveSessions(ComponentName(context, NotificationListener::class.java)) }.getOrNull().orEmpty())

    private fun follow(all: List<MediaController>) {
        val others = all.filter { it.packageName != context.packageName }
        val next = others.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING } ?: others.firstOrNull { it.metadata != null }
        if (next?.sessionToken != controller?.sessionToken) {
            controller?.unregisterCallback(watcher)
            controller = next
            next?.registerCallback(watcher, main)
        }
        later()
    }

    private fun tellPhoneMedia(pc: PcLink) {
        val now = controller
        val data = now?.metadata
        if (now == null || data == null || !hub.settings.value.phoneMedia) return pc.send("phone-media", JSONObject())
        val state = now.playbackState
        val playing = state?.state == PlaybackState.STATE_PLAYING || state?.state == PlaybackState.STATE_BUFFERING
        var position = state?.position ?: 0
        if (playing && state != null && state.lastPositionUpdateTime > 0) position += ((SystemClock.elapsedRealtime() - state.lastPositionUpdateTime) * state.playbackSpeed).toLong()
        val actions = state?.actions ?: 0
        val volume = now.playbackInfo?.let { if (it.maxVolume > 0) it.currentVolume * 100 / it.maxVolume else null }
        val cover = data.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART) ?: data.getBitmap(MediaMetadata.METADATA_KEY_ART) ?: data.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON)
        val body = JSONObject()
            .put("app", Notifications.appName(context, now.packageName))
            .put("title", data.getString(MediaMetadata.METADATA_KEY_TITLE) ?: data.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE).orEmpty())
            .put("artist", data.getString(MediaMetadata.METADATA_KEY_ARTIST).orEmpty())
            .put("album", data.getString(MediaMetadata.METADATA_KEY_ALBUM).orEmpty())
            .put("length", data.getLong(MediaMetadata.METADATA_KEY_DURATION).coerceAtLeast(0))
            .put("position", position.coerceAtLeast(0)).put("playing", playing)
            .put("next", actions and PlaybackState.ACTION_SKIP_TO_NEXT != 0L)
            .put("previous", actions and PlaybackState.ACTION_SKIP_TO_PREVIOUS != 0L)
            .put("seek", actions and PlaybackState.ACTION_SEEK_TO != 0L)
        volume?.let { body.put("volume", it) }
        pc.send("phone-media", body, cover?.let(::small) ?: ByteArray(0))
    }

    private fun small(bitmap: Bitmap): ByteArray {
        val largest = maxOf(bitmap.width, bitmap.height)
        val scaled = if (largest > 400) Bitmap.createScaledBitmap(bitmap, bitmap.width * 400 / largest, bitmap.height * 400 / largest, true) else bitmap
        val plain = if (scaled.config == Bitmap.Config.HARDWARE) scaled.copy(Bitmap.Config.ARGB_8888, false) else scaled
        return ByteArrayOutputStream().also { plain.compress(Bitmap.CompressFormat.JPEG, 85, it) }.toByteArray()
    }

    private fun phoneAction(action: String, value: Long) {
        if (!hub.settings.value.phoneMedia) return
        val controls = controller?.transportControls ?: return
        when (action) {
            "play" -> controls.play()
            "pause" -> controls.pause()
            "play-pause" -> if (controller?.playbackState?.state == PlaybackState.STATE_PLAYING) controls.pause() else controls.play()
            "next" -> controls.skipToNext()
            "previous" -> controls.skipToPrevious()
            "stop" -> controls.stop()
            "position" -> controls.seekTo(value)
            "volume" -> controller?.playbackInfo?.let { controller?.setVolumeTo((value.coerceIn(0, 100) * it.maxVolume / 100).toInt(), 0) }
        }
    }

    companion object {
        /** Of a volume key, in percent. */
        private const val STEP = 5
        /** Milliseconds. */
        private const val SKIP = 10_000L
        /** So long, a press on play or pause waits for an answer of the PC, and so long it counts after the answer. */
        private const val PATIENCE = 3000L
        private const val SETTLING = 1000L
        private const val BACK = "back"
        private const val FORWARD = "forward"

        private fun steps(percent: Int) = (percent.coerceIn(0, 100) + STEP / 2) / STEP

        /** What to show of a player after a press on play or pause. */
        fun wished(said: Player, wish: Wish?, clock: Long) = when {
            wish == null || wish.until <= clock || wish.playing == said.playing -> said
            wish.playing -> said.copy(playing = true, since = clock)
            else -> said.copy(playing = false, position = said.at(clock), since = clock)
        }

        /** Always ends at a full step: from 84 it is 85 or 80. Speakers that are set louder than 100 % do not become quieter by the louder key. */
        fun stepped(volume: Int, louder: Boolean) =
            if (louder) maxOf(volume, minOf(100, (volume / STEP + 1) * STEP)) else (((volume + STEP - 1) / STEP - 1) * STEP).coerceIn(0, 100)
    }
}
