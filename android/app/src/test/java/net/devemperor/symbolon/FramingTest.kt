package net.devemperor.symbolon

import net.devemperor.symbolon.core.Framing
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class FramingTest {
    private val back = Framing(90, false)
    private val front = Framing(270, true)

    /** What of the camera picture (u, v) is seen at the four corners: top left, top right, bottom left, bottom right. */
    private fun seen(corners: FloatArray) = (0 until 4).map { Triple(corners[it * 4] to corners[it * 4 + 1], corners[it * 4 + 2], corners[it * 4 + 3]) }
        .sortedWith(compareBy({ -it.first.second }, { it.first.first })).map { it.second to it.third }

    @Test fun lyingOnItsRightSide() {
        // turned to the left by a quarter, the sensor of most phones is upright
        assertEquals(0, back.turn(270))
        val corners = back.corners(1920, 1080, 0, 1280, 720, false)
        assertEquals(listOf(0f to 0f, 1f to 0f, 0f to 1f, 1f to 1f), seen(corners))
    }

    @Test fun lyingOnTheOtherSide() {
        assertEquals(180, back.turn(90))
        assertEquals(listOf(1f to 1f, 0f to 1f, 1f to 0f, 0f to 0f), seen(back.corners(1920, 1080, 180, 1280, 720, false)))
    }

    @Test fun uprightWithBars() {
        assertEquals(90, back.turn(0))
        val corners = back.corners(1920, 1080, 90, 1280, 720, false)
        // turned to the right, the lower left corner of the sensor is on top on the left
        assertEquals(listOf(0f to 1f, 0f to 0f, 1f to 1f, 1f to 0f), seen(corners))
        assertEquals(720f * 9 / 16 / 1280, corners[4], 0.001f)
        assertEquals(1f, kotlin.math.abs(corners[1]), 0f)
    }

    @Test fun uprightWithoutBars() {
        val corners = back.corners(1920, 1080, 90, 1280, 720, true)
        assertEquals(listOf(-1f, 1f, -1f, 1f), listOf(corners[0], corners[4], corners[8], corners[12]))
        // the whole width of the upright picture, and of its height only the middle
        val part = (9.0 / 16) * (9.0 / 16)
        val seen = seen(corners)
        assertEquals(1f, seen[0].second, 0.001f)
        assertEquals(0f, seen[1].second, 0.001f)
        assertEquals((0.5 - part / 2).toFloat(), seen[0].first, 0.001f)
        assertEquals((0.5 + part / 2).toFloat(), seen[2].first, 0.001f)
    }

    @Test fun theOtherCameraTurnsTheOtherWay() {
        assertEquals(270, front.turn(0))
        assertEquals(180, front.turn(90))
        assertEquals(0, front.turn(270))
        // upright: the upper right corner of the sensor is on top on the left
        assertEquals(listOf(1f to 0f, 1f to 1f, 0f to 0f, 0f to 1f), seen(front.corners(1920, 1080, 270, 1280, 720, false)))
    }

    @Test fun fastEnoughInTheDark() {
        // what a Galaxy A55 offers
        val offered = listOf(15..15, 15..20, 20..20, 24..24, 8..30, 10..30, 15..30, 30..30, 60..60)
        assertEquals(15..30, Framing.speed(offered, 30))
        assertEquals(60..60, Framing.speed(offered, 60))
        assertEquals(10..30, Framing.speed(listOf(7..30, 10..30), 30))
        assertEquals(30..30, Framing.speed(listOf(7..30, 30..30), 60))
        assertEquals(12..24, Framing.speed(listOf(8..15, 12..24, 24..24), 30))
        assertEquals(null, Framing.speed(emptyList(), 30))
    }

    @Test fun narrowerThanTheMemory() {
        // the usual matrix, upside down, for 1080 lines in a memory of 1088
        val high = 1080f / 1088
        val crop = Framing.crop(floatArrayOf(1f, 0f, 0f, 0f, 0f, -high, 0f, 0f, 0f, 0f, 1f, 0f, 0f, high, 0f, 1f))
        assertArrayEquals(floatArrayOf(0f, 0f, 1f, high), floatArrayOf(crop.left, crop.top, crop.width, crop.height), 0.0001f)
        // turned by a quarter as well
        val turned = Framing.crop(floatArrayOf(0f, -high, 0f, 0f, -1f, 0f, 0f, 0f, 0f, 0f, 1f, 0f, 1f, high, 0f, 1f))
        assertArrayEquals(floatArrayOf(0f, 0f, 1f, high), floatArrayOf(turned.left, turned.top, turned.width, turned.height), 0.0001f)
        assertEquals(Framing.Crop(), Framing.crop(FloatArray(16)))
        assertEquals(high, seen(back.corners(1920, 1088, 0, 1280, 720, false, crop))[2].second, 0.001f)
    }

    @Test fun doesNotJumpBetweenTwoPositions() {
        assertEquals(0, Framing.held(0, 50))
        assertEquals(90, Framing.held(0, 60))
        assertEquals(90, Framing.held(90, 40))
        assertEquals(0, Framing.held(90, 30))
        assertEquals(0, Framing.held(0, 330))
        assertEquals(270, Framing.held(0, 290))
        assertEquals(0, Framing.held(270, 350))
        assertEquals(180, Framing.held(0, 170))
    }
}
