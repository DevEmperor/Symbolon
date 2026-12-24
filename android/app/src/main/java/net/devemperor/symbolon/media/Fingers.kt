package net.devemperor.symbolon.media

import android.os.Handler
import android.os.SystemClock
import android.util.Size
import android.view.InputDevice
import android.view.KeyCharacterMap
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.MotionEvent.PointerCoords
import android.view.MotionEvent.PointerProperties
import java.text.Normalizer
import net.devemperor.symbolon.PcLink
import net.devemperor.symbolon.features.Clipboards
import net.devemperor.symbolon.helper.IHelper
import org.json.JSONObject

/** Mouse and keyboard of the PC on a [display] of the helper. All of it happens in the thread of [work]. */
class Fingers(private val helper: IHelper, private val display: Int, var size: Size, private val clipboards: Clipboards, private val work: Handler) {
    private var x = 0f
    private var y = 0f
    private var began = 0L  // the finger is on the glass since then
    private val letters = KeyCharacterMap.load(KeyCharacterMap.VIRTUAL_KEYBOARD)

    fun input(pc: PcLink, body: JSONObject) {
        when (body.optString("kind")) {
            "at" -> {
                x = body.optDouble("x").toFloat().coerceIn(0f, 1f) * (size.width - 1)
                y = body.optDouble("y").toFloat().coerceIn(0f, 1f) * (size.height - 1)
                if (began != 0L) touch(MotionEvent.ACTION_MOVE)
            }
            "down" -> {
                began = SystemClock.uptimeMillis()
                touch(MotionEvent.ACTION_DOWN)
            }
            "up", "end" -> if (began != 0L) {
                touch(MotionEvent.ACTION_UP)
                began = 0
            }
            "scroll" -> scroll(body.optDouble("dx").toFloat(), body.optDouble("dy").toFloat())
            "zoom" -> zoom(body.optDouble("by", 1.0).toFloat().coerceIn(0.3f, 3f))
            "text" -> type(body.optString("text"))
            "press" -> body.optInt("code").takeIf { it in ALLOWED }?.let { press(it, body.optInt("meta") and META) }
            // the PC gets what is copied, even if the phone does not send it by itself
            "copy", "cut" -> {
                press(if (body.optString("kind") == "copy") KeyEvent.KEYCODE_COPY else KeyEvent.KEYCODE_CUT, 0)
                work.postDelayed({ runCatching { helper.clip() }.getOrNull()?.let { clipboards.give(pc, it) } }, 200)
            }
        }
    }

    // --- fingers --------------------------------------------------------------------------------------------

    private fun finger(id: Int) = PointerProperties().apply {
        this.id = id
        toolType = MotionEvent.TOOL_TYPE_FINGER
    }

    private fun place(x: Float, y: Float) = PointerCoords().apply {
        this.x = x
        this.y = y
        pressure = 1f
        size = 1f
    }

    private fun send(event: MotionEvent) {
        helper.input(display, event)
        event.recycle()
    }

    private fun touch(action: Int) = touch(action, began, place(x, y))

    private fun touch(action: Int, since: Long, vararg at: PointerCoords) = send(
        MotionEvent.obtain(since, SystemClock.uptimeMillis(), action, at.size, Array(at.size, ::finger), at, 0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0),
    )

    /** 96 of the PC are one notch of the wheel. */
    private fun scroll(dx: Float, dy: Float) {
        val now = SystemClock.uptimeMillis()
        val mouse = PointerProperties().apply {
            id = 0  // without one, Android drops it
            toolType = MotionEvent.TOOL_TYPE_MOUSE
        }
        val at = PointerCoords().apply {
            x = this@Fingers.x
            y = this@Fingers.y
            setAxisValue(MotionEvent.AXIS_HSCROLL, dx / 96)
            setAxisValue(MotionEvent.AXIS_VSCROLL, dy / 96)
        }
        send(MotionEvent.obtain(now, now, MotionEvent.ACTION_SCROLL, 1, arrayOf(mouse), arrayOf(at), 0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_MOUSE, 0))
    }

    /** Two fingers around the pointer, further apart or closer together. */
    private fun zoom(by: Float) {
        if (began != 0L) return
        val room = minOf(size.width, size.height) * 0.22f
        val from = if (by > 1) room / by else room
        val to = if (by > 1) room else room * by
        val since = SystemClock.uptimeMillis()
        fun at(part: Float): Array<PointerCoords> {
            val apart = from + (to - from) * part
            return arrayOf(place((x - apart).coerceAtLeast(0f), (y - apart).coerceAtLeast(0f)), place((x + apart).coerceAtMost(size.width - 1f), (y + apart).coerceAtMost(size.height - 1f)))
        }
        val second = 1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT
        touch(MotionEvent.ACTION_DOWN, since, at(0f)[0])
        touch(MotionEvent.ACTION_POINTER_DOWN or second, since, *at(0f))
        for (step in 1..6) work.postDelayed({ touch(MotionEvent.ACTION_MOVE, since, *at(step / 6f)) }, step * 10L)
        work.postDelayed({
            touch(MotionEvent.ACTION_POINTER_UP or second, since, *at(1f))
            touch(MotionEvent.ACTION_UP, since, at(1f)[0])
        }, 70)
    }

    // --- keys -----------------------------------------------------------------------------------------------

    private fun press(code: Int, meta: Int) {
        val now = SystemClock.uptimeMillis()
        for (action in intArrayOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP))
            helper.input(display, KeyEvent(now, now, action, code, 0, meta, KeyCharacterMap.VIRTUAL_KEYBOARD, 0, 0, InputDevice.SOURCE_KEYBOARD))
    }

    /** As if somebody typed it. What no key has goes over the clipboard, and so does a long text, which would take a while. */
    private fun type(text: String) {
        val keys = if (text.length > 60) null else text.map { events(it) ?: return paste(text) }
        if (keys == null) return paste(text)
        for (events in keys) for (event in events) helper.input(display, event)
    }

    private fun events(letter: Char): List<KeyEvent>? {
        if (letter == '\n') return key(KeyEvent.KEYCODE_ENTER)
        letters.getEvents(charArrayOf(letter))?.let { return it.toList() }
        // é is an accent and an e. On a keyboard, the accent comes first
        val parts = Normalizer.normalize(letter.toString(), Normalizer.Form.NFD)
        return if (parts.length == 2) letters.getEvents(charArrayOf(parts[1], parts[0]))?.toList() else null
    }

    private fun key(code: Int) = SystemClock.uptimeMillis().let { now -> listOf(KeyEvent(now, now, KeyEvent.ACTION_DOWN, code, 0), KeyEvent(now, now, KeyEvent.ACTION_UP, code, 0)) }

    private fun paste(text: String) {
        clipboards.lend(text)
        work.postDelayed({ press(KeyEvent.KEYCODE_PASTE, 0) }, 60)
    }

    private companion object {
        /** Nothing that belongs to the whole phone, such as the power key. */
        val ALLOWED = setOf(KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_TAB, KeyEvent.KEYCODE_SPACE, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_DEL, KeyEvent.KEYCODE_FORWARD_DEL,
            KeyEvent.KEYCODE_ESCAPE, KeyEvent.KEYCODE_PAGE_UP, KeyEvent.KEYCODE_PAGE_DOWN, KeyEvent.KEYCODE_MOVE_HOME, KeyEvent.KEYCODE_MOVE_END) +
            (KeyEvent.KEYCODE_DPAD_UP..KeyEvent.KEYCODE_DPAD_CENTER) + (KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9) + (KeyEvent.KEYCODE_A..KeyEvent.KEYCODE_Z) + (KeyEvent.KEYCODE_F1..KeyEvent.KEYCODE_F12)
        const val META = KeyEvent.META_SHIFT_ON or KeyEvent.META_SHIFT_LEFT_ON or KeyEvent.META_CTRL_ON or KeyEvent.META_CTRL_LEFT_ON or KeyEvent.META_ALT_ON or KeyEvent.META_ALT_LEFT_ON
    }
}
