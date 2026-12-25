package net.devemperor.symbolon.ui

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import net.devemperor.symbolon.AppModel
import net.devemperor.symbolon.R
import net.devemperor.symbolon.features.Share

private class InstalledApp(val id: String, val name: String, val icon: Bitmap?)

/** Everything that has an icon on the home screen, by name, and the parts of the system in `more`. */
private fun installedApps(context: Context, more: Set<String>): List<InstalledApp> {
    val packages = context.packageManager
    val onHomeScreen = packages.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0).map { it.activityInfo.applicationInfo }
    val others = more.mapNotNull { runCatching { packages.getApplicationInfo(it, 0) }.getOrNull() }
    return (onHomeScreen + others).distinctBy { it.packageName }.filter { it.packageName != context.packageName }
        .map { InstalledApp(it.packageName, it.loadLabel(packages).toString(), runCatching { it.loadIcon(packages).toBitmap(108, 108) }.getOrNull()) }
        .sortedBy { it.name.lowercase() }
}

private val Share.label
    get() = when (this) {
        Share.ALL -> R.string.apps_all
        Share.NAME -> R.string.apps_name
        Share.NONE -> R.string.apps_none
    }

private val Share.icon
    get() = when (this) {
        Share.ALL -> R.drawable.ic_bell
        Share.NAME -> R.drawable.ic_eye_off
        Share.NONE -> R.drawable.ic_bell_off
    }

/** How much of its notifications each app shows on the PC. */
@Composable
fun AppsScreen(model: AppModel) {
    val context = LocalContext.current
    val notifications = model.hub.notifications
    val limited by notifications.limited.collectAsStateWithLifecycle()
    val apps by produceState<List<InstalledApp>?>(null) { value = withContext(Dispatchers.IO) { installedApps(context, notifications.senders() + limited.keys) } }
    var search by rememberSaveable { mutableStateOf("") }
    // what has been changed is on top when the page opens, but does not jump away under the finger
    val changed = remember { limited.keys }

    Column(Modifier.fillMaxSize().safeDrawingPadding()) {
        TitleBar(stringResource(R.string.apps_title), model::back)
        Field(search, { search = it }, stringResource(R.string.apps_search), Modifier.widthIn(max = 640.dp).padding(horizontal = 16.dp), R.drawable.ic_search)
        LazyColumn(Modifier.widthIn(max = 640.dp).fillMaxSize(), contentPadding = PaddingValues(start = 16.dp, top = 12.dp, end = 16.dp, bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            val shown = apps.orEmpty().filter { it.name.contains(search.trim(), ignoreCase = true) }.sortedByDescending { it.id in changed }
            if (apps != null && shown.isEmpty()) item { Empty(R.drawable.ic_search, stringResource(R.string.apps_nothing)) }
            itemsIndexed(shown, { _, app -> app.id }) { index, app -> AppRow(app, limited[app.id] ?: Share.ALL, index == 0, index == shown.lastIndex) { notifications.limit(app.id, it) } }
        }
    }
}

@Composable
private fun AppRow(app: InstalledApp, share: Share, first: Boolean, last: Boolean, choose: (Share) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().clip(ends(first, last)).background(colours.card).clickable(role = Role.Button) { open = true }.heightIn(min = 60.dp).padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        if (app.icon != null) Image(app.icon.asImageBitmap(), null, Modifier.size(36.dp)) else Spacer(Modifier.size(36.dp))
        Text(app.name, Modifier.weight(1f).padding(horizontal = 14.dp), fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Box {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(share.label), color = if (share == Share.ALL) colours.dim else colours.accent, fontSize = 14.sp)
                Ic(R.drawable.ic_down, null, Modifier.padding(start = 6.dp), 18.dp)
            }
            Menu(open, { open = false }) { for (choice in Share.entries) MenuItem(stringResource(choice.label), choice.icon, choice == share) { open = false; choose(choice) } }
        }
    }
}
