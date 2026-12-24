package net.devemperor.symbolon

import java.security.KeyPairGenerator
import java.security.Signature
import net.devemperor.symbolon.core.Release
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReleaseTest {
    @Test
    fun `numbers are compared one by one`() {
        for ((new, old) in listOf("0.14.0" to "0.13.9", "1.0.0" to "0.99.99", "0.10.0" to "0.9.0", "0.14.1" to "0.14.0")) {
            assertTrue("$new after $old", Release.newer(new, old))
            assertFalse("$old after $new", Release.newer(old, new))
        }
        assertFalse(Release.newer("0.14.0", "0.14.0"))
        assertFalse("a debug build is the same version", Release.newer("0.14.0", "0.14.0-debug"))
    }

    @Test
    fun `only the right key and the right text count`() {
        val pair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val other = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        fun sign(text: String) = Signature.getInstance("SHA256withRSA").run {
            initSign(pair.private)
            update(text.toByteArray())
            sign()
        }
        val good = sign("Symbolon release\n{}")
        assertTrue(Release.signed("{}", good, pair.public))
        assertFalse(Release.signed("{} ", good, pair.public))
        assertFalse(Release.signed("{}", good, other.public))
        assertFalse(Release.signed("{}", sign("{}"), pair.public))
        assertFalse(Release.signed("{}", ByteArray(0), pair.public))
        assertFalse(Release.signed("{}", good.copyOf(100), pair.public))
    }

    @Test
    fun `strange names and numbers are not used`() {
        val fine = Release("0.14.0", emptyList(), "Symbolon-0.14.0.apk", 5, "0f".repeat(32))
        assertTrue(fine.sound)
        for (bad in listOf(fine.copy(version = "0.14"), fine.copy(version = "0.14.0/.."), fine.copy(file = "../x.apk"), fine.copy(file = ".x"), fine.copy(file = ""), fine.copy(size = 0), fine.copy(sha256 = "0f")))
            assertFalse("$bad", bad.sound)
    }
}
