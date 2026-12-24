package net.devemperor.symbolon

import net.devemperor.symbolon.features.Waiting
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OutboxTest {
    private val hour = 3_600_000L

    @Test
    fun `it is given up after the time that was chosen`() {
        val item = Waiting("a", "pc", "x", 0, null, 100 * hour, 0)
        assertFalse(item.expired(124 * hour, 24))
        assertTrue(item.expired(124 * hour + 1, 24))
        assertFalse(item.expired(100_000 * hour, -1))
        assertTrue(item.expired(100 * hour + 1, 0))
    }
}
