package net.devemperor.symbolon.net

import java.io.BufferedInputStream
import java.io.Closeable
import java.io.DataInputStream
import java.io.IOException
import java.net.Socket
import java.nio.ByteBuffer
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import org.json.JSONObject

/** Something one side tells the other: what it is about as JSON, and a picture or the like as [blob]. */
class Message(val body: JSONObject, val blob: ByteArray = ByteArray(0)) {
    val type: String get() = body.optString("type")
    fun text(name: String): String = body.optString(name)
}

/** The PC does not know this phone, or no longer. */
class NotPaired : IOException("Not paired")

/**
 * One encrypted TCP connection to the PC, see docs/PROTOCOL.md. Whole pieces go in and come out. One thread may read
 * while another one writes.
 */
class SecureSocket private constructor(private val socket: Socket, receiveKey: ByteArray, sendKey: ByteArray, /** Not in the Wi-Fi. */ val outside: Boolean) : Closeable {
    private class Direction(key: ByteArray, private val mode: Int) {
        private val key = SecretKeySpec(key, "AES")
        private val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        private var counter = 0L

        fun next(head: ByteArray, data: ByteArray, length: Int, out: ByteArray, at: Int): Int {
            cipher.init(mode, key, GCMParameterSpec(128, ByteBuffer.allocate(12).putInt(0).putLong(counter++).array()))
            cipher.updateAAD(head)
            return cipher.doFinal(data, 0, length, out, at)
        }
    }

    private val input = DataInputStream(BufferedInputStream(socket.getInputStream(), 65536))
    private val output = socket.getOutputStream()
    private val incoming = Direction(receiveKey, Cipher.DECRYPT_MODE)
    private val outgoing = Direction(sendKey, Cipher.ENCRYPT_MODE)
    private var writeBuffer = ByteArray(0)

    val address: String get() = socket.inetAddress.hostAddress.orEmpty()

    fun read(): ByteArray {
        val length = input.readInt()
        if (length !in 16..LARGEST) throw IOException("Strange length $length")
        val sealed = ByteArray(length)
        input.readFully(sealed)
        moved = System.nanoTime()
        val plain = ByteArray(length - 16)
        try {
            incoming.next(ByteBuffer.allocate(4).putInt(length).array(), sealed, length, plain, 0)
        } catch (e: java.security.GeneralSecurityException) {
            throw IOException("Damaged", e)
        }
        return plain
    }

    @Synchronized
    fun write(plain: ByteArray, length: Int = plain.size) {
        val total = length + 16
        if (writeBuffer.size < total + 4) writeBuffer = ByteArray(total + 4)
        val head = ByteBuffer.allocate(4).putInt(total).array()
        head.copyInto(writeBuffer)
        outgoing.next(head, plain, length, writeBuffer, 4)
        writing = System.nanoTime()
        output.write(writeBuffer, 0, total + 4)
        writing = 0
        moved = System.nanoTime()
        if (writeBuffer.size > 2 * PIECE) writeBuffer = ByteArray(0)
    }

    /** Since when, or 0. */
    @Volatile private var writing = 0L
    @Volatile private var awaiting = 0L
    /** For seconds, nothing has moved, although there is something to write or to expect. */
    val stuck get() = listOf(writing, awaiting).any { it != 0L && System.nanoTime() - it > 4_000_000_000 }

    @Volatile private var moved = System.nanoTime()
    /** Within the last seconds, something has gone through. */
    val busy get() = System.nanoTime() - moved < 15_000_000_000

    /** The next piece of something the other side has announced, and sends without a break. */
    fun readNext(): ByteArray {
        awaiting = System.nanoTime()
        return read().also { awaiting = 0 }
    }

    fun readMessage(): Message {
        val content = ByteBuffer.wrap(read())
        val size = content.getInt()
        if (size !in 0..content.remaining()) throw IOException("Strange message")
        val json = content.take(size).decodeToString()
        return Message(JSONObject(json.ifEmpty { "{}" }), content.take(content.remaining()))
    }

    fun writeMessage(message: Message) {
        val json = message.body.toString().toByteArray()
        write(ByteBuffer.allocate(4 + json.size + message.blob.size).putInt(json.size).put(json).put(message.blob).array())
    }

    fun setTimeout(milliseconds: Int) {
        socket.soTimeout = milliseconds
    }

    /** Called when this side is done with it. */
    @Volatile var onClose: () -> Unit = {}

    /** Nothing more will be written. The other side still gets everything up to here, which it would not after [close]. */
    fun finish() {
        runCatching { socket.shutdownOutput() }
    }

    override fun close() {
        runCatching { socket.close() }
        onClose()
    }

    companion object {
        const val PIECE = 256 * 1024
        private const val LARGEST = 8 * 1024 * 1024

        /** [ticket] is the number the PC has given for this connection, or 0. */
        fun connect(network: LocalNetwork, way: Way, pc: Pc, phoneId: ByteArray, ticket: Int = 0): SecureSocket {
            val socket = network.openStream(way)
            try {
                socket.connect(LocalNetwork.toEndpoint(way.address), 4000)
                socket.tcpNoDelay = true
                socket.keepAlive = true
                socket.soTimeout = 6000
                val key = pc.key.fromHex()
                val keys = ExchangeKeys()
                val nonce = Crypto.randomBytes(16)
                val unsigned = Wire.packet(Wire.CHANNEL_HELLO) { put(phoneId).put(keys.publicBytes).put(nonce).putInt(ticket) }
                val hello = unsigned + Crypto.hmac(key, "channel".toByteArray(), unsigned)
                socket.getOutputStream().write(hello)

                val input = DataInputStream(socket.getInputStream())
                val head = ByteArray(4 + 16 + 16).also(input::readFully)
                if (Wire.typeOf(head, head.size) == Wire.UNKNOWN) throw NotPaired()
                if (Wire.typeOf(head, head.size) != Wire.CHANNEL_WELCOME) throw IOException("Strange answer")
                val answer = head + ByteArray(65 - 16 + 16 + 32).also(input::readFully)
                val signed = answer.copyOf(answer.size - 32)
                if (!Crypto.same(answer.copyOfRange(answer.size - 32, answer.size), Crypto.hmac(key, "channel welcome".toByteArray(), hello, signed)))
                    throw IOException("Not the right PC")
                val content = ByteBuffer.wrap(signed, 20, signed.size - 20)
                val pcPublic = content.take(65)
                val pcNonce = content.take(16)
                val session = Crypto.hkdf(keys.agree(pcPublic) + key, nonce + pcNonce, "symbolon channel", 64)
                socket.soTimeout = 0
                return SecureSocket(socket, session.copyOfRange(32, 64), session.copyOf(32), way.away)
            } catch (e: Throwable) {
                runCatching { socket.close() }
                throw e
            }
        }
    }
}
