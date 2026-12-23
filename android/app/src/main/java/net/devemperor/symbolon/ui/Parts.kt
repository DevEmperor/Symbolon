package net.devemperor.symbolon.ui

import android.content.res.Configuration
import android.os.SystemClock
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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

/**
 * A page with a title. [below] stays at the bottom of the screen, or at the side when the phone lies on its side.
 * [buttons] stay at the bottom in any case, [action] beside the title.
 */
@Composable
fun Page(
    title: String, onBack: (() -> Unit)?, below: (@Composable (Modifier) -> Unit)? = null, buttons: (@Composable RowScope.() -> Unit)? = null,
    action: (@Composable () -> Unit)? = null, scroll: ScrollState = rememberScrollState(), content: @Composable ColumnScope.() -> Unit,
) {
    val list: @Composable (Modifier) -> Unit = { modifier ->
        Box(modifier) {
            Column(Modifier.widthIn(max = 640.dp).fillMaxSize().verticalScroll(scroll).padding(horizontal = 22.dp)) {
                content()
                Spacer(Modifier.height(24.dp))
            }
        }
    }
    Column(Modifier.fillMaxSize().safeDrawingPadding()) {
        Row(Modifier.heightIn(min = 56.dp).padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            if (onBack != null) IconButton(onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, stringResource(R.string.back)) }
            Text(title, fontSize = 21.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, lineHeight = 26.sp,
                modifier = Modifier.weight(1f).padding(horizontal = if (onBack != null) 6.dp else 16.dp).semantics { heading() })
            action?.invoke()
        }
        if (below != null && isLandscape()) {
            Row(Modifier.fillMaxSize()) {
                list(Modifier.weight(1f))
                below(Modifier.weight(0.8f).padding(end = 14.dp, bottom = 10.dp))
            }
        } else {
            list(Modifier.weight(1f).fillMaxWidth())
            below?.invoke(Modifier.fillMaxWidth().height(230.dp).padding(horizontal = 12.dp, vertical = 10.dp))
            if (buttons != null) Row(
                Modifier.widthIn(max = 640.dp).fillMaxWidth().padding(horizontal = 22.dp, vertical = 10.dp),
                Arrangement.spacedBy(8.dp, Alignment.End), Alignment.CenterVertically, buttons,
            )
        }
    }
}

@Composable
fun Section(title: Int) = Text(stringResource(title), color = MaterialTheme.colorScheme.primary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
    modifier = Modifier.padding(top = 22.dp, bottom = 4.dp).semantics { heading() })

@Composable
fun Hint(text: String, modifier: Modifier = Modifier) =
    Text(text, modifier, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 14.sp, lineHeight = 19.sp)

/** One line of a list. */
@Composable
fun Entry(
    title: String, detail: String? = null, icon: ImageVector? = null, enabled: Boolean = true,
    onClick: (() -> Unit)? = null, trailing: (@Composable RowScope.() -> Unit)? = null,
) = Row(
    (if (onClick != null) Modifier.clickable(enabled, role = Role.Button, onClick = onClick) else Modifier)
        .fillMaxWidth().heightIn(min = 58.dp).alpha(if (enabled) 1f else 0.45f).padding(vertical = 9.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    if (icon != null) {
        Icon(icon, null, Modifier.size(24.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.size(18.dp))
    }
    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(title, fontSize = 16.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (!detail.isNullOrEmpty()) Hint(detail)
    }
    if (trailing != null) {
        Spacer(Modifier.size(12.dp))
        trailing()
    }
}

/** A question before something happens. [yes] is the name of what happens. */
@Composable
fun Question(title: String, text: String?, yes: String, close: () -> Unit, act: () -> Unit) = AlertDialog(
    onDismissRequest = close,
    title = { Text(title, fontSize = 20.sp) },
    text = text?.let { { Text(it) } },
    confirmButton = { TextButton(onClick = { close(); act() }) { Text(yes) } },
    dismissButton = { TextButton(close) { Text(stringResource(R.string.cancel)) } },
)

@Composable
fun Choice(title: Int, more: Int?, value: Boolean, onChange: (Boolean) -> Unit) = Row(
    Modifier.fillMaxWidth().toggleable(value, role = Role.Switch, onValueChange = onChange).heightIn(min = 58.dp).padding(vertical = 9.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(stringResource(title), fontSize = 16.sp)
        if (more != null) Hint(stringResource(more))
    }
    Spacer(Modifier.size(16.dp))
    Switch(value, null)
}

/** One of several, of which exactly one is chosen. */
@Composable
fun Option(title: String, chosen: Boolean, onChoose: () -> Unit) = Row(
    Modifier.fillMaxWidth().selectable(chosen, role = Role.RadioButton, onClick = onChoose).heightIn(min = 50.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    RadioButton(chosen, null)
    Spacer(Modifier.size(14.dp))
    Text(title, fontSize = 16.sp)
}

/** A thin line with a round handle. Without [enabled] only the line is left, as a progress bar. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ThinSlider(
    value: Float, onChange: (Float) -> Unit, modifier: Modifier = Modifier, range: ClosedFloatingPointRange<Float> = 0f..1f, enabled: Boolean = true,
    onFinished: (() -> Unit)? = null,
) {
    val filled = MaterialTheme.colorScheme.primary
    val rest = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.18f)
    Slider(
        value, onChange, modifier, enabled, onFinished, valueRange = range,
        thumb = { Box(Modifier.size(20.dp).then(if (enabled) Modifier.background(filled, CircleShape) else Modifier)) },
        track = { state ->
            Canvas(Modifier.fillMaxWidth().height(4.dp)) {
                val done = (state.value - range.start) / (range.endInclusive - range.start)
                val end = if (layoutDirection == LayoutDirection.Rtl) size.width else 0f
                val handle = if (layoutDirection == LayoutDirection.Rtl) size.width * (1 - done) else size.width * done
                drawLine(rest, Offset(0f, center.y), Offset(size.width, center.y), size.height, StrokeCap.Round)
                if (done > 0) drawLine(filled, Offset(end, center.y), Offset(handle, center.y), size.height, StrokeCap.Round)
            }
        },
    )
}

/** From a third to three times the normal speed; the middle of the slider is the normal one. */
@Composable
fun Speed(title: Int, value: Float, onChange: (Float) -> Unit) = Level(
    title, null, log2(value), -1.585f..1.585f,
    if (value == 1f) stringResource(R.string.normal) else stringResource(R.string.percent, (value * 100).roundToInt()),
) { onChange(2f.pow(if (it in -0.1f..0.1f) 0f else it)) }

@Composable
fun Level(title: Int, more: Int?, value: Float, range: ClosedFloatingPointRange<Float>, shown: String?, onChange: (Float) -> Unit) {
    val name = stringResource(title)
    Column(Modifier.padding(top = 10.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(name, Modifier.weight(1f), fontSize = 16.sp)
            if (shown != null) Text(shown, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 14.sp)
        }
        if (more != null) Hint(stringResource(more), Modifier.padding(top = 2.dp))
        ThinSlider(value, onChange, Modifier.semantics {
            contentDescription = name
            if (shown != null) stateDescription = shown
        }, range)
    }
}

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
    return PermissionState(granted) {
        val missing = permissions.filterNot { it.granted(context) }
        val questions = missing.flatMap { it.runtime }.distinct()
        if (questions.isNotEmpty()) question(questions)
        else missing.firstNotNullOfOrNull { it.page(context) }?.let { page -> runCatching { context.startActivity(page) } }
    }
}

/**
 * Something that needs the user's permission. It only counts as switched on when Android agrees; switching it on asks
 * for what is missing.
 */
@Composable
fun PermissionChoice(title: Int, more: Int?, value: Boolean, vararg permissions: Permission, onChange: (Boolean) -> Unit) {
    val state = rememberPermissions(*permissions)
    Choice(title, more, value && state.granted) { on ->
        onChange(on)
        if (on && !state.granted) state.ask()
    }
}
