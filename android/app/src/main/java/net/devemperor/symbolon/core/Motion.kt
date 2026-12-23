package net.devemperor.symbolon.core

import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/**
 * One Euro filter for two axes: smooths a lot while something moves slowly (that is where trembling shows)
 * and hardly at all while it moves fast (that is where delay shows). Both axes share one speed, so that a
 * diagonal line stays a diagonal line.
 *
 * Times are in µs, [minCutoff] and [speedCutoff] in Hz, [beta] in Hz per unit and second.
 */
class OneEuro2D(var minCutoff: Double, var beta: Double, var speedCutoff: Double) {
    var x = 0.0
        private set
    var y = 0.0
        private set

    /** Smoothed speed in units per second. */
    var speed = 0.0
        private set

    private var rawX = 0.0
    private var rawY = 0.0
    private var speedX = 0.0
    private var speedY = 0.0
    private var time = Long.MIN_VALUE

    fun reset(x: Double, y: Double, time: Long) {
        this.x = x
        this.y = y
        rawX = x
        rawY = y
        speedX = 0.0
        speedY = 0.0
        speed = 0.0
        this.time = time
    }

    fun sample(x: Double, y: Double, time: Long) {
        if (this.time == Long.MIN_VALUE) return reset(x, y, time)
        val dt = (time - this.time) / 1e6
        if (dt <= 0) return
        this.time = time

        val s = smoothing(speedCutoff, dt)
        speedX += s * ((x - rawX) / dt - speedX)
        speedY += s * ((y - rawY) / dt - speedY)
        speed = hypot(speedX, speedY)
        rawX = x
        rawY = y

        val a = smoothing(minCutoff + beta * speed, dt)
        this.x += a * (x - this.x)
        this.y += a * (y - this.y)
    }

    private fun smoothing(cutoff: Double, dt: Double) = 1 - exp(-2 * PI * cutoff * dt)
}

/**
 * How far the pointer goes for one unit of movement, depending on speed: [slow] while aiming, rising smoothly
 * to [fast] while crossing the screen. [middle] is the speed at which about two thirds of the way is done.
 */
class GainCurve(private val slow: Double, private val fast: Double, private val middle: Double, private val steepness: Double) {
    fun at(speed: Double) = slow + (fast - slow) * (1 - exp(-(speed / middle).pow(steepness)))
}

/**
 * Turns the way of one finger (in mm) into the way of the pointer (in pixels of a 1920 px wide screen).
 */
class FingerPointer {
    private val filter = OneEuro2D(minCutoff = 4.0, beta = 0.7, speedCutoff = 12.0)
    private val gain = GainCurve(slow = 4.6, fast = 32.0, middle = 135.0, steepness = 1.6)
    private var gainSpeed = 0.0
    private var lastTime = 0L

    // A finger that is lifted rolls off and drags the pointer along. Its contact area shrinks at the same time.
    private var recentSize = 0.0

    var dx = 0.0
        private set
    var dy = 0.0
        private set

    /** mm per second */
    val speed get() = filter.speed

    fun reset(x: Double, y: Double, time: Long) {
        filter.reset(x, y, time)
        gainSpeed = 0.0
        recentSize = 0.0
        lastTime = time
    }

    /** [size] is the contact area in any unit, 0 if the screen does not report it. */
    fun sample(x: Double, y: Double, size: Double, time: Long) {
        val beforeX = filter.x
        val beforeY = filter.y
        filter.sample(x, y, time)
        val dt = (time - lastTime).coerceIn(0, 100_000) / 1e6
        lastTime = time

        // speeding up counts a little later than slowing down: calm at the start, exact at the target
        val follow = if (filter.speed > gainSpeed) 0.025 else 0.012
        gainSpeed += (filter.speed - gainSpeed) * (1 - exp(-dt / follow))

        recentSize = max(size, recentSize * exp(-dt / 0.25))
        val lifting = size > 0 && size < recentSize * 0.72 && filter.speed < 14
        val factor = if (lifting) 0.0 else gain.at(gainSpeed)
        dx = (filter.x - beforeX) * factor
        dy = (filter.y - beforeY) * factor
    }
}

/**
 * Turns the turning of the phone into the way of the pointer (in pixels of a 1920 px wide screen).
 *
 * Left and right is turning around the vertical, no matter how the phone lies in the hand; up and down is
 * tilting. Rolling the wrist does nothing. The pointer only follows while [aiming].
 */
class AirPointer(private val emit: (dx: Double, dy: Double, time: Long) -> Unit) {
    private val filter = OneEuro2D(minCutoff = 1.4, beta = 0.5, speedCutoff = 3.0)
    private val gain = GainCurve(slow = 13.0, fast = 58.0, middle = 55.0, steepness = 1.35)

    /** 0 = follows directly, 1 = very calm. */
    var calm = 0.5
        set(value) {
            field = value
            filter.minCutoff = 2.8 * 0.25.pow(value)
        }

    var aiming = false
        private set
    private var aimingSince = 0L

    private var up = Vector(0.0, 0.0, 1.0)
    private var turn = 0.0
    private var tilt = 0.0
    private var time = Long.MIN_VALUE
    private val rest = RestDetector()

    /** Called when a held button turns into a drag. */
    var onDrag: () -> Unit = {}

    // pressing a button shakes the phone: the pointer then stands still
    private enum class Lock { NONE, UNTIL_DRAG, FULL }
    private var lock = Lock.NONE
    private var lockedAt = 0L
    private var frozenUntil = Long.MIN_VALUE
    private var frozenTurn = 0.0
    private var frozenTilt = 0.0
    private var softStart = Long.MIN_VALUE
    private val recent = ArrayDeque<Step>()

    private class Step(val time: Long, val dx: Double, val dy: Double)
    private class Vector(val x: Double, val y: Double, val z: Double)

    /** The gravity sensor: at rest it points up. */
    fun gravity(x: Double, y: Double, z: Double) {
        val length = kotlin.math.sqrt(x * x + y * y + z * z)
        if (length > 1) up = Vector(x / length, y / length, z / length)
    }

    fun startAiming(time: Long) {
        aiming = true
        lock = Lock.NONE
        frozenUntil = Long.MIN_VALUE
        aimingSince = time
        softStart = time
        recent.clear()
    }

    /** Takes back what the finger moved while it was lifted; after a mere tap, everything. */
    fun stopAiming(time: Long) {
        if (aiming) {
            if (time - aimingSince < 130_000) takeBack(time, 150_000, 60.0) else takeBack(time, 60_000, 12.0)
        }
        aiming = false
    }

    /**
     * A button goes down: back to where the pointer was before the finger pressed, and stand still. Clicking always
     * turns the phone a little. Only somebody who keeps the button down and then clearly moves wants to drag.
     */
    fun pressed(time: Long) {
        if (!aiming) return
        takeBack(time, 80_000, 18.0)
        lock = Lock.UNTIL_DRAG
        lockedAt = time
        frozenTurn = 0.0
        frozenTilt = 0.0
    }

    /** Stand still whatever the phone does, until [released]. */
    fun lock() {
        lock = Lock.FULL
    }

    fun released(time: Long) {
        if (!aiming) return
        if (lock == Lock.NONE) takeBack(time, 40_000, 8.0)
        lock = Lock.NONE
        frozenUntil = time + 130_000
    }

    private fun takeBack(time: Long, span: Long, limit: Double) {
        val steps = recent.filter { it.time >= time - span }
        val x = steps.sumOf { it.dx }
        val y = steps.sumOf { it.dy }
        recent.clear()
        // a fast movement was meant that way
        if (hypot(x, y) in 0.01..limit) emit(-x, -y, time)
    }

    /** Turning speed in rad/s around the axes of the phone, as the gyroscope reports it. */
    fun gyroscope(x: Double, y: Double, z: Double, time: Long) {
        val before = this.time
        this.time = time
        if (before == Long.MIN_VALUE) return filter.reset(turn, tilt, time)
        val dt = (time - before) / 1e6
        if (dt <= 0) return
        if (dt > 0.1) return filter.reset(turn, tilt, time)

        rest.sample(x, y, z, time)
        val w = Vector(x - rest.x, y - rest.y, z - rest.z)

        // to the right as seen from above
        val turnSpeed = -(w.x * up.x + w.y * up.y + w.z * up.z)
        // The horizontal axis to the right of the phone: from its long edge while it points at the screen,
        // from its short edge while it stands upright. Together they never vanish.
        var rx = (1 - up.x * up.x) + up.z
        var ry = -up.x * up.y
        var rz = -up.x * up.z - up.x
        val length = kotlin.math.sqrt(rx * rx + ry * ry + rz * rz)
        if (length < 0.05) return
        rx /= length
        ry /= length
        rz /= length
        val tiltSpeed = w.x * rx + w.y * ry + w.z * rz

        val stepTurn = Math.toDegrees(turnSpeed) * dt
        val stepTilt = -Math.toDegrees(tiltSpeed) * dt
        turn += stepTurn
        tilt += stepTilt
        val beforeX = filter.x
        val beforeY = filter.y
        filter.sample(turn, tilt, time)
        if (!aiming) return

        if (lock == Lock.FULL) return
        if (lock == Lock.UNTIL_DRAG) {
            if (time < lockedAt + 300_000) return
            frozenTurn += stepTurn
            frozenTilt += stepTilt
            if (hypot(frozenTurn, frozenTilt) < 1.6) return
            lock = Lock.NONE
            softStart = time
            onDrag()
        }
        if (time < frozenUntil) return
        if (frozenUntil != Long.MIN_VALUE) {
            frozenUntil = Long.MIN_VALUE
            softStart = time
        }

        val speed = filter.speed
        // below about one degree per second it is the hand that trembles, not the user who aims
        val steady = min(1.0, speed / 0.9)
        val soft = if (softStart == Long.MIN_VALUE) 1.0 else min(1.0, (time - softStart) / 90_000.0)
        val factor = gain.at(speed) * steady * soft
        val dx = (filter.x - beforeX) * factor
        val dy = (filter.y - beforeY) * factor
        recent.addLast(Step(time, dx, dy))
        while (recent.first().time < time - 150_000) recent.removeFirst()
        emit(dx, dy, time)
    }

    /**
     * A gyroscope that lies still often reports a little turning anyway. While the phone lies on the table,
     * this learns how much, so that the pointer does not drift later.
     */
    private class RestDetector {
        var x = 0.0
        var y = 0.0
        var z = 0.0
        private var start = Long.MIN_VALUE
        private var count = 0
        private val sum = DoubleArray(3)
        private val low = DoubleArray(3)
        private val high = DoubleArray(3)

        fun sample(x: Double, y: Double, z: Double, time: Long) {
            val values = doubleArrayOf(x, y, z)
            if (count == 0) {
                start = time
                for (i in 0..2) {
                    sum[i] = 0.0
                    low[i] = values[i]
                    high[i] = values[i]
                }
            }
            count++
            for (i in 0..2) {
                sum[i] += values[i]
                low[i] = min(low[i], values[i])
                high[i] = max(high[i], values[i])
            }
            if ((0..2).any { high[it] - low[it] > 0.012 }) {
                count = 0
                return
            }
            if (time - start < 600_000) return
            val mean = sum.map { it / count }
            count = 0
            if (mean.any { kotlin.math.abs(it) > 0.06 }) return  // turning steadily, not lying still
            this.x += 0.4 * (mean[0] - this.x)
            this.y += 0.4 * (mean[1] - this.y)
            this.z += 0.4 * (mean[2] - this.z)
        }
    }
}
