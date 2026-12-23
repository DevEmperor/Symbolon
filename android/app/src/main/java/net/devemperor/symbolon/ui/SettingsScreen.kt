package net.devemperor.symbolon.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.log2
import kotlin.math.pow
import net.devemperor.symbolon.AppModel
import net.devemperor.symbolon.BuildConfig
import net.devemperor.symbolon.R
import net.devemperor.symbolon.Screen
import net.devemperor.symbolon.UiState

@Composable
fun SettingsScreen(model: AppModel, state: UiState) {
    val s = state.settings
    Column(Modifier.fillMaxSize().safeDrawingPadding()) {
        Row(Modifier.padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { model.show(Screen.CONTROL) }) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, stringResource(R.string.pair_back)) }
            Text(stringResource(R.string.settings), fontSize = 20.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 6.dp))
        }
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 22.dp)) {
            Section(R.string.set_pointer)
            Speed(R.string.set_pointer_speed, s.pointerSpeed) { model.change(s.copy(pointerSpeed = it)) }
            Choice(R.string.set_tap, null, s.tapToClick) { model.change(s.copy(tapToClick = it)) }

            Section(R.string.set_air)
            Speed(R.string.set_air_speed, s.airSpeed) { model.change(s.copy(airSpeed = it)) }
            Level(R.string.set_air_calm, R.string.set_air_calm_more, s.airCalm, 0f..1f) { model.change(s.copy(airCalm = it)) }
            Choice(R.string.set_air_always, R.string.set_air_always_more, s.airAlways) { model.change(s.copy(airAlways = it)) }

            Section(R.string.set_scroll)
            Speed(R.string.set_scroll_speed, s.scrollSpeed) { model.change(s.copy(scrollSpeed = it)) }
            Choice(R.string.set_scroll_natural, null, s.scrollNatural) { model.change(s.copy(scrollNatural = it)) }

            Section(R.string.set_general)
            Choice(R.string.set_volume_keys, R.string.set_volume_keys_more, s.volumeKeys) { model.change(s.copy(volumeKeys = it)) }
            Choice(R.string.set_haptics, null, s.haptics) { model.change(s.copy(haptics = it)) }
            Column(Modifier.fillMaxWidth().clickable(role = Role.Button) { model.choosePc() }.padding(vertical = 12.dp)) {
                Text(stringResource(R.string.set_pc_change), fontSize = 16.sp)
                Hint(state.pc?.let { "${it.name}, ${it.address}" }.orEmpty())
            }

            Section(R.string.set_gestures)
            for ((gesture, effect) in GESTURES) {
                Row(Modifier.fillMaxWidth().padding(vertical = 7.dp)) {
                    Text(stringResource(gesture), Modifier.weight(1.2f).padding(end = 12.dp), color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 15.sp)
                    Text(stringResource(effect), Modifier.weight(1f), fontSize = 15.sp)
                }
            }
            Spacer(Modifier.height(20.dp))
            Hint("Symbolon ${BuildConfig.VERSION_NAME}")
            Spacer(Modifier.height(24.dp))
        }
    }
}

private val GESTURES = listOf(
    R.string.gesture_move to R.string.gesture_move_does,
    R.string.gesture_tap to R.string.gesture_tap_does,
    R.string.gesture_drag to R.string.gesture_drag_does,
    R.string.gesture_two_tap to R.string.gesture_two_tap_does,
    R.string.gesture_two to R.string.gesture_two_does,
    R.string.gesture_pinch to R.string.gesture_pinch_does,
    R.string.gesture_three_tap to R.string.gesture_three_tap_does,
    R.string.gesture_three_side to R.string.gesture_three_side_does,
    R.string.gesture_three_up to R.string.gesture_three_up_does,
)

@Composable
private fun Section(title: Int) = Text(stringResource(title), color = MaterialTheme.colorScheme.primary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
    modifier = Modifier.padding(top = 24.dp, bottom = 6.dp))

@Composable
private fun Hint(text: String) = Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 14.sp, lineHeight = 19.sp)

/** From a third to three times the normal speed; the middle of the slider is the normal one. */
@Composable
private fun Speed(title: Int, value: Float, onChange: (Float) -> Unit) =
    Level(title, null, log2(value), -1.585f..1.585f) { onChange(2f.pow(if (it in -0.08f..0.08f) 0f else it)) }

@Composable
private fun Level(title: Int, more: Int?, value: Float, range: ClosedFloatingPointRange<Float>, onChange: (Float) -> Unit) {
    val name = stringResource(title)
    Column(Modifier.padding(top = 10.dp)) {
        Text(name, fontSize = 16.sp)
        if (more != null) Hint(stringResource(more))
        Slider(value, onChange, Modifier.semantics { contentDescription = name }, valueRange = range)
    }
}

@Composable
private fun Choice(title: Int, more: Int?, value: Boolean, onChange: (Boolean) -> Unit) = Row(
    Modifier.fillMaxWidth().toggleable(value, role = Role.Switch, onValueChange = onChange).heightIn(min = 56.dp).padding(vertical = 8.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    Column(Modifier.weight(1f)) {
        Text(stringResource(title), fontSize = 16.sp)
        if (more != null) Hint(stringResource(more))
    }
    Spacer(Modifier.size(14.dp))
    Switch(value, null)
}
