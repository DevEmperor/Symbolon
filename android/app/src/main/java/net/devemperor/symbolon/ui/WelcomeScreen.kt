package net.devemperor.symbolon.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import net.devemperor.symbolon.AppModel
import net.devemperor.symbolon.Appearance
import net.devemperor.symbolon.R
import net.devemperor.symbolon.Screen
import net.devemperor.symbolon.Tab
import net.devemperor.symbolon.UiState
import net.devemperor.symbolon.core.Seam
import net.devemperor.symbolon.net.fromHex

/** After the first PC has been paired: the two halves come together, and the user chooses how they look. */
@Composable
fun HelloScreen(model: AppModel, state: UiState) {
    val pc = state.pc ?: return
    var joined by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay(450)
        joined = true
    }
    val token = @Composable { modifier: Modifier ->
        Joint(
            remember(pc.key) { Seam.of(pc.key.fromHex()) }, joined, modifier, firstColour = colours.pc,
            first = { Half(R.drawable.ic_monitor, pc.name, stringResource(R.string.hello_pc), true) },
            second = { Half(R.drawable.ic_phone, model.hub.phoneName, stringResource(R.string.connect_this_phone), false) },
        )
    }
    val side = isLandscape()
    Page(
        stringResource(R.string.hello_title), null, buttons = { MainButton(stringResource(R.string.permissions_go_on)) { model.introduce() } },
        // as high as the names need it, which is more with a large font
        picture = if (side) ({ Box(it) { token(Modifier.fillMaxWidth()) } }) else null,
    ) {
        if (!side) token(Modifier.fillMaxWidth())
        Section(R.string.hello_look)
        Joined(
            listOf(
                Triple(Appearance.SYSTEM, stringResource(R.string.look_system), R.drawable.ic_phone), Triple(Appearance.LIGHT, stringResource(R.string.look_light), R.drawable.ic_sun),
                Triple(Appearance.DARK, stringResource(R.string.look_dark), R.drawable.ic_moon),
            ), state.settings.appearance, Modifier.fillMaxWidth(), colours.card,
        ) { value -> model.change { it.copy(appearance = value) } }
        Spacer(Modifier.height(14.dp))
        ThemeChoice(state.settings.theme) { id -> model.change { it.copy(theme = id) } }
    }
}

@Composable
private fun Half(icon: Int, name: String, more: String, pc: Boolean) =
    Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 22.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
        Ic(icon, null, size = 34.dp, tint = if (pc) colours.pcMark else colours.phoneMark)
        Column {
            Text(name, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Hint(more)
        }
    }

/** The last page of the introduction: something to do at once. */
@Composable
fun TryScreen(model: AppModel, state: UiState) {
    Page(stringResource(R.string.try_title), null, buttons = { MainButton(stringResource(R.string.try_home)) { model.open(Tab.HOME) } }) {
        Hint(stringResource(R.string.try_more, state.pc?.name.orEmpty()), Modifier.padding(start = 4.dp, end = 4.dp, bottom = 16.dp))
        BoxWithConstraints {
            val columns = (maxWidth / 165.dp).toInt().coerceIn(2, 3)
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Cells(listOf(
                    First(R.drawable.ic_touchpad, Hue.BLUE, R.string.try_touchpad, R.string.try_touchpad_more) { model.open(Tab.TOUCHPAD) },
                    First(R.drawable.ic_monitor, Hue.VIOLET, R.string.try_screen, R.string.try_screen_more) { model.show(Screen.PC_SCREEN) },
                    First(R.drawable.ic_music, Hue.ROSE, R.string.try_music, R.string.try_music_more) { model.open(Tab.REMOTE) },
                    First(R.drawable.ic_folder, Hue.PETROL, R.string.try_files, R.string.try_files_more) { model.open(Tab.FILES) },
                    First(R.drawable.ic_scan, Hue.AMBER, R.string.scan, R.string.scan_more) { model.show(Screen.SCAN) },
                    First(R.drawable.ic_grid, Hue.MOSS, R.string.try_all, R.string.try_all_more) { model.open(Tab.MORE) },
                ), columns) { thing, modifier -> ToolCard(thing.icon, thing.hue, thing.title, thing.more, true, modifier, thing.go) }
            }
        }
    }
}

private class First(val icon: Int, val hue: Hue, val title: Int, val more: Int, val go: () -> Unit)
