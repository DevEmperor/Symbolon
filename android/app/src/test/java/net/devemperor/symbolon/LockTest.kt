package net.devemperor.symbolon

import net.devemperor.symbolon.core.LockTimes
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LockTest {
    private var now = 1_000_000L
    private val lock = LockTimes { now }
    private val minute = 60_000L

    @Test
    fun startsLocked() {
        assertFalse(lock.isOpen())
        lock.came()
        assertFalse(lock.isOpen())
    }

    @Test
    fun closesAsSoonAsTheAppIsLeft() {
        lock.came()
        lock.open(0)
        now += 1000
        assertTrue(lock.isOpen())
        lock.left(0)
        assertFalse(lock.isOpen())
        lock.came()
        assertFalse(lock.isOpen())
    }

    @Test
    fun closesAfterAMinute() {
        lock.came()
        lock.open(minute)
        lock.left(minute)
        now += minute - 1
        assertTrue(lock.isOpen())
        lock.came()
        lock.left(minute)
        now += minute
        lock.came()
        assertFalse(lock.isOpen())
    }

    /** On Android 10, the PIN is asked on a screen of its own, and the app is away meanwhile. */
    @Test
    fun opensWhileTheAppIsAway() {
        lock.came()
        lock.left(0)
        lock.open(0)
        now += 500
        lock.came()
        now += minute
        assertTrue(lock.isOpen())
    }

    @Test
    fun oneTapOnTheHomeScreenDoesNotLeaveItOpen() {
        lock.open(0)
        assertTrue(lock.isOpen())
        now += LockTimes.GRACE
        assertFalse(lock.isOpen())
    }

    @Test
    fun choosingAFileIsNotLeaving() {
        lock.came()
        lock.open(0)
        lock.outing()
        lock.left(0)
        now += LockTimes.OUTING - 1
        lock.came()
        assertTrue(lock.isOpen())
        // the next time it is
        lock.left(0)
        assertFalse(lock.isOpen())
    }

    @Test
    fun theScreenGoesDarkOnTheWay() {
        lock.came()
        lock.open(0)
        lock.outing()
        lock.left(0)
        now += 1000
        lock.darkened(0)
        lock.came()
        assertFalse(lock.isOpen())
    }

    @Test
    fun closesWhenNobodyTouchesIt() {
        lock.came()
        lock.open(5 * minute)
        now += LockTimes.IDLE - 1
        assertTrue(lock.isOpen())
        lock.used()
        now += LockTimes.IDLE - 1
        assertTrue(lock.isOpen())
        now += 1
        assertFalse(lock.isOpen())
        // and touching it does not open it
        lock.used()
        assertFalse(lock.isOpen())
    }
}
