package net.devemperor.symbolon.core

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.sign

/** What the touchpad and the air mouse want the PC to do. Pixels are those of a 1920 px wide screen. */
interface PointerSink {
    fun move(dx: Double, dy: Double, time: Long)

    /** In 1/120 notches of a mouse wheel; up and right are positive. */
    fun scroll(dx: Double, dy: Double, time: Long)
    fun zoom(delta: Double, time: Long)
    fun button(button: Int, down: Boolean)
    fun action(action: Int)
}

enum class AirTouch {
    /** A finger has arrived: stand still, but a clear movement of the phone later on is a drag. */
    PRESSED,

    /** Several fingers scroll or zoom: stand still until they are gone. */
    SEVERAL,
    RELEASED,
}

object Button {
    const val LEFT = 0
    const val RIGHT = 1
    const val MIDDLE = 2
}

object Action {
    const val DESKTOP_LEFT = 1
    const val DESKTOP_RIGHT = 2
    const val OVERVIEW = 3
    const val SHOW_DESKTOP = 4
    const val LOCK = 5
}

/**
 * The gestures of the touch surface. Positions in mm, times in µs. Knows nothing about Android, so that the
 * tests can play whole gestures.
 *
 * One finger moves, a tap clicks, tap and hold drags. Two fingers scroll, tap for the right button, or zoom.
 * Three fingers switch desktops, or tap for the middle button.
 */
class Touchpad(private val sink: PointerSink) {
    var tapToClick = true
    var pointerSpeed = 1.0
    var scrollSpeed = 1.0
    var naturalScroll = true

    /** Size of the surface, to continue a drag that has reached its edge. */
    var width = 60.0
    var height = 90.0

    /** While the air mouse is on, one finger does not move the pointer itself: these are called instead. */
    var onHold: ((holding: Boolean, time: Long) -> Unit)? = null

    /**
     * While the pointer follows the phone all the time, one finger is the left button: a tap clicks, a finger that
     * stays holds the button. The pointer is told to stand still, or the push of the finger would shift it.
     */
    var onTouch: ((touch: AirTouch, time: Long) -> Unit)? = null

    /** When [timer] wants to be called next, or null. */
    var deadline: Long? = null
        private set

    /** True while scrolling runs on by itself: then [glide] wants to be called for every picture. */
    val gliding get() = glideX != 0.0 || glideY != 0.0

    private enum class Mode { IDLE, UNDECIDED, POINTER, HOLD, PRESSED, SEVERAL, SCROLL, ZOOM, SWIPE, SPENT }
    private enum class Tap { NONE, WAITING, SECOND, DRAGGING, DRAG_PAUSED }

    private class Finger(val id: Int, var x: Double, var y: Double) {
        var startX = x
        var startY = y
    }

    private val fingers = ArrayList<Finger>()
    private val pointer = FingerPointer()
    private var mode = Mode.IDLE
    private var tap = Tap.NONE
    private var began = 0L
    private var most = 0
    private var stoppedGlide = false

    private var centreX = 0.0
    private var centreY = 0.0
    private var startCentreX = 0.0
    private var startCentreY = 0.0
    private var startSpread = 0.0
    private var spread = 0.0

    private enum class Axis { FREE, HORIZONTAL, VERTICAL }
    private var axis = Axis.FREE
    private var acrossX = 0.0
    private var acrossY = 0.0
    private val scrollFilter = OneEuro2D(minCutoff = 6.0, beta = 0.5, speedCutoff = 12.0)
    private var velocityX = 0.0
    private var velocityY = 0.0
    private var scrollTime = 0L
    private var glideX = 0.0
    private var glideY = 0.0
    private var glideTime = 0L

    private var swipeSteps = 0

    fun down(id: Int, x: Double, y: Double, time: Long) {
        if (fingers.isEmpty()) {
            stoppedGlide = gliding
            stopGliding()
            began = time
            most = 0
            mode = Mode.UNDECIDED
            when (tap) {
                Tap.WAITING -> tap = Tap.SECOND
                Tap.DRAG_PAUSED -> tap = Tap.DRAGGING
                else -> {}
            }
            deadline = null
            if (tap == Tap.SECOND) deadline = time + SECOND_HOLD
            else if (onHold != null || onTouch != null) deadline = time + HOLD_DELAY
        }
        fingers += Finger(id, x, y)
        most = maxOf(most, fingers.size)
        if (fingers.size == 1) {
            onTouch?.invoke(AirTouch.PRESSED, time)
            return
        }

        // the button is held already: whatever the second finger does, it stays that way
        if (mode == Mode.PRESSED) return
        onTouch?.invoke(AirTouch.SEVERAL, time)

        // another finger while dragging changes nothing
        if (tap == Tap.DRAGGING) return
        if (mode == Mode.SPENT) return
        if (mode == Mode.HOLD) onHold?.invoke(false, time)
        if (tap != Tap.NONE) endTap()
        deadline = null
        mode = Mode.SEVERAL
        beginSeveral()
    }

    /** New positions of all fingers at one moment: call [place] for each, then this. */
    fun moved(time: Long) {
        if (fingers.isEmpty()) return
        when (mode) {
            Mode.UNDECIDED -> {
                if (onTouch != null) return
                val finger = fingers[0]
                val way = hypot(finger.x - finger.startX, finger.y - finger.startY)
                // A tap may slip a little; a finger that has been resting may start with the smallest movement.
                val slack = if (tap == Tap.DRAGGING) 0.3 else if (time - began < TAP_TIME) 1.2 else 0.35
                if (way < slack) return
                if (tap == Tap.SECOND) {
                    tap = Tap.DRAGGING
                    deadline = null
                }
                if (onHold != null) {
                    if (tap == Tap.DRAGGING) hold(time)
                    return
                }
                mode = Mode.POINTER
                pointer.reset(finger.x, finger.y, time)
            }
            Mode.POINTER -> {
                val finger = fingers[0]
                pointer.sample(finger.x, finger.y, size, time)
                if (pointer.dx != 0.0 || pointer.dy != 0.0) sink.move(pointer.dx * pointerSpeed, pointer.dy * pointerSpeed, time)
            }
            Mode.SEVERAL -> decideSeveral(time)
            Mode.SCROLL -> scroll(time)
            Mode.ZOOM -> zoom(time)
            Mode.SWIPE -> swipe()
            else -> {}
        }
    }

    private var size = 0.0

    fun place(id: Int, x: Double, y: Double, contactSize: Double = 0.0) {
        val finger = fingers.find { it.id == id } ?: return
        finger.x = x
        finger.y = y
        if (finger === fingers[0]) size = contactSize
    }

    fun up(id: Int, time: Long) {
        val finger = fingers.find { it.id == id } ?: return
        val leading = finger === fingers[0]
        fingers.remove(finger)

        if (fingers.isNotEmpty()) {
            when (mode) {
                Mode.SCROLL -> {
                    beginGlide(time)
                    mode = Mode.SPENT
                }
                Mode.ZOOM, Mode.SWIPE -> mode = Mode.SPENT
                Mode.POINTER -> if (leading) mode = Mode.SPENT
                else -> {}
            }
            return
        }

        val short = time - began < TAP_TIME
        when (mode) {
            Mode.PRESSED -> sink.button(Button.LEFT, false)
            Mode.UNDECIDED -> when {
                onTouch != null -> if (!stoppedGlide) {
                    sink.button(Button.LEFT, true)
                    sink.button(Button.LEFT, false)
                }
                tap == Tap.DRAGGING -> endDrag()
                short && tapToClick && !stoppedGlide -> tapped(time)
                tap == Tap.SECOND -> endTap()
            }
            Mode.POINTER -> if (tap == Tap.DRAGGING) {
                val atEdge = finger.x < EDGE || finger.y < EDGE || finger.x > width - EDGE || finger.y > height - EDGE
                if (atEdge || pointer.speed > 160) {
                    // no room left: put the finger down again within half a second and go on dragging
                    tap = Tap.DRAG_PAUSED
                    deadline = time + DRAG_PAUSE
                } else {
                    endDrag()
                }
            }
            Mode.HOLD -> {
                onHold?.invoke(false, time)
                // aiming starts early so that it feels immediate; a slow tap is still a tap
                if (tap == Tap.DRAGGING) endDrag()
                else if (time - began < SLOW_TAP_TIME && tapToClick) tapped(time)
            }
            Mode.SEVERAL -> if (time - began < SEVERAL_TAP_TIME && tapToClick && !stoppedGlide) {
                val button = if (most == 2) Button.RIGHT else Button.MIDDLE
                sink.button(button, true)
                sink.button(button, false)
            }
            Mode.SCROLL -> beginGlide(time)
            else -> {}
        }
        onTouch?.invoke(AirTouch.RELEASED, time)
        mode = Mode.IDLE
        if (tap != Tap.WAITING && tap != Tap.DRAG_PAUSED) deadline = null
    }

    /** The system took the touch away, or the surface disappears. */
    fun cancel(time: Long) {
        if (mode == Mode.HOLD) onHold?.invoke(false, time)
        if (mode == Mode.PRESSED) sink.button(Button.LEFT, false)
        if (mode != Mode.IDLE) onTouch?.invoke(AirTouch.RELEASED, time)
        fingers.clear()
        mode = Mode.IDLE
        deadline = null
        stopGliding()
        if (tap != Tap.NONE) endTap()
    }

    fun timer(time: Long) {
        val due = deadline ?: return
        if (time < due) return
        deadline = null
        when {
            tap == Tap.WAITING || tap == Tap.DRAG_PAUSED -> endTap()
            tap == Tap.SECOND -> {
                tap = Tap.DRAGGING
                if (onHold != null && mode == Mode.UNDECIDED) hold(time)
            }
            onHold != null && mode == Mode.UNDECIDED -> hold(time)
            onTouch != null && mode == Mode.UNDECIDED -> {
                mode = Mode.PRESSED
                sink.button(Button.LEFT, true)
            }
        }
    }

    // --- one finger ---------------------------------------------------------------------------------------

    private fun hold(time: Long) {
        mode = Mode.HOLD
        deadline = null
        onHold?.invoke(true, time)
    }

    /**
     * The button goes down at once and up a moment later. If the finger comes back in between and moves, the
     * button is still held: that is dragging, without an extra click before it.
     */
    private fun tapped(time: Long) {
        if (tap == Tap.SECOND) sink.button(Button.LEFT, false)
        sink.button(Button.LEFT, true)
        tap = Tap.WAITING
        deadline = time + TAP_PAUSE
    }

    private fun endTap() {
        sink.button(Button.LEFT, false)
        tap = Tap.NONE
        deadline = null
    }

    private fun endDrag() = endTap()

    // --- several fingers ----------------------------------------------------------------------------------

    private fun measure() {
        centreX = fingers.sumOf { it.x } / fingers.size
        centreY = fingers.sumOf { it.y } / fingers.size
        spread = if (fingers.size < 2) 0.0 else hypot(fingers[0].x - fingers[1].x, fingers[0].y - fingers[1].y)
    }

    private fun beginSeveral() {
        measure()
        startCentreX = centreX
        startCentreY = centreY
        startSpread = spread
        swipeSteps = 0
    }

    private fun decideSeveral(time: Long) {
        measure()
        val way = hypot(centreX - startCentreX, centreY - startCentreY)
        val opened = abs(spread - startSpread)
        if (fingers.size >= 3) {
            if (way > 6) mode = Mode.SWIPE
            return swipe()
        }
        if (fingers.size < 2) return
        // When the thumb rests and only the other finger moves, the distance changes twice as fast as the
        // centre: that is zooming as well. Fingers that scroll keep their distance.
        if (opened > 2 && opened > way * 1.2) {
            mode = Mode.ZOOM
            startSpread = spread
        } else if (way > 1.0 && opened < way || way > 3.0) {
            mode = Mode.SCROLL
            val x = abs(centreX - startCentreX)
            val y = abs(centreY - startCentreY)
            axis = if (y > x * 1.7) Axis.VERTICAL else if (x > y * 1.7) Axis.HORIZONTAL else Axis.FREE
            acrossX = 0.0
            acrossY = 0.0
            velocityX = 0.0
            velocityY = 0.0
            scrollTime = time
            scrollFilter.reset(centreX, centreY, time)
        }
    }

    private fun scroll(time: Long) {
        if (fingers.size < 2) return
        measure()
        val beforeX = scrollFilter.x
        val beforeY = scrollFilter.y
        scrollFilter.sample(centreX, centreY, time)
        var dx = scrollFilter.x - beforeX
        var dy = scrollFilter.y - beforeY

        // straight down stays straight down until the fingers clearly turn off
        acrossX = acrossX * 0.96 + dx
        acrossY = acrossY * 0.96 + dy
        when (axis) {
            Axis.VERTICAL -> if (abs(acrossX) > 5 && abs(acrossX) > abs(acrossY)) axis = Axis.FREE else dx = 0.0
            Axis.HORIZONTAL -> if (abs(acrossY) > 5 && abs(acrossY) > abs(acrossX)) axis = Axis.FREE else dy = 0.0
            Axis.FREE -> {}
        }

        val dt = (time - scrollTime) / 1e6
        scrollTime = time
        if (dt > 0) {
            val follow = 1 - exp(-dt / 0.045)
            velocityX += follow * (dx / dt - velocityX)
            velocityY += follow * (dy / dt - velocityY)
        }
        sendScroll(dx, dy, scrollFilter.speed, time)
    }

    private fun sendScroll(dx: Double, dy: Double, speed: Double, time: Long) {
        if (dx == 0.0 && dy == 0.0) return
        val factor = SCROLL_PER_MM * scrollSpeed * (1 + 1.6 * (1 - exp(-speed / 220)))
        // natural: the page follows the fingers, like paper
        val direction = if (naturalScroll) 1 else -1
        sink.scroll(-dx * factor * direction, dy * factor * direction, time)
    }

    private fun beginGlide(time: Long) {
        val rested = time - scrollTime > 60_000
        if (rested || hypot(velocityX, velocityY) < 18) return
        glideX = velocityX.coerceIn(-900.0, 900.0)
        glideY = velocityY.coerceIn(-900.0, 900.0)
        glideTime = time
    }

    /** Lets the page run out after the fingers have left it. */
    fun glide(time: Long) {
        if (!gliding) return
        val dt = ((time - glideTime) / 1e6).coerceIn(0.0, 0.05)
        glideTime = time
        val slow = exp(-dt / GLIDE_SECONDS)
        // the way during this step, exactly
        val dx = glideX * GLIDE_SECONDS * (1 - slow)
        val dy = glideY * GLIDE_SECONDS * (1 - slow)
        val speed = hypot(glideX, glideY)
        glideX *= slow
        glideY *= slow
        if (speed < 5) return stopGliding()
        sendScroll(dx, dy, speed, time)
    }

    /** A click or key ends the run, or Ctrl would suddenly zoom. */
    fun stopGliding() {
        glideX = 0.0
        glideY = 0.0
    }

    private fun zoom(time: Long) {
        if (fingers.size < 2) return
        measure()
        val before = startSpread
        if (spread < 5 || before < 5) return
        // 10 % wider = one notch
        val notches = ln(spread / before) / ln(1.1)
        startSpread = spread
        sink.zoom(notches * 120, time)
    }

    private fun swipe() {
        if (mode != Mode.SWIPE || fingers.size < 3) return
        measure()
        val x = centreX - startCentreX
        val y = centreY - startCentreY
        if (swipeSteps == 0 && abs(y) > abs(x)) {
            if (abs(y) < 8) return
            sink.action(if (y < 0) Action.OVERVIEW else Action.SHOW_DESKTOP)
            mode = Mode.SPENT
            return
        }
        // one desktop after 8 mm, another one after every further 22 mm
        val steps = if (abs(x) < 8) 0 else sign(x).toInt() * (1 + ((abs(x) - 8) / 22).toInt())
        while (swipeSteps < steps) {
            sink.action(if (naturalScroll) Action.DESKTOP_LEFT else Action.DESKTOP_RIGHT)
            swipeSteps++
        }
        while (swipeSteps > steps && steps != 0) {
            sink.action(if (naturalScroll) Action.DESKTOP_RIGHT else Action.DESKTOP_LEFT)
            swipeSteps--
        }
    }

    private companion object {
        const val TAP_TIME = 190_000L
        const val SEVERAL_TAP_TIME = 280_000L
        const val TAP_PAUSE = 170_000L
        const val SECOND_HOLD = 220_000L
        const val HOLD_DELAY = 110_000L
        const val SLOW_TAP_TIME = 220_000L
        const val DRAG_PAUSE = 500_000L
        const val EDGE = 6.0
        const val SCROLL_PER_MM = 42.0
        const val GLIDE_SECONDS = 0.38
    }
}
