package net.devemperor.symbolon.ui

import android.content.Intent
import android.net.Uri
import android.text.format.DateUtils
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.VolumeDown
import androidx.compose.material.icons.automirrored.outlined.VolumeOff
import androidx.compose.material.icons.automirrored.outlined.VolumeUp
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.MicOff
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.SkipNext
import androidx.compose.material.icons.outlined.SkipPrevious
import androidx.compose.material.icons.outlined.Speaker
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import net.devemperor.symbolon.AppModel
import net.devemperor.symbolon.Keys
import net.devemperor.symbolon.PcLink
import net.devemperor.symbolon.R
import net.devemperor.symbolon.features.Media
import net.devemperor.symbolon.features.Player
import net.devemperor.symbolon.features.Sound

/** Music and video of the PC: what plays, and the volume. Without a player only the media keys are left. */
@Composable
fun MediaPanel(model: AppModel, link: PcLink?, enabled: Boolean) {
    val media = model.hub.media
    val everywhere by media.players.collectAsStateWithLifecycle()
    val sounds by media.sound.collectAsStateWithLifecycle()
    val players = everywhere[link?.id].orEmpty()
    var chosen by rememberSaveable { mutableStateOf<String?>(null) }
    val player = players.find { it.id == chosen } ?: players.find { it.playing } ?: players.firstOrNull()

    if (link != null && player != null) {
        NowPlaying(media, link, player, players) { chosen = it }
        Position(media, link, player)
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        fun act(action: String, key: Int) = if (link != null && player != null) media.control(link, player, action) else model.press(key)
        IconKey(Icons.Outlined.SkipPrevious, R.string.remote_track_previous, enabled && player?.canPrevious != false) { act("previous", Keys.PREVIOUS_TRACK) }
        if (player == null) IconKey(Icons.Outlined.PlayArrow, R.string.remote_play_pause, enabled) { act("play-pause", Keys.PLAY_PAUSE) }
        else IconKey(if (player.playing) Icons.Outlined.Pause else Icons.Outlined.PlayArrow, if (player.playing) R.string.remote_pause else R.string.remote_play, enabled) { act("play-pause", Keys.PLAY_PAUSE) }
        IconKey(Icons.Outlined.SkipNext, R.string.remote_track_next, enabled && player?.canNext != false) { act("next", Keys.NEXT_TRACK) }
    }
    val sound = sounds[link?.id]
    if (link != null && sound?.output != null) Volume(media, link, sound)
    else Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        IconKey(Icons.AutoMirrored.Outlined.VolumeDown, R.string.remote_volume_down, enabled) { model.press(Keys.VOLUME_DOWN) }
        IconKey(Icons.AutoMirrored.Outlined.VolumeOff, R.string.remote_mute, enabled) { model.press(Keys.MUTE) }
        IconKey(Icons.AutoMirrored.Outlined.VolumeUp, R.string.remote_volume_up, enabled) { model.press(Keys.VOLUME_UP) }
    }
}

@Composable
private fun NowPlaying(media: Media, link: PcLink, player: Player, all: List<Player>, choose: (String) -> Unit) {
    val context = LocalContext.current
    val covers by media.covers.collectAsStateWithLifecycle()
    Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(start = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        covers[player.art]?.let { cover ->
            Image(cover.asImageBitmap(), null, Modifier.size(64.dp).clip(RoundedCornerShape(10.dp)), contentScale = ContentScale.Crop)
            Spacer(Modifier.size(14.dp))
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(player.title.ifEmpty { player.name }, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, lineHeight = 22.sp, overflow = TextOverflow.Ellipsis)
            val detail = player.artist.ifEmpty { player.album }.ifEmpty { if (player.title.isEmpty()) "" else player.name }
            if (detail.isNotEmpty()) Text(detail, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        // a player may also name a file of the PC, which nothing here can open
        val address = player.url?.takeIf { it.startsWith("https://", true) || it.startsWith("http://", true) }
        if (all.size > 1 || address != null) {
            var open by remember { mutableStateOf(false) }
            Box {
                IconButton(onClick = { open = true }) { Icon(Icons.Outlined.MoreVert, stringResource(R.string.more)) }
                DropdownMenu(open, { open = false }) {
                    address?.let { url ->
                        DropdownMenuItem({ Text(stringResource(R.string.remote_continue)) }, {
                            open = false
                            if (player.playing) media.control(link, player, "play-pause")
                            runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(at(url, player.now)))) }
                        })
                    }
                    if (all.size > 1) for (other in all) DropdownMenuItem(
                        { Text(if (other.title.isEmpty()) other.name else "${other.name}: ${other.title}", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        { open = false; choose(other.id) },
                        trailingIcon = if (other.id == player.id) ({ Icon(Icons.Outlined.Check, null) }) else null,
                    )
                }
            }
        }
    }
}

/** Where the video was on the PC, for the pages that understand it. */
private fun at(url: String, position: Long): String {
    val seconds = position / 1000
    if (seconds < 5) return url
    return when {
        Regex("youtube\\.com/watch|youtu\\.be/").containsMatchIn(url) -> url.replace(Regex("([?&])t=[^&]*&?"), "$1").trimEnd('?', '&').let { it + (if ('?' in it) "&" else "?") + "t=${seconds}s" }
        "vimeo.com/" in url && '#' !in url -> "$url#t=${seconds}s"
        else -> url
    }
}

@Composable
private fun Position(media: Media, link: PcLink, player: Player) {
    if (player.length <= 0) return
    var now by remember(player) { mutableLongStateOf(player.now) }
    var dragged by remember(player.id) { mutableStateOf<Float?>(null) }
    LaunchedEffect(player) {
        while (player.playing) {
            delay(500)
            now = player.now
        }
    }
    val name = stringResource(R.string.remote_position)
    Column(Modifier.padding(horizontal = 8.dp)) {
        ThinSlider(
            dragged ?: (now.toFloat() / player.length).coerceIn(0f, 1f), { dragged = it }, Modifier.semantics { contentDescription = name }, enabled = player.canSeek,
            onFinished = {
                dragged?.let {
                    now = (it * player.length).toLong()
                    media.control(link, player, "position", now)
                }
                dragged = null
            },
        )
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
            Hint(DateUtils.formatElapsedTime((dragged?.let { (it * player.length).toLong() } ?: now) / 1000))
            Hint(DateUtils.formatElapsedTime(player.length / 1000))
        }
    }
}

@Composable
private fun Volume(media: Media, link: PcLink, sound: Sound) {
    val output = sound.output ?: return
    val name = stringResource(R.string.remote_volume)
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = { media.setVolume(link, output, muted = !output.muted) }) {
            if (output.muted) Icon(Icons.AutoMirrored.Outlined.VolumeOff, stringResource(R.string.remote_unmute), tint = MaterialTheme.colorScheme.primary)
            else Icon(Icons.AutoMirrored.Outlined.VolumeUp, stringResource(R.string.remote_mute))
        }
        // some speakers are set louder than 100 %: the slider then ends there
        val most = maxOf(100, output.volume).toFloat()
        ThinSlider(output.volume.toFloat(), { media.setVolume(link, output, volume = it.toInt()) }, Modifier.weight(1f).semantics { contentDescription = name }, 0f..most)
        Text(stringResource(R.string.percent, output.volume), Modifier.padding(start = 10.dp).widthIn(min = 42.dp), color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 14.sp, maxLines = 1)
        if (sound.outputs.size > 1 || sound.microphone != null) {
            var open by remember { mutableStateOf(false) }
            Box {
                IconButton(onClick = { open = true }) { Icon(Icons.Outlined.Speaker, stringResource(R.string.remote_outputs)) }
                DropdownMenu(open, { open = false }) {
                    for (other in sound.outputs) DropdownMenuItem(
                        { Text(other.name, maxLines = 2, overflow = TextOverflow.Ellipsis) }, { open = false; media.choose(link, other) },
                        trailingIcon = if (other.id == output.id) ({ Icon(Icons.Outlined.Check, null) }) else null,
                    )
                    sound.microphone?.let { muted ->
                        DropdownMenuItem(
                            { Text(stringResource(if (muted) R.string.remote_microphone_on else R.string.remote_microphone_off)) },
                            { open = false; media.muteMicrophone(link, !muted) }, leadingIcon = { Icon(Icons.Outlined.MicOff, null) },
                        )
                    }
                }
            }
        }
    }
}
