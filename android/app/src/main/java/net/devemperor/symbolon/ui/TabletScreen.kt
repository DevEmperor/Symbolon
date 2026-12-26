package net.devemperor.symbolon.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlin.math.min
import net.devemperor.symbolon.AppModel
import net.devemperor.symbolon.R
import net.devemperor.symbolon.UiState
import net.devemperor.symbolon.net.Link
import net.devemperor.symbolon.net.LinkState
import net.devemperor.symbolon.net.Wire

/** A drawing tablet in the shape of the PC's screen. A pen draws with pressure, without one a finger does. */
@Composable
fun TabletScreen(model: AppModel, state: UiState) = Box(Modifier.fillMaxSize().safeDrawingPadding()) {
    val infos by model.hub.pcStatus.info.collectAsStateWithLifecycle()
    val c = colours
    AndroidView(
        { context -> TabletView(context, model.link, c) },
        // beside the button if the phone lies on its side, below it if not
        if (isLandscape()) Modifier.fillMaxSize().padding(start = 10.dp, top = 8.dp, end = 58.dp, bottom = 8.dp)
        else Modifier.fillMaxSize().padding(start = 10.dp, top = 58.dp, end = 10.dp, bottom = 58.dp),
        update = {
            it.enabledInput = state.link == LinkState.CONNECTED
            it.shape = infos[state.pc?.id]?.shape ?: (16f / 9)
            it.contentDescription = it.resources.getString(R.string.tablet)
        },
    )
    if (state.link != LinkState.CONNECTED) Hint(stringResource(R.string.not_connected), Modifier.align(Alignment.Center))
    IconAction(R.drawable.ic_close, stringResource(R.string.tablet_close), Modifier.align(Alignment.TopEnd).padding(6.dp), onClick = model::back)
}

@SuppressLint("ViewConstructor")
private class TabletView(context: Context, private val link: Link, colours: Colours) : View(context) {
    var enabledInput = true
        set(value) {
            // nobody hears any more when this pen leaves, and the next one would not draw
            if (!value) drawing = -1
            field = value
        }
    private val dp = resources.displayMetrics.density
    private val hint = context.getString(R.string.tablet_hint)
    /** Once a pen has been seen, the hand that rests on the screen must not draw. */
    private var hasPen = false
    private var drawing = -1
    private var used = false
    private val area = RectF()
    private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.2f * dp
        color = colours.edge.toArgb()
    }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = colours.pc.toArgb() }
    private val words = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = colours.dim.toArgb()
        typeface = resources.getFont(R.font.commissioner)
        textSize = 15 * resources.displayMetrics.scaledDensity
        textAlign = Paint.Align.CENTER
    }

    /** Width by height. A circle has to stay a circle on the PC. */
    var shape = 16f / 9
        set(value) {
            if (field == value) return
            field = value
            fit(width, height)
        }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) = fit(w, h)

    private fun fit(w: Int, h: Int) {
        val wide = min(w - 2 * dp, (h - 2 * dp) * shape)
        val high = wide / shape
        area.set((w - wide) / 2, (h - high) / 2, (w + wide) / 2, (h + high) / 2)
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        canvas.drawRoundRect(area, 18 * dp, 18 * dp, fill)
        canvas.drawRoundRect(area, 18 * dp, 18 * dp, edge)
        if (!used) canvas.drawText(hint, area.centerX(), area.centerY(), words)
    }

    private fun isPen(tool: Int) = tool == MotionEvent.TOOL_TYPE_STYLUS || tool == MotionEvent.TOOL_TYPE_ERASER

    private fun send(event: MotionEvent, index: Int, down: Boolean) {
        val tool = event.getToolType(index)
        var state = Wire.PEN_NEAR
        if (down) state = state or Wire.PEN_DOWN
        if (event.buttonState and (MotionEvent.BUTTON_STYLUS_PRIMARY or MotionEvent.BUTTON_SECONDARY) != 0) state = state or Wire.PEN_BUTTON
        if (tool == MotionEvent.TOOL_TYPE_ERASER) state = state or Wire.PEN_ERASER
        fun point(x: Float, y: Float, pressure: Float) =
            // a finger has no real pressure
            link.pen((x - area.left) / area.width(), (y - area.top) / area.height(), if (!down) 0f else if (isPen(tool)) pressure else 0.5f, state)
        for (i in 0 until event.historySize) point(event.getHistoricalX(index, i), event.getHistoricalY(index, i), event.getHistoricalPressure(index, i))
        point(event.getX(index), event.getY(index), event.getPressure(index))
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!enabledInput) return true
        val index = event.actionIndex
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                val pen = isPen(event.getToolType(index))
                if (pen && !hasPen) {
                    // a hand that was there before the pen
                    if (drawing >= 0) link.pen(0f, 0f, 0f, 0)
                    drawing = -1
                    hasPen = true
                }
                if (drawing < 0 && (pen || !hasPen) && area.contains(event.getX(index), event.getY(index))) {
                    requestUnbufferedDispatch(event)
                    drawing = event.getPointerId(index)
                    if (!used) invalidate()
                    used = true
                    send(event, index, true)
                }
            }
            MotionEvent.ACTION_MOVE -> event.findPointerIndex(drawing).takeIf { it >= 0 }?.let { send(event, it, true) }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> if (event.getPointerId(index) == drawing) {
                send(event, index, false)
                if (!isPen(event.getToolType(index))) link.pen(0f, 0f, 0f, 0)
                drawing = -1
            }
            MotionEvent.ACTION_CANCEL -> {
                link.pen(0f, 0f, 0f, 0)
                drawing = -1
            }
        }
        return true
    }

    /** The pen above the screen: the pointer already shows where the line would begin. */
    override fun onHoverEvent(event: MotionEvent): Boolean {
        if (!enabledInput || !isPen(event.getToolType(0))) return false
        hasPen = true
        if (event.actionMasked == MotionEvent.ACTION_HOVER_EXIT) {
            if (drawing < 0) link.pen(0f, 0f, 0f, 0)
        } else {
            send(event, 0, false)
        }
        return true
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        link.pen(0f, 0f, 0f, 0)
    }
}
