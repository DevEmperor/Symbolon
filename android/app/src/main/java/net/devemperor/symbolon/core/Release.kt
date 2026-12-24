package net.devemperor.symbolon.core

import java.security.GeneralSecurityException
import java.security.PublicKey
import java.security.Signature

/** A version of this app at GitHub. */
data class Release(val version: String, val notes: List<String>, val file: String, val size: Long, val sha256: String) {
    /** Nothing that comes from outside may name another place or leave something out. */
    val sound get() = NUMBER.matches(version) && NAME.matches(file) && size > 0 && HASH.matches(sha256)

    companion object {
        private val NUMBER = Regex("[0-9]{1,4}\\.[0-9]{1,4}\\.[0-9]{1,4}")
        private val NAME = Regex("[A-Za-z0-9][A-Za-z0-9._-]*")
        private val HASH = Regex("[0-9a-f]{64}")

        fun newer(version: String, than: String): Boolean {
            fun parts(text: String) = text.substringBefore('-').split('.').map { it.toIntOrNull() ?: 0 }
            val (new, old) = parts(version) to parts(than)
            for (i in 0 until maxOf(new.size, old.size)) {
                val difference = new.getOrElse(i) { 0 } - old.getOrElse(i) { 0 }
                if (difference != 0) return difference > 0
            }
            return false
        }

        /** The first line keeps a signature from being used for anything else. */
        fun signed(text: String, signature: ByteArray, key: PublicKey) = try {
            Signature.getInstance("SHA256withRSA").run {
                initVerify(key)
                update("Symbolon release\n$text".toByteArray())
                verify(signature)
            }
        } catch (_: GeneralSecurityException) {
            false
        }
    }
}
