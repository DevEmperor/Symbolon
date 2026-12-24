package net.devemperor.symbolon.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.constrainWidth
import androidx.compose.ui.unit.dp
import kotlin.math.min
import kotlin.math.roundToInt
import net.devemperor.symbolon.core.Seam

/** Traces the seam into a path, lying (from the left to the right) or [upright]. */
private class SeamPen(private val path: Path, private val upright: Boolean) : Seam.Pen {
    private var begun = false

    override fun line(x: Float, y: Float) {
        val a = if (upright) y else x
        val b = if (upright) x else y
        if (begun) path.lineTo(a, b) else path.moveTo(a, b)
        begun = true
    }

    override fun bend(cornerX: Float, cornerY: Float, x: Float, y: Float) =
        if (upright) path.quadraticTo(cornerY, cornerX, y, x) else path.quadraticTo(cornerX, cornerY, x, y)
}

/** One of the two halves: three smooth sides, and one along which it was broken off. */
class HalfShape(private val seam: Seam, private val beginning: Boolean, private val upright: Boolean, private val swing: Dp, private val corner: Dp) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline = with(density) {
        val swing = swing.toPx()
        // everything is drawn as if the seam were lying, `high` away from the opposite side
        val wide = if (upright) size.height else size.width
        val high = if (upright) size.width else size.height
        val r = min(corner.toPx(), min(wide, high) / 2)
        val path = Path()
        fun to(x: Float, y: Float) = if (upright) path.lineTo(y, x) else path.lineTo(x, y)
        fun round(cx: Float, cy: Float, x: Float, y: Float) = if (upright) path.quadraticTo(cy, cx, y, x) else path.quadraticTo(cx, cy, x, y)
        val pen = SeamPen(path, upright)
        if (beginning) {
            seam.trace(pen, wide, high - swing, swing, 2.dp.toPx(), true)
            to(0f, r)
            round(0f, 0f, r, 0f)
            to(wide - r, 0f)
            round(wide, 0f, wide, r)
        } else {
            seam.trace(pen, wide, swing, swing, 2.dp.toPx(), false)
            to(wide, high - r)
            round(wide, high, wide - r, high)
            to(r, high)
            round(0f, high, 0f, high - r)
        }
        path.close()
        Outline.Generic(path)
    }
}

/**
 * The two halves of the token: the PC first, this phone second. Closed while they are connected, open while they are not.
 * This is the one ornament of the app, and it always says something. [progress] runs along the seam.
 */
@Composable
fun Joint(
    seam: Seam, closed: Boolean, modifier: Modifier = Modifier, upright: Boolean = false, searching: Boolean = false, progress: Float? = null,
    swing: Dp = 9.dp, corner: Dp = 24.dp, gap: Dp = 14.dp, share: Float = 0.5f,
    firstColour: Color = if (closed) colours.pc else colours.tile, secondColour: Color = colours.phone,
    first: @Composable () -> Unit, second: @Composable () -> Unit,
) {
    val calm = LocalCalm.current
    val open by animateFloatAsState(if (closed) 0f else 1f, if (calm) snap() else spring(if (closed) 0.62f else 1f, if (closed) 320f else 180f), label = "joint")
    val breath = if (searching && !closed && !calm) rememberInfiniteTransition(label = "breath")
        .animateFloat(0f, 5f, infiniteRepeatable(tween(1300), RepeatMode.Reverse), label = "breath").value else 0f
    val along by animateFloatAsState(progress ?: 0f, tween(if (calm) 0 else 220, easing = LinearEasing), label = "progress")
    val one by animateColorAsState(firstColour, tween(if (calm) 0 else 260), label = "first")
    val ground = colours.ground
    val accent = colours.accent
    val place = floatArrayOf(0f)
    Layout(
        {
            Box(Modifier.background(one, HalfShape(seam, true, upright, swing, corner)).then(if (upright) Modifier.padding(end = swing * 2) else Modifier.padding(bottom = swing * 2)), propagateMinConstraints = true) { first() }
            Box(Modifier.background(secondColour, HalfShape(seam, false, upright, swing, corner)).then(if (upright) Modifier.padding(start = swing * 2) else Modifier.padding(top = swing * 2)), propagateMinConstraints = true) { second() }
        },
        modifier.drawWithContent {
            drawContent()
            if (open > 0.15f) return@drawWithContent
            val path = Path()
            seam.trace(SeamPen(path, upright), if (upright) size.height else size.width, place[0], swing.toPx(), 2.dp.toPx(), false)
            // a hairline stays where it was broken; what crosses it colours it
            drawPath(path, ground, style = Stroke(1.6.dp.toPx(), join = StrokeJoin.Round))
            if (progress != null) clipRect(right = if (upright) size.width else size.width * along, bottom = if (upright) size.height * along else size.height) {
                drawPath(path, accent, style = Stroke(3.dp.toPx(), join = StrokeJoin.Round, cap = StrokeCap.Round))
            }
        },
    ) { parts, limits ->
        val overlap = (swing * 2).roundToPx()
        val far = (open * gap.toPx() + breath.dp.toPx()).roundToInt()
        if (upright) {
            val width = limits.maxWidth
            val wide = (width * share).roundToInt() + overlap / 2 - far / 2
            val rest = width - wide + overlap - far
            // both as high as the higher one
            val high = maxOf(parts[0].maxIntrinsicHeight(wide), parts[1].maxIntrinsicHeight(rest)).coerceIn(limits.minHeight, limits.maxHeight)
            val a = parts[0].measure(limits.copy(minWidth = wide, maxWidth = wide, minHeight = high, maxHeight = high))
            val b = parts[1].measure(limits.copy(minWidth = rest, maxWidth = rest, minHeight = high, maxHeight = high))
            place[0] = wide - overlap / 2f
            layout(width, high) {
                a.place(0, 0)
                b.place(wide - overlap + far, 0)
            }
        } else {
            val full = limits.copy(minWidth = limits.maxWidth, minHeight = 0)
            val a = parts[0].measure(full)
            val b = parts[1].measure(full)
            place[0] = a.height - overlap / 2f
            layout(limits.constrainWidth(limits.maxWidth), limits.constrainHeight(a.height + b.height - overlap + far)) {
                a.place(0, 0)
                b.place(0, a.height - overlap + far)
            }
        }
    }
}
