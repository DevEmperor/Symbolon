package net.devemperor.symbolon.ui

import android.os.SystemClock
import android.text.format.DateUtils
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import net.devemperor.symbolon.AppModel
import net.devemperor.symbolon.Keys
import net.devemperor.symbolon.PcLink
import net.devemperor.symbolon.R

/** Slides and music. The most used key, "next", is the largest: it has to be found without looking. */
@Composable
fun RemotePanel(model: AppModel, link: PcLink?, enabled: Boolean) {
    val side = isLandscape()
    val media: @Composable () -> Unit = {
        // beside the slides, both headings are at the same height
        Row(Modifier.heightIn(min = if (side) 48.dp else 0.dp), verticalAlignment = Alignment.CenterVertically) { Heading(R.string.remote_media) }
        MediaPanel(model, link, enabled)
    }
    if (side) {
        Row(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Column(Modifier.weight(1.2f), verticalArrangement = Arrangement.spacedBy(8.dp)) { Slides(model, link, enabled) }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) { media() }
        }
    } else {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            media()
            Slides(model, link, enabled)
            Spacer(Modifier.height(4.dp))
        }
    }
}

/** How long the talk has been going on. Runs from "Start" to "End", a tap on it begins again. */
@Composable
private fun Clock(began: Long, restart: () -> Unit) {
    var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(began) {
        while (true) {
            now = SystemClock.elapsedRealtime()
            delay(500)
        }
    }
    TextButton(restart) {
        Text(DateUtils.formatElapsedTime((now - began).coerceAtLeast(0) / 1000), color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 15.sp,
            style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum"))
    }
}

/** As long as it is held, the movements of the phone move a red spot on the screen of the PC. */
@Composable
private fun LaserKey(model: AppModel, link: PcLink, enabled: Boolean, modifier: Modifier) {
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    var on by remember { mutableStateOf(false) }
    if (on) DisposableEffect(link) {
        val steering = GyroSteering(context, model.state.value.settings) { dx, dy -> model.hub.pcControl.laser(link, true, dx, dy) }
        model.hub.pcControl.laser(link, true)
        steering.start()
        onDispose {
            steering.stop()
            model.hub.pcControl.laser(link, false)
        }
    }
    val name = stringResource(R.string.remote_laser)
    Box(
        modifier.heightIn(min = 54.dp).clip(RoundedCornerShape(18.dp))
            .background(if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant)
            .semantics { contentDescription = name }
            .pointerInput(enabled) {
                if (enabled) awaitEachGesture {
                    awaitFirstDown()
                    haptics.performHapticFeedback(HapticFeedbackType.ContextClick)
                    on = true
                    waitForUpOrCancellation()
                    on = false
                }
            }.padding(8.dp),
        contentAlignment = Alignment.Center,
    ) { Label(R.string.remote_laser) }
}

@Composable
private fun Slides(model: AppModel, link: PcLink?, enabled: Boolean) {
    var began by rememberSaveable { mutableLongStateOf(0L) }
    // as high as the clock, so that nothing moves when it appears
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
        Heading(R.string.remote_slides)
        if (began != 0L) Clock(began) { began = SystemClock.elapsedRealtime() }
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        BigKey(Modifier.weight(1f), 148.dp, enabled, onClick = { model.press(Keys.PAGE_UP) }) { Label(R.string.remote_previous, 17) }
        BigKey(Modifier.weight(2f), 148.dp, enabled, MaterialTheme.colorScheme.primaryContainer, onClick = { model.press(Keys.PAGE_DOWN) }) {
            Label(R.string.remote_next, 24)
        }
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        BigKey(Modifier.weight(1f), 54.dp, enabled, onClick = { model.press(Keys.F1 + 4); began = SystemClock.elapsedRealtime() }) { Label(R.string.remote_start) }
        BigKey(Modifier.weight(1f), 54.dp, enabled, onClick = { model.press(Keys.PERIOD) }) { Label(R.string.remote_black) }
        BigKey(Modifier.weight(1f), 54.dp, enabled, onClick = { model.press(Keys.ESC); began = 0 }) { Label(R.string.remote_end) }
    }
    if (link == null) return
    if (GyroSteering.available(LocalContext.current)) LaserKey(model, link, enabled, Modifier.fillMaxWidth())
    val keys by model.hub.slides.pc.collectAsStateWithLifecycle()
    val settings by model.hub.settings.collectAsStateWithLifecycle()
    Box(Modifier.padding(horizontal = 8.dp)) {
        // without a connection in the background, it ends with the app
        Choice(R.string.slides_switch, if (settings.background) R.string.slides_switch_more else R.string.slides_switch_open, keys == link.id) { on -> if (on) model.hub.slides.begin(link) else model.hub.slides.end() }
    }
}

@Composable
private fun Heading(text: Int) = Text(stringResource(text), color = MaterialTheme.colorScheme.primary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
    modifier = Modifier.padding(start = 8.dp, top = 8.dp).semantics { heading() })

@Composable
private fun Label(text: Int, size: Int = 15) = Text(stringResource(text), fontSize = size.sp, textAlign = TextAlign.Center,
    fontWeight = if (size > 15) FontWeight.SemiBold else FontWeight.Normal)

@Composable
fun RowScope.IconKey(icon: ImageVector, name: Int, enabled: Boolean, onClick: () -> Unit) =
    BigKey(Modifier.weight(1f), 60.dp, enabled, onClick = onClick) { Icon(icon, stringResource(name), Modifier.size(28.dp)) }

@Composable
fun BigKey(
    modifier: Modifier, height: Dp, enabled: Boolean, colour: Color = MaterialTheme.colorScheme.surfaceVariant,
    onClick: () -> Unit, content: @Composable () -> Unit,
) {
    val haptics = LocalHapticFeedback.current
    Box(
        modifier.heightIn(min = height).alpha(if (enabled) 1f else 0.45f).clip(RoundedCornerShape(18.dp)).background(colour)
            .clickable(enabled, role = Role.Button) {
                haptics.performHapticFeedback(HapticFeedbackType.ContextClick)
                onClick()
            }.padding(8.dp),
        contentAlignment = Alignment.Center,
    ) { content() }
}
