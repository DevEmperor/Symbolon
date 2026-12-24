package net.devemperor.symbolon.features

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import android.security.keystore.UserNotAuthenticatedException
import android.util.Log
import java.io.IOException
import java.math.BigInteger
import java.nio.ByteBuffer
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.Signature
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import net.devemperor.symbolon.Feature
import net.devemperor.symbolon.Hub
import net.devemperor.symbolon.PcLink
import net.devemperor.symbolon.R
import net.devemperor.symbolon.core.Vt
import net.devemperor.symbolon.net.Message
import net.devemperor.symbolon.net.SecureSocket
import net.devemperor.symbolon.net.fromHex
import net.devemperor.symbolon.net.toHex
import net.devemperor.symbolon.ui.Palette
import org.json.JSONArray
import org.json.JSONObject

/** A shell that runs on the PC. */
data class Shell(val number: Int, val name: String)

/** What a PC says about its terminals. */
data class PcShells(val allowed: Boolean, val shells: List<Shell> = emptyList(), /** Somebody has to press "Allow" there. */ val asked: Boolean = false)

/** The terminal on the screen. */
data class TerminalState(val pc: String, val session: Session, val phase: Phase, val error: String = "", val exit: Int = 0) {
    enum class Phase {
        CONNECTING,
        /** The owner of the phone has to show up. */
        IDENTITY,
        OPEN,
        /** The connection has broken off, it comes back by itself. */
        LOST,
        /** The shell has ended. */
        OVER,
        FAILED,
    }

    /** What a shell has said so far, kept while the app runs. [vt] is also the lock for it. */
    class Session(@Volatile var number: Int, columns: Int, rows: Int, reply: (String) -> Unit) {
        val vt = Vt(columns, rows, reply).apply {
            textColour = Palette.TERMINAL_TEXT and 0xffffff
            groundColour = Palette.TERMINAL_GROUND and 0xffffff
        }
        /** How many bytes of it have arrived. */
        @Volatile var have = 0L
        /** It gets to know what was said before, in the sizes the screen had at that time. */
        @Volatile var past = false
    }
}

/**
 * The terminal of the PC. It has to be allowed there first, and for each opening the owner of the phone has to show up:
 * the key that proves this lies in the secure hardware, which only uses it right after a fingerprint or the PIN.
 */
class Terminals(hub: Hub) : Feature(hub) {
    /** By the id of the PC. One that says nothing about terminals is too old for them. */
    val shells = MutableStateFlow<Map<String, PcShells>>(emptyMap())
    val shown = MutableStateFlow<TerminalState?>(null)

    /** Called from any thread when the terminal on the screen looks different. */
    @Volatile var onChange: () -> Unit = {}

    private val sessions = ConcurrentHashMap<String, TerminalState.Session>()
    private val last = ConcurrentHashMap<String, Int>()
    private val grants = ConcurrentHashMap<String, String>()

    /** What is being shown, a new one with every change. */
    private class Showing(val pc: PcLink, val session: TerminalState.Session) {
        val outgoing = LinkedBlockingQueue<ByteArray>()
        @Volatile var stream: SecureSocket? = null
    }

    @Volatile private var showing: Showing? = null
    @Volatile private var columns = 80
    @Volatile private var rows = 24
    private val measured = CountDownLatch(1)

    // --- what the PC says -----------------------------------------------------------------------------------

    override fun received(pc: PcLink, message: Message): Boolean {
        if (message.type != "terminals") return false
        val list = message.body.optJSONArray("shells") ?: JSONArray()
        val open = (0 until list.length()).map(list::getJSONObject).map { Shell(it.getInt("number"), it.optString("name")) }
        val allowed = message.body.optBoolean("allowed")
        shells.update { it + (pc.id to PcShells(allowed, open, asked = !allowed && it[pc.id]?.asked == true)) }
        val numbers = open.map { it.number }
        sessions.keys.removeAll { key -> key.startsWith(pc.id) && key.substringAfter(' ').toInt() !in numbers && sessions[key] !== shown.value?.session }
        return true
    }

    override fun disconnected(pc: PcLink) = shells.update { it - pc.id }

    /** Asks the PC to allow it from now on. */
    fun request(pc: PcLink) {
        try {
            pc.send("terminal-ask", JSONObject().put("key", publicKey(pc.id).toHex()))
            shells.update { it + (pc.id to (it[pc.id] ?: PcShells(false)).copy(asked = true)) }
        } catch (e: Exception) {
            Log.w("Symbolon", "No key for the terminal", e)
        }
    }

    /** The PC is not paired any more. */
    fun forget(pc: String) {
        if (showing?.pc?.id == pc) leave()
        grants -= pc
        last -= pc
        sessions.keys.removeAll { it.startsWith(pc) }
        dropKey(pc)
    }

    /** The screen has gone dark, whoever comes next has to show up again. */
    fun darkened() = grants.clear()

    // --- the one on the screen ------------------------------------------------------------------------------

    /** The size of the screen in characters. */
    fun resize(columns: Int, rows: Int) {
        this.columns = columns
        this.rows = rows
        measured.countDown()
        val now = showing ?: return
        synchronized(now.session.vt) { if (!now.session.past) now.session.vt.resize(columns, rows) }
        now.outgoing += size()
    }

    private fun size(): ByteArray = ByteBuffer.allocate(5).put(SIZE).putShort(columns.toShort()).putShort(rows.toShort()).array()

    /** Shows the one that was used last, or a new one. */
    fun resume(pc: PcLink) {
        val before = shown.value
        if (before?.pc == pc.id && before.phase in listOf(TerminalState.Phase.OVER, TerminalState.Phase.FAILED)) return
        val open = shells.value[pc.id]?.shells.orEmpty().map { it.number }
        open(pc, last[pc.id]?.takeIf { it in open } ?: open.lastOrNull() ?: 0)
    }

    /** Shows the terminal with this number, or a new one for 0. */
    @Synchronized
    fun open(pc: PcLink, number: Int) {
        leave()
        lateinit var now: Showing
        val session = sessions["${pc.id} $number"].takeIf { number != 0 } ?: TerminalState.Session(number, columns, rows) { if (showing === now) type(it) }
        now = Showing(pc, session)
        showing = now
        tell(now, TerminalState.Phase.CONNECTING)
        thread(name = "terminal") {
            // it begins in the right size, otherwise the first line would be written twice
            measured.await(1500, TimeUnit.MILLISECONDS)
            synchronized(session.vt) { session.vt.resize(columns, rows) }
            run(now)
        }
    }

    /** Nobody looks at it any more. The shell goes on. */
    @Synchronized
    fun leave() {
        val before = showing ?: return
        showing = null
        before.outgoing += END_OF_QUEUE
        before.stream?.let { stream -> thread(name = "terminal-close") { stream.close() } }
    }

    /** The names change with what runs in them. */
    fun refresh(pc: PcLink) = pc.send("terminals-wanted")

    /** Closes the one on the screen, together with what runs in it, and shows another one. False if there is none. */
    fun close(pc: PcLink): Boolean {
        val number = shown.value?.session?.number ?: return false
        clear()
        last -= pc.id
        pc.send("terminal-end", JSONObject().put("number", number))
        shells.update { all -> all[pc.id]?.let { all + (pc.id to it.copy(shells = it.shells.filter { shell -> shell.number != number })) } ?: all }
        val next = shells.value[pc.id]?.shells?.lastOrNull() ?: return false
        open(pc, next.number)
        return true
    }

    /** The page begins afresh. */
    fun clear() {
        leave()
        shown.value = null
    }

    /** Without a connection it is lost: nothing may happen on the PC long after it was typed. */
    fun type(text: String) {
        if (text.isNotEmpty() && shown.value?.phase == TerminalState.Phase.OPEN) showing?.outgoing?.add(byteArrayOf(TYPED) + text.toByteArray())
    }

    fun paste(text: String) {
        val session = showing?.session ?: return
        val clean = text.replace("\r\n", "\r").replace('\n', '\r').filter { it >= ' ' || it == '\r' || it == '\t' }
        type(if (synchronized(session.vt) { session.vt.bracketedPaste }) "\u001b[200~$clean\u001b[201~" else clean)
    }

    private fun tell(from: Showing, phase: TerminalState.Phase, error: String = "", exit: Int = 0) {
        if (showing === from) shown.value = TerminalState(from.pc.id, from.session, phase, error, exit)
        onChange()
    }

    /** The PC does not want to. It says why. */
    private class Refused(reason: String) : IOException(reason)

    private fun run(now: Showing) {
        while (showing === now) {
            try {
                val exit = connect(now)
                if (exit != null) return tell(now, TerminalState.Phase.OVER, exit = exit)
            } catch (_: UserNotAuthenticatedException) {
                return tell(now, TerminalState.Phase.IDENTITY)
            } catch (e: KeyPermanentlyInvalidatedException) {
                // the screen lock of the phone was removed in the meantime
                Log.w("Symbolon", "The key for the terminal is not valid any more", e)
                dropKey(now.pc.id)
                shells.update { it + (now.pc.id to PcShells(false)) }
                return
            } catch (e: Refused) {
                return tell(now, TerminalState.Phase.FAILED, e.message.orEmpty())
            } catch (e: IOException) {
                Log.i("Symbolon", "The terminal has lost its connection: ${e.message}")
            } catch (e: Exception) {
                Log.w("Symbolon", "The terminal does not work", e)
                return tell(now, TerminalState.Phase.FAILED, context.getString(R.string.terminal_failed))
            } finally {
                now.stream?.close()
                now.stream = null
            }
            if (showing !== now) return
            tell(now, TerminalState.Phase.LOST)
            do Thread.sleep(700) while (showing === now && !now.pc.connected)
        }
    }

    /** Returns when the connection is over, with what the shell has returned if that was the reason. */
    private fun connect(now: Showing): Int? {
        val pc = now.pc
        val session = now.session
        val request = JSONObject().put("kind", "terminal").put("number", session.number).put("have", session.have).put("columns", columns).put("rows", rows)
        grants[pc.id]?.let { request.put("grant", it) }
        val stream = pc.openStream(request)
        now.stream = stream
        if (showing !== now) return null

        fun answer(): JSONObject = stream.readMessage().body.also { if (!it.optBoolean("ok")) throw Refused(it.optString("error")) }
        var answer = answer()
        if (answer.has("challenge")) {
            stream.writeMessage(Message(JSONObject().put("signature", sign(pc.id, answer.getString("challenge").fromHex()).toHex())))
            answer = answer()
        }
        grants[pc.id] = answer.getString("grant")
        val begin = answer()
        session.number = begin.getInt("number")
        session.have = begin.getLong("at")
        sessions["${pc.id} ${session.number}"] = session
        last[pc.id] = session.number
        // what the shell has said before this app knew it has been answered long ago
        val end = begin.optLong("end")
        synchronized(session.vt) {
            if (begin.optBoolean("fresh")) session.vt.reset()
            session.past = session.have < end
            session.vt.mute = session.past && (begin.optBoolean("fresh") || session.have == 0L)
        }
        now.outgoing.clear()
        now.outgoing += size()
        if (showing !== now) return null
        val writer = thread(name = "terminal-write") {
            try {
                while (true) {
                    var piece = now.outgoing.poll(25, TimeUnit.SECONDS) ?: byteArrayOf(ALIVE)
                    // the keyboard slides in and changes the size many times. Programs draw everything again each time, the last one is enough
                    while (piece.isNotEmpty() && piece[0] == SIZE) {
                        val next = now.outgoing.poll(80, TimeUnit.MILLISECONDS) ?: break
                        if (next.isEmpty() || next[0] != SIZE) stream.write(piece)
                        piece = next
                    }
                    if (piece.isEmpty()) break
                    stream.write(piece)
                }
            } catch (_: Exception) {
                stream.close()
            }
        }
        stream.setTimeout(0)
        tell(now, TerminalState.Phase.OPEN)
        try {
            while (true) {
                val piece = stream.read()
                if (piece.isEmpty()) continue
                if (piece[0] == OVER) return ByteBuffer.wrap(piece, 1, 4).getInt()
                if (piece[0] == SIZED) {
                    val size = ByteBuffer.wrap(piece, 1, 4)
                    synchronized(session.vt) { if (session.past) session.vt.resize(size.getShort().toInt().coerceIn(2, 1000), size.getShort().toInt().coerceIn(2, 500)) }
                    continue
                }
                synchronized(session.vt) {
                    // the answers to what is new must not get lost with those to what is old
                    val known = (end - session.have).coerceIn(0, piece.size - 1L).toInt()
                    session.vt.feed(piece, 1, 1 + known)
                    if (session.past && session.have + known >= end) present(session)
                    session.vt.feed(piece, 1 + known, piece.size)
                }
                session.have += piece.size - 1
                now.outgoing += ByteBuffer.allocate(9).put(CONFIRMED).putLong(session.have).array()
                if (showing === now && !session.past) onChange()
            }
        } finally {
            stream.close()
            synchronized(session.vt) { if (session.past) present(session) }
            // the next connection has a writer of its own
            writer.interrupt()
            writer.join(1000)
        }
    }

    /** Everything that was said before has arrived. */
    private fun present(session: TerminalState.Session) {
        session.past = false
        session.vt.mute = false
        session.vt.resize(columns, rows)
    }

    // --- the key --------------------------------------------------------------------------------------------

    private val store get() = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
    private fun alias(pc: String) = "terminal $pc"

    private fun publicKey(pc: String): ByteArray {
        val name = alias(pc)
        val key = store.getCertificate(name)?.publicKey ?: KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, "AndroidKeyStore").run {
            initialize(KeyGenParameterSpec.Builder(name, KeyProperties.PURPOSE_SIGN).apply {
                setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
                setDigests(KeyProperties.DIGEST_SHA256)
                setUserAuthenticationRequired(true)
                if (android.os.Build.VERSION.SDK_INT >= 30) setUserAuthenticationParameters(SECONDS, KeyProperties.AUTH_BIOMETRIC_STRONG or KeyProperties.AUTH_DEVICE_CREDENTIAL)
                else @Suppress("DEPRECATION") setUserAuthenticationValidityDurationSeconds(SECONDS)
            }.build())
            generateKeyPair().public
        }
        val point = (key as ECPublicKey).w
        return byteArrayOf(4) + point.affineX.to32() + point.affineY.to32()
    }

    private fun BigInteger.to32() = toByteArray().let { bytes -> ByteArray(maxOf(0, 32 - bytes.size)) + bytes.takeLast(32) }

    private fun sign(pc: String, challenge: ByteArray): ByteArray {
        val key = store.getKey(alias(pc), null) as? PrivateKey ?: throw KeyPermanentlyInvalidatedException()
        return Signature.getInstance("SHA256withECDSA").run {
            initSign(key)
            update("symbolon terminal".toByteArray() + pc.fromHex() + hub.phoneId + challenge)
            sign()
        }
    }

    private fun dropKey(pc: String) {
        runCatching { store.deleteEntry(alias(pc)) }
    }

    private companion object {
        /** So long after a fingerprint or the PIN the key works. */
        const val SECONDS = 10

        // what a piece is about, see docs/PROTOCOL.md
        const val TYPED: Byte = 0
        const val SIZE: Byte = 1
        const val CONFIRMED: Byte = 2
        const val ALIVE: Byte = 4
        const val OVER: Byte = 1
        const val SIZED: Byte = 2
        val END_OF_QUEUE = ByteArray(0)
    }
}
