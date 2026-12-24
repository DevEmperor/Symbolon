package net.devemperor.symbolon.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import net.devemperor.symbolon.R
import net.devemperor.symbolon.features.PcCommand

/** The signs a command can have on the PC, by their names there. */
private val COMMAND_ICONS = mapOf(
    "command" to R.drawable.ic_command, "terminal" to R.drawable.ic_terminal, "power" to R.drawable.ic_power, "lock" to R.drawable.ic_lock, "moon" to R.drawable.ic_moon,
    "sun" to R.drawable.ic_sun, "music" to R.drawable.ic_music, "volume" to R.drawable.ic_volume, "muted" to R.drawable.ic_muted, "mic" to R.drawable.ic_mic,
    "monitor" to R.drawable.ic_monitor, "camera" to R.drawable.ic_camera, "home" to R.drawable.ic_home, "folder" to R.drawable.ic_folder, "file" to R.drawable.ic_file,
    "archive" to R.drawable.ic_archive, "photos" to R.drawable.ic_photos, "globe" to R.drawable.ic_globe, "wifi" to R.drawable.ic_wifi, "bluetooth" to R.drawable.ic_bluetooth,
    "sync" to R.drawable.ic_sync, "calendar" to R.drawable.ic_calendar, "clock" to R.drawable.ic_clock, "alarm" to R.drawable.ic_alarm, "message" to R.drawable.ic_message,
    "bolt" to R.drawable.ic_bolt, "torch" to R.drawable.ic_torch, "game" to R.drawable.ic_game, "keyboard" to R.drawable.ic_keyboard, "star" to R.drawable.ic_star,
    "wand" to R.drawable.ic_wand, "play" to R.drawable.ic_play, "search" to R.drawable.ic_search, "previous" to R.drawable.ic_previous, "next" to R.drawable.ic_next,
    "mic-off" to R.drawable.ic_mic_off, "headphones" to R.drawable.ic_headphones, "video" to R.drawable.ic_video, "record" to R.drawable.ic_record, "plus" to R.drawable.ic_plus,
    "minus" to R.drawable.ic_minus, "grid" to R.drawable.ic_grid, "crop" to R.drawable.ic_crop, "copy" to R.drawable.ic_copy, "text" to R.drawable.ic_text, "call" to R.drawable.ic_call,
    "bell" to R.drawable.ic_bell, "pen" to R.drawable.ic_pen, "location" to R.drawable.ic_location, "eye-off" to R.drawable.ic_eye_off, "left" to R.drawable.ic_left, "forward" to R.drawable.ic_forward,
)

fun iconOf(name: String) = COMMAND_ICONS[name] ?: R.drawable.ic_command
val PcCommand.hue get() = Hue.of(colour)

/** How a file is drawn, by its ending. The PC has the same list. */
private class Kind(val icon: Int, val hue: Hue, ends: String) {
    val ends = ends.split(' ').toSet()
}

private val KINDS = listOf(
    Kind(R.drawable.ic_image, Hue.BLUE, "jpg jpeg png gif webp heic avif bmp svg raw dng"), Kind(R.drawable.ic_video, Hue.VIOLET, "mp4 mkv webm mov avi 3gp"),
    Kind(R.drawable.ic_music, Hue.VIOLET, "mp3 ogg opus flac m4a wav aac mid"), Kind(R.drawable.ic_text, Hue.PETROL, "txt md doc docx odt rtf csv xls xlsx ods html epub"),
    Kind(R.drawable.ic_file, Hue.ROSE, "pdf ps ppt pptx odp"), Kind(R.drawable.ic_archive, Hue.AMBER, "zip 7z rar tar gz xz zst iso"), Kind(R.drawable.ic_extension, Hue.MOSS, "apk apks xapk"),
)

private fun kindOf(name: String) = name.substringAfterLast('.', "").lowercase().let { end -> KINDS.find { end in it.ends } }
fun fileIcon(name: String) = kindOf(name)?.icon ?: R.drawable.ic_file
fun fileHue(name: String) = kindOf(name)?.hue ?: Hue.PETROL

private val FOLDERS = mapOf(
    "documents" to R.drawable.ic_text, "dokumente" to R.drawable.ic_text, "downloads" to R.drawable.ic_receive, "pictures" to R.drawable.ic_photos, "bilder" to R.drawable.ic_photos,
    "music" to R.drawable.ic_music, "musik" to R.drawable.ic_music, "videos" to R.drawable.ic_video, "desktop" to R.drawable.ic_monitor, "arbeitsfläche" to R.drawable.ic_monitor,
    "schreibtisch" to R.drawable.ic_monitor, "templates" to R.drawable.ic_copy, "vorlagen" to R.drawable.ic_copy, "public" to R.drawable.ic_globe, "öffentlich" to R.drawable.ic_globe,
)

fun folderIcon(name: String) = FOLDERS[name.lowercase()] ?: R.drawable.ic_folder

/** Comes up from below with a few things to choose from. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Sheet(title: String, close: () -> Unit, content: @Composable ColumnScope.() -> Unit) = ModalBottomSheet(
    close, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp), containerColor = colours.top, contentColor = colours.text,
) {
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(start = 16.dp, end = 16.dp, bottom = 16.dp)) {
        Text(title, Modifier.padding(start = 4.dp, bottom = 14.dp).semantics { heading() }, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
        content()
    }
}
