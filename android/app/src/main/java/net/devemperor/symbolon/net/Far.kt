package net.devemperor.symbolon.net

import android.content.Context
import android.content.SharedPreferences
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.util.Log
import androidx.core.content.edit
import java.io.IOException
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

/** How a PC is called over the internet: its [id] there, the [relay] where it waits, and [relays] if it does not use the public ones. */
data class Door(val id: String, val relay: String, val relays: String = "") {
    companion object {
        /** What the PC says about itself, or null if it does not make sense. */
        fun of(id: String, relay: String, relays: String) = if (id.matches(ID)) Door(id, relay, relays) else null

        private val ID = Regex("[0-9a-f]{64}")

        /** What the phone has to know for all of its PCs. */
        fun relays(doors: List<Door>): String {
            val own = doors.map { it.relays }.filter(String::isNotEmpty).distinct()
            // one PC with relays of its own does not take the public ones from the others
            return (if (own.isNotEmpty() && doors.any { it.relays.isEmpty() }) own + "public" else own).joinToString(" ")
        }
    }
}

/** How it runs at the moment: straight or over a relay, the milliseconds there and back, and the bytes until now. */
data class FarPath(val direct: Boolean, val trip: Int, val carried: Long) {
    companion object {
        fun of(text: String): FarPath? {
            val words = text.split(' ')
            if (words.size != 3) return null
            return FarPath(words[0] == "direct", words[1].toIntOrNull() ?: return null, words[2].toLongOrNull() ?: return null)
        }
    }
}

/** The functions of the library that is made from the folder far/. What they do stands there, in android.rs. */
private object FarLibrary {
    external fun id(secret: ByteArray): String
    external fun start(secret: ByteArray, relays: String): String
    external fun stop()
    external fun changed()
    external fun entrance(pc: String): Int
    external fun call(pc: String, relay: String, patience: Int): String
    external fun hangUp(pc: String)
    external fun allow(pc: String, port: Int, on: Boolean)
    external fun path(pc: String): String
}

/**
 * The way to a PC that is not in the same Wi-Fi: over the internet, straight or over a relay. Each PC has a door on this phone, a port
 * that only this app gets through. What goes in there comes out at the PC. See "From outside" in docs/PROTOCOL.md.
 *
 * It keeps the radio of the phone awake, and therefore ends by itself as soon as nobody goes through any more.
 */
class Far(context: Context, private val store: SharedPreferences) {
    private val connectivity = context.getSystemService(ConnectivityManager::class.java)

    /** The library is only there for the processors that phones have today. */
    val possible: Boolean by lazy {
        runCatching { System.loadLibrary("symbolon_far") }.onFailure { Log.w(TAG, "Not possible on this device", it) }.isSuccess
    }

    private val secret by lazy {
        store.getString("farSecret", null)?.fromHex() ?: Crypto.randomBytes(32).also { store.edit { putString("farSecret", it.toHex()) } }
    }

    /** By this, the PC knows the phone out there. */
    val id by lazy { FarLibrary.id(secret) }

    /** The relays for all PCs, see [Door.relays]. */
    @Volatile var relays: () -> String = { "" }

    private val lock = Any()
    private var running: String? = null
    /** Counts every start. */
    private var round = 0
    /** Sockets and calls. */
    private val users = AtomicInteger()
    @Volatile private var lastUse = 0L
    /** Calls in a row that have failed. */
    private var unanswered = 0

    /** The phone has changed from one network to another one, which only Android can tell. */
    private val watcher = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) = FarLibrary.changed()
        override fun onLinkPropertiesChanged(network: Network, properties: LinkProperties) = FarLibrary.changed()
        override fun onLost(network: Network) = FarLibrary.changed()
    }

    /** Gets everything ready, so that the next [call] does not have to wait for it. Blocks for a moment. */
    fun prepare() = synchronized(lock) {
        val wanted = relays()
        lastUse = System.nanoTime()
        if (running == wanted) return
        end()
        val problem = FarLibrary.start(secret, wanted)
        if (problem.isNotEmpty()) throw IOException(problem)
        running = wanted
        runCatching { connectivity.registerDefaultNetworkCallback(watcher) }
        val mine = ++round
        thread(name = "far-rest", isDaemon = true) { rest(mine) }
        Unit
    }

    /** Ends it when nobody has needed it for a while. */
    private fun rest(mine: Int) {
        while (true) {
            Thread.sleep(5000)
            synchronized(lock) {
                if (running == null || round != mine) return
                if (users.get() == 0 && System.nanoTime() - lastUse > REST) return end()
            }
        }
    }

    private fun end() {
        if (running == null) return
        running = null
        runCatching { connectivity.unregisterNetworkCallback(watcher) }
        FarLibrary.stop()
    }

    /** Waits until the PC has answered, and says where its door is: an address on this phone. */
    fun call(door: Door): String {
        users.incrementAndGet()
        try {
            prepare()
            val problem = FarLibrary.call(door.id, door.relay, PATIENCE)
            synchronized(lock) {
                if (problem.isEmpty()) {
                    unanswered = 0
                } else if (++unanswered >= MOST_UNANSWERED && users.get() == 1) {
                    // Most likely the PC is off. But if it is this side that does not get out any more, only a new beginning helps
                    unanswered = 0
                    end()
                }
            }
            if (problem.isNotEmpty()) throw IOException(problem)
            val port = FarLibrary.entrance(door.id)
            if (port == 0) throw IOException("No door")
            return "127.0.0.1:$port"
        } finally {
            leave()
        }
    }

    /** The connection is of no use any more, even if it does not know that yet. */
    fun hangUp(door: Door) = FarLibrary.hangUp(door.id)

    fun path(door: Door): FarPath? = FarPath.of(FarLibrary.path(door.id))

    private fun leave() {
        lastUse = System.nanoTime()
        users.decrementAndGet()
    }

    /** One of our sockets, by its own port. Other apps could knock at the door as well, but are not on the list. */
    private inner class Pass(private val door: Door, private val port: Int) {
        private val valid = AtomicBoolean(true)

        init {
            users.incrementAndGet()
            FarLibrary.allow(door.id, port, true)
        }

        fun end() {
            if (!valid.compareAndSet(true, false)) return
            FarLibrary.allow(door.id, port, false)
            leave()
        }
    }

    /** For a TCP connection to the door of this PC. */
    fun openStream(door: Door): Socket = object : Socket() {
        private var pass: Pass? = null

        fun begin() = apply {
            bind(InetSocketAddress(HERE, 0))
            // the system would take megabytes, and they are far from being on the PC
            sendBufferSize = 64 * 1024
            pass = Pass(door, localPort)
        }

        override fun close() {
            super.close()
            pass?.end()
        }
    }.begin()

    /** The same for packets. */
    fun openSocket(door: Door): DatagramSocket = object : DatagramSocket(InetSocketAddress(HERE, 0)) {
        private var pass: Pass? = null

        fun begin() = apply { pass = Pass(door, localPort) }

        override fun close() {
            super.close()
            pass?.end()
        }
    }.begin()

    private companion object {
        const val TAG = "Symbolon"
        const val PATIENCE = 12_000
        const val MOST_UNANSWERED = 3
        /** In nanoseconds. Pointer and keys come right after the first connection, and a lost one comes back within that. */
        const val REST = 20_000_000_000
        val HERE: InetAddress = InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))
    }
}
