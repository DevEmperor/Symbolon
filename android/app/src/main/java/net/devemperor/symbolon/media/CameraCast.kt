package net.devemperor.symbolon.media

import android.annotation.SuppressLint
import android.graphics.Rect
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.params.OutputConfiguration
import android.hardware.camera2.params.SessionConfiguration
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import android.util.Range
import android.view.Display
import android.view.OrientationEventListener
import android.view.Surface
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import net.devemperor.symbolon.Hub
import net.devemperor.symbolon.PcLink
import net.devemperor.symbolon.core.Framing
import net.devemperor.symbolon.net.SecureSocket
import org.json.JSONObject

/** How the camera is set. Phone and PC can both change it. */
data class CameraState(
    val front: Boolean = false,
    /** There is one on the other side as well. */
    val both: Boolean = false,
    val zoom: Float = 1f,
    val least: Float = 1f,
    val most: Float = 1f,
    val torch: Boolean = false,
    val hasTorch: Boolean = false,
    /** No black beside the picture of a phone that is held upright. */
    val fill: Boolean = true,
    val visible: Boolean = false,
)

/** The camera of this phone as one of the PC. */
class CameraCast(hub: Hub, pc: PcLink, stream: SecureSocket, request: JSONObject) : Cast(hub, pc, stream, request) {
    override val source = Source.CAMERA

    private val shown = MutableStateFlow(CameraState(front = request.optBoolean("front"), fill = request.optBoolean("fill", true)))
    val state: StateFlow<CameraState> get() = shown

    // everything below belongs to this thread
    private val thread = HandlerThread("camera").apply { start() }
    private val work = Handler(thread.looper)
    private val cameras = context.getSystemService(CameraManager::class.java)
    private var painter: CameraPainter? = null
    /** Where the camera puts its pictures. */
    private var eye: Surface? = null
    private var device: CameraDevice? = null
    private var session: CameraCaptureSession? = null
    private var about: CameraCharacteristics? = null
    private var framing = Framing(90, false)
    private var taken = 1920 to 1080
    private var encoder: VideoEncoder? = null
    private var target: CameraPainter.Target? = null
    private var preview: CameraPainter.Target? = null
    /** Where the page on this phone wants to see it, with its width and height. */
    private var mirror: Triple<Surface, Int, Int>? = null
    private var longest = request.optInt("size", 1280).coerceIn(640, 3840)
    private var fps = request.optInt("fps", 30).coerceIn(5, 60)
    private var most = request.optInt("rate", 4_000_000).coerceIn(500_000, 60_000_000)
    private var rate = sender.wish(most)
    private var extra = request.optInt("turn")
    private var held = 0
    private var paused = false
    private var released = false
    private var opening = false
    private var retries = 0
    private var lastSent = 0L

    private val position = object : OrientationEventListener(context) {
        override fun onOrientationChanged(degrees: Int) {
            // it lies flat on a table
            if (degrees == ORIENTATION_UNKNOWN) return
            work.post { held = Framing.held(held, degrees) }
        }
    }

    /** How many pictures the camera has given so far. */
    private var pictures = 0L

    /** A camera can also say nothing at all, for example when another app has only just let go of it. Then it is opened once more. */
    private val watch = object : Runnable {
        private var before = 0L

        override fun run() {
            if (released) return
            if (pictures != before) {
                before = pictures
                retries = 0
            } else {
                Log.w("Symbolon", "The camera gives no pictures")
                if (retries++ > 2) return end("failed")
                if (!opening) again()
            }
            work.postDelayed(this, PATIENCE)
        }
    }

    override fun goOn(before: Cast) {
        val last = (before as? CameraCast)?.shown?.value ?: return
        shown.value = shown.value.copy(front = last.front, fill = last.fill)
    }

    override fun begin(consent: Consent) = work.post {
        try {
            val turned = context.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)?.rotation ?: 0
            held = (360 - turned * 90) % 360
            position.enable()
            painter = CameraPainter().also { it.input.setOnFrameAvailableListener({ paint() }, work) }
            attach()
            build()
            open()
            work.postDelayed(watch, PATIENCE)
        } catch (e: Exception) {
            Log.w("Symbolon", "Camera failed", e)
            end("failed")
        }
    }.let { }

    // --- the camera -----------------------------------------------------------------------------------------

    private fun facing(id: String) = cameras.getCameraCharacteristics(id)[CameraCharacteristics.LENS_FACING]

    /** The first one of each side is the one that the camera app begins with. */
    private fun find(front: Boolean) = cameras.cameraIdList.firstOrNull { facing(it) == if (front) CameraCharacteristics.LENS_FACING_FRONT else CameraCharacteristics.LENS_FACING_BACK }

    @SuppressLint("MissingPermission")  // nobody gets here without
    private fun open() {
        if (released || opening) return
        val wanted = shown.value.front
        val id = find(wanted) ?: find(!wanted) ?: cameras.cameraIdList.firstOrNull() ?: return end("missing")
        val about = cameras.getCameraCharacteristics(id)
        this.about = about
        val front = about[CameraCharacteristics.LENS_FACING] == CameraCharacteristics.LENS_FACING_FRONT
        framing = Framing(about[CameraCharacteristics.SENSOR_ORIENTATION] ?: 90, front)
        taken = size(about)
        painter?.input?.setDefaultBufferSize(taken.first, taken.second)
        val zoom = if (Build.VERSION.SDK_INT >= 30) about[CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE] else Range(1f, about[CameraCharacteristics.SCALER_AVAILABLE_MAX_DIGITAL_ZOOM] ?: 1f)
        shown.value = shown.value.copy(
            front = front, both = find(true) != null && find(false) != null, hasTorch = about[CameraCharacteristics.FLASH_INFO_AVAILABLE] == true, torch = false,
            zoom = 1f, least = zoom?.lower ?: 1f, most = (zoom?.upper ?: 1f).coerceAtMost(10f),
        )
        opening = true
        cameras.openCamera(id, object : CameraDevice.StateCallback() {
            override fun onOpened(camera: CameraDevice) {
                opening = false
                if (released) return camera.close()
                device = camera
                // somebody has changed over while it was being opened
                if (shown.value.front != front && shown.value.both) return again()
                look(camera)
            }

            override fun onDisconnected(camera: CameraDevice) {
                opening = false
                camera.close()
                if (device == camera || device == null) end("busy")
            }

            override fun onError(camera: CameraDevice, error: Int) {
                opening = false
                camera.close()
                if (device != camera && device != null) return
                device = null
                if (error == ERROR_CAMERA_IN_USE || error == ERROR_MAX_CAMERAS_IN_USE) end("busy")
                else if (retries++ < 2) work.postDelayed({ tryOpen() }, 500)
                else end("failed")
            }
        }, work)
        tell()
    }

    private fun tryOpen() = try { open() } catch (e: Exception) {
        Log.w("Symbolon", "Camera failed", e)
        end(if (e is android.hardware.camera2.CameraAccessException && e.reason == android.hardware.camera2.CameraAccessException.CAMERA_IN_USE) "busy" else "failed")
    }

    private fun again() {
        shut()
        tryOpen()
    }

    private fun shut() {
        session = null
        device?.close()
        device = null
    }

    /** At least as large as what is sent, and more than that would only make the phone hot. */
    private fun size(about: CameraCharacteristics): Pair<Int, Int> {
        val sizes = about[CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP]!!.getOutputSizes(SurfaceTexture::class.java).map { it.width to it.height }
        val wide = sizes.filter { (w, h) -> abs(w * 9f / (h * 16f) - 1) < 0.02f }.ifEmpty { sizes }
        val enough = maxOf(longest, 1920)
        return wide.filter { it.first >= enough }.minByOrNull { it.first } ?: wide.maxBy { it.first * it.second }
    }

    private fun look(camera: CameraDevice) {
        val surface = Surface(painter!!.input)
        eye = surface
        camera.createCaptureSession(SessionConfiguration(SessionConfiguration.SESSION_REGULAR, listOf(OutputConfiguration(surface)), Executor(work::post), object : CameraCaptureSession.StateCallback() {
            override fun onConfigured(session: CameraCaptureSession) {
                if (device != camera) return
                this@CameraCast.session = session
                ask()
            }

            override fun onConfigureFailed(session: CameraCaptureSession) {
                if (device == camera) end("failed")
            }

            override fun onClosed(session: CameraCaptureSession) {
                surface.release()
                if (eye == surface) eye = null
            }
        }))
    }

    /** Tells the camera how it is to be. */
    private fun ask() {
        val session = session ?: return
        val eye = eye ?: return
        val about = about ?: return
        val state = shown.value
        val request = session.device.createCaptureRequest(CameraDevice.TEMPLATE_RECORD).apply {
            addTarget(eye)
            set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO)
            // it would come later, and somebody who talks to people wants to be seen at once
            set(CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE, CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE_OFF)
            set(CaptureRequest.FLASH_MODE, if (state.torch) CaptureRequest.FLASH_MODE_TORCH else CaptureRequest.FLASH_MODE_OFF)
            speed(about)?.let { set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, it) }
            if (Build.VERSION.SDK_INT >= 31) set(CaptureRequest.SCALER_ROTATE_AND_CROP, CaptureRequest.SCALER_ROTATE_AND_CROP_NONE)
            if (Build.VERSION.SDK_INT >= 30) set(CaptureRequest.CONTROL_ZOOM_RATIO, state.zoom)
            else about[CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE]?.let { all ->
                val x = (all.width() / state.zoom / 2).toInt()
                val y = (all.height() / state.zoom / 2).toInt()
                set(CaptureRequest.SCALER_CROP_REGION, Rect(all.width() / 2 - x, all.height() / 2 - y, all.width() / 2 + x, all.height() / 2 + y))
            }
        }
        runCatching { session.setRepeatingRequest(request.build(), null, work) }
    }

    private fun speed(about: CameraCharacteristics): Range<Int>? {
        val can = about[CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES] ?: return null
        return Framing.speed(can.map { it.lower..it.upper }, fps)?.let { Range(it.first, it.last) }
    }

    // --- the picture ----------------------------------------------------------------------------------------

    private fun build() {
        if (released) return
        val size = VideoEncoder.fit(3840, 2160, longest)
        val fresh = VideoEncoder(size, fps, rate, 5, sender::send) { work.post { retry() } }
        painter?.forget(target)
        encoder?.close()
        encoder = fresh
        target = painter?.target(fresh.surface, size.width, size.height)
        sender.format(JSONObject().put("width", size.width).put("height", size.height).put("sound", false))
        tell()
    }

    /** Android can take the encoder away for something it finds more important. */
    private fun retry() {
        if (released) return
        if (retries++ > 3) return end("failed")
        try { build() } catch (_: Exception) { end("failed") }
    }

    private val matrix = FloatArray(16)

    private fun paint() {
        val painter = painter ?: return
        if (released) return
        val input = painter.input
        runCatching { input.updateTexImage() }.onFailure { return }
        pictures++
        input.getTransformMatrix(matrix)
        val crop = Framing.crop(matrix)
        val turn = (framing.turn(held) + extra) % 360
        val place = { to: CameraPainter.Target -> framing.corners(taken.first, taken.second, turn, to.width, to.height, shown.value.fill, crop) }
        val time = input.timestamp
        val target = target
        // a camera that is faster than somebody wants, and pictures that come a little early still count
        if (!paused && target != null && time - lastSent >= 1_000_000_000L / fps - 4_000_000) {
            lastSent = time
            if (!painter.draw(target, place(target), time)) retry()
        }
        preview?.let { painter.draw(it, place(it), null) }
        if (!shown.value.visible) shown.value = shown.value.copy(visible = true)
    }

    /** What the PC sees, also on this phone. Returns once nothing draws on the old surface any more. */
    fun showOn(surface: Surface?, width: Int = 0, height: Int = 0) {
        val done = CountDownLatch(1)
        val sent = work.post {
            mirror = surface?.let { Triple(it, width, height) }
            attach()
            done.countDown()
        }
        if (sent) done.await(1, TimeUnit.SECONDS)
    }

    /** The page can be there before the camera is: then this happens once more when it begins. */
    private fun attach() {
        val painter = painter ?: return
        preview?.let(painter::forget)
        preview = mirror?.takeIf { !released && it.first.isValid }?.let { (surface, width, height) -> painter.target(surface, width, height) }
    }

    // --- what can be changed --------------------------------------------------------------------------------

    private fun tell() {
        val s = shown.value
        sender.state(JSONObject().put("front", s.front).put("both", s.both).put("zoom", s.zoom).put("least", s.least).put("most", s.most).put("torch", s.torch).put("hasTorch", s.hasTorch).put("fill", s.fill).put("turn", extra))
        // its light is one of the switches of the phone as well
        hub.controls.switched()
    }

    override fun wantKey() { work.post { if (!paused) encoder?.wantKey() } }

    override fun rate(bits: Int) = work.post {
        rate = bits
        encoder?.setRate(bits)
    }.let { }

    override fun change(what: JSONObject) = work.post {
        if (released) return@post
        val before = shown.value
        if (what.has("pause")) {
            paused = what.getBoolean("pause")
            if (!paused) encoder?.wantKey()
        }
        if (what.has("turn")) extra = (what.getInt("turn") % 360 + 360) / 90 * 90 % 360
        shown.value = before.copy(
            fill = what.optBoolean("fill", before.fill),
            torch = what.optBoolean("torch", before.torch) && before.hasTorch,
            zoom = what.optDouble("zoom", before.zoom.toDouble()).toFloat().let { if (it.isFinite()) it.coerceIn(before.least, before.most) else before.zoom },
            front = if (before.both) what.optBoolean("front", before.front) else before.front,
        )
        val after = shown.value
        val size = what.optInt("size", longest).coerceIn(640, 3840)
        val frames = what.optInt("fps", fps).coerceIn(5, 60)
        val bits = what.optInt("rate", most).coerceIn(500_000, 60_000_000)
        val other = size != longest || frames != fps || bits != most
        if (other) {
            longest = size
            fps = frames
            most = bits
            rate = sender.wish(bits)
            try { build() } catch (_: Exception) { return@post end("failed") }
        }
        // while it is still being opened, that looks at the newest wish by itself
        if (!opening) {
            if (after.front != before.front || about?.let(::size) != taken) again()
            else if (other || after.torch != before.torch || after.zoom != before.zoom) ask()
        }
        tell()
    }.let { }

    override fun release() {
        work.post {
            released = true
            position.disable()
            shut()
            painter?.forget(target)
            painter?.forget(preview)
            preview = null
            mirror = null
            encoder?.close()
            painter?.close()
            painter = null
        }
        // the camera still says that it is closed
        work.postDelayed({ thread.quitSafely() }, 2000)
    }

    private companion object {
        /** Milliseconds without a picture. The slowest cameras need about a second for the first one. */
        const val PATIENCE = 3500L
    }
}
