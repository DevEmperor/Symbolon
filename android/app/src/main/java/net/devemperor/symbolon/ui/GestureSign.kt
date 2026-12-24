package net.devemperor.symbolon.ui

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** A movement of one, two or three fingers, or of the phone. */
enum class Sign { MOVE, TAP, DRAG, TAP_TWO, TWO, PINCH, TAP_THREE, SIDE, UP, PHONE, PHONE_HELD }

/** Shows the movement by doing it. */
@Composable
fun GestureSign(sign: Sign, modifier: Modifier = Modifier) {
    val finger = colours.accent
    val phone = colours.hue(Hue.BLUE)
    // without animations, the picture stands still in the middle of the movement
    val still = remember { mutableFloatStateOf(0.3f) }
    val time by if (LocalCalm.current) still else rememberInfiniteTransition(label = "gesture").animateFloat(0f, 1f, infiniteRepeatable(tween(2600, easing = LinearEasing)), label = "gesture")
    Canvas(modifier.background(colours.plate(Hue.BLUE), RoundedCornerShape(12.dp))) {
        val r = 5.5f * density
        val t = time
        // there and back again, resting for a moment at both ends
        val sway = ((1 - cos(2 * PI * t)) / 2).toFloat() * 2 - 1
        fun dot(x: Float, y: Float, alpha: Float = 1f) = drawCircle(finger, r, Offset(center.x + x * density, center.y + y * density), alpha)
        fun way(x1: Float, y1: Float, x2: Float, y2: Float) =
            drawLine(phone, Offset(center.x + x1 * density, center.y + y1 * density), Offset(center.x + x2 * density, center.y + y2 * density), 2 * density, StrokeCap.Round, alpha = 0.4f)
        fun tap(at: Float, x: Float) {
            // a ring that spreads from the finger
            val since = t - at
            if (since in 0f..0.28f) drawCircle(finger, r + since * 38 * density, Offset(center.x + x * density, center.y), 1 - since / 0.28f, Stroke(2 * density))
            dot(x, 0f, if (since in 0f..0.12f) 1f else 0.45f)
        }
        when (sign) {
            Sign.MOVE -> {
                way(-20f, 0f, 20f, 0f)
                dot(20 * sway, 0f)
            }
            Sign.TAP -> tap(0.2f, 0f)
            Sign.TAP_TWO -> for (x in listOf(-9f, 9f)) tap(0.2f, x)
            Sign.TAP_THREE -> for (x in listOf(-17f, 0f, 17f)) tap(0.2f, x)
            Sign.DRAG -> {
                way(-18f, 0f, 20f, 0f)
                if (t < 0.3f) tap(0.05f, -18f)
                else dot(-18 + 38 * ((t - 0.35f) / 0.5f).coerceIn(0f, 1f), 0f, if (t < 0.92f) 1f else 0.45f)
            }
            Sign.TWO -> for (x in listOf(-9f, 9f)) {
                way(x, -15f, x, 15f)
                dot(x, 14 * sway)
            }
            Sign.PINCH -> {
                way(-22f, 11f, 22f, -11f)
                val far = 13 + 8 * sway
                dot(-far, far / 2)
                dot(far, -far / 2)
            }
            Sign.SIDE -> for (y in listOf(-14f, 0f, 14f)) {
                way(-18f, y, 18f, y)
                dot(17 * sway, y)
            }
            Sign.UP -> for (x in listOf(-17f, 0f, 17f)) {
                way(x, -15f, x, 15f)
                dot(x, -14 * sway)
            }
            Sign.PHONE, Sign.PHONE_HELD -> rotate(26 * sin(2 * PI * t).toFloat(), Offset(center.x, size.height * 0.95f)) {
                drawRoundRect(phone, Offset(center.x - 9 * density, 8 * density), Size(18 * density, 34 * density), CornerRadius(4 * density), Stroke(2.2f * density))
                if (sign == Sign.PHONE_HELD) drawCircle(finger, 4.5f * density, Offset(center.x, 27 * density))
            }
        }
    }
}
