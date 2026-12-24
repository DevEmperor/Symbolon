package net.devemperor.symbolon.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.ImageFormat
import android.graphics.Matrix
import android.graphics.RectF
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.params.OutputConfiguration
import android.hardware.camera2.params.SessionConfiguration
import android.media.Image
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.util.Size
import android.view.Surface
import android.view.TextureView
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.ReaderException
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import java.util.concurrent.Executor

/** What the camera sees. [onCode] gets the text of each QR code in it, [onFailed] is called if there is no camera. */
@Composable
fun Scanner(modifier: Modifier = Modifier, onFailed: () -> Unit, onCode: (String) -> Unit) {
    val context = LocalContext.current
    val code by rememberUpdatedState(onCode)
    val failed by rememberUpdatedState(onFailed)
    val view = remember { TextureView(context) }
    val eye = remember { Eye(context, view, { code(it) }, { failed() }) }
    AndroidView({ view }, modifier) { eye.arrange() }
    // the camera belongs to somebody else as soon as this page is not in front any more
    LifecycleResumeEffect(eye) {
        eye.open()
        onPauseOrDispose { eye.close() }
    }
}

private class Eye(private val context: Context, private val view: TextureView, private val onCode: (String) -> Unit, private val onFailed: () -> Unit) {
    private val cameras = context.getSystemService(CameraManager::class.java)
    private val reader = QRCodeReader()
    private val hints = mapOf(DecodeHintType.TRY_HARDER to true, DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE))
    private var thread: HandlerThread? = null
    private var handler: Handler? = null
    private var device: CameraDevice? = null
    private var images: ImageReader? = null
    private var size = Size(1280, 720)
    @Volatile private var wanted = false
    private var opening = false
    private var light = ByteArray(0)

    init {
        view.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
            override fun onSurfaceTextureAvailable(texture: SurfaceTexture, width: Int, height: Int) = start()
            override fun onSurfaceTextureSizeChanged(texture: SurfaceTexture, width: Int, height: Int) = arrange()
            override fun onSurfaceTextureDestroyed(texture: SurfaceTexture) = true.also { stop() }
            override fun onSurfaceTextureUpdated(texture: SurfaceTexture) {}
        }
    }

    fun open() {
        wanted = true
        if (view.isAvailable) start()
    }

    fun close() {
        wanted = false
        stop()
    }

    private fun fail() {
        view.post { if (wanted) onFailed() }
    }

    @SuppressLint("MissingPermission")  // the page asks before it shows this
    private fun start() {
        if (!wanted || thread != null) return
        val work = HandlerThread("codes").apply { start() }
        val handler = Handler(work.looper)
        thread = work
        this.handler = handler
        try {
            val id = cameras.cameraIdList.minByOrNull { if (facing(it) == CameraCharacteristics.LENS_FACING_BACK) 0 else 1 } ?: return fail()
            val sizes = cameras.getCameraCharacteristics(id).get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)!!.getOutputSizes(ImageFormat.YUV_420_888)
            size = sizes.filter { it.width * it.height <= 1280 * 960 }.maxByOrNull { it.width * it.height } ?: sizes.minBy { it.width * it.height }
            arrange()
            opening = true
            cameras.openCamera(id, object : CameraDevice.StateCallback() {
                override fun onOpened(camera: CameraDevice) {
                    if (thread !== work) return gone(camera)
                    opening = false
                    device = camera
                    handler.post { try { look(camera, handler) } catch (_: Exception) { fail() } }
                }

                override fun onDisconnected(camera: CameraDevice) = gone(camera)

                override fun onError(camera: CameraDevice, error: Int) {
                    gone(camera)
                    fail()
                }

                /** The page may be closed again before the camera is even ready. */
                private fun gone(camera: CameraDevice) {
                    camera.close()
                    if (thread === work) opening = false else work.quitSafely()
                }
            }, Handler(Looper.getMainLooper()))
        } catch (_: Exception) {
            opening = false
            fail()
        }
    }

    private fun facing(id: String) = cameras.getCameraCharacteristics(id).get(CameraCharacteristics.LENS_FACING)

    private fun look(camera: CameraDevice, handler: Handler) {
        val texture = view.surfaceTexture ?: return
        texture.setDefaultBufferSize(size.width, size.height)
        val shown = Surface(texture)
        val images = ImageReader.newInstance(size.width, size.height, ImageFormat.YUV_420_888, 2).also { this.images = it }
        images.setOnImageAvailableListener({ it.acquireLatestImage()?.use(::read) }, handler)
        val outputs = listOf(shown, images.surface)
        camera.createCaptureSession(SessionConfiguration(SessionConfiguration.SESSION_REGULAR, outputs.map(::OutputConfiguration), Executor(handler::post), object : CameraCaptureSession.StateCallback() {
            override fun onConfigured(session: CameraCaptureSession) {
                val request = camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                    outputs.forEach(::addTarget)
                    set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
                }
                // the page may have been closed meanwhile
                runCatching { session.setRepeatingRequest(request.build(), null, handler) }
            }

            override fun onConfigureFailed(session: CameraCaptureSession) = fail()
        }))
    }

    /** Only the brightness matters, and QR codes can be read from any side. */
    private fun read(image: Image) {
        val plane = image.planes[0]
        val length = plane.rowStride * image.height
        if (light.size < length) light = ByteArray(length)
        plane.buffer.get(light, 0, minOf(plane.buffer.remaining(), length))
        val source = PlanarYUVLuminanceSource(light, plane.rowStride, image.height, 0, 0, image.width, image.height, false)
        // on a dark page the code may be bright on dark
        for (bright in listOf(source, source.invert())) {
            val text = try {
                reader.decode(BinaryBitmap(HybridBinarizer(bright)), hints).text
            } catch (_: ReaderException) {
                null
            } finally {
                reader.reset()
            }
            if (text != null) {
                view.post { if (wanted) onCode(text) }
                return
            }
        }
    }

    private fun stop() {
        val device = device
        // on its own thread, so that no picture is being read at that moment
        handler?.post {
            device?.close()
            images?.close()
            images = null
        }
        if (!opening) thread?.quitSafely()
        opening = false
        this.device = null
        thread = null
        handler = null
    }

    /** The picture comes upright for a phone held upright, and stretched to the view. This fills the view with it instead. */
    fun arrange() {
        val width = view.width.toFloat()
        val height = view.height.toFloat()
        if (width == 0f || height == 0f) return
        val turned = view.display?.rotation ?: 0
        val picture = RectF(0f, 0f, size.height.toFloat(), size.width.toFloat()).apply { offset(width / 2 - centerX(), height / 2 - centerY()) }
        val (across, along) = if (turned % 2 == 0) size.height to size.width else size.width to size.height
        val scale = maxOf(width / across, height / along)
        view.setTransform(Matrix().apply {
            setRectToRect(RectF(0f, 0f, width, height), picture, Matrix.ScaleToFit.FILL)
            postScale(scale, scale, width / 2, height / 2)
            postRotate(-90f * turned, width / 2, height / 2)
        })
    }
}
