package net.devemperor.symbolon.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import net.devemperor.symbolon.AppModel
import net.devemperor.symbolon.R
import net.devemperor.symbolon.Screen
import net.devemperor.symbolon.Tab
import net.devemperor.symbolon.UiState
import net.devemperor.symbolon.net.LinkState

/** Home, files and more have one bar, everything that steers the PC has another. */
@Composable
fun MainScreen(model: AppModel, state: UiState, onPad: (ControlPadView?) -> Unit) {
    // the lists stay where they were scrolled to
    val tabs = rememberSaveableStateHolder()
    if (state.tab.steer) return SteerScreen(model, state, onPad)
    val edges = WindowInsets.safeDrawing
    val content: @Composable (Modifier) -> Unit = { modifier ->
        Box(modifier) {
            tabs.SaveableStateProvider(state.tab.name) {
                Appear(state.tab) {
                    when (state.tab) {
                        Tab.FILES -> FilesPage(model, state)
                        Tab.MORE -> MorePage(model, state)
                        else -> HomePage(model, state)
                    }
                }
            }
        }
    }
    if (isLandscape()) Row(Modifier.fillMaxSize().windowInsetsPadding(edges)) {
        Column(Modifier.width(88.dp).fillMaxHeight().padding(start = 6.dp, top = 4.dp, bottom = 4.dp)) {
            for (entry in PLACES) TabButton(entry, state.tab == entry.tab, Modifier.weight(1f).fillMaxWidth()) { model.open(entry) }
        }
        content(Modifier.weight(1f).fillMaxHeight())
    } else Column(Modifier.fillMaxSize()) {
        content(Modifier.weight(1f).fillMaxWidth().windowInsetsPadding(edges.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)))
        Row(Modifier.fillMaxWidth().background(colours.rail).navigationBarsPadding().padding(horizontal = 8.dp, vertical = 6.dp)) {
            for (entry in PLACES) TabButton(entry, state.tab == entry.tab, Modifier.weight(1f)) { model.open(entry) }
        }
    }
}

/** A page that has just been opened comes in quickly. */
@Composable
fun Appear(key: Any, content: @Composable () -> Unit) {
    val calm = LocalCalm.current
    val there = remember(key) { Animatable(if (calm) 1f else 0f) }
    LaunchedEffect(key) { there.animateTo(1f, tween(150)) }
    Box(Modifier.fillMaxSize().graphicsLayer {
        alpha = there.value
        translationY = (1 - there.value) * 8 * density
    }) { content() }
}

@Composable
private fun SteerScreen(model: AppModel, state: UiState, onPad: (ControlPadView?) -> Unit) {
    val edges = WindowInsets.safeDrawing
    if (!isLandscape()) {
        Column(Modifier.fillMaxSize().windowInsetsPadding(edges.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)).imePadding()) {
            StatusBar(model, state, 48)
            Steer(model, state, onPad, Modifier.weight(1f).fillMaxWidth())
            if (state.keyboard) KeyboardPanel(model, state) else Row(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 8.dp, vertical = 6.dp)) {
                for (entry in TOOLS) TabButton(entry, state.tab == entry.tab, Modifier.weight(1f)) { model.open(entry) }
            }
        }
    } else if (state.keyboard) {
        // the keyboard of the phone takes most of the height: only the keys and, if there is room, the touch surface
        BoxWithConstraints(Modifier.fillMaxSize().windowInsetsPadding(edges.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)).imePadding()) {
            val room = maxHeight > 230.dp
            Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Bottom) {
                if (room) Steer(model, state, onPad, Modifier.weight(1f).fillMaxWidth().padding(top = 8.dp))
                KeyboardPanel(model, state)
            }
        }
    } else {
        Row(Modifier.fillMaxSize().windowInsetsPadding(edges)) {
            Column(Modifier.width(88.dp).fillMaxHeight().padding(start = 6.dp, top = 4.dp, bottom = 4.dp)) {
                for (entry in TOOLS) TabButton(entry, state.tab == entry.tab, Modifier.weight(1f).fillMaxWidth()) { model.open(entry) }
            }
            Column(Modifier.weight(1f).fillMaxHeight()) {
                StatusBar(model, state, 42)
                Steer(model, state, onPad, Modifier.weight(1f).fillMaxWidth().padding(bottom = 10.dp))
            }
        }
    }
}

@Composable
private fun Steer(model: AppModel, state: UiState, onPad: (ControlPadView?) -> Unit, modifier: Modifier) {
    val connected = state.link == LinkState.CONNECTED
    Box(modifier.padding(horizontal = 12.dp)) {
        if (state.tab == Tab.REMOTE) {
            val links by model.hub.links.collectAsStateWithLifecycle()
            RemotePanel(model, links.find { it.id == state.pc?.id }, connected)
        } else {
            Pad(model, state, state.tab == Tab.AIR, connected, Modifier.fillMaxSize(), onPad)
        }
        if (!connected) NotConnected(model, state)
    }
}

/** In one word, how things stand. The same words are used on the PC. */
@Composable
fun connectionWord(state: UiState) = when {
    state.link == LinkState.NOT_PAIRED -> stringResource(R.string.status_not_paired)
    state.link != LinkState.CONNECTED -> stringResource(R.string.status_connecting)
    state.paused -> stringResource(R.string.status_paused)
    else -> stringResource(R.string.status_connected)
}

@Composable
private fun StatusBar(model: AppModel, state: UiState, height: Int) {
    Row(Modifier.fillMaxWidth().height(height.dp).padding(start = 22.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        val colour by animateColorAsState(if (state.link != LinkState.CONNECTED) colours.edge else if (state.paused) colours.warn else colours.accent, label = "status")
        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(9.dp).background(colour, CircleShape))
            Spacer(Modifier.size(10.dp))
            Text(state.pc?.name.orEmpty(), fontWeight = FontWeight.SemiBold, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false))
            Spacer(Modifier.size(10.dp))
            val fine = state.link == LinkState.CONNECTED && !state.paused
            Text(if (fine) state.roundTrip?.let { stringResource(R.string.status_ms, it) }.orEmpty() else connectionWord(state), color = colours.dim, fontSize = 14.sp, maxLines = 1, style = tabular)
        }
        val infos by model.hub.pcStatus.info.collectAsStateWithLifecycle()
        if (infos[state.pc?.id]?.screen == true && state.link == LinkState.CONNECTED)
            IconAction(R.drawable.ic_monitor, stringResource(R.string.pc_screen), Modifier.size(minOf(height, 48).dp)) { model.show(Screen.PC_SCREEN) }
        val page = if (state.tab == Tab.AIR) Screen.SET_AIR else if (state.tab == Tab.TOUCHPAD) Screen.SET_TOUCHPAD else null
        if (page != null) IconAction(R.drawable.ic_settings, stringResource(R.string.settings), Modifier.size(minOf(height, 48).dp)) { model.show(page) }
    }
}

/** The touch surface, on the main screen and to try the settings out. */
@Composable
fun Pad(model: AppModel, state: UiState, air: Boolean, connected: Boolean, modifier: Modifier, onPad: (ControlPadView?) -> Unit = {}) {
    val move = if (state.settings.airHold) stringResource(R.string.air_hold) to stringResource(R.string.air_hold_more)
        else stringResource(R.string.air_follow) to stringResource(R.string.air_follow_more)
    val missing = stringResource(R.string.air_missing) to ""
    val swipe = stringResource(R.string.pad_hint) to stringResource(R.string.pad_hint_more)
    val c = colours
    AndroidView(
        factory = { context ->
            ControlPadView(context, model.link).apply {
                onClicked = {
                    model.startTypingAfresh()
                    model.releaseOnce()
                }
                onTouched = model::touched
                onWaved = model.hub.lock::used
                onPad(this)
            }
        },
        update = { view ->
            view.colours = c
            view.settings = state.settings
            view.airMode = air
            view.enabledInput = connected
            view.hints = when {
                air && !view.hasGyroscope -> missing
                state.touched && !air -> null
                air -> move
                else -> swipe
            }
        },
        onRelease = { onPad(null) },
        modifier = modifier,
    )
}

/** Not at once: after opening the app, connecting takes a few hundredths of a second. */
@Composable
private fun NotConnected(model: AppModel, state: UiState) {
    var late by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay(900)
        late = true
    }
    if (!late) return
    Column(
        Modifier.fillMaxSize().clip(RoundedCornerShape(22.dp)).background(colours.ground)
            .clickable(remember { MutableInteractionSource() }, null) {}.padding(20.dp),
        Arrangement.Center, Alignment.CenterHorizontally,
    ) { Apart(model, state, TextAlign.Center) }
}

/** The PC is not there: what can be done about it. */
@Composable
fun Apart(model: AppModel, state: UiState, align: TextAlign) {
    val lost = state.link == LinkState.NOT_PAIRED
    val name = state.pc?.name.orEmpty()
    Text(stringResource(if (lost) R.string.overlay_not_paired else R.string.overlay_connecting, name),
        fontSize = 21.sp, fontWeight = FontWeight.SemiBold, textAlign = align, lineHeight = 27.sp)
    if (!lost) Hint(stringResource(if (model.network.available) R.string.overlay_connecting_help else R.string.connect_no_wifi), Modifier.padding(top = 6.dp), align = align)
    Spacer(Modifier.height(16.dp))
    val macs = state.pc?.macs.orEmpty()
    if (lost) MainButton(stringResource(R.string.overlay_pair_again)) { model.show(Screen.CONNECT) }
    else if (macs.isNotEmpty() && model.network.available) {
        // it takes the PC a while: the button says that something has happened
        var called by remember { mutableStateOf(false) }
        MainButton(stringResource(if (called) R.string.overlay_waking else R.string.overlay_wake), icon = R.drawable.ic_power, enabled = !called) {
            called = true
            model.hub.pcControl.wake(macs)
        }
        LaunchedEffect(called) {
            delay(15_000)
            called = false
        }
    }
    if (!lost) WordButton(stringResource(R.string.overlay_other_pc)) { model.show(Screen.CONNECT) }
}

// --- the bars -----------------------------------------------------------------------------------------------

/** [tab] is missing for the keyboard, which opens over the touch surface. */
private class TabEntry(val icon: Int, val label: Int, val tab: Tab?)

private val PLACES = listOf(
    TabEntry(R.drawable.ic_home, R.string.place_home, Tab.HOME),
    TabEntry(R.drawable.ic_touchpad, R.string.place_control, Tab.TOUCHPAD),
    TabEntry(R.drawable.ic_folder, R.string.place_files, Tab.FILES),
    TabEntry(R.drawable.ic_grid, R.string.place_more, Tab.MORE),
)

private val TOOLS = listOf(
    TabEntry(R.drawable.ic_home, R.string.place_home, Tab.HOME),
    TabEntry(R.drawable.ic_touchpad, R.string.tab_touchpad, Tab.TOUCHPAD),
    TabEntry(R.drawable.ic_air, R.string.tab_air, Tab.AIR),
    TabEntry(R.drawable.ic_keyboard, R.string.tab_keyboard, null),
    TabEntry(R.drawable.ic_remote, R.string.tab_remote, Tab.REMOTE),
)

private fun AppModel.open(entry: TabEntry) = if (entry.tab != null) setTab(entry.tab) else setKeyboard(true)

@Composable
private fun TabButton(entry: TabEntry, active: Boolean, modifier: Modifier, onClick: () -> Unit) = ToolButton(entry.icon, stringResource(entry.label), active, modifier, onClick)

/** One of the buttons of a bar: a sign, and its name below. */
@Composable
fun ToolButton(icon: Int, name: String, active: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val colour by animateColorAsState(if (active) colours.accent else colours.dim, label = "tab")
    val ground by animateColorAsState(if (active) colours.soft else colours.soft.copy(alpha = 0f), label = "tab")
    Column(
        modifier.press(RoundedCornerShape(16.dp), role = Role.Tab, onClick = onClick).semantics { selected = active }.padding(vertical = 5.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterVertically), horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.size(54.dp, 30.dp).background(ground, RoundedCornerShape(11.dp)), Alignment.Center) { Ic(icon, null, size = 23.dp, tint = colour) }
        // five names have to fit side by side on the narrowest phones, however large the type is
        Text(name, color = colour, fontSize = (12.5 * minOf(1f, 1f / LocalDensity.current.fontScale)).sp, fontWeight = FontWeight.Medium, maxLines = 1, softWrap = false)
    }
}
