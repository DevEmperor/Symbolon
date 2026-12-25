package net.devemperor.symbolon.media

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import net.devemperor.symbolon.Hub

/** Android only lets an app use the screen, the camera and the microphone in the background while such a service shows it. */
class CastService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        current = this
        if (!show()) stopSelf()
        // what Android has given is gone after an end, so there is nothing to go on with
        return START_NOT_STICKY
    }

    /** False if there is nothing to be here for. */
    private fun show(): Boolean {
        val hub = Hub.of(this)
        val casts = hub.casts
        val held = casts.held()
        val plays = hub.pcScreen.source != null
        val types = held.fold(if (plays) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK else 0) { types, cast -> types or cast.source.serviceType }
        try {
            ServiceCompat.startForeground(this, ID, casts.notification(), types)
            held.forEach { it.serviceRuns() }
        } catch (_: RuntimeException) {
            // not allowed at this moment. The cast notices that nothing comes and tells the PC
        }
        return held.isNotEmpty() || plays
    }

    override fun onDestroy() {
        if (current === this) current = null
        super.onDestroy()
    }

    companion object {
        private const val ID = 3
        /** The one that runs. Android does not let an app start one in the background, but one that is there may change. */
        @Volatile private var current: CastService? = null

        fun start(context: Context): Boolean {
            current?.let { return it.show() }
            return runCatching { ContextCompat.startForegroundService(context, Intent(context, CastService::class.java)) }.isSuccess
        }

        fun stop(context: Context) {
            current = null
            context.stopService(Intent(context, CastService::class.java))
        }
    }
}
