package net.devemperor.symbolon.core

import java.nio.ByteBuffer
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** What a game controller looks like at a moment. Sticks go from -1 (left, up) to 1, triggers from 0 to 1. */
data class PadState(
    val buttons: Int = 0, val leftX: Float = 0f, val leftY: Float = 0f, val rightX: Float = 0f, val rightY: Float = 0f,
    val leftTrigger: Float = 0f, val rightTrigger: Float = 0f,
) {
    fun toBytes(): ByteArray {
        fun stick(value: Float) = (value.coerceIn(-1f, 1f) * 32767).roundToInt().toShort()
        fun trigger(value: Float) = (value.coerceIn(0f, 1f) * 255).roundToInt().toByte()
        return ByteBuffer.allocate(12).putShort(buttons.toShort()).putShort(stick(leftX)).putShort(stick(leftY)).putShort(stick(rightX)).putShort(stick(rightY))
            .put(trigger(leftTrigger)).put(trigger(rightTrigger)).array()
    }

    /** A real controller and the one on the screen may be used at the same time. */
    operator fun plus(other: PadState): PadState {
        fun more(one: Float, two: Float) = if (one * one >= two * two) one else two
        return PadState(
            buttons or other.buttons, more(leftX, other.leftX), more(leftY, other.leftY), more(rightX, other.rightX), more(rightY, other.rightY),
            max(leftTrigger, other.leftTrigger), max(rightTrigger, other.rightTrigger),
        )
    }

    companion object {
        const val A = 1
        const val B = 1 shl 1
        const val X = 1 shl 2
        const val Y = 1 shl 3
        const val LEFT_SHOULDER = 1 shl 4
        const val RIGHT_SHOULDER = 1 shl 5
        const val BACK = 1 shl 6
        const val START = 1 shl 7
        const val GUIDE = 1 shl 8
        const val LEFT_STICK = 1 shl 9
        const val RIGHT_STICK = 1 shl 10
        const val UP = 1 shl 11
        const val DOWN = 1 shl 12
        const val LEFT = 1 shl 13
        const val RIGHT = 1 shl 14

        // only on the screen, they become the triggers
        const val LEFT_TRIGGER = 1 shl 16
        const val RIGHT_TRIGGER = 1 shl 17
        const val CROSS = UP or DOWN or LEFT or RIGHT
    }
}

/** Where everything lies on a screen of this size. [dp] is a density-independent pixel. */
class PadLayout(val width: Float, val height: Float, dp: Float) {
    class Key(val button: Int, val x: Float, val y: Float, val halfWidth: Float, val halfHeight: Float, val round: Boolean) {
        /** How far outside of it a point is, in relation to its size. Below 1 it is on it. */
        fun away(px: Float, py: Float): Float =
            if (round) hypot(px - x, py - y) / halfWidth else max(kotlin.math.abs(px - x) / halfWidth, kotlin.math.abs(py - y) / halfHeight)
    }

    /** Everything shrinks and grows together, so that the thumbs find the same places. */
    val unit = dp * min(height / dp / 392f, width / dp / 760f).coerceIn(0.62f, 1.25f)
    val stickRadius = 58 * unit
    val crossX = 282 * unit
    val crossY = height - 88 * unit
    val crossRadius = 66 * unit
    val leftStickX = 122 * unit
    val leftStickY = height * 0.5f + 20 * unit
    val rightStickX = width - 282 * unit
    val rightStickY = height - 88 * unit

    val keys: List<Key> = buildList {
        val x = width - 118 * unit
        val y = height * 0.5f + 20 * unit
        val spread = 56 * unit
        for ((button, dx, dy) in listOf(Triple(PadState.A, 0, 1), Triple(PadState.B, 1, 0), Triple(PadState.X, -1, 0), Triple(PadState.Y, 0, -1)))
            add(Key(button, x + dx * spread, y + dy * spread, 33 * unit, 33 * unit, true))
        val top = 27 * unit
        add(Key(PadState.LEFT_TRIGGER, 62 * unit, top, 58 * unit, 25 * unit, false))
        add(Key(PadState.LEFT_SHOULDER, 186 * unit, top, 58 * unit, 25 * unit, false))
        add(Key(PadState.RIGHT_SHOULDER, width - 186 * unit, top, 58 * unit, 25 * unit, false))
        add(Key(PadState.RIGHT_TRIGGER, width - 62 * unit, top, 58 * unit, 25 * unit, false))
        add(Key(PadState.BACK, width / 2 - 62 * unit, top, 21 * unit, 21 * unit, true))
        add(Key(PadState.GUIDE, width / 2, top, 25 * unit, 25 * unit, true))
        add(Key(PadState.START, width / 2 + 62 * unit, top, 21 * unit, 21 * unit, true))
    }

    /** What a finger presses here: also two neighbours at once, if it lies between them. */
    fun pressed(x: Float, y: Float): Int {
        val cross = hypot(x - crossX, y - crossY)
        if (cross < crossRadius * 1.3f) return if (cross < crossRadius * 0.2f) 0 else cross(x - crossX, y - crossY)
        return keys.filter { it.away(x, y) < REACH }.fold(0) { all, key -> all or key.button }
    }

    fun isKey(x: Float, y: Float) = hypot(x - crossX, y - crossY) < crossRadius * 1.3f || keys.any { it.away(x, y) < REACH }

    private fun cross(dx: Float, dy: Float): Int = when (((atan2(dy, dx) / (PI / 4)).roundToInt() + 8) % 8) {
        0 -> PadState.RIGHT
        1 -> PadState.RIGHT or PadState.DOWN
        2 -> PadState.DOWN
        3 -> PadState.DOWN or PadState.LEFT
        4 -> PadState.LEFT
        5 -> PadState.LEFT or PadState.UP
        6 -> PadState.UP
        else -> PadState.UP or PadState.RIGHT
    }

    private companion object {
        const val REACH = 1.22f
    }
}

/** Turns the fingers on the screen into a controller. A stick begins where the thumb lands. */
class PadFingers(private var layout: PadLayout) {
    class Stick(var x: Float, var y: Float, val left: Boolean) {
        var dx = 0f
        var dy = 0f
        var clicked = false
    }

    private sealed interface Finger
    private class OnStick(val stick: Stick) : Finger
    private class OnKeys(var pressed: Int) : Finger
    private class Lift(val x: Float, val y: Float, val time: Long)

    private val fingers = HashMap<Int, Finger>()
    private var lastLeft: Lift? = null
    private var lastRight: Lift? = null

    val sticks get() = fingers.values.filterIsInstance<OnStick>().map { it.stick }
    val pressed get() = fingers.values.fold(0) { all, finger -> if (finger is OnKeys) all or finger.pressed else all }

    val state: PadState
        get() {
            val left = sticks.find { it.left }
            val right = sticks.find { !it.left }
            var buttons = pressed
            if (left?.clicked == true) buttons = buttons or PadState.LEFT_STICK
            if (right?.clicked == true) buttons = buttons or PadState.RIGHT_STICK
            return PadState(
                buttons and 0xffff, left?.dx ?: 0f, left?.dy ?: 0f, right?.dx ?: 0f, right?.dy ?: 0f,
                if (buttons and PadState.LEFT_TRIGGER != 0) 1f else 0f, if (buttons and PadState.RIGHT_TRIGGER != 0) 1f else 0f,
            )
        }

    fun resize(layout: PadLayout) {
        this.layout = layout
        letGo()
    }

    /** [time] in milliseconds. */
    fun down(id: Int, x: Float, y: Float, time: Long) {
        val left = x < layout.width / 2
        if (layout.isKey(x, y) || sticks.any { it.left == left }) {
            fingers[id] = OnKeys(layout.pressed(x, y))
            return
        }
        // the whole circle has to be on the screen, or one direction could not be reached
        val r = layout.stickRadius
        fun inside(value: Float, size: Float) = if (size < 2 * r) size / 2 else value.coerceIn(r, size - r)
        val stick = Stick(inside(x, layout.width), inside(y, layout.height), left)
        val last = if (left) lastLeft else lastRight
        stick.clicked = last != null && time - last.time < DOUBLE_TAP && hypot(x - last.x, y - last.y) < r
        fingers[id] = OnStick(stick)
        push(stick, x, y)
    }

    fun move(id: Int, x: Float, y: Float) {
        when (val finger = fingers[id]) {
            is OnStick -> push(finger.stick, x, y)
            is OnKeys -> finger.pressed = layout.pressed(x, y)
            null -> Unit
        }
    }

    fun up(id: Int, x: Float, y: Float, time: Long) {
        val finger = fingers.remove(id)
        if (finger is OnStick) if (finger.stick.left) lastLeft = Lift(x, y, time) else lastRight = Lift(x, y, time)
    }

    fun letGo() {
        fingers.clear()
        lastLeft = null
        lastRight = null
    }

    private fun push(stick: Stick, x: Float, y: Float) {
        val r = layout.stickRadius
        val far = hypot(x - stick.x, y - stick.y)
        if (far > r) {
            // the middle is pulled along, so that the way back begins at once
            stick.x = x - (x - stick.x) / far * r
            stick.y = y - (y - stick.y) / far * r
        }
        val push = min(1f, far / r)
        // a thumb never lies quite still
        val strength = if (push < DEAD) 0f else (push - DEAD) / (1 - DEAD)
        stick.dx = if (far > 0) (x - stick.x) / max(far.coerceAtMost(r), 0.001f) * strength else 0f
        stick.dy = if (far > 0) (y - stick.y) / max(far.coerceAtMost(r), 0.001f) * strength else 0f
    }

    private companion object {
        const val DOUBLE_TAP = 280L
        const val DEAD = 0.07f
    }
}
