package net.devemperor.symbolon.features

import android.Manifest
import android.content.Context
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import android.provider.Settings
import android.util.Log
import androidx.core.content.edit
import java.io.DataInputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import net.devemperor.symbolon.net.LocalNetwork

/**
 * Wireless debugging. It is only on for the moment in which a PC starts the helper, and only PCs that were allowed over a cable
 * get in. Android itself asks whether it may be on in a network, and remembers that if somebody wants it to.
 */
class Wireless(private val context: Context, private val store: SharedPreferences, private val network: LocalNetwork) {
    private val resolver = context.contentResolver

    /** Android has it since version 11. */
    val possible = Build.VERSION.SDK_INT >= 30

    /** The helper has given this app the right to switch it. */
    val permitted get() = possible && context.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS) == PackageManager.PERMISSION_GRANTED

    /** It has worked in this network before, so nobody is asked. */
    val known get() = network.mark?.let { it in networks } == true
    private val networks get() = store.getStringSet(NETWORKS, emptySet())!!

    private var on: Boolean
        get() = Settings.Global.getInt(resolver, SWITCH, 0) == 1
        set(value) {
            Settings.Global.putInt(resolver, SWITCH, if (value) 1 else 0)
        }

    init {
        // the app has ended before it could switch it off again
        close()
    }

    /** Switches it on and says at which port a PC gets in, or null. Takes as long as Android asks, but not longer than [patience]. */
    @Synchronized
    fun open(patience: Long): Int? = runCatching {
        if (!permitted) return null
        val mark = network.mark ?: return null
        if (!on) {
            // whoever has it on all the time keeps it
            store.edit(commit = true) { putBoolean(OPEN, true) }
            on = true
        }
        val port = port(System.nanoTime() + patience * 1_000_000)
        // if it is off again, Android has asked and nobody has said yes
        if (port != null) store.edit { putStringSet(NETWORKS, networks + mark) } else if (!on) store.edit { putStringSet(NETWORKS, networks - mark) }
        if (port == null) close()
        port
    }.onFailure { Log.w("Symbolon", "No wireless debugging", it) }.getOrNull()

    fun close() {
        if (!store.getBoolean(OPEN, false)) return
        runCatching { on = false }.onFailure { Log.w("Symbolon", "Wireless debugging stays on", it) }
        store.edit { remove(OPEN) }
    }

    /** Android announces the port in the network, and tells it to nobody otherwise. */
    private fun port(until: Long): Int? {
        val nsd = context.getSystemService(NsdManager::class.java)
        val found = CopyOnWriteArraySet<String>()
        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(type: String) {}
            override fun onDiscoveryStopped(type: String) {}
            override fun onStartDiscoveryFailed(type: String, error: Int) {}
            override fun onStopDiscoveryFailed(type: String, error: Int) {}
            override fun onServiceLost(service: NsdServiceInfo) {}
            override fun onServiceFound(service: NsdServiceInfo) {
                found += service.serviceName
            }
        }
        nsd.discoverServices(SERVICE, NsdManager.PROTOCOL_DNS_SD, listener)
        try {
            var rounds = 0
            while (System.nanoTime() < until) {
                Thread.sleep(400)
                // nobody has agreed yet
                if (!on) continue
                for (name in found) {
                    val port = resolve(nsd, name)?.takeIf(::here)?.port ?: continue
                    // for a while, Android still announces the port of the last time
                    if (answers(port)) return port
                }
                if (++rounds % 6 == 0) search()?.let { return it }
            }
            return null
        } finally {
            runCatching { nsd.stopServiceDiscovery(listener) }
        }
    }

    /** Looks for the port on this phone itself, which takes a second or two. */
    private fun search(): Int? {
        val next = AtomicInteger(FIRST)
        val port = AtomicInteger()
        List(4) {
            thread(name = "ports") {
                while (port.get() == 0) {
                    val one = next.getAndIncrement()
                    if (one > LAST) break
                    if (answers(one)) port.set(one)
                }
            }
        }.forEach(Thread::join)
        return port.get().takeIf { it != 0 }
    }

    @Suppress("DEPRECATION")
    private fun resolve(nsd: NsdManager, name: String): NsdServiceInfo? {
        val answer = LinkedBlockingQueue<Result<NsdServiceInfo>>()
        val wanted = NsdServiceInfo().apply { serviceName = name; serviceType = SERVICE }
        nsd.resolveService(wanted, object : NsdManager.ResolveListener {
            override fun onResolveFailed(service: NsdServiceInfo, error: Int) {
                answer.put(Result.failure(IllegalStateException("$error")))
            }

            override fun onServiceResolved(service: NsdServiceInfo) {
                answer.put(Result.success(service))
            }
        })
        return answer.poll(2, TimeUnit.SECONDS)?.getOrNull()
    }

    /** Other phones in this network may announce the same. */
    @Suppress("DEPRECATION")
    private fun here(service: NsdServiceInfo) = service.host?.let { runCatching { NetworkInterface.getByInetAddress(it) }.getOrNull() } != null

    /** Greets whoever is there like a PC does, and Android then wants to go on encrypted. */
    private fun answers(port: Int) = runCatching {
        Socket().use {
            it.connect(InetSocketAddress(InetAddress.getLoopbackAddress(), port), 500)
            it.soTimeout = 700
            it.getOutputStream().write(greeting)
            String(ByteArray(4).also(DataInputStream(it.getInputStream())::readFully), Charsets.US_ASCII) == "STLS"
        }
    }.getOrDefault(false)

    /**
     * Android forgets a PC seven days after it was on the cable, even if it comes over the Wi-Fi every day. The developer options
     * have a switch that ends this, and this is the same one. It goes back to what it was before.
     */
    fun remember(always: Boolean) {
        if (!permitted) return
        if (always && !store.contains(FORGETS)) {
            store.edit(commit = true) { putString(FORGETS, Settings.Global.getString(resolver, FORGET).orEmpty()) }
            Settings.Global.putString(resolver, FORGET, "0")
        } else if (!always && store.contains(FORGETS)) {
            Settings.Global.putString(resolver, FORGET, store.getString(FORGETS, null)?.ifEmpty { null })
            store.edit { remove(FORGETS) }
        }
    }

    private companion object {
        /** These two have no public name. */
        const val SWITCH = "adb_wifi_enabled"
        const val FORGET = "adb_allowed_connection_time"
        const val SERVICE = "_adb-tls-connect._tcp"

        /** Android takes one of these for whoever does not care. */
        const val FIRST = 32768
        const val LAST = 60999

        /** The first message of adb, see protocol.txt there: CNXN, the version, the largest message, and who it is. */
        val greeting: ByteArray = "host::\u0000".toByteArray().let { who ->
            val word = 0x4e584e43
            ByteBuffer.allocate(24 + who.size).order(ByteOrder.LITTLE_ENDIAN)
                .putInt(word).putInt(0x01000001).putInt(0x100000).putInt(who.size).putInt(who.sum()).putInt(word.inv()).put(who).array()
        }

        const val OPEN = "wirelessOpen"
        const val NETWORKS = "wirelessNetworks"
        const val FORGETS = "wirelessForgets"
    }
}
