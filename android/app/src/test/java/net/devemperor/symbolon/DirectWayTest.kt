package net.devemperor.symbolon

import net.devemperor.symbolon.net.DirectWay
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DirectWayTest {
    private var now = 5_000_000L
    private val way = DirectWay { now }

    @Test
    fun triesAtOnceAndThenMoreRarely() {
        val began = now
        val tries = ArrayList<Long>()
        repeat(1000) {
            if (way.due("pc")) tries += (now - began) / 1_000_000
            now += 1_000_000
        }
        assertEquals(listOf(0L, 8L, 28L, 88L, 388L, 688L, 988L), tries)
    }

    @Test
    fun beginsAnewOnceThePcHasAnswered() {
        assertTrue(way.due("pc"))
        now += 1_000_000
        assertFalse(way.due("pc"))
        way.heard("pc")
        assertTrue(way.due("pc"))
    }

    @Test
    fun keepsThePcsApart() {
        assertTrue(way.due("one"))
        assertTrue(way.due("two"))
        way.heard("two")
        assertFalse(way.due("one"))
    }
}
