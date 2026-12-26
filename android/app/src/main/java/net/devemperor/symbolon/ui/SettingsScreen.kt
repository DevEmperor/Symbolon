package net.devemperor.symbolon.ui

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Intent
import android.provider.Settings as SystemSettings
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import net.devemperor.symbolon.Appearance
import net.devemperor.symbolon.AppModel
import net.devemperor.symbolon.Notes
import net.devemperor.symbolon.Permission
import net.devemperor.symbolon.R
import net.devemperor.symbolon.Screen
import net.devemperor.symbolon.Settings
import net.devemperor.symbolon.StartWith
import net.devemperor.symbolon.UiState
import net.devemperor.symbolon.core.Seam
import net.devemperor.symbolon.features.Internet
import net.devemperor.symbolon.features.SpeedTest
import net.devemperor.symbolon.features.ToolsWidget
import net.devemperor.symbolon.features.WidgetActivity
import net.devemperor.symbolon.features.Widgets
import net.devemperor.symbolon.media.Casts
import net.devemperor.symbolon.net.LinkState
import net.devemperor.symbolon.net.Pc
import net.devemperor.symbolon.net.fromHex
import kotlin.math.roundToInt

// --- look ---------------------------------------------------------------------------------------------------

@Composable
fun LookSettings(model: AppModel, state: UiState) {
    val s = state.settings
    val change = model::change
    Page(stringResource(R.string.set_look), model::back) {
        Joined(
            listOf(
                Triple(Appearance.SYSTEM, stringResource(R.string.look_system), R.drawable.ic_phone), Triple(Appearance.LIGHT, stringResource(R.string.look_light), R.drawable.ic_sun),
                Triple(Appearance.DARK, stringResource(R.string.look_dark), R.drawable.ic_moon),
            ), s.appearance, Modifier.fillMaxWidth(), colours.card,
        ) { value -> change { it.copy(appearance = value) } }
        Spacer(Modifier.height(14.dp))
        ThemeChoice(s, change)
        Section(R.string.look_start)
        Joined(
            listOf(
                Triple(StartWith.HOME, stringResource(R.string.place_home), R.drawable.ic_home), Triple(StartWith.TOUCHPAD, stringResource(R.string.tab_touchpad), R.drawable.ic_touchpad),
                Triple(StartWith.LAST, stringResource(R.string.look_start_last), R.drawable.ic_history),
            ), s.startWith, Modifier.fillMaxWidth(), colours.card,
        ) { value -> change { it.copy(startWith = value) } }
        Spacer(Modifier.height(16.dp))
        Group { Choice(R.string.look_calm, R.string.look_calm_more, s.calm) { on -> change { it.copy(calm = on) } } }
    }
}

@Composable
fun ThemeChoice(settings: Settings, change: ((Settings) -> Settings) -> Unit) = Column {
    val context = LocalContext.current
    BoxWithConstraints(Modifier.selectableGroup()) {
        // eight themes, so that no line stays half empty
        val columns = if (maxWidth < 336.dp) 2 else if (maxWidth < 720.dp) 4 else 8
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            for (line in Theme.book(context).themes.chunked(columns)) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (theme in line) ThemeCard(theme, settings.ownTint, theme.id == settings.theme, Modifier.weight(1f)) { change { it.copy(theme = theme.id) } }
            }
        }
    }
    AnimatedVisibility(settings.theme == Theme.OWN) { TintStrip(settings.ownTint) { id -> change { it.copy(ownTint = id) } } }
}

/** The colours for a theme of one's own, once around the circle, with grey at the end. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TintStrip(chosen: String, onChoose: (String) -> Unit) {
    val context = LocalContext.current
    val tints = Theme.book(context).tints
    val at = tints.indexOfFirst { it.id == chosen }.coerceAtLeast(0)
    val name = stringResource(R.string.look_own)
    val ring = colours.text
    val gap = colours.ground
    Slider(
        at.toFloat(), { value -> tints[value.roundToInt().coerceIn(tints.indices)].id.let { if (it != chosen) onChoose(it) } },
        Modifier.fillMaxWidth().padding(top = 6.dp).semantics { contentDescription = name }, valueRange = 0f..tints.lastIndex.toFloat(), steps = tints.size - 2,
        thumb = { Box(Modifier.size(34.dp).background(ring, CircleShape).padding(2.5.dp).background(gap, CircleShape).padding(2.5.dp).background(tints[at].fill, CircleShape)) },
        track = {
            Row(Modifier.fillMaxWidth().height(24.dp).clip(RoundedCornerShape(12.dp))) { for (tint in tints) Box(Modifier.weight(1f).fillMaxHeight().background(tint.fill)) }
        },
    )
}

/** The start page in small, in the colours of a theme. */
@Composable
private fun ThemeCard(theme: Theme, own: String, chosen: Boolean, modifier: Modifier, onChoose: () -> Unit) {
    val context = LocalContext.current
    val dark = colours.dark
    val c = remember(theme, own, dark) { theme.colours(context, dark, own) }
    val accent = colours.accent
    Column(modifier.clip(RoundedCornerShape(18.dp)).selectable(chosen, role = Role.RadioButton, onClick = onChoose), horizontalAlignment = Alignment.CenterHorizontally) {
        Column(
            Modifier.fillMaxWidth().then(if (chosen) Modifier.border(2.5.dp, accent, RoundedCornerShape(18.dp)) else Modifier.border(1.dp, colours.line, RoundedCornerShape(18.dp)))
                .padding(5.dp).clip(RoundedCornerShape(13.dp)).background(c.ground).padding(7.dp),
            Arrangement.spacedBy(5.dp),
        ) {
            val shape = RoundedCornerShape(7.dp)
            val tile = @Composable { colour: androidx.compose.ui.graphics.Color -> Box(Modifier.size(15.dp).background(colour, RoundedCornerShape(4.dp))) }
            Column(Modifier.fillMaxWidth().background(c.pc, shape).padding(7.dp), Arrangement.spacedBy(8.dp)) {
                Box(Modifier.fillMaxWidth(0.6f).height(5.dp).background(c.pcMark, CircleShape))
                Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) { repeat(3) { tile(c.pcTile) } }
            }
            Row(Modifier.fillMaxWidth().background(c.phone, shape).padding(7.dp), Arrangement.spacedBy(5.dp)) { repeat(3) { tile(c.phoneTile) } }
            Box(Modifier.fillMaxWidth().height(17.dp).background(c.fill, shape))
        }
        Fitting(theme.name, 14, Modifier.padding(vertical = 7.dp), if (chosen) FontWeight.SemiBold else FontWeight.Medium, TextAlign.Center, 1, if (chosen) accent else colours.text)
    }
}

// --- steering -----------------------------------------------------------------------------------------------

@Composable
fun TouchpadSettings(model: AppModel, state: UiState) {
    val s = state.settings
    val change = model::change
    Page(stringResource(R.string.set_touchpad), model::back, { TryOut(model, state, false, it) }) {
        Group {
            Speed(R.string.set_pointer_speed, s.pointerSpeed) { value -> change { it.copy(pointerSpeed = value) } }
            Speed(R.string.set_scroll_speed, s.scrollSpeed) { value -> change { it.copy(scrollSpeed = value) } }
            Choice(R.string.set_scroll_natural, R.string.set_scroll_natural_more, s.scrollNatural) { on -> change { it.copy(scrollNatural = on) } }
            Choice(R.string.set_scroll_edge, R.string.set_scroll_edge_more, s.scrollEdge) { on -> change { it.copy(scrollEdge = on) } }
            Choice(R.string.set_tap, R.string.set_tap_more, s.tapToClick) { on -> change { it.copy(tapToClick = on) } }
            Choice(R.string.set_haptics, null, s.haptics) { on -> change { it.copy(haptics = on) } }
            Choice(R.string.set_volume_keys, R.string.set_volume_keys_more, s.volumeKeys) { on -> change { it.copy(volumeKeys = on) } }
        }
        Reset(s, { it.copy(pointerSpeed = 1f, scrollSpeed = 1f, scrollNatural = true, scrollEdge = false, tapToClick = true, haptics = true, volumeKeys = true) }, change)
        Spacer(Modifier.height(10.dp))
        Group { Entry(stringResource(R.string.set_gestures), stringResource(R.string.set_gestures_more), R.drawable.ic_finger, onClick = { model.show(Screen.GESTURES) }) { Ic(R.drawable.ic_forward, size = 20.dp) } }
    }
}

@Composable
fun AirSettings(model: AppModel, state: UiState) {
    val s = state.settings
    val change = model::change
    Page(stringResource(R.string.set_air), model::back, { TryOut(model, state, true, it) }) {
        Group {
            Speed(R.string.set_air_speed, s.airSpeed) { value -> change { it.copy(airSpeed = value) } }
            Level(R.string.set_air_calm, R.string.set_air_calm_more, s.airCalm, 0f..1f, null) { value -> change { it.copy(airCalm = value) } }
            Choice(R.string.set_air_hold, R.string.set_air_hold_more, s.airHold) { on -> change { it.copy(airHold = on) } }
        }
        Reset(s, { it.copy(airSpeed = 1f, airCalm = 0.5f, airHold = false) }, change)
    }
}

/** Only there when something differs from the way it was. */
@Composable
private fun Reset(settings: Settings, normal: (Settings) -> Settings, change: ((Settings) -> Settings) -> Unit) {
    if (normal(settings) != settings) WordButton(stringResource(R.string.set_reset), Modifier.padding(top = 4.dp), R.drawable.ic_restore) { change(normal) }
}

/** The pointer can be tried without leaving the settings. */
@Composable
private fun TryOut(model: AppModel, state: UiState, air: Boolean, modifier: Modifier) {
    if (state.link == LinkState.CONNECTED) Pad(model, state, air, true, modifier)
    else Box(modifier) { Picture(if (air) Motif.AIR else Motif.TOUCHPAD, state, Modifier.matchParentSize()) }
}

/** What the fingers do is drawn, not only described. */
@Composable
fun GesturesScreen(model: AppModel) = Page(stringResource(R.string.set_gestures), model::back) {
    Section(R.string.tab_touchpad)
    Group { for (gesture in GESTURES) GestureRow(gesture) }
    Section(R.string.tab_air)
    Group { for (gesture in AIR_GESTURES) GestureRow(gesture) }
}

private class Gesture(val sign: Sign, val name: Int, val effect: Int)

private val GESTURES = listOf(
    Gesture(Sign.MOVE, R.string.gesture_move, R.string.gesture_move_does), Gesture(Sign.TAP, R.string.gesture_tap, R.string.gesture_tap_does),
    Gesture(Sign.DRAG, R.string.gesture_drag, R.string.gesture_drag_does), Gesture(Sign.TAP_TWO, R.string.gesture_two_tap, R.string.gesture_two_tap_does),
    Gesture(Sign.TWO, R.string.gesture_two, R.string.gesture_two_does), Gesture(Sign.PINCH, R.string.gesture_pinch, R.string.gesture_pinch_does),
    Gesture(Sign.TAP_THREE, R.string.gesture_three_tap, R.string.gesture_three_tap_does), Gesture(Sign.SIDE, R.string.gesture_three_side, R.string.gesture_three_side_does),
    Gesture(Sign.UP, R.string.gesture_three_up, R.string.gesture_three_up_does),
)

private val AIR_GESTURES = listOf(
    Gesture(Sign.PHONE, R.string.gesture_air_move, R.string.gesture_move_does), Gesture(Sign.TAP, R.string.gesture_tap, R.string.gesture_tap_does),
    Gesture(Sign.PHONE_HELD, R.string.gesture_air_drag, R.string.gesture_drag_does), Gesture(Sign.TAP_TWO, R.string.gesture_two_tap, R.string.gesture_two_tap_does),
    Gesture(Sign.TWO, R.string.gesture_two, R.string.gesture_two_does),
)

@Composable
private fun GestureRow(gesture: Gesture) = Row(Modifier.row().padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
    GestureSign(gesture.sign, Modifier.size(74.dp, 54.dp))
    Column(Modifier.padding(start = 14.dp), Arrangement.spacedBy(2.dp)) {
        Text(stringResource(gesture.effect), fontSize = 16.sp, lineHeight = 21.sp, fontWeight = FontWeight.Medium)
        Hint(stringResource(gesture.name))
    }
}

// --- phone and PC together ----------------------------------------------------------------------------------

@Composable
fun NoticesSettings(model: AppModel, state: UiState) {
    val s = state.settings
    val change = model::change
    Page(stringResource(R.string.set_notices), model::back, picture = { Picture(Motif.NOTICES, state, it) }) {
        Group {
            PermissionChoice(R.string.feature_notifications, null, s.notifications, Permission.NOTIFICATIONS, icon = R.drawable.ic_bell) { on -> change { it.copy(notifications = on) } }
            if (s.notifications) Entry(stringResource(R.string.apps_title), stringResource(R.string.apps_more), R.drawable.ic_grid, onClick = { model.show(Screen.SET_APPS) }) { Ic(R.drawable.ic_forward, size = 20.dp) }
            PermissionChoice(R.string.feature_sms, R.string.feature_sms_more, s.messages, Permission.SMS, icon = R.drawable.ic_message) { on -> change { it.copy(messages = on) } }
            PermissionChoice(R.string.feature_calls, R.string.feature_calls_more, s.calls, Permission.CALLS, icon = R.drawable.ic_call) { on -> change { it.copy(calls = on) } }
        }
        Spacer(Modifier.height(10.dp))
        Group { Choice(R.string.feature_pc_battery, R.string.feature_pc_battery_more, s.pcBattery, R.drawable.ic_bolt) { on -> change { it.copy(pcBattery = on) } } }
    }
}

@Composable
fun SharingSettings(model: AppModel, state: UiState) {
    val s = state.settings
    val change = model::change
    Page(stringResource(R.string.set_sharing), model::back, picture = { Picture(Motif.SHARING, state, it) }) {
        Group {
            Choice(R.string.feature_clipboard_from, null, s.clipboardFromPc, R.drawable.ic_receive) { on -> change { it.copy(clipboardFromPc = on) } }
            // the helper sees at once what is copied, and otherwise Android only lets the app read it that is in front
            val helped = model.hub.helper.running.collectAsStateWithLifecycle().value != null
            Choice(R.string.feature_clipboard_to, if (helped) R.string.feature_clipboard_to_more else R.string.feature_clipboard_open_more, s.clipboardToPc, R.drawable.ic_clipboard) { on -> change { it.copy(clipboardToPc = on) } }
            PermissionChoice(R.string.feature_links, R.string.feature_links_more, s.openLinks, Permission.OVERLAY, icon = R.drawable.ic_link) { on -> change { it.copy(openLinks = on) } }
        }
        Section(R.string.waiting_for)
        Joined(
            listOf(0 to R.string.waiting_never, 1 to R.string.waiting_hour, 24 to R.string.waiting_day, 168 to R.string.waiting_week, -1 to R.string.waiting_ever).map { (hours, name) -> Triple(hours, stringResource(name), null) },
            s.waitFor, Modifier.fillMaxWidth(), colours.card,
        ) { hours -> change { it.copy(waitFor = hours) } }
        Hint(stringResource(if (s.waitFor == 0) R.string.waiting_for_never else R.string.waiting_for_more), Modifier.padding(horizontal = 4.dp, vertical = 8.dp))
        Spacer(Modifier.height(4.dp))
        Group { Choice(R.string.feature_pc_media, R.string.feature_pc_media_more, s.mediaNotification, R.drawable.ic_music) { on -> change { it.copy(mediaNotification = on) } } }
    }
}

/** What the PC may see and do here. */
@Composable
fun RightsSettings(model: AppModel, state: UiState) {
    val s = state.settings
    val change = model::change
    val helper = model.hub.helper
    val runs = helper.running.collectAsStateWithLifecycle().value != null
    val unasked = Casts.unasked(LocalContext.current)
    Page(stringResource(R.string.set_rights), model::back, picture = { Picture(Motif.RIGHTS, state, it) }) {
        Group {
            PermissionChoice(R.string.feature_files, R.string.feature_files_more, s.browsing, Permission.FILES, icon = R.drawable.ic_folder) { on -> change { it.copy(browsing = on) } }
            PermissionChoice(R.string.feature_control, R.string.feature_control_more, s.control, Permission.CONTROL, icon = R.drawable.ic_pointer) { on -> change { it.copy(control = on) } }
            Choice(R.string.feature_casts, R.string.feature_casts_more, s.casts, R.drawable.ic_cast) { on -> change { it.copy(casts = on) } }
            // only the helper can bring this about, but Android remembers it without the helper
            if (s.casts && (runs || helper.known || unasked || !s.screenAtOnce)) Choice(R.string.feature_screen_at_once, R.string.feature_screen_at_once_more, s.screenAtOnce, R.drawable.ic_eye) { on -> change { it.copy(screenAtOnce = on) } }
            PermissionChoice(R.string.feature_apps, R.string.feature_apps_more, s.apps, Permission.OVERLAY, icon = R.drawable.ic_grid) { on -> change { it.copy(apps = on) } }
            Choice(R.string.feature_switches, R.string.feature_switches_more, s.switches, R.drawable.ic_sliders) { on -> change { it.copy(switches = on) } }
            PermissionChoice(R.string.feature_phone_media, null, s.phoneMedia, Permission.NOTIFICATIONS, icon = R.drawable.ic_music) { on -> change { it.copy(phoneMedia = on) } }
            Choice(R.string.feature_battery, null, s.battery, R.drawable.ic_bolt) { on -> change { it.copy(battery = on) } }
        }
        Section(R.string.helper)
        Group {
            Entry(stringResource(if (runs) R.string.helper_runs else R.string.helper_off), stringResource(if (runs) R.string.helper_runs_more else R.string.helper_off_more), R.drawable.ic_wand) {
                if (runs) QuietButton(stringResource(R.string.helper_stop), onClick = helper::stopHelper)
            }
            // both are only possible with its rights
            helper.stays.collectAsStateWithLifecycle().value?.let { stays -> if (runs) Choice(R.string.helper_stays, R.string.helper_stays_more, stays, R.drawable.ic_lock, helper::stay) }
            if (helper.fromAfar != null && (runs || s.helperWireless)) Choice(R.string.helper_wireless, R.string.helper_wireless_more, s.helperWireless, R.drawable.ic_wifi) { on -> helper.startFromAfar(on) }
            if (runs || helper.known) {
                Choice(R.string.feature_windows, R.string.feature_windows_more, s.windows, R.drawable.ic_open) { on -> change { it.copy(windows = on) } }
                if (s.windows) Choice(R.string.feature_windows_locked, R.string.feature_windows_locked_more, s.windowsLocked, R.drawable.ic_lock) { on -> change { it.copy(windowsLocked = on) } }
            }
        }
    }
}

@Composable
fun ConnectionSettings(model: AppModel, state: UiState) = Page(stringResource(R.string.set_connection), model::back) {
    val battery = rememberPermissions(Permission.BATTERY)
    Way(model, state)
    if (model.hub.network.far.possible) FromAnywhere(model, state)
    Section(R.string.set_background_section)
    Group {
        Choice(R.string.set_background, R.string.set_background_more, state.settings.background) { on -> model.change { it.copy(background = on) } }
        if (state.settings.background) {
            // whoever may read the notifications is kept alive by Android without showing one
            val context = LocalContext.current
            val reads = rememberPermissions(Permission.NOTIFICATIONS).granted
            if (reads) Choice(R.string.set_status_note, R.string.set_status_note_more, state.settings.statusNote) { on -> model.change { it.copy(statusNote = on) } }
            else Entry(stringResource(R.string.set_status_note_must), stringResource(R.string.set_status_note_must_more)) {
                QuietButton(stringResource(R.string.set_status_note_hide)) {
                    val page = Intent(SystemSettings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                        .putExtra(SystemSettings.EXTRA_APP_PACKAGE, context.packageName).putExtra(SystemSettings.EXTRA_CHANNEL_ID, Notes.CONNECTION)
                    runCatching { context.startActivity(page) }
                }
            }
        }
        val held by model.hub.held.collectAsStateWithLifecycle()
        if (state.settings.background && !battery.granted) Entry(stringResource(if (held) R.string.held_title else R.string.set_battery), stringResource(if (held) R.string.held_more else R.string.set_battery_more)) { QuietButton(stringResource(R.string.allow), onClick = battery.ask) }
    }
    Section(R.string.set_pcs)
    Group {
        for (pc in state.pcs) PcEntry(model, pc, pc.id == state.pc?.id)
        Entry(stringResource(R.string.set_pc_add), icon = R.drawable.ic_plus, onClick = { model.show(Screen.CONNECT) })
    }
}

/** The way over the internet: the switch for it, and how far things have got. */
@Composable
private fun FromAnywhere(model: AppModel, state: UiState) {
    val s = state.settings
    val answers by model.hub.internet.answers.collectAsStateWithLifecycle()
    Section(R.string.far_section)
    Group {
        Choice(R.string.far, R.string.far_more, s.far, R.drawable.ic_globe) { on -> model.change { it.copy(far = on) } }
        val pc = state.pc
        if (s.far && pc != null) {
            val answer = answers[pc.id]
            when {
                answer == Internet.Answer.IMPOSSIBLE -> Finding(false, stringResource(R.string.far_impossible, pc.name), stringResource(R.string.far_impossible_more))
                pc.door != null -> Finding(true, stringResource(R.string.far_ready, pc.name), null)
                answer == Internet.Answer.STARTING -> Finding(false, stringResource(R.string.far_starting, pc.name), stringResource(R.string.far_starting_more))
                answer == Internet.Answer.OFF -> Finding(false, stringResource(R.string.far_off, pc.name), stringResource(R.string.far_off_more))
                else -> Finding(false, stringResource(R.string.far_first), stringResource(R.string.far_first_more))
            }
            if (s.background) Choice(R.string.far_always, R.string.far_always_more, s.farAlways) { on -> model.change { it.copy(farAlways = on) } }
        }
    }
    Hint(stringResource(R.string.far_note), Modifier.padding(start = 4.dp, end = 4.dp, top = 10.dp))
}

/** How fast the way to the PC is, and what could be in it. */
@Composable
private fun Way(model: AppModel, state: UiState) {
    val pc = state.pc ?: return
    val links by model.hub.links.collectAsStateWithLifecycle()
    val link = links.find { it.id == pc.id }
    val there = link?.state?.collectAsStateWithLifecycle()?.value == LinkState.CONNECTED
    val path = link?.path?.collectAsStateWithLifecycle()?.value
    val result = model.hub.speed.result.collectAsStateWithLifecycle().value?.takeIf { it.pc == pc.id }
    val measuring = result?.state == SpeedTest.State.MEASURING
    val measured = result?.state == SpeedTest.State.DONE
    // looked up again when the connection comes or goes, or takes another way
    val address = remember(state.link, there, path == null) { model.hub.network.address }
    val vpn = remember(state.link, there, path == null) { model.hub.network.vpn }
    Group {
        Column(Modifier.row().padding(10.dp)) {
            val rate = @Composable { title: Int, value: Double? ->
                Column(Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) {
                    Fitting(stringResource(title), 13, lines = 1)
                    Text(value?.let { if (it >= 100) "%.0f".format(it) else "%.1f".format(it) } ?: "–", fontSize = 30.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                    Hint(stringResource(R.string.way_unit))
                }
            }
            Joint(
                remember(pc.key) { Seam.of(pc.key.fromHex()) }, there, Modifier.fillMaxWidth(), upright = true, searching = measuring, corner = 16.dp, swing = 6.dp, gap = 8.dp,
                first = { rate(R.string.way_from, result?.receiving?.takeIf { measured }) }, second = { rate(R.string.way_to, result?.sending?.takeIf { measured }) },
            )
            Hint(
                when {
                    !there -> stringResource(R.string.way_apart, pc.name)
                    measuring -> stringResource(R.string.way_measuring)
                    measured -> stringResource(verdict(result!!), result.delay)
                    result != null -> stringResource(R.string.way_failed)
                    else -> stringResource(R.string.way_more)
                },
                Modifier.padding(start = 8.dp, top = 12.dp, end = 8.dp, bottom = 12.dp),
            )
            MainButton(stringResource(if (measured) R.string.way_again else R.string.way_measure), Modifier.fillMaxWidth(), R.drawable.ic_wifi, there && !measuring) {
                links.find { it.id == pc.id }?.let(model.hub.speed::measure)
            }
        }
        // out there, it does not matter that there is none
        if (address != null || path == null) Finding(address != null, stringResource(if (address != null) R.string.way_wifi else R.string.way_no_wifi), address?.let { stringResource(R.string.way_address, it) } ?: stringResource(if (state.settings.far && pc.door != null) R.string.way_no_wifi_far else R.string.way_no_wifi_more))
        if (vpn) Finding(there, stringResource(R.string.way_vpn), stringResource(if (there) R.string.way_vpn_fine else R.string.way_vpn_more))
        if (path != null) Finding(true, stringResource(if (path.direct) R.string.status_far else R.string.status_relay), stringResource(if (path.direct) R.string.way_direct else R.string.way_relay, path.trip))
        else if (there && link?.way?.away == true) Finding(true, stringResource(R.string.way_far), stringResource(R.string.way_far_more, pc.far))
        if (movesBlocked(model, state)) Finding(false, stringResource(R.string.overlay_half, pc.name), stringResource(R.string.overlay_half_more))
        if (!there && !state.apart && address != null) Finding(false, stringResource(R.string.way_silent, pc.name), stringResource(R.string.way_silent_more))
    }
}

private fun verdict(result: SpeedTest.Result): Int {
    val slow = minOf(result.sending, result.receiving)
    return when {
        slow < 15 -> R.string.way_poor
        result.delay > 40 -> R.string.way_sluggish
        slow < 60 -> R.string.way_good
        else -> R.string.way_very_good
    }
}

@Composable
private fun Finding(fine: Boolean, title: String, text: String?) = Entry(title, text) {
    Ic(if (fine) R.drawable.ic_check else R.drawable.ic_warning, tint = if (fine) colours.accent else colours.warn)
}

@Composable
private fun PcEntry(model: AppModel, pc: Pc, used: Boolean) {
    var menu by remember { mutableStateOf(false) }
    var asking by remember { mutableStateOf(false) }
    var naming by rememberSaveable { mutableStateOf(false) }
    var reaching by rememberSaveable { mutableStateOf(false) }
    val refused by model.hub.refused.collectAsStateWithLifecycle()
    val how = if (pc.apart) stringResource(R.string.pc_apart_here) else if (pc.id in refused) stringResource(R.string.pc_apart_there) else if (used) stringResource(R.string.pc_used) else pc.address
    Entry(pc.name, how, R.drawable.ic_monitor, onClick = if (used) null else ({ model.use(pc) })) {
        Box {
            IconAction(R.drawable.ic_more, stringResource(R.string.more)) { menu = true }
            Menu(menu, { menu = false }) {
                if (!used) MenuItem(stringResource(R.string.pc_use), R.drawable.ic_check) { menu = false; model.use(pc) }
                MenuItem(stringResource(if (pc.apart) R.string.pc_connect else R.string.pc_disconnect), if (pc.apart) R.drawable.ic_link else R.drawable.ic_unlink) { menu = false; model.part(pc, !pc.apart) }
                MenuItem(stringResource(R.string.pc_name), R.drawable.ic_edit) { menu = false; naming = true }
                MenuItem(stringResource(R.string.pc_far), R.drawable.ic_globe) { menu = false; reaching = true }
                MenuItem(stringResource(R.string.pc_remove), R.drawable.ic_trash) { menu = false; asking = true }
            }
        }
    }
    if (asking) Question(stringResource(R.string.pc_remove_title, pc.name), stringResource(R.string.pc_remove_text), stringResource(R.string.remove), { asking = false }) { model.remove(pc) }
    if (naming) Ask(stringResource(R.string.pc_name_title), stringResource(R.string.pc_name_more), pc.name, pc.ownName.ifEmpty { pc.name }, stringResource(R.string.save), { naming = false }) { name -> model.hub.link(pc.id)?.call(name) }
    if (reaching) Ask(stringResource(R.string.pc_far_title), stringResource(R.string.pc_far_more), pc.far, stringResource(R.string.pc_far_hint), stringResource(R.string.save), { reaching = false }, KeyboardType.Uri) { far -> model.hub.link(pc.id)?.reach(far) }
}

/** Not everybody knows where Android hides them. */
@Composable
fun WidgetSettings(model: AppModel, state: UiState) = Page(stringResource(R.string.set_widgets), model::back, picture = { Picture(Motif.WIDGETS, state, it) }) {
    val context = LocalContext.current
    val manager = remember { AppWidgetManager.getInstance(context) }
    // some home screens do not take them from an app
    val direct = remember { manager?.isRequestPinAppWidgetSupported == true }
    Hint(stringResource(if (direct) R.string.set_widgets_help else R.string.set_widgets_by_hand), Modifier.padding(start = 4.dp, end = 4.dp, bottom = 12.dp))
    Group {
        for (widget in Widgets.all) Entry(stringResource(widget.title), stringResource(widget.description), onClick = if (!direct) null else ({
            // the home screen only asks for the tools by itself when the widget comes from its own list
            manager.requestPinAppWidget(ComponentName(context, widget.javaClass), null, if (widget is ToolsWidget) WidgetActivity.after(context) else null)
        })) { if (direct) Ic(R.drawable.ic_plus) }
    }
}
