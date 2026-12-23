package net.devemperor.symbolon.ui

import androidx.compose.animation.animateColorAsState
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Computer
import androidx.compose.material.icons.outlined.Keyboard
import androidx.compose.material.icons.outlined.ScreenRotationAlt
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.SettingsRemote
import androidx.compose.material.icons.outlined.TouchApp
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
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

@Composable
fun MainScreen(model: AppModel, state: UiState, onPad: (ControlPadView?) -> Unit) {
    val edges = WindowInsets.safeDrawing
    if (!isLandscape()) {
        Column(Modifier.fillMaxSize().windowInsetsPadding(edges.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)).imePadding()) {
            StatusBar(model, state, 52)
            Content(model, state, onPad, Modifier.weight(1f).fillMaxWidth())
            if (state.keyboard) KeyboardPanel(model, state) else TabBar(model, state)
        }
    } else if (state.keyboard) {
        // the keyboard of the phone takes most of the height: only the keys and, if there is room, the touch surface
        BoxWithConstraints(Modifier.fillMaxSize().windowInsetsPadding(edges.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)).imePadding()) {
            val room = maxHeight > 230.dp
            Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Bottom) {
                if (room) Content(model, state, onPad, Modifier.weight(1f).fillMaxWidth().padding(top = 8.dp))
                KeyboardPanel(model, state)
            }
        }
    } else {
        Row(Modifier.fillMaxSize().windowInsetsPadding(edges)) {
            TabRail(model, state)
            Column(Modifier.weight(1f).fillMaxHeight()) {
                StatusBar(model, state, 42)
                Content(model, state, onPad, Modifier.weight(1f).fillMaxWidth().padding(bottom = 10.dp))
            }
        }
    }
}

@Composable
private fun Content(model: AppModel, state: UiState, onPad: (ControlPadView?) -> Unit, modifier: Modifier) {
    val connected = state.link == LinkState.CONNECTED
    // the lists stay where they were scrolled to
    val tabs = rememberSaveableStateHolder()
    Box(modifier.padding(horizontal = 12.dp)) {
        when (state.tab) {
            Tab.TOUCHPAD, Tab.AIR -> Pad(model, state, state.tab == Tab.AIR, connected, Modifier.fillMaxSize(), onPad)
            Tab.REMOTE -> tabs.SaveableStateProvider("remote") {
                val links by model.hub.links.collectAsStateWithLifecycle()
                RemotePanel(model, links.find { it.id == state.pc?.id }, connected)
            }
            Tab.PC -> tabs.SaveableStateProvider("pc") { PcPage(model, state) }
        }
        if (!connected) NotConnected(model, state)
    }
}

@Composable
private fun StatusBar(model: AppModel, state: UiState, height: Int) {
    Row(Modifier.fillMaxWidth().height(height.dp).padding(start = 22.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        val colour by animateColorAsState(
            when {
                state.link != LinkState.CONNECTED -> MaterialTheme.colorScheme.outline
                state.paused -> Color(0xffe8b04a)
                else -> Color(0xff5fc88f)
            },
            label = "status",
        )
        val detail = when {
            state.link == LinkState.NOT_PAIRED -> stringResource(R.string.status_not_paired)
            state.link != LinkState.CONNECTED -> stringResource(R.string.status_connecting)
            state.paused -> stringResource(R.string.status_paused)
            else -> state.roundTrip?.let { stringResource(R.string.status_ms, it) }.orEmpty()
        }
        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(9.dp).background(colour, CircleShape))
            Spacer(Modifier.size(10.dp))
            Text(state.pc?.name.orEmpty(), fontWeight = FontWeight.SemiBold, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false))
            Spacer(Modifier.size(10.dp))
            Text(detail, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 14.sp, maxLines = 1)
        }
        IconButton(onClick = { model.show(Screen.SETTINGS) }, Modifier.size(minOf(height, 48).dp)) {
            Icon(Icons.Outlined.Settings, stringResource(R.string.settings), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** The touch surface, on the main screen and to try the settings out. */
@Composable
fun Pad(model: AppModel, state: UiState, air: Boolean, connected: Boolean, modifier: Modifier, onPad: (ControlPadView?) -> Unit = {}) {
    val move = if (state.settings.airHold) stringResource(R.string.air_hold) to stringResource(R.string.air_hold_more)
        else stringResource(R.string.air_follow) to stringResource(R.string.air_follow_more)
    val missing = stringResource(R.string.air_missing) to ""
    val swipe = stringResource(R.string.pad_hint) to stringResource(R.string.pad_hint_more)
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
    val name = state.pc?.name.orEmpty()
    val lost = state.link == LinkState.NOT_PAIRED
    Column(
        Modifier.fillMaxSize().clip(RoundedCornerShape(22.dp)).background(MaterialTheme.colorScheme.background)
            .clickable(remember { MutableInteractionSource() }, null) {}.padding(20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(stringResource(if (lost) R.string.overlay_not_paired else R.string.overlay_connecting, name),
            fontSize = 21.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center, lineHeight = 27.sp)
        if (!lost) {
            Spacer(Modifier.height(8.dp))
            Text(stringResource(if (model.network.available) R.string.overlay_connecting_help else R.string.connect_no_wifi),
                color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
        }
        Spacer(Modifier.height(18.dp))
        val macs = state.pc?.macs.orEmpty()
        if (lost) Button(onClick = { model.show(Screen.CONNECT) }) { Text(stringResource(R.string.overlay_pair_again)) }
        else if (macs.isNotEmpty() && model.network.available) {
            // it takes the PC a while: the button says that something has happened
            var called by remember { mutableStateOf(false) }
            Button(onClick = { called = true; model.hub.pcControl.wake(macs) }, enabled = !called) { Text(stringResource(if (called) R.string.overlay_waking else R.string.overlay_wake)) }
            LaunchedEffect(called) {
                delay(15_000)
                called = false
            }
        }
        if (!lost) TextButton(onClick = { model.show(Screen.CONNECT) }) { Text(stringResource(R.string.overlay_other_pc)) }
    }
}

// --- the bar ------------------------------------------------------------------------------------------------

private class TabEntry(val icon: ImageVector, val label: Int, val tab: Tab?)

private val TABS = listOf(
    TabEntry(Icons.Outlined.TouchApp, R.string.tab_touchpad, Tab.TOUCHPAD),
    TabEntry(Icons.Outlined.ScreenRotationAlt, R.string.tab_air, Tab.AIR),
    TabEntry(Icons.Outlined.Keyboard, R.string.tab_keyboard, null),
    TabEntry(Icons.Outlined.SettingsRemote, R.string.tab_remote, Tab.REMOTE),
    TabEntry(Icons.Outlined.Computer, R.string.tab_pc, Tab.PC),
)

private fun AppModel.open(entry: TabEntry) = if (entry.tab != null) setTab(entry.tab) else setKeyboard(true)

@Composable
private fun TabBar(model: AppModel, state: UiState) =
    Row(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 8.dp, vertical = 8.dp)) {
        for (entry in TABS) TabButton(entry, state.tab == entry.tab, Modifier.weight(1f)) { model.open(entry) }
    }

@Composable
private fun TabRail(model: AppModel, state: UiState) =
    Column(Modifier.width(84.dp).fillMaxHeight().padding(start = 6.dp, top = 4.dp, bottom = 4.dp)) {
        for (entry in TABS) TabButton(entry, state.tab == entry.tab, Modifier.weight(1f).fillMaxWidth()) { model.open(entry) }
    }

@Composable
private fun TabButton(entry: TabEntry, active: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val colour by animateColorAsState(if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant, label = "tab")
    Column(
        modifier.clip(RoundedCornerShape(16.dp)).clickable(role = Role.Tab, onClick = onClick).semantics { selected = active }.padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically),
    ) {
        Icon(entry.icon, null, Modifier.size(24.dp), tint = colour)
        // five names have to fit side by side, however large the type of the phone is
        Text(stringResource(entry.label), color = colour, fontSize = (12 * minOf(1f, 1.1f / LocalDensity.current.fontScale)).sp, maxLines = 1, softWrap = false)
    }
}
