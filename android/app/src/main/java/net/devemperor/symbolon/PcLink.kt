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
import kotlin.concurrent.thread
import kotlin.concurrent.withLock
import kotlinx.coroutines.flow.MutableStateFlow
import net.devemperor.symbolon.net.DirectWay
import net.devemperor.symbolon.net.LinkState
import net.devemperor.symbolon.net.LocalNetwork
import net.devemperor.symbolon.net.Message
import net.devemperor.symbolon.net.NotPaired
import net.devemperor.symbolon.net.Pc
import net.devemperor.symbolon.net.SecureSocket
import org.json.JSONObject

/** Keeps the connection to one PC and comes back by itself when it was lost. */
class PcLink(private val hub: Hub, pc: Pc) {
    @Volatile var pc = pc
        private set
    val id get() = pc.id
    val state = MutableStateFlow(LinkState.OFF)
    val connected get() = state.value == LinkState.CONNECTED

    private class Outgoing(val message: Message?)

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

    /** Where the PC may be now. Only a PC that proves to be the right one there gets this address written down. */
    @Volatile private var hint: String? = null

    /** The extra connections, for files and the like. */
    private val streams = ConcurrentHashMap.newKeySet<SecureSocket>()

    fun start() {
        val mine = lock.withLock {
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

    /** The PC is not to have anything of this phone any more. */
    fun end() {
        stop()
        ended = true
        streams.forEach(SecureSocket::close)
    }

    @Volatile private var ended = false

    /** Something has changed (the PC has called, the Wi-Fi is back, somebody looks at the screen): try again now. */
    fun wake(address: String? = null) {
        if (address != null && address.substringBefore(':') != pc.address.substringBefore(':') && !connected) hint = address
        if (!connected) lock.withLock {
            hurried = true
            hurry.signalAll()
        }
    }

    fun move(address: String) {
        if (address == pc.address) return
        pc = pc.copy(address = address)
        hub.changed()
    }

    fun rename(name: String, macs: List<String> = pc.macs) {
        if (name.isEmpty() || name == pc.name && macs == pc.macs) return
        pc = pc.copy(name = name, macs = macs)
        hub.changed()
    }

    fun send(type: String, body: JSONObject = JSONObject(), blob: ByteArray = ByteArray(0)) {
        if (connected) queue.add(Outgoing(Message(body.put("type", type), blob)))
    }

    /** An extra connection for files, which begins with [request]. Blocks. */
    fun openStream(request: JSONObject, ticket: Int = 0): SecureSocket {
        val stream = SecureSocket.connect(hub.network, LocalNetwork.toEndpoint(pc.address), pc, hub.phoneId, ticket)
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

    private fun run(mine: Int) {
        val began = System.nanoTime()
        while (round == mine) {
            val address = hint ?: pc.address
            hint = null
            var silent = false
            val fresh = try {
                SecureSocket.connect(hub.network, LocalNetwork.toEndpoint(address), pc, hub.phoneId)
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
                if (silent && hub.network.silent(pc)) {
                    pause(mine, DirectWay.SETTLE / 1000.0 + 0.5)
                    continue
                }
                if (failures % 3 == 2 && hub.awake) {
                    val found = hub.network.locate(id)
                    if (found != null && found != pc.address) {
                        hint = found
                        continue
                    }
                }
                pause(mine)
                continue
            }
            move(address)
            failures = 0
            hub.network.heard(pc)
            talking.withLock { serve(fresh, mine) }
            if (failures > 0) pause(mine)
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
    }

    /** Since when the PC owes an answer, or 0. */
    @Volatile private var asked = 0L
    /** Programs before 0.15.1 do not know the question. */
    @Volatile private var answers = false

    private fun pause(mine: Int, exactly: Double? = null) = lock.withLock {
        val seconds = exactly ?: when {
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
        queue.clear()
        val writer = thread(name = "pc-write") {
            try {
                socket.writeMessage(Message(JSONObject().put("type", "control")))
                while (true) socket.writeMessage(queue.take().message ?: break)
            } catch (_: Exception) {
                socket.close()
            }
        }
        try {
            // the PC says something at least every 30 seconds
            socket.setTimeout(45_000)
            asked = 0
            answers = false
            tell(mine, LinkState.CONNECTED)
            // after an interruption, these can take half a minute to notice that the PC is back. Starting again is faster
            streams.filter(SecureSocket::stuck).forEach(SecureSocket::close)
            probe()
            hub.connected(this)
            while (round == mine) {
                val message = socket.readMessage()
                asked = 0
                when (message.type) {
                    "alive" -> if (message.body.optBoolean("answer")) answers = true else send("alive")
                    "hello" -> rename(message.text("name"), message.text("macs").split(' ').filter(String::isNotEmpty))
                    "stream" -> answerStream(message.body.getLong("ticket").toInt())
                    else -> try {
                        hub.received(this, message)
                    } catch (e: Exception) {
                        Log.w("Symbolon", "Message ${message.type} failed", e)
                    }
                }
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
            lock.withLock { if (this.socket === socket) this.socket = null }
            tell(mine, LinkState.CONNECTING)
            hub.disconnected(this)
        }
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
