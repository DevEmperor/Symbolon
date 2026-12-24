package net.devemperor.symbolon.features

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.accessibilityservice.GestureDescription
import android.annotation.SuppressLint
import android.content.Context
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Point
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.InputType
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.inputmethod.EditorInfo
import kotlin.concurrent.thread
import kotlin.math.abs
import kotlin.math.roundToInt
import net.devemperor.symbolon.Feature
import net.devemperor.symbolon.Hub
import net.devemperor.symbolon.PcLink
import net.devemperor.symbolon.media.Cast
import net.devemperor.symbolon.net.Message
import org.json.JSONObject

/** Mouse and keyboard of the PC on this phone. The accessibility service of Android does the work. */
class PhoneControl(hub: Hub) : Feature(hub) {
    @Volatile var service: PhoneControlService? = null
    private val main = Handler(Looper.getMainLooper())

    override fun received(pc: PcLink, message: Message): Boolean {
        if (message.type != "phone-input") return false
        if (!hub.settings.value.control) return true
        main.post { service?.input(pc, message) }
        return true
    }

    override fun disconnected(pc: PcLink) = main.post { service?.end(pc) }.let { }
}

class PhoneControlService : AccessibilityService() {
    private val main = Handler(Looper.getMainLooper())
    private val density get() = resources.displayMetrics.density
    private lateinit var windows: WindowManager
    private var pointer: PointerView? = null
    private var x = 0f
    private var y = 0f

    private var finger: Finger? = null    // while the button is held
    private var steering: PcLink? = null  // the PC whose window stands for this screen

    private val hide = Runnable { hidePointer() }

    override fun onServiceConnected() {
        windows = getSystemService(WindowManager::class.java)
        if (Build.VERSION.SDK_INT >= 33) serviceInfo = serviceInfo.apply { flags = flags or AccessibilityServiceInfo.FLAG_INPUT_METHOD_EDITOR }
        val hub = Hub.of(this)
        hub.phoneControl.service = this
        hub.permissionsChanged()
    }

    override fun onUnbind(intent: android.content.Intent?): Boolean {
        val hub = Hub.of(this)
        hub.phoneControl.service = null
        hub.tellPermissions()
        return super.onUnbind(intent)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent) {}
    override fun onInterrupt() {}

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        steering?.let(::tellScreen)
    }

    private fun tellScreen(pc: PcLink) = screen().let { pc.send("phone-screen", JSONObject().put("width", it.x).put("height", it.y)) }

    fun end(pc: PcLink) {
        if (steering == pc) steering = null
        finger?.lift()
        finger = null
        hidePointer()
    }

    fun input(pc: PcLink, message: Message) {
        val body = message.body
        val kind = message.text("kind")
        // with the app lock, nobody but the owner uses Symbolon itself. The PC can still leave it
        val hub = Hub.of(this)
        val locked = hub.settings.value.lock && hub.visible
        // a PC does not answer its own question
        val asking = hub.casts.all.value.any { it.waiting }
        if ((locked || asking) && kind !in listOf("begin", "end", "up") && body.optString("key") !in listOf("home", "lock")) return
        when (kind) {
            "begin" -> {
                steering = pc
                tellScreen(pc)
            }
            "end" -> end(pc)
            "at" -> screen().let { place(body.optDouble("x").toFloat() * it.x, body.optDouble("y").toFloat() * it.y) }
            "move" -> move(body.optDouble("dx").toFloat(), body.optDouble("dy").toFloat())
            "down" -> press()
            "up" -> release()
            "scroll" -> scroll(body.optDouble("dx").toFloat(), body.optDouble("dy").toFloat())
            "zoom" -> zoom(body.optDouble("by", 1.0).toFloat().coerceIn(0.2f, 5f))
            "text" -> type(body.optString("text"))
            "erase" -> erase(body.optInt("count", 1).coerceIn(1, 10_000))
            "enter" -> enter()
            "key" -> when (body.optString("key")) {
                "back" -> performGlobalAction(GLOBAL_ACTION_BACK)
                "home" -> performGlobalAction(GLOBAL_ACTION_HOME)
                "recents" -> performGlobalAction(GLOBAL_ACTION_RECENTS)
                "notifications" -> performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS)
                "lock" -> performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN)
                "switches" -> performGlobalAction(GLOBAL_ACTION_QUICK_SETTINGS)
                "power" -> performGlobalAction(GLOBAL_ACTION_POWER_DIALOG)
                "left" -> caret(-1)
                "right" -> caret(1)
                "up" -> press(KeyEvent.KEYCODE_DPAD_UP)
                "down" -> press(KeyEvent.KEYCODE_DPAD_DOWN)
                "start" -> press(KeyEvent.KEYCODE_MOVE_HOME)
                "end" -> press(KeyEvent.KEYCODE_MOVE_END)
                "tab" -> press(KeyEvent.KEYCODE_TAB)
                "delete" -> press(KeyEvent.KEYCODE_FORWARD_DEL)
                "all" -> menu(android.R.id.selectAll)
                // not every kind of text field has it in its menu, but all know the keys
                "undo" -> press(KeyEvent.KEYCODE_Z, KeyEvent.META_CTRL_ON or KeyEvent.META_CTRL_LEFT_ON)
                "copy" -> copy(pc, false)
                "cut" -> copy(pc, true)
            }
        }
    }

    // --- pointer --------------------------------------------------------------------------------------------

    @Suppress("DEPRECATION")
    private fun screen() = Point().also { windows.defaultDisplay.getRealSize(it) }

    /** The PC sees the screen itself, and its own pointer on it. */
    private val seen get() = Hub.of(this).casts.all.value.any { it.agreed && it.source == Cast.Source.SCREEN }

    private fun showPointer() {
        main.removeCallbacks(hide)
        if (seen) return hidePointer()
        main.postDelayed(hide, 8000)
        if (pointer != null) return
        val size = screen()
        if (x == 0f && y == 0f || x > size.x || y > size.y) {
            x = size.x / 2f
            y = size.y / 2f
        }
        val view = PointerView(this)
        val layout = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply { layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES }
        runCatching { windows.addView(view, layout) }.onSuccess { pointer = view }
        view.place(x, y)
    }

    fun hidePointer() {
        pointer?.let { runCatching { windows.removeView(it) } }
        pointer = null
    }

    private fun move(dx: Float, dy: Float) {
        showPointer()
        place(x + dx * density, y + dy * density)
    }

    private fun place(newX: Float, newY: Float) {
        showPointer()
        val size = screen()
        x = newX.coerceIn(0f, size.x - 1f)
        y = newY.coerceIn(0f, size.y - 1f)
        pointer?.place(x, y)
        finger?.move(x, y)
    }

    private fun press() {
        showPointer()
        finger?.lift()
        finger = Finger(x, y).apply { step() }
        pointer?.pressed(true)
    }

    private fun release() {
        pointer?.pressed(false)
        finger?.lift()
        finger = null
    }

    /**
     * A finger that stays on the glass until the button is let go. Android takes such a gesture in pieces, and each one has
     * to begin exactly where the one before has ended. That is why all places are whole pixels.
     */
    private inner class Finger(x: Float, y: Float) {
        private var at = Point(x.roundToInt(), y.roundToInt())
        private val way = ArrayList<Point>()
        private var stroke: GestureDescription.StrokeDescription? = null
        private var busy = false
        private var lifted = false
        private var over = false

        fun move(x: Float, y: Float) {
            val to = Point(x.roundToInt(), y.roundToInt())
            if (to == (way.lastOrNull() ?: at)) return
            way += to
            if (!busy) step()
        }

        fun lift() {
            lifted = true
            if (!busy) step()
        }

        fun step() {
            if (over) return
            val path = Path().apply { moveTo(at.x.toFloat(), at.y.toFloat()) }
            way.forEach { path.lineTo(it.x.toFloat(), it.y.toFloat()) }
            at = way.lastOrNull() ?: at
            way.clear()
            over = lifted
            busy = true
            val piece = stroke?.continueStroke(path, 0, PIECE, !lifted) ?: GestureDescription.StrokeDescription(path, 0, PIECE, !lifted)
            stroke = piece
            val sent = runCatching {
                dispatchGesture(GestureDescription.Builder().addStroke(piece).build(), object : GestureResultCallback() {
                    override fun onCompleted(gesture: GestureDescription) {
                        busy = false
                        if (lifted || way.isNotEmpty()) step()
                    }

                    // somebody touches the phone itself, and that counts more
                    override fun onCancelled(gesture: GestureDescription) { over = true }
                }, main)
            }.getOrDefault(false)
            if (!sent) over = true
        }
    }

    private fun gesture(duration: Long, vararg paths: Path) {
        val gesture = GestureDescription.Builder()
        paths.forEach { gesture.addStroke(GestureDescription.StrokeDescription(it, 0, duration)) }
        runCatching { dispatchGesture(gesture.build(), null, null) }
    }

    private var zoomBy = 1f
    private var zooming = false

    /** Two fingers around the pointer, further apart or closer together. */
    private fun zoom(by: Float) {
        zoomBy *= by
        if (zooming) return
        zooming = true
        main.postDelayed({
            zooming = false
            val size = screen()
            val part = zoomBy.coerceIn(0.25f, 4f)
            zoomBy = 1f
            val room = minOf(size.x, size.y) * 0.32f
            val from = if (part > 1) room / part else room
            val to = if (part > 1) room else room * part
            val cx = x.coerceIn(room + 2, size.x - room - 2)
            val cy = y.coerceIn(room + 2, size.y - room - 2)
            fun line(side: Int) = Path().apply { moveTo(cx + side * from * 0.7f, cy + side * from * 0.7f); lineTo(cx + side * to * 0.7f, cy + side * to * 0.7f) }
            gesture(160, line(-1), line(1))
        }, 80)
    }

    private var scrollX = 0f
    private var scrollY = 0f
    private var scrolling = false

    /** Several notches of the wheel become one swipe. */
    private fun scroll(dx: Float, dy: Float) {
        showPointer()
        scrollX += dx * density
        scrollY += dy * density
        if (scrolling) return
        scrolling = true
        main.postDelayed({
            scrolling = false
            val size = screen()
            val fromX = x.coerceIn(40f, size.x - 40f)
            val fromY = y.coerceIn(size.y * 0.15f, size.y * 0.85f)
            val toX = (fromX + scrollX).coerceIn(1f, size.x - 2f)
            val toY = (fromY + scrollY).coerceIn(1f, size.y - 2f)
            scrollX = 0f
            scrollY = 0f
            if (abs(toX - fromX) + abs(toY - fromY) > 2) gesture(110, Path().apply { moveTo(fromX, fromY); lineTo(toX, toY) })
        }, 60)
    }

    private companion object { const val PIECE = 16L }  // ms

    // --- keyboard -------------------------------------------------------------------------------------------

    private fun field(): AccessibilityNodeInfo? = findFocus(AccessibilityNodeInfo.FOCUS_INPUT)

    private fun type(text: String) {
        if (Build.VERSION.SDK_INT >= 33) inputMethod?.currentInputConnection?.let { return it.commitText(text, 1, null) }
        change { old, from, to -> old.replaceRange(from, to, text) to from + text.length }
    }

    private fun erase(count: Int) {
        if (Build.VERSION.SDK_INT >= 33) inputMethod?.currentInputConnection?.let { return it.deleteSurroundingText(count, 0) }
        change { old, from, to ->
            val start = if (from == to) (from - count).coerceAtLeast(0) else from
            old.removeRange(start, to) to start
        }
    }

    private fun enter() {
        val editor = if (Build.VERSION.SDK_INT >= 33) inputMethod?.currentInputEditorInfo else null
        val action = (editor?.imeOptions ?: 0) and (EditorInfo.IME_MASK_ACTION or EditorInfo.IME_FLAG_NO_ENTER_ACTION)
        if (Build.VERSION.SDK_INT >= 33 && editor != null) {
            val connection = inputMethod?.currentInputConnection ?: return
            if (action != EditorInfo.IME_ACTION_NONE && action != EditorInfo.IME_ACTION_UNSPECIFIED && action and EditorInfo.IME_FLAG_NO_ENTER_ACTION == 0) connection.performEditorAction(action)
            else connection.commitText("\n", 1, null)
        } else if (Build.VERSION.SDK_INT >= 30) {
            field()?.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
        } else {
            type("\n")
        }
    }

    private fun caret(by: Int) {
        if (!press(if (by < 0) KeyEvent.KEYCODE_DPAD_LEFT else KeyEvent.KEYCODE_DPAD_RIGHT)) change { old, from, _ -> old to (from + by).coerceIn(0, old.length) }
    }

    /** A key as on a real keyboard. Before Android 13, there is no way to press one. */
    private fun press(code: Int, held: Int = 0): Boolean {
        val connection = (if (Build.VERSION.SDK_INT >= 33) inputMethod?.currentInputConnection else null) ?: return false
        if (Build.VERSION.SDK_INT >= 33) {
            val now = SystemClock.uptimeMillis()
            for (action in listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP)) connection.sendKeyEvent(KeyEvent(now, now, action, code, 0, held))
        }
        return true
    }

    private fun menu(action: Int) {
        if (Build.VERSION.SDK_INT >= 33) inputMethod?.currentInputConnection?.performContextMenuAction(action)
        else if (action == android.R.id.selectAll) field()?.let {
            it.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, Bundle().apply {
                putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, 0)
                putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, it.text?.length ?: 0)
            })
        }
    }

    /** What is selected goes straight to the clipboard of the PC, since Android shows its own to nobody in the background. */
    private fun copy(pc: PcLink, cut: Boolean) {
        if (Build.VERSION.SDK_INT < 33) return copyField(pc, cut)
        val connection = inputMethod?.currentInputConnection ?: return copyField(pc, cut)
        // a password stays where it is
        if (secret(inputMethod?.currentInputEditorInfo?.inputType ?: 0)) return
        // the app in front answers when it has time
        thread(name = "copy") {
            val around = runCatching { connection.getSurroundingText(0, 0, 0) }.getOrNull()
            val text = around?.run { text.substring(minOf(selectionStart, selectionEnd).coerceIn(0, text.length), maxOf(selectionStart, selectionEnd).coerceIn(0, text.length)) }
            main.post {
                if (text.isNullOrEmpty()) return@post copyField(pc, cut)
                pc.send("clipboard", JSONObject().put("text", text))
                connection.performContextMenuAction(if (cut) android.R.id.cut else android.R.id.copy)
            }
        }
    }

    private fun secret(inputType: Int): Boolean {
        val kind = inputType and InputType.TYPE_MASK_VARIATION
        return when (inputType and InputType.TYPE_MASK_CLASS) {
            InputType.TYPE_CLASS_TEXT -> kind in listOf(InputType.TYPE_TEXT_VARIATION_PASSWORD, InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD, InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD)
            InputType.TYPE_CLASS_NUMBER -> kind == InputType.TYPE_NUMBER_VARIATION_PASSWORD
            else -> false
        }
    }

    private fun copyField(pc: PcLink, cut: Boolean) {
        val field = field() ?: return
        if (field.isPassword) return
        val text = field.text ?: return
        val from = minOf(field.textSelectionStart, field.textSelectionEnd)
        val to = maxOf(field.textSelectionStart, field.textSelectionEnd)
        if (from !in 0..<to || to > text.length) return
        pc.send("clipboard", JSONObject().put("text", text.substring(from, to)))
        field.performAction(if (cut) AccessibilityNodeInfo.ACTION_CUT else AccessibilityNodeInfo.ACTION_COPY)
    }

    /** Before Android 13: replaces the whole text of the field. */
    private fun change(change: (String, Int, Int) -> Pair<String, Int>) {
        val field = field() ?: return
        val old = if (field.isShowingHintText) "" else field.text?.toString().orEmpty()
        val a = field.textSelectionStart.takeIf { it in 0..old.length } ?: old.length
        val b = field.textSelectionEnd.takeIf { it in 0..old.length } ?: old.length
        val (text, caret) = change(old, minOf(a, b), maxOf(a, b))
        if (text != old) field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text) })
        field.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, Bundle().apply {
            putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, caret)
            putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, caret)
        })
    }
}

/** The pointer of the PC, drawn over everything. */
@SuppressLint("ViewConstructor")
private class PointerView(context: Context) : View(context) {
    private val density = resources.displayMetrics.density
    private var px = 0f
    private var py = 0f
    private var down = false
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.BLACK
        style = Paint.Style.STROKE
        strokeWidth = 1.4f * density
        strokeJoin = Paint.Join.ROUND
    }
    private val arrow = Path().apply {
        val points = listOf(0f to 0f, 0f to 17f, 4.2f to 13.2f, 7f to 19.4f, 9.6f to 18.2f, 6.9f to 12.2f, 12.4f to 12.2f)
        points.forEachIndexed { i, (a, b) -> if (i == 0) moveTo(a * density, b * density) else lineTo(a * density, b * density) }
        close()
    }

    fun place(x: Float, y: Float) {
        px = x
        py = y
        invalidate()
    }

    fun pressed(on: Boolean) {
        down = on
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val at = IntArray(2).also(::getLocationOnScreen)
        canvas.translate(px - at[0], py - at[1])
        fill.color = if (down) 0xffe5484d.toInt() else Color.WHITE
        canvas.drawPath(arrow, fill)
        canvas.drawPath(arrow, edge)
    }
}
