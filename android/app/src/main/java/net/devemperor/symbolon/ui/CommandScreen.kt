package net.devemperor.symbolon.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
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
    val name = all[state.pc?.id]?.find { it.id == now.command }?.name.orEmpty()
    val code = now.code
    val stop: @Composable () -> Unit = {
        TextButton(onClick = { model.hub.link(state.pc?.id)?.let(control::stop) }) { Text(stringResource(R.string.command_stop)) }
    }
    // whoever is at the end sees what comes next
    val scroll = rememberScrollState()
    var end by remember { mutableIntStateOf(0) }
    LaunchedEffect(scroll.maxValue) {
        if (scroll.maxValue == Int.MAX_VALUE) return@LaunchedEffect
        if (scroll.value >= end - 60) scroll.scrollTo(scroll.maxValue)
        end = scroll.maxValue
    }
    Page(name, model::back, action = stop.takeIf { code == null }, scroll = scroll) {
        if (now.text.isNotBlank()) SelectionContainer {
            Text(now.text.trimEnd(), Modifier.padding(top = 10.dp), fontFamily = FontFamily.Monospace, fontSize = 13.sp, lineHeight = 18.sp)
        }
        val below = Modifier.padding(vertical = 14.dp)
        when (code) {
            null -> LinearProgressIndicator(below.fillMaxWidth())
            0 -> Hint(stringResource(R.string.command_done), below)
            // a signal has ended it
            -1 -> Hint(stringResource(R.string.command_stopped), below)
            else -> Hint(stringResource(R.string.command_failed, code), below)
        }
    }
}
