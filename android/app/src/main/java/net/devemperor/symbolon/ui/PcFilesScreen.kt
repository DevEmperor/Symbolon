package net.devemperor.symbolon.ui

import android.text.format.DateUtils
import android.text.format.Formatter
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.InsertDriveFile
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import net.devemperor.symbolon.AppModel
import net.devemperor.symbolon.R
import net.devemperor.symbolon.UiState
import net.devemperor.symbolon.net.LinkState

/** The files of the PC. A tap on a folder opens it, a tap on a file copies it to the phone. */
@Composable
fun PcFilesScreen(model: AppModel, state: UiState) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val files = model.hub.pcFiles
    val folder by files.folder.collectAsStateWithLifecycle()
    val link = model.hub.link(state.pc?.id)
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

    // the PC answers with a path below the folder where it begins
    val parent = folder.path.trimEnd('/').substringBeforeLast('/', "").takeIf { folder.path.isNotEmpty() && folder.path != folder.root && it.startsWith(folder.root) }
    BackHandler(parent != null) { parent?.let(::show) }

    Column(Modifier.fillMaxSize().safeDrawingPadding()) {
        Row(Modifier.heightIn(min = 56.dp).padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { if (parent != null) show(parent) else model.back() }) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, stringResource(R.string.back)) }
            Text(
                if (parent == null) stringResource(R.string.pc_files_on, state.pc?.name.orEmpty()) else folder.path.substringAfterLast('/'),
                Modifier.weight(1f).padding(horizontal = 6.dp).semantics { heading() }, fontSize = 21.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            if (parent != null) IconButton(model::back) { Icon(Icons.Outlined.Close, stringResource(R.string.pc_files_close)) }
        }
        Box(Modifier.heightIn(min = 2.dp).fillMaxWidth()) { if (folder.loading) LinearProgressIndicator(Modifier.fillMaxWidth()) }
        val problem = folder.error
        when {
            problem != null -> Column(Modifier.fillMaxSize().padding(24.dp), Arrangement.spacedBy(14.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
                Hint(problem)
                Button(onClick = { show(folder.path) }) { Text(stringResource(R.string.try_again)) }
            }
            folder.entries.isEmpty() && !folder.loading -> Box(Modifier.fillMaxSize(), Alignment.Center) { Hint(stringResource(R.string.pc_files_empty)) }
            else -> Box(Modifier.fillMaxSize()) {
                val list = rememberLazyListState()
                LaunchedEffect(folder.path) { list.scrollToItem(0) }
                LazyColumn(Modifier.widthIn(max = 640.dp).fillMaxSize(), list, PaddingValues(start = 22.dp, end = 22.dp, bottom = 24.dp)) {
                    items(folder.entries) { entry ->
                        val date = DateUtils.formatDateTime(context, entry.time, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_ABBREV_MONTH or DateUtils.FORMAT_SHOW_YEAR)
                        Entry(
                            entry.name, if (entry.folder) null else Formatter.formatShortFileSize(context, entry.size) + ", " + date,
                            if (entry.folder) Icons.Outlined.Folder else Icons.AutoMirrored.Outlined.InsertDriveFile,
                            onClick = { if (entry.folder) show(entry.path) else if (link != null) files.fetch(link, entry) },
                            trailing = if (entry.folder) null else ({
                                Icon(Icons.Outlined.Download, stringResource(R.string.pc_files_get), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            }),
                        )
                    }
                }
            }
        }
    }
}
