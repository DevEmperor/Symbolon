package net.devemperor.symbolon.ui

import android.graphics.Bitmap
import android.text.format.DateUtils
import android.text.format.Formatter
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import net.devemperor.symbolon.AppModel
import net.devemperor.symbolon.R
import net.devemperor.symbolon.UiState
import net.devemperor.symbolon.features.ReceivedFile
import net.devemperor.symbolon.features.Transfer
import net.devemperor.symbolon.net.LinkState

/** Two halves here as well: what lies on the PC, and what came from there. */
@Composable
fun FilesPage(model: AppModel, state: UiState) {
    var here by rememberSaveable { mutableStateOf(false) }
    Column(Modifier.fillMaxSize()) {
        TitleBar(stringResource(R.string.place_files), null)
        Joined(
            listOf(Triple(false, stringResource(R.string.files_on_pc), R.drawable.ic_monitor), Triple(true, stringResource(R.string.files_here), R.drawable.ic_phone)), here,
            Modifier.padding(horizontal = 16.dp).fillMaxWidth(), colours.card,
        ) { here = it }
        val transfers by model.hub.sharing.transfers.collectAsStateWithLifecycle()
        transfers.filter { it.state == Transfer.State.RUNNING }.takeIf { it.isNotEmpty() }?.let { running ->
            Row(Modifier.padding(start = 20.dp, top = 12.dp, end = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(running.first().title, Modifier.weight(1f), fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
                Hint(stringResource(R.string.percent, (running.first().progress * 100).toInt()), Modifier.padding(start = 12.dp))
            }
            ProgressLine(running.first().progress, Modifier.padding(horizontal = 20.dp, vertical = 6.dp))
        }
        if (here) Received(model) else PcFolders(model, state)
    }
}

/** A tap on a folder opens it, a tap on a file copies it to the phone. */
@Composable
private fun PcFolders(model: AppModel, state: UiState) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val files = model.hub.pcFiles
    val folder by files.folder.collectAsStateWithLifecycle()
    val link = model.hub.link(state.pc?.id)
    val infos by model.hub.pcStatus.info.collectAsStateWithLifecycle()
    val channel = link?.state?.collectAsStateWithLifecycle()?.value
    fun show(path: String) {
        if (link != null) scope.launch(Dispatchers.IO) {
            // opened from the home screen, the connection takes a moment
            files.begin()
            withTimeoutOrNull(6000) { link.state.first { it == LinkState.CONNECTED } }
            files.show(link, path)
        }
    }
    LaunchedEffect(link?.id) { show("") }
    DisposableEffect(Unit) { onDispose { model.hub.scope.launch(Dispatchers.IO) { files.close() } } }
    if (channel == LinkState.CONNECTED && infos[link.id]?.files == false) {
        return Box(Modifier.fillMaxSize(), Alignment.Center) { Empty(R.drawable.ic_folder, Hue.PETROL, stringResource(R.string.files_off), stringResource(R.string.files_off_more)) }
    }

    // the PC answers with a path below the folder where it begins
    val parent = folder.path.trimEnd('/').substringBeforeLast('/', "").takeIf { folder.path.isNotEmpty() && folder.path != folder.root && it.startsWith(folder.root) }
    BackHandler(parent != null) { parent?.let(::show) }

    if (parent != null) Row(Modifier.padding(start = 8.dp, top = 6.dp, end = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        IconAction(R.drawable.ic_back, stringResource(R.string.back), tint = colours.text) { show(parent) }
        Text(folder.path.substringAfterLast('/'), Modifier.weight(1f).padding(start = 4.dp).semantics { heading() }, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
    }
    Box(Modifier.padding(horizontal = 16.dp, vertical = 5.dp).height(2.dp).fillMaxWidth()) { if (folder.loading) LinearProgressIndicator(Modifier.fillMaxWidth().height(2.dp), colours.accent, colours.tile) }
    val problem = folder.error
    when {
        problem != null -> Box(Modifier.fillMaxSize(), Alignment.Center) {
            Empty(R.drawable.ic_warning, Hue.AMBER, problem) { QuietButton(stringResource(R.string.try_again), ground = colours.key) { show(folder.path) } }
        }
        folder.entries.isEmpty() && !folder.loading -> Box(Modifier.fillMaxSize(), Alignment.Center) { Empty(R.drawable.ic_folder, Hue.PETROL, stringResource(R.string.pc_files_empty)) }
        else -> {
            val (folders, documents) = folder.entries.partition { it.folder }
            val grid = rememberLazyGridState()
            LaunchedEffect(folder.path) { grid.scrollToItem(0) }
            LazyVerticalGrid(
                GridCells.Adaptive(150.dp), Modifier.fillMaxSize(), grid, PaddingValues(start = 16.dp, top = 6.dp, end = 16.dp, bottom = 20.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                items(folders, { it.path }, contentType = { "folder" }) { entry ->
                    Row(
                        Modifier.padding(bottom = 6.dp).fillMaxWidth().heightIn(min = 62.dp).press(RoundedCornerShape(16.dp)) { show(entry.path) }.background(colours.pc).padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Ic(folderIcon(entry.name), null, tint = colours.pcMark)
                        Fitting(entry.name, 14, Modifier.padding(start = 11.dp), FontWeight.Medium)
                    }
                }
                if (folders.isNotEmpty() && documents.isNotEmpty()) item(span = { GridItemSpan(maxLineSpan) }) { Spacer(Modifier.height(8.dp)) }
                itemsIndexed(documents, { _, it -> it.path }, { _, _ -> GridItemSpan(maxLineSpan) }, { _, _ -> "file" }) { index, entry ->
                    FileRow(entry.name, Formatter.formatShortFileSize(context, entry.size), entry.time, index == 0, index == documents.lastIndex, onClick = { if (link != null) files.fetch(link, entry) }) {
                        Ic(R.drawable.ic_receive, stringResource(R.string.pc_files_get), Modifier.padding(horizontal = 8.dp), 22.dp)
                    }
                }
            }
        }
    }
}

/** The outer corners of a list that is drawn row by row. */
fun ends(first: Boolean, last: Boolean) = RoundedCornerShape(if (first) 18.dp else 5.dp, if (first) 18.dp else 5.dp, if (last) 18.dp else 5.dp, if (last) 18.dp else 5.dp)

@Composable
private fun FileRow(name: String, size: String, time: Long, first: Boolean, last: Boolean, picture: Bitmap? = null, onClick: () -> Unit, trailing: @Composable () -> Unit) {
    val context = LocalContext.current
    Row(
        Modifier.fillMaxWidth().clip(ends(first, last)).background(colours.card).clickable(role = Role.Button, onClick = onClick).heightIn(min = 62.dp).padding(start = 14.dp, top = 8.dp, end = 6.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (picture != null) Image(picture.asImageBitmap(), null, Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)), contentScale = ContentScale.Crop)
        else Plate(fileIcon(name), fileHue(name))
        Column(Modifier.weight(1f).padding(horizontal = 14.dp), Arrangement.spacedBy(2.dp)) {
            Text(name, fontSize = 15.sp, lineHeight = 19.sp, maxLines = 2, overflow = TextOverflow.MiddleEllipsis)
            Hint(size + ", " + DateUtils.formatDateTime(context, time, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_ABBREV_MONTH or DateUtils.FORMAT_SHOW_YEAR))
        }
        trailing()
    }
}

/** What came from a PC: pictures as pictures, everything else as rows. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Received(model: AppModel) {
    val context = LocalContext.current
    val transfers by model.hub.sharing.transfers.collectAsStateWithLifecycle()
    val finished = transfers.count { it.state == Transfer.State.DONE }
    var round by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) {
        round++
        onPauseOrDispose {}
    }
    val files by produceState<List<ReceivedFile>?>(null, finished, round) { value = withContext(Dispatchers.IO) { ReceivedFile.all(context) } }
    val all = files ?: return
    if (all.isEmpty()) return Box(Modifier.fillMaxSize(), Alignment.Center) { Empty(R.drawable.ic_receive, Hue.PETROL, stringResource(R.string.files_none), stringResource(R.string.files_none_more)) }
    val pictures = all.filter { it.picture }.take(30)
    val others = all.filterNot { it.picture }
    fun open(file: ReceivedFile) {
        model.hub.lock.outing()
        runCatching { context.startActivity(file.open()) }
    }
    LazyVerticalGrid(
        GridCells.Adaptive(100.dp), Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 16.dp, top = 12.dp, end = 16.dp, bottom = 20.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        items(pictures, { it.uri }, contentType = { "picture" }) { file ->
            val picture by produceState<Bitmap?>(null, file.uri) { value = withContext(Dispatchers.IO) { file.thumbnail(context, 360) } }
            Box(Modifier.padding(bottom = 4.dp).aspectRatio(1f).press(RoundedCornerShape(14.dp), onLong = { runCatching { context.startActivity(file.share()) } }) { open(file) }.background(colours.tile), Alignment.Center) {
                picture?.let { Image(it.asImageBitmap(), file.name, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) } ?: Ic(fileIcon(file.name), file.name)
                if (file.mime.startsWith("video/")) Box(Modifier.align(Alignment.BottomStart).padding(6.dp).background(colours.top, RoundedCornerShape(8.dp)).padding(4.dp)) { Ic(R.drawable.ic_play, null, size = 14.dp, tint = colours.text) }
            }
        }
        if (pictures.isNotEmpty() && others.isNotEmpty()) item(span = { GridItemSpan(maxLineSpan) }) { Spacer(Modifier.height(10.dp)) }
        itemsIndexed(others, { _, it -> it.uri }, { _, _ -> GridItemSpan(maxLineSpan) }, { _, _ -> "file" }) { index, file ->
            FileRow(file.name, Formatter.formatShortFileSize(context, file.size), file.time, index == 0, index == others.lastIndex, onClick = { open(file) }) {
                IconAction(R.drawable.ic_plane, stringResource(R.string.share)) { runCatching { context.startActivity(file.share()) } }
            }
        }
    }
}
