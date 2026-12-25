package net.devemperor.symbolon

import net.devemperor.symbolon.features.Clipboards
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ClipboardsTest {
    private val minute = 60_000L

    @Test
    fun theNewerOneStays() {
        assertTrue(Clipboards.newer(age = 2 * minute, own = 5 * minute))
        assertFalse(Clipboards.newer(age = 5 * minute, own = 2 * minute))
    }

    @Test
    fun whatWasJustCopiedAlwaysArrives() {
        assertTrue(Clipboards.newer(age = 0, own = 1))
        assertTrue(Clipboards.newer(age = 0, own = null))
    }

    @Test
    fun nothingOldArrivesIfNobodyKnowsHowOldThisOneIs() {
        assertTrue(Clipboards.newer(age = 9 * minute, own = null))
        assertFalse(Clipboards.newer(age = 60 * minute, own = null))
    }
}
