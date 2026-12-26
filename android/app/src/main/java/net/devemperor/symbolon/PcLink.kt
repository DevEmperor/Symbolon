package net.devemperor.symbolon

import android.system.ErrnoException
import android.system.OsConstants
import android.util.Log
import java.io.IOException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.locks.ReentrantLock
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread
import kotlin.concurrent.withLock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import net.devemperor.symbolon.net.DirectWay
import net.devemperor.symbolon.net.Door
import net.devemperor.symbolon.net.FarPath
import net.devemperor.symbolon.net.LinkState
import net.devemperor.symbolon.net.Message
import net.devemperor.symbolon.net.NotPaired
import net.devemperor.symbolon.net.Pc
import net.devemperor.symbolon.net.SecureSocket
import net.devemperor.symbolon.net.Way
import org.json.JSONObject

/** Keeps the connection to one PC and comes back by itself when it was lost. */
class PcLink(private val hub: Hub, pc: Pc) {
    @Volatile var pc = pc
        private set
    val id get() = pc.id
    val state = MutableStateFlow(LinkState.OFF)
    val connected get() = state.value == LinkState.CONNECTED

    /** The last one closes the connection behind it. */
    private class Outgoing(val message: Message?, val last: Boolean = false)

    private val lock = ReentrantLock()
    private val hurry = lock.newCondition()
    private var hurried = false

    /** Counts every start and stop. A thread of an earlier round sees by this that it is no longer wanted. */
    @Volatile private var round = 0
    private var running = false
    private var socket: SecureSocket? = null

    /** Held by the round that talks to the PC, so that the next one waits until everybody knows that it is over. */
    private val talking = ReentrantLock()
    private val queue = LinkedBlockingQueue<Outgoing>()
    private var failures = 0

    /** The PC has disconnected this phone by hand. It is asked again now and then, because it may not say when that is over. */
    private var refused
        get() = id in hub.refused.value
        set(on) = hub.refused.update { if (on) it + id else it - id }

    /** Where the PC is reached at the moment. */
    @Volatile var way = Way(pc.address)
        private set

    /** How it runs, as long as that is over the internet. Only looked up while somebody looks at the app. */
    val path = MutableStateFlow<FarPath?>(null)

    /** Where the PC may be now. Only a PC that proves to be the right one there gets this address written down. */
    @Volatile private var hint: String? = null

    /** A connection in the Wi-Fi that was found while the PC was reached from elsewhere. The loop goes on with it. */
    private val homecoming = AtomicReference<Pair<Way, SecureSocket>?>()

    /** The extra connections, for files and the like. */
    private val streams = ConcurrentHashMap.newKeySet<SecureSocket>()

    /** Something is running that must not be interrupted. */
    val busy get() = streams.any(SecureSocket::busy)

    fun start() {
        val mine = lock.withLock {
            if (pc.apart) return
            if (running) return wake()
            running = true
            ++round
        }
        state.value = LinkState.CONNECTING
        thread(name = "pc-${pc.name}") { run(mine) }
    }

    fun stop() {
        lock.withLock {
            running = false
            round++
            socket?.close()
            hurry.signalAll()
        }
        state.value = LinkState.OFF
    }

    /** Disconnects it until [part] is called with false. It hears that this is meant so. */
    fun part(apart: Boolean) {
        if (apart == pc.apart) return
        pc = pc.copy(apart = apart)
        hub.changed()
        if (!apart) return
        lock.withLock {
            running = false
            round++
            refused = false
            if (connected) queue.add(Outgoing(Message(JSONObject().put("type", "apart")), last = true)) else socket?.close()
            hurry.signalAll()
        }
        state.value = LinkState.OFF
        streams.forEach(SecureSocket::close)
    }

    /** The PC is not to have anything of this phone any more. */
    fun end() {
        stop()
        ended = true
        streams.forEach(SecureSocket::close)
    }

    @Volatile private var ended = false

    /** Something has changed (the PC has called, the Wi-Fi is back, somebody looks at the screen): try again now. */
    fun wake(address: String? = null) {
        val searching = !connected || way.away
        if (address != null && address.substringBefore(':') != pc.address.substringBefore(':') && searching) hint = address
        if (searching) lock.withLock {
            hurried = true
            hurry.signalAll()
        }
    }

    fun move(address: String) {
        val home = hub.network.mark ?: pc.home
        if (address == pc.address && home == pc.home) return
        pc = pc.copy(address = address, home = home)
        hub.changed()
    }

    /** What the PC says about the way to it over the internet. */
    fun move(door: Door?) {
        if (door == pc.door) return
        pc = pc.copy(door = door)
        hub.changed()
    }

    /** Nobody looks at the app any more, and nothing is running: the way over the internet uses too much battery to keep it for nothing. */
    fun retreat() {
        if (way.door == null) return
        streams.forEach(SecureSocket::close)
        lock.withLock { socket }?.close()
    }

    fun rename(name: String, macs: List<String> = pc.macs) {
        if (name.isEmpty()) return
        val now = if (pc.ownName.isEmpty()) pc.copy(name = name, macs = macs) else pc.copy(ownName = name, macs = macs)
        if (now == pc) return
        pc = now
        hub.changed()
    }

    /** Another name for it on this phone. An empty one means its own again. */
    fun call(name: String) {
        val own = pc.ownName.ifEmpty { pc.name }
        val given = name.trim().take(60)
        pc = if (given.isEmpty() || given == own) pc.copy(name = own, ownName = "") else pc.copy(name = given, ownName = own)
        hub.changed()
    }

    /** The other address, or an empty one. */
    fun reach(far: String) {
        pc = pc.copy(far = far)
        hub.changed()
        wake()
    }

    fun send(type: String, body: JSONObject = JSONObject(), blob: ByteArray = ByteArray(0)) {
        if (connected) queue.add(Outgoing(Message(body.put("type", type), blob)))
    }

    /** An extra connection for files, which begins with [request]. Blocks. */
    fun openStream(request: JSONObject, ticket: Int = 0): SecureSocket {
        val stream = SecureSocket.connect(hub.network, way, pc, hub.phoneId, ticket)
        streams += stream
        stream.onClose = { streams -= stream }
        stream.setTimeout(60_000)
        try {
            if (ended) throw IOException("Removed")
            stream.writeMessage(Message(request))
        } catch (e: IOException) {
            stream.close()
            throw e
        }
        return stream
    }

    /** Says how things stand, unless this round is over. */
    private fun tell(mine: Int, now: LinkState) = lock.withLock { if (round == mine) state.value = now }

    private enum class Place { HOME, ELSEWHERE, INTERNET }

    /** Where the PC is looked for, one after the other. */
    private fun places(): List<Place> {
        val mark = hub.network.mark
        val home = mark != null && mark == pc.home
        val places = arrayListOf(Place.HOME)
        if (pc.far.isNotEmpty() && pc.far != pc.address) places += Place.ELSEWHERE
        // what the Wi-Fi swallows now and then must not send anybody to the internet at once
        if (home) places += Place.HOME
        if (pc.door != null && hub.roams) places += Place.INTERNET
        // in another Wi-Fi than the last time, it is hardly at home
        if (mark != null && pc.home.isNotEmpty() && !home) places += places.removeAt(0)
        return places
    }

    /** Goes to the PC, and says which way it was. */
    private fun reach(place: Place, address: String): Pair<Way, SecureSocket> {
        val door = pc.door.takeIf { place == Place.INTERNET }
        val way = when {
            door != null -> Way(hub.network.far.call(door), true, door)
            place == Place.ELSEWHERE -> Way(pc.far, true)
            else -> Way(address)
        }
        try {
            return way to SecureSocket.connect(hub.network, way, pc, hub.phoneId)
        } catch (e: IOException) {
            door?.let(hub.network.far::hangUp)
            throw e
        }
    }

    private fun run(mine: Int) {
        val began = System.nanoTime()
        var atHome = 0
        var turn = 0
        failures = 0
        while (round == mine) {
            val places = places()
            val place = if (hint != null) Place.HOME else places[turn % places.size]
            val address = hint ?: pc.address
            hint = null
            var silent = false
            val fresh = homecoming.getAndSet(null) ?: try {
                reach(place, address)
            } catch (_: NotPaired) {
                // right after pairing, the PC may still be writing the key down
                if (System.nanoTime() - began > 5_000_000_000) tell(mine, LinkState.NOT_PAIRED)
                null
            } catch (e: Exception) {
                if (state.value != LinkState.NOT_PAIRED) tell(mine, LinkState.CONNECTING)
                silent = gotNothing(e)
                null
            }
            if (fresh == null) {
                failures++
                if (place == Place.HOME) {
                    if (silent && hub.network.silent(pc)) {
                        pause(mine, DirectWay.SETTLE / 1000.0 + 0.5)
                        continue
                    }
                    // it may have another address now
                    if (++atHome % 3 == 2 && hub.awake && hub.network.available) {
                        val found = hub.network.locate(id)
                        if (found != null && found != pc.address) {
                            hint = found
                            continue
                        }
                    }
                }
                // the other ways do not have to wait
                pause(mine, if (++turn % places.size != 0) 0.1 else null)
                continue
            }
            val (now, socket) = fresh
            if (now.door != null && !hub.roams) {
                // while it was calling, everybody has stopped looking
                socket.close()
                hub.network.far.hangUp(now.door)
                continue
            }
            way = now
            if (!now.away) {
                move(now.address)
                hub.network.heard(pc)
            }
            failures = 0
            atHome = 0
            turn = 0
            talking.withLock { serve(socket, mine) }
            path.value = null
            // what broke off there may not know it yet. Unless the PC is at home again, then files may still be on their way
            if (now.door != null && homecoming.get() == null) hub.network.far.hangUp(now.door)
            // pointer and keys would go on calling there, and never hear that the PC at home does not know this phone any more
            if (now.away) way = Way(pc.address)
            if (failures > 0 || refused) pause(mine)
        }
        homecoming.getAndSet(null)?.second?.close()
    }

    /** While the PC is reached from elsewhere: looks whether it is in the Wi-Fi by now, which is faster and costs nothing. */
    private fun lookHome(mine: Int, current: SecureSocket) {
        var tries = 0
        var before: String? = null
        while (round == mine && lock.withLock { socket === current }) {
            val mark = hub.network.mark
            if (mark != before) tries = 0
            before = mark
            if (mark != null && !busy) {
                val address = hint ?: if (tries == 1 && mark == pc.home && hub.awake) hub.network.locate(id) ?: pc.address else pc.address
                hint = null
                val found = runCatching { SecureSocket.connect(hub.network, Way(address), pc, hub.phoneId) }.getOrNull()
                if (found != null) {
                    homecoming.getAndSet(Way(address) to found)?.second?.close()
                    return current.close()
                }
                tries++
            }
            val seconds = if (mark == null) 300L else if (busy || tries == 1) 3L else if (hub.visible) 30L else 300L
            lock.withLock {
                if (!hurried && socket === current) hurry.await(seconds, TimeUnit.SECONDS)
                hurried = false
            }
        }
    }

    /** Not even a refusal has come back. */
    private fun gotNothing(e: Exception) = e is SocketTimeoutException || e is NoRouteToHostException ||
        generateSequence<Throwable>(e) { it.cause }.any { it is ErrnoException && it.errno == OsConstants.EHOSTUNREACH }

    /**
     * Asks whether the other end is still there. If not, the connection breaks off, and the loop above starts again. Whoever looks at
     * the app wants to know that within seconds, so [Hub] asks all the time then. In the background, that would only cost battery.
     */
    fun probe() {
        val now = System.nanoTime()
        val since = asked
        if (since == 0L) asked = now
        else if (answers && now - since > 8_000_000_000) lock.withLock { socket }?.close()
        send("alive", JSONObject().put("ask", true))
        way.door?.let { if (connected) path.value = hub.network.far.path(it) }
    }

    /** Since when the PC owes an answer, or 0. */
    @Volatile private var asked = 0L
    /** Programs before 0.15.1 do not know the question. */
    @Volatile private var answers = false

    private fun pause(mine: Int, exactly: Double? = null) = lock.withLock {
        val seconds = exactly ?: when {
            refused -> if (hub.visible) 15.0 else 300.0
            hub.visible -> 1.5
            hub.awake -> minOf(3.0 * failures, 30.0)
            else -> minOf(10.0 * failures, 300.0)
        }
        if (round == mine && !hurried) hurry.await((seconds * 1000).toLong(), TimeUnit.MILLISECONDS)
        if (hurried) failures = 0
        hurried = false
    }

    private fun serve(socket: SecureSocket, mine: Int) {
        lock.withLock {
            if (round != mine) return socket.close()
            this.socket = socket
        }
        val first = try {
            // the PC says something at least every 30 seconds, and hello at once
            socket.setTimeout(45_000)
            socket.writeMessage(Message(JSONObject().put("type", "control")))
            socket.readMessage()
        } catch (_: Exception) {
            failures = 1
            return leave(socket, mine)
        }
        refused = first.type == "apart"
        if (refused) return leave(socket, mine)
        queue.clear()
        val writer = thread(name = "pc-write") {
            try {
                while (true) {
                    val next = queue.take()
                    socket.writeMessage(next.message ?: break)
                    if (next.last) socket.close()
                }
            } catch (_: Exception) {
                socket.close()
            }
        }
        try {
            asked = 0
            answers = false
            tell(mine, LinkState.CONNECTED)
            // after an interruption, these can take half a minute to notice that the PC is back. Starting again is faster
            streams.filter(SecureSocket::stuck).forEach(SecureSocket::close)
            probe()
            if (way.away) thread(name = "home") { lookHome(mine, socket) }
            hub.connected(this)
            var message = first
            while (round == mine) {
                asked = 0
                when (message.type) {
                    "alive" -> if (message.body.optBoolean("answer")) answers = true else send("alive")
                    "hello" -> rename(message.text("name"), message.text("macs").split(' ').filter(String::isNotEmpty))
                    "stream" -> answerStream(message.body.getLong("ticket").toInt())
                    // it is disconnected there. The PC closes the connection, and the loop above sees to the rest
                    "apart" -> refused = true
                    else -> try {
                        hub.received(this, message)
                    } catch (e: Exception) {
                        Log.w("Symbolon", "Message ${message.type} failed", e)
                    }
                }
                message = socket.readMessage()
            }
        } catch (_: IOException) {
            // gone; the loop above starts again
        } catch (e: Exception) {
            Log.w("Symbolon", "The connection ended with an error", e)
            failures = 2
        } finally {
            socket.close()
            queue.add(Outgoing(null))
            writer.join(1000)
            leave(socket, mine)
            hub.disconnected(this)
        }
    }

    private fun leave(socket: SecureSocket, mine: Int) {
        socket.close()
        lock.withLock {
            if (this.socket === socket) this.socket = null
            hurry.signalAll()
        }
        tell(mine, LinkState.CONNECTING)
    }

    private fun answerStream(ticket: Int) {
        thread(name = "stream") {
            try {
                openStream(JSONObject().put("kind", "answer"), ticket).use { stream -> hub.serveStream(this, stream.readMessage(), stream) }
            } catch (e: Exception) {
                Log.w("Symbolon", "Stream failed", e)
            }
        }
    }
}
