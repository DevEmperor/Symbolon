package net.devemperor.symbolon.ui

import android.content.pm.ActivityInfo
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import net.devemperor.symbolon.AppModel
import net.devemperor.symbolon.PcLink
import net.devemperor.symbolon.R
import net.devemperor.symbolon.UiState
import net.devemperor.symbolon.media.PcScreen
import net.devemperor.symbolon.media.PcView
import net.devemperor.symbolon.net.LinkState

/**
 * The screen of the PC. Upright, the picture is on top and a touchpad below it. Lying, the picture fills the phone, and the
 * tools stand beside it, where a wide picture leaves room anyway.
 */
@Composable
fun PcScreenPage(model: AppModel, state: UiState) = Shown(model, state, false)

/** What the camera of the PC sees. Nothing can be pointed at, two fingers only bring it closer. */
@Composable
fun PcCameraPage(model: AppModel, state: UiState) = Shown(model, state, true)

@Composable
private fun Shown(model: AppModel, state: UiState, camera: Boolean) {
    val links by model.hub.links.collectAsStateWithLifecycle()
    val link = links.find { it.id == state.pc?.id } ?: return
    val screen = model.hub.pcScreen
    val shown by screen.shown.collectAsStateWithLifecycle()
    val first = if (camera) PcView.What.CAMERA else PcView.What.SCREEN
    val view = shown ?: PcView(link.id, first)
    val metrics = LocalContext.current.resources.displayMetrics
    val again = { what: PcView.What -> screen.show(link, metrics.widthPixels, what = what) }

    LifecycleStartEffect(link.id) {
        val now = screen.shown.value?.takeIf { (it.what == PcView.What.CAMERA) == camera }
        if (now == null || now.pc != link.id || now.phase == PcView.Phase.OVER && now.error == "lost") again(now?.what ?: first) else screen.pause(false)
        onStopOrDispose { screen.pause(true) }
    }
    val activity = LocalActivity.current
    DisposableEffect(link.id) {
        onDispose {
            screen.leave()
            activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
    }
    val wide = isLandscape()
    val turn = { activity?.requestedOrientation = if (wide) ActivityInfo.SCREEN_ORIENTATION_PORTRAIT else ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE }
    if (wide) {
        // around the picture it is dark in any theme, like around a film
        val dark = if (colours.dark) null else Palette.terminal
        val content = @Composable { Lying(model, state, link, view, again) { turn() } }
        if (dark == null) content() else SymbolonTheme(dark) { Surface(Modifier.fillMaxSize()) { content() } }
    } else if (camera) CameraUpright(model, state, link, view, again) { turn() } else Upright(model, state, link, view, again) { turn() }
}

@Composable
private fun CameraUpright(model: AppModel, state: UiState, link: PcLink, view: PcView, again: (PcView.What) -> Unit, turn: () -> Unit) {
    Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
        Row(Modifier.fillMaxWidth().height(54.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconAction(R.drawable.ic_back, stringResource(R.string.back), onClick = model::back)
            Text(link.pc.name, Modifier.weight(1f).padding(horizontal = 6.dp), fontSize = 18.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Picture(model, state, link, view, false, again, Modifier.weight(1f).fillMaxWidth().padding(horizontal = 10.dp).clip(RoundedCornerShape(14.dp)).background(Color.Black))
        if (view.phase == PcView.Phase.RUNNING && view.monitors.size > 1) Column(Modifier.padding(start = 10.dp, top = 8.dp, end = 10.dp)) { Group {
            view.monitors.forEachIndexed { index, one ->
                Entry(one.name, icon = R.drawable.ic_webcam, onClick = { model.hub.pcScreen.choose(index) },
                    trailing = if (index == view.monitor) ({ Ic(R.drawable.ic_check, stringResource(R.string.chosen), size = 20.dp, tint = colours.accent) }) else null)
            }
        } }
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp)) {
            ToolButton(R.drawable.ic_fullscreen, stringResource(R.string.screen_large), false, Modifier.weight(1f), turn)
        }
    }
}

@Composable
private fun Upright(model: AppModel, state: UiState, link: PcLink, view: PcView, again: (PcView.What) -> Unit, turn: () -> Unit) {
    val screen = model.hub.pcScreen
    val shape = view.monitors.getOrNull(view.monitor)?.takeIf { it.height > 0 }?.let { it.width.toFloat() / it.height } ?: (16f / 9)
    BoxWithConstraints(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)).imePadding()) {
        val most = maxHeight * 0.56f
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.fillMaxWidth().height(54.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconAction(R.drawable.ic_back, stringResource(R.string.back), onClick = model::back)
                Text(link.pc.name, Modifier.weight(1f).padding(horizontal = 6.dp), fontSize = 18.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Monitors(screen, view, again)
            }
            // while somebody types, the picture gets all the room there is
            BoxWithConstraints(Modifier.fillMaxWidth().then(if (state.keyboard) Modifier.weight(1f) else Modifier).padding(horizontal = 10.dp), Alignment.TopCenter) {
                val high = if (state.keyboard) maxHeight else (maxWidth / shape).coerceIn(150.dp, maxOf(150.dp, most))
                Picture(model, state, link, view, false, again, Modifier.fillMaxWidth().height(high).clip(RoundedCornerShape(14.dp)).background(Color.Black))
            }
            if (!state.keyboard) Pad(model, state, false, state.link == LinkState.CONNECTED, Modifier.weight(1f).fillMaxWidth().padding(start = 10.dp, top = 8.dp, end = 10.dp))
            if (state.keyboard) KeyboardPanel(model, state) else Row(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 8.dp, vertical = 6.dp)) {
                ToolButton(R.drawable.ic_keyboard, stringResource(R.string.tab_keyboard), false, Modifier.weight(1f)) { model.setKeyboard(true) }
                ToolButton(if (view.sound) R.drawable.ic_volume else R.drawable.ic_muted, stringResource(R.string.screen_sound), view.sound, Modifier.weight(1f)) { screen.setSound(!view.sound) }
                ToolButton(R.drawable.ic_fullscreen, stringResource(R.string.screen_large), false, Modifier.weight(1f), turn)
            }
        }
    }
}

@Composable
private fun Lying(model: AppModel, state: UiState, link: PcLink, view: PcView, again: (PcView.What) -> Unit, turn: () -> Unit) {
    val screen = model.hub.pcScreen
    val camera = view.what == PcView.What.CAMERA
    val pointer = state.settings.screenPointer && !camera
    Column(Modifier.fillMaxSize().background(Color.Black).windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)).imePadding()) {
        Row(Modifier.weight(1f).fillMaxWidth()) {
            Picture(model, state, link, view, pointer, again, Modifier.weight(1f).fillMaxHeight())
            Column(Modifier.width(56.dp).fillMaxHeight().verticalScroll(rememberScrollState()).padding(vertical = 4.dp), Arrangement.SpaceEvenly, Alignment.CenterHorizontally) {
                IconAction(R.drawable.ic_close, stringResource(if (camera) R.string.pc_camera_close else R.string.screen_close), onClick = model::back)
                if (camera) {
                    if (view.monitors.size > 1) Monitors(screen, view, again)
                    IconAction(R.drawable.ic_rotate, stringResource(R.string.screen_upright), onClick = turn)
                } else if (!state.keyboard) {
                    IconAction(R.drawable.ic_keyboard, stringResource(R.string.tab_keyboard)) { model.setKeyboard(true) }
                    IconAction(if (pointer) R.drawable.ic_finger else R.drawable.ic_pointer, stringResource(if (pointer) R.string.screen_to_touch else R.string.screen_to_pointer)) {
                        model.change { it.copy(screenPointer = !pointer) }
                    }
                    IconAction(if (view.sound) R.drawable.ic_volume else R.drawable.ic_muted, stringResource(if (view.sound) R.string.screen_sound_off else R.string.screen_sound_on)) { screen.setSound(!view.sound) }
                    Monitors(screen, view, again)
                    IconAction(R.drawable.ic_rotate, stringResource(R.string.screen_upright), onClick = turn)
                }
            }
        }
        if (state.keyboard) KeyboardPanel(model, state)
    }
}

/** Which of the monitors, or one that only exists on this phone. */
@Composable
private fun Monitors(screen: PcScreen, view: PcView, again: (PcView.What) -> Unit) {
    val camera = view.what == PcView.What.CAMERA
    var menu by remember { mutableStateOf(false) }
    if (view.phase == PcView.Phase.RUNNING) Box {
        IconAction(if (camera) R.drawable.ic_webcam else R.drawable.ic_monitor, stringResource(if (camera) R.string.pc_camera_which else R.string.screen_monitors)) { menu = true }
        Menu(menu, { menu = false }) {
            if (!view.second) view.monitors.forEachIndexed { index, monitor ->
                MenuItem(monitor.name, if (camera) R.drawable.ic_webcam else R.drawable.ic_monitor, index == view.monitor) {
                    menu = false
                    screen.choose(index)
                }
            }
            if (!camera) {
                if (!view.second) HorizontalDivider(color = colours.line)
                MenuItem(stringResource(if (view.second) R.string.screen_first else R.string.screen_second), if (view.second) R.drawable.ic_monitor else R.drawable.ic_plus) {
                    menu = false
                    again(if (view.second) PcView.What.SCREEN else PcView.What.SECOND)
                }
            }
        }
    }
}

@Composable
private fun Picture(model: AppModel, state: UiState, link: PcLink, view: PcView, pointer: Boolean, again: (PcView.What) -> Unit, modifier: Modifier) = Box(modifier, Alignment.Center) {
    val camera = view.what == PcView.What.CAMERA
    val name = stringResource(if (camera) R.string.pc_camera else R.string.pc_screen)
    AndroidView(
        factory = { context -> PictureView(context, model.hub.pcScreen).apply {
            contentDescription = name
            if (!camera) onClicked = {
                model.startTypingAfresh()
                model.releaseOnce()
            }
        } },
        update = {
            it.shows(view.monitors.getOrNull(view.monitor))
            it.asPointer = pointer
            it.haptics = state.settings.haptics && !camera
            it.enabledInput = view.phase == PcView.Phase.RUNNING && (view.canPoint || camera)
            it.speeds(state.settings.pointerSpeed, state.settings.scrollSpeed)
        },
        modifier = Modifier.fillMaxSize(),
    )
    when {
        // the last picture stays, but only faintly
        view.phase == PcView.Phase.OVER -> Box(Modifier.fillMaxSize().background(Color(0xc0000000)), Alignment.Center) { Over(view, link, again) }
        !view.visible || view.phase == PcView.Phase.ASKING -> Waiting(view, link)
        isLandscape() && view.canPoint -> How(pointer)
    }
}

/** Not at once: usually it takes a few hundredths of a second. */
@Composable
private fun Waiting(view: PcView, link: PcLink) {
    var late by remember(view.phase) { mutableStateOf(false) }
    LaunchedEffect(view.phase) {
        delay(700)
        late = true
    }
    if (late) Notice(stringResource(R.string.screen_asks, link.pc.name), if (view.phase == PcView.Phase.ASKING) stringResource(R.string.screen_asks_more) else null) {
        CircularProgressIndicator(Modifier.padding(bottom = 14.dp), Color.White, strokeWidth = 3.dp)
    }
}

@Composable
private fun Over(view: PcView, link: PcLink, again: (PcView.What) -> Unit) {
    val off = view.error == "off"
    val why = if (off && view.what == PcView.What.CAMERA) stringResource(R.string.pc_camera_off, link.pc.name) else screenEnd(view.error, link.pc.name)
    Notice(why, stringResource(R.string.screen_off_more).takeIf { off }, below = {
        MainButton(stringResource(R.string.screen_again), Modifier.padding(top = 14.dp)) { again(view.what) }
    })
}

/** Why a screen or a sound is not there any more, in words. */
@Composable
fun screenEnd(error: String, name: String) = when (error) {
    "refused" -> stringResource(R.string.screen_refused, name)
    "off" -> stringResource(R.string.screen_off, name)
    "lost", "" -> stringResource(R.string.screen_lost)
    "stopped", "ended", "replaced" -> stringResource(R.string.screen_ended, name)
    "decoder", "damaged" -> stringResource(R.string.screen_decoder)
    // the PC says it in its own words
    else -> error
}

@Composable
private fun Notice(title: String, more: String?, below: @Composable () -> Unit = {}, above: @Composable () -> Unit = {}) = Column(Modifier.padding(20.dp), Arrangement.Center, Alignment.CenterHorizontally) {
    above()
    Text(title, color = Color.White, fontSize = 17.sp, lineHeight = 23.sp, fontWeight = FontWeight.Medium, textAlign = TextAlign.Center)
    if (more != null) Text(more, Modifier.padding(top = 4.dp), color = Color(0xffb9b4b0), fontSize = 14.sp, lineHeight = 19.sp, textAlign = TextAlign.Center)
    below()
}

/** What the fingers do, for a moment at the beginning and after every change. */
@Composable
private fun How(pointer: Boolean) {
    var told by rememberSaveable(pointer) { mutableStateOf(false) }
    var on by remember(pointer) { mutableStateOf(!told) }
    LaunchedEffect(pointer) {
        delay(4500)
        told = true
        on = false
    }
    AnimatedVisibility(on, enter = fadeIn(), exit = fadeOut()) {
        Text(stringResource(if (pointer) R.string.screen_pointer_how else R.string.screen_touch_how), Modifier.padding(16.dp).background(Color(0xe6201b19), RoundedCornerShape(16.dp)).padding(horizontal = 18.dp, vertical = 12.dp),
            color = Color.White, fontSize = 15.sp, lineHeight = 21.sp, textAlign = TextAlign.Center)
    }
}
