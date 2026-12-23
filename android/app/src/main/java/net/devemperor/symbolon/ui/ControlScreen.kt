package net.devemperor.symbolon.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Keyboard
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.SettingsRemote
import androidx.compose.material.icons.outlined.TouchApp
import androidx.compose.material.icons.outlined.ScreenRotationAlt
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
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
import kotlinx.coroutines.delay
import net.devemperor.symbolon.AppModel
import net.devemperor.symbolon.Mode
import net.devemperor.symbolon.R
import net.devemperor.symbolon.Screen
import net.devemperor.symbolon.UiState
import net.devemperor.symbolon.net.LinkState

@Composable
fun ControlScreen(model: AppModel, state: UiState, onPad: (ControlPadView?) -> Unit) {
    val connected = state.link == LinkState.CONNECTED
    Box(Modifier.fillMaxSize()) {
        Column(
            Modifier.fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
                .imePadding(),
        ) {
            StatusBar(model, state)
            Box(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 12.dp)) {
                if (state.mode == Mode.REMOTE) RemotePanel(model, connected)
                else Pad(model, state, connected, onPad)
                if (!connected) NotConnected(model, state)
            }
            if (state.keyboard) KeyboardPanel(model, state)
            else ModeBar(model, state)
        }
    }
}

@Composable
private fun StatusBar(model: AppModel, state: UiState) {
    Row(Modifier.fillMaxWidth().height(52.dp).padding(start = 22.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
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
        IconButton(onClick = { model.show(Screen.SETTINGS) }) {
            Icon(Icons.Outlined.Settings, stringResource(R.string.settings), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun Pad(model: AppModel, state: UiState, connected: Boolean, onPad: (ControlPadView?) -> Unit) {
    val air = state.mode == Mode.AIR
    val move = stringResource(if (state.settings.airAlways) R.string.air_always else R.string.air_hold) to stringResource(R.string.air_hold_more)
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
        modifier = Modifier.fillMaxSize(),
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
        Modifier.fillMaxSize().clip(RoundedCornerShape(22.dp)).background(MaterialTheme.colorScheme.background.copy(alpha = 0.92f))
            .clickable(remember { MutableInteractionSource() }, null) {}.padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(stringResource(if (lost) R.string.overlay_not_paired else R.string.overlay_connecting, name),
            fontSize = 21.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
        if (!lost) {
            Spacer(Modifier.height(8.dp))
            Text(stringResource(if (model.network.available) R.string.overlay_connecting_help else R.string.connect_no_wifi),
                color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
        }
        Spacer(Modifier.height(20.dp))
        if (lost) Button(onClick = { model.choosePc() }) { Text(stringResource(R.string.overlay_pair_again)) }
        else TextButton(onClick = { model.choosePc() }) { Text(stringResource(R.string.overlay_other_pc)) }
    }
}

@Composable
private fun ModeBar(model: AppModel, state: UiState) {
    Row(
        Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 12.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        ModeButton(Icons.Outlined.TouchApp, R.string.mode_touchpad, state.mode == Mode.TOUCHPAD, Modifier.weight(1f)) { model.setMode(Mode.TOUCHPAD) }
        ModeButton(Icons.Outlined.ScreenRotationAlt, R.string.mode_air, state.mode == Mode.AIR, Modifier.weight(1f)) { model.setMode(Mode.AIR) }
        ModeButton(Icons.Outlined.SettingsRemote, R.string.mode_remote, state.mode == Mode.REMOTE, Modifier.weight(1f)) { model.setMode(Mode.REMOTE) }
        ModeButton(Icons.Outlined.Keyboard, R.string.mode_keyboard, false, Modifier.weight(1f)) { model.setKeyboard(true) }
    }
}

@Composable
private fun ModeButton(icon: ImageVector, label: Int, active: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val colour by animateColorAsState(if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant, label = "mode")
    Column(
        modifier.clip(RoundedCornerShape(16.dp)).clickable(role = Role.Tab, onClick = onClick).semantics { selected = active }.padding(vertical = 9.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Icon(icon, null, Modifier.size(24.dp), tint = colour)
        Text(stringResource(label), color = colour, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
