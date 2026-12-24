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
        val hub = Hub.of(this)
        val casts = hub.casts
        val running = casts.all.value.filter { it.agreed }
        val plays = hub.pcScreen.source != null
        val types = running.fold(if (plays) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK else 0) { types, cast -> types or cast.source.serviceType }
        try {
            ServiceCompat.startForeground(this, ID, casts.notification(), types)
            running.forEach { it.serviceRuns() }
        } catch (_: RuntimeException) {
            // not allowed at this moment. The cast notices that nothing comes and tells the PC
        }
        if (running.isEmpty() && !plays) stopSelf()
        // what Android has given is gone after an end, so there is nothing to go on with
        return START_NOT_STICKY
    }

    companion object {
        private const val ID = 3

        fun start(context: Context) = runCatching { ContextCompat.startForegroundService(context, Intent(context, CastService::class.java)) }.isSuccess
        fun stop(context: Context) { context.stopService(Intent(context, CastService::class.java)) }
    }
}
