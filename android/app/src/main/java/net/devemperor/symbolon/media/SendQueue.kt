package net.devemperor.symbolon.media

/**
 * What waits to be sent, and what is on the way. A picture that comes too late is worth nothing, so if the connection is
 * too slow, pictures are left out up to the next one that stands on its own: each one builds on those before it.
 *
 * From [outside], nobody knows what the way carries. It can be hardly anything, and the first picture would already take half a minute.
 * So it begins with little there, and gets better quickly.
 */
class SendQueue(private var most: Int, private val outside: Boolean = false, private val clock: () -> Long = { System.nanoTime() / 1000 }) {
    class Packet(val kind: Int, val number: Int, val data: ByteArray, val time: Int)

    private class Flying(val number: Int, val at: Long, val bytes: Int)

    private val lock = Object()
    private val waiting = ArrayDeque<Packet>()
    private val flying = ArrayDeque<Flying>()
    private var next = 1
    private var skipping = false
    private var closed = false

    // the shortest way there and back in the last ten seconds, and the one before that
    private var trip = Long.MAX_VALUE
    private var earlierTrip = Long.MAX_VALUE
    private var tripSince = clock()

    /** In bits per second. */
    var rate = if (outside) minOf(most, CAREFUL) else most
        private set
    private var told = rate
    private var calmSince = clock()
    /** Bytes since then. */
    private var arrived = 0L
    private var lastSound = -SILENCE
    /** No sound before that, and how long it lasts the next time. */
    private var quietUntil = 0L
    private var quiet = 20_000_000L
    private var jam = 0L
    private var jamBytes = 0

    /** False if a picture had to be left out and a new start is needed. */
    fun offer(kind: Int, data: ByteArray, time: Int): Boolean = synchronized(lock) {
        if (closed) return true
        val picture = kind == Kind.PICTURE || kind == Kind.KEY
        if (picture) {
            val jammed = jammed()
            if (jammed || waiting.count { it.kind == Kind.PICTURE || it.kind == Kind.KEY } >= LONGEST) {
                val first = !skipping
                skipping = true
                waiting.removeAll { it.kind == Kind.PICTURE || it.kind == Kind.KEY }
                if (first) slower()
                return false
            }
            if (skipping && kind != Kind.KEY) return false
            skipping = false
        } else if (kind == Kind.SOUND) {
            if (clock() < quietUntil) return true
            lastSound = clock()
            if (waiting.count { it.kind == Kind.SOUND } >= LONGEST_SOUND) waiting.remove(waiting.first { it.kind == Kind.SOUND })
        }
        val packet = Packet(kind, next++, data, time)
        // sound goes before pictures
        val at = if (kind == Kind.SOUND) waiting.indexOfFirst { it.kind == Kind.PICTURE || it.kind == Kind.KEY } else -1
        if (at >= 0) waiting.add(at, packet) else waiting.add(packet)
        lock.notifyAll()
        true
    }

    /** Waits for something to send. After a while without anything, a sign of life. Null once it is closed. */
    fun take(): Packet? = synchronized(lock) {
        val until = clock() + SILENCE
        while (!closed && waiting.isEmpty()) {
            val left = (until - clock()) / 1000
            if (left <= 0) return Packet(Kind.ALIVE, 0, ByteArray(0), 0)
            lock.wait(left)
        }
        if (closed) null else waiting.removeFirst()
    }

    fun sent(packet: Packet) = synchronized(lock) {
        if (packet.number != 0) flying.add(Flying(packet.number, clock(), packet.data.size))
        Unit
    }

    /** The other side has shown everything up to this number. Sound may overtake pictures, so the numbers are not in order. */
    fun seen(number: Int): Unit = synchronized(lock) {
        val packet = flying.find { it.number == number } ?: return
        flying.remove(packet)
        arrived += packet.bytes
        val now = clock()
        if (now - tripSince > 10_000_000) {
            earlierTrip = trip
            trip = Long.MAX_VALUE
            tripSince = now
        }
        trip = minOf(trip, now - packet.at)
        if (jam != 0L) {
            jamBytes += packet.bytes
            if (flying.isEmpty()) jam = 0
        }
    }

    private fun jammed(): Boolean {
        val oldest = flying.minOfOrNull { it.at } ?: return false
        val shortest = minOf(trip, earlierTrip)
        // before the first answer nobody knows how long the way is
        val patience = if (shortest == Long.MAX_VALUE) 1_500_000 else shortest + PATIENCE
        if (jam != 0L) return true
        if (clock() - oldest <= patience) return false
        jam = clock()
        jamBytes = 0
        return true
    }

    private fun slower() {
        val now = clock()
        // Sound is not packed, and on a slow way nothing would be left for the pictures. After a while it is tried again
        if (outside && rate < 2 * SOUND && now >= quietUntil && now - lastSound < 2_000_000) {
            quietUntil = now + quiet
            quiet = minOf(quiet * 2, 300_000_000)
            waiting.removeAll { it.kind == Kind.SOUND }
        }
        rate = maxOf(rate * 6 / 10, if (outside) LEAST_OUTSIDE else LEAST)
        calmSince = clock()
        arrived = 0
    }

    /** Somebody wants another quality. Returns the bits per second to begin with. */
    fun wish(bits: Int): Int = synchronized(lock) {
        most = bits
        rate = if (outside) minOf(rate, bits) else bits
        told = rate
        rate
    }

    /** The way is free again, and only a key picture is missing. A still screen would never give one by itself. */
    val waitsForKey get() = synchronized(lock) { skipping && jam == 0L }

    /** The bits per second to use from now on, if that has changed. */
    fun newRate(): Int? = synchronized(lock) {
        val now = clock()
        val calm = now - calmSince
        if (jam == 0L && !skipping && rate < most && calm > (if (outside) 3_000_000 else 10_000_000)) {
            // a still picture says nothing about what the way carries
            if (!outside || arrived * 8_000_000 / calm > rate / 3) rate = minOf(if (outside) rate * 3 / 2 else rate * 5 / 4, most)
            calmSince = now
            arrived = 0
        }
        if (rate == told) return null
        told = rate
        rate
    }

    fun close() = synchronized(lock) {
        closed = true
        waiting.clear()
        lock.notifyAll()
    }

    companion object {
        private const val LONGEST = 4
        private const val LONGEST_SOUND = 12
        private const val PATIENCE = 250_000L
        private const val SILENCE = 3_000_000L
        const val LEAST = 1_000_000
        const val LEAST_OUTSIDE = 250_000
        const val CAREFUL = 800_000
        private const val SOUND = 1_536_000
    }
}
