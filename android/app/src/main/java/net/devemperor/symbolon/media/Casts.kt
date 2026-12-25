package net.devemperor.symbolon.media

import android.app.AppOpsManager
import android.app.Notification
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.Process
import android.util.Log
import androidx.core.app.NotificationCompat
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import net.devemperor.symbolon.Feature
import net.devemperor.symbolon.Hub
import net.devemperor.symbolon.MainActivity
import net.devemperor.symbolon.Notes
import net.devemperor.symbolon.PcLink
import net.devemperor.symbolon.Permission
import net.devemperor.symbolon.R
import net.devemperor.symbolon.net.Message
import net.devemperor.symbolon.net.SecureSocket
import org.json.JSONObject

/** Something of this phone the PC sees or hears while it lasts. The PC asks for it, and somebody here agrees. */
abstract class Cast(protected val hub: Hub, val pc: PcLink, private val stream: SecureSocket, val request: JSONObject) : MediaSender.Listener {
    enum class Source(val serviceType: Int, val asks: Int, val runs: Int) {
        SCREEN(ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION, R.string.cast_screen_asks, R.string.cast_screen_runs),
        CAMERA(if (Build.VERSION.SDK_INT >= 30) ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA else 0, R.string.cast_camera_asks, R.string.cast_camera_runs),
        MICROPHONE(if (Build.VERSION.SDK_INT >= 30) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0, R.string.cast_microphone_asks, R.string.cast_microphone_runs),
        /** Nobody asks here: whoever has started the helper wants these windows. Android asks for no service either. */
        APP(0, 0, R.string.cast_app_runs),
    }

    abstract val source: Source
    val number = numbers.incrementAndGet()
    protected val context: Context get() = hub.app
    protected val sender = MediaSender(stream, request.optInt("rate", 8_000_000), this)
    private val answer = CompletableFuture<Consent>()
    private val ready = CountDownLatch(1)
    private val finished = CountDownLatch(1)
    @Volatile var agreed = false
        private set
    @Volatile private var ended = false
    val waiting get() = !agreed && !ended

    /** What somebody has said here. For the screen, Android hands over a [token] with it. */
    class Consent(val yes: Boolean, val code: Int = 0, val token: Intent? = null)

    fun answer(consent: Consent) = answer.complete(consent).let { }
    fun serviceRuns() = ready.countDown()

    /** From the question to the end. Blocks. */
    fun run() {
        sender.listen()
        try {
            hub.casts.ask(this)
            val consent = try { answer.get(2, TimeUnit.MINUTES) } catch (_: TimeoutException) { Consent(false) }
            if (ended) return
            if (!consent.yes) return refuse("refused")
            agreed = true
            // Android only hands out screen, camera and microphone to a service that shows a notification
            if (!hub.casts.begins(this) || !ready.await(8, TimeUnit.SECONDS)) return refuse("background")
            stream.writeMessage(Message(JSONObject().put("ok", true)))
            sender.begin()
            begin(consent)
            finished.await()
        } catch (e: Exception) {
            Log.w("Symbolon", "Cast failed", e)
            sender.end("failed")
            // the connection is closed right after this, and the reason should still get through
            finished.await(3, TimeUnit.SECONDS)
        } finally {
            ended = true
            release()
            hub.casts.ended(this)
        }
    }

    /** Before the start, the answer is a message, and after it a packet. */
    private fun refuse(reason: String) {
        runCatching { stream.writeMessage(Message(JSONObject().put("ok", false).put("error", reason))) }
        sender.end(reason, false)
    }

    fun end(reason: String) {
        if (agreed) sender.end(reason) else answer(Consent(false))
    }

    protected abstract fun begin(consent: Consent)
    protected abstract fun release()

    override fun over(reason: String?) {
        ended = true
        answer(Consent(false))
        finished.countDown()
    }

    override fun wantKey() {}
    override fun rate(bits: Int) {}
    override fun change(what: JSONObject) {}

    private companion object { val numbers = AtomicInteger() }
}

class Casts(hub: Hub) : Feature(hub) {
    /** Everything that is asked for or running. */
    val all = MutableStateFlow<List<Cast>>(emptyList())
    private val awake = context.getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "symbolon:cast").apply { setReferenceCounted(false) }
    private val wifi = context.getSystemService(WifiManager::class.java).createWifiLock(WifiManager.WIFI_MODE_FULL_LOW_LATENCY, "symbolon:cast").apply { setReferenceCounted(false) }

    override fun start() = Quiet.restore(context)

    override fun serveStream(pc: PcLink, request: Message, stream: SecureSocket): Boolean {
        val cast = when (request.text("kind")) {
            "screen" -> ScreenCast(hub, pc, stream, request.body)
            "camera" -> CameraCast(hub, pc, stream, request.body)
            "microphone" -> MicrophoneCast(hub, pc, stream, request.body)
            "app" -> AppCast(hub, pc, stream, request.body)
            else -> return false
        }
        val window = cast is AppCast
        val problem = if (window) AppCast.problem(hub, request.body) else if (hub.settings.value.casts) null else "off"
        if (problem != null) {
            stream.writeMessage(Message(JSONObject().put("ok", false).put("error", problem)))
            return true
        }
        // a new one takes the place of an old one that may not have noticed yet that it is over
        if (!window) all.value.filter { it.source == cast.source }.forEach { it.end("replaced") }
        else all.value.filterIsInstance<AppCast>().let { open -> (open.filter { it.app == (cast as AppCast).app } + open.dropLast(AppCast.AT_ONCE - 1)).distinct() }.forEach { it.end("replaced") }
        all.update { it + cast }
        cast.run()
        return true
    }

    override fun disconnected(pc: PcLink) = all.value.filter { it.pc == pc && it.waiting }.forEach { it.end("lost") }

    // --- begun on this phone --------------------------------------------------------------------------------

    /** What somebody has just switched on here, until the PC asks for it. */
    val offered = MutableStateFlow<Set<Cast.Source>>(emptySet())
    private val patience = Handler(Looper.getMainLooper())

    /** The permission of Android has to be there already. */
    fun offer(pc: PcLink, source: Cast.Source) {
        offered.update { it + source }
        pc.send("cast-offer", JSONObject().put("kind", source.name.lowercase()))
        patience.postDelayed({ offered.update { it - source } }, 10_000)
    }

    /** The one that is running. */
    val camera get() = all.value.firstNotNullOfOrNull { cast -> (cast as? CameraCast)?.takeIf { it.agreed } }

    fun find(number: Int) = all.value.find { it.number == number }

    /** Shows the question. Android lets an app come to the front only under certain conditions, otherwise a notification leads to it. */
    fun ask(cast: Cast) {
        if (cast.source == Cast.Source.APP) return cast.answer(Cast.Consent(true))
        if (cast.source in offered.value && hub.visible) {
            offered.update { it - cast.source }
            return cast.answer(Cast.Consent(true))
        }
        val intent = CastActivity.intent(context, cast)
        val mayAppear = hub.visible || Permission.OVERLAY.granted(context) || hub.phoneControl.service != null
        if (mayAppear) runCatching { context.startActivity(intent) }
        else Notes.show(context, tag(cast), Notes.builder(context, Notes.RECEIVED)
            .setContentTitle(context.getString(cast.source.asks, cast.pc.pc.name))
            .setContentText(context.getString(R.string.cast_tap))
            .setContentIntent(PendingIntent.getActivity(context, cast.number, intent, PendingIntent.FLAG_IMMUTABLE))
            .setPriority(NotificationCompat.PRIORITY_HIGH).setAutoCancel(true).setTimeoutAfter(120_000).build())
    }

    private fun tag(cast: Cast) = "cast-${cast.number}"

    /** False if Android does not allow it at the moment. */
    fun begins(cast: Cast): Boolean {
        Notes.cancel(context, tag(cast))
        all.update { it.toList() }
        if (cast.source == Cast.Source.APP) cast.serviceRuns()
        return keepGoing()
    }

    fun ended(cast: Cast) {
        Notes.cancel(context, tag(cast))
        all.update { it - cast }
        keepGoing()
    }

    /** What runs goes on while the app is not on the screen, and a notification says so. */
    fun keepGoing(): Boolean {
        val running = all.value.filter { it.agreed }
        val windows = running.any { it.source == Cast.Source.APP }
        val others = running.any { it.source != Cast.Source.APP } || hub.pcScreen.source != null
        if (windows || others) {
            awake.acquire(12 * 60 * 60 * 1000L)
            wifi.acquire()
        } else {
            if (awake.isHeld) awake.release()
            if (wifi.isHeld) wifi.release()
        }
        // the notification of the service says it all, and without the service there is still one for the windows
        if (windows && !others) Notes.show(context, WINDOWS, notification()) else Notes.cancel(context, WINDOWS)
        if (others) return CastService.start(context)
        CastService.stop(context)
        return true
    }

    // Two functions on purpose: with one that takes null for "all", R8 9.4.24 leaves out the call that passes the null
    fun stop(source: Cast.Source) = all.value.filter { it.source == source }.forEach { it.end("stopped") }
    fun stopAll() = all.value.forEach { it.end("stopped") }
    /** Those that ask each time. */
    fun stopAsked() = all.value.filter { it.source != Cast.Source.APP }.forEach { it.end("stopped") }

    fun notification(): Notification {
        val running = all.value.filter { it.agreed }.map { context.getString(it.source.runs, it.pc.pc.name) }.distinct() + listOfNotNull(hub.pcScreen.source?.let { context.getString(R.string.pc_sound_plays, it.pc.name) })
        val stop = PendingIntent.getBroadcast(context, 0, Intent(context, Stop::class.java), PendingIntent.FLAG_IMMUTABLE)
        val open = PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        return Notes.builder(context, Notes.CASTS).setGroup("casts").setOnlyAlertOnce(true)
            .setContentTitle(running.joinToString().ifEmpty { context.getString(R.string.app_name) })
            .setContentIntent(open).setOngoing(true).setShowWhen(false)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .addAction(0, context.getString(R.string.cast_stop), stop)
            .build()
    }

    companion object {
        private const val WINDOWS = "windows"

        /** Android does not ask any more whether this app may show the screen, because the helper has told it so. */
        fun unasked(context: Context) =
            context.getSystemService(AppOpsManager::class.java).unsafeCheckOpNoThrow("android:project_media", Process.myUid(), context.packageName) == AppOpsManager.MODE_ALLOWED
    }

    class Stop : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val hub = Hub.of(context)
            hub.casts.stopAll()
            hub.pcScreen.silence()
        }
    }
}
