package net.devemperor.symbolon.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.text.DateFormat
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Date
import java.util.Locale
import net.devemperor.symbolon.AppModel
import net.devemperor.symbolon.R
import net.devemperor.symbolon.Screen
import net.devemperor.symbolon.core.News
import net.devemperor.symbolon.features.Updates
import net.devemperor.symbolon.features.Updates.State

/** On the start page: only there while there is something new. */
@Composable
fun UpdateCard(model: AppModel) {
    val now by model.hub.updates.now.collectAsStateWithLifecycle()
    if (now.release != null) Group(Modifier.padding(top = 10.dp)) { UpdateLine(model, now) }
}

/** In the settings: also what the last look has found. */
@Composable
fun UpdateEntry(model: AppModel) {
    val updates = model.hub.updates
    val now by updates.now.collectAsStateWithLifecycle()
    if (now.release != null || now.state == State.FAILED) return UpdateLine(model, now)
    val looked = updates.looked
    val then = Instant.ofEpochMilli(looked).atZone(ZoneId.systemDefault()).toLocalDate()
    Entry(
        stringResource(R.string.set_version, net.devemperor.symbolon.BuildConfig.VERSION_NAME),
        when {
            now.state == State.LOOKING -> stringResource(R.string.update_looking)
            looked == 0L -> stringResource(R.string.update_never)
            then == LocalDate.now() -> stringResource(R.string.update_newest_at, DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(looked)))
            else -> stringResource(R.string.update_newest_on, then.format(DateTimeFormatter.ofPattern("d MMMM", Locale.ENGLISH)))
        },
    ) { QuietButton(stringResource(R.string.update_check), enabled = now.state == State.IDLE) { updates.look() } }
}

/** What has changed in this version and the ones before it, and above them what a newer one brings. */
@Composable
fun NewsScreen(model: AppModel) = Page(stringResource(R.string.news), model::back) {
    val context = LocalContext.current
    val now by model.hub.updates.now.collectAsStateWithLifecycle()
    val versions = remember { runCatching { News.read(context.assets.open("CHANGELOG.md").use { it.readBytes().decodeToString() }) }.getOrDefault(emptyList()) }
    val offered = now.release?.takeIf { it.notes.isNotEmpty() }?.let { News(it.version, stringResource(R.string.news_available), it.notes) }
    for ((i, news) in (listOfNotNull(offered) + versions).withIndex()) {
        Row(Modifier.padding(start = 4.dp, top = if (i == 0) 6.dp else 24.dp, bottom = 9.dp).semantics(true) { heading() }, Arrangement.spacedBy(10.dp)) {
            Text(stringResource(R.string.news_version, news.version), Modifier.alignByBaseline(), color = if (i == 0) colours.accent else colours.text, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
            Hint(news.date, Modifier.alignByBaseline())
        }
        Column(Modifier.fillMaxWidth().background(colours.card, RoundedCornerShape(18.dp)).padding(horizontal = 16.dp, vertical = 14.dp), Arrangement.spacedBy(9.dp)) {
            for (note in news.notes) Row(Modifier.fillMaxWidth()) {
                // beside the first line, however large the letters are
                Box(Modifier.height(with(LocalDensity.current) { 21.sp.toDp() }), Alignment.Center) { Box(Modifier.size(5.dp).background(colours.dim, CircleShape)) }
                Text(note, Modifier.padding(start = 12.dp), fontSize = 15.sp, lineHeight = 21.sp)
            }
            if (news === offered && (now.state == State.IDLE || now.state == State.LOOKING)) MainButton(stringResource(R.string.update), Modifier.padding(top = 4.dp)) {
                model.hub.updates.update()
                model.back()
            }
        }
    }
}

/** A newer version and the way to it. What is new in it has a page of its own. */
@Composable
private fun UpdateLine(model: AppModel, now: Updates.Now) = Row(Modifier.row().padding(14.dp), verticalAlignment = Alignment.Top) {
    val updates = model.hub.updates
    val version = now.release?.version.orEmpty()
    val failed = now.state == State.FAILED
    Plate(if (failed) R.drawable.ic_warning else R.drawable.ic_receive, tint = if (failed) colours.warn else colours.accent)
    Column(Modifier.weight(1f).padding(start = 14.dp), Arrangement.spacedBy(2.dp)) {
        Text(stringResource(when (now.state) {
            State.FAILED -> R.string.update_failed
            State.LOADING -> R.string.update_loading
            State.READY -> R.string.update_ready
            State.INSTALLING -> R.string.update_installing
            else -> R.string.update_there
        }, version), fontSize = 16.sp, lineHeight = 21.sp)
        val size = now.release?.size ?: 0
        when (now.state) {
            State.FAILED -> Hint(now.problem.orEmpty())
            State.LOADING -> Hint(stringResource(R.string.update_loaded, megabytes(now.done), megabytes(size)))
            State.READY -> Hint(stringResource(R.string.update_ready_more))
            State.INSTALLING -> Hint(stringResource(R.string.update_installing_more))
            else -> Hint(stringResource(R.string.update_size, megabytes(size)))
        }
        if (now.state == State.LOADING) ProgressLine(now.done.toFloat() / size.coerceAtLeast(1), Modifier.fillMaxWidth().padding(top = 8.dp))
        val button = Modifier.padding(top = 10.dp)
        when (now.state) {
            State.LOADING, State.READY -> QuietButton(stringResource(R.string.cancel), button) { updates.cancel() }
            State.FAILED -> QuietButton(stringResource(R.string.try_again), button) { if (now.release != null) updates.update() else updates.look() }
            State.IDLE, State.LOOKING -> FlowRow(button, Arrangement.spacedBy(8.dp), Arrangement.spacedBy(8.dp)) {
                MainButton(stringResource(R.string.update)) { updates.update() }
                if (now.release?.notes?.isNotEmpty() == true) QuietButton(stringResource(R.string.news)) { model.show(Screen.NEWS) }
            }
            State.INSTALLING -> {}
        }
    }
}

private fun megabytes(bytes: Long) = ((bytes + 500_000) / 1_000_000).toInt()
