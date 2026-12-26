package net.devemperor.symbolon

import net.devemperor.symbolon.net.Door
import net.devemperor.symbolon.net.FarPath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DoorTest {
    private val id = "0123456789abcdef".repeat(4)

    @Test
    fun takesOnlyAnIdThatIsOne() {
        assertEquals(Door(id, "https://one.example/", ""), Door.of(id, "https://one.example/", ""))
        for (wrong in listOf("", id.dropLast(1), id + "0", id.uppercase(), id.dropLast(1) + " ", id.dropLast(1) + "g")) assertNull(wrong, Door.of(wrong, "", ""))
    }

    @Test
    fun knowsTheRelaysOfAllPcs() {
        val plain = Door(id, "https://public.example/")
        val own = Door(id, "https://mine.example/", "https://mine.example/")
        val more = Door(id, "https://b.example/", "https://a.example/ https://b.example/")
        assertEquals("", Door.relays(emptyList()))
        assertEquals("", Door.relays(listOf(plain, plain)))
        assertEquals("https://mine.example/", Door.relays(listOf(own, own)))
        assertEquals("https://mine.example/ https://a.example/ https://b.example/", Door.relays(listOf(own, more)))
        // the public ones are not taken from the PC that needs them
        assertEquals("https://mine.example/ public", Door.relays(listOf(plain, own)))
    }

    @Test
    fun readsHowItRuns() {
        assertEquals(FarPath(true, 23, 4096), FarPath.of("direct 23 4096"))
        assertEquals(FarPath(false, 140, 5_000_000_000), FarPath.of("relay 140 5000000000"))
        for (nothing in listOf("", "direct", "direct x 1", "relay 1 ")) assertNull(FarPath.of(nothing))
    }
}
