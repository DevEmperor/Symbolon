package net.devemperor.symbolon

import android.util.Log
import java.io.IOException
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.locks.ReentrantLock
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.concurrent.withLock
import kotlinx.coroutines.flow.MutableStateFlow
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

    @Volatile private var running = false
    @Volatile private var socket: SecureSocket? = null
    private var runner: Thread? = null
    private val queue = LinkedBlockingQueue<Outgoing>()

    private val lock = ReentrantLock()
    private val hurry = lock.newCondition()
    private var hurried = false
    private var failures = 0

    fun start() {
        if (running) return wake()
        running = true
        state.value = LinkState.CONNECTING
        runner = thread(name = "pc-${pc.name}") { run() }
    }

    fun stop() {
        running = false
        socket?.close()
        lock.withLock { hurry.signalAll() }
        runner = null
        state.value = LinkState.OFF
    }

    /** Something has changed (the PC has called, the Wi-Fi is back, somebody looks at the screen): try again now. */
    fun wake(address: String? = null) {
        if (address != null && address != pc.address.substringBefore(':') && !connected) move(address)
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
        stream.setTimeout(60_000)
        try {
            stream.writeMessage(Message(request))
        } catch (e: IOException) {
            stream.close()
            throw e
        }
        return stream
    }

    private fun run() {
        val began = System.nanoTime()
        while (running) {
            val fresh = try {
                SecureSocket.connect(hub.network, LocalNetwork.toEndpoint(pc.address), pc, hub.phoneId)
            } catch (_: NotPaired) {
                // right after pairing, the PC may still be writing the key down
                if (running && System.nanoTime() - began > 5_000_000_000) state.value = LinkState.NOT_PAIRED
                null
            } catch (_: Exception) {
                if (running && state.value != LinkState.NOT_PAIRED) state.value = LinkState.CONNECTING
                null
            }
            if (fresh == null) {
                failures++
                if (failures % 3 == 2 && hub.awake) {
                    val found = hub.network.locate(id)
                    if (found != null && found != pc.address) {
                        move(found)
                        continue
                    }
                }
                pause()
                continue
            }
            if (!running) {
                fresh.close()
                return
            }
            failures = 0
            serve(fresh)
            if (failures > 0) pause()
        }
    }

    private fun pause() = lock.withLock {
        val seconds = when {
            hub.visible -> 1.5
            hub.awake -> minOf(3.0 * failures, 30.0)
            else -> minOf(10.0 * failures, 300.0)
        }
        if (running && !hurried) hurry.await((seconds * 1000).toLong(), TimeUnit.MILLISECONDS)
        if (hurried) failures = 0
        hurried = false
    }

    private fun serve(socket: SecureSocket) {
        this.socket = socket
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
            socket.setTimeout(75_000)
            state.value = LinkState.CONNECTED
            hub.connected(this)
            while (running) {
                val message = socket.readMessage()
                when (message.type) {
                    "alive" -> send("alive")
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
            this.socket = null
            if (running) state.value = LinkState.CONNECTING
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
