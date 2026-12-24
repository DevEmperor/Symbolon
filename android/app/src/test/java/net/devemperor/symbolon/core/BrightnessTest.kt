package net.devemperor.symbolon.core

import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BrightnessTest {
    @Test
    fun ends() {
        assertEquals(0, Brightness.percent(0))
        assertEquals(0, Brightness.percent(1))
        assertEquals(100, Brightness.percent(255))
        assertEquals(1, Brightness.value(0))
        assertEquals(255, Brightness.value(100))
        assertEquals(255, Brightness.value(200))
    }

    @Test
    fun thereAndBack() {
        for (percent in 10..100) assertTrue("$percent", abs(Brightness.percent(Brightness.value(percent)) - percent) <= 3)
        for (percent in 1..100) assertTrue(Brightness.value(percent) >= Brightness.value(percent - 1))
    }

    @Test
    fun onlyWhatChanged() {
        val now = mapOf("torch" to true, "music" to 40)
        assertEquals(now, changes(null, now))
        assertEquals(mapOf("torch" to true), changes(mapOf("torch" to false, "music" to 40), now))
        assertEquals(emptyMap<String, Any>(), changes(now, now))
    }
}
