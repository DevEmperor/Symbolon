package net.devemperor.symbolon.ui

import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Message
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Call
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Contacts
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.NotificationsActive
import androidx.compose.material.icons.outlined.TouchApp
import androidx.compose.material.icons.outlined.Wifi
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import net.devemperor.symbolon.AppModel
import net.devemperor.symbolon.Permission
import net.devemperor.symbolon.R
import net.devemperor.symbolon.Screen
import net.devemperor.symbolon.UiState

private val Permission.icon
    get() = when (this) {
        Permission.NOTIFY -> Icons.Outlined.NotificationsActive
        Permission.BATTERY -> Icons.Outlined.Wifi
        Permission.CALLS -> Icons.Outlined.Call
        Permission.CONTACTS -> Icons.Outlined.Contacts
        Permission.SMS -> Icons.AutoMirrored.Outlined.Message
        Permission.NOTIFICATIONS -> Icons.Outlined.Notifications
        Permission.FILES -> Icons.Outlined.Folder
        Permission.OVERLAY -> Icons.AutoMirrored.Outlined.OpenInNew
        Permission.CONTROL -> Icons.Outlined.TouchApp
    }

/** After pairing, and in the settings: every permission with the reason for it. Each can be left out. */
@Composable
fun PermissionsScreen(model: AppModel, state: UiState) {
    val context = LocalContext.current
    val first = state.screen == Screen.PERMISSIONS
    var granted by remember { mutableStateOf(Permission.entries.filter { it.granted(context) }.toSet()) }
    // the ones that are still to be asked for, one after the other
    var queue by rememberSaveable { mutableStateOf(emptyList<String>()) }
    var locked by rememberSaveable { mutableStateOf(false) }
    // the page of the settings that has been opened
    var onPage by rememberSaveable { mutableStateOf<String?>(null) }
    var left by rememberSaveable { mutableStateOf(false) }

    fun check() {
        val now = Permission.entries.filter { it.granted(context) }.toSet()
        if (now != granted) {
            granted = now
            model.hub.permissionsChanged()
        }
    }

    fun open(permission: Permission) {
        onPage = permission.name
        runCatching { context.startActivity(permission.page(context)) }.onFailure { onPage = null }
    }

    // set further down, because asking and answering call each other
    var next: () -> Unit = {}
    val launcher = rememberQuestion { silent ->
        check()
        // refused for good: only the settings help, but not in the middle of a row of questions
        if (silent && queue.isEmpty()) runCatching { context.startActivity(Permission.appPage(context)) }
        next()
    }
    next = {
        val open = queue.map(Permission::valueOf).filterNot { it.granted(context) }
        // Android asks its own questions in one go
        val questions = open.filter { it.runtime.isNotEmpty() }
        if (questions.isNotEmpty()) {
            queue = (open - questions.toSet()).map { it.name }
            launcher(questions.flatMap { it.runtime })
        } else if (open.isNotEmpty()) {
            queue = open.drop(1).map { it.name }
            open(open.first())
        } else {
            queue = emptyList()
        }
    }

    LifecycleResumeEffect(Unit) {
        check()
        onPage?.takeIf { left }?.let { name ->
            // back from a page of the settings
            onPage = null
            left = false
            if (!Permission.valueOf(name).granted(context) && Permission.locked(context)) {
                locked = true
                queue = emptyList()
            }
            next()
        }
        // after an answered question this screen comes back for a moment before the next page opens
        onPauseOrDispose { left = onPage != null }
    }

    val missing = Permission.entries - granted
    val all: () -> Unit = {
        queue = missing.map { it.name }
        next()
    }
    val onward = { model.show(Screen.MAIN) }
    Page(
        stringResource(if (first) R.string.permissions_title else R.string.set_permissions), if (first) null else model::back,
        buttons = if (!first && missing.isEmpty()) null else ({
            // one main button: everything at once as long as something is missing, then on to the app
            if (first && missing.isNotEmpty()) TextButton(onward, Modifier.height(48.dp)) { Text(stringResource(R.string.permissions_go_on), fontSize = 16.sp) }
            if (missing.isNotEmpty()) Button(all, Modifier.height(50.dp)) { Text(stringResource(R.string.permissions_all), fontSize = 16.sp) }
            else Button(onward, Modifier.height(50.dp)) { Text(stringResource(R.string.permissions_go_on), fontSize = 16.sp) }
        }),
    ) {
        Hint(stringResource(R.string.permissions_help), Modifier.padding(bottom = 6.dp))
        for (permission in Permission.entries) Entry(stringResource(permission.title), stringResource(permission.reason), permission.icon) {
            if (permission in granted) Icon(Icons.Outlined.Check, stringResource(R.string.allowed), Modifier.padding(horizontal = 20.dp).size(24.dp), tint = MaterialTheme.colorScheme.primary)
            else OutlinedButton(onClick = {
                queue = emptyList()
                if (permission.runtime.isNotEmpty()) launcher(permission.runtime) else open(permission)
            }) { Text(stringResource(R.string.allow)) }
        }
    }
    // Android only says "restricted setting" and not what to do about it
    if (locked) Question(stringResource(R.string.permissions_locked), stringResource(R.string.permissions_locked_more), stringResource(R.string.permissions_app_info), { locked = false }) {
        runCatching { context.startActivity(Permission.appPage(context)) }
    }
}
