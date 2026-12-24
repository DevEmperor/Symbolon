package net.devemperor.symbolon

import net.devemperor.symbolon.HomeCard.COMMANDS
import net.devemperor.symbolon.HomeCard.NOTES
import net.devemperor.symbolon.HomeCard.STEERING
import org.junit.Assert.assertEquals
import org.junit.Test

class HomeCardTest {
    @Test
    fun `without a choice, everything is there in its first order`() = assertEquals(HomeCard.entries, HomeCard.order(""))

    @Test
    fun `cards that did not exist when the order was chosen come last`() {
        val order = HomeCard.order("COMMANDS,NOTES")
        assertEquals(listOf(COMMANDS, NOTES, STEERING), order.take(3))
        assertEquals(HomeCard.entries.toSet(), order.toSet())
        assertEquals(HomeCard.entries.size, order.size)
    }

    @Test
    fun `cards that are gone or named twice do no harm`() = assertEquals(COMMANDS, HomeCard.order("OLD,COMMANDS,,COMMANDS").first())
}
