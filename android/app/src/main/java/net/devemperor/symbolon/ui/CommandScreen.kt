package net.devemperor.symbolon.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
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
    Page(name, model::back) {
        val code = now.code
        if (code == null) {
            LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical = 8.dp))
            TextButton(onClick = { model.hub.link(state.pc?.id)?.let(control::stop) }) { Text(stringResource(R.string.command_stop)) }
        } else {
            Hint(if (code == 0) stringResource(R.string.command_done) else stringResource(R.string.command_failed, code), Modifier.padding(vertical = 8.dp))
        }
        if (now.text.isNotBlank()) SelectionContainer {
            Text(now.text.trimEnd(), Modifier.padding(top = 8.dp), fontFamily = FontFamily.Monospace, fontSize = 13.sp, lineHeight = 18.sp)
        }
    }
}
