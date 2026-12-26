package net.devemperor.symbolon

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings as SystemSettings
import androidx.core.content.edit
import java.net.DatagramPacket
import java.net.DatagramSocket
import kotlin.concurrent.thread
import kotlin.math.abs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import net.devemperor.symbolon.features.Apps
import net.devemperor.symbolon.features.CallLog
import net.devemperor.symbolon.features.Calls
import net.devemperor.symbolon.features.Clipboards
import net.devemperor.symbolon.features.Controls
import net.devemperor.symbolon.features.Copies
import net.devemperor.symbolon.features.Files
import net.devemperor.symbolon.features.Helper
import net.devemperor.symbolon.features.Internet
import net.devemperor.symbolon.features.Media
import net.devemperor.symbolon.features.Messages
import net.devemperor.symbolon.features.Notes
import net.devemperor.symbolon.features.Notifications
import net.devemperor.symbolon.features.PcControl
import net.devemperor.symbolon.features.Outbox
import net.devemperor.symbolon.features.PcFiles
import net.devemperor.symbolon.features.PcStatus
import net.devemperor.symbolon.features.PhoneControl
import net.devemperor.symbolon.features.Photos
import net.devemperor.symbolon.features.Ringer
import net.devemperor.symbolon.features.Sharing
import net.devemperor.symbolon.features.Sims
import net.devemperor.symbolon.features.Slides
import net.devemperor.symbolon.features.SpeedTest
import net.devemperor.symbolon.features.Status
import net.devemperor.symbolon.features.Terminals
import net.devemperor.symbolon.features.Updates
import net.devemperor.symbolon.features.Widgets
import net.devemperor.symbolon.media.Cast
import net.devemperor.symbolon.media.Casts
import net.devemperor.symbolon.media.PcScreen
import net.devemperor.symbolon.net.Crypto
import net.devemperor.symbolon.net.Door
import net.devemperor.symbolon.net.Far
import net.devemperor.symbolon.net.LocalNetwork
import net.devemperor.symbolon.net.Message
import net.devemperor.symbolon.net.Pc
import net.devemperor.symbolon.net.SecureSocket
import net.devemperor.symbolon.net.Wire
import net.devemperor.symbolon.net.fromHex
import net.devemperor.symbolon.net.toHex
import net.devemperor.symbolon.net.take
import org.json.JSONArray
import org.json.JSONObject

/** One thing phone and PC do together. Its functions are called from the threads of the connections. */
abstract class Feature(protected val hub: Hub) {
    protected val context: Context get() = hub.app

    open fun start() {}
    open fun stop() {}

    /** Somebody looks at the app: permissions and the like may have changed. */
    open fun appeared() {}
    open fun connected(pc: PcLink) {}
    open fun disconnected(pc: PcLink) {}

    /** True if the message was for this one. */
    open fun received(pc: PcLink, message: Message) = false
    open fun serveStream(pc: PcLink, request: Message, stream: SecureSocket) = false
}

/** What lives as long as the app does, with or without a screen: the paired PCs and everything that talks to them. */
class Hub(val app: Application) {
    val store: SharedPreferences = app.getSharedPreferences("symbolon", Context.MODE_PRIVATE)
    val phoneId: ByteArray = store.getString("phoneId", null)?.fromHex()
        ?: Crypto.randomBytes(16).also { store.edit { putString("phoneId", it.toHex()) } }
    val network = LocalNetwork(app, Far(app, store))
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val settings = MutableStateFlow(Settings.load(store))
    /** The paired PCs, the one that is used first. */
    val pcs = MutableStateFlow(loadPcs())
    val links = MutableStateFlow(pcs.value.map { PcLink(this, it) })

    private val status = Status(this)
    val pcStatus = PcStatus(this)
    val clipboards = Clipboards(this)
    val sharing = Sharing(this)
    val outbox = Outbox(this)
    val ringer = Ringer(this)
    val notifications = Notifications(this)
    val calls = Calls(this)
    val sims = Sims(this)
    val messages = Messages(this)
    val slides = Slides(this)
    val media = Media(this)
    val pcFiles = PcFiles(this)
    val pcControl = PcControl(this)
    val phoneControl = PhoneControl(this)
    val terminals = Terminals(this)
    val controls = Controls(this)
    val casts = Casts(this)
    val pcScreen = PcScreen(this)
    val photos = Photos(this)
    val notes = Notes(this)
    val speed = SpeedTest(this)
    val apps = Apps(this)
    val helper = Helper(this)
    val updates = Updates(this)
    val internet = Internet(this)
    private val features = listOf(
        status, pcStatus, clipboards, sharing, outbox, ringer, notifications, calls, CallLog(this), messages, slides, media, Files(this), pcControl, phoneControl, terminals, controls, casts, pcScreen,
        apps, photos, notes, speed, sims, Copies(this), helper, updates, internet,
    )

    val lock = AppLock(this)

    private val power = app.getSystemService(PowerManager::class.java)
    val awake get() = visible || power.isInteractive

    /** The screens of this app that are being shown. */
    private val screens = HashSet<Any>()
    val visible get() = synchronized(screens) { screens.isNotEmpty() }
    private var serviceRunning = false
    private var running = false
    private var listener: DatagramSocket? = null

    val phoneName: String
        get() = SystemSettings.Global.getString(app.contentResolver, SystemSettings.Global.DEVICE_NAME) ?: Build.MODEL

    init {
        network.watch({ if (running) links.value.forEach { it.wake() } }) { taken ->
            // while the app is on the screen, or if Android lets it be an exception, this never happens
            if (!taken) links.value.forEach { it.wake() } else if (running && stays && !Permission.BATTERY.granted(app)) setHeld(true)
        }
        network.onCleared = { id -> links.value.filter { it.id == id }.forEach(PcLink::probe) }
        network.far.relays = { Door.relays(links.value.mapNotNull { it.pc.door }) }
        notifications.onListening = {
            media.listening(it != null)
            bound = it != null
            keep()
        }
    }

    // --- running or not -------------------------------------------------------------------------------------

    fun appeared(screen: Any) {
        synchronized(screens) { screens += screen }
        linger(false)
        lock.came()
        keep()
        links.value.forEach { it.wake() }
        look()
        // the user may come back from the system settings
        if (held.value && Permission.BATTERY.granted(app)) setHeld(false)
        tellPermissions()
        features.forEach { it.appeared() }
    }

    private var looking: Job? = null

    /** While somebody looks at the app, every PC is asked every few seconds whether it is still there. */
    @Synchronized
    private fun look() {
        if (looking != null) return
        looking = scope.launch {
            while (visible) {
                links.value.forEach(PcLink::probe)
                delay(3000)
            }
            synchronized(this@Hub) { looking = null }
            // it may have come back at this very moment
            if (visible) look()
        }
    }

    /** The screen of the phone goes on: what was lost is looked for at once, and a connection that only seems to be there is found out. */
    fun roused() {
        if (!running || visible) return
        links.value.forEach { it.wake() }
        scope.launch {
            repeat(4) {
                links.value.forEach(PcLink::probe)
                delay(3000)
            }
        }
    }

    /** Android has taken the network away from this app to save power, until somebody has seen that. */
    val held = MutableStateFlow(store.getBoolean("held", false))

    fun setHeld(on: Boolean) {
        held.value = on
        store.edit { putBoolean("held", on) }
    }

    fun disappeared(screen: Any) {
        val last = synchronized(screens) { screens.remove(screen) && screens.isEmpty() }
        if (last) {
            linger(true)
            lock.left()
            // the ways into the share sheet belong to the way into the app
            scope.launch { if (AppIcon.fit(this@Hub)) links.value.forEach(sharing::offer) }
        }
        update()
    }

    /**
     * Whether PCs are reached over the internet at the moment. It keeps the radio of the phone awake, so somebody has to look at the app
     * for that, or has just done so, or something is still running. Unless it is wanted all the time.
     */
    val roams get() = settings.value.far && network.far.possible && (visible || lingering != null || settings.value.farAlways)
    @Volatile private var lingering: Job? = null

    private fun linger(on: Boolean): Unit = synchronized(screens) {
        lingering?.cancel()
        lingering = if (!on || !settings.value.far) null else scope.launch {
            delay(LINGER)
            while (links.value.any { it.busy } || casts.all.value.isNotEmpty()) delay(5000)
            synchronized(screens) { if (screens.isEmpty()) lingering = null }
            if (!roams) links.value.forEach(PcLink::retreat)
        }
    }

    /** For how long somebody waits for a connection before the app says that there is none, in milliseconds. */
    val patience get() = if (roams) 12_000L else 6_000L

    fun setService(on: Boolean) {
        serviceRunning = on
        update()
    }

    /** Android hands the notifications of the phone to this app, and lets it run for that. */
    @Volatile private var bound = false
    private val stays get() = settings.value.background && links.value.any { !it.pc.apart }
    /** Otherwise only a service with a notification of its own keeps an app alive that is not on the screen. */
    val needsService get() = stays && (!bound || settings.value.statusNote)

    /** Sees to it that the connection stays while the app is not on the screen, if that is wanted, and without a notification if possible. */
    fun keep() {
        if (needsService) LinkService.start(app) else LinkService.stop(app)
        update()
    }

    @Synchronized
    private fun update() {
        val wanted = visible || serviceRunning || bound && stays
        // a service that is about to begin takes over without a gap, and calls this again if it could not
        if (wanted == running || !wanted && LinkService.coming) return
        running = wanted
        if (wanted) {
            features.forEach { it.start() }
            links.value.forEach { it.start() }
            listen()
            freezing = scope.launch { noticeFreezing() }
        } else {
            freezing?.cancel()
            links.value.forEach { it.stop() }
            features.forEach { it.stop() }
            listener?.close()
            listener = null
        }
    }

    private var freezing: Job? = null

    /**
     * Some phones, Samsung's among them, simply stop an app that is not on the screen, and do not tell it. It shows afterwards: the processor
     * was awake for longer than this has waited. Time in which the whole phone sleeps counts for neither.
     */
    private suspend fun noticeFreezing() {
        while (true) {
            val before = SystemClock.uptimeMillis()
            delay(FREEZE_LOOK)
            if (SystemClock.uptimeMillis() - before > FREEZE_LOOK + FREEZE && stays && !Permission.BATTERY.granted(app)) setHeld(true)
        }
    }

    /** A PC that has just been switched on knocks here, so that nobody has to wait for the next try. */
    private fun listen() {
        val socket = runCatching { DatagramSocket(Wire.PORT) }.getOrNull() ?: return
        listener = socket
        val knocks = HashMap<String, Long>()
        thread(name = "knock") {
            val buffer = ByteArray(256)
            while (!socket.isClosed) {
                val packet = DatagramPacket(buffer, buffer.size)
                runCatching { socket.receive(packet) }.onFailure { return@thread }
                val content = Wire.open(buffer, packet.length, Wire.KNOCK) ?: continue
                if (packet.length != 4 + 16 + 8 + 8 + 32) continue
                val link = content.take(16).toHex().let { id -> links.value.find { it.id == id } } ?: continue
                val time = content.getLong()
                val signed = buffer.copyOf(packet.length - 32)
                val mac = buffer.copyOfRange(packet.length - 32, packet.length)
                if (!Crypto.same(mac, Crypto.hmac(link.pc.key.fromHex(), "knock".toByteArray(), signed))) continue
                // somebody may have recorded an earlier one. The PC knocks a few times within the same second
                val last = knocks[link.id] ?: 0
                if (time < last || abs(System.currentTimeMillis() / 1000 - time) > 600) continue
                knocks[link.id] = time
                link.wake(packet.address.hostAddress)
            }
        }
    }

    // --- PCs ------------------------------------------------------------------------------------------------

    /** Uses this PC from now on, whether it is new or known. */
    @Synchronized
    fun use(pc: Pc): PcLink {
        val known = links.value.find { it.id == pc.id }
        val link = if (known != null && known.pc.key == pc.key) {
            // the search says where it is, which is only believed once the connection has worked there
            known.also {
                it.part(false)
                it.wake(pc.address)
            }
        } else {
            known?.end()
            internet.welcome(pc.id)
            // paired once more: what was chosen for it here stays
            PcLink(this, if (known == null) pc else pc.copy(far = known.pc.far, name = if (known.pc.ownName.isEmpty()) pc.name else known.pc.name, ownName = if (known.pc.ownName.isEmpty()) "" else pc.name))
        }
        links.update { list -> listOf(link) + list.filter { it.id != pc.id } }
        savePcs()
        if (running) link.start()
        keep()
        return link
    }

    fun link(id: String?) = links.value.find { it.id == id }

    /** The PCs that have disconnected this phone by hand. */
    val refused = MutableStateFlow<Set<String>>(emptySet())

    /** Disconnects a PC by hand, or connects it again. */
    @Synchronized
    fun part(link: PcLink, apart: Boolean) {
        link.part(apart)
        if (!apart && running) link.start()
        keep()
    }

    @Synchronized
    fun remove(link: PcLink) {
        link.end()
        links.update { it - link }
        refused.update { it - link.id }
        store.edit { remove("commands ${link.id}") }
        sharing.forget(link.id)
        outbox.forget(link.id)
        terminals.forget(link.id)
        internet.forget(link.id)
        if (slides.pc.value == link.id) slides.end()
        savePcs()
        keep()
    }

    /** A PC has another address or name. */
    fun changed() = savePcs()

    private fun loadPcs(): List<Pc> = runCatching {
        val list = JSONArray(store.getString("pcs", "[]"))
        (0 until list.length()).map { list.getJSONObject(it) }.map {
            Pc(it.getString("id"), it.getString("name"), it.getString("address"), it.getString("key"), it.optString("macs").split(' ').filter(String::isNotEmpty),
                it.optBoolean("apart"), it.optString("far"), it.optString("ownName"),
                it.optJSONObject("door")?.run { Door.of(optString("id"), optString("relay"), optString("relays")) }, it.optString("home"))
        }
    }.getOrDefault(emptyList())

    private fun savePcs() {
        val list = JSONArray()
        pcs.value = links.value.map { it.pc }
        for (pc in pcs.value) with(pc) {
            list.put(JSONObject().put("id", id).put("name", name).put("address", address).put("key", key).put("macs", macs.joinToString(" "))
                .put("apart", apart).put("far", far).put("ownName", ownName).put("home", home)
                .put("door", door?.run { JSONObject().put("id", id).put("relay", relay).put("relays", relays) }))
        }
        store.edit { putString("pcs", list.toString()) }
        Widgets.refresh(app)
    }

    // --- messages -------------------------------------------------------------------------------------------

    fun connected(link: PcLink) {
        link.send("hello", JSONObject().put("name", phoneName).put("model", Build.MODEL).put("version", BuildConfig.VERSION_NAME))
        tellPermissions(link)
        features.forEach { it.connected(link) }
        LinkService.refresh(app)
        Widgets.refresh(app)
    }

    fun disconnected(link: PcLink) {
        features.forEach { it.disconnected(link) }
        LinkService.refresh(app)
        Widgets.refresh(app)
    }

    fun received(link: PcLink, message: Message) {
        features.any { it.received(link, message) }
    }

    fun serveStream(link: PcLink, request: Message, stream: SecureSocket) {
        features.any { it.serveStream(link, request, stream) }
    }

    fun broadcast(type: String, body: JSONObject = JSONObject(), blob: ByteArray = ByteArray(0)) {
        for (link in links.value) if (link.connected) link.send(type, JSONObject(body.toString()), blob)
    }

    private var told: Map<String, String>? = null

    /** What the PC can count on, and if not, whether the user has switched it off here or Android does not permit it. */
    fun tellPermissions(link: PcLink? = null) {
        val s = settings.value
        val off = mapOf(
            Permission.NOTIFICATIONS to !s.notifications, Permission.CALLS to !s.calls, Permission.SMS to !s.messages,
            Permission.FILES to !s.browsing, Permission.CONTROL to !s.control,
        )
        val can = Permission.entries.associate { it.key to if (off[it] == true) "off" else if (it.granted(app)) "yes" else "permission" } +
            // for these, somebody agrees each time, except for the screen if the helper was here once
            ("casts" to if (s.casts) "yes" else "off") + ("screen-asks" to if (!s.screenAtOnce) "chosen" else if (Casts.unasked(app)) "no" else "yes") + ("apps" to if (s.apps) "yes" else "off") +
            // these need the helper that a PC starts. "gone" is one that was there before
            ("helper" to if (helper.running.value != null) "yes" else if (helper.known) "gone" else "none") + ("windows" to if (s.windows) "yes" else "off") +
            ("helper-ends" to if (helper.stays.value == false) "yes" else "no") + ("helper-wireless" to when (helper.fromAfar) { null -> "none"; true -> "yes"; false -> "no" }) +
            ("dark" to if (helper.can("dark")) "yes" else "none") + ("windowSound" to if (helper.can("sound")) "yes" else "none")
        if (link == null && can == told) return
        told = can
        for (to in link?.let(::listOf) ?: links.value) to.send("can", JSONObject(can))
    }

    fun permissionsChanged() {
        tellPermissions()
        features.forEach { it.appeared() }
    }

    fun change(settings: Settings) {
        val before = this.settings.value
        this.settings.value = settings
        settings.save(store)
        if (before.background != settings.background || before.statusNote != settings.statusNote) keep()
        if (before.far != settings.far) {
            internet.switched()
            if (settings.far) links.value.forEach { it.wake() } else scope.launch {
                // the PC hears of it first
                delay(500)
                if (!roams) links.value.forEach(PcLink::retreat)
            }
        }
        // the PC must not go on showing what has just been switched off
        tellPermissions()
        if (before.lock != settings.lock) lock.switched()
        if (before.lock != settings.lock || before.theme != settings.theme || before.ownTint != settings.ownTint) Widgets.refresh(app)
        if (before.battery != settings.battery) status.switched()
        if (before.switches != settings.switches) controls.switched()
        if (before.casts && !settings.casts) casts.stopAsked()
        if (before.screenAtOnce != settings.screenAtOnce) helper.screenAtOnce()
        if (before.windows && !settings.windows) casts.stop(Cast.Source.APP)
        if (before.notifications != settings.notifications) notifications.switched()
        if (before.calls != settings.calls) calls.switched()
        if (before.phoneMedia != settings.phoneMedia || before.mediaNotification != settings.mediaNotification) media.switched()
    }

    companion object {
        /** In milliseconds: how often it is looked whether the app was stopped, and what is more than a busy moment. */
        private const val FREEZE_LOOK = 20_000L
        private const val FREEZE = 40_000L

        /** How long a way over the internet stays after the last look at the app, in milliseconds. */
        private const val LINGER = 90_000L

        fun of(context: Context) = (context.applicationContext as SymbolonApp).hub
    }
}
