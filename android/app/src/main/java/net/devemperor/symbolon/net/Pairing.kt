package net.devemperor.symbolon.net

import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetSocketAddress
import java.net.SocketTimeoutException
import java.nio.ByteBuffer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Gets to know a PC: both sides show the same six digits, and somebody confirms that on both. With an [invitation]
 * from the QR code of the PC nobody has to compare anything, since both sides prove that they know its secret.
 */
class Pairing(
    scope: CoroutineScope,
    private val network: LocalNetwork,
    private val phoneId: ByteArray,
    private val phoneName: String,
    /** All addresses the PC was heard from, for example cable and Wi-Fi. Not each of them has to work. */
    private val addresses: List<String>,
    private val invitation: Invitation? = null,
) {
    sealed interface State {
        data object Asking : State
        data class Compare(val code: String, val pcName: String, val confirmed: Boolean) : State
        data class Done(val pc: Pc) : State

        /** The PC is there but does not take new phones at the moment. */
        data object Closed : State
        data object NoAnswer : State
        data object Refused : State

        /** The QR code was used before, or the PC shows a new one by now. */
        data object Expired : State
    }

    private val mutableState = MutableStateFlow<State>(State.Asking)
    val state: StateFlow<State> = mutableState

    @Volatile private var confirmed = false
    private val job = scope.launch(Dispatchers.IO) {
        try {
            network.openSocket(addresses.first()).use { run(it) }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // no Wi-Fi, or an answer that makes no sense
            mutableState.value = State.NoAnswer
        }
    }

    fun confirm() {
        confirmed = true
        (state.value as? State.Compare)?.let { mutableState.value = it.copy(confirmed = true) }
    }

    fun cancel() = job.cancel()

    private suspend fun CoroutineScope.run(socket: DatagramSocket) {
        val targets = addresses.map(LocalNetwork::toEndpoint)
        var target = targets.first()
        socket.soTimeout = 150
        val buffer = ByteArray(2048)

        fun ask(packet: ByteArray, answer: Int): ByteBuffer? {
            runCatching { socket.send(DatagramPacket(packet, packet.size, target)) }
            val until = Link.now() + 250_000
            while (Link.now() < until) {
                val received = DatagramPacket(buffer, buffer.size)
                try {
                    socket.receive(received)
                } catch (_: SocketTimeoutException) {
                    continue
                }
                val content = Wire.open(buffer, received.length, answer) ?: continue
                if (content.remaining() >= 16 && content.take(16).contentEquals(phoneId)) {
                    target = received.socketAddress as InetSocketAddress  // this one works
                    return content
                }
            }
            return null
        }

        val keys = ExchangeKeys()
        val nonce = Crypto.randomBytes(16)
        val start = Wire.packet(Wire.PAIR_START) {
            put(phoneId).put(Crypto.sha256(keys.publicBytes, nonce))
            putString(phoneName)
        }
        var answer: ByteBuffer? = null
        var closed = false
        val began = Link.now()
        while (isActive && answer == null) {
            val content = ask(start, Wire.PAIR_ANSWER)
            // in another network, the same address may belong to another PC
            val other = content != null && invitation != null && content.duplicate().run { get(); take(16).toHex() } != invitation.pcId
            if (content != null && !other) {
                // closed: keep asking, the user is just opening the pairing on the PC
                closed = content.get().toInt() != 0
                if (!closed) answer = content
                if (closed) delay(300)
            } else {
                target = targets[(targets.indexOf(target) + 1) % targets.size]
            }
            if (answer == null) {
                if (closed) mutableState.value = State.Closed
                else if (Link.now() - began > 4_000_000) mutableState.value = State.NoAnswer
            }
        }
        val content = answer ?: return
        val pcId = content.take(16)
        val pcPublic = content.take(65)
        val pcNonce = content.take(16)
        val pcName = content.takeString()

        val key = Crypto.hkdf(keys.agree(pcPublic), nonce + pcNonce, "symbolon pair", 32)
        val digest = Crypto.sha256("symbolon code".toByteArray(), keys.publicBytes, pcPublic, nonce, pcNonce, phoneId, pcId)
        val number = (ByteBuffer.wrap(digest).getInt().toLong() and 0xffffffffL) % 1_000_000
        if (invitation == null) mutableState.value = State.Compare("%06d".format(number), pcName, false)
        fun prove(who: String, state: ByteArray = ByteArray(0)) =
            Crypto.hmac(invitation!!.secret, who.toByteArray(), keys.publicBytes, pcPublic, nonce, pcNonce, phoneId, pcId, state)

        var lastAnswer = Link.now()
        while (isActive) {
            val yes = byteArrayOf(if (confirmed || invitation != null) 1 else 0)
            val reveal = Wire.packet(Wire.PAIR_REVEAL) {
                put(phoneId).put(keys.publicBytes).put(nonce).put(yes)
                put(Crypto.hmac(key, "phone".toByteArray(), phoneId, yes))
                if (invitation != null) put(prove("scanned"))
            }
            val state = ask(reveal, Wire.PAIR_STATE)
            if (state != null && state.remaining() == if (invitation == null) 33 else 65) {
                val value = state.take(1)
                val same = Crypto.same(state.take(32), Crypto.hmac(key, "pc".toByteArray(), phoneId, value))
                // Without this proof somebody in between could have answered. A refusal comes without it if the code has expired.
                val proven = invitation == null || value[0].toInt() == 2 || Crypto.same(state.take(32), prove("shown", value))
                if (same && proven) {
                    lastAnswer = Link.now()
                    when (value[0].toInt()) {
                        1 -> {
                            mutableState.value = State.Done(Pc(pcId.toHex(), pcName, LocalNetwork.toText(target), key.toHex()))
                            return
                        }
                        2 -> {
                            mutableState.value = if (invitation == null) State.Refused else State.Expired
                            return
                        }
                    }
                }
            }
            if (Link.now() - lastAnswer > 6_000_000) {
                mutableState.value = State.NoAnswer
                return
            }
            delay(if (confirmed) 150 else 300)
        }
    }
}
