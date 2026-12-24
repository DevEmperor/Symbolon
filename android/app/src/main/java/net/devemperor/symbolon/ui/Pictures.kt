package net.devemperor.symbolon.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.shape.RoundedCornerShape
import net.devemperor.symbolon.Permission
import net.devemperor.symbolon.R
import net.devemperor.symbolon.UiState
import net.devemperor.symbolon.core.Seam
import net.devemperor.symbolon.net.LinkState
import net.devemperor.symbolon.net.fromHex

/** What a page of the settings is known by, on its card and on the page itself. */
enum class Motif(val hue: Hue) {
    LOOK(Hue.VIOLET), TOUCHPAD(Hue.BLUE), AIR(Hue.BLUE), NOTICES(Hue.AMBER), SHARING(Hue.PETROL), RIGHTS(Hue.ROSE), CONNECTION(Hue.MOSS), LOCK(Hue.ROSE), WIDGETS(Hue.VIOLET), PERMISSIONS(Hue.AMBER)
}

/** Draws around the middle, in units of which a page has 148 from top to bottom. */
private class Sketch(private val scope: DrawScope, val u: Float) {
    private fun at(x: Float, y: Float) = Offset(scope.center.x + x * u, scope.center.y + y * u)

    fun box(x: Float, y: Float, w: Float, h: Float, r: Float, colour: Color, alpha: Float = 1f) =
        scope.drawRoundRect(colour, at(x - w / 2, y - h / 2), Size(w * u, h * u), CornerRadius(r * u), alpha = alpha)

    fun frame(x: Float, y: Float, w: Float, h: Float, r: Float, colour: Color, thick: Float = 3f) =
        scope.drawRoundRect(colour, at(x - w / 2, y - h / 2), Size(w * u, h * u), CornerRadius(r * u), Stroke(thick * u))

    fun line(x1: Float, y1: Float, x2: Float, y2: Float, colour: Color, thick: Float = 3f, alpha: Float = 1f) = scope.drawLine(colour, at(x1, y1), at(x2, y2), thick * u, StrokeCap.Round, alpha = alpha)

    fun dot(x: Float, y: Float, r: Float, colour: Color, alpha: Float = 1f) = scope.drawCircle(colour, r * u, at(x, y), alpha)

    fun ring(x: Float, y: Float, r: Float, colour: Color, thick: Float = 3f) = scope.drawCircle(colour, r * u, at(x, y), style = Stroke(thick * u))

    fun arc(x: Float, y: Float, r: Float, from: Float, sweep: Float, colour: Color, thick: Float = 3f, alpha: Float = 1f) =
        scope.drawArc(colour, from, sweep, false, at(x - r, y - r), Size(2 * r * u, 2 * r * u), alpha, Stroke(thick * u, cap = StrokeCap.Round))

    fun sign(sign: Painter, x: Float, y: Float, size: Float, colour: Color, alpha: Float = 1f) = with(scope) {
        val corner = at(x - size / 2, y - size / 2)
        translate(corner.x, corner.y) { with(sign) { draw(Size(size * u, size * u), alpha, ColorFilter.tint(colour)) } }
    }

    fun turned(degrees: Float, x: Float, y: Float, content: Sketch.() -> Unit) = scope.rotate(degrees, at(x, y)) { content() }

    fun switch(x: Float, y: Float, place: Float, on: Color, off: Color, knob: Color) {
        box(x, y, 40f, 24f, 12f, off)
        if (place > 0) box(x, y, 40f, 24f, 12f, on, place.coerceIn(0f, 1f))
        dot(x - 8 + 16 * place, y, 8f, knob)
    }
}

/** The pictures are drawn from what is really set: whoever changes something sees it here as well. */
@Composable
fun Picture(motif: Motif, state: UiState, modifier: Modifier = Modifier, corner: Dp = 20.dp) {
    val c = colours
    val context = LocalContext.current
    val s = state.settings
    val mark = c.hue(motif.hue)
    Box(modifier.clip(RoundedCornerShape(corner)).background(c.plate(motif.hue))) {
        @Composable
        fun sketch(draw: Sketch.() -> Unit) = Canvas(Modifier.fillMaxSize()) { Sketch(this, minOf(size.height / 148f, size.width / 230f)).draw() }

        @Composable
        fun flag(on: Boolean) = animateFloatAsState(if (on) 1f else 0f, label = "flag").value
        when (motif) {
            Motif.LOOK -> {
                val theme = remember(s.theme) { Theme.find(context, s.theme) }
                val (light, dark) = remember(theme) { systemAccent(context).let { theme.colours(false, it) to theme.colours(true, it) } }
                sketch {
                    fun phone(x: Float, y: Float, c: Colours) {
                        box(x, y, 62f, 112f, 11f, c.edge)
                        box(x, y, 59f, 109f, 10f, c.ground)
                        box(x, y - 27, 49f, 41f, 7f, c.pc)
                        box(x, y + 13, 49f, 34f, 7f, c.phone)
                        for (i in -1..1) box(x + 15.5f * i, y - 17, 12f, 12f, 4f, c.pcTile)
                        line(x - 19, y - 38, x + 4, y - 38, c.pcMark, 4f)
                        for (i in -1..1) box(x + 15.5f * i, y + 15, 12f, 15f, 4f, c.phoneTile)
                        box(x, y + 42, 49f, 14f, 6f, c.fill)
                    }
                    turned(-7f, -34f, 6f) { phone(-34f, 8f, light) }
                    turned(6f, 34f, 0f) { phone(34f, 2f, dark) }
                }
            }
            Motif.TOUCHPAD -> Canvas(Modifier.fillMaxSize()) { trace(mark, c.accent, 0.45f + 0.35f * s.pointerSpeed.coerceAtMost(1.6f)) }
            Motif.AIR -> sketch {
                val x = -34f
                val y = 74f
                for ((turn, alpha) in listOf(-34f to 0.25f, -10f to 0.45f, 16f to 1f)) turned(turn, x, y) {
                    box(x, y - 62, 38f, 74f, 8f, mark, alpha)
                    box(x, y - 64, 31f, 58f, 4f, c.plate(motif.hue), alpha)
                }
                // calmer means a smoother way of the pointer
                val shake = (1 - s.airCalm) * 5
                var before = Offset(34f, 26f)
                for (i in 1..14) {
                    val t = i / 14f
                    val next = Offset(34 + 52 * t, 26 - 66 * t + 16 * kotlin.math.sin(t * 3.1f) + (if (i % 2 == 0) shake else -shake) * (1 - t * 0.4f))
                    line(before.x, before.y, next.x, next.y, mark, 3f)
                    before = next
                }
                dot(before.x, before.y, 8f, c.accent)
                ring(before.x, before.y, 14f, c.accent, 2f)
            }
            Motif.NOTICES -> {
                val on = listOf(s.notifications to Permission.NOTIFICATIONS, s.messages to Permission.SMS, s.calls to Permission.CALLS).map { (on, needs) -> flag(on && needs.granted(context)) }
                val signs = listOf(painterResource(R.drawable.ic_bell), painterResource(R.drawable.ic_message), painterResource(R.drawable.ic_call))
                sketch {
                    for (i in 0..2) {
                        val y = -40f + 40 * i
                        val x = -14f + 14 * i
                        val hue = if (i == 0) Hue.AMBER else Hue.MOSS
                        val alpha = 0.35f + 0.65f * on[i]
                        box(x, y, 176f, 34f, 11f, c.card)
                        box(x - 69, y, 23f, 23f, 7f, c.plate(hue), alpha)
                        sign(signs[i], x - 69, y, 13f, c.hue(hue), alpha)
                        line(x - 48, y - 6, x - 48 + 52f - 9 * i, y - 6, c.text, 4.5f, alpha)
                        line(x - 48, y + 6, x + 40 + 12f * i, y + 6, c.dim, 4f, alpha * 0.7f)
                    }
                }
            }
            Motif.SHARING -> {
                val text = painterResource(R.drawable.ic_text)
                val link = painterResource(R.drawable.ic_link)
                val from = flag(s.clipboardFromPc)
                val links = flag(s.openLinks)
                sketch {
                    box(-62f, 0f, 78f, 92f, 14f, c.pc)
                    box(62f, 0f, 78f, 92f, 14f, c.phone)
                    line(-86f, -30f, -58f, -30f, c.pcMark, 5f)
                    line(86f, 32f, 60f, 32f, c.phoneMark, 5f)
                    // what is under way between the two
                    turned(-8f, 0f, -20f) {
                        box(0f, -20f, 40f, 40f, 11f, c.top, 0.4f + 0.6f * from)
                        sign(text, 0f, -20f, 22f, mark, 0.4f + 0.6f * from)
                    }
                    turned(7f, 0f, 27f) {
                        box(0f, 27f, 40f, 40f, 11f, c.top, 0.4f + 0.6f * links)
                        sign(link, 0f, 27f, 22f, mark, 0.4f + 0.6f * links)
                    }
                }
            }
            Motif.RIGHTS -> {
                val signs = listOf(R.drawable.ic_folder, R.drawable.ic_pointer, R.drawable.ic_sliders).map { painterResource(it) }
                val on = listOf(flag(s.browsing && Permission.FILES.granted(context)), flag(s.control && Permission.CONTROL.granted(context)), flag(s.switches))
                sketch {
                    box(-62f, 8f, 62f, 122f, 12f, c.phone)
                    line(-72f, -40f, -52f, -40f, c.phoneMark, 4f)
                    for (i in 0..2) {
                        box(-62f, -14f + 27 * i, 44f, 21f, 7f, c.phoneTile)
                        sign(signs[i], -62f, -14f + 27 * i, 13f, c.phoneMark, 0.4f + 0.6f * on[i])
                        line(-29f, -14f + 27 * i, 15f, -14f + 27 * i, mark, 2.5f, 0.25f + 0.75f * on[i])
                        switch(44f, -14f + 27 * i, on[i], c.fill, c.tile, if (on[i] > 0.5f) Color.White else c.edge)
                    }
                }
            }
            Motif.CONNECTION -> {
                val seam = remember(state.pc?.key) { state.pc?.let { Seam.of(it.key.fromHex()) } ?: Seam.plain }
                val near = flag(state.link == LinkState.CONNECTED)
                val monitor = painterResource(R.drawable.ic_monitor)
                val phone = painterResource(R.drawable.ic_phone)
                Canvas(Modifier.fillMaxSize()) {
                    val sketch = Sketch(this, minOf(size.height / 148f, size.width / 230f))
                    val half = Size(98 * sketch.u, 96 * sketch.u)
                    val swing = (7 * sketch.u / density).dp
                    val gap = (1 + 15 * (1 - near)) * sketch.u
                    val corner = (18 * sketch.u / density).dp
                    val one = (HalfShape(seam, true, true, swing, corner).createOutline(half, layoutDirection, this) as Outline.Generic).path
                    val two = (HalfShape(seam, false, true, swing, corner).createOutline(half, layoutDirection, this) as Outline.Generic).path
                    val over = swing.toPx()
                    translate(center.x - half.width + over - gap / 2, center.y - half.height / 2) { drawPath(one, c.pc) }
                    translate(center.x - over + gap / 2, center.y - half.height / 2) { drawPath(two, c.phone) }
                    sketch.sign(monitor, -52f, 0f, 34f, c.pcMark)
                    sketch.sign(phone, 52f, 0f, 34f, c.phoneMark)
                }
            }
            Motif.LOCK -> {
                val finger = painterResource(R.drawable.ic_fingerprint)
                val lock = painterResource(if (s.lock) R.drawable.ic_lock else R.drawable.ic_unlock)
                sketch {
                    ring(0f, 0f, 58f, mark, 2f)
                    sign(finger, 0f, 0f, 76f, mark)
                    dot(41f, 41f, 21f, if (s.lock) c.fill else c.tile)
                    sign(lock, 41f, 41f, 21f, if (s.lock) Color.White else c.dim)
                }
            }
            Motif.WIDGETS -> {
                val signs = listOf(R.drawable.ic_touchpad, R.drawable.ic_keyboard, R.drawable.ic_terminal, R.drawable.ic_lock).map { painterResource(it) }
                val play = painterResource(R.drawable.ic_play)
                sketch {
                    box(-38f, -32f, 104f, 48f, 12f, c.card)
                    box(-68f, -32f, 32f, 32f, 8f, c.plate(Hue.PETROL))
                    line(-43f, -39f, -7f, -39f, c.text, 4.5f)
                    line(-43f, -27f, -18f, -27f, c.dim, 4f)
                    box(58f, -32f, 66f, 48f, 12f, c.fill)
                    sign(play, 58f, -32f, 26f, Color.White)
                    box(0f, 30f, 182f, 52f, 12f, c.card)
                    val hues = listOf(Hue.BLUE, Hue.BLUE, Hue.ROSE, Hue.MOSS)
                    for (i in 0..3) {
                        box(-66f + 44 * i, 30f, 34f, 34f, 10f, c.plate(hues[i]))
                        sign(signs[i], -66f + 44 * i, 30f, 19f, c.hue(hues[i]))
                    }
                }
            }
            Motif.PERMISSIONS -> {
                val check = painterResource(R.drawable.ic_check)
                val granted = Permission.entries.map { it.granted(context) }
                sketch {
                    val columns = (granted.size + 2) / 3
                    for ((i, allowed) in granted.withIndex()) {
                        val x = (i % columns - (columns - 1) / 2f) * 42
                        val y = (i / columns - 1) * 40f
                        if (allowed) {
                            dot(x, y, 14f, mark)
                            sign(check, x, y, 17f, c.plate(motif.hue))
                        } else ring(x, y, 12.5f, c.edge, 3f)
                    }
                }
            }
        }
    }
}
