package net.devemperor.symbolon.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.Process
import android.os.SystemClock
import android.view.Choreographer
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.min
import net.devemperor.symbolon.R
import net.devemperor.symbolon.Settings
import net.devemperor.symbolon.core.AirPointer
import net.devemperor.symbolon.core.Button
import net.devemperor.symbolon.core.PointerSink
import net.devemperor.symbolon.core.Touchpad
import net.devemperor.symbolon.net.Link

/**
 * The touch surface with the two mouse buttons and the wheel below it, as one view: that way every finger is
 * seen at the same moment, one on a button and one on the surface, and nothing in between delays them.
 */
@SuppressLint("ViewConstructor")
class ControlPadView(context: Context, private val output: PointerSink) : View(context) {
    /** After every click: the caret of the PC may have moved, and Ctrl may have been held for it. */
    var onClicked: () -> Unit = {}
    var onTouched: () -> Unit = {}
    var enabledInput = true

    var settings = Settings()
        set(value) {
            field = value
            touchpad.tapToClick = value.tapToClick
            touchpad.pointerSpeed = value.pointerSpeed.toDouble()
            touchpad.scrollSpeed = value.scrollSpeed.toDouble()
            touchpad.naturalScroll = value.scrollNatural
            air.calm = value.airCalm.toDouble()
            airSpeed = value.airSpeed.toDouble()
            updateMode()
        }

    var airMode = false
        set(value) {
            if (field == value) return
            field = value
            updateMode()
            updateSensors()
            contentDescription = resources.getString(R.string.pad)
            invalidate()
        }

    /** Hints in the middle of the surface, until it has been used. */
    var hints: Pair<String, String>? = null
        set(value) {
            if (field == value) return
            field = value
            invalidate()
        }

    private val sensors = context.getSystemService(SensorManager::class.java)
    private val gyroscope: Sensor? = sensors.getDefaultSensor(Sensor.TYPE_GYROSCOPE)
    private val gravity: Sensor? = sensors.getDefaultSensor(Sensor.TYPE_GRAVITY) ?: sensors.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
    val hasGyroscope get() = gyroscope != null

    @Volatile private var airSpeed = 1.0
    private val airLock = Any()
    private val air = AirPointer { dx, dy, time -> output.move(dx * airSpeed, dy * airSpeed, time) }

    /** Clicks of the touch surface and of the buttons take the same way. */
    private val clicks = object : PointerSink by output {
        override fun button(button: Int, down: Boolean) {
            output.button(button, down)
            if (down) buzz(HapticFeedbackConstants.VIRTUAL_KEY) else post { onClicked() }
        }

        override fun action(action: Int) {
            output.action(action)
            buzz(HapticFeedbackConstants.LONG_PRESS)
        }
    }
    private val touchpad = Touchpad(clicks)

    // --- layout ---------------------------------------------------------------------------------------------

    private val dp = resources.displayMetrics.density
    // Some phones claim nonsense about their pixels per millimetre; then the density is the better guess.
    private val pixelsPerMmX = plausible(resources.displayMetrics.xdpi) / 25.4
    private val pixelsPerMmY = plausible(resources.displayMetrics.ydpi) / 25.4
    private val surface = RectF()
    private val left = RectF()
    private val wheel = RectF()
    private val right = RectF()

    private fun plausible(dpi: Float): Double {
        val density = resources.displayMetrics.densityDpi
        return if (dpi in density * 0.6f..density * 1.6f) dpi.toDouble() else density.toDouble()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        val gap = 8 * dp
        // with the on-screen keyboard open there is little room: the buttons shrink before the surface does
        val buttons = (h * 0.24f).coerceIn(52 * dp, 104 * dp)
        surface.set(0f, 0f, w.toFloat(), h - buttons - gap)
        val wheelWidth = (w * 0.17f).coerceIn(56 * dp, 96 * dp)
        val side = (w - wheelWidth - 2 * gap) / 2
        left.set(0f, h - buttons, side, h.toFloat())
        wheel.set(side + gap, h - buttons, side + gap + wheelWidth, h.toFloat())
        right.set(w - side, h - buttons, w.toFloat(), h.toFloat())
        touchpad.width = surface.width() / pixelsPerMmX
        touchpad.height = surface.height() / pixelsPerMmY
        // swiping in from the side must move the pointer, not leave the app
        systemGestureExclusionRects = listOf(Rect(0, 0, w, h))
    }

    // --- touch ----------------------------------------------------------------------------------------------

    private enum class Zone { SURFACE, LEFT, WHEEL, RIGHT }
    private val zones = HashMap<Int, Zone>()
    private var wheelY = 0f
    private var wheelStartY = 0f
    private var wheelStart = 0L
    private var wheelMoved = false
    private var wheelRest = 0f
    private val glow = HashMap<Int, FloatArray>()

    private val timer = Handler(android.os.Looper.getMainLooper())
    private val timerCall = Runnable {
        touchpad.timer(Link.now())
        scheduleTimer()
    }
    private val frame = Choreographer.FrameCallback {
        touchpad.glide(Link.now())
        framePending = false
        if (touchpad.gliding) scheduleFrame()
    }
    private var framePending = false

    private fun scheduleTimer() {
        timer.removeCallbacks(timerCall)
        val due = touchpad.deadline ?: return
        timer.postDelayed(timerCall, ((due - Link.now()) / 1000).coerceAtLeast(0) + 1)
    }

    private fun scheduleFrame() {
        if (framePending) return
        framePending = true
        Choreographer.getInstance().postFrameCallback(frame)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!enabledInput) return false
        val index = event.actionIndex
        val id = event.getPointerId(index)
        val time = event.eventTime * 1000
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                    // every measurement at once, not collected until the next picture
                    requestUnbufferedDispatch(event)
                    zones.clear()
                    glow.clear()
                    onTouched()
                }
                val x = event.getX(index)
                val y = event.getY(index)
                val zone = when {
                    x < 0 || y < 0 || x > width || y > height -> null
                    // when the pointer always follows the phone, the whole surface is one big left button
                    y <= surface.bottom + 4 * dp -> if (airMode && settings.airAlways) Zone.LEFT else Zone.SURFACE
                    x < wheel.left - 4 * dp -> Zone.LEFT
                    x > wheel.right + 4 * dp -> Zone.RIGHT
                    else -> Zone.WHEEL
                } ?: return true
                zones[id] = zone
                when (zone) {
                    Zone.SURFACE -> {
                        touchpad.down(id, x / pixelsPerMmX, y / pixelsPerMmY, time)
                        glow[id] = floatArrayOf(x, y)
                    }
                    Zone.LEFT -> press(Button.LEFT, true, time)
                    Zone.RIGHT -> press(Button.RIGHT, true, time)
                    Zone.WHEEL -> {
                        touchpad.stopGliding()
                        wheelY = y
                        wheelStartY = y
                        wheelStart = time
                        wheelMoved = false
                        wheelRest = 0f
                    }
                }
                invalidate()
            }
            MotionEvent.ACTION_MOVE -> {
                for (h in 0 until event.historySize) {
                    moved(event, { event.getHistoricalX(it, h) }, { event.getHistoricalY(it, h) },
                        { event.getHistoricalTouchMajor(it, h) }, event.getHistoricalEventTime(h) * 1000)
                }
                moved(event, event::getX, event::getY, event::getTouchMajor, time)
                invalidate()
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                when (zones.remove(id)) {
                    Zone.SURFACE -> touchpad.up(id, time)
                    Zone.LEFT -> press(Button.LEFT, false, time)
                    Zone.RIGHT -> press(Button.RIGHT, false, time)
                    Zone.WHEEL -> if (!wheelMoved && time - wheelStart < 300_000) {
                        press(Button.MIDDLE, true, time)
                        press(Button.MIDDLE, false, time)
                    }
                    null -> {}
                }
                glow.remove(id)
                invalidate()
            }
            MotionEvent.ACTION_CANCEL -> letGo(time)
        }
        scheduleTimer()
        if (touchpad.gliding) scheduleFrame()
        return true
    }

    private inline fun moved(event: MotionEvent, x: (Int) -> Float, y: (Int) -> Float, size: (Int) -> Float, time: Long) {
        var onSurface = false
        for (i in 0 until event.pointerCount) {
            val id = event.getPointerId(i)
            when (zones[id]) {
                Zone.SURFACE -> {
                    touchpad.place(id, x(i) / pixelsPerMmX, y(i) / pixelsPerMmY, size(i).toDouble())
                    glow[id]?.let { it[0] = x(i); it[1] = y(i) }
                    onSurface = true
                }
                Zone.WHEEL -> turnWheel(y(i), time)
                else -> {}
            }
        }
        if (onSurface) touchpad.moved(time)
    }

    private fun turnWheel(y: Float, time: Long) {
        if (!wheelMoved) {
            if (abs(y - wheelStartY) < 5 * dp) return
            wheelMoved = true
            wheelY = y
        }
        val mm = (y - wheelY) / pixelsPerMmY
        wheelY = y
        val direction = if (settings.scrollNatural) 1 else -1
        output.scroll(0.0, mm * 70 * settings.scrollSpeed * direction, time)
        wheelRest += (y - wheelStartY)
        wheelStartY = y
        if (abs(wheelRest) > 9 * dp) {
            wheelRest = 0f
            buzz(HapticFeedbackConstants.CLOCK_TICK)
        }
        invalidate()
    }

    // --- buttons --------------------------------------------------------------------------------------------

    private val pressed = BooleanArray(3)

    /** Also for the volume keys. */
    fun press(button: Int, down: Boolean, time: Long = Link.now()) {
        if (pressed[button] == down) return
        pressed[button] = down
        touchpad.stopGliding()
        if (airMode) synchronized(airLock) { if (down) air.pressed(time) else air.released(time) }
        clicks.button(button, down)
        invalidate()
    }

    private fun letGo(time: Long) {
        touchpad.cancel(time)
        for (button in pressed.indices) press(button, false, time)
        zones.clear()
        glow.clear()
        scheduleTimer()
        invalidate()
    }

    private fun buzz(kind: Int) {
        if (settings.haptics) post { performHapticFeedback(kind) }
    }

    // --- air mouse ------------------------------------------------------------------------------------------

    private var sensorThread: HandlerThread? = null

    private val sensorListener = object : SensorEventListener {
        // sensors count from the start of the phone including its sleep, touches without it
        private val clockDifference = SystemClock.elapsedRealtimeNanos() - System.nanoTime()

        override fun onSensorChanged(event: SensorEvent) {
            val x = event.values[0].toDouble()
            val y = event.values[1].toDouble()
            val z = event.values[2].toDouble()
            synchronized(airLock) {
                if (event.sensor.type == Sensor.TYPE_GYROSCOPE) air.gyroscope(x, y, z, (event.timestamp - clockDifference) / 1000)
                else air.gravity(x, y, z)
            }
        }

        override fun onAccuracyChanged(sensor: Sensor, accuracy: Int) = Unit
    }

    private fun updateMode() {
        touchpad.onHold = if (airMode && !settings.airAlways) {
            { holding, time ->
                synchronized(airLock) { if (holding) air.startAiming(time) else air.stopAiming(time) }
                if (holding) buzz(HapticFeedbackConstants.CLOCK_TICK)
                invalidate()
            }
        } else {
            null
        }
        synchronized(airLock) {
            if (airMode && settings.airAlways) air.startAiming(Link.now()) else air.stopAiming(Link.now())
        }
    }

    private fun updateSensors() {
        val wanted = airMode && isAttachedToWindow && windowVisibility == VISIBLE && gyroscope != null
        if (wanted == (sensorThread != null)) return
        if (wanted) {
            val thread = HandlerThread("sensors", Process.THREAD_PRIORITY_URGENT_DISPLAY).apply { start() }
            val handler = Handler(thread.looper)
            // 200 times a second, the most that is allowed without a further permission
            sensors.registerListener(sensorListener, gyroscope, 5_000, 0, handler)
            gravity?.let { sensors.registerListener(sensorListener, it, 20_000, 0, handler) }
            sensorThread = thread
        } else {
            sensors.unregisterListener(sensorListener)
            sensorThread?.quitSafely()
            sensorThread = null
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        updateSensors()
    }

    override fun onDetachedFromWindow() {
        letGo(Link.now())
        super.onDetachedFromWindow()
        updateSensors()
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        if (visibility != VISIBLE) letGo(Link.now())
        updateSensors()
    }

    // --- drawing --------------------------------------------------------------------------------------------

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        shader = RadialGradient(0f, 0f, 64 * dp, intArrayOf(0x3ce5484d, 0x14e5484d, 0), floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)
    }

    override fun onDraw(canvas: Canvas) {
        val radius = 22 * dp
        fill.color = Palette.SURFACE
        canvas.drawRoundRect(surface, radius, radius, fill)

        val aiming = airMode && !settings.airAlways && glow.isNotEmpty()
        if (airMode) drawAim(canvas, aiming)
        canvas.save()
        canvas.clipRect(surface)
        for (point in glow.values) {
            canvas.save()
            canvas.translate(point[0], point[1])
            canvas.drawCircle(0f, 0f, 64 * dp, glowPaint)
            canvas.restore()
        }
        canvas.restore()

        hints?.takeIf { glow.isEmpty() && surface.height() > 130 * dp }?.let { (first, second) ->
            val y = if (airMode) surface.centerY() + aimRadius() + 40 * dp else surface.centerY()
            label.color = Palette.TEXT
            label.textSize = 17 * dp * fontScale
            canvas.drawText(first, surface.centerX(), y, label)
            label.color = Palette.TEXT_DIM
            label.textSize = 14 * dp * fontScale
            canvas.drawText(second, surface.centerX(), y + 24 * dp * fontScale, label)
        }

        drawButton(canvas, left, pressed[Button.LEFT])
        drawButton(canvas, right, pressed[Button.RIGHT])
        drawWheel(canvas)
    }

    private val fontScale = resources.configuration.fontScale.coerceIn(0.85f, 1.3f)

    private fun drawButton(canvas: Canvas, area: RectF, down: Boolean) {
        val radius = min(22 * dp, area.height() / 2)
        fill.color = if (down) Palette.ACCENT_STRONG else Palette.RAISED
        canvas.drawRoundRect(area, radius, radius, fill)
    }

    private fun drawWheel(canvas: Canvas) {
        val radius = min(22 * dp, wheel.height() / 2)
        val active = zones.containsValue(Zone.WHEEL)
        fill.color = if (pressed[Button.MIDDLE]) Palette.ACCENT_STRONG else Palette.RAISED
        canvas.drawRoundRect(wheel, radius, radius, fill)
        // three notches that turn along with the finger
        line.strokeWidth = 2.5f * dp
        line.color = if (active) Palette.ACCENT else Palette.TEXT_FAINT
        val gap = 9 * dp
        val shift = if (active) ((wheelY % gap) + gap) % gap - gap / 2 else 0f
        for (i in -1..1) {
            val y = wheel.centerY() + i * gap + shift
            canvas.drawLine(wheel.centerX() - 8 * dp, y, wheel.centerX() + 8 * dp, y, line)
        }
    }

    private fun aimRadius() = min(46 * dp, surface.height() * 0.22f)

    private fun drawAim(canvas: Canvas, aiming: Boolean) {
        val x = surface.centerX()
        val y = surface.centerY()
        val r = aimRadius()
        line.strokeWidth = 2.5f * dp
        line.color = if (aiming || settings.airAlways) Palette.ACCENT else Palette.TEXT_FAINT
        canvas.drawCircle(x, y, r, line)
        for ((dx, dy) in listOf(1f to 0f, -1f to 0f, 0f to 1f, 0f to -1f)) {
            canvas.drawLine(x + dx * r * 0.72f, y + dy * r * 0.72f, x + dx * r * 1.28f, y + dy * r * 1.28f, line)
        }
        fill.color = line.color
        canvas.drawCircle(x, y, 3 * dp, fill)
    }

    init {
        contentDescription = resources.getString(R.string.pad)
        isHapticFeedbackEnabled = true
        if (Build.VERSION.SDK_INT >= 35) requestedFrameRate = REQUESTED_FRAME_RATE_CATEGORY_HIGH
    }
}
