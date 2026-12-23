package net.devemperor.symbolon

import net.devemperor.symbolon.core.Action
import net.devemperor.symbolon.core.AirTouch
import net.devemperor.symbolon.core.PointerSink
import net.devemperor.symbolon.core.TextMirror
import net.devemperor.symbolon.core.Touchpad
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GestureTest {
    /** Plays fingers on the surface and notes what the PC would get. */
    private class Player : PointerSink {
        val log = ArrayList<String>()
        var x = 0.0
        var y = 0.0
        var scrollX = 0.0
        var scrollY = 0.0
        var zoom = 0.0
        var movedWhilePressed = 0.0
        private var pressed = false
        val pad = Touchpad(this)
        var time = 1_000_000L

        override fun move(dx: Double, dy: Double, time: Long) {
            x += dx
            y += dy
            if (pressed) movedWhilePressed += dx
        }
        override fun scroll(dx: Double, dy: Double, time: Long) {
            scrollX += dx
            scrollY += dy
        }
        override fun zoom(delta: Double, time: Long) { zoom += delta }
        override fun button(button: Int, down: Boolean) {
            if (button == 0) pressed = down
            log += "LRM"[button] + if (down) "+" else "-"
        }
        override fun action(action: Int) { log += "action$action" }

        fun wait(ms: Int) = repeat(ms / 8) {
            time += 8_000
            pad.timer(time)
            pad.glide(time)
        }

        /** Fingers at [from] move by ([dx], [dy]) mm within [ms]. */
        fun stroke(from: List<Pair<Double, Double>>, dx: Double, dy: Double, ms: Int, spread: Double = 0.0) {
            from.forEachIndexed { id, (x, y) ->
                pad.down(id, x, y, time)
                time += 4_000
            }
            val steps = maxOf(1, ms / 8)
            for (i in 1..steps) {
                time += 8_000
                pad.timer(time)
                val part = i.toDouble() / steps
                from.forEachIndexed { id, (x, y) -> pad.place(id, x + dx * part + (if (id == 1) spread * part else 0.0), y + dy * part) }
                pad.moved(time)
            }
            from.indices.forEach { pad.up(it, time); time += 3_000 }
        }

        fun tap(fingers: Int = 1) = stroke(List(fingers) { 20.0 + 14 * it to 30.0 }, 0.2, 0.1, 60)
    }

    @Test
    fun `tap clicks without moving`() = Player().run {
        tap()
        assertEquals(listOf("L+"), log)
        wait(300)
        assertEquals(listOf("L+", "L-"), log)
        assertEquals(0.0, x, 0.0)
    }

    @Test
    fun `two quick taps are a double click`() = Player().run {
        tap()
        wait(80)
        tap()
        wait(300)
        assertEquals(listOf("L+", "L-", "L+", "L-"), log)
    }

    @Test
    fun `tap and hold drags with a single press`() = Player().run {
        tap()
        wait(80)
        stroke(listOf(20.0 to 30.0), 20.0, 0.0, 300)
        wait(50)
        assertEquals(listOf("L+", "L-"), log)
        assertTrue("moved $movedWhilePressed px", movedWhilePressed > 80)
    }

    @Test
    fun `a drag that reaches the edge goes on`() = Player().run {
        tap()
        wait(80)
        stroke(listOf(20.0 to 30.0), 37.0, 0.0, 300)
        wait(200)
        assertEquals(listOf("L+"), log)
        val before = movedWhilePressed
        stroke(listOf(20.0 to 30.0), 10.0, 0.0, 300)
        wait(600)
        assertEquals(listOf("L+", "L-"), log)
        assertTrue(movedWhilePressed > before)
    }

    @Test
    fun `swiping moves and clicks nothing`() = Player().run {
        stroke(listOf(20.0 to 30.0), 20.0, 5.0, 150)
        wait(300)
        assertTrue(log.isEmpty())
        assertTrue("$x $y", x > 100 && y > 20)
    }

    @Test
    fun `two fingers tap for the right button, three for the middle one`() = Player().run {
        tap(2)
        wait(300)
        tap(3)
        assertEquals(listOf("R+", "R-", "M+", "M-"), log)
    }

    @Test
    fun `two fingers scroll straight and run on`() = Player().run {
        stroke(listOf(20.0 to 60.0, 36.0 to 58.0), 1.5, -30.0, 180)
        val direct = scrollY
        assertTrue("page follows the fingers: $direct", direct < -900)
        assertEquals("straight", 0.0, scrollX, 0.0)
        assertTrue(pad.gliding)
        wait(2500)
        assertTrue("runs on: $scrollY", scrollY < direct * 1.4)
        assertTrue(!pad.gliding)
        assertEquals("the pointer rests", 0.0, x, 0.0)
        assertTrue(log.isEmpty())
    }

    @Test
    fun `touching stops the run without clicking`() = Player().run {
        stroke(listOf(20.0 to 60.0, 36.0 to 58.0), 0.0, -30.0, 180)
        wait(50)
        tap()
        wait(300)
        assertTrue(!pad.gliding && log.isEmpty())
    }

    @Test
    fun `fingers that rest before lifting do not run on`() = Player().run {
        stroke(listOf(20.0 to 60.0, 36.0 to 58.0), 0.0, -4.0, 400)
        assertTrue(!pad.gliding)
    }

    @Test
    fun `pinching zooms and does not scroll`() = Player().run {
        stroke(listOf(20.0 to 40.0, 30.0 to 40.0), 0.0, 0.0, 300, spread = 20.0)
        assertTrue("$zoom", zoom > 500)
        assertEquals(0.0, scrollY, 0.0)
    }

    @Test
    fun `three fingers switch desktops and open the overview`() = Player().run {
        val three = listOf(10.0 to 40.0, 24.0 to 38.0, 38.0 to 40.0)
        stroke(three, -14.0, 1.0, 150)
        stroke(three, 32.0, 1.0, 250)
        stroke(three, 1.0, -14.0, 150)
        stroke(three, 1.0, 14.0, 150)
        assertEquals(listOf(Action.DESKTOP_RIGHT, Action.DESKTOP_LEFT, Action.DESKTOP_LEFT, Action.OVERVIEW, Action.SHOW_DESKTOP).map { "action$it" }, log)
    }

    @Test
    fun `in the air holding aims and tapping clicks`() = Player().run {
        val holds = ArrayList<Boolean>()
        pad.onHold = { holding, _ -> holds += holding }
        tap()
        wait(300)
        assertEquals(listOf("L+", "L-"), log)
        assertTrue("a tap does not aim", holds.isEmpty())
        stroke(listOf(20.0 to 30.0), 1.0, 1.0, 600)
        wait(300)
        assertEquals(listOf(true, false), holds)
        assertEquals(0.0, x, 0.0)
        assertEquals("holding does not click", 2, log.size)
        // a slow tap has already begun to aim and still clicks
        log.clear()
        holds.clear()
        stroke(listOf(20.0 to 30.0), 0.2, 0.0, 180)
        wait(300)
        assertEquals(listOf("L+", "L-"), log)
        assertEquals(listOf(true, false), holds)
        holds.clear()
        // tap, then hold: drag through the air
        log.clear()
        tap()
        wait(60)
        stroke(listOf(20.0 to 30.0), 0.3, 0.0, 600)
        assertEquals(listOf("L+", "L-"), log)
        assertEquals(listOf(true, false), holds)
    }

    @Test
    fun `while the pointer follows the phone a finger is the left button`() = Player().run {
        val touches = ArrayList<AirTouch>()
        pad.onTouch = { touch, _ -> touches += touch }
        tap()
        assertEquals("the click comes at once", listOf("L+", "L-"), log)
        assertEquals(listOf(AirTouch.PRESSED, AirTouch.RELEASED), touches)
        // two taps are a double click
        wait(80)
        tap()
        assertEquals(listOf("L+", "L-", "L+", "L-"), log)
        // a finger that stays holds the button, however much it slides
        log.clear()
        touches.clear()
        wait(300)
        stroke(listOf(20.0 to 30.0), 6.0, 4.0, 700)
        assertEquals(listOf("L+", "L-"), log)
        assertEquals(listOf(AirTouch.PRESSED, AirTouch.RELEASED), touches)
        assertEquals(0.0, x, 0.0)
        // two fingers scroll without a click
        log.clear()
        touches.clear()
        wait(300)
        stroke(listOf(20.0 to 30.0, 34.0 to 30.0), 0.0, 15.0, 300)
        wait(300)
        assertTrue(log.isEmpty())
        assertTrue(scrollY != 0.0)
        assertEquals(listOf(AirTouch.PRESSED, AirTouch.SEVERAL, AirTouch.RELEASED), touches)
        // and tapping with two is the right button, once the page has come to rest
        wait(4000)
        tap(2)
        wait(300)
        assertEquals(listOf("R+", "R-"), log)
    }

    @Test
    fun `text is mirrored with the fewest key presses`() {
        val pc = StringBuilder()
        val mirror = TextMirror()
        fun type(text: String): Pair<Int, String> {
            val change = mirror.update(text)
            repeat(change.erase) { pc.setLength(pc.offsetByCodePoints(pc.length, -1)) }
            pc.append(change.insert)
            assertEquals(text, pc.toString())
            return change.erase to change.insert
        }
        assertEquals(0 to "Hal", type("Hal"))
        assertEquals(0 to "lo", type("Hallo"))
        assertEquals("correction", 3 to "o", type("Hao").also { })
        type("Hallo Wlet")
        assertEquals(3 to "elt", type("Hallo Welt"))
        assertEquals(0 to " 👍", type("Hallo Welt 👍"))
        assertEquals("an emoji is one Backspace", 1 to "👎", type("Hallo Welt 👎"))
        mirror.forget()
        pc.clear()
        assertEquals(0 to "neu", type("neu"))
    }
}
