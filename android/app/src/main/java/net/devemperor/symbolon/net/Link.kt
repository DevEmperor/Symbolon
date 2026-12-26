package net.devemperor.symbolon.net

import android.os.Process
import android.util.Log
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetSocketAddress
import java.net.SocketTimeoutException
import java.nio.ByteBuffer
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.thread
import kotlin.concurrent.withLock
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import net.devemperor.symbolon.core.PadState
import net.devemperor.symbolon.core.PointerSink

/** A PC this phone is paired with. */
data class Pc(
    val id: String, val name: String, val address: String, val key: String,
    /** The numbers of its network cards, to wake it. */
    val macs: List<String> = emptyList(),
    /** Disconnected by hand, until somebody connects it again. */
    val apart: Boolean = false,
    /** Another address, for when it does not answer in the Wi-Fi: its name in a VPN, for example. */
    val far: String = "",
    /** What it calls itself, if it has got another [name] here. */
    val ownName: String = "",
    /** The way to it over the internet, if it lets phones come that way. */
    val door: Door? = null,
    /** The Wi-Fi in which it was the last time, see [LocalNetwork.mark]. */
    val home: String = "",
)

/** Where a PC is reached: in the Wi-Fi, [away] from it at [Pc.far], or over the internet through its [door], which has an address on this phone. */
data class Way(val address: String, val away: Boolean = false, val door: Door? = null)

enum class LinkState { OFF, CONNECTING, CONNECTED, NOT_PAIRED }

/**
 * The connection to the PC. Every function may be called from any thread; a thread of its own sends.
 *
 * Movement goes out as a running total, everything else as numbered events that are repeated until the PC has
 * confirmed them. See docs/PROTOCOL.md for the reasons.
 */
class Link(private val network: LocalNetwork, private val phoneId: ByteArray, private val listener: Listener) : PointerSink {
    interface Listener {
        fun state(state: LinkState)
        fun roundTrip(milliseconds: Double)
        fun paused(paused: Boolean)

        /** The PC was found under a new address. */
        fun moved(pc: Pc)

        /** A game shakes the controller: its two motors from 0 to 65535. */
        fun rumble(strong: Int, weak: Int, milliseconds: Int)
    }

    private class Event(val id: Int, val time: Long, val x: Int, val y: Int, val type: Int, val payload: ByteArray)

    private class Session(val number: Int, out: ByteArray, into: ByteArray, val socket: DatagramSocket, val address: InetSocketAddress, val way: Way) {
        val away get() = way.away
        val out = PacketCipher(out)
        val into = PacketCipher(into)
        var counter = 0L
        var highestSeen = 0L
        @Volatile var lastHeard = now()
        @Volatile var over = false
    }

    private val lock = ReentrantLock()
    private val work = lock.newCondition()

    private var pc: Pc? = null
    /** Where the PC is reached at the moment. */
    @Volatile var way: (Pc) -> Way = { Way(it.address) }
    private var runner: Thread? = null
    @Volatile private var generation = 0

    // guarded by the lock, for the running session
    private var session: Session? = null
    private val totals = DoubleArray(5)          // x, y, scroll x, scroll y, zoom in 1/256
    private var sampleTime = 0L
    private var motionWaiting = false
    private var lastUse = 0L
    private var lastSent = 0L
    private var eventsWaiting = false
    private var answerWaiting = false
    private val events = ArrayDeque<Event>()
    private var nextEvent = 1
    private var confirmed = 0                    // last event of the PC that arrived
    private val held = HashSet<Int>()
    private var leaving = false                  // nothing new is added any more
    private var leaveUntil = 0L
    private var scale = 1.0                      // screen width of the PC / 1920

    fun connect(pc: Pc) {
        disconnect()
        val mine = lock.withLock { ++generation }
        this.pc = pc
        listener.state(LinkState.CONNECTING)
        runner = thread(name = "link") {
            Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_DISPLAY)
            while (generation == mine) {
                val session = try {
                    greet(mine)
                } catch (e: Exception) {
                    Log.w(TAG, "Connecting failed", e)
                    Thread.sleep(500)
                    null
                } ?: continue
                begin(session, mine)
                if (generation == mine) listener.state(LinkState.CONNECTED)
                val receiver = thread(name = "link-receive") { receive(session) }
                send(session, mine)
                session.over = true
                session.socket.close()
                receiver.join(500)
                if (generation == mine) listener.state(LinkState.CONNECTING)
            }
        }
    }

    /** Tells the PC goodbye, as soon as it has got what was typed until now. It lets go of everything that is held. */
    fun disconnect() {
        lock.withLock {
            generation++
            leaving = session != null
            leaveUntil = now() + 1_500_000
            work.signalAll()
        }
        runner = null
        pc = null
        listener.state(LinkState.OFF)
    }

    // --- input ---------------------------------------------------------------------------------------------

    override fun move(dx: Double, dy: Double, time: Long) = motion(time) {
        totals[0] += dx * scale * 256
        totals[1] += dy * scale * 256
    }

    override fun scroll(dx: Double, dy: Double, time: Long) = motion(time) {
        totals[2] += dx * 256
        totals[3] += dy * 256
    }

    override fun zoom(delta: Double, time: Long) = motion(time) { totals[4] += delta * 256 }

    override fun button(button: Int, down: Boolean) {
        hold(button, down)
        event(Wire.EVENT_BUTTON, byteArrayOf(button.toByte(), down.toByte()))
    }

    override fun action(action: Int) = event(Wire.EVENT_ACTION, byteArrayOf(action.toByte()))

    fun key(code: Int, down: Boolean) {
        hold(1000 + code, down)
        event(Wire.EVENT_KEY, byteArrayOf((code shr 8).toByte(), code.toByte(), down.toByte()))
    }

    fun press(code: Int) {
        key(code, true)
        key(code, false)
    }

    fun text(text: String) {
        for (piece in text.toPieces()) event(Wire.EVENT_TEXT, piece.toByteArray())
    }

    /** The drawing tablet. Everything from 0 to 1; [state] is made of the PEN_ numbers. */
    fun pen(x: Float, y: Float, pressure: Float, state: Int) {
        fun part(value: Float) = (value.coerceIn(0f, 1f) * 65535).roundToInt()
        val payload = ByteBuffer.allocate(7)
        for (value in listOf(x, y, pressure)) payload.putShort(part(value).toShort())
        event(Wire.EVENT_PEN, payload.put(state.toByte()).array())
    }

    /** The game controller, always all of it. */
    fun pad(state: PadState) {
        hold(PAD, state != PadState())
        event(Wire.EVENT_PAD, state.toBytes())
    }

    fun unplugPad() {
        hold(PAD, false)
        event(Wire.EVENT_PAD, ByteArray(0))
    }

    fun erase(count: Int) = event(Wire.EVENT_ERASE, byteArrayOf((count shr 8).toByte(), count.toByte()))

    private fun Boolean.toByte(): Byte = if (this) 1 else 0

    /** At most 300 characters each, which always fits into one packet; pairs of surrogates stay together. */
    private fun String.toPieces(): List<String> {
        val pieces = ArrayList<String>()
        var at = 0
        while (at < length) {
            var end = min(length, at + 300)
            if (end < length && this[end - 1].isHighSurrogate()) end--
            pieces += substring(at, end)
            at = end
        }
        return pieces
    }

    private fun hold(what: Int, down: Boolean) = lock.withLock { if (down) held += what else held -= what }

    private inline fun motion(time: Long, change: () -> Unit) = lock.withLock {
        change()
        if (session != null && !leaving) {
            sampleTime = max(time, sampleTime + 1)
            motionWaiting = true
            lastUse = time
            work.signal()
        }
    }

    private fun event(type: Int, payload: ByteArray) {
        lock.withLock {
            // what is pressed without a connection must not happen seconds later
            if (session == null || leaving) return
            val time = now()
            events.addLast(Event(nextEvent++, time, wrap(totals[0]), wrap(totals[1]), type, payload))
            eventsWaiting = true
            lastUse = time
            work.signal()
        }
    }

    private fun wrap(value: Double) = Math.round(value).toInt()

    // --- connecting ----------------------------------------------------------------------------------------

    /** Says hello until the PC answers. */
    private fun greet(mine: Int): Session? {
        val pc = pc ?: return null
        val key = pc.key.fromHex()
        // the control connection has found out which way leads to the PC
        val way = way(pc)
        val socket = network.openSocket(way)
        try {
            socket.soTimeout = 120
            // the known address stays in the round: what the search hears does not have to be reachable
            val addresses = arrayListOf(LocalNetwork.toEndpoint(way.address))
            var next = 0
            val keys = ExchangeKeys()
            val nonce = Crypto.randomBytes(16)
            val unsigned = Wire.packet(Wire.HELLO) { put(phoneId).put(keys.publicBytes).put(nonce) }
            val hello = unsigned + Crypto.hmac(key, "hello".toByteArray(), unsigned)

            val began = now()
            var lastHello = 0L
            var lastSearch = began
            var lastSweep = began - 3_000_000
            val searchNonce = Crypto.randomBytes(8)
            val sweep = network.Sweep(searchNonce)
            fun heard(found: FoundPc) {
                if (found.id != pc.id) return
                val address = InetSocketAddress(found.address, Wire.PORT)
                if (address !in addresses && addresses.size < 8) addresses += address
                next = max(0, addresses.indexOf(address))
                lastHello = 0
            }
            val buffer = ByteArray(2048)
            while (generation == mine) {
                if (this.way(pc) != way) {
                    socket.close()
                    return null
                }
                val time = now()
                if (time - lastHello > (if (time - began < 1_500_000) 150_000 else 700_000)) {
                    lastHello = time
                    runCatching { socket.send(DatagramPacket(hello, hello.size, addresses[next])) }
                    next = (next + 1) % addresses.size
                    if (time - began > SILENT_AFTER && !way.away) network.silent(pc)
                } else if (time - lastSearch > 1_500_000 && way.door == null) {
                    // the PC may have a new address
                    lastSearch = time
                    network.search(socket, searchNonce)
                    if (time - lastSweep > 6_000_000) {
                        lastSweep = time
                        sweep.start()
                    }
                }
                while (true) heard(sweep.next() ?: break)
                val received = DatagramPacket(buffer, buffer.size)
                try {
                    socket.receive(received)
                } catch (_: SocketTimeoutException) {
                    continue
                }
                val length = received.length
                when (Wire.typeOf(buffer, length)) {
                    Wire.WELCOME -> {
                        if (length != 4 + 16 + 4 + 65 + 16 + 32) continue
                        val signed = buffer.copyOf(length - 32)
                        val mac = buffer.copyOfRange(length - 32, length)
                        if (!Crypto.same(mac, Crypto.hmac(key, "welcome".toByteArray(), hello, signed))) continue
                        val content = ByteBuffer.wrap(signed, 20, signed.size - 20)
                        val number = content.getInt()
                        val pcPublic = content.take(65)
                        val pcNonce = content.take(16)
                        val session = Crypto.hkdf(keys.agree(pcPublic) + key, nonce + pcNonce, "symbolon session", 64)
                        val from = received.socketAddress as InetSocketAddress
                        socket.soTimeout = 0
                        if (!way.away) network.heard(pc)
                        val now = LocalNetwork.toText(from)
                        if (!way.away && now != pc.address) {
                            this.pc = pc.copy(address = now)
                            listener.moved(pc.copy(address = now))
                        }
                        return Session(number, session.copyOf(32), session.copyOfRange(32, 64), socket, from, way)
                    }
                    Wire.UNKNOWN -> {
                        val content = ByteBuffer.wrap(buffer, 4, length - 4)
                        if (length == 4 + 32 && content.take(16).contentEquals(phoneId) && content.take(16).contentEquals(nonce)) {
                            listener.state(LinkState.NOT_PAIRED)
                            Thread.sleep(1500)
                        }
                    }
                    Wire.ANNOUNCE -> LocalNetwork.parseAnnounce(buffer, length, searchNonce, received.address)?.let(::heard)
                }
            }
        } catch (e: Exception) {
            socket.close()
            if (generation == mine) throw e
            return null
        }
        socket.close()
        return null
    }

    private fun begin(session: Session, mine: Int) = lock.withLock {
        // meanwhile somebody else may be connecting; then this one only says goodbye
        if (generation != mine) return@withLock
        this.session = session
        leaving = false
        totals.fill(0.0)
        events.clear()
        held.clear()
        nextEvent = 1
        confirmed = 0
        sampleTime = now()
        motionWaiting = false
        eventsWaiting = false
        answerWaiting = true
        lastSent = 0
        lastUse = now()
    }

    // --- sending -------------------------------------------------------------------------------------------

    private fun send(session: Session, mine: Int) {
        while (true) {
            var goodbye = false
            val plain = lock.withLock {
                while (true) {
                    val time = now()
                    if (generation != mine && (this.session !== session || events.isEmpty() || time > leaveUntil)) {
                        goodbye = true
                        break
                    }
                    if (session.over || time - session.lastHeard > GONE_AFTER) {
                        if (this.session === session) this.session = null
                        return
                    }
                    // the way over the internet still works at home, but is slow and uses the battery
                    if (held.isEmpty() && events.isEmpty() && time - lastUse > 1_000_000 && outlived(session)) {
                        goodbye = true
                        break
                    }
                    val due = when {
                        eventsWaiting || answerWaiting -> time
                        motionWaiting -> lastSent + MOTION_PAUSE
                        events.isNotEmpty() -> lastSent + REPEAT
                        // keeps both Wi-Fi cards awake: asleep they need up to 0.4 s, awake 2 ms
                        held.isNotEmpty() || time - lastUse < 6_000_000 && !session.away -> lastSent + 100_000
                        // out there, every packet costs
                        else -> lastSent + if (session.away) 500_000 else 250_000
                    }
                    if (due <= time) break
                    work.awaitNanos((due - time) * 1000)
                }
                motionWaiting = false
                eventsWaiting = false
                answerWaiting = false
                lastSent = now()
                val content = build(goodbye)
                if (goodbye && this.session === session) this.session = null
                content
            }
            val counter = ++session.counter
            val header = Wire.packet(Wire.DATA) { putInt(session.number).putLong(counter) }
            val packet = header + session.out.seal(counter, header, plain)
            try {
                session.socket.send(DatagramPacket(packet, packet.size, session.address))
            } catch (_: Exception) {
                // no Wi-Fi at the moment; the silence of the PC decides when to give up
            }
            if (goodbye) return
            // it may still come back before this session is given up
            if (now() - session.lastHeard > SILENT_AFTER && !session.away) pc?.let(network::silent)
        }
    }

    /** Whether the control connection has left the way that this session goes, for example because the phone is at home again. */
    private fun outlived(session: Session): Boolean {
        val now = pc?.let(way) ?: return false
        return session.away && (!now.away || now.door != session.way.door)
    }

    private fun build(goodbye: Boolean): ByteArray {
        val buffer = ByteBuffer.allocate(Wire.MAX_PACKET)
        buffer.putInt(sampleTime.toInt()).putInt(now().toInt()).putInt(confirmed)
        for (total in totals) buffer.putInt(wrap(total))
        buffer.put(((if (held.isNotEmpty()) Wire.FLAG_HELD else 0) or (if (goodbye) Wire.FLAG_GOODBYE else 0)).toByte())
        val countAt = buffer.position()
        buffer.put(0)
        var count = 0
        for (event in events) {
            if (count == 255 || buffer.remaining() < event.payload.size + 19 + 40) break
            buffer.putInt(event.id).putInt(event.time.toInt()).putInt(event.x).putInt(event.y)
            buffer.put(event.type.toByte()).putShort(event.payload.size.toShort()).put(event.payload)
            count++
        }
        buffer.put(countAt, count.toByte())
        return buffer.array().copyOf(buffer.position())
    }

    // --- receiving -----------------------------------------------------------------------------------------

    private fun receive(session: Session) {
        val buffer = ByteArray(2048)
        while (!session.over) {
            val received = DatagramPacket(buffer, buffer.size)
            try {
                session.socket.receive(received)
            } catch (_: Exception) {
                if (session.socket.isClosed) return
                continue
            }
            val length = received.length
            if (Wire.typeOf(buffer, length) != Wire.DATA || length < 32) continue
            val header = buffer.copyOf(16)
            val head = ByteBuffer.wrap(header, 4, 12)
            if (head.getInt() != session.number) continue
            val counter = head.getLong()
            // an old answer says nothing that a newer one has not said
            if (counter <= session.highestSeen) continue
            val plain = try {
                session.into.open(counter, header, buffer.copyOfRange(16, length))
            } catch (_: Exception) {
                continue
            }
            session.highestSeen = counter
            session.lastHeard = now()
            runCatching { read(session, ByteBuffer.wrap(plain)) }.onFailure { Log.w(TAG, "Strange packet", it) }
        }
    }

    private fun read(session: Session, content: ByteBuffer) {
        val echo = content.getInt()
        if (echo != 0) listener.roundTrip((now().toInt() - echo) / 1000.0)
        val confirmedByPc = content.getInt()
        val flags = content.get().toInt()
        val count = content.get().toInt() and 0xff
        listener.paused(flags and Wire.FLAG_PAUSED != 0)
        if (flags and Wire.FLAG_GOODBYE != 0) {
            session.over = true
            lock.withLock { work.signalAll() }
            return
        }
        lock.withLock {
            val before = events.size
            while (events.isNotEmpty() && events.first().id - confirmedByPc <= 0) events.removeFirst()
            // the next pieces of a long text without waiting for the clock
            if (events.isNotEmpty() && events.size < before) eventsWaiting = true
            repeat(count) {
                val id = content.getInt()
                val type = content.get().toInt()
                val payload = ByteBuffer.wrap(content.take(content.getShort().toInt() and 0xffff))
                answerWaiting = true
                if (id != confirmed + 1) return@repeat
                confirmed = id
                fun number() = payload.getShort().toInt() and 0xffff
                when (type) {
                    Wire.PC_INFO -> scale = number().coerceIn(640, 8000) / 1920.0
                    Wire.PC_RUMBLE -> listener.rumble(number(), number(), number())
                }
            }
            if (answerWaiting || eventsWaiting) work.signal()
        }
    }

    companion object {
        private const val TAG = "Symbolon"
        private const val PAD = 5000                // among what is held, beside buttons and keys
        private const val MOTION_PAUSE = 5_000L
        private const val REPEAT = 20_000L
        private const val SILENT_AFTER = 1_200_000L  // so long that something may be wrong with the Wi-Fi
        private const val GONE_AFTER = 2_500_000L

        /** µs on the clock that also stamps touches. */
        fun now() = System.nanoTime() / 1000
    }
}
