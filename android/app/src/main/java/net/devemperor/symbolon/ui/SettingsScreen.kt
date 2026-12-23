package net.devemperor.symbolon.ui

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Computer
import androidx.compose.material.icons.outlined.Gesture
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.ScreenRotationAlt
import androidx.compose.material.icons.outlined.SyncAlt
import androidx.compose.material.icons.outlined.TouchApp
import androidx.compose.material.icons.outlined.VerifiedUser
import androidx.compose.material.icons.outlined.Widgets
import androidx.compose.material.icons.outlined.Wifi
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import net.devemperor.symbolon.AppModel
import net.devemperor.symbolon.BuildConfig
import net.devemperor.symbolon.Permission
import net.devemperor.symbolon.R
import net.devemperor.symbolon.Screen
import net.devemperor.symbolon.Settings
import net.devemperor.symbolon.UiState
import net.devemperor.symbolon.features.ToolsWidget
import net.devemperor.symbolon.features.WidgetActivity
import net.devemperor.symbolon.features.Widgets
import net.devemperor.symbolon.net.LinkState
import net.devemperor.symbolon.net.Pc

@Composable
fun SettingsScreen(model: AppModel, state: UiState) = Page(stringResource(R.string.settings), model::back) {
    Entry(stringResource(R.string.set_touchpad), stringResource(R.string.set_touchpad_more), Icons.Outlined.TouchApp, onClick = { model.show(Screen.SET_TOUCHPAD) })
    Entry(stringResource(R.string.set_air), stringResource(R.string.set_air_more), Icons.Outlined.ScreenRotationAlt, onClick = { model.show(Screen.SET_AIR) })
    Entry(stringResource(R.string.set_gestures), stringResource(R.string.set_gestures_more), Icons.Outlined.Gesture, onClick = { model.show(Screen.GESTURES) })
    Entry(stringResource(R.string.set_features), stringResource(R.string.set_features_more), Icons.Outlined.SyncAlt, onClick = { model.show(Screen.SET_FEATURES) })
    Entry(stringResource(R.string.set_connection), state.pc?.name, Icons.Outlined.Wifi, onClick = { model.show(Screen.SET_CONNECTION) })
    Entry(stringResource(R.string.set_lock), stringResource(if (state.settings.lock) R.string.set_lock_on else R.string.set_lock_off), Icons.Outlined.Lock, onClick = { model.show(Screen.SET_LOCK) })
    Entry(stringResource(R.string.set_widgets), stringResource(R.string.set_widgets_more), Icons.Outlined.Widgets, onClick = { model.show(Screen.SET_WIDGETS) })
    val context = LocalContext.current
    val missing =Permission.entries.count { !it.granted(context) }
    Entry(
        stringResource(R.string.set_permissions), if (missing == 0) stringResource(R.string.set_permissions_all) else pluralStringResource(R.plurals.set_permissions_missing, missing, missing),
        Icons.Outlined.VerifiedUser, onClick = { model.show(Screen.SET_PERMISSIONS) },
    )
    Spacer(Modifier.height(20.dp))
    Hint(stringResource(R.string.set_version, BuildConfig.VERSION_NAME))
}

/** Not everybody knows where Android hides them. */
@Composable
fun WidgetSettings(model: AppModel) = Page(stringResource(R.string.set_widgets), model::back) {
    val context = LocalContext.current
    val manager = remember { AppWidgetManager.getInstance(context) }
    // some home screens do not take them from an app
    val direct = remember { manager?.isRequestPinAppWidgetSupported == true }
    Hint(stringResource(if (direct) R.string.set_widgets_help else R.string.set_widgets_by_hand), Modifier.padding(bottom = 8.dp))
    for (widget in Widgets.all) {
        Entry(stringResource(widget.title), stringResource(widget.description), onClick = if (!direct) null else ({
            // the home screen only asks for the tools by itself when the widget comes from its own list
            manager.requestPinAppWidget(ComponentName(context, widget.javaClass), null, if (widget is ToolsWidget) WidgetActivity.after(context) else null)
        }))
    }
}

@Composable
fun TouchpadSettings(model: AppModel, state: UiState) {
    val s = state.settings
    val change = model::change
    Page(stringResource(R.string.set_touchpad), model::back, { TryOut(model, state, false, it) }) {
        Speed(R.string.set_pointer_speed, s.pointerSpeed) { value -> change { it.copy(pointerSpeed = value) } }
        Speed(R.string.set_scroll_speed, s.scrollSpeed) { value -> change { it.copy(scrollSpeed = value) } }
        Choice(R.string.set_scroll_natural, R.string.set_scroll_natural_more, s.scrollNatural) { on -> change { it.copy(scrollNatural = on) } }
        Choice(R.string.set_tap, R.string.set_tap_more, s.tapToClick) { on -> change { it.copy(tapToClick = on) } }
        Choice(R.string.set_haptics, null, s.haptics) { on -> change { it.copy(haptics = on) } }
        Choice(R.string.set_volume_keys, R.string.set_volume_keys_more, s.volumeKeys) { on -> change { it.copy(volumeKeys = on) } }
        Reset(s, { it.copy(pointerSpeed = 1f, scrollSpeed = 1f, scrollNatural = true, tapToClick = true, haptics = true, volumeKeys = true) }, change)
    }
}

@Composable
fun AirSettings(model: AppModel, state: UiState) {
    val s = state.settings
    val change = model::change
    Page(stringResource(R.string.set_air), model::back, { TryOut(model, state, true, it) }) {
        Speed(R.string.set_air_speed, s.airSpeed) { value -> change { it.copy(airSpeed = value) } }
        Level(R.string.set_air_calm, R.string.set_air_calm_more, s.airCalm, 0f..1f, null) { value -> change { it.copy(airCalm = value) } }
        Choice(R.string.set_air_hold, R.string.set_air_hold_more, s.airHold) { on -> change { it.copy(airHold = on) } }
        Reset(s, { it.copy(airSpeed = 1f, airCalm = 0.5f, airHold = false) }, change)
    }
}

/** Only there when something differs from the way it was. */
@Composable
private fun Reset(settings: Settings, normal: (Settings) -> Settings, change: ((Settings) -> Settings) -> Unit) {
    if (normal(settings) != settings) TextButton(onClick = { change(normal) }, Modifier.padding(top = 8.dp)) { Text(stringResource(R.string.set_reset)) }
}

/** The pointer can be tried without leaving the settings. */
@Composable
private fun TryOut(model: AppModel, state: UiState, air: Boolean, modifier: Modifier) {
    if (state.link == LinkState.CONNECTED) Pad(model, state, air, true, modifier)
    else Box(modifier, contentAlignment = Alignment.Center) { Hint(stringResource(R.string.set_try_later)) }
}

@Composable
fun ConnectionSettings(model: AppModel, state: UiState) = Page(stringResource(R.string.set_connection), model::back) {
    Choice(R.string.set_background, R.string.set_background_more, state.settings.background) { on -> model.change { it.copy(background = on) } }
    val battery = rememberPermissions(Permission.BATTERY)
    if (state.settings.background && !battery.granted) {
        Entry(stringResource(R.string.set_battery), stringResource(R.string.set_battery_more)) {
            Button(battery.ask) { Text(stringResource(R.string.allow)) }
        }
    }
    Section(R.string.set_pcs)
    for (pc in state.pcs) PcEntry(model, pc, pc.id == state.pc?.id)
    Entry(stringResource(R.string.set_pc_add), icon = Icons.Outlined.Add, onClick = { model.show(Screen.CONNECT) })
}

@Composable
private fun PcEntry(model: AppModel, pc: Pc, used: Boolean) {
    var menu by remember { mutableStateOf(false) }
    var asking by remember { mutableStateOf(false) }
    Entry(
        pc.name, if (used) stringResource(R.string.pc_used) else pc.address, Icons.Outlined.Computer,
        onClick = if (used) null else ({ model.use(pc) }),
    ) {
        Box {
            IconButton(onClick = { menu = true }) { Icon(Icons.Outlined.MoreVert, stringResource(R.string.more)) }
            DropdownMenu(menu, { menu = false }) {
                if (!used) DropdownMenuItem({ Text(stringResource(R.string.pc_use)) }, { menu = false; model.use(pc) })
                DropdownMenuItem({ Text(stringResource(R.string.pc_remove)) }, { menu = false; asking = true })
            }
        }
    }
    if (asking) Question(stringResource(R.string.pc_remove_title, pc.name), stringResource(R.string.pc_remove_text), stringResource(R.string.remove), { asking = false }) { model.remove(pc) }
}

private val GESTURES = listOf(
    R.string.gesture_move to R.string.gesture_move_does,
    R.string.gesture_tap to R.string.gesture_tap_does,
    R.string.gesture_drag to R.string.gesture_drag_does,
    R.string.gesture_two_tap to R.string.gesture_two_tap_does,
    R.string.gesture_two to R.string.gesture_two_does,
    R.string.gesture_pinch to R.string.gesture_pinch_does,
    R.string.gesture_three_tap to R.string.gesture_three_tap_does,
    R.string.gesture_three_side to R.string.gesture_three_side_does,
    R.string.gesture_three_up to R.string.gesture_three_up_does,
)

private val AIR_GESTURES = listOf(
    R.string.gesture_air_move to R.string.gesture_move_does,
    R.string.gesture_tap to R.string.gesture_tap_does,
    R.string.gesture_air_drag to R.string.gesture_drag_does,
    R.string.gesture_two_tap to R.string.gesture_two_tap_does,
    R.string.gesture_two to R.string.gesture_two_does,
)

@Composable
fun GesturesScreen(model: AppModel) = Page(stringResource(R.string.set_gestures), model::back) {
    Section(R.string.tab_touchpad)
    for ((gesture, effect) in GESTURES) GestureRow(gesture, effect)
    Section(R.string.tab_air)
    for ((gesture, effect) in AIR_GESTURES) GestureRow(gesture, effect)
}

@Composable
private fun GestureRow(gesture: Int, effect: Int) = Row(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
    Text(stringResource(gesture), Modifier.weight(1.2f).padding(end = 12.dp), color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 15.sp, lineHeight = 20.sp)
    Text(stringResource(effect), Modifier.weight(1f), fontSize = 15.sp, lineHeight = 20.sp)
}

/** What phone and PC do for each other. Switching something on asks for the permission it needs. */
@Composable
fun FeaturesScreen(model: AppModel, state: UiState) {
    val s = state.settings
    val change = model::change
    Page(stringResource(R.string.set_features), model::back) {
        Section(R.string.features_messages)
        PermissionChoice(R.string.feature_notifications, null, s.notifications, Permission.NOTIFICATIONS) { on -> change { it.copy(notifications = on) } }
        if (s.notifications) {
            Entry(stringResource(R.string.apps_title), stringResource(R.string.apps_more), onClick = { model.show(Screen.SET_APPS) }) {
                Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        PermissionChoice(R.string.feature_calls, R.string.feature_calls_more, s.calls, Permission.CALLS) { on -> change { it.copy(calls = on) } }
        PermissionChoice(R.string.feature_sms, R.string.feature_sms_more, s.messages, Permission.SMS) { on -> change { it.copy(messages = on) } }
        Section(R.string.features_clipboard)
        Choice(R.string.feature_clipboard_from, null, s.clipboardFromPc) { on -> change { it.copy(clipboardFromPc = on) } }
        Choice(R.string.feature_clipboard_open, R.string.feature_clipboard_open_more, s.clipboardOnOpen) { on -> change { it.copy(clipboardOnOpen = on) } }
        Section(R.string.features_media)
        Choice(R.string.feature_pc_media, R.string.feature_pc_media_more, s.mediaNotification) { on -> change { it.copy(mediaNotification = on) } }
        PermissionChoice(R.string.feature_phone_media, null, s.phoneMedia, Permission.NOTIFICATIONS) { on -> change { it.copy(phoneMedia = on) } }
        Section(R.string.features_more)
        PermissionChoice(R.string.feature_files, R.string.feature_files_more, s.browsing, Permission.FILES) { on -> change { it.copy(browsing = on) } }
        PermissionChoice(R.string.feature_control, R.string.feature_control_more, s.control, Permission.CONTROL) { on -> change { it.copy(control = on) } }
        PermissionChoice(R.string.feature_links, R.string.feature_links_more, s.openLinks, Permission.OVERLAY) { on -> change { it.copy(openLinks = on) } }
        Choice(R.string.feature_battery, null, s.battery) { on -> change { it.copy(battery = on) } }
    }
}
