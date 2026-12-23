package net.devemperor.symbolon.ui

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.HandlerThread
import android.os.Process
import android.os.SystemClock
import android.view.Display
import android.view.Surface
import net.devemperor.symbolon.Settings
import net.devemperor.symbolon.core.AirPointer
import net.devemperor.symbolon.net.Link

/** How the phone turns and where down is, as seen from the screen. The functions are called from a thread of its own. */
class MotionSensors(
    context: Context,
    private val onTurn: (x: Double, y: Double, z: Double, time: Long) -> Unit,
    private val onGravity: (x: Double, y: Double, z: Double) -> Unit,
) {
    private val sensors = context.getSystemService(SensorManager::class.java)
    private val gyroscope: Sensor? = sensors.getDefaultSensor(Sensor.TYPE_GYROSCOPE)
    private val gravity: Sensor? = sensors.getDefaultSensor(Sensor.TYPE_GRAVITY) ?: sensors.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
    private val display = context.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)
    private var thread: HandlerThread? = null
    @Volatile private var rotation = Surface.ROTATION_0

    val available get() = gyroscope != null
    val running get() = thread != null

    private val listener = object : SensorEventListener {
        // sensors count from the start of the phone including its sleep, touches without it
        private val clockDifference = SystemClock.elapsedRealtimeNanos() - System.nanoTime()

        override fun onSensorChanged(event: SensorEvent) {
            // the axes of the sensors stay with the phone, but right and left are those of the screen
            val along = event.values[0].toDouble()
            val across = event.values[1].toDouble()
            val x = when (rotation) { Surface.ROTATION_90 -> -across; Surface.ROTATION_180 -> -along; Surface.ROTATION_270 -> across; else -> along }
            val y = when (rotation) { Surface.ROTATION_90 -> along; Surface.ROTATION_180 -> -across; Surface.ROTATION_270 -> -along; else -> across }
            val z = event.values[2].toDouble()
            if (event.sensor.type == Sensor.TYPE_GYROSCOPE) onTurn(x, y, z, (event.timestamp - clockDifference) / 1000) else onGravity(x, y, z)
        }

        override fun onAccuracyChanged(sensor: Sensor, accuracy: Int) = Unit
    }

    /** The screen may have turned. */
    fun turned() {
        rotation = display?.rotation ?: Surface.ROTATION_0
    }

    fun start() {
        if (running || gyroscope == null) return
        turned()
        val fresh = HandlerThread("sensors", Process.THREAD_PRIORITY_URGENT_DISPLAY).apply { start() }
        val handler = Handler(fresh.looper)
        // 200 times a second, the most that is allowed without a further permission
        sensors.registerListener(listener, gyroscope, 5_000, 0, handler)
        gravity?.let { sensors.registerListener(listener, it, 20_000, 0, handler) }
        thread = fresh
    }

    fun stop() {
        sensors.unregisterListener(listener)
        thread?.quitSafely()
        thread = null
    }
}

/** Movements of the phone as steps on a screen that is 1920 wide, about 60 times a second. */
class GyroSteering(context: Context, settings: Settings, private val step: (dx: Float, dy: Float) -> Unit) {
    private val lock = Any()
    private var x = 0.0
    private var y = 0.0
    private var last = 0L
    private val pointer = AirPointer { dx, dy, time ->
        x += dx * settings.airSpeed
        y += dy * settings.airSpeed
        if (time - last >= 15_000) {
            last = time
            if (x != 0.0 || y != 0.0) step(x.toFloat(), y.toFloat())
            x = 0.0
            y = 0.0
        }
    }.apply { calm = settings.airCalm.toDouble() }
    private val sensors = MotionSensors(
        context,
        { x, y, z, time -> synchronized(lock) { pointer.gyroscope(x, y, z, time) } },
        { x, y, z -> synchronized(lock) { pointer.gravity(x, y, z) } },
    )

    fun start() {
        synchronized(lock) { pointer.startAiming(Link.now()) }
        sensors.start()
    }

    fun stop() = sensors.stop()

    companion object {
        fun available(context: Context) = context.getSystemService(SensorManager::class.java).getDefaultSensor(Sensor.TYPE_GYROSCOPE) != null
    }
}
