package net.devemperor.symbolon.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import net.devemperor.symbolon.Appearance
import net.devemperor.symbolon.AppModel
import net.devemperor.symbolon.Permission
import net.devemperor.symbolon.R
import net.devemperor.symbolon.Screen
import net.devemperor.symbolon.UiState
import net.devemperor.symbolon.net.LinkState

/** What needs the whole screen, and the settings. */
@Composable
fun MorePage(model: AppModel, state: UiState) {
    val context = LocalContext.current
    val shells by model.hub.terminals.shells.collectAsStateWithLifecycle()
    var missing by remember { mutableStateOf(Permission.entries.count { !it.granted(context) }) }
    LifecycleResumeEffect(Unit) {
        missing = Permission.entries.count { !it.granted(context) }
        onPauseOrDispose {}
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
        Text(stringResource(R.string.place_more), Modifier.heightIn(min = 60.dp).wrapContentHeight().padding(start = 2.dp).semantics { heading() }, fontSize = 24.sp, fontWeight = FontWeight.SemiBold)
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val columns = (maxWidth / 165.dp).toInt().coerceIn(2, 5)
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val connected = state.link == LinkState.CONNECTED
                val links by model.hub.links.collectAsStateWithLifecycle()
                val patient by model.hub.settings.collectAsStateWithLifecycle()
                val infos by model.hub.pcStatus.info.collectAsStateWithLifecycle()
                val folder = rememberFolderSending(model, links.find { it.id == state.pc?.id })
                Cells(listOf(
                    Tool(R.drawable.ic_deck, R.string.commands, R.string.deck_more, Screen.DECK),
                    // an older PC program knows nothing about it
                    Tool(R.drawable.ic_terminal, R.string.terminal, R.string.terminal_more, Screen.TERMINAL).takeIf { state.pc?.id in shells || !connected },
                    Tool(R.drawable.ic_pen, R.string.tablet, R.string.tablet_more, Screen.TABLET),
                    Tool(R.drawable.ic_game, R.string.gamepad, R.string.gamepad_more, Screen.GAMEPAD),
                    Tool(R.drawable.ic_webcam, R.string.pc_camera, R.string.pc_camera_more, Screen.PC_CAMERA).takeIf { infos[state.pc?.id]?.camera == true },
                    Tool(R.drawable.ic_scan, R.string.scan, R.string.scan_more, Screen.SCAN),
                    Tool(R.drawable.ic_mic, R.string.recorder, R.string.recorder_more, Screen.RECORDER, alone = patient.waitFor != 0),
                    Tool(R.drawable.ic_folder, R.string.send_folder, R.string.send_folder_more, null, alone = patient.waitFor != 0),
                    Tool(R.drawable.ic_note, R.string.notes, R.string.notes_more, Screen.NOTES, alone = true),
                    Tool(R.drawable.ic_clock, R.string.desk, R.string.desk_more, Screen.DESK, alone = true),
                ).filterNotNull(), columns) { tool, modifier -> ToolCard(tool.icon, tool.title, tool.more, connected || tool.alone, modifier) { if (tool.screen != null) model.show(tool.screen) else folder() } }
                Section(R.string.settings)
                val s = state.settings
                val switch = @Composable { on: Boolean -> stringResource(if (on) R.string.set_lock_on else R.string.set_lock_off) }
                Cells(listOf(
                    Card(Motif.LOOK, R.string.set_look, Screen.SET_LOOK) {
                        val name = remember(s.theme) { Theme.find(context, s.theme).name }
                        stringResource(R.string.look_now, name, stringResource(when (s.appearance) {
                            Appearance.SYSTEM -> R.string.look_system_short
                            Appearance.DARK -> R.string.look_dark_short
                            Appearance.LIGHT -> R.string.look_light_short
                        }))
                    },
                    Card(Motif.TOUCHPAD, R.string.set_touchpad, Screen.SET_TOUCHPAD) { stringResource(R.string.set_touchpad_more) },
                    Card(Motif.AIR, R.string.set_air, Screen.SET_AIR) { stringResource(R.string.set_air_more) },
                    Card(Motif.NOTICES, R.string.set_notices, Screen.SET_NOTICES) { stringResource(R.string.set_notices_more) },
                    Card(Motif.SHARING, R.string.set_sharing, Screen.SET_SHARING) { stringResource(R.string.set_sharing_more) },
                    Card(Motif.RIGHTS, R.string.set_rights, Screen.SET_RIGHTS) { stringResource(R.string.set_rights_more) },
                    Card(Motif.CONNECTION, R.string.set_connection, Screen.SET_CONNECTION) { state.pc?.name },
                    Card(Motif.LOCK, R.string.set_lock, Screen.SET_LOCK) { switch(s.lock) },
                    Card(Motif.WIDGETS, R.string.set_widgets, Screen.SET_WIDGETS) { stringResource(R.string.set_widgets_more) },
                    Card(Motif.PERMISSIONS, R.string.set_permissions, Screen.SET_PERMISSIONS) {
                        if (missing == 0) stringResource(R.string.set_permissions_all) else pluralStringResource(R.plurals.set_permissions_missing, missing, missing)
                    },
                ), columns) { card, modifier -> SettingsCard(card, state, modifier) { model.show(card.screen) } }
            }
        }
        Section(R.string.set_app)
        Group(Modifier.padding(bottom = 24.dp)) {
            UpdateEntry(model)
            Entry(stringResource(R.string.news), stringResource(R.string.news_more), onClick = { model.show(Screen.NEWS) }) { Ic(R.drawable.ic_forward, size = 20.dp) }
            Choice(R.string.set_updates, R.string.set_updates_more, state.settings.updates) { on -> model.change { it.copy(updates = on) } }
        }
    }
}

/** One that works [alone] needs no PC at the moment. The one without a screen sends a folder. */
private class Tool(val icon: Int, val title: Int, val more: Int, val screen: Screen?, val alone: Boolean = false)
private class Card(val motif: Motif, val title: Int, val screen: Screen, val state: @Composable () -> String?)

/** Rows of equally wide cells, each row as high as its highest one. */
@Composable
fun <T> Cells(items: List<T>, columns: Int, cell: @Composable (T, Modifier) -> Unit) {
    for (line in items.chunked(columns)) Row(Modifier.height(IntrinsicSize.Min), Arrangement.spacedBy(8.dp)) {
        for (item in line) cell(item, Modifier.weight(1f).fillMaxHeight())
        repeat(columns - line.size) { Spacer(Modifier.weight(1f)) }
    }
}

@Composable
fun ToolCard(icon: Int, title: Int, more: Int, enabled: Boolean, modifier: Modifier, onClick: () -> Unit) = Column(
    modifier.heightIn(min = 128.dp).alpha(if (enabled) 1f else 0.5f).press(RoundedCornerShape(20.dp), enabled, onClick = onClick).background(colours.card).padding(14.dp),
    Arrangement.SpaceBetween,
) {
    Plate(icon, 46.dp)
    Column(Modifier.padding(top = 14.dp)) {
        Text(stringResource(title), fontSize = 16.sp, lineHeight = 21.sp, fontWeight = FontWeight.SemiBold)
        Hint(stringResource(more), Modifier.padding(top = 2.dp))
    }
}

@Composable
private fun SettingsCard(card: Card, state: UiState, modifier: Modifier, onClick: () -> Unit) =
    Column(modifier.press(RoundedCornerShape(20.dp), onClick = onClick).background(colours.card)) {
        Picture(card.motif, state, Modifier.fillMaxWidth().height(96.dp), 0.dp)
        Column(Modifier.padding(horizontal = 14.dp, vertical = 11.dp), Arrangement.spacedBy(2.dp)) {
            Text(stringResource(card.title), fontSize = 16.sp, lineHeight = 21.sp, fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            card.state()?.let { Text(it, color = colours.dim, fontSize = 13.sp, lineHeight = 17.sp, maxLines = 2, overflow = TextOverflow.Ellipsis) }
        }
    }
