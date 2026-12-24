package net.devemperor.symbolon.net

import java.math.BigInteger
import java.nio.ByteBuffer
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.interfaces.ECPrivateKey
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECPoint
import java.security.spec.ECPublicKeySpec
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** The packets of docs/PROTOCOL.md. */
object Wire {
    const val PORT = 47820
    const val VERSION: Byte = 1
    const val MAX_PACKET = 1300

    const val DISCOVER = 0x01
    const val ANNOUNCE = 0x02
    const val PAIR_START = 0x10
    const val PAIR_ANSWER = 0x11
    const val PAIR_REVEAL = 0x12
    const val PAIR_STATE = 0x13
    const val HELLO = 0x20
    const val WELCOME = 0x21
    const val UNKNOWN = 0x22
    const val CHANNEL_HELLO = 0x28
    const val CHANNEL_WELCOME = 0x29
    const val KNOCK = 0x2a
    const val DATA = 0x30

    const val EVENT_BUTTON = 1
    const val EVENT_KEY = 2
    const val EVENT_TEXT = 3
    const val EVENT_ERASE = 4
    const val EVENT_ACTION = 5
    const val EVENT_PEN = 6
    const val EVENT_PAD = 7

    const val PEN_NEAR = 1
    const val PEN_DOWN = 2
    const val PEN_BUTTON = 4
    const val PEN_ERASER = 8

    const val PC_INFO = 1
    const val PC_RUMBLE = 2

    const val FLAG_HELD = 1
    const val FLAG_PAUSED = 1
    const val FLAG_GOODBYE = 2

    fun packet(type: Int, build: ByteBuffer.() -> Unit): ByteArray {
        val buffer = ByteBuffer.allocate(2048)
        buffer.put('S'.code.toByte()).put('Y'.code.toByte()).put(VERSION).put(type.toByte())
        buffer.build()
        return buffer.array().copyOf(buffer.position())
    }

    /** The content of a packet after its header, or null if it is something else. */
    fun open(data: ByteArray, length: Int, type: Int): ByteBuffer? {
        if (typeOf(data, length) != type) return null
        return ByteBuffer.wrap(data, 4, length - 4)
    }

    fun typeOf(data: ByteArray, length: Int): Int =
        if (length < 4 || data[0] != 'S'.code.toByte() || data[1] != 'Y'.code.toByte() || data[2] != VERSION) -1 else data[3].toInt()
}

fun ByteBuffer.take(count: Int) = ByteArray(count).also { get(it) }

fun ByteBuffer.putString(text: String) {
    // at most 80 bytes, not cut through a letter
    var short = text
    while (short.toByteArray().size > 80) short = short.dropLast(1)
    val bytes = short.toByteArray()
    put(bytes.size.toByte()).put(bytes)
}

fun ByteBuffer.takeString() = take(get().toInt() and 0xff).decodeToString()

fun ByteArray.toHex() = joinToString("") { "%02x".format(it) }

fun String.fromHex() = chunked(2).map { it.toInt(16).toByte() }.toByteArray()

object Crypto {
    private val random = SecureRandom()

    fun randomBytes(count: Int) = ByteArray(count).also(random::nextBytes)

    fun sha256(vararg parts: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").run {
        parts.forEach(::update)
        digest()
    }

    fun hmac(key: ByteArray, vararg parts: ByteArray): ByteArray = Mac.getInstance("HmacSHA256").run {
        init(SecretKeySpec(key, "HmacSHA256"))
        parts.forEach(::update)
        doFinal()
    }

    fun hkdf(secret: ByteArray, salt: ByteArray, info: String, length: Int): ByteArray {
        val prk = hmac(salt, secret)
        var out = ByteArray(0)
        var block = ByteArray(0)
        var i = 1
        while (out.size < length) {
            block = hmac(prk, block, info.toByteArray(), byteArrayOf(i.toByte()))
            out += block
            i++
        }
        return out.copyOf(length)
    }

    fun same(a: ByteArray, b: ByteArray) = MessageDigest.isEqual(a, b)
}

/** A P-256 key pair for one pairing or one session. */
class ExchangeKeys {
    private val private: ECPrivateKey
    private val public: ECPublicKey

    init {
        val pair = KeyPairGenerator.getInstance("EC").run {
            initialize(ECGenParameterSpec("secp256r1"))
            generateKeyPair()
        }
        private = pair.private as ECPrivateKey
        public = pair.public as ECPublicKey
    }

    /** 0x04, x, y */
    val publicBytes: ByteArray = byteArrayOf(4) + public.w.affineX.to32() + public.w.affineY.to32()

    fun agree(other: ByteArray): ByteArray {
        val point = ECPoint(BigInteger(1, other.copyOfRange(1, 33)), BigInteger(1, other.copyOfRange(33, 65)))
        val key = KeyFactory.getInstance("EC").generatePublic(ECPublicKeySpec(point, public.params))
        return KeyAgreement.getInstance("ECDH").run {
            init(private)
            doPhase(key, true)
            generateSecret()
        }
    }

    private fun BigInteger.to32(): ByteArray {
        val bytes = toByteArray()
        return if (bytes.size > 32) bytes.copyOfRange(bytes.size - 32, bytes.size) else ByteArray(32 - bytes.size) + bytes
    }
}

/** AES-256-GCM for one direction of a session. Not thread-safe. */
class PacketCipher(key: ByteArray) {
    private val key = SecretKeySpec(key, "AES")
    private val cipher = Cipher.getInstance("AES/GCM/NoPadding")

    fun seal(counter: Long, header: ByteArray, plain: ByteArray): ByteArray {
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, nonce(counter)))
        cipher.updateAAD(header)
        return cipher.doFinal(plain)
    }

    /** Throws if the packet was changed or belongs to another session. */
    fun open(counter: Long, header: ByteArray, sealed: ByteArray): ByteArray {
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, nonce(counter)))
        cipher.updateAAD(header)
        return cipher.doFinal(sealed)
    }

    private fun nonce(counter: Long) = ByteBuffer.allocate(12).putInt(0).putLong(counter).array()
}
