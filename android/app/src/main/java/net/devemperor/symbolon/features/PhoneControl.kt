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
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.inputmethod.EditorInfo
import kotlin.math.abs
import kotlin.math.hypot
import net.devemperor.symbolon.Feature
import net.devemperor.symbolon.Hub
import net.devemperor.symbolon.PcLink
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

    // the gesture that is being drawn while the button is held
    private var path: Path? = null
    private var began = 0L
    private var way = 0f
    private var held = false
    private var steering: PcLink? = null  // the PC whose window shows a picture of this screen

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
        path = null
        held = false
        hidePointer()
    }

    fun input(pc: PcLink, message: Message) {
        val body = message.body
        val kind = message.text("kind")
        // with the app lock, nobody but the owner uses Symbolon itself. The PC can still leave it
        val hub = Hub.of(this)
        if (hub.settings.value.lock && hub.visible && kind != "begin" && kind != "end" && body.optString("key") !in listOf("home", "lock")) return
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
            "text" -> type(body.optString("text"))
            "erase" -> erase(body.optInt("count", 1).coerceIn(1, 10_000))
            "enter" -> enter()
            "key" -> when (body.optString("key")) {
                "back" -> performGlobalAction(GLOBAL_ACTION_BACK)
                "home" -> performGlobalAction(GLOBAL_ACTION_HOME)
                "recents" -> performGlobalAction(GLOBAL_ACTION_RECENTS)
                "notifications" -> performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS)
                "lock" -> performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN)
                "left" -> caret(-1)
                "right" -> caret(1)
            }
        }
    }

    // --- pointer --------------------------------------------------------------------------------------------

    @Suppress("DEPRECATION")
    private fun screen() = Point().also { windows.defaultDisplay.getRealSize(it) }

    private fun showPointer() {
        main.removeCallbacks(hide)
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
        val oldX = x
        val oldY = y
        x = newX.coerceIn(0f, size.x - 1f)
        y = newY.coerceIn(0f, size.y - 1f)
        pointer?.place(x, y)
        if (held) {
            way += hypot(x - oldX, y - oldY)
            path?.lineTo(x, y)
        }
    }

    private fun press() {
        showPointer()
        held = true
        way = 0f
        began = SystemClock.uptimeMillis()
        path = Path().apply { moveTo(x, y) }
        pointer?.pressed(true)
    }

    /** Android only takes whole gestures, so a click or a drag is handed over when the button is let go. */
    private fun release() {
        pointer?.pressed(false)
        val path = path ?: return
        this.path = null
        held = false
        val duration = SystemClock.uptimeMillis() - began
        if (way < 6 * density) {
            // the finger does not have to be moved for a tap; a long one opens menus
            val spot = Path().apply { moveTo(x, y) }
            gesture(spot, if (duration > 450) 700 else 60)
        } else {
            gesture(path, duration.coerceIn(60, 3000))
        }
    }

    private fun gesture(path: Path, duration: Long) {
        val stroke = GestureDescription.StrokeDescription(path, 0, duration)
        runCatching { dispatchGesture(GestureDescription.Builder().addStroke(stroke).build(), null, null) }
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
            if (abs(toX - fromX) + abs(toY - fromY) > 2) gesture(Path().apply { moveTo(fromX, fromY); lineTo(toX, toY) }, 110)
        }, 60)
    }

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
        if (Build.VERSION.SDK_INT >= 33) inputMethod?.currentInputConnection?.let { connection ->
            val code = if (by < 0) KeyEvent.KEYCODE_DPAD_LEFT else KeyEvent.KEYCODE_DPAD_RIGHT
            connection.sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
            connection.sendKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
            return
        }
        change { old, from, _ -> old to (from + by).coerceIn(0, old.length) }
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
