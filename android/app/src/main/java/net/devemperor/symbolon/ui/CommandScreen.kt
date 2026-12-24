package net.devemperor.symbolon.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import net.devemperor.symbolon.AppModel
import net.devemperor.symbolon.R
import net.devemperor.symbolon.UiState

/** What a command on the PC writes. */
@Composable
fun CommandScreen(model: AppModel, state: UiState) {
    val control = model.hub.pcControl
    val run by control.run.collectAsStateWithLifecycle()
    val all by control.commands.collectAsStateWithLifecycle()
    val now = run ?: return
    val command = all[state.pc?.id]?.find { it.id == now.command }
    val code = now.code
    val stop: @Composable () -> Unit = {
        QuietButton(stringResource(R.string.command_stop), Modifier.padding(end = 12.dp), R.drawable.ic_stop, ground = colours.key) { model.hub.link(state.pc?.id)?.let(control::stop) }
    }
    // whoever is at the end sees what comes next
    val scroll = rememberScrollState()
    var end by remember { mutableIntStateOf(0) }
    LaunchedEffect(scroll.maxValue) {
        if (scroll.maxValue == Int.MAX_VALUE) return@LaunchedEffect
        if (scroll.value >= end - 60) scroll.scrollTo(scroll.maxValue)
        end = scroll.maxValue
    }
    Page(command?.name.orEmpty(), model::back, action = stop.takeIf { code == null }, scroll = scroll) {
        Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(start = 4.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            when (code) {
                null -> Box(Modifier.size(40.dp), Alignment.Center) { CircularProgressIndicator(Modifier.size(30.dp), colours.accent, 3.dp, colours.tile) }
                0 -> Plate(R.drawable.ic_check)
                // a signal has ended it
                -1 -> Plate(R.drawable.ic_stop, tint = colours.warn)
                else -> Plate(R.drawable.ic_warning, tint = colours.warn)
            }
            Text(
                when (code) {
                    null -> stringResource(R.string.command_runs)
                    0 -> stringResource(R.string.command_done)
                    -1 -> stringResource(R.string.command_stopped)
                    else -> stringResource(R.string.command_failed, code)
                }, Modifier.padding(start = 14.dp), fontSize = 17.sp, fontWeight = FontWeight.Medium,
            )
        }
        // looks like a terminal in any theme
        if (now.text.isNotBlank()) SelectionContainer(Modifier.fillMaxWidth().background(Color(Palette.TERMINAL_GROUND), RoundedCornerShape(16.dp)).padding(14.dp)) {
            Text(now.text.trimEnd(), color = Color(Palette.TERMINAL_TEXT), fontFamily = FontFamily.Monospace, fontSize = 13.sp, lineHeight = 18.sp)
        }
    }
}
