package net.devemperor.symbolon.ui

import android.content.res.Configuration
import android.os.SystemClock
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.rememberTooltipState
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.MutableFloatState
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.PopupPositionProvider
import androidx.lifecycle.compose.LifecycleResumeEffect
import kotlin.math.log2
import kotlin.math.pow
import kotlin.math.roundToInt
import net.devemperor.symbolon.Hub
import net.devemperor.symbolon.Permission
import net.devemperor.symbolon.R

/** The phone lies on its side. */
@Composable
fun isLandscape() = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE

/** One of the line icons that PC and phone share. */
@Composable
fun Ic(icon: Int, name: String? = null, modifier: Modifier = Modifier, size: Dp = 24.dp, tint: Color = colours.dim) =
    Icon(painterResource(icon), name, modifier.size(size), tint)

/** Can be pressed: gives way a little under the finger, whatever it looks like. */
@Composable
fun Modifier.press(shape: Shape, enabled: Boolean = true, role: Role = Role.Button, onLong: (() -> Unit)? = null, onClick: () -> Unit): Modifier {
    val touches = remember { MutableInteractionSource() }
    val down by touches.collectIsPressedAsState()
    val size by animateFloatAsState(if (down && !LocalCalm.current) 0.97f else 1f, spring(Spring.DampingRatioLowBouncy, Spring.StiffnessMedium), label = "press")
    return graphicsLayer {
        scaleX = size
        scaleY = size
    }.clip(shape).combinedClickable(touches, ripple(), enabled, role = role, onLongClick = onLong, onClick = onClick)
}

/** A round place for a sign that does something. Who does not know it holds the finger on it, and reads its name. */
@Composable
fun IconAction(icon: Int, name: String, modifier: Modifier = Modifier, tint: Color = colours.dim, enabled: Boolean = true, symbol: Dp = 24.dp, onClick: () -> Unit) =
    Box(modifier.size(48.dp)) {
        Named(name) {
            Box(Modifier.fillMaxSize().press(CircleShape, enabled, onClick = onClick), Alignment.Center) { Ic(icon, name, size = symbol, tint = if (enabled) tint else tint.copy(alpha = 0.4f)) }
        }
    }

/** Shows [name] next to what is in it while a finger is held on it. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Named(name: String, content: @Composable () -> Unit) = TooltipBox(
    with(LocalDensity.current) { NextTo(6.dp.roundToPx()) },
    {
        PlainTooltip(shape = RoundedCornerShape(12.dp), containerColor = colours.text, contentColor = colours.ground) {
            Text(name, Modifier.padding(horizontal = 6.dp, vertical = 4.dp), color = colours.ground, fontSize = 14.sp, fontWeight = FontWeight.Medium)
        }
    },
    rememberTooltipState(), content = content,
)

/** Below what is at the top of the screen, and above everything else, so that it never covers what it is about. */
private data class NextTo(val gap: Int) : PopupPositionProvider {
    override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize) = IntOffset(
        (anchorBounds.center.x - popupContentSize.width / 2).coerceIn(gap, maxOf(gap, windowSize.width - popupContentSize.width - gap)),
        if (anchorBounds.center.y < windowSize.height / 4) anchorBounds.bottom + gap else anchorBounds.top - popupContentSize.height - gap,
    )
}

/** A sign on a small ground of its own. */
@Composable
fun Plate(icon: Int, size: Dp = 40.dp, modifier: Modifier = Modifier, tint: Color = colours.accent) =
    Box(modifier.size(size).background(colours.plate, RoundedCornerShape(size * 0.3f)), Alignment.Center) { Ic(icon, null, size = size * 0.55f, tint = tint) }

// --- buttons ------------------------------------------------------------------------------------------------

private val ButtonShape = RoundedCornerShape(13.dp)

/** What a page is there for. There is one at most. */
@Composable
fun MainButton(text: String, modifier: Modifier = Modifier, icon: Int? = null, enabled: Boolean = true, onClick: () -> Unit) =
    TextOnGround(text, modifier, icon, enabled, colours.fill, Color.White, onClick)

@Composable
fun QuietButton(text: String, modifier: Modifier = Modifier, icon: Int? = null, enabled: Boolean = true, ground: Color = colours.tile, onClick: () -> Unit) =
    TextOnGround(text, modifier, icon, enabled, ground, colours.text, onClick)

/** Only the words, for what is seldom wanted. */
@Composable
fun WordButton(text: String, modifier: Modifier = Modifier, icon: Int? = null, enabled: Boolean = true, onClick: () -> Unit) =
    TextOnGround(text, modifier, icon, enabled, Color.Transparent, colours.accent, onClick)

@Composable
private fun TextOnGround(text: String, modifier: Modifier, icon: Int?, enabled: Boolean, ground: Color, colour: Color, onClick: () -> Unit) = Row(
    modifier.heightIn(min = 48.dp).alpha(if (enabled) 1f else 0.45f).press(ButtonShape, enabled, onClick = onClick).background(ground)
        .padding(start = if (icon != null) 14.dp else 18.dp, end = 18.dp, top = 8.dp, bottom = 8.dp),
    Arrangement.Center, Alignment.CenterVertically,
) {
    if (icon != null) {
        Ic(icon, null, size = 20.dp, tint = colour)
        Spacer(Modifier.width(9.dp))
    }
    Text(text, color = colour, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, lineHeight = 19.sp, textAlign = TextAlign.Center)
}

/** A few names, of which one is chosen. The mark moves to it, and all corners are round in the same way. */
@Composable
fun <T> Joined(options: List<Triple<T, String, Int?>>, chosen: T, modifier: Modifier = Modifier, ground: Color = colours.tile, onChoose: (T) -> Unit) {
    val at = options.indexOfFirst { it.first == chosen }
    val place by animateFloatAsState(at.coerceAtLeast(0).toFloat(), if (LocalCalm.current) snap() else spring(0.85f, Spring.StiffnessMediumLow), label = "chosen")
    val mark = colours.soft
    // when one name needs smaller letters, all of them get them
    val density = LocalDensity.current
    val letters = remember(options.map { it.second }, density) { mutableFloatStateOf(1f) }
    Row(modifier.background(ground, RoundedCornerShape(15.dp)).padding(3.dp).height(IntrinsicSize.Min).selectableGroup().drawBehind {
        val wide = size.width / options.size
        if (at >= 0) drawRoundRect(mark, Offset(wide * place, 0f), Size(wide, size.height), CornerRadius(12.dp.toPx()))
    }) {
        for ((value, name, icon) in options) {
            val on = value == chosen
            val colour by animateColorAsState(if (on) colours.accent else colours.dim, label = "chosen")
            val part = Modifier.weight(1f).fillMaxHeight().heightIn(min = 44.dp).clip(RoundedCornerShape(12.dp))
                .selectable(on, role = Role.RadioButton) { onChoose(value) }.padding(horizontal = 6.dp, vertical = 8.dp)
            val sign = @Composable { if (icon != null) Ic(icon, null, size = 20.dp, tint = colour) }
            val label = @Composable { Fitting(name, 14, weight = FontWeight.Medium, align = TextAlign.Center, colour = colour, share = letters) }
            // large letters need the whole width
            if (LocalDensity.current.fontScale > 1.15f) Column(part, Arrangement.spacedBy(4.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
                sign()
                label()
            } else Row(part, Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally), Alignment.CenterVertically) {
                sign()
                label()
            }
        }
    }
}

// --- pages --------------------------------------------------------------------------------------------------

/**
 * A page with a title and perhaps a [picture] that says what it is about. [below] stays at the bottom of the screen, or at
 * the side when the phone lies on its side. [buttons] stay at the bottom in any case, [action] beside the title.
 */
@Composable
fun Page(
    title: String, onBack: (() -> Unit)?, below: (@Composable (Modifier) -> Unit)? = null, buttons: (@Composable RowScope.() -> Unit)? = null,
    action: (@Composable () -> Unit)? = null, scroll: ScrollState = rememberScrollState(), picture: (@Composable (Modifier) -> Unit)? = null, content: @Composable ColumnScope.() -> Unit,
) {
    // lying on its side, the picture stands beside the switches and does not push them off the screen
    val side = isLandscape() && picture != null && below == null
    val list: @Composable (Modifier) -> Unit = { modifier ->
        Box(modifier, Alignment.TopCenter) {
            Column(Modifier.widthIn(max = 640.dp).fillMaxSize().verticalScroll(scroll).padding(horizontal = 16.dp)) {
                if (!side) picture?.invoke(Modifier.fillMaxWidth().padding(bottom = 16.dp).height(148.dp))
                content()
                Spacer(Modifier.height(24.dp))
            }
        }
    }
    Column(Modifier.fillMaxSize().safeDrawingPadding()) {
        TitleBar(title, onBack, action)
        if (below != null && isLandscape()) {
            Row(Modifier.fillMaxSize()) {
                list(Modifier.weight(1f))
                below(Modifier.weight(0.8f).padding(end = 14.dp, bottom = 10.dp))
            }
        } else if (side) {
            Row(Modifier.fillMaxSize()) {
                Column(Modifier.weight(0.7f).fillMaxHeight().padding(start = 16.dp)) {
                    picture.invoke(Modifier.fillMaxWidth().padding(bottom = 10.dp).weight(1f, false).height(190.dp))
                    if (buttons != null) Row(Modifier.fillMaxWidth().padding(bottom = 10.dp), Arrangement.spacedBy(8.dp, Alignment.End), Alignment.CenterVertically, buttons)
                }
                list(Modifier.weight(1f))
            }
        } else {
            list(Modifier.weight(1f).fillMaxWidth())
            below?.invoke(Modifier.fillMaxWidth().height(230.dp).padding(horizontal = 12.dp, vertical = 10.dp))
            if (buttons != null) Row(
                Modifier.widthIn(max = 640.dp).fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                Arrangement.spacedBy(8.dp, Alignment.End), Alignment.CenterVertically, buttons,
            )
        }
    }
}

@Composable
fun TitleBar(title: String, onBack: (() -> Unit)?, action: (@Composable () -> Unit)? = null) =
    Row(Modifier.heightIn(min = 60.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        if (onBack != null) IconAction(R.drawable.ic_back, stringResource(R.string.back), tint = colours.text, onClick = onBack)
        Text(title, fontSize = 24.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, lineHeight = 29.sp, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).padding(start = if (onBack != null) 4.dp else 14.dp, end = 12.dp).semantics { heading() })
        action?.invoke()
    }

/** What stands above a group. */
@Composable
fun Section(title: Int, modifier: Modifier = Modifier) = Text(stringResource(title), fontSize = 17.sp, fontWeight = FontWeight.SemiBold, lineHeight = 22.sp,
    modifier = modifier.padding(start = 4.dp, top = 22.dp, bottom = 9.dp).semantics { heading() })

@Composable
fun Hint(text: String, modifier: Modifier = Modifier, colour: Color = colours.dim, align: TextAlign? = null) =
    Text(text, modifier, color = colour, fontSize = 14.sp, lineHeight = 19.sp, textAlign = align)

/** A short name in a narrow field. If a word would be torn apart or left out, the letters become smaller instead. With [share], several names have the same size. */
@Composable
fun Fitting(text: String, size: Int, modifier: Modifier = Modifier, weight: FontWeight? = null, align: TextAlign? = null, lines: Int = 2, colour: Color = Color.Unspecified, share: MutableFloatState? = null) {
    val density = LocalDensity.current
    val own = remember(text, density) { mutableFloatStateOf(1f) }
    var part by share ?: own
    Text(text, modifier, colour, fontSize = (size * part).sp, lineHeight = (size * part * 1.27f).sp, fontWeight = weight, textAlign = align, maxLines = lines, overflow = TextOverflow.Ellipsis, onTextLayout = { shown ->
        val torn = (0 until shown.lineCount - 1).any { line ->
            val end = shown.getLineEnd(line)
            end in 1 until text.length && text[end - 1].isLetterOrDigit() && text[end].isLetterOrDigit()
        }
        // a file name may well end in dots after two lines
        val cut = (lines == 1 || share != null) && shown.hasVisualOverflow
        if ((torn || cut) && part > 0.66f) part *= 0.93f
    })
}

/** Rows that belong together: one card, with a fine line between them. */
@Composable
fun Group(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) =
    Column(modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)), Arrangement.spacedBy(1.dp), content = content)

/** The ground of one row in a [Group]. */
@Composable
fun Modifier.row() = fillMaxWidth().background(colours.card)

/** One line of a list. */
@Composable
fun Entry(
    title: String, detail: String? = null, icon: Int? = null, enabled: Boolean = true,
    onClick: (() -> Unit)? = null, trailing: (@Composable RowScope.() -> Unit)? = null,
) = Row(
    Modifier.row().then(if (onClick != null) Modifier.combinedClickable(enabled, role = Role.Button, onClick = onClick) else Modifier)
        .heightIn(min = 62.dp).alpha(if (enabled) 1f else 0.45f).padding(horizontal = 14.dp, vertical = 10.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    if (icon != null) {
        Plate(icon)
        Spacer(Modifier.width(14.dp))
    }
    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(title, fontSize = 16.sp, lineHeight = 21.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (!detail.isNullOrEmpty()) Hint(detail)
    }
    if (trailing != null) {
        Spacer(Modifier.width(10.dp))
        trailing()
    }
}

/** A question before something happens. [yes] is the name of what happens. */
@Composable
fun Question(title: String, text: String?, yes: String, close: () -> Unit, act: () -> Unit) = AlertDialog(
    onDismissRequest = close,
    title = { Text(title, fontSize = 20.sp, lineHeight = 26.sp, fontWeight = FontWeight.SemiBold) },
    text = text?.let { { Text(it, fontSize = 15.sp, lineHeight = 21.sp) } },
    shape = RoundedCornerShape(24.dp), containerColor = colours.top, titleContentColor = colours.text, textContentColor = colours.dim,
    confirmButton = {
        MainButton(yes) {
            close()
            act()
        }
    },
    dismissButton = { WordButton(stringResource(R.string.cancel), onClick = close) },
)

/** Asks for one line of text. */
@Composable
fun Ask(title: String, text: String?, value: String, hint: String, yes: String, close: () -> Unit, kind: KeyboardType = KeyboardType.Text, act: (String) -> Unit) {
    var written by rememberSaveable { mutableStateOf(value) }
    val focus = remember { FocusRequester() }
    val finish = {
        close()
        act(written.trim())
    }
    AlertDialog(
        onDismissRequest = close,
        title = { Text(title, fontSize = 20.sp, lineHeight = 26.sp, fontWeight = FontWeight.SemiBold) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(14.dp)) {
                if (text != null) Text(text, fontSize = 15.sp, lineHeight = 21.sp)
                Field(written, { written = it }, hint, Modifier.focusRequester(focus), ground = colours.tile,
                    keyboard = KeyboardOptions(keyboardType = kind, imeAction = ImeAction.Done), actions = KeyboardActions(onDone = { finish() }))
            }
        },
        shape = RoundedCornerShape(24.dp), containerColor = colours.top, titleContentColor = colours.text, textContentColor = colours.dim,
        confirmButton = { MainButton(yes, onClick = finish) },
        dismissButton = { WordButton(stringResource(R.string.cancel), onClick = close) },
    )
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
}

// --- switches and sliders -----------------------------------------------------------------------------------

/** Only the picture of a switch: the row around it is what one taps. */
@Composable
fun Toggle(on: Boolean, modifier: Modifier = Modifier) {
    val place by animateFloatAsState(if (on) 1f else 0f, if (LocalCalm.current) snap() else spring(0.7f, Spring.StiffnessMediumLow), label = "switch")
    val ground by animateColorAsState(if (on) colours.fill else colours.tile, label = "switch")
    val knob by animateColorAsState(if (on) Color.White else colours.edge, label = "switch")
    Canvas(modifier.size(50.dp, 30.dp)) {
        val r = size.height / 2
        drawLine(ground, Offset(r, r), Offset(size.width - r, r), size.height, StrokeCap.Round)
        val at = r + (size.width - 2 * r) * place
        drawCircle(knob, (8 + 3 * place.coerceIn(0f, 1f)) * density, Offset(if (layoutDirection == LayoutDirection.Rtl) size.width - at else at, r))
    }
}

@Composable
fun Choice(title: Int, more: Int?, value: Boolean, icon: Int? = null, onChange: (Boolean) -> Unit) {
    val haptics = LocalHapticFeedback.current
    Row(
        Modifier.row().toggleable(value, role = Role.Switch) {
            haptics.performHapticFeedback(if (it) HapticFeedbackType.ToggleOn else HapticFeedbackType.ToggleOff)
            onChange(it)
        }.heightIn(min = 62.dp).padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Plate(icon)
            Spacer(Modifier.width(14.dp))
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(stringResource(title), fontSize = 16.sp, lineHeight = 21.sp)
            if (more != null) Hint(stringResource(more))
        }
        Spacer(Modifier.width(14.dp))
        Toggle(value)
    }
}

/** One of several, of which exactly one is chosen. */
@Composable
fun Option(title: String, chosen: Boolean, icon: Int? = null, onChoose: () -> Unit) = Row(
    Modifier.row().selectable(chosen, role = Role.RadioButton, onClick = onChoose).heightIn(min = 54.dp).padding(horizontal = 14.dp, vertical = 8.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    if (icon != null) {
        Ic(icon, null, size = 21.dp, tint = if (chosen) colours.accent else colours.dim)
        Spacer(Modifier.width(14.dp))
    }
    Text(title, Modifier.weight(1f), fontSize = 16.sp, lineHeight = 21.sp, color = if (chosen) colours.accent else colours.text, fontWeight = if (chosen) FontWeight.SemiBold else FontWeight.Normal)
    if (chosen) Ic(R.drawable.ic_check, tint = colours.accent)
}

/** A line with a round handle. Without [enabled] only the line is left, as a progress bar. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ThinSlider(
    value: Float, onChange: (Float) -> Unit, modifier: Modifier = Modifier, range: ClosedFloatingPointRange<Float> = 0f..1f, enabled: Boolean = true,
    filled: Color = colours.accent, rest: Color = colours.text.copy(alpha = 0.16f), onFinished: (() -> Unit)? = null,
) = Slider(
    value, onChange, modifier, enabled, onFinished, valueRange = range,
    thumb = { Box(Modifier.size(22.dp).then(if (enabled) Modifier.background(filled, CircleShape) else Modifier)) },
    track = { state ->
        Canvas(Modifier.fillMaxWidth().height(6.dp)) {
            val done = (state.value - range.start) / (range.endInclusive - range.start)
            val end = if (layoutDirection == LayoutDirection.Rtl) size.width else 0f
            val handle = if (layoutDirection == LayoutDirection.Rtl) size.width * (1 - done) else size.width * done
            drawLine(rest, Offset(0f, center.y), Offset(size.width, center.y), size.height, StrokeCap.Round)
            if (done > 0) drawLine(filled, Offset(end, center.y), Offset(handle, center.y), size.height, StrokeCap.Round)
        }
    },
)

/** From a third to three times the normal speed; the middle of the slider is the normal one. */
@Composable
fun Speed(title: Int, value: Float, onChange: (Float) -> Unit) = Level(
    title, null, log2(value), -1.585f..1.585f,
    if (value == 1f) stringResource(R.string.normal) else stringResource(R.string.percent, (value * 100).roundToInt()),
) { onChange(2f.pow(if (it in -0.1f..0.1f) 0f else it)) }

@Composable
fun Level(title: Int, more: Int?, value: Float, range: ClosedFloatingPointRange<Float>, shown: String?, onChange: (Float) -> Unit) {
    val name = stringResource(title)
    Column(Modifier.row().padding(horizontal = 14.dp).padding(top = 12.dp, bottom = 2.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(name, Modifier.weight(1f), fontSize = 16.sp)
            if (shown != null) Text(shown, color = colours.dim, fontSize = 14.sp, style = tabular)
        }
        if (more != null) Hint(stringResource(more), Modifier.padding(top = 2.dp))
        ThinSlider(value, onChange, Modifier.semantics {
            contentDescription = name
            if (shown != null) stateDescription = shown
        }, range)
    }
}

/** How far something has come. */
@Composable
fun ProgressLine(part: Float, modifier: Modifier = Modifier, colour: Color = colours.accent, rest: Color = colours.text.copy(alpha = 0.14f)) =
    Canvas(modifier.fillMaxWidth().height(5.dp)) {
        val r = size.height / 2
        drawLine(rest, Offset(r, r), Offset(size.width - r, r), size.height, StrokeCap.Round)
        if (part > 0) drawLine(colour, Offset(r, r), Offset(r + (size.width - 2 * r) * part.coerceIn(0f, 1f), r), size.height, StrokeCap.Round)
    }

/** What to see where there is nothing yet: a sign, a sentence, and perhaps a way on. */
@Composable
fun Empty(icon: Int, title: String, text: String? = null, modifier: Modifier = Modifier, button: (@Composable () -> Unit)? = null) = Column(
    modifier.fillMaxWidth().padding(24.dp), Arrangement.Center, Alignment.CenterHorizontally,
) {
    Plate(icon, 76.dp)
    Spacer(Modifier.height(18.dp))
    Text(title, fontSize = 19.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center, lineHeight = 25.sp)
    if (text != null) Hint(text, Modifier.padding(top = 6.dp).widthIn(max = 420.dp), align = TextAlign.Center)
    if (button != null) {
        Spacer(Modifier.height(18.dp))
        button()
    }
}

/** A place to write something. */
@Composable
fun Field(
    value: String, onChange: (String) -> Unit, hint: String, modifier: Modifier = Modifier, icon: Int? = null, ground: Color = colours.card,
    keyboard: KeyboardOptions = KeyboardOptions.Default, actions: KeyboardActions = KeyboardActions.Default, single: Boolean = true,
) {
    // what is there already is written on at its end
    var kept by remember { mutableStateOf(TextFieldValue(value, TextRange(value.length))) }
    BasicTextField(
        if (kept.text == value) kept else kept.copy(value), { kept = it; if (it.text != value) onChange(it.text) }, modifier.fillMaxWidth().semantics { contentDescription = hint },
        textStyle = LocalTextStyle.current.copy(color = colours.text, fontSize = 16.sp, lineHeight = 22.sp),
        singleLine = single, keyboardOptions = keyboard, keyboardActions = actions, cursorBrush = SolidColor(colours.accent),
    ) { field ->
        Row(Modifier.background(ground, RoundedCornerShape(15.dp)).heightIn(min = 52.dp).padding(horizontal = 15.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            if (icon != null) {
                Ic(icon, null, size = 21.dp)
                Spacer(Modifier.width(11.dp))
            }
            Box(Modifier.weight(1f)) {
                if (value.isEmpty()) Text(hint, color = colours.dim, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                field()
            }
            if (value.isNotEmpty() && single) Box(Modifier.size(28.dp).press(CircleShape) { onChange("") }, Alignment.Center) { Ic(R.drawable.ic_close, stringResource(R.string.clear), size = 18.dp) }
        }
    }
}

/** Opens at the sign it belongs to. */
@Composable
fun Menu(open: Boolean, close: () -> Unit, content: @Composable ColumnScope.() -> Unit) =
    DropdownMenu(open, close, shape = RoundedCornerShape(16.dp), containerColor = colours.top, content = content)

@Composable
fun MenuItem(text: String, icon: Int, chosen: Boolean = false, onClick: () -> Unit) = DropdownMenuItem(
    { Text(text, fontSize = 16.sp, lineHeight = 21.sp, maxLines = 2, overflow = TextOverflow.Ellipsis) }, onClick,
    leadingIcon = { Ic(icon, null, size = 21.dp) }, trailingIcon = if (chosen) ({ Ic(R.drawable.ic_check, stringResource(R.string.chosen), size = 20.dp, tint = colours.accent) }) else null,
)

// --- permissions --------------------------------------------------------------------------------------------

/**
 * Lets Android ask for permissions. [answered] gets true if there was no question at all, because the user has refused
 * for good.
 */
@Composable
fun rememberQuestion(answered: (silent: Boolean) -> Unit): (List<String>) -> Unit {
    var asked by remember { mutableLongStateOf(0L) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { answers ->
        // nobody reads and answers a question that fast
        answered(answers.values.any { !it } && SystemClock.elapsedRealtime() - asked < 350)
    }
    return { permissions ->
        asked = SystemClock.elapsedRealtime()
        launcher.launch(permissions.toTypedArray())
    }
}

/** Opens the page of the system settings for a permission, and says before where to look if Android does not lead there directly. */
@Composable
fun rememberPages(opened: (Permission) -> Unit = {}): (Permission) -> Unit {
    val context = LocalContext.current
    var asked by rememberSaveable { mutableStateOf<Permission?>(null) }
    fun open(permission: Permission) = runCatching { context.startActivity(permission.page(context)) }.onSuccess { opened(permission) }.let { }
    asked?.let { permission ->
        Question(stringResource(permission.title), stringResource(R.string.permission_control_samsung), stringResource(R.string.permission_open), { asked = null }) { open(permission) }
    }
    return { if (it.hidden) asked = it else open(it) }
}

class PermissionState(val granted: Boolean, val ask: () -> Unit)

/** Whether Android allows all of [permissions], and the way to ask for what is missing. */
@Composable
fun rememberPermissions(vararg permissions: Permission): PermissionState {
    val context = LocalContext.current
    val hub = Hub.of(context)
    var granted by remember { mutableStateOf(permissions.all { it.granted(context) }) }
    fun check() {
        val now = permissions.all { it.granted(context) }
        if (now != granted) {
            granted = now
            hub.permissionsChanged()
        }
    }
    LifecycleResumeEffect(Unit) {
        check()
        onPauseOrDispose {}
    }
    val question = rememberQuestion { silent ->
        check()
        if (silent) runCatching { context.startActivity(Permission.appPage(context)) }
    }
    val open = rememberPages()
    return PermissionState(granted) {
        val missing = permissions.filterNot { it.granted(context) }
        val questions = missing.flatMap { it.asks }.distinct()
        if (questions.isNotEmpty()) question(questions)
        else missing.firstOrNull()?.let(open)
    }
}

/**
 * Something that needs the user's permission. It only counts as switched on when Android agrees; switching it on asks
 * for what is missing.
 */
@Composable
fun PermissionChoice(title: Int, more: Int?, value: Boolean, vararg permissions: Permission, icon: Int? = null, onChange: (Boolean) -> Unit) {
    val state = rememberPermissions(*permissions)
    Choice(title, more, value && state.granted, icon) { on ->
        onChange(on)
        if (on && !state.granted) state.ask()
    }
}
