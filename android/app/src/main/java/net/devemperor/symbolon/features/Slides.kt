package net.devemperor.symbolon.features

import android.app.Notification
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.media.MediaMetadata
import android.media.VolumeProvider
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import kotlinx.coroutines.flow.MutableStateFlow
import net.devemperor.symbolon.Feature
import net.devemperor.symbolon.Hub
import net.devemperor.symbolon.MainActivity
import net.devemperor.symbolon.Notes
import net.devemperor.symbolon.PcLink
import net.devemperor.symbolon.R
import org.json.JSONObject

/**
 * A talk with the phone in the hand or in the pocket: the volume keys turn the slides. Android gives them to an app only
 * while it is being looked at, or if it plays something. That is why this says that it plays the slides.
 */
class Slides(hub: Hub) : Feature(hub) {
    /** The id of the PC with the slides. */
    val pc = MutableStateFlow<String?>(null)

    private val main = Handler(Looper.getMainLooper())
    private var session: MediaSession? = null
    private var lastTurn = 0L

    fun begin(link: PcLink) = main.post {
        pc.value = link.id
        hub.media.showSession()
        show(link)
    }.let { }

    fun end() = main.post {
        pc.value = null
        session?.release()
        session = null
        Notes.cancel(context, "slides")
        hub.media.showSession()
    }.let { }

    override fun stop() = end()

    fun turn(next: Boolean) {
        hub.link(pc.value)?.send("slide", JSONObject().put("next", next))
    }

    /** One press is one slide, however long the key is held. */
    private fun key(direction: Int) {
        val now = SystemClock.elapsedRealtime()
        if (direction != 0 && now - lastTurn > 350) turn(direction > 0)
        lastTurn = if (direction == 0) 0 else now
    }

    private fun show(link: PcLink) {
        val session = session ?: MediaSession(context, "Symbolon slides").also { session = it }
        session.setCallback(object : MediaSession.Callback() {
            override fun onSkipToNext() = turn(true)
            override fun onSkipToPrevious() = turn(false)
            override fun onCustomAction(action: String, extras: Bundle?) = end()
        }, main)
        session.setMetadata(MediaMetadata.Builder()
            .putString(MediaMetadata.METADATA_KEY_TITLE, context.getString(R.string.remote_slides))
            .putString(MediaMetadata.METADATA_KEY_ARTIST, context.getString(R.string.slides_keys))
            .build())
        session.setPlaybackState(PlaybackState.Builder()
            .setActions(PlaybackState.ACTION_SKIP_TO_NEXT or PlaybackState.ACTION_SKIP_TO_PREVIOUS)
            .addCustomAction("end", context.getString(R.string.slides_end), R.drawable.ic_close)
            .setState(PlaybackState.STATE_PLAYING, PlaybackState.PLAYBACK_POSITION_UNKNOWN, 1f)
            .build())
        session.setPlaybackToRemote(object : VolumeProvider(VOLUME_CONTROL_RELATIVE, 100, 50) {
            override fun onAdjustVolume(direction: Int) = key(direction)
        })
        session.isActive = true

        fun action(icon: Int, name: Int, what: String) = Notification.Action.Builder(
            Icon.createWithResource(context, icon), context.getString(name),
            PendingIntent.getBroadcast(context, what.hashCode(), Intent(context, Button::class.java).putExtra("action", what), PendingIntent.FLAG_IMMUTABLE),
        ).build()
        Notes.show(context, "slides", Notification.Builder(context, Notes.MEDIA)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(context.getString(R.string.remote_slides))
            .setContentText(context.getString(R.string.slides_keys))
            .setSubText(link.pc.name)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setOngoing(true)
            .setShowWhen(false)
            .setContentIntent(PendingIntent.getActivity(context, Notes.OPEN_SLIDES, Intent(context, MainActivity::class.java).putExtra("tab", "REMOTE"), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            .addAction(action(R.drawable.ic_previous, R.string.slides_back, "back"))
            .addAction(action(R.drawable.ic_next, R.string.slides_next, "next"))
            .addAction(action(R.drawable.ic_close, R.string.slides_end, "end"))
            .setStyle(Notification.MediaStyle().setMediaSession(session.sessionToken).setShowActionsInCompactView(0, 1, 2))
            .build())
    }

    class Button : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = with(Hub.of(context).slides) {
            if (intent.getStringExtra("action") == "end") end() else turn(intent.getStringExtra("action") == "next")
        }
    }
}
