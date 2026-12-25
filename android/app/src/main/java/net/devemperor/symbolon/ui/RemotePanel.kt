package net.devemperor.symbolon.ui

import android.os.SystemClock
import android.text.format.DateUtils
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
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
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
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
    if (isLandscape()) Row(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), Arrangement.spacedBy(16.dp)) {
        Column(Modifier.weight(1.15f), Arrangement.spacedBy(8.dp)) { Slides(model, link, enabled) }
        Column(Modifier.weight(1f).padding(top = 4.dp), Arrangement.spacedBy(8.dp)) { MediaPanel(model, link, enabled) }
    } else Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
        MediaPanel(model, link, enabled)
        Slides(model, link, enabled)
        Spacer(Modifier.height(4.dp))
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
    val name = stringResource(R.string.remote_clock)
    Row(Modifier.heightIn(min = 44.dp).press(RoundedCornerShape(12.dp), onClick = restart).padding(horizontal = 10.dp).semantics { contentDescription = name }, verticalAlignment = Alignment.CenterVertically) {
        Ic(R.drawable.ic_clock, null, size = 19.dp)
        Text(DateUtils.formatElapsedTime((now - began).coerceAtLeast(0) / 1000), Modifier.padding(start = 8.dp), fontSize = 17.sp, fontWeight = FontWeight.Medium, style = tabular)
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
    Row(
        modifier.heightIn(min = 58.dp).alpha(if (enabled) 1f else 0.45f).clip(RoundedCornerShape(18.dp)).background(if (on) colours.fill else colours.card)
            .semantics { contentDescription = name }
            .pointerInput(enabled) {
                if (enabled) awaitEachGesture {
                    awaitFirstDown()
                    haptics.performHapticFeedback(HapticFeedbackType.ContextClick)
                    on = true
                    waitForUpOrCancellation()
                    on = false
                }
            }.padding(horizontal = 14.dp, vertical = 8.dp),
        Arrangement.Center, Alignment.CenterVertically,
    ) {
        Ic(R.drawable.ic_wand, null, tint = if (on) Color.White else colours.accent)
        Text(name, Modifier.padding(start = 12.dp), color = if (on) Color.White else colours.text, fontSize = 15.sp, lineHeight = 20.sp)
    }
}

@Composable
private fun Slides(model: AppModel, link: PcLink?, enabled: Boolean) {
    var began by rememberSaveable { mutableLongStateOf(0L) }
    // as high as the clock, so that nothing moves when it appears
    Row(Modifier.fillMaxWidth().heightIn(min = 46.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
        Text(stringResource(R.string.remote_slides), Modifier.padding(start = 4.dp).semantics { heading() }, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
        if (began != 0L) Clock(began) { began = SystemClock.elapsedRealtime() }
    }
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
        BigKey(Modifier.weight(1f), 140.dp, enabled, onClick = { model.press(Keys.PAGE_UP) }) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Ic(R.drawable.ic_left, null, size = 30.dp, tint = colours.text)
                Label(R.string.remote_previous, Modifier.padding(top = 8.dp))
            }
        }
        BigKey(Modifier.weight(2f), 140.dp, enabled, colours.fill, onClick = { model.press(Keys.PAGE_DOWN) }) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.remote_next), color = Color.White, fontSize = 25.sp, fontWeight = FontWeight.SemiBold)
                Ic(R.drawable.ic_forward, null, Modifier.padding(start = 10.dp), 30.dp, Color.White)
            }
        }
    }
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
        BigKey(Modifier.weight(1f), 54.dp, enabled, onClick = { model.press(Keys.F1 + 4); began = SystemClock.elapsedRealtime() }) { Label(R.string.remote_start) }
        BigKey(Modifier.weight(1f), 54.dp, enabled, onClick = { model.press(Keys.PERIOD) }) { Label(R.string.remote_black) }
        BigKey(Modifier.weight(1f), 54.dp, enabled, onClick = { model.press(Keys.ESC); began = 0 }) { Label(R.string.remote_end) }
    }
    if (link == null) return
    if (GyroSteering.available(LocalContext.current)) LaserKey(model, link, enabled, Modifier.fillMaxWidth())
    val keys by model.hub.slides.pc.collectAsStateWithLifecycle()
    val settings by model.hub.settings.collectAsStateWithLifecycle()
    // without a connection in the background, it ends with the app
    Group { Choice(R.string.slides_switch, if (settings.background) R.string.slides_switch_more else R.string.slides_switch_open, keys == link.id) { on -> if (on) model.hub.slides.begin(link) else model.hub.slides.end() } }
}

@Composable
private fun Label(text: Int, modifier: Modifier = Modifier) = Text(stringResource(text), modifier, fontSize = 15.sp, fontWeight = FontWeight.Medium, textAlign = TextAlign.Center)

/** A sign with its name below, as wide as its neighbours. */
@Composable
fun RowScope.IconKey(icon: Int, name: Int, enabled: Boolean, onClick: () -> Unit) =
    BigKey(Modifier.weight(1f).fillMaxHeight(), 68.dp, enabled, onClick = onClick) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Ic(icon, null, size = 27.dp, tint = colours.text)
            Fitting(stringResource(name), 13, Modifier.padding(top = 4.dp), align = TextAlign.Center)
        }
    }

@Composable
fun BigKey(modifier: Modifier, height: Dp, enabled: Boolean, ground: Color = colours.card, onClick: () -> Unit, content: @Composable () -> Unit) {
    val haptics = LocalHapticFeedback.current
    Box(
        modifier.heightIn(min = height).alpha(if (enabled) 1f else 0.45f).press(RoundedCornerShape(18.dp), enabled) {
            haptics.performHapticFeedback(HapticFeedbackType.ContextClick)
            onClick()
        }.background(ground).padding(8.dp),
        Alignment.Center,
    ) { content() }
}
