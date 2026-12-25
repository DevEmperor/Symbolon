package net.devemperor.symbolon.ui

import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.text.format.DateUtils
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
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
import net.devemperor.symbolon.features.Program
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
    val sound = sounds[link?.id]
    fun act(action: String, key: Int) = if (link != null && player != null) media.control(link, player, action) else model.press(key)

    if (link != null && player != null) Column(Modifier.fillMaxWidth().background(colours.pc, RoundedCornerShape(24.dp)).padding(16.dp)) {
        NowPlaying(media, link, player, players) { chosen = it }
        Position(media, link, player)
        // five of them need 276 dp, which narrow phones just have
        val gap = if (player.canSeek) Arrangement.SpaceBetween else Arrangement.spacedBy(18.dp, Alignment.CenterHorizontally)
        Row(Modifier.align(Alignment.CenterHorizontally).widthIn(max = 340.dp).fillMaxWidth().padding(vertical = 2.dp), gap, Alignment.CenterVertically) {
            val side = if (player.canSeek) 48.dp else 56.dp
            IconAction(R.drawable.ic_previous, stringResource(R.string.remote_track_previous), Modifier.size(side), colours.pcMark, enabled && player.canPrevious) { act("previous", Keys.PREVIOUS_TRACK) }
            if (player.canSeek) SkipAction(media, link, player, false, colours.pcMark, Modifier.size(56.dp), 32.dp, enabled)
            Box(Modifier.size(68.dp).press(CircleShape, enabled) { act("play-pause", Keys.PLAY_PAUSE) }.background(colours.pcTile), Alignment.Center) {
                Ic(if (player.playing) R.drawable.ic_pause else R.drawable.ic_play, stringResource(if (player.playing) R.string.remote_pause else R.string.remote_play), size = 34.dp, tint = colours.pcMark)
            }
            if (player.canSeek) SkipAction(media, link, player, true, colours.pcMark, Modifier.size(56.dp), 32.dp, enabled)
            IconAction(R.drawable.ic_next, stringResource(R.string.remote_track_next), Modifier.size(side), colours.pcMark, enabled && player.canNext) { act("next", Keys.NEXT_TRACK) }
        }
        if (sound?.output != null) Volume(media, link, sound)
    } else {
        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Max), Arrangement.spacedBy(8.dp)) {
            IconKey(R.drawable.ic_previous, R.string.remote_track_previous, enabled) { act("previous", Keys.PREVIOUS_TRACK) }
            IconKey(R.drawable.ic_play, R.string.remote_play_pause, enabled) { act("play-pause", Keys.PLAY_PAUSE) }
            IconKey(R.drawable.ic_next, R.string.remote_track_next, enabled) { act("next", Keys.NEXT_TRACK) }
        }
        if (link != null && sound?.output != null) Box(Modifier.background(colours.pc, RoundedCornerShape(18.dp)).padding(horizontal = 8.dp, vertical = 5.dp)) { Column { Volume(media, link, sound) } }
    }
    if (link == null || sound?.output == null) Row(Modifier.fillMaxWidth().height(IntrinsicSize.Max), Arrangement.spacedBy(8.dp)) {
        IconKey(R.drawable.ic_quieter, R.string.remote_volume_down, enabled) { model.press(Keys.VOLUME_DOWN) }
        IconKey(R.drawable.ic_muted, R.string.remote_mute, enabled) { model.press(Keys.MUTE) }
        IconKey(R.drawable.ic_louder, R.string.remote_volume_up, enabled) { model.press(Keys.VOLUME_UP) }
    }
}

/** 10 seconds back or [forward]. */
@Composable
fun SkipAction(media: Media, link: PcLink, player: Player, forward: Boolean, tint: Color, modifier: Modifier = Modifier, symbol: Dp = 28.dp, enabled: Boolean = true, done: () -> Unit = {}) =
    IconAction(if (forward) R.drawable.ic_forward_10 else R.drawable.ic_back_10, stringResource(if (forward) R.string.remote_forward_10 else R.string.remote_back_10), modifier, tint, enabled, symbol) {
        media.skip(link, player, forward)
        done()
    }

@Composable
private fun NowPlaying(media: Media, link: PcLink, player: Player, all: List<Player>, choose: (String) -> Unit) {
    val context = LocalContext.current
    val covers by media.covers.collectAsStateWithLifecycle()
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        val cover = covers[player.art]
        if (cover != null) Image(cover.asImageBitmap(), null, Modifier.size(92.dp).clip(RoundedCornerShape(16.dp)), contentScale = ContentScale.Crop)
        else Box(Modifier.size(92.dp).background(colours.pcTile, RoundedCornerShape(16.dp)), Alignment.Center) { Ic(R.drawable.ic_music, null, size = 38.dp, tint = colours.pcMark) }
        Column(Modifier.weight(1f).padding(start = 16.dp), Arrangement.spacedBy(3.dp)) {
            Text(player.title.ifEmpty { player.name }, fontSize = 19.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, lineHeight = 24.sp, overflow = TextOverflow.Ellipsis)
            val detail = player.artist.ifEmpty { player.album }.ifEmpty { if (player.title.isEmpty()) "" else player.name }
            if (detail.isNotEmpty()) Text(detail, color = colours.dim, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        // a player may also name a file of the PC, which nothing here can open
        val address = player.url?.takeIf { it.startsWith("https://", true) || it.startsWith("http://", true) }
        if (all.size > 1 || address != null) {
            var open by remember { mutableStateOf(false) }
            Box(Modifier.align(Alignment.Top)) {
                IconAction(R.drawable.ic_more, stringResource(R.string.more)) { open = true }
                Menu(open, { open = false }) {
                    address?.let { url ->
                        MenuItem(stringResource(R.string.remote_continue), R.drawable.ic_phone) {
                            open = false
                            if (player.playing) media.control(link, player, "play-pause")
                            runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(at(url, player.now)))) }
                        }
                    }
                    if (all.size > 1) for (other in all) MenuItem(if (other.title.isEmpty()) other.name else "${other.name}: ${other.title}", R.drawable.ic_music, other.id == player.id) {
                        open = false
                        choose(other.id)
                    }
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
    Column(Modifier.padding(top = 6.dp)) {
        ThinSlider(
            dragged ?: (now.toFloat() / player.length).coerceIn(0f, 1f), { dragged = it }, Modifier.semantics { contentDescription = name }, enabled = player.canSeek, filled = colours.pcMark,
            onFinished = {
                dragged?.let {
                    now = (it * player.length).toLong()
                    media.control(link, player, "position", now)
                }
                dragged = null
            },
        )
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
            for (time in listOf(dragged?.let { (it * player.length).toLong() } ?: now, player.length)) Text(DateUtils.formatElapsedTime(time / 1000), color = colours.dim, fontSize = 14.sp, style = tabular)
        }
    }
}

@Composable
private fun Volume(media: Media, link: PcLink, sound: Sound) {
    val output = sound.output ?: return
    val name = stringResource(R.string.remote_volume)
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        IconAction(if (output.muted) R.drawable.ic_muted else R.drawable.ic_volume, stringResource(if (output.muted) R.string.remote_unmute else R.string.remote_mute), tint = if (output.muted) colours.accent else colours.pcMark) {
            media.setVolume(link, output, muted = !output.muted)
        }
        // some speakers are set louder than 100 %: the slider then ends there
        val most = maxOf(100, output.volume).toFloat()
        ThinSlider(output.volume.toFloat(), { media.setVolume(link, output, volume = it.toInt()) }, Modifier.weight(1f).padding(horizontal = 4.dp).semantics { contentDescription = name }, 0f..most, filled = colours.pcMark)
        Text(stringResource(R.string.percent, output.volume), Modifier.widthIn(min = 46.dp), color = colours.dim, fontSize = 14.sp, maxLines = 1, style = tabular, textAlign = TextAlign.End)
        if (sound.outputs.size > 1 || sound.microphone != null) {
            var open by remember { mutableStateOf(false) }
            Box {
                IconAction(R.drawable.ic_speaker, stringResource(R.string.remote_outputs), tint = colours.pcMark) { open = true }
                Menu(open, { open = false }) {
                    for (other in sound.outputs) MenuItem(other.name, R.drawable.ic_speaker, other.id == output.id) { open = false; media.choose(link, other) }
                    sound.microphone?.let { muted ->
                        MenuItem(stringResource(if (muted) R.string.remote_microphone_on else R.string.remote_microphone_off), if (muted) R.drawable.ic_mic else R.drawable.ic_mic_off) { open = false; media.muteMicrophone(link, !muted) }
                    }
                }
            }
        } else Spacer(Modifier.size(10.dp))
    }
    if (sound.programs.isNotEmpty()) Programs(media, link, sound.programs)
}

/** The volume of each program of the PC, which most people need only now and then. */
@Composable
private fun Programs(media: Media, link: PcLink, programs: List<Program>) {
    val icons by media.icons.collectAsStateWithLifecycle()
    var open by rememberSaveable { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().animateContentSize()) {
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).press(RoundedCornerShape(14.dp)) { open = !open }.padding(horizontal = 11.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
            Text(stringResource(R.string.remote_programs), Modifier.weight(1f), fontSize = 15.sp, fontWeight = FontWeight.Medium)
            // who can be found in there
            if (!open) for (icon in programs.mapNotNull { icons[it.id] }.take(4)) ProgramIcon(icon, 24)
            Ic(if (open) R.drawable.ic_up else R.drawable.ic_down, null, Modifier.padding(start = 4.dp), 18.dp, colours.pcMark)
        }
        if (open) for (program in programs) {
            val name = stringResource(R.string.remote_program_volume, program.name)
            Row(Modifier.fillMaxWidth().padding(bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                val word = stringResource(if (program.muted) R.string.remote_program_unmute else R.string.remote_program_mute, program.name)
                Named(word) {
                    Box(Modifier.size(48.dp).press(CircleShape) { media.setVolume(link, program, muted = !program.muted) }.semantics { contentDescription = word }, Alignment.Center) {
                        val icon = icons[program.id]
                        if (icon != null || !program.muted) Box(Modifier.alpha(if (program.muted) 0.35f else 1f)) { ProgramIcon(icon, 30) }
                        if (program.muted) Ic(R.drawable.ic_muted, null, size = 24.dp, tint = colours.accent)
                    }
                }
                Column(Modifier.weight(1f).padding(horizontal = 4.dp)) {
                    Text(program.name, Modifier.padding(top = 4.dp), color = colours.dim, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    val most = maxOf(100, program.volume).toFloat()
                    ThinSlider(program.volume.toFloat(), { media.setVolume(link, program, volume = it.toInt()) }, Modifier.height(36.dp).semantics { contentDescription = name }, 0f..most, filled = colours.pcMark)
                }
                Text(stringResource(R.string.percent, program.volume), Modifier.widthIn(min = 46.dp).padding(end = 10.dp), color = colours.dim, fontSize = 14.sp, maxLines = 1, style = tabular, textAlign = TextAlign.End)
            }
        }
    }
}

@Composable
private fun ProgramIcon(icon: Bitmap?, size: Int) {
    if (icon != null) Image(icon.asImageBitmap(), null, Modifier.size(size.dp))
    else Ic(R.drawable.ic_music, null, size = (size - 4).dp, tint = colours.pcMark)
}
