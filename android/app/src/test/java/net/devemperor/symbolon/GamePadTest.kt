package net.devemperor.symbolon

import kotlin.math.hypot
import net.devemperor.symbolon.core.PadFingers
import net.devemperor.symbolon.core.PadLayout
import net.devemperor.symbolon.core.PadState
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GamePadTest {
    private val layout = PadLayout(870f, 392f, 1f)
    private val fingers = PadFingers(layout)
    private fun key(button: Int) = layout.keys.first { it.button == button }

    @Test
    fun nothingLiesOnAnythingElse() {
        for ((width, height) in listOf(870 to 392, 780 to 360, 640 to 360, 1200 to 800, 680 to 330)) {
            val place = PadLayout(width.toFloat(), height.toFloat(), 1f)
            for (key in place.keys) {
                assertTrue("$width x $height: ${key.button} is on the screen", key.x - key.halfWidth >= 0 && key.x + key.halfWidth <= width && key.y - key.halfHeight >= 0 && key.y + key.halfHeight <= height)
                assertEquals("$width x $height: the middle of ${key.button} presses only itself", key.button, place.pressed(key.x, key.y))
            }
            assertTrue("$width x $height: the cross and the right stick", place.crossX + place.crossRadius < place.rightStickX - place.stickRadius)
            assertTrue("$width x $height: the cross and the left stick", place.crossX - place.crossRadius > place.leftStickX)
        }
    }

    @Test
    fun keysArePressedAndSlidBetween() {
        val a = key(PadState.A)
        val b = key(PadState.B)
        fingers.down(1, a.x, a.y, 0)
        assertEquals(PadState.A, fingers.state.buttons)
        fingers.move(1, (a.x + b.x) / 2, (a.y + b.y) / 2)
        assertEquals("between two, both", PadState.A or PadState.B, fingers.state.buttons)
        fingers.move(1, b.x, b.y)
        assertEquals(PadState.B, fingers.state.buttons)
        val trigger = key(PadState.RIGHT_TRIGGER)
        fingers.down(2, trigger.x, trigger.y, 0)
        assertEquals(PadState.B, fingers.state.buttons)
        assertEquals(1f, fingers.state.rightTrigger)
        fingers.up(1, b.x, b.y, 10)
        fingers.up(2, trigger.x, trigger.y, 10)
        assertEquals(PadState(), fingers.state)
    }

    @Test
    fun theCrossHasEightDirections() {
        val r = layout.crossRadius * 0.8f
        fun at(dx: Float, dy: Float) = layout.pressed(layout.crossX + dx * r, layout.crossY + dy * r)
        assertEquals(PadState.UP, at(0f, -1f))
        assertEquals(PadState.DOWN, at(0f, 1f))
        assertEquals(PadState.LEFT, at(-1f, 0f))
        assertEquals(PadState.RIGHT, at(1f, 0f))
        assertEquals(PadState.UP or PadState.LEFT, at(-0.7f, -0.7f))
        assertEquals(PadState.DOWN or PadState.RIGHT, at(0.7f, 0.7f))
        assertEquals("nothing in the middle", 0, at(0.05f, 0f))
    }

    @Test
    fun aStickBeginsWhereTheThumbLands() {
        fingers.down(1, 150f, 220f, 0)
        assertEquals(PadState(), fingers.state)
        fingers.move(1, 150f + layout.stickRadius / 2, 220f)
        assertEquals(0.46f, fingers.state.leftX, 0.02f)
        assertEquals(0f, fingers.state.leftY, 0.001f)
        fingers.move(1, 150f + layout.stickRadius * 3, 220f)
        assertEquals("never more than all of it", 1f, fingers.state.leftX, 0.001f)
        // the middle has come along: half a radius back is half way
        fingers.move(1, 150f + layout.stickRadius * 2.5f, 220f)
        assertEquals(0.46f, fingers.state.leftX, 0.02f)
        fingers.down(2, 500f, 180f, 5)
        fingers.move(2, 500f, 180f - layout.stickRadius)
        assertEquals(-1f, fingers.state.rightY, 0.01f)
        assertTrue(fingers.state.leftX > 0.4f)
        fingers.up(1, 0f, 0f, 6)
        assertEquals(0f, fingers.state.leftX)
        for ((dx, dy) in listOf(1f to 1f, -1f to 1f, 1f to -1f)) {
            fingers.move(2, 500f + 300 * dx, 180f + 300 * dy)
            assertEquals("a circle, not a square", 1f, hypot(fingers.state.rightX, fingers.state.rightY), 0.01f)
        }
    }

    @Test
    fun aDoubleTapPressesTheStick() {
        fingers.down(1, 150f, 220f, 0)
        fingers.up(1, 150f, 220f, 80)
        fingers.down(1, 160f, 225f, 200)
        assertEquals(PadState.LEFT_STICK, fingers.state.buttons)
        fingers.move(1, 200f, 225f)
        assertEquals("and stays pressed while it is pushed", PadState.LEFT_STICK, fingers.state.buttons)
        fingers.up(1, 200f, 225f, 400)
        fingers.down(1, 150f, 220f, 900)
        assertEquals("too late", 0, fingers.state.buttons)
        fingers.letGo()
        assertEquals(PadState(), fingers.state)
    }

    @Test
    fun aStickAtTheEdgeReachesEveryDirection() {
        fingers.down(1, 3f, 389f, 0)
        fingers.move(1, 0f, 392f)
        val state = fingers.state
        assertTrue("left and down", state.leftX < -0.6f && state.leftY > 0.6f)
    }

    @Test
    fun theBytes() {
        val bytes = PadState(PadState.A or PadState.RIGHT, -1f, 1f, 0.5f, 2f, 1f, 0f).toBytes()
        assertArrayEquals(byteArrayOf(0x40, 0x01, 0x80.toByte(), 0x01, 0x7f, 0xff.toByte(), 0x40, 0x00, 0x7f, 0xff.toByte(), 0xff.toByte(), 0), bytes)
        val both = PadState(PadState.A, leftX = 0.2f) + PadState(PadState.B, leftX = -0.9f, rightTrigger = 0.5f)
        assertEquals(PadState(PadState.A or PadState.B, leftX = -0.9f, rightTrigger = 0.5f), both)
    }
}
