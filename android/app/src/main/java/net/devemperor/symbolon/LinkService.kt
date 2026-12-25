package net.devemperor.symbolon

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import net.devemperor.symbolon.features.Tap
import net.devemperor.symbolon.features.Tool

/**
 * Keeps the connection while the app is not on the screen. Android wants a notification for that, so this only runs if nothing
 * else keeps the app alive, or if somebody wants to see it. See [Hub.keep].
 */
class LinkService : Service() {
    private val hub get() = Hub.of(this)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val type = if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE else 0
        coming = false
        try {
            ServiceCompat.startForeground(this, ID, notification(this), type)
        } catch (_: IllegalStateException) {
            // Android does not allow it at this moment; the next time the app is opened it does
            stopSelf()
            return START_NOT_STICKY
        }
        // in the meantime it is no longer needed
        if (!hub.needsService) {
            stopSelf()
            return START_NOT_STICKY
        }
        running = true
        hub.setService(true)
        return START_STICKY
    }

    override fun onDestroy() {
        running = false
        hub.setService(false)
        super.onDestroy()
    }

    class Boot : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val hub = Hub.of(context)
            if (intent.action == Intent.ACTION_MY_PACKAGE_REPLACED) hub.updates.replaced()
            hub.keep()
        }
    }

    /** Somebody has wiped the notification away, and does not want it back with the next change. */
    class Wiped : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            wiped = true
        }
    }

    companion object {
        private const val ID = 1
        /** Android may also start it again by itself. */
        @Volatile private var running = false
        /** It was asked for and has not begun yet. Android does not forgive if it is stopped in between. */
        @Volatile var coming = false
            private set
        @Volatile private var wiped = false

        fun start(context: Context) {
            if (running || coming) return
            coming = runCatching { ContextCompat.startForegroundService(context, Intent(context, LinkService::class.java)) }.isSuccess
        }

        fun stop(context: Context) {
            if (coming) return
            running = false
            context.stopService(Intent(context, LinkService::class.java))
        }

        fun refresh(context: Context) {
            if (running && !wiped) context.getSystemService(NotificationManager::class.java).notify(ID, notification(context))
        }

        private fun notification(context: Context): Notification {
            val connected = Hub.of(context).links.value.filter { it.connected }.map { it.pc.name }
            val open = PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
            return Notes.builder(context, Notes.CONNECTION)
                .setContentTitle(if (connected.isEmpty()) context.getString(R.string.service_waiting) else context.getString(R.string.service_connected, connected.joinToString()))
                .setContentIntent(open)
                .setDeleteIntent(PendingIntent.getBroadcast(context, 0, Intent(context, Wiped::class.java), PendingIntent.FLAG_IMMUTABLE))
                .setOngoing(true)
                .setShowWhen(false)
                .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_DEFERRED)
                .apply {
                    if (connected.isEmpty()) return@apply
                    addAction(0, context.getString(R.string.send_clipboard), Tap(Tool.SEND_CLIPBOARD).on(context))
                }
                .build()
        }
    }
}

/** The notifications of this app, by channel. */
object Notes {
    const val CONNECTION = "connection"
    const val FILES = "files"
    const val RECEIVED = "received"
    const val RING = "ringing"
    const val PC = "pc"
    const val MEDIA = "media"
    const val CASTS = "casts"
    const val UPDATES = "updates"

    // Android tells what leads to the same screen apart only by these numbers, not by the page it asks for
    const val OPEN_MEDIA = 5
    const val OPEN_SLIDES = 6
    const val OPEN_PERMISSIONS = 7
    const val OPEN_INSTALLER = 8
    const val OPEN_NEWS = 9

    fun createChannels(context: Context) {
        fun channel(id: String, name: Int, importance: Int, change: NotificationChannel.() -> Unit = {}) =
            NotificationChannel(id, context.getString(name), importance).apply(change)
        context.getSystemService(NotificationManager::class.java).createNotificationChannels(listOf(
            channel(CONNECTION, R.string.channel_connection, NotificationManager.IMPORTANCE_LOW) { setShowBadge(false) },
            channel(FILES, R.string.channel_files, NotificationManager.IMPORTANCE_LOW),
            channel(RECEIVED, R.string.channel_received, NotificationManager.IMPORTANCE_HIGH),
            channel(PC, R.string.channel_pc, NotificationManager.IMPORTANCE_DEFAULT),
            channel(MEDIA, R.string.channel_media, NotificationManager.IMPORTANCE_LOW) { setShowBadge(false) },
            channel(UPDATES, R.string.channel_updates, NotificationManager.IMPORTANCE_LOW),
            // makes no sound, but does not lie folded up among the silent ones either: this is where one stops it
            channel(CASTS, R.string.channel_casts, NotificationManager.IMPORTANCE_DEFAULT) {
                setSound(null, null)
                enableVibration(true)
                vibrationPattern = longArrayOf(0)
                setShowBadge(false)
            },
            // the Ringer makes the sound. Without the vibration, Android would take it for a silent one and not show it in full
            channel(RING, R.string.channel_ring, NotificationManager.IMPORTANCE_HIGH) {
                setSound(null, null)
                enableVibration(true)
                vibrationPattern = longArrayOf(0, 700, 300, 700, 300, 700, 300, 700)
            },
        ))
    }

    fun builder(context: Context, channel: String): NotificationCompat.Builder = NotificationCompat.Builder(context, channel)
        .setSmallIcon(R.drawable.ic_notification)
        .setColor(AppIcon.colour(Hub.of(context)))

    fun show(context: Context, tag: String, note: Notification) =
        context.getSystemService(NotificationManager::class.java).notify(tag, 2, note)

    fun cancel(context: Context, tag: String) = context.getSystemService(NotificationManager::class.java).cancel(tag, 2)
}
