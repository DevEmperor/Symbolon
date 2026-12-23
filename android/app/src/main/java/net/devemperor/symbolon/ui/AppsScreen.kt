package net.devemperor.symbolon.ui

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.ArrowDropDown
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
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
        .map { InstalledApp(it.packageName, it.loadLabel(packages).toString(), runCatching { it.loadIcon(packages).toBitmap(96, 96) }.getOrNull()) }
        .sortedBy { it.name.lowercase() }
}

private val Share.label
    get() = when (this) {
        Share.ALL -> R.string.apps_all
        Share.NAME -> R.string.apps_name
        Share.NONE -> R.string.apps_none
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
        Row(Modifier.heightIn(min = 56.dp).padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(model::back) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, stringResource(R.string.back)) }
            Text(stringResource(R.string.apps_title), Modifier.padding(horizontal = 6.dp).semantics { heading() }, fontSize = 21.sp, fontWeight = FontWeight.SemiBold)
        }
        LazyColumn(Modifier.widthIn(max = 640.dp).fillMaxSize(), contentPadding = PaddingValues(start = 22.dp, end = 22.dp, bottom = 24.dp)) {
            item {
                OutlinedTextField(
                    search, { search = it }, Modifier.fillMaxWidth().padding(bottom = 10.dp), singleLine = true, shape = RoundedCornerShape(14.dp),
                    placeholder = { Text(stringResource(R.string.apps_search)) }, leadingIcon = { Icon(Icons.Outlined.Search, null) },
                )
            }
            val shown = apps.orEmpty().filter { it.name.contains(search.trim(), ignoreCase = true) }.sortedByDescending { it.id in changed }
            if (apps != null && shown.isEmpty()) item { Hint(stringResource(R.string.apps_nothing), Modifier.padding(vertical = 12.dp)) }
            items(shown, key = { it.id }) { app -> AppRow(app, limited[app.id] ?: Share.ALL) { notifications.limit(app.id, it) } }
        }
    }
}

@Composable
private fun AppRow(app: InstalledApp, share: Share, choose: (Share) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().clickable(role = Role.Button) { open = true }.heightIn(min = 56.dp).padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        if (app.icon != null) Image(app.icon.asImageBitmap(), null, Modifier.size(34.dp)) else Spacer(Modifier.size(34.dp))
        Spacer(Modifier.size(16.dp))
        Text(app.name, Modifier.weight(1f), fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.size(12.dp))
        Box {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(share.label), color = if (share == Share.ALL) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.primary, fontSize = 14.sp)
                Icon(Icons.Outlined.ArrowDropDown, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            DropdownMenu(open, { open = false }) {
                for (choice in Share.entries) DropdownMenuItem(
                    { Text(stringResource(choice.label)) }, { open = false; choose(choice) },
                    trailingIcon = if (choice == share) ({ Icon(Icons.Outlined.Check, null) }) else null,
                )
            }
        }
    }
}
