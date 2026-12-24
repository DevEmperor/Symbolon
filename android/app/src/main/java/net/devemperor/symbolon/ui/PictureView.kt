package net.devemperor.symbolon.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Matrix
import android.graphics.Rect
import android.graphics.SurfaceTexture
import android.os.SystemClock
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.Surface
import android.view.TextureView
import android.view.ViewConfiguration
import android.widget.FrameLayout
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import net.devemperor.symbolon.core.Lens
import net.devemperor.symbolon.core.ScreenSink
import net.devemperor.symbolon.core.ScreenTouch
import net.devemperor.symbolon.media.PcMonitor
import net.devemperor.symbolon.media.PcScreen

/** The picture of the PC and the fingers on it, see [ScreenTouch]. */
@SuppressLint("ViewConstructor")
class PictureView(context: Context, private val screen: PcScreen) : FrameLayout(context), TextureView.SurfaceTextureListener, ScreenSink by screen.pointer {
    private val dp = resources.displayMetrics.density.toDouble()
    private val lens = Lens()
    private val touch = ScreenTouch(lens, this).apply { patience = ViewConfiguration.getLongPressTimeout().toLong() }
    private val texture = TextureView(context)
    private val matrix = Matrix()
    private var surface: Surface? = null
    private var monitor: PcMonitor? = null

    var haptics = true
    var enabledInput = true
        set(value) {
            if (field && !value) touch.cancel()
            field = value
        }
    var asPointer by touch::asPointer
    /** After every click: the caret of the PC may have moved. */
    var onClicked: () -> Unit = {}

    init {
        texture.isOpaque = false
        texture.surfaceTextureListener = this
        addView(texture, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
    }

    fun shows(monitor: PcMonitor?) {
        if (monitor == null || monitor == this.monitor) return
        this.monitor = monitor
        lens.picture(monitor.width.toDouble(), monitor.height.toDouble())
        looked()
    }

    fun speeds(pointer: Float, scroll: Float) {
        touch.pointerSpeed = pointer.toDouble()
        touch.scrollSpeed = scroll.toDouble()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        lens.view(w / dp, h / dp)
        // above the keyboard there is little room, and it goes to where something has just been clicked
        if (h < oldh) lens.follow(touch.x, touch.y)
        systemGestureExclusionRects = listOf(Rect(0, 0, w, h))
        looked()
    }

    override fun looked() {
        val monitor = monitor ?: return
        if (!lens.ready) return
        matrix.setScale((lens.wide / lens.width).toFloat(), (lens.high / lens.height).toFloat())
        matrix.postTranslate((lens.left * dp).toFloat(), (lens.top * dp).toFloat())
        texture.setTransform(matrix)
        texture.invalidate()
        screen.need(min(max(lens.wide, lens.high) * dp, max(monitor.width, monitor.height).toDouble()).roundToInt())
    }

    override fun held() {
        if (haptics) performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
    }

    override fun button(button: Int, down: Boolean) {
        screen.pointer.button(button, down)
        if (down && haptics) performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
        if (!down) onClicked()
    }

    // --- fingers --------------------------------------------------------------------------------------------

    private val timer = Runnable {
        touch.timer(SystemClock.uptimeMillis())
    }

    private val glide = object : Runnable {
        override fun run() {
            touch.glide(SystemClock.uptimeMillis())
            if (touch.gliding) postOnAnimation(this)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!enabledInput || !lens.ready) return true
        val index = event.actionIndex
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> touch.down(event.getPointerId(index), event.getX(index) / dp, event.getY(index) / dp, event.eventTime)
            MotionEvent.ACTION_MOVE -> for (i in 0 until event.pointerCount) touch.move(event.getPointerId(i), event.getX(i) / dp, event.getY(i) / dp, event.eventTime)
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> touch.up(event.getPointerId(index), event.eventTime)
            MotionEvent.ACTION_CANCEL -> touch.cancel()
        }
        removeCallbacks(timer)
        touch.deadline?.let { postDelayed(timer, (it - SystemClock.uptimeMillis()).coerceAtLeast(0)) }
        removeCallbacks(glide)
        if (touch.gliding) postOnAnimation(glide)
        return true
    }

    // --- the place where the decoder draws ------------------------------------------------------------------

    override fun onSurfaceTextureAvailable(texture: SurfaceTexture, width: Int, height: Int) {
        surface = Surface(texture).also(screen::drawOn)
        looked()
    }

    override fun onSurfaceTextureSizeChanged(texture: SurfaceTexture, width: Int, height: Int) = looked()

    override fun onSurfaceTextureDestroyed(texture: SurfaceTexture): Boolean {
        screen.drawOn(null)
        surface?.release()
        surface = null
        return true
    }

    override fun onSurfaceTextureUpdated(texture: SurfaceTexture) {}

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        removeCallbacks(timer)
        removeCallbacks(glide)
        touch.cancel()
    }
}
