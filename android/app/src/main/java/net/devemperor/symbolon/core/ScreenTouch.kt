package net.devemperor.symbolon.core

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.hypot

/** What the fingers on the picture of a PC want from it. Places in the picture from 0 to 1. */
interface ScreenSink {
    fun move(x: Double, y: Double)
    fun button(button: Int, down: Boolean)

    /** In 1/120 notches of a mouse wheel; up and right are positive. */
    fun wheel(vertical: Int, horizontal: Int)

    /** The lens shows another part of the picture. */
    fun looked()

    /** The finger has stayed long enough for the right button or to drag something. */
    fun held()
}

/**
 * The gestures on the picture of a PC. Positions in dp, times in ms. Knows nothing about Android.
 *
 * By touch: a tap clicks where the finger is, a swipe scrolls, holding clicks with the right button, and moving after
 * that drags. As a pointer: one finger moves it from where it is, and two fingers scroll. In both, two fingers
 * tap for the right button, and zoom.
 */
class ScreenTouch(private val lens: Lens, private val sink: ScreenSink) {
    var asPointer = false
        set(value) {
            if (field != value) cancel()
            field = value
        }
    var pointerSpeed = 1.0
    var scrollSpeed = 1.0
    /** How long a finger has to stay for the right button, in ms. */
    var patience = 400L

    /** Where the pointer of the PC is. */
    var x = 0.5
        private set
    var y = 0.5
        private set

    /** When [timer] wants to be called next, or null. */
    var deadline: Long? = null
        private set

    /** True while scrolling runs on by itself: then [glide] wants to be called for every picture. */
    val gliding get() = glideX != 0.0 || glideY != 0.0

    private enum class Mode { IDLE, UNDECIDED, HELD, SCROLL, DRAG, POINTER, SEVERAL, VIEW, WHEEL, SPENT }
    private class Finger(val id: Int, var x: Double, var y: Double)

    private val fingers = ArrayList<Finger>()
    private var mode = Mode.IDLE
    private var began = 0L
    private var startX = 0.0
    private var startY = 0.0
    private var centreX = 0.0
    private var centreY = 0.0
    private var startCentreX = 0.0
    private var startCentreY = 0.0
    private var spread = 0.0
    private var startSpread = 0.0
    private var lastTap = Long.MIN_VALUE / 2
    private var restX = 0.0
    private var restY = 0.0
    private var velocityX = 0.0
    private var velocityY = 0.0
    private var lastMove = 0L
    private var glideX = 0.0
    private var glideY = 0.0
    private var glideTime = 0L

    fun down(id: Int, atX: Double, atY: Double, time: Long) {
        fingers += Finger(id, atX, atY)
        when {
            fingers.size == 1 -> {
                // a finger that stops the glide does not click
                val stopped = gliding
                stopGliding()
                mode = if (stopped) Mode.SPENT else Mode.UNDECIDED
                began = time
                startX = atX
                startY = atY
                deadline = if (stopped) null else time + patience
            }
            mode == Mode.DRAG -> {}
            fingers.size == 2 && mode != Mode.SPENT -> {
                deadline = null
                mode = Mode.SEVERAL
                measure()
                startCentreX = centreX
                startCentreY = centreY
                startSpread = spread
            }
            else -> {
                deadline = null
                mode = Mode.SPENT
            }
        }
    }

    private fun measure() {
        centreX = (fingers[0].x + fingers[1].x) / 2
        centreY = (fingers[0].y + fingers[1].y) / 2
        spread = hypot(fingers[0].x - fingers[1].x, fingers[0].y - fingers[1].y)
    }

    /** One finger has moved. */
    fun move(id: Int, toX: Double, toY: Double, time: Long) {
        val finger = fingers.find { it.id == id } ?: return
        val dx = toX - finger.x
        val dy = toY - finger.y
        if (dx == 0.0 && dy == 0.0) return
        finger.x = toX
        finger.y = toY
        val first = finger === fingers[0]
        when (mode) {
            Mode.UNDECIDED, Mode.HELD -> if (first && hypot(toX - startX, toY - startY) > if (asPointer) SLOP_POINTER else SLOP) {
                deadline = null
                val held = mode == Mode.HELD
                mode = if (held) Mode.DRAG else if (asPointer) Mode.POINTER else Mode.SCROLL
                if (!asPointer) go(startX, startY)
                if (held) sink.button(Button.LEFT, true)
                lastMove = time
                travel(dx, dy, time)
            }
            Mode.SCROLL, Mode.POINTER, Mode.DRAG -> if (first) travel(dx, dy, time)
            Mode.SEVERAL -> {
                measure()
                val moved = hypot(centreX - startCentreX, centreY - startCentreY)
                if (abs(spread - startSpread) > SLOP * 1.5) mode = Mode.VIEW
                else if (moved > SLOP) mode = if (asPointer) Mode.WHEEL else Mode.VIEW
                lastMove = time
            }
            Mode.VIEW -> {
                val beforeX = centreX
                val beforeY = centreY
                val before = spread
                measure()
                if (before > 1 && spread > 1) lens.zoom(spread / before, centreX, centreY)
                lens.pan(centreX - beforeX, centreY - beforeY)
                sink.looked()
            }
            Mode.WHEEL -> {
                val beforeX = centreX
                val beforeY = centreY
                measure()
                scroll(centreX - beforeX, centreY - beforeY, time)
            }
            Mode.IDLE, Mode.SPENT -> {}
        }
    }

    private fun travel(dx: Double, dy: Double, time: Long) {
        if (mode == Mode.SCROLL) return scroll(dx, dy, time)
        if (asPointer) {
            // slowly, it can be placed on a single letter, and quickly, it gets across the whole screen
            val speed = hypot(dx, dy) / (time - lastMove).coerceIn(4, 40)
            val gain = pointerSpeed * (0.8 + 1.4 * (speed / 0.9).coerceAtMost(1.6))
            x = (x + dx * gain / lens.wide).coerceIn(0.0, 1.0)
            y = (y + dy * gain / lens.high).coerceIn(0.0, 1.0)
            lens.follow(x, y)
            sink.looked()
            sink.move(x, y)
        } else {
            go(fingers[0].x, fingers[0].y)
        }
        lastMove = time
    }

    private fun go(atX: Double, atY: Double) {
        x = lens.pictureX(atX)
        y = lens.pictureY(atY)
        sink.move(x, y)
    }

    private fun scroll(dx: Double, dy: Double, time: Long) {
        val passed = (time - lastMove).coerceAtLeast(1)
        val share = 1 - exp(-passed / 30.0)
        velocityX += (dx / passed - velocityX) * share
        velocityY += (dy / passed - velocityY) * share
        lastMove = time
        wheel(dx, dy)
    }

    private fun wheel(dx: Double, dy: Double) {
        // the content moves about as far as the finger does
        val units = 120 / PIXELS_PER_NOTCH / lens.scale * scrollSpeed
        restX -= dx * units
        restY += dy * units
        val horizontal = restX.toInt()
        val vertical = restY.toInt()
        if (horizontal == 0 && vertical == 0) return
        restX -= horizontal
        restY -= vertical
        sink.wheel(vertical, horizontal)
    }

    fun up(id: Int, time: Long) {
        val finger = fingers.find { it.id == id } ?: return
        val first = finger === fingers[0]
        fingers -= finger
        when (mode) {
            Mode.UNDECIDED, Mode.HELD -> {
                val held = mode == Mode.HELD
                if (!asPointer) {
                    // the second tap of a double click belongs to the same place, even if the finger does not hit it
                    val same = !held && time - lastTap < DOUBLE && hypot(startX - tapX, startY - tapY) < SLOP * 3
                    if (!same) {
                        tapX = startX
                        tapY = startY
                    }
                    go(tapX, tapY)
                }
                click(if (held) Button.RIGHT else Button.LEFT)
                lastTap = if (held) Long.MIN_VALUE / 2 else time
            }
            Mode.DRAG -> if (first) {
                sink.button(Button.LEFT, false)
                mode = Mode.SPENT
            }
            Mode.SEVERAL -> {
                if (time - began < patience) {
                    if (!asPointer) go(startX, startY)
                    click(Button.RIGHT)
                }
                mode = Mode.SPENT
            }
            Mode.SCROLL, Mode.WHEEL -> {
                if (time - lastMove < 60 && hypot(velocityX, velocityY) > GLIDE_FROM) {
                    glideX = velocityX
                    glideY = velocityY
                    glideTime = time
                }
                mode = Mode.SPENT
            }
            // the finger that is left does nothing until it is lifted too
            else -> mode = Mode.SPENT
        }
        velocityX = 0.0
        velocityY = 0.0
        deadline = null
        if (fingers.isEmpty()) mode = Mode.IDLE
    }

    private var tapX = 0.0
    private var tapY = 0.0

    private fun click(button: Int) {
        sink.button(button, true)
        sink.button(button, false)
    }

    fun timer(time: Long) {
        if (time < (deadline ?: return)) return
        deadline = null
        if (mode != Mode.UNDECIDED) return
        mode = Mode.HELD
        sink.held()
    }

    fun glide(time: Long) {
        if (!gliding) return
        val passed = (time - glideTime).coerceIn(0, 100)
        glideTime = time
        wheel(glideX * passed, glideY * passed)
        val slower = exp(-passed / 330.0)
        glideX *= slower
        glideY *= slower
        if (hypot(glideX, glideY) < 0.02) stopGliding()
    }

    fun stopGliding() {
        glideX = 0.0
        glideY = 0.0
    }

    /** Whatever was going on does not count any more. */
    fun cancel() {
        if (mode == Mode.DRAG) sink.button(Button.LEFT, false)
        fingers.clear()
        mode = Mode.IDLE
        deadline = null
        stopGliding()
    }

    private companion object {
        const val SLOP = 9.0
        const val SLOP_POINTER = 3.0
        const val DOUBLE = 350L
        const val PIXELS_PER_NOTCH = 60.0
        /** In dp per ms. */
        const val GLIDE_FROM = 0.15
    }
}
