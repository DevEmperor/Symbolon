package net.devemperor.symbolon.features

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.NotificationCompat
import androidx.core.content.edit
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.MutableStateFlow
import net.devemperor.symbolon.Feature
import net.devemperor.symbolon.Hub
import net.devemperor.symbolon.Notes
import net.devemperor.symbolon.PcLink
import net.devemperor.symbolon.R
import net.devemperor.symbolon.net.Message
import net.devemperor.symbolon.ui.Bars
import net.devemperor.symbolon.ui.SymbolonTheme
import org.json.JSONObject

/** Rings loudly, also when the phone is set to silent, and lets the light blink. */
class Ringer(hub: Hub) : Feature(hub) {
    /** The PC that is looking for this phone. */
    val lookedForBy = MutableStateFlow<String?>(null)

    private val main = Handler(Looper.getMainLooper())
    private val audio = context.getSystemService(AudioManager::class.java)
    private val camera = context.getSystemService(CameraManager::class.java)
    private var player: MediaPlayer? = null
    private var volumeBefore = 0
    private var lit = false

    private val blink = object : Runnable {
        override fun run() {
            lit = !lit
            light(lit)
            main.postDelayed(this, 450)
        }
    }

    /** Whoever was looking may have found it, or have given up without a word. */
    private val limit = Runnable { end() }

    /** If the app ended while it rang, the alarm clock would stay at full volume. */
    override fun start() {
        val before = hub.store.getInt(VOLUME, -1)
        if (before >= 0 && player == null) giveBack(before)
    }

    private fun giveBack(volume: Int) {
        runCatching { audio.setStreamVolume(AudioManager.STREAM_ALARM, volume, 0) }
        hub.store.edit { remove(VOLUME) }
    }

    private fun light(on: Boolean) = runCatching {
        val id = camera.cameraIdList.first { camera.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true }
        camera.setTorchMode(id, on)
    }

    override fun received(pc: PcLink, message: Message): Boolean {
        if (message.type != "ring") return false
        val on = message.body.optBoolean("on")
        main.post { if (on) begin(pc.pc.name) else end() }
        return true
    }

    private fun begin(pcName: String) {
        if (player != null) return
        lookedForBy.value = pcName
        volumeBefore = audio.getStreamVolume(AudioManager.STREAM_ALARM)
        hub.store.edit { putInt(VOLUME, volumeBefore) }
        main.postDelayed(limit, 5 * 60_000)
        runCatching { audio.setStreamVolume(AudioManager.STREAM_ALARM, audio.getStreamMaxVolume(AudioManager.STREAM_ALARM), 0) }
        val sound = RingtoneManager.getActualDefaultRingtoneUri(context, RingtoneManager.TYPE_RINGTONE)
            ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
        player = runCatching {
            MediaPlayer().apply {
                setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
                setDataSource(context, sound)
                isLooping = true
                prepare()
                start()
            }
        }.getOrElse { MediaPlayer() }
        main.post(blink)

        val stop = PendingIntent.getBroadcast(context, 0, Intent(context, Stop::class.java), PendingIntent.FLAG_IMMUTABLE)
        val page = Intent(context, RingActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val screen = PendingIntent.getActivity(context, 0, page, PendingIntent.FLAG_IMMUTABLE)
        // since Android 14, a notification alone only brings up a whole page for clocks and phone apps
        val shown = (hub.visible || android.provider.Settings.canDrawOverlays(context)) && runCatching { context.startActivity(page) }.isSuccess
        Notes.show(context, "ring", Notes.builder(context, Notes.RING)
            .setContentTitle(context.getString(R.string.ring_title, pcName))
            .setContentText(context.getString(R.string.ring_text))
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setOngoing(true)
            .setSilent(shown)   // the page is there already, no need to pop up over it
            .setContentIntent(stop)
            .setFullScreenIntent(screen, true)
            .addAction(0, context.getString(R.string.ring_stop), stop)
            .build())
        hub.broadcast("ringing", JSONObject().put("on", true))
    }

    fun end(): Unit = main.post {
        val player = player ?: return@post
        this.player = null
        lookedForBy.value = null
        runCatching { player.release() }
        main.removeCallbacks(blink)
        main.removeCallbacks(limit)
        light(false)
        giveBack(volumeBefore)
        Notes.cancel(context, "ring")
        hub.broadcast("ringing", JSONObject().put("on", false))
    }.let { }

    private companion object {
        const val VOLUME = "alarmVolumeBefore"
    }

    class Stop : android.content.BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = Hub.of(context).ringer.end()
    }
}

class RingActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setShowWhenLocked(true)
        setTurnScreenOn(true)
        enableEdgeToEdge(SystemBarStyle.dark(Color.TRANSPARENT), SystemBarStyle.dark(Color.TRANSPARENT))
        val ringer = Hub.of(this).ringer
        setContent {
            val name by ringer.lookedForBy.collectAsStateWithLifecycle()
            LaunchedEffect(name) { if (name == null) finish() }
            SymbolonTheme {
                Bars()
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    Column(Modifier.fillMaxSize().safeDrawingPadding().padding(28.dp), Arrangement.Center, Alignment.CenterHorizontally) {
                        Text(stringResource(R.string.ring_title, name.orEmpty()), fontSize = 26.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center, lineHeight = 34.sp)
                        Spacer(Modifier.height(32.dp))
                        Button(onClick = { ringer.end() }, Modifier.height(60.dp)) {
                            Text(stringResource(R.string.ring_stop), fontSize = 18.sp, modifier = Modifier.padding(horizontal = 12.dp))
                        }
                    }
                }
            }
        }
    }
}
