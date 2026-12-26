package net.devemperor.symbolon.net

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkAddress
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiManager
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.nio.ByteBuffer
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.isActive

/** A PC that answered the search. */
data class FoundPc(val id: String, val name: String, val addresses: List<String>, val pairingOpen: Boolean) {
    val address get() = addresses.first()
}

/** The Wi-Fi the phone is in: sockets that really use it, and the search for PCs. For those that are elsewhere there is [far]. */
class LocalNetwork(context: Context, val far: Far) {
    private val connectivity = context.getSystemService(ConnectivityManager::class.java)
    private val wifi = context.applicationContext.getSystemService(WifiManager::class.java)
    // the plain lock has no effect on newer systems, but this one switches off the power saving of the card
    private val lock = wifi.createWifiLock(WifiManager.WIFI_MODE_FULL_LOW_LATENCY, "symbolon").apply { setReferenceCounted(false) }

    /** While something is steered, the Wi-Fi card must not doze between two packets. */
    fun stayAwake(awake: Boolean) = if (awake) lock.acquire() else lock.release()

    @Suppress("DEPRECATION")
    private fun wifiNetwork(): Network? = connectivity.allNetworks.firstOrNull { network ->
        val can = connectivity.getNetworkCapabilities(network) ?: return@firstOrNull false
        (can.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) || can.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) &&
            !can.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
    }

    val available get() = wifiNetwork() != null

    private val _present = MutableStateFlow(available)

    /** The same for pages, which have to change when a Wi-Fi comes or goes. */
    val present = _present.asStateFlow()

    /** Tells this Wi-Fi from others, as well as that is possible without the right to know where the phone is. Null without one. */
    val mark: String?
        get() = wifiNetwork()?.let(connectivity::getLinkProperties)?.let { properties ->
            val router = properties.routes.firstOrNull { it.isDefaultRoute && it.gateway is Inet4Address }?.gateway?.hostAddress
            "${router.orEmpty()} ${properties.domains.orEmpty()}"
        }

    /** The address in the Wi-Fi, for people who look for a mistake. */
    val address get() = ownAddress()?.address?.hostAddress

    @Suppress("DEPRECATION")
    val vpn get() = connectivity.allNetworks.any { connectivity.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true }

    private fun ownAddress(): LinkAddress? = wifiNetwork()?.let(connectivity::getLinkProperties)?.linkAddresses
        ?.firstOrNull { it.address is Inet4Address && !it.address.isLoopbackAddress }

    private val direct = DirectWay()

    /** Called with the id of a PC after the direct way to it has been cleared. */
    @Volatile var onCleared: (String) -> Unit = {}

    /** The PC has answered. */
    fun heard(pc: Pc) = direct.heard(pc.id)

    /**
     * The PC does not answer. Clears the direct way to it, which may be the reason (see [DirectWay]), and says whether
     * it does. That takes [DirectWay.SETTLE].
     */
    fun silent(pc: Pc): Boolean {
        if (!direct.due(pc.id)) return false
        val target = runCatching { toEndpoint(pc.address).address }.getOrNull() ?: return false
        if (!near(target)) return false
        thread(name = "direct-way") {
            // after a while without an answer the phone forgets which card has this address, but the PC has told its cards
            fun ask(on: Boolean) {
                runCatching { wifi.setTdlsEnabled(target, on) }
                for (mac in pc.macs) runCatching { wifi.setTdlsEnabledWithMacAddress(mac, on) }
            }
            ask(true)
            Thread.sleep(DirectWay.SETTLE)
            ask(false)
            onCleared(pc.id)
        }
        return true
    }

    /** Whether nothing but the router is between the phone and this address. */
    private fun near(target: InetAddress): Boolean {
        val own = ownAddress()?.takeIf { it.prefixLength in 1..30 } ?: return false
        return target is Inet4Address && (toInt(own.address) xor toInt(target)) ushr (32 - own.prefixLength) == 0
    }

    /** A socket for packets that go this [way] to the PC. */
    fun openSocket(way: Way): DatagramSocket = way.door?.let(far::openSocket) ?: openSocket(way.address, way.away)

    /** The same for a TCP connection. */
    fun openStream(way: Way): Socket = way.door?.let(far::openStream) ?: openStream(toEndpoint(way.address).address, way.away)

    /**
     * Without this, Android sends through the mobile network as soon as the Wi-Fi has no internet.
     * Addresses outside of the home network (Tailscale and the like) keep the normal way, and so does everything that is meant for [away].
     */
    fun openSocket(target: String?, away: Boolean = false): DatagramSocket {
        val socket = DatagramSocket()
        runCatching { socket.trafficClass = 0xb8 }  // Wi-Fi sends these packets first
        socket.broadcast = true
        val home = !away && (target == null || runCatching { toEndpoint(target).address.isSiteLocalAddress }.getOrDefault(false))
        if (home) runCatching { wifiNetwork()?.bindSocket(socket) }
        return socket
    }

    /** The same for a TCP connection. An address of the home network is not looked for in the mobile network. */
    private fun openStream(target: InetAddress, away: Boolean): Socket {
        val socket = Socket()
        if (away || !target.isSiteLocalAddress) return socket
        val wifi = wifiNetwork()
        if (wifi != null) runCatching { wifi.bindSocket(socket) } else if (onlyMobile()) throw IOException("No Wi-Fi")
        return socket
    }

    /** Neither a Wi-Fi nor a VPN that could lead home, nor something else such as the emulator or a cable. */
    @Suppress("DEPRECATION")
    private fun onlyMobile() = connectivity.allNetworks.mapNotNull(connectivity::getNetworkCapabilities).let { all ->
        all.isNotEmpty() && all.all { it.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) && !it.hasTransport(NetworkCapabilities.TRANSPORT_VPN) }
    }

    /** Looks for a PC that is no longer where it was. Takes up to three seconds. */
    fun locate(id: String): String? = runCatching {
        openSocket(null).use { socket ->
            socket.soTimeout = 100
            val nonce = Crypto.randomBytes(8)
            val sweep = Sweep(nonce)
            val began = Link.now()
            var asked = 0
            val buffer = ByteArray(2048)
            while (Link.now() - began < 3_000_000) {
                if ((Link.now() - began) / 800_000 >= asked) {
                    search(socket, nonce)
                    if (++asked == 2) sweep.start()
                }
                val received = DatagramPacket(buffer, buffer.size)
                try {
                    socket.receive(received)
                    parseAnnounce(buffer, received.length, nonce, received.address)?.takeIf { it.id == id }?.let { return it.address }
                } catch (_: SocketTimeoutException) {
                    // nobody answered in this moment
                }
                while (true) {
                    val found = sweep.next() ?: break
                    if (found.id == id) return found.address
                }
            }
            null
        }
    }.getOrNull()

    /**
     * Calls [onChange] whenever a Wi-Fi appears or goes, and [onHeld] when Android takes the network away from this app or gives
     * it back. It does so while the screen is off, to save power, unless the app is an exception.
     */
    fun watch(onChange: () -> Unit, onHeld: (Boolean) -> Unit) {
        val request = NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI).addTransportType(NetworkCapabilities.TRANSPORT_ETHERNET)
            .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).build()
        connectivity.registerNetworkCallback(request, object : ConnectivityManager.NetworkCallback() {
            // the list of the system may still be the old one at this moment
            private val networks = HashSet<Network>()

            override fun onAvailable(network: Network) {
                networks.add(network)
                _present.value = true
                onChange()
            }

            override fun onLost(network: Network) {
                networks.remove(network)
                _present.value = networks.isNotEmpty()
                onChange()
            }

            override fun onLinkPropertiesChanged(network: Network, properties: android.net.LinkProperties) = onChange()
            override fun onBlockedStatusChanged(network: Network, blocked: Boolean) = onHeld(blocked)
        })
    }

    private fun ask(socket: DatagramSocket, nonce: ByteArray, address: InetAddress, port: Int = Wire.PORT) = runCatching {
        val question = Wire.packet(Wire.DISCOVER) { put(nonce).put(ByteArray(120 - 12)) }
        socket.send(DatagramPacket(question, question.size, address, port))
    }

    private fun toInt(address: InetAddress) = ByteBuffer.wrap(address.address).getInt()
    private fun toAddress(value: Int) = InetAddress.getByAddress(ByteBuffer.allocate(4).putInt(value).array())

    /** The address that reaches every device of the Wi-Fi. */
    fun broadcasts(): List<InetAddress> {
        val own = ownAddress()?.takeIf { it.prefixLength in 1..30 } ?: return emptyList()
        return listOf(toAddress(toInt(own.address) or (-1 ushr own.prefixLength)))
    }

    /** Asks for PCs with a broadcast, and the addresses in [known] directly. */
    fun search(socket: DatagramSocket, nonce: ByteArray, known: List<String> = emptyList()) {
        ask(socket, nonce, InetAddress.getByName("255.255.255.255"))
        for (address in known) runCatching { toEndpoint(address) }.onSuccess { ask(socket, nonce, it.address, it.port) }
        val own = ownAddress() ?: return
        if (own.prefixLength in 1..30) ask(socket, nonce, toAddress(toInt(own.address) or (-1 ushr own.prefixLength)))
    }

    /**
     * Asks every address of the network by itself, because some routers swallow broadcasts. Questions to addresses that
     * nobody has stay in the socket for seconds and hold up everything behind them. That is why this has sockets of its
     * own, and why each of them asks only some of the addresses.
     */
    inner class Sweep(private val nonce: ByteArray) {
        private val heard = ConcurrentLinkedQueue<FoundPc>()
        private val running = AtomicBoolean()

        fun next(): FoundPc? = heard.poll()

        fun start() {
            if (!running.compareAndSet(false, true)) return
            thread(name = "sweep") {
                val sockets = ArrayList<DatagramSocket>()
                try {
                    val ip = toInt(ownAddress()?.address ?: return@thread)
                    val base = ip and 0xffffff00.toInt()
                    for (block in (1..254).chunked(64)) {
                        val socket = openSocket(null).also(sockets::add)
                        for (last in block) if (base + last != ip) ask(socket, nonce, toAddress(base + last))
                        listen(socket)
                    }
                    // a PC that saves power may take longer
                    sockets.forEach(::listen)
                } catch (_: IOException) {
                    // the Wi-Fi went away, the next round will tell
                } finally {
                    sockets.forEach(DatagramSocket::close)
                    running.set(false)
                }
            }
        }

        private fun listen(socket: DatagramSocket) {
            val buffer = ByteArray(2048)
            val until = Link.now() + 200_000
            while (true) {
                val left = (until - Link.now()) / 1000
                if (left <= 0) return
                socket.soTimeout = left.toInt()
                val received = DatagramPacket(buffer, buffer.size)
                try {
                    socket.receive(received)
                } catch (_: SocketTimeoutException) {
                    return
                }
                parseAnnounce(buffer, received.length, nonce, received.address)?.let(heard::add)
            }
        }
    }

    /** All PCs that answer, as long as somebody collects. */
    fun discover(): Flow<List<FoundPc>> = flow {
        val found = LinkedHashMap<String, Pair<FoundPc, Long>>()
        var shown: List<FoundPc>? = null
        while (currentCoroutineContext().isActive) {
            val socket = openSocket(null)
            try {
                socket.soTimeout = 100
                val nonce = Crypto.randomBytes(8)
                val began = Link.now()
                var last = 0L
                var round = 0
                val buffer = ByteArray(2048)
                val sweep = Sweep(nonce)
                // the same PC may answer from several addresses: remember them all
                fun heard(pc: FoundPc) {
                    val known = found[pc.id]?.first?.addresses.orEmpty()
                    found[pc.id] = pc.copy(addresses = (known + pc.addresses).distinct()) to Link.now()
                }
                // a new socket now and then, the phone may have changed its network
                while (currentCoroutineContext().isActive && Link.now() - began < 15_000_000) {
                    val time = Link.now()
                    if (time - last > 1_000_000) {
                        last = time
                        search(socket, nonce, found.values.flatMap { it.first.addresses })
                        if (found.isEmpty() && round % 4 == 1) sweep.start()
                        round++
                    }
                    val received = DatagramPacket(buffer, buffer.size)
                    try {
                        socket.receive(received)
                        parseAnnounce(buffer, received.length, nonce, received.address)?.let(::heard)
                    } catch (_: SocketTimeoutException) {
                        // nobody answered in this moment
                    }
                    while (true) heard(sweep.next() ?: break)
                    found.values.removeAll { (_, seen) -> time - seen > 5_000_000 }
                    val now = found.values.map { it.first }
                    if (now != shown) {
                        shown = now
                        emit(now)
                    }
                }
            } finally {
                socket.close()
            }
        }
    }.flowOn(Dispatchers.IO)

    companion object {
        /** "192.168.0.20", or with another port "192.168.0.20:47999". */
        fun toEndpoint(address: String): InetSocketAddress =
            InetSocketAddress(InetAddress.getByName(address.substringBefore(':')), address.substringAfter(':', "").toIntOrNull() ?: Wire.PORT)

        fun toText(address: InetSocketAddress): String =
            address.address.hostAddress.orEmpty() + if (address.port == Wire.PORT) "" else ":${address.port}"

        fun parseAnnounce(data: ByteArray, length: Int, nonce: ByteArray, from: InetAddress): FoundPc? {
            val content = Wire.open(data, length, Wire.ANNOUNCE) ?: return null
            return runCatching {
                if (!content.take(8).contentEquals(nonce)) return null
                val id = content.take(16).toHex()
                val flags = content.get().toInt()
                FoundPc(id, content.takeString(), listOf(from.hostAddress ?: return null), flags and 1 != 0)
            }.getOrNull()
        }
    }
}
