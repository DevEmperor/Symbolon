package net.devemperor.symbolon.ui

import android.Manifest
import android.content.pm.PackageManager
import android.text.format.DateUtils
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import net.devemperor.symbolon.AppModel
import net.devemperor.symbolon.Permission
import net.devemperor.symbolon.R
import net.devemperor.symbolon.UiState
import net.devemperor.symbolon.media.Recorder
import net.devemperor.symbolon.media.Recorder.Phase

/** Says something once and sends it to the PC as a file. */
@Composable
fun RecorderScreen(model: AppModel, state: UiState) {
    val context = LocalContext.current
    val recorder = model.recorder
    val now by recorder.state.collectAsStateWithLifecycle()
    val links by model.hub.links.collectAsStateWithLifecycle()
    val link = links.find { it.id == state.pc?.id }
    var sent by remember { mutableStateOf(false) }
    val begin = {
        sent = false
        recorder.start(ownFile(context, "Voice_memo", ".m4a"))
    }
    val granted = { context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED }
    val ask = rememberQuestion { silent -> if (granted()) begin() else if (silent) runCatching { context.startActivity(Permission.appPage(context)) } }

    // away from the screen, Android would only let it hear silence
    LifecycleResumeEffect(recorder) {
        onPauseOrDispose {
            recorder.pause()
            recorder.hush()
        }
    }
    val view = LocalView.current
    val runs = now.phase == Phase.RUNNING
    DisposableEffect(runs) {
        view.keepScreenOn = runs
        onDispose { view.keepScreenOn = false }
    }

    val wave = @Composable { modifier: Modifier ->
        Column(modifier.clip(RoundedCornerShape(24.dp)).background(colours.plate).padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Wave(recorder, now, Modifier.weight(1f).fillMaxWidth())
            Text(DateUtils.formatElapsedTime((if (now.playing) now.position else now.length) / 1000), Modifier.padding(top = 12.dp), fontSize = 44.sp, lineHeight = 50.sp, fontWeight = FontWeight.SemiBold, style = tabular)
            Hint(
                when {
                    now.failed -> stringResource(R.string.recorder_failed)
                    now.phase == Phase.RUNNING -> stringResource(R.string.recorder_running)
                    now.phase == Phase.PAUSED -> stringResource(R.string.recorder_paused)
                    now.phase == Phase.DONE -> stringResource(R.string.recorder_done)
                    sent -> stringResource(R.string.recorder_sent)
                    else -> stringResource(R.string.recorder_empty)
                }, Modifier.heightIn(min = 40.dp), align = TextAlign.Center,
            )
        }
    }
    val buttons = @Composable { modifier: Modifier ->
        Column(modifier, Arrangement.spacedBy(16.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
            Row(Modifier.heightIn(min = 88.dp), Arrangement.spacedBy(22.dp), Alignment.CenterVertically) {
                when (now.phase) {
                    Phase.EMPTY -> Round(R.drawable.ic_mic, stringResource(R.string.recorder_start), 88.dp, true) { if (granted()) begin() else ask(listOf(Manifest.permission.RECORD_AUDIO)) }
                    Phase.RUNNING, Phase.PAUSED -> {
                        if (runs) Round(R.drawable.ic_pause, stringResource(R.string.recorder_pause), 64.dp, onClick = recorder::pause)
                        else Round(R.drawable.ic_mic, stringResource(R.string.recorder_go_on), 64.dp, onClick = recorder::goOn)
                        Round(R.drawable.ic_stop, stringResource(R.string.recorder_stop), 88.dp, true, recorder::stop)
                    }
                    Phase.DONE -> {
                        Round(R.drawable.ic_trash, stringResource(R.string.recorder_discard), 64.dp, onClick = recorder::discard)
                        if (now.playing) Round(R.drawable.ic_stop, stringResource(R.string.recorder_hush), 64.dp, onClick = recorder::hush)
                        else Round(R.drawable.ic_play, stringResource(R.string.recorder_play), 64.dp, onClick = recorder::play)
                    }
                }
            }
            // its place is kept, so that the round buttons stay where they are
            Box(Modifier.heightIn(min = 52.dp)) {
                if (now.phase == Phase.DONE && link != null) MainButton(stringResource(R.string.scan_send, link.pc.name), icon = R.drawable.ic_send) {
                    val file = recorder.take() ?: return@MainButton
                    sent = true
                    model.hub.scope.launch(Dispatchers.IO) { model.hub.sharing.sendOwn(link, listOf(file)) }
                }
            }
        }
    }
    Column(Modifier.fillMaxSize().safeDrawingPadding(), horizontalAlignment = Alignment.CenterHorizontally) {
        TitleBar(stringResource(R.string.recorder), model::back)
        if (isLandscape()) Row(Modifier.fillMaxSize().padding(start = 16.dp, end = 16.dp, bottom = 12.dp), Arrangement.spacedBy(16.dp)) {
            wave(Modifier.weight(1.3f).fillMaxHeight())
            buttons(Modifier.weight(1f).fillMaxHeight())
        } else Column(Modifier.widthIn(max = 640.dp).fillMaxSize().padding(horizontal = 16.dp)) {
            wave(Modifier.weight(1f).fillMaxWidth())
            buttons(Modifier.fillMaxWidth().padding(vertical = 22.dp))
        }
    }
}

@Composable
private fun Round(icon: Int, name: String, size: Dp, main: Boolean = false, onClick: () -> Unit) =
    // the name belongs to the button, a finger on it counts as well
    Column(Modifier.widthIn(min = 88.dp).press(RoundedCornerShape(24.dp), onClick = onClick).padding(bottom = 6.dp), Arrangement.spacedBy(8.dp), Alignment.CenterHorizontally) {
        // all of them on one line, whatever their size is
        Box(Modifier.height(88.dp), Alignment.Center) {
            Box(Modifier.size(size).background(if (main) colours.fill else colours.card, CircleShape), Alignment.Center) {
                Ic(icon, null, size = size * 0.4f, tint = if (main) Color.White else colours.text)
            }
        }
        Text(name, fontSize = 14.sp, textAlign = TextAlign.Center)
    }

/** While it is recorded, the last words, coming from the right. Afterwards all of it, and how far one has listened. */
@Composable
private fun Wave(recorder: Recorder, now: Recorder.State, modifier: Modifier) {
    val mark = colours.accent
    Canvas(modifier) {
        val step = 7.dp.toPx()
        val count = (size.width / step).toInt().coerceAtLeast(1)
        val levels = recorder.levels
        val heard = now.heard.coerceAtMost(levels.size)
        val done = now.phase == Phase.DONE
        for (i in 0 until count) {
            val level = when {
                !done -> levels.getOrNull(heard - count + i) ?: 0f
                heard == 0 -> 0f
                else -> {
                    val from = i * heard / count
                    (from..maxOf(from, (i + 1) * heard / count - 1)).maxOf { levels[it] }
                }
            }
            val x = (i + 0.5f) * step
            val half = (size.height / 2 * level * 0.95f).coerceAtLeast(1.5.dp.toPx())
            val past = !done || !now.playing || i <= now.position.toFloat() / now.length.coerceAtLeast(1) * count
            drawLine(mark, Offset(x, size.height / 2 - half), Offset(x, size.height / 2 + half), 3.5.dp.toPx(), StrokeCap.Round, alpha = if (level == 0f) 0.3f else if (past) 1f else 0.4f)
        }
    }
}
