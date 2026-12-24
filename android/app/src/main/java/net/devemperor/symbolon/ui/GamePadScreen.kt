package net.devemperor.symbolon.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.hardware.input.InputManager
import android.os.Build
import android.os.CombinedVibration
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.view.HapticFeedbackConstants
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.graphics.ColorUtils
import kotlin.math.abs
import net.devemperor.symbolon.AppModel
import net.devemperor.symbolon.R
import net.devemperor.symbolon.UiState
import net.devemperor.symbolon.core.PadFingers
import net.devemperor.symbolon.core.PadLayout
import net.devemperor.symbolon.core.PadState
import net.devemperor.symbolon.net.Link
import net.devemperor.symbolon.net.LinkState

/** The phone as a game controller of the PC. A real one that is connected to the phone is passed on as well. */
@Composable
fun GamePadScreen(model: AppModel, state: UiState, onPad: (GamePadView?) -> Unit) = Box(Modifier.fillMaxSize().safeDrawingPadding()) {
    val c = colours
    val connected = state.link == LinkState.CONNECTED
    var real by remember { mutableStateOf<String?>(null) }
    var both by remember { mutableStateOf(false) }
    AndroidView(
        { context -> GamePadView(context, model.link, c) { real = it }.also { view -> onPad(view); model.onRumble = view::shake } },
        Modifier.fillMaxSize().padding(horizontal = 14.dp, vertical = 10.dp),
        update = {
            it.haptics = state.settings.haptics
            it.usable = connected && !state.paused
            it.drawn = real == null || both
            it.contentDescription = it.resources.getString(R.string.gamepad)
        },
    )
    DisposableEffect(Unit) {
        onDispose {
            model.onRumble = null
            onPad(null)
        }
    }
    Column(Modifier.align(Alignment.Center).padding(bottom = 20.dp).widthIn(max = 300.dp), Arrangement.spacedBy(8.dp), Alignment.CenterHorizontally) {
        val name = real
        if (!connected) Hint(stringResource(R.string.not_connected), align = TextAlign.Center)
        else if (state.paused) Hint(stringResource(R.string.status_paused), align = TextAlign.Center)
        else if (name != null && !both) {
            Ic(R.drawable.ic_game, size = 64.dp, tint = c.phoneMark)
            Text(name, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
            Hint(stringResource(R.string.gamepad_real), align = TextAlign.Center)
            WordButton(stringResource(R.string.gamepad_both)) { both = true }
        }
    }
    IconAction(R.drawable.ic_close, stringResource(R.string.gamepad_close), Modifier.align(Alignment.BottomCenter).padding(bottom = 2.dp), onClick = model::back)
}

@SuppressLint("ViewConstructor")
class GamePadView(context: Context, private val link: Link, private val colours: Colours, private val onReal: (String?) -> Unit) : View(context) {
    var haptics = true
    var usable = false
        set(value) {
            if (field == value) return
            field = value
            sent = null
            // it is plugged in before anything is pressed, since many games only look for controllers when they start
            if (value) tell() else letGo()
        }
    var drawn = true
        set(value) {
            if (field == value) return
            field = value
            letGo()
        }

    private val dp = resources.displayMetrics.density
    private var layout = PadLayout(1f, 1f, dp)
    private val fingers = PadFingers(layout)
    private var real = PadState()
    private var realDevice: InputDevice? = null
    private var sent: PadState? = null
    private val main = Handler(Looper.getMainLooper())
    private val inputs = context.getSystemService(InputManager::class.java)

    /** The PC takes the controller away if it hears nothing about it for a minute, and a scene in a game may be longer. */
    private val again = object : Runnable {
        override fun run() {
            if (usable) sent?.let(link::pad)
            main.postDelayed(this, 10_000)
        }
    }

    private val devices = object : InputManager.InputDeviceListener {
        override fun onInputDeviceAdded(id: Int) = look()
        override fun onInputDeviceChanged(id: Int) = look()
        override fun onInputDeviceRemoved(id: Int) = look()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        inputs.registerInputDeviceListener(devices, main)
        look()
        main.postDelayed(again, 10_000)
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        inputs.unregisterInputDeviceListener(devices)
        main.removeCallbacks(again)
        shake(0, 0, 0)
        usable = false
        link.unplugPad()
    }

    private fun letGo() {
        fingers.letGo()
        real = PadState()
        tell()
        invalidate()
    }

    private fun tell() {
        val now = fingers.state + real
        if (!usable || now == sent) return
        sent = now
        link.pad(now)
    }

    // --- fingers ----------------------------------------------------------------------------------------------

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        if (w == 0 || h == 0) return
        layout = PadLayout(w.toFloat(), h.toFloat(), dp)
        fingers.resize(layout)
        tell()
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!usable || !drawn) return true
        val before = fingers.pressed
        val index = event.actionIndex
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                requestUnbufferedDispatch(event)
                fingers.down(event.getPointerId(index), event.getX(index), event.getY(index), event.eventTime)
            }
            MotionEvent.ACTION_MOVE -> for (i in 0 until event.pointerCount) fingers.move(event.getPointerId(i), event.getX(i), event.getY(i))
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> fingers.up(event.getPointerId(index), event.getX(index), event.getY(index), event.eventTime)
            MotionEvent.ACTION_CANCEL -> fingers.letGo()
        }
        // felt when something new is pressed, not when it is let go
        if (haptics && fingers.pressed and before.inv() != 0) performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
        tell()
        invalidate()
        return true
    }

    // --- a real controller ------------------------------------------------------------------------------------

    /** Motion sensors and remote controls also claim to be joysticks; only what has the buttons counts. */
    private fun isController(device: InputDevice?) = device != null && !device.isVirtual && device.supportsSource(InputDevice.SOURCE_GAMEPAD) &&
        device.hasKeys(KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_BUTTON_B).all { it }

    private fun look() {
        val found = InputDevice.getDeviceIds().toList().mapNotNull(InputDevice::getDevice).firstOrNull(::isController)
        if (found?.id == realDevice?.id) return
        realDevice = found
        real = PadState()
        tell()
        onReal(found?.name)
    }

    fun key(event: KeyEvent): Boolean {
        if (!isController(event.device)) return false
        val button = when (event.keyCode) {
            KeyEvent.KEYCODE_BUTTON_A -> PadState.A
            KeyEvent.KEYCODE_BUTTON_B -> PadState.B
            KeyEvent.KEYCODE_BUTTON_X -> PadState.X
            KeyEvent.KEYCODE_BUTTON_Y -> PadState.Y
            KeyEvent.KEYCODE_BUTTON_L1 -> PadState.LEFT_SHOULDER
            KeyEvent.KEYCODE_BUTTON_R1 -> PadState.RIGHT_SHOULDER
            KeyEvent.KEYCODE_BUTTON_L2 -> PadState.LEFT_TRIGGER
            KeyEvent.KEYCODE_BUTTON_R2 -> PadState.RIGHT_TRIGGER
            KeyEvent.KEYCODE_BUTTON_SELECT -> PadState.BACK
            KeyEvent.KEYCODE_BUTTON_START -> PadState.START
            KeyEvent.KEYCODE_BUTTON_MODE -> PadState.GUIDE
            KeyEvent.KEYCODE_BUTTON_THUMBL -> PadState.LEFT_STICK
            KeyEvent.KEYCODE_BUTTON_THUMBR -> PadState.RIGHT_STICK
            KeyEvent.KEYCODE_DPAD_UP -> PadState.UP
            KeyEvent.KEYCODE_DPAD_DOWN -> PadState.DOWN
            KeyEvent.KEYCODE_DPAD_LEFT -> PadState.LEFT
            KeyEvent.KEYCODE_DPAD_RIGHT -> PadState.RIGHT
            else -> return false
        }
        val down = event.action == KeyEvent.ACTION_DOWN
        real = when (button) {
            // controllers with real triggers say it twice, and the axis knows it better
            PadState.LEFT_TRIGGER -> if (hasTriggers(event.device)) real else real.copy(leftTrigger = if (down) 1f else 0f)
            PadState.RIGHT_TRIGGER -> if (hasTriggers(event.device)) real else real.copy(rightTrigger = if (down) 1f else 0f)
            else -> real.copy(buttons = if (down) real.buttons or button else real.buttons and button.inv())
        }
        tell()
        return true
    }

    private fun hasTriggers(device: InputDevice) = TRIGGERS.any { device.getMotionRange(it) != null }

    fun motion(event: MotionEvent): Boolean {
        if (!event.isFromSource(InputDevice.SOURCE_JOYSTICK) || event.action != MotionEvent.ACTION_MOVE || !isController(event.device)) return false
        val device = event.device
        fun axis(number: Int): Float {
            val value = event.getAxisValue(number)
            val still = device.getMotionRange(number, event.source)?.flat ?: 0f
            return if (abs(value) <= still) 0f else value
        }
        val second = device.getMotionRange(MotionEvent.AXIS_Z) != null
        fun trigger(vararg axes: Int) = axes.maxOf { event.getAxisValue(it) }.coerceIn(0f, 1f)
        val hatX = event.getAxisValue(MotionEvent.AXIS_HAT_X)
        val hatY = event.getAxisValue(MotionEvent.AXIS_HAT_Y)
        var buttons = real.buttons
        if (device.getMotionRange(MotionEvent.AXIS_HAT_X) != null) {
            buttons = buttons and PadState.CROSS.inv()
            if (hatX < -0.5f) buttons = buttons or PadState.LEFT
            if (hatX > 0.5f) buttons = buttons or PadState.RIGHT
            if (hatY < -0.5f) buttons = buttons or PadState.UP
            if (hatY > 0.5f) buttons = buttons or PadState.DOWN
        }
        val triggers = hasTriggers(device)
        real = PadState(
            buttons, axis(MotionEvent.AXIS_X), axis(MotionEvent.AXIS_Y),
            axis(if (second) MotionEvent.AXIS_Z else MotionEvent.AXIS_RX), axis(if (second) MotionEvent.AXIS_RZ else MotionEvent.AXIS_RY),
            if (triggers) trigger(MotionEvent.AXIS_LTRIGGER, MotionEvent.AXIS_BRAKE) else real.leftTrigger,
            if (triggers) trigger(MotionEvent.AXIS_RTRIGGER, MotionEvent.AXIS_GAS) else real.rightTrigger,
        )
        tell()
        return true
    }

    // --- a game that wants to be felt ----------------------------------------------------------------------------

    /** The two motors from 0 to 65535. Can be called from any thread. */
    fun shake(strong: Int, weak: Int, milliseconds: Int) {
        val vibrators = buildList {
            val device = realDevice
            if (device != null && Build.VERSION.SDK_INT >= 31) {
                val manager = device.vibratorManager
                if (manager.vibratorIds.isNotEmpty()) return shake(strong, weak, milliseconds, { manager.vibrate(CombinedVibration.createParallel(it)) }, manager::cancel)
            }
            @Suppress("DEPRECATION")
            if (device != null && device.vibrator.hasVibrator()) add(device.vibrator)
            context.getSystemService(Vibrator::class.java)?.let(::add)
        }
        vibrators.firstOrNull()?.let { shake(strong, weak, milliseconds, it::vibrate, it::cancel) }
    }

    private fun shake(strong: Int, weak: Int, milliseconds: Int, vibrate: (VibrationEffect) -> Unit, cancel: () -> Unit) {
        // the small motor is felt less
        val strength = maxOf(strong, weak * 7 / 10) * 255 / 65535
        if (strength < 3 || milliseconds <= 0) cancel()
        else if (haptics) vibrate(VibrationEffect.createOneShot(milliseconds.coerceAtMost(5000).toLong(), strength.coerceIn(1, 255)))
    }

    // --- the picture --------------------------------------------------------------------------------------------

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    private val words = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = resources.getFont(R.font.commissioner)
        fontVariationSettings = "'wght' 650"
        textAlign = Paint.Align.CENTER
    }
    private val path = Path()
    private val ground = colours.phone.toArgb()
    private val raised = colours.phoneTile.toArgb()
    private val mark = colours.phoneMark.toArgb()
    private val lit = colours.fill.toArgb()
    private val hues = mapOf(PadState.A to Hue.MOSS, PadState.B to Hue.ROSE, PadState.X to Hue.BLUE, PadState.Y to Hue.AMBER).mapValues { colours.hue(it.value).toArgb() }

    override fun onDraw(canvas: Canvas) {
        if (!drawn) return
        val u = layout.unit
        val pressed = fingers.pressed
        val sticks = fingers.sticks
        for (left in listOf(true, false)) {
            val stick = sticks.find { it.left == left }
            val x = stick?.x ?: if (left) layout.leftStickX else layout.rightStickX
            val y = stick?.y ?: if (left) layout.leftStickY else layout.rightStickY
            fill.color = if (stick != null) ground else ColorUtils.setAlphaComponent(ground, 150)
            canvas.drawCircle(x, y, layout.stickRadius + 14 * u, fill)
            fill.color = if (stick?.clicked == true) lit else if (stick != null) mark else raised
            canvas.drawCircle(x + (stick?.dx ?: 0f) * layout.stickRadius * 0.62f, y + (stick?.dy ?: 0f) * layout.stickRadius * 0.62f, 34 * u, fill)
        }
        drawCross(canvas, pressed, u)
        for (key in layout.keys) {
            val down = pressed and key.button != 0
            val hue = hues[key.button]
            fill.color = if (down) hue ?: lit else ground
            if (key.round) canvas.drawCircle(key.x, key.y, key.halfWidth * if (down) 0.95f else 1f, fill)
            else canvas.drawRoundRect(key.x - key.halfWidth, key.y - key.halfHeight, key.x + key.halfWidth, key.y + key.halfHeight, 17 * u, 17 * u, fill)
            val ink = if (down) (if (hue != null && colours.dark) ground else WHITE) else hue ?: mark
            when (key.button) {
                PadState.BACK, PadState.START, PadState.GUIDE -> drawSign(canvas, key, ink, u)
                else -> {
                    words.color = ink
                    words.textSize = (if (hue != null) 25 else 16) * u
                    canvas.drawText(NAMES.getValue(key.button), key.x, key.y - (words.descent() + words.ascent()) / 2, words)
                }
            }
        }
    }

    private fun drawCross(canvas: Canvas, pressed: Int, u: Float) {
        val x = layout.crossX
        val y = layout.crossY
        val r = layout.crossRadius
        val arm = r * 0.36f
        fill.color = ground
        canvas.drawRoundRect(x - arm, y - r, x + arm, y + r, 13 * u, 13 * u, fill)
        canvas.drawRoundRect(x - r, y - arm, x + r, y + arm, 13 * u, 13 * u, fill)
        line.strokeWidth = 3.2f * u
        for ((button, dx, dy) in listOf(Triple(PadState.UP, 0, -1), Triple(PadState.RIGHT, 1, 0), Triple(PadState.DOWN, 0, 1), Triple(PadState.LEFT, -1, 0))) {
            val down = pressed and button != 0
            val cx = x + dx * r * 0.68f
            val cy = y + dy * r * 0.68f
            if (down) {
                fill.color = lit
                canvas.drawCircle(cx, cy, arm * 0.92f, fill)
            }
            line.color = if (down) WHITE else mark
            val s = 6.5f * u
            path.rewind()
            // a corner that points outwards
            path.moveTo(cx - dx * s * 0.5f - dy * s, cy - dy * s * 0.5f - dx * s)
            path.lineTo(cx + dx * s * 0.6f, cy + dy * s * 0.6f)
            path.lineTo(cx - dx * s * 0.5f + dy * s, cy - dy * s * 0.5f + dx * s)
            canvas.drawPath(path, line)
        }
    }

    private fun drawSign(canvas: Canvas, key: PadLayout.Key, ink: Int, u: Float) {
        line.color = ink
        line.strokeWidth = 2.4f * u
        val (x, y) = key.x to key.y
        path.rewind()
        when (key.button) {
            // two windows, one behind the other
            PadState.BACK -> {
                path.addRect(x - 7 * u, y - 3 * u, x + 3 * u, y + 7 * u, Path.Direction.CW)
                path.moveTo(x - 3 * u, y - 7 * u)
                path.lineTo(x + 7 * u, y - 7 * u)
                path.lineTo(x + 7 * u, y + 3 * u)
            }
            PadState.START -> for (row in -1..1) {
                path.moveTo(x - 7 * u, y + row * 5.5f * u)
                path.lineTo(x + 7 * u, y + row * 5.5f * u)
            }
            else -> {
                path.moveTo(x - 9 * u, y)
                path.lineTo(x, y - 8 * u)
                path.lineTo(x + 9 * u, y)
                path.moveTo(x - 6 * u, y)
                path.lineTo(x - 6 * u, y + 8 * u)
                path.lineTo(x + 6 * u, y + 8 * u)
                path.lineTo(x + 6 * u, y)
            }
        }
        canvas.drawPath(path, line)
    }

    private companion object {
        const val WHITE = android.graphics.Color.WHITE
        val TRIGGERS = listOf(MotionEvent.AXIS_LTRIGGER, MotionEvent.AXIS_RTRIGGER, MotionEvent.AXIS_BRAKE, MotionEvent.AXIS_GAS)
        val NAMES = mapOf(
            PadState.A to "A", PadState.B to "B", PadState.X to "X", PadState.Y to "Y", PadState.LEFT_SHOULDER to "LB", PadState.RIGHT_SHOULDER to "RB",
            PadState.LEFT_TRIGGER to "LT", PadState.RIGHT_TRIGGER to "RT",
        )
    }
}
