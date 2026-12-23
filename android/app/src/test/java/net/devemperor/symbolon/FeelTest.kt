package net.devemperor.symbolon

import java.util.Random
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt
import net.devemperor.symbolon.core.AirPointer
import net.devemperor.symbolon.core.FingerPointer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Measures how the pointer behaves for simulated fingers and hands. The numbers are printed, the limits keep
 * later changes from making it worse. Pixels are those of a 1920 px wide screen.
 */
class FeelTest {
    private val random = Random(3)

    private fun report(text: String) = println("  $text")

    /** Smooth way from 0 to 1, as hands and fingers move (minimum jerk). */
    private fun reach(t: Double): Double {
        val s = t.coerceIn(0.0, 1.0)
        return s * s * s * (10 - 15 * s + 6 * s * s)
    }

    // --- finger ---------------------------------------------------------------------------------------------

    private class Path(val x: List<Double>, val y: List<Double>)

    private fun finger(seconds: Double, noise: Double = 0.015, size: (Double) -> Double = { 8.0 }, at: (Double) -> Pair<Double, Double>): Path {
        val pointer = FingerPointer()
        val xs = ArrayList<Double>()
        val ys = ArrayList<Double>()
        var x = 0.0
        var y = 0.0
        val step = 1 / 120.0
        val first = at(0.0)
        pointer.reset(first.first, first.second, 0)
        for (i in 1..(seconds / step).toInt()) {
            val t = i * step
            val (fx, fy) = at(t)
            pointer.sample(fx + random.nextGaussian() * noise, fy + random.nextGaussian() * noise, size(t), (t * 1e6).toLong())
            x += pointer.dx
            y += pointer.dy
            xs += x
            ys += y
        }
        return Path(xs, ys)
    }

    @Test
    fun `resting finger leaves the pointer alone`() {
        val path = finger(3.0) { 20.0 to 20.0 }
        val wander = path.x.indices.maxOf { hypot(path.x[it], path.y[it]) }
        report("finger rests for 3 s: pointer wanders %.2f px at most".format(wander))
        assertTrue(wander < 0.6)
    }

    @Test
    fun `slow finger places the pointer finely`() {
        val path = finger(1.0) { t -> (reach(t / 0.8) * 2.0) to 0.0 }
        report("2 mm slowly: %.1f px, %.2f px sideways".format(path.x.last(), abs(path.y.last())))
        assertTrue(path.x.last() in 7.0..13.0)
    }

    @Test
    fun `one swipe crosses the screen`() {
        for ((mm, seconds) in listOf(15.0 to 0.25, 30.0 to 0.22, 55.0 to 0.22)) {
            val path = finger(seconds + 0.15) { t -> (reach(t / seconds) * mm) to 0.0 }
            report("%.0f mm in %.2f s: %.0f px".format(mm, seconds, path.x.last()))
        }
        val far = finger(0.4) { t -> (reach(t / 0.22) * 55.0) to 0.0 }
        assertTrue(far.x.last() > 1300)
    }

    @Test
    fun `there and back again`() {
        val path = finger(1.0) { t -> (reach(t / 0.4) - reach((t - 0.5) / 0.4)) * 30.0 to 0.0 }
        report("30 mm there and back: %.1f px from the start".format(path.x.last()))
        assertTrue(abs(path.x.last()) < 15)
    }

    @Test
    fun `lifting the finger does not move the pointer`() {
        // aims slowly, stops, then rolls off by half a millimetre while the contact area shrinks
        fun shift(sensing: Boolean): Double {
            val at = { t: Double -> (reach(t / 0.6) * 6.0) to (if (t > 0.9) (t - 0.9) / 0.05 * 0.5 else 0.0) }
            val path = finger(0.95, size = { t -> if (!sensing) 0.0 else if (t < 0.9) 8.0 else 8.0 * (1 - (t - 0.9) / 0.05 * 0.8) }, at = at)
            return abs(path.y.last())
        }
        report("lifting the finger shifts the pointer by %.1f px (without the contact area %.1f px)".format(shift(true), shift(false)))
        assertTrue(shift(true) < 1.5)
    }

    // --- hand -----------------------------------------------------------------------------------------------

    private class Hand(calm: Double = 0.5) {
        var x = 0.0
        var y = 0.0
        val pointer = AirPointer { dx, dy, _ -> x += dx; y += dy }.apply { this.calm = calm }
        var up = Triple(0.0, 0.0, 1.0)

        /** [turn] to the right and [tilt] upwards in degrees over time; [trace] sees every step. */
        fun move(from: Double, seconds: Double, turn: (Double) -> Double, tilt: (Double) -> Double, random: Random?, trace: (Double) -> Unit = {}) {
            val step = 1 / 200.0
            pointer.gravity(up.first * 9.81, up.second * 9.81, up.third * 9.81)
            // the axis to the right, level: what a person means by "up and down"
            val right = levelRight(up)
            for (i in 1..(seconds / step).toInt()) {
                val t = from + i * step
                val turnSpeed = Math.toRadians((turn(t) - turn(t - step)) / step)
                val tiltSpeed = Math.toRadians((tilt(t) - tilt(t - step)) / step)
                val noise = { random?.nextGaussian()?.times(0.0015) ?: 0.0 }
                pointer.gyroscope(
                    -turnSpeed * up.first + tiltSpeed * right.first + noise(),
                    -turnSpeed * up.second + tiltSpeed * right.second + noise(),
                    -turnSpeed * up.third + tiltSpeed * right.third + noise(),
                    (t * 1e6).toLong(),
                )
                trace(t)
            }
        }

        private fun levelRight(u: Triple<Double, Double, Double>): Triple<Double, Double, Double> {
            // forward (long edge) x up, or for an upright phone the short edge
            val byForward = Triple(u.third, 0.0, -u.first)
            val length = sqrt(byForward.first * byForward.first + byForward.third * byForward.third)
            if (length > 0.2) return Triple(byForward.first / length, 0.0, byForward.third / length)
            return Triple(1.0, 0.0, 0.0)
        }
    }

    private fun tremor(t: Double, phase: Double) = 0.06 * sin(2 * PI * 8.7 * t + phase) + 0.03 * sin(2 * PI * 11.3 * t + 2 * phase)
    private fun sway(t: Double, phase: Double) = 0.10 * sin(2 * PI * 0.7 * t + phase)

    @Test
    fun `trembling hand`() {
        for (calm in listOf(0.0, 0.5, 1.0)) {
            val hand = Hand(calm)
            hand.pointer.startAiming(0)
            val xs = ArrayList<Double>()
            hand.move(0.0, 4.0, { tremor(it, 0.3) + sway(it, 1.0) }, { tremor(it, 1.9) + sway(it, 2.0) }, random) { if (it > 1) xs += hand.x }
            // what is left of the fast trembling: the difference to a mean over 0.12 s
            val rest = (12 until xs.size - 12).map { i -> xs[i] - xs.subList(i - 12, i + 13).average() }
            val jitter = sqrt(rest.sumOf { it * it } / rest.size)
            val raw = 0.047 * 13
            report("trembling (calm %.1f): %.2f px instead of %.2f px, range %.1f px".format(calm, jitter, raw, xs.max() - xs.min()))
            if (calm == 0.5) assertTrue(jitter < 0.3)
        }
    }

    @Test
    fun `turning is followed quickly`() {
        for ((degrees, seconds) in listOf(4.0 to 0.4, 15.0 to 0.45, 30.0 to 0.5)) {
            val hand = Hand()
            hand.pointer.startAiming(0)
            val way = ArrayList<Pair<Double, Double>>()
            hand.move(0.0, 1.6, { reach((it - 0.3) / seconds) * degrees }, { 0.0 }, random) { way += it to hand.x }
            val end = way.last().second
            // when has the pointer done half of its way, compared to the hand?
            val half = way.first { it.second > end / 2 }.first - (0.3 + seconds / 2)
            val arrived = way.first { it.second > end * 0.97 }.first - (0.3 + seconds)
            report("%.0f° in %.2f s: %.0f px, late by %.0f ms half way and %.0f ms at the target".format(degrees, seconds, end, half * 1000, arrived * 1000))
            assertTrue(half < 0.045)
        }
    }

    @Test
    fun `right is right however the phone is held`() {
        val tilted = Math.toRadians(35.0)
        val rolled = Math.toRadians(40.0)
        val holds = mapOf(
            "flat" to Triple(0.0, 0.0, 1.0),
            "front raised" to Triple(0.0, sin(tilted), cos(tilted)),
            "front lowered" to Triple(0.0, -sin(tilted), cos(tilted)),
            "rolled sideways" to Triple(-sin(rolled), 0.0, cos(rolled)),
            "upright" to Triple(0.0, 1.0, 0.0),
        )
        for ((name, up) in holds) {
            val right = Hand().apply { this.up = up; pointer.startAiming(0) }
            right.move(0.0, 1.0, { reach((it - 0.2) / 0.4) * 10 }, { 0.0 }, null)
            val above = Hand().apply { this.up = up; pointer.startAiming(0) }
            above.move(0.0, 1.0, { 0.0 }, { reach((it - 0.2) / 0.4) * 10 }, null)
            report("%-17s 10° right: %4.0f, %4.0f px, 10° up: %4.0f, %4.0f px".format(name, right.x, right.y, above.x, above.y))
            assertTrue(right.x > 200 && abs(right.y) < right.x * 0.05)
            assertTrue(above.y < -200 && abs(above.x) < -above.y * 0.05)
        }
    }

    @Test
    fun `rolling the wrist does nothing`() {
        val hand = Hand()
        hand.pointer.startAiming(0)
        hand.pointer.gravity(0.0, 0.0, 9.81)
        for (i in 1..200) hand.pointer.gyroscope(0.0, Math.toRadians(40.0), 0.0, i * 5_000L)
        report("rolling the wrist: %.1f px".format(hypot(hand.x, hand.y)))
        assertTrue(hypot(hand.x, hand.y) < 5)
    }

    @Test
    fun `pressing a button does not shake the pointer away`() {
        // the thumb pushes the phone down by half a degree while it presses, and it springs back
        fun shift(guard: Boolean): Double {
            val hand = Hand()
            hand.pointer.startAiming(0)
            val push = { t: Double -> tremor(t, 1.0) - 0.5 * (reach((t - 1.0) / 0.07) - reach((t - 1.12) / 0.12)) }
            hand.move(0.0, 0.98, { tremor(it, 0.2) }, push, random)
            val before = hand.y
            var pressed = 0.0
            hand.move(0.98, 0.05, { tremor(it, 0.2) }, push, random)
            if (guard) hand.pointer.pressed(1_030_000)
            pressed = maxOf(pressed, abs(hand.y - before))
            hand.move(1.03, 0.12, { tremor(it, 0.2) }, push, random) { pressed = maxOf(pressed, abs(hand.y - before)) }
            return pressed
        }
        report("a click in the air shifts the pointer by %.1f px (without protection %.1f px)".format(shift(true), shift(false)))
        assertTrue(shift(true) < 3)
    }

    @Test
    fun `dragging in the air still works after pressing`() {
        val hand = Hand()
        hand.pointer.startAiming(0)
        var drags = 0
        hand.pointer.onDrag = { drags++ }
        hand.move(0.0, 0.5, { 0.0 }, { 0.0 }, random)
        hand.pointer.pressed(500_000)
        hand.move(0.5, 1.8, { reach((it - 0.9) / 0.6) * 20 }, { 0.0 }, random)
        report("dragging through the air by 20°: %.0f px".format(hand.x))
        assertTrue(hand.x > 500)
        assertEquals(1, drags)
    }

    @Test
    fun `a click in the air never becomes a drag`() {
        // a firm tap: the phone turns by a whole degree to and fro while the finger is down
        val hand = Hand()
        var drags = 0
        hand.pointer.onDrag = { drags++ }
        hand.pointer.startAiming(0)
        hand.move(0.0, 0.5, { tremor(it, 0.4) }, { tremor(it, 1.0) }, random)
        val x = hand.x
        val y = hand.y
        for (i in 0 until 5) {
            val start = 0.5 + i
            hand.pointer.pressed((start * 1e6).toLong())
            var far = 0.0
            hand.move(start, 0.28, { sin((it - start) / 0.28 * PI) * 1.0 }, { sin((it - start) / 0.28 * PI) * -0.8 }, random) { far = maxOf(far, hypot(hand.x - x, hand.y - y)) }
            hand.pointer.released(((start + 0.28) * 1e6).toLong())
            hand.move(start + 0.28, 0.12, { 0.0 }, { 0.0 }, random) { far = maxOf(far, hypot(hand.x - x, hand.y - y)) }
            assertTrue("moved by $far px", far < 1)
            hand.move(start + 0.4, 0.6, { 0.0 }, { 0.0 }, null)
        }
        assertEquals(0, drags)
    }

    @Test
    fun `the pointer keeps following for as long as somebody moves`() {
        val hand = Hand()
        hand.pointer.startAiming(0)
        var last = 0.0
        for (second in 0 until 20) {
            hand.move(second.toDouble(), 1.0, { 20 * sin(it * 2 * PI / 2.5) }, { 0.0 }, random)
            assertTrue("stopped after $second s", abs(hand.x - last) > 50)
            last = hand.x
        }
    }

    @Test
    fun `scrolling with two fingers holds the pointer`() {
        val hand = Hand()
        hand.pointer.startAiming(0)
        hand.move(0.0, 0.3, { 0.0 }, { 0.0 }, null)
        hand.pointer.pressed(300_000)
        hand.pointer.lock()
        hand.move(0.3, 2.0, { reach((it - 0.5) / 1.0) * 15 }, { 0.0 }, random)
        assertEquals(0.0, hand.x, 0.0)
        hand.pointer.released(2_300_000)
        hand.move(2.3, 1.0, { reach((it - 2.5) / 0.5) * 10 }, { 0.0 }, random)
        assertTrue(hand.x > 150)
    }

    @Test
    fun `a gyroscope with an error does not drift on the table`() {
        val hand = Hand()
        hand.pointer.startAiming(0)
        hand.pointer.gravity(0.0, 0.0, 9.81)
        val wrong = Math.toRadians(1.4)
        val feed = { from: Int, to: Int -> for (i in from..to) hand.pointer.gyroscope(wrong, 0.0, wrong + random.nextGaussian() * 0.001, i * 5_000L) }
        feed(1, 1600)
        val learned = hand.x
        feed(1601, 3600)
        report("gyroscope with an error of 1.4°/s: %.1f px of drift in 10 s after 8 s of rest".format(abs(hand.x - learned)))
        assertTrue(abs(hand.x - learned) < 3)
    }
}
