package net.devemperor.symbolon

import net.devemperor.symbolon.core.Lens
import net.devemperor.symbolon.core.ScreenSink
import net.devemperor.symbolon.core.ScreenTouch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenTouchTest {
    private val log = ArrayList<String>()
    private var wheelUp = 0
    private var wheelRight = 0

    private val lens = Lens().apply {
        view(800.0, 360.0)
        picture(1920.0, 1080.0)
    }
    private val touch = ScreenTouch(lens, object : ScreenSink {
        override fun move(x: Double, y: Double) { log += "to %.2f %.2f".format(java.util.Locale.ROOT, x, y) }
        override fun button(button: Int, down: Boolean) { log += "$button ${if (down) "down" else "up"}" }
        override fun wheel(vertical: Int, horizontal: Int) { wheelUp += vertical; wheelRight += horizontal }
        override fun looked() {}
        override fun held() { log += "held" }
    })

    private fun swipe(id: Int, fromX: Double, fromY: Double, toX: Double, toY: Double, begin: Long, lasts: Long) {
        for (i in 1..10) touch.move(id, fromX + (toX - fromX) * i / 10, fromY + (toY - fromY) * i / 10, begin + lasts * i / 10)
    }

    @Test fun theWholePictureLiesInTheMiddle() {
        assertEquals(640.0, lens.wide, 0.01)
        assertEquals(80.0, lens.left, 0.01)
        assertEquals(0.0, lens.top, 0.01)
        assertEquals(0.0, lens.pictureX(20.0), 0.0)
        assertEquals(1.0, lens.pictureX(790.0), 0.0)
        assertEquals(0.5, lens.pictureX(400.0), 1e-9)
    }

    @Test fun zoomingKeepsThePlaceUnderTheFingers() {
        val x = lens.pictureX(250.0)
        val y = lens.pictureY(100.0)
        lens.zoom(2.5, 250.0, 100.0)
        assertEquals(x, lens.pictureX(250.0), 1e-9)
        assertEquals(y, lens.pictureY(100.0), 1e-9)
        lens.pan(-10_000.0, 10_000.0)
        assertEquals("no gap on the right", 800.0, lens.left + lens.wide, 0.01)
        assertEquals("no gap above", 0.0, lens.top, 0.01)
        lens.zoom(0.001, 400.0, 180.0)
        assertEquals(1.0, lens.zoom, 0.0)
        assertEquals(80.0, lens.left, 0.01)
    }

    @Test fun theMiddleStaysWhenThePhoneIsTurned() {
        lens.zoom(4.0, 300.0, 90.0)
        val x = lens.pictureX(400.0)
        val y = lens.pictureY(180.0)
        lens.view(360.0, 300.0)
        assertEquals(x, lens.pictureX(180.0), 1e-6)
        assertEquals(y, lens.pictureY(150.0), 1e-6)
    }

    @Test fun aboveTheKeyboardOnlyAPartIsShown() {
        lens.view(800.0, 90.0)
        assertTrue("still large enough to read: ${lens.wide}", lens.wide >= 479)
        lens.follow(0.1, 0.95)
        val at = lens.top + 0.95 * lens.high
        assertTrue("what is being typed can be seen: $at", at in 5.0..90.0)
    }

    @Test fun aTapClicksWhereItIs() {
        touch.down(0, 240.0, 90.0, 0)
        assertNotNull(touch.deadline)
        touch.up(0, 80)
        assertEquals(listOf("to 0.25 0.25", "0 down", "0 up"), log)
        assertNull(touch.deadline)
    }

    @Test fun theSecondTapHitsTheSamePlace() {
        touch.down(0, 240.0, 90.0, 0); touch.up(0, 60)
        touch.down(0, 252.0, 99.0, 180); touch.up(0, 240)
        assertEquals(listOf("to 0.25 0.25", "0 down", "0 up", "to 0.25 0.25", "0 down", "0 up"), log)
        log.clear()
        touch.down(0, 252.0, 99.0, 1000); touch.up(0, 1060)
        assertEquals("much later it is a new place", "to 0.27 0.28", log.first())
    }

    @Test fun aSwipeScrollsAndRunsOn() {
        touch.down(0, 400.0, 300.0, 0)
        swipe(0, 400.0, 300.0, 400.0, 200.0, 0, 100)
        assertEquals("the wheel turns where the finger began", listOf("to 0.50 0.83"), log)
        assertTrue("the content moves with the finger: $wheelUp", wheelUp in -620..-540)
        assertEquals(0, wheelRight)
        touch.up(0, 105)
        assertTrue(touch.gliding)
        val before = wheelUp
        var time = 105L
        while (touch.gliding && time < 5000) { time += 16; touch.glide(time) }
        assertTrue("it comes to a rest: $time", time in 500..2600)
        assertTrue("and goes on for a while: ${wheelUp - before}", wheelUp - before < -400)
    }

    @Test fun aFingerStopsTheGlideWithoutAClick() {
        touch.down(0, 400.0, 300.0, 0)
        swipe(0, 400.0, 300.0, 400.0, 200.0, 0, 60)
        touch.up(0, 62)
        touch.glide(80)
        log.clear()
        touch.down(0, 100.0, 100.0, 100)
        assertFalse(touch.gliding)
        touch.up(0, 150)
        assertEquals(emptyList<String>(), log)
    }

    @Test fun holdingIsTheRightButton() {
        touch.down(0, 400.0, 180.0, 0)
        touch.timer(300)
        assertEquals(emptyList<String>(), log)
        touch.timer(430)
        touch.up(0, 900)
        assertEquals(listOf("held", "to 0.50 0.50", "1 down", "1 up"), log)
    }

    @Test fun movingAfterThatDrags() {
        touch.down(0, 400.0, 180.0, 0)
        touch.timer(430)
        touch.move(0, 403.0, 180.0, 440)
        assertEquals("trembling is no movement", listOf("held"), log)
        touch.move(0, 464.0, 180.0, 460)
        // another finger does not disturb it
        touch.down(1, 100.0, 100.0, 470)
        touch.up(1, 480)
        touch.move(0, 528.0, 216.0, 500)
        touch.up(0, 520)
        assertEquals(listOf("held", "to 0.50 0.50", "0 down", "to 0.60 0.50", "to 0.70 0.60", "0 up"), log)
    }

    @Test fun nothingStaysHeldWhenItIsInterrupted() {
        touch.down(0, 400.0, 180.0, 0)
        touch.timer(430)
        touch.move(0, 464.0, 180.0, 460)
        touch.cancel()
        assertEquals("0 up", log.last())
        touch.up(0, 500)
        assertEquals("0 up", log.last())
    }

    @Test fun twoFingersTapForTheRightButton() {
        touch.down(0, 400.0, 180.0, 0)
        touch.down(1, 460.0, 180.0, 30)
        touch.up(0, 90)
        touch.up(1, 100)
        assertEquals(listOf("to 0.50 0.50", "1 down", "1 up"), log)
    }

    @Test fun twoFingersZoomAndNeverClick() {
        touch.down(0, 380.0, 180.0, 0)
        touch.down(1, 420.0, 180.0, 20)
        for (i in 1..20) {
            touch.move(0, 380.0 - i * 4, 180.0, 20L + i * 10)
            touch.move(1, 420.0 + i * 4, 180.0, 25L + i * 10)
        }
        touch.up(1, 300)
        touch.move(0, 200.0, 100.0, 320)
        touch.up(0, 340)
        assertTrue("zoom ${lens.zoom}", lens.zoom > 2.5)
        assertEquals(emptyList<String>(), log)
        assertEquals(0, wheelUp)
    }

    @Test fun asAPointerItGoesOnFromWhereItIs() {
        touch.asPointer = true
        touch.down(0, 100.0, 100.0, 0)
        swipe(0, 100.0, 100.0, 164.0, 100.0, 0, 200)
        touch.up(0, 210)
        val first = touch.x
        assertTrue("to the right: $first", first > 0.55 && touch.y == 0.5)
        touch.down(0, 700.0, 300.0, 600)
        assertEquals("another place of the finger changes nothing", first, touch.x, 0.0)
        log.clear()
        touch.up(0, 650)
        assertEquals("the click is where the pointer is", listOf("0 down", "0 up"), log)
    }

    @Test fun asAPointerItIsQuickAndExact() {
        touch.asPointer = true
        touch.down(0, 100.0, 100.0, 0)
        swipe(0, 100.0, 100.0, 140.0, 100.0, 0, 2000)
        val slow = touch.x - 0.5
        touch.up(0, 2010)
        val middle = touch.x
        touch.down(0, 100.0, 100.0, 3000)
        swipe(0, 100.0, 100.0, 140.0, 100.0, 3000, 40)
        assertTrue("slow $slow, quick ${touch.x - middle}", touch.x - middle > 2 * slow)
    }

    @Test fun asAPointerTwoFingersScroll() {
        touch.asPointer = true
        touch.down(0, 300.0, 200.0, 0)
        touch.down(1, 340.0, 200.0, 10)
        for (i in 1..20) {
            touch.move(0, 300.0, 200.0 + i * 4, 20L + i * 10)
            touch.move(1, 340.0, 200.0 + i * 4, 20L + i * 10)
        }
        assertTrue("$wheelUp", wheelUp > 200)
        assertEquals(1.0, lens.zoom, 0.0)
        touch.up(0, 900)
        touch.up(1, 910)
        assertFalse("a finger that rested at the end does not start a glide", touch.gliding)
    }

    @Test fun theLensFollowsThePointer() {
        touch.asPointer = true
        lens.zoom(4.0, 400.0, 180.0)
        touch.down(0, 100.0, 100.0, 0)
        for (i in 1..200) touch.move(0, 100.0 + i * 5, 100.0, i * 10L)
        assertEquals(1.0, touch.x, 0.001)
        val at = lens.left + touch.x * lens.wide
        assertTrue("it is in the view: $at", at <= 800.01)
    }
}
