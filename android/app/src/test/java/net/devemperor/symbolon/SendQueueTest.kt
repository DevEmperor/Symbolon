package net.devemperor.symbolon

import net.devemperor.symbolon.media.Kind
import net.devemperor.symbolon.media.SendQueue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SendQueueTest {
    private var now = 1_000_000L
    private val queue = SendQueue(8_000_000) { now }
    private val data = ByteArray(1000)

    private fun pass() = queue.take()!!.also(queue::sent)

    @Test
    fun keepsTheOrder() {
        queue.offer(Kind.FORMAT, data, 0)
        queue.offer(Kind.KEY, data, 0)
        queue.offer(Kind.PICTURE, data, 0)
        assertEquals(listOf(Kind.FORMAT, Kind.KEY, Kind.PICTURE), List(3) { pass().kind })
    }

    @Test
    fun soundOvertakesPictures() {
        queue.offer(Kind.FORMAT, data, 0)
        queue.offer(Kind.KEY, data, 0)
        queue.offer(Kind.SOUND, data, 0)
        assertEquals(listOf(Kind.FORMAT, Kind.SOUND, Kind.KEY), List(3) { pass().kind })
    }

    @Test
    fun leavesOutEverythingUpToTheNextKeyPicture() {
        queue.offer(Kind.KEY, data, 0)
        repeat(3) { assertTrue(queue.offer(Kind.PICTURE, data, 0)) }
        // too many are waiting: they and the new one are gone
        assertFalse(queue.offer(Kind.PICTURE, data, 0))
        assertFalse(queue.offer(Kind.PICTURE, data, 0))
        assertTrue(queue.offer(Kind.KEY, data, 0))
        assertTrue(queue.offer(Kind.PICTURE, data, 0))
        assertEquals(listOf(Kind.KEY, Kind.PICTURE), List(2) { pass().kind })
        assertTrue(queue.newRate()!! < 8_000_000)
    }

    @Test
    fun stopsWhenTheAnswersComeLate() {
        // the way there and back takes 5 ms
        queue.offer(Kind.KEY, data, 0)
        val first = pass()
        now += 5000
        queue.seen(first.number)
        queue.offer(Kind.PICTURE, data, 0)
        val second = pass()
        now += 200_000
        assertTrue("a short delay is nothing", queue.offer(Kind.PICTURE, data, 0))
        val third = pass()
        now += 100_000
        assertFalse("the first one has been on the way for 300 ms", queue.offer(Kind.PICTURE, data, 0))
        queue.seen(second.number)
        assertFalse("not even a key picture before everything has arrived", queue.offer(Kind.KEY, data, 0))
        queue.seen(third.number)
        assertFalse("a picture that builds on a lost one", queue.offer(Kind.PICTURE, data, 0))
        assertTrue(queue.offer(Kind.KEY, data, 0))
    }

    @Test
    fun getsBetterAgainSlowly() {
        queue.offer(Kind.KEY, data, 0)
        repeat(4) { queue.offer(Kind.PICTURE, data, 0) }
        val low = queue.newRate()!!
        queue.offer(Kind.KEY, data, 0)
        assertNull(queue.newRate())
        now += 11_000_000
        val better = queue.newRate()!!
        assertTrue(better in low + 1..<8_000_000)
        repeat(20) {
            now += 11_000_000
            queue.newRate()
        }
        now += 11_000_000
        assertNull("the most is reached", queue.newRate())
    }

    @Test
    fun neverGoesBelowTheLeast() {
        repeat(30) {
            queue.offer(Kind.KEY, data, 0)
            repeat(5) { queue.offer(Kind.PICTURE, data, 0) }
        }
        assertEquals(SendQueue.LEAST, queue.newRate())
    }

    @Test
    fun endsForThoseWhoWait() {
        queue.close()
        assertNull(queue.take())
    }
}
