package net.devemperor.symbolon.net

import java.net.URLDecoder
import java.util.Base64

/** What the QR code of a PC says: how to reach it, and a secret only somebody who sees its screen can know. */
class Invitation(val pcId: String, val secret: ByteArray, val addresses: List<String>, val pcName: String) {
    companion object {
        private const val START = "symbolon:pair?"

        /** Null if [text] is something else. It may come from anywhere, so nothing in it is taken for granted. */
        fun parse(text: String): Invitation? = runCatching {
            if (!text.startsWith(START) || text.length > 1000) return null
            val parts = text.removePrefix(START).split('&').associate { it.substringBefore('=') to URLDecoder.decode(it.substringAfter('=', ""), "UTF-8") }
            fun bytes(name: String) = Base64.getUrlDecoder().decode(parts.getValue(name))
            val id = bytes("id")
            val secret = bytes("key")
            val port = parts["port"]?.toInt() ?: Wire.PORT
            val addresses = parts.getValue("at").split(',').filter { ADDRESS.matches(it) }.take(6)
            if (id.size != 16 || secret.size !in 16..64 || port !in 1..65535 || addresses.isEmpty()) return null
            Invitation(id.toHex(), secret, addresses.map { if (port == Wire.PORT) it else "$it:$port" }, parts["name"].orEmpty().take(60))
        }.getOrNull()

        private val ADDRESS = Regex("""\d{1,3}(\.\d{1,3}){3}""")
    }
}
