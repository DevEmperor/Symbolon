package net.devemperor.symbolon

import net.devemperor.symbolon.net.Invitation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class InvitationTest {
    private val id = "AAECAwQFBgcICQoLDA0ODw"
    private val key = "_-ECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8"

    @Test
    fun readsWhatThePcShows() {
        val found = Invitation.parse("symbolon:pair?id=$id&key=$key&port=47820&at=192.168.0.20,10.0.0.4&name=J%C3%BCrgens%20PC%20%2B%201")!!
        assertEquals("000102030405060708090a0b0c0d0e0f", found.pcId)
        assertEquals(32, found.secret.size)
        assertEquals(listOf("192.168.0.20", "10.0.0.4"), found.addresses)
        assertEquals("Jürgens PC + 1", found.pcName)
    }

    @Test
    fun keepsAnotherPort() = assertEquals(listOf("10.0.2.2:47999"), Invitation.parse("symbolon:pair?id=$id&key=$key&port=47999&at=10.0.2.2&name=x")!!.addresses)

    @Test
    fun refusesEverythingElse() {
        for (text in listOf(
            "", "https://example.org", "symbolon:pair", "symbolon:pair?", "WIFI:S:x;;",
            "symbolon:pair?id=$id&key=$key&port=47820&at=&name=x",
            "symbolon:pair?id=$id&key=$key&port=47820&at=evil.example.org&name=x",
            "symbolon:pair?id=$id&key=$key&port=99999&at=10.0.0.1&name=x",
            "symbolon:pair?id=$id&key=AAEC&port=47820&at=10.0.0.1&name=x",
            "symbolon:pair?id=AAEC&key=$key&port=47820&at=10.0.0.1&name=x",
            "symbolon:pair?id=$id&key=%%%&port=47820&at=10.0.0.1",
            "symbolon:pair?id=$id&key=$key&at=10.0.0.1&name=" + "x".repeat(2000),
        )) assertNull(text, Invitation.parse(text))
    }
}
