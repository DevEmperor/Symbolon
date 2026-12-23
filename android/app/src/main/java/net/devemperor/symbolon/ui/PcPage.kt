package net.devemperor.symbolon.ui

import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.InsertDriveFile
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentPaste
import androidx.compose.material.icons.outlined.ContentPasteGo
import androidx.compose.material.icons.outlined.Draw
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.LockOpen
import androidx.compose.material.icons.outlined.NotificationsActive
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.PowerSettingsNew
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material.icons.outlined.UploadFile
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import net.devemperor.symbolon.AppModel
import net.devemperor.symbolon.Identity
import net.devemperor.symbolon.PcLink
import net.devemperor.symbolon.R
import net.devemperor.symbolon.Screen
import net.devemperor.symbolon.UiState
import net.devemperor.symbolon.features.PcCommand
import net.devemperor.symbolon.features.PcInfo
import net.devemperor.symbolon.features.SaveActivity
import net.devemperor.symbolon.features.Transfer
import net.devemperor.symbolon.net.LinkState

/** Everything phone and PC do together apart from pointer and keys. */
@Composable
fun PcPage(model: AppModel, state: UiState) {
    val links by model.hub.links.collectAsStateWithLifecycle()
    val link = links.find { it.id == state.pc?.id } ?: return
    val channel by link.state.collectAsStateWithLifecycle()
    if (channel != LinkState.CONNECTED) return NoChannel(state.link == LinkState.CONNECTED)

    val infos by model.hub.pcStatus.info.collectAsStateWithLifecycle()
    val info = infos[link.id] ?: PcInfo()
    Box(Modifier.fillMaxSize()) {
        Column(Modifier.widthIn(max = 640.dp).fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 10.dp)) {
            info.battery?.let { level ->
                Hint(stringResource(if (info.charging) R.string.pc_battery_charging else R.string.pc_battery, level), Modifier.padding(top = 6.dp))
            }
            Transfers(model)
            Share(model, link)
            Tools(model, link, info)
            Commands(model, link)
            ThisPc(model, link, info)
            Spacer(Modifier.height(16.dp))
        }
    }
}

@Composable
private fun Tools(model: AppModel, link: PcLink, info: PcInfo) {
    val shells by model.hub.terminals.shells.collectAsStateWithLifecycle()
    Section(R.string.pc_tools)
    if (info.files) Entry(stringResource(R.string.pc_files), stringResource(R.string.pc_files_more), Icons.Outlined.FolderOpen, onClick = { model.show(Screen.PC_FILES) })
    // an older PC program knows nothing about it
    if (link.id in shells) Entry(stringResource(R.string.terminal), stringResource(R.string.terminal_more), Icons.Outlined.Terminal, onClick = { model.show(Screen.TERMINAL) })
    Entry(stringResource(R.string.tablet), stringResource(R.string.tablet_more), Icons.Outlined.Draw, onClick = { model.show(Screen.TABLET) })
}

@Composable
private fun Commands(model: AppModel, link: PcLink) {
    val all by model.hub.pcControl.commands.collectAsStateWithLifecycle()
    val commands = all[link.id].orEmpty()
    var asking by remember { mutableStateOf<PcCommand?>(null) }
    fun start(command: PcCommand) {
        model.hub.pcControl.start(link, command)
        model.show(Screen.COMMAND)
    }
    // tapped on the home screen
    val asked by model.hub.pcControl.asked.collectAsStateWithLifecycle()
    LaunchedEffect(asked, commands) {
        asking = commands.find { it.id == asked } ?: return@LaunchedEffect
        model.hub.pcControl.asked.value = null
    }
    Section(R.string.commands)
    if (commands.isEmpty()) Hint(stringResource(R.string.commands_none), Modifier.padding(vertical = 8.dp))
    for (command in commands) Entry(command.name, icon = Icons.Outlined.PlayArrow, onClick = { if (command.ask) asking = command else start(command) })
    asking?.let { command ->
        Question(stringResource(R.string.command_ask, command.name), null, stringResource(R.string.command_run), { asking = null }) { start(command) }
    }
}

@Composable
private fun ThisPc(model: AppModel, link: PcLink, info: PcInfo) {
    val context = LocalContext.current
    val control = model.hub.pcControl
    var power by remember { mutableStateOf(false) }
    Section(R.string.pc_more)
    if (info.locked && "unlock" in info.power) {
        Entry(stringResource(R.string.pc_unlock), stringResource(R.string.pc_unlock_more), Icons.Outlined.LockOpen, onClick = {
            Identity.confirm(context, context.getString(R.string.pc_unlock_who, link.pc.name)) { control.power(link, "unlock") }
        })
    } else {
        Entry(stringResource(R.string.pc_lock), icon = Icons.Outlined.Lock, onClick = { control.power(link, "lock") })
    }
    if (info.power.any { it != "unlock" }) Entry(stringResource(R.string.pc_power), stringResource(R.string.pc_power_more), Icons.Outlined.PowerSettingsNew, onClick = { power = true })
    Entry(
        stringResource(if (info.ringing) R.string.pc_ring_stop else R.string.pc_ring),
        if (info.ringing) null else stringResource(R.string.pc_ring_more), Icons.Outlined.NotificationsActive,
        onClick = { model.hub.pcStatus.ring(link, !info.ringing) },
    )
    if (power) PowerDialog(info, { power = false }) { control.power(link, it) }
}

private val POWER = listOf(
    "screen-off" to R.string.power_screen_off, "sleep" to R.string.power_sleep, "restart" to R.string.power_restart, "shutdown" to R.string.power_shutdown,
)

/** What cannot be taken back asks once more. */
@Composable
private fun PowerDialog(info: PcInfo, close: () -> Unit, act: (String) -> Unit) {
    var sure by remember { mutableStateOf<Pair<String, Int>?>(null) }
    val chosen = sure
    if (chosen != null) {
        Question(stringResource(if (chosen.first == "restart") R.string.power_restart_ask else R.string.power_shutdown_ask), stringResource(R.string.power_ask_more), stringResource(chosen.second), close) { act(chosen.first) }
        return
    }
    AlertDialog(
        onDismissRequest = close,
        confirmButton = { TextButton(close) { Text(stringResource(R.string.cancel)) } },
        title = { Text(stringResource(R.string.pc_power), fontSize = 20.sp) },
        text = {
            Column {
                for ((action, name) in POWER) if (action in info.power) {
                    Text(stringResource(name), color = MaterialTheme.colorScheme.onSurface, fontSize = 17.sp, modifier = Modifier.fillMaxWidth().clickable(role = Role.Button) {
                        if (action == "restart" || action == "shutdown") sure = action to name
                        else {
                            act(action)
                            close()
                        }
                    }.padding(vertical = 14.dp))
                }
            }
        },
    )
}

/** The pointer works, but not the rest: this happens for a moment after connecting, or with an old PC program. */
@Composable
private fun NoChannel(steering: Boolean) {
    var late by remember { mutableStateOf(false) }
    LaunchedEffect(steering) {
        delay(5000)
        late = true
    }
    if (steering && late) Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) { Hint(stringResource(R.string.pc_old)) }
}

@Composable
private fun Share(model: AppModel, link: PcLink) {
    val scope = rememberCoroutineScope()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) scope.launch(Dispatchers.IO) { model.hub.sharing.send(link, model.hub.sharing.openSources(uris)) }
    }
    Section(R.string.pc_share)
    Entry(stringResource(R.string.pc_send_files), stringResource(R.string.pc_send_files_more), Icons.Outlined.UploadFile, onClick = { picker.launch(arrayOf("*/*")) })
    Entry(stringResource(R.string.send_clipboard), stringResource(R.string.send_clipboard_more), Icons.Outlined.ContentPasteGo, onClick = { model.hub.clipboards.send(link) })
    Entry(stringResource(R.string.get_clipboard), stringResource(R.string.get_clipboard_more), Icons.Outlined.ContentPaste, onClick = { model.hub.clipboards.ask(link) })
}

@Composable
private fun Transfers(model: AppModel) {
    val sharing = model.hub.sharing
    val transfers by sharing.transfers.collectAsStateWithLifecycle()
    if (transfers.isEmpty()) return
    var all by remember { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f)) { Section(R.string.transfers) }
        if (transfers.any { it.state != Transfer.State.RUNNING }) {
            TextButton(onClick = sharing::clear, Modifier.padding(top = 14.dp)) { Text(stringResource(R.string.transfers_clear)) }
        }
    }
    val shown = if (all) transfers else transfers.take(3)
    for (transfer in shown) TransferRow(model, transfer)
    if (shown.size < transfers.size) {
        TextButton(onClick = { all = true }) { Text(pluralStringResource(R.plurals.transfers_more, transfers.size - 3, transfers.size - 3)) }
    }
}

@Composable
private fun TransferRow(model: AppModel, transfer: Transfer) {
    val context = LocalContext.current
    val size = Formatter.formatShortFileSize(context, transfer.total)
    val running = transfer.state == Transfer.State.RUNNING
    val detail = when (transfer.state) {
        Transfer.State.RUNNING -> stringResource(R.string.transfer_running, Formatter.formatShortFileSize(context, transfer.done), size)
        Transfer.State.DONE -> stringResource(if (transfer.incoming) R.string.transfer_received else R.string.transfer_sent, size)
        Transfer.State.CANCELLED -> stringResource(R.string.transfer_cancelled)
        Transfer.State.FAILED -> transfer.error.orEmpty()
    }
    // several files that were moved are not in the download folder any more
    val open = if (transfer.incoming && transfer.state == Transfer.State.DONE && (transfer.uri != null || !transfer.moved)) {
        { runCatching { context.startActivity(model.hub.sharing.openIntent(transfer)) }.let { } }
    } else null
    Column(Modifier.fillMaxWidth()) {
        Row(
            (if (open != null) Modifier.clickable(role = Role.Button, onClick = open) else Modifier).fillMaxWidth().heightIn(min = 56.dp).padding(vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.AutoMirrored.Outlined.InsertDriveFile, null, Modifier.size(24.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.size(18.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(transfer.title, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
                Hint(detail)
            }
            if (transfer.movable) TextButton(onClick = { runCatching { context.startActivity(SaveActivity.intent(context, transfer)) } }) { Text(stringResource(R.string.save_to)) }
            if (running) IconButton(onClick = { model.hub.sharing.cancel(transfer.id) }) { Icon(Icons.Outlined.Close, stringResource(R.string.cancel)) }
        }
        if (running) LinearProgressIndicator({ transfer.progress }, Modifier.fillMaxWidth().padding(start = 42.dp, bottom = 8.dp))
    }
}
