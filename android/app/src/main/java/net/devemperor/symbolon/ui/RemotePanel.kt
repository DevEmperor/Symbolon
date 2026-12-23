package net.devemperor.symbolon.ui

import androidx.compose.foundation.background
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.VolumeDown
import androidx.compose.material.icons.automirrored.outlined.VolumeOff
import androidx.compose.material.icons.automirrored.outlined.VolumeUp
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.SkipNext
import androidx.compose.material.icons.outlined.SkipPrevious
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import net.devemperor.symbolon.AppModel
import net.devemperor.symbolon.Keys
import net.devemperor.symbolon.R
import net.devemperor.symbolon.core.Action

/** Slides, music, clipboard. The most used key, "next", is the largest: it has to be found without looking. */
@Composable
fun RemotePanel(model: AppModel, enabled: Boolean) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Heading(R.string.remote_slides)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            BigKey(Modifier.weight(1f), 148.dp, enabled, onClick = { model.press(Keys.PAGE_UP) }) { Label(R.string.remote_previous, 17) }
            BigKey(Modifier.weight(2f), 148.dp, enabled, MaterialTheme.colorScheme.primaryContainer, onClick = { model.press(Keys.PAGE_DOWN) }) {
                Label(R.string.remote_next, 24)
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            BigKey(Modifier.weight(1f), 54.dp, enabled, onClick = { model.press(Keys.F1 + 4) }) { Label(R.string.remote_start) }
            BigKey(Modifier.weight(1f), 54.dp, enabled, onClick = { model.press(Keys.PERIOD) }) { Label(R.string.remote_black) }
            BigKey(Modifier.weight(1f), 54.dp, enabled, onClick = { model.press(Keys.ESC) }) { Label(R.string.remote_end) }
        }
        Heading(R.string.remote_media)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            IconKey(Icons.Outlined.SkipPrevious, R.string.remote_track_previous, enabled) { model.press(Keys.PREVIOUS_TRACK) }
            IconKey(Icons.Outlined.PlayArrow, R.string.remote_play, enabled) { model.press(Keys.PLAY_PAUSE) }
            IconKey(Icons.Outlined.SkipNext, R.string.remote_track_next, enabled) { model.press(Keys.NEXT_TRACK) }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            IconKey(Icons.AutoMirrored.Outlined.VolumeDown, R.string.remote_volume_down, enabled) { model.press(Keys.VOLUME_DOWN) }
            IconKey(Icons.AutoMirrored.Outlined.VolumeOff, R.string.remote_mute, enabled) { model.press(Keys.MUTE) }
            IconKey(Icons.AutoMirrored.Outlined.VolumeUp, R.string.remote_volume_up, enabled) { model.press(Keys.VOLUME_UP) }
        }
        Heading(R.string.remote_clipboard)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            BigKey(Modifier.weight(1f), 54.dp, enabled, onClick = model::sendClipboard) { Label(R.string.remote_clipboard_send) }
            BigKey(Modifier.weight(1f), 54.dp, enabled, onClick = model.link::requestClipboard) { Label(R.string.remote_clipboard_get) }
        }
        BigKey(Modifier.fillMaxWidth().padding(top = 10.dp), 54.dp, enabled, onClick = { model.link.action(Action.LOCK) }) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.Lock, null, Modifier.size(20.dp))
                Spacer(Modifier.size(8.dp))
                Label(R.string.remote_lock)
            }
        }
        Spacer(Modifier.height(4.dp))
    }
}

@Composable
private fun Heading(text: Int) = Text(stringResource(text), color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 14.sp,
    modifier = Modifier.padding(start = 8.dp, top = 8.dp))

@Composable
private fun Label(text: Int, size: Int = 15) = Text(stringResource(text), fontSize = size.sp, textAlign = TextAlign.Center,
    fontWeight = if (size > 15) FontWeight.SemiBold else FontWeight.Normal)

@Composable
private fun androidx.compose.foundation.layout.RowScope.IconKey(icon: ImageVector, name: Int, enabled: Boolean, onClick: () -> Unit) =
    BigKey(Modifier.weight(1f), 60.dp, enabled, onClick = onClick) { Icon(icon, stringResource(name), Modifier.size(28.dp)) }

@Composable
private fun BigKey(
    modifier: Modifier, height: Dp, enabled: Boolean, colour: Color = MaterialTheme.colorScheme.surfaceVariant,
    onClick: () -> Unit, content: @Composable () -> Unit,
) {
    val haptics = LocalHapticFeedback.current
    Box(
        modifier.heightIn(min = height).clip(RoundedCornerShape(18.dp)).background(colour)
            .clickable(enabled, role = Role.Button) {
                haptics.performHapticFeedback(HapticFeedbackType.ContextClick)
                onClick()
            }.padding(8.dp),
        contentAlignment = Alignment.Center,
    ) { content() }
}
