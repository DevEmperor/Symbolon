package net.devemperor.symbolon.ui

import android.os.SystemClock
import android.text.format.DateUtils
import android.text.format.Formatter
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.edit
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.text.DateFormat
import kotlinx.coroutines.delay
import net.devemperor.symbolon.AppModel
import net.devemperor.symbolon.HomeCard
import net.devemperor.symbolon.Identity
import net.devemperor.symbolon.PcLink
import net.devemperor.symbolon.Permission
import net.devemperor.symbolon.R
import net.devemperor.symbolon.Screen
import net.devemperor.symbolon.Tab
import net.devemperor.symbolon.UiState
import net.devemperor.symbolon.core.Seam
import net.devemperor.symbolon.features.Internet
import net.devemperor.symbolon.features.PcCommand
import net.devemperor.symbolon.features.PcInfo
import net.devemperor.symbolon.features.SaveActivity
import net.devemperor.symbolon.features.Transfer
import net.devemperor.symbolon.media.Cast
import net.devemperor.symbolon.media.PcView
import net.devemperor.symbolon.net.LinkState
import net.devemperor.symbolon.net.fromHex

/** The pair on top: what the PC is doing on its half, what this phone can send on the other. Below it the ways to steer, and the commands. */
@Composable
fun HomePage(model: AppModel, state: UiState) {
    val links by model.hub.links.collectAsStateWithLifecycle()
    val link = links.find { it.id == state.pc?.id } ?: return
    val channel by link.state.collectAsStateWithLifecycle()
    val there = channel == LinkState.CONNECTED
    val pair: @Composable ColumnScope.() -> Unit = {
        Header(model, state, link, there)
        TheJoint(model, state, link, there)
        val infos by model.hub.pcStatus.info.collectAsStateWithLifecycle()
        infos[link.id]?.takeIf { there && it.plan.isNotEmpty() }?.let { info -> Column(Modifier.padding(top = 10.dp)) { Planned(info) { model.hub.pcControl.plan(link, "", 0) } } }
        UpdateCard(model)
        // one thing after the other
        if (!HeldBack(model) && !MissingPermissions(model)) FarOffer(model, state, link)
    }
    val rest: @Composable ColumnScope.() -> Unit = {
        Waits(model, link)
        for (card in state.settings.homeOrder) if (card !in state.settings.homeHidden) key(card) {
            when (card) {
                HomeCard.STEERING -> Steering(model)
                HomeCard.FOR_EACH_OTHER -> if (there) ForEachOther(model, state, link)
                HomeCard.NOTES -> LatestNotes(model)
                HomeCard.TRANSFERS -> Transfers(model)
                HomeCard.COMMANDS -> if (there) Commands(model, link)
            }
        }
        WordButton(stringResource(R.string.home_arrange), Modifier.align(Alignment.CenterHorizontally).padding(top = 14.dp)) { model.show(Screen.HOME_CARDS) }
    }
    BoxWithConstraints(Modifier.fillMaxSize(), Alignment.TopCenter) {
        if (maxWidth > 640.dp) Row(Modifier.widthIn(max = 1180.dp).fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp), Arrangement.spacedBy(16.dp)) {
            Column(Modifier.weight(1f), content = pair)
            Column(Modifier.weight(1f).padding(top = 12.dp, bottom = 20.dp), content = rest)
        } else Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
            pair()
            rest()
            Spacer(Modifier.height(20.dp))
        }
    }
}

@Composable
private fun Header(model: AppModel, state: UiState, link: PcLink, there: Boolean) {
    val infos by model.hub.pcStatus.info.collectAsStateWithLifecycle()
    val info = infos[link.id]
    var menu by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().padding(start = 4.dp, top = 12.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(link.pc.name, Modifier.semantics { heading() }, fontSize = 28.sp, fontWeight = FontWeight.SemiBold, lineHeight = 34.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val battery = info?.battery?.takeIf { there }?.let { stringResource(if (info.charging) R.string.widget_charging else R.string.widget_battery, it) }
            val path by link.path.collectAsStateWithLifecycle()
            val plain = if (there && state.link == LinkState.CONNECTING) stringResource(R.string.status_connected) else connectionWord(state)
            val word = path?.takeIf { there && !state.paused }?.let { stringResource(if (it.direct) R.string.status_far else R.string.status_relay) } ?: plain
            Hint(if (battery == null) word else stringResource(R.string.home_status, word, battery))
        }
        Box {
            val several = state.pcs.size > 1
            IconAction(if (several) R.drawable.ic_device else R.drawable.ic_more, stringResource(if (several) R.string.overlay_other_pc else R.string.more), tint = colours.text) { menu = true }
            Menu(menu, { menu = false }) {
                if (several) for (pc in state.pcs) MenuItem(pc.name, R.drawable.ic_monitor, pc.id == link.id) {
                    menu = false
                    if (pc.id != link.id) model.use(pc)
                }
                MenuItem(stringResource(R.string.set_pc_add), R.drawable.ic_plus) { menu = false; model.show(Screen.CONNECT) }
                MenuItem(stringResource(if (link.pc.apart) R.string.pc_connect else R.string.pc_disconnect), if (link.pc.apart) R.drawable.ic_link else R.drawable.ic_unlink) {
                    menu = false
                    model.part(link.pc, !link.pc.apart)
                }
                MenuItem(stringResource(R.string.set_connection), R.drawable.ic_wifi) { menu = false; model.show(Screen.SET_CONNECTION) }
            }
        }
    }
}

@Composable
private fun TheJoint(model: AppModel, state: UiState, link: PcLink, there: Boolean) {
    val seam = remember(link.pc.key) { Seam.of(link.pc.key.fromHex()) }
    val transfers by model.hub.sharing.transfers.collectAsStateWithLifecycle()
    Joint(
        seam, there, Modifier.fillMaxWidth(), searching = !there && !state.apart, progress = transfers.find { it.state == Transfer.State.RUNNING }?.progress,
        first = {
            Column(Modifier.padding(start = 14.dp, top = 14.dp, end = 14.dp, bottom = 8.dp)) {
                if (there) PcHalf(model, link) else Column(Modifier.padding(6.dp)) { Apart(model, state, TextAlign.Start) }
            }
        },
        second = { Column(Modifier.padding(start = 14.dp, top = 8.dp, end = 14.dp, bottom = 14.dp)) { PhoneHalf(model, link, there) } },
    )
}

// --- the half of the PC -------------------------------------------------------------------------------------

@Composable
private fun PcHalf(model: AppModel, link: PcLink) {
    val context = LocalContext.current
    val infos by model.hub.pcStatus.info.collectAsStateWithLifecycle()
    val info = infos[link.id] ?: PcInfo()
    val shells by model.hub.terminals.shells.collectAsStateWithLifecycle()
    var power by remember { mutableStateOf(false) }
    Playing(model, link)
    Row(Modifier.height(IntrinsicSize.Min), Arrangement.spacedBy(6.dp)) {
        val tile = @Composable { icon: Int, name: Int, act: () -> Unit -> Tile(icon, stringResource(name), Half.PC, onClick = act) }
        if (info.locked && "unlock" in info.power) tile(R.drawable.ic_unlock, R.string.tool_unlock) {
            Identity.confirm(context, context.getString(R.string.pc_unlock_who, link.pc.name)) { model.hub.pcControl.power(link, "unlock") }
        } else tile(R.drawable.ic_lock, R.string.tool_lock) { model.hub.pcControl.power(link, "lock") }
        if (info.power.any { it != "unlock" } || info.plans.isNotEmpty()) tile(R.drawable.ic_power, R.string.pc_power) { power = true }
        // an older PC program knows nothing about it
        if (link.id in shells) tile(R.drawable.ic_terminal, R.string.terminal) { model.show(Screen.TERMINAL) }
        tile(if (info.ringing) R.drawable.ic_stop else R.drawable.ic_bell, if (info.ringing) R.string.command_stop else R.string.tool_ring) { model.hub.pcStatus.ring(link, !info.ringing) }
    }
    if (power) PowerDialog(info, { power = false }, { action, minutes -> model.hub.pcControl.plan(link, action, minutes) }) { model.hub.pcControl.power(link, it) }
}

/** What the PC plays, and how loudly. The rest is on the page of the remote control. */
@Composable
private fun Playing(model: AppModel, link: PcLink) {
    val media = model.hub.media
    val everywhere by media.players.collectAsStateWithLifecycle()
    val covers by media.covers.collectAsStateWithLifecycle()
    val sounds by media.sound.collectAsStateWithLifecycle()
    val players = everywhere[link.id].orEmpty()
    val player = players.find { it.playing } ?: players.firstOrNull()
    if (player != null) Row(Modifier.fillMaxWidth().padding(bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f).clip(RoundedCornerShape(14.dp)).clickable(role = Role.Button) { model.open(Tab.REMOTE) }.padding(end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            val cover = covers[player.art]
            // with three buttons and large letters, the title needs the place more
            val covered = !player.lengthy || LocalDensity.current.fontScale <= 1.15f
            if (covered && cover != null) Image(cover.asImageBitmap(), null, Modifier.size(58.dp).clip(RoundedCornerShape(12.dp)), contentScale = ContentScale.Crop)
            else if (covered) Box(Modifier.size(58.dp).background(colours.pcTile, RoundedCornerShape(12.dp)), Alignment.Center) { Ic(R.drawable.ic_music, tint = colours.pcMark) }
            Column(Modifier.padding(start = if (covered) 12.dp else 4.dp)) {
                Text(player.title.ifEmpty { player.name }, fontSize = 16.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold, maxLines = if (player.lengthy) 2 else 1, overflow = TextOverflow.Ellipsis)
                val who = player.artist.ifEmpty { player.album }.ifEmpty { if (player.title.isEmpty()) "" else player.name }
                if (who.isNotEmpty()) Text(who,color = colours.dim, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        if (player.lengthy) SkipAction(media, link, player, false, colours.pcMark)
        Box(Modifier.size(52.dp).press(CircleShape) { media.control(link, player, "play-pause") }.background(colours.pcTile), Alignment.Center) {
            Ic(if (player.playing) R.drawable.ic_pause else R.drawable.ic_play, stringResource(if (player.playing) R.string.remote_pause else R.string.remote_play), size = 26.dp, tint = colours.pcMark)
        }
        if (player.lengthy) SkipAction(media, link, player, true, colours.pcMark)
        else IconAction(R.drawable.ic_next, stringResource(R.string.remote_track_next), tint = colours.pcMark, enabled = player.canNext) { media.control(link, player, "next") }
    }
    val output = sounds[link.id]?.output
    if (output != null) Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        IconAction(if (output.muted) R.drawable.ic_muted else R.drawable.ic_volume, stringResource(if (output.muted) R.string.remote_unmute else R.string.remote_mute),
            tint = if (output.muted) colours.accent else colours.pcMark) { media.setVolume(link, output, muted = !output.muted) }
        val name = stringResource(R.string.remote_volume)
        ThinSlider(output.volume.toFloat(), { media.setVolume(link, output, volume = it.toInt()) }, Modifier.weight(1f).padding(start = 4.dp).semantics { contentDescription = name },
            0f..maxOf(100, output.volume).toFloat(), filled = colours.pcMark)
        Text(stringResource(R.string.percent, output.volume), Modifier.padding(start = 8.dp).widthIn(min = 44.dp), color = colours.dim, fontSize = 14.sp, maxLines = 1, style = tabular, textAlign = TextAlign.End)
    }
}

enum class Half { PC, PHONE }

/** One of the buttons on a half. Their colour says on which device something happens. */
@Composable
fun RowScope.Tile(icon: Int, name: String, half: Half, enabled: Boolean = true, onClick: () -> Unit) = Column(
    Modifier.weight(1f).fillMaxHeight().heightIn(min = 70.dp).press(RoundedCornerShape(14.dp), enabled, onClick = onClick)
        .background(if (half == Half.PC) colours.pcTile else colours.phoneTile).padding(horizontal = 4.dp, vertical = 10.dp),
    Arrangement.spacedBy(6.dp, Alignment.CenterVertically), Alignment.CenterHorizontally,
) {
    Ic(icon, null, tint = if (half == Half.PC) colours.pcMark else colours.phoneMark)
    Fitting(name, 13, align = TextAlign.Center)
}

private val POWER = listOf(
    Triple("screen-off", R.string.power_screen_off, R.drawable.ic_monitor), Triple("sleep", R.string.power_sleep, R.drawable.ic_moon),
    Triple("restart", R.string.power_restart, R.drawable.ic_refresh), Triple("shutdown", R.string.power_shutdown, R.drawable.ic_power),
)

private val PLANS = listOf(
    Triple("pause", R.string.plan_pause, R.drawable.ic_pause), Triple("screen-off", R.string.power_screen_off, R.drawable.ic_monitor), Triple("lock", R.string.tool_lock, R.drawable.ic_lock),
    Triple("sleep", R.string.power_sleep, R.drawable.ic_moon), Triple("shutdown", R.string.power_shutdown, R.drawable.ic_power),
)

/** What the PC does by itself after a while. */
@Composable
private fun SleepTimer(info: PcInfo, close: () -> Unit, plan: (String, Int) -> Unit) = Sheet(stringResource(R.string.plan), close) {
    val able = PLANS.filter { it.first in info.plans }
    var action by rememberSaveable { mutableStateOf(able.first().first) }
    var minutes by rememberSaveable { mutableIntStateOf(30) }
    Hint(stringResource(R.string.plan_more), Modifier.padding(start = 4.dp, end = 4.dp, bottom = 12.dp))
    Group { for ((id, name, icon) in able) Option(stringResource(name), action == id, icon) { action = id } }
    Hint(stringResource(R.string.plan_minutes), Modifier.padding(start = 4.dp, end = 4.dp, top = 14.dp, bottom = 8.dp))
    Joined(listOf(15, 30, 45, 60, 90, 120).map { Triple(it, "$it", null) }, minutes, Modifier.fillMaxWidth()) { minutes = it }
    Spacer(Modifier.height(16.dp))
    MainButton(stringResource(R.string.plan_start), Modifier.fillMaxWidth(), R.drawable.ic_clock) {
        plan(action, minutes)
        close()
    }
}

/** What the PC is about to do, and how to keep it from that. */
@Composable
private fun Planned(info: PcInfo, cancel: () -> Unit) {
    val plan = PLANS.find { it.first == info.plan } ?: return
    var left by remember { mutableIntStateOf(0) }
    LaunchedEffect(info.planAt) {
        while (true) {
            left = ((info.planAt - SystemClock.elapsedRealtime() + 59_999) / 60_000).toInt().coerceAtLeast(1)
            delay(5000)
        }
    }
    Group { Entry(stringResource(plan.second), pluralStringResource(R.plurals.plan_in, left, left), plan.third) { QuietButton(stringResource(R.string.cancel), onClick = cancel) } }
}

/** What cannot be taken back asks once more. */
@Composable
fun PowerDialog(info: PcInfo, close: () -> Unit, plan: (String, Int) -> Unit, act: (String) -> Unit) {
    var timer by remember { mutableStateOf(false) }
    if (timer) return SleepTimer(info, close, plan)
    var sure by remember { mutableStateOf<Pair<String, Int>?>(null) }
    sure?.let { (action, name) ->
        return Question(stringResource(if (action == "restart") R.string.power_restart_ask else R.string.power_shutdown_ask), stringResource(R.string.power_ask_more), stringResource(name), close) { act(action) }
    }
    Sheet(stringResource(R.string.pc_power), close) {
        for (pair in POWER.filter { it.first in info.power }.chunked(2)) Row(Modifier.height(IntrinsicSize.Min).padding(bottom = 6.dp), Arrangement.spacedBy(6.dp)) {
            for ((action, name, icon) in pair) Tile(icon, stringResource(name), Half.PC) {
                if (action == "restart" || action == "shutdown") sure = action to name
                else {
                    act(action)
                    close()
                }
            }
        }
        if (info.plans.isEmpty()) return@Sheet
        Spacer(Modifier.height(4.dp))
        if (info.plan.isNotEmpty()) Planned(info) { plan("", 0) }
        else Group { Entry(stringResource(R.string.plan), stringResource(R.string.plan_more), R.drawable.ic_clock, onClick = { timer = true }) { Ic(R.drawable.ic_forward, size = 20.dp) } }
    }
}

// --- the half of the phone ----------------------------------------------------------------------------------

@Composable
private fun PhoneHalf(model: AppModel, link: PcLink, there: Boolean) {
    val send = rememberSending(model, link)
    val settings by model.hub.settings.collectAsStateWithLifecycle()
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        // files can wait until the PC is back
        val able = there || settings.waitFor != 0
        Row(Modifier.height(IntrinsicSize.Min).alpha(if (able) 1f else 0.5f), Arrangement.spacedBy(6.dp)) {
            Tile(R.drawable.ic_file, stringResource(R.string.home_files), Half.PHONE, able) { send.files() }
            Tile(R.drawable.ic_photos, stringResource(R.string.home_photos), Half.PHONE, able) { send.photos() }
            Tile(R.drawable.ic_camera, stringResource(R.string.home_camera), Half.PHONE, able) { send.camera() }
        }
        Row(Modifier.height(IntrinsicSize.Min).alpha(if (there) 1f else 0.5f), Arrangement.spacedBy(6.dp)) {
            val wide = @Composable { icon: Int, name: Int, act: () -> Unit ->
                Row(Modifier.weight(1f).fillMaxHeight().heightIn(min = 50.dp).press(RoundedCornerShape(14.dp), there, onClick = act).background(colours.phoneTile).padding(horizontal = 12.dp, vertical = 8.dp),
                    Arrangement.Center, Alignment.CenterVertically) {
                    Ic(icon, null, size = 20.dp, tint = colours.phoneMark)
                    Fitting(stringResource(name), 14, Modifier.padding(start = 8.dp))
                }
            }
            wide(R.drawable.ic_clipboard, R.string.send_clipboard) { model.hub.clipboards.send(link) }
            wide(R.drawable.ic_receive, R.string.get_clipboard) { model.hub.clipboards.ask(link) }
        }
    }
}

// --- below --------------------------------------------------------------------------------------------------

/** Android has cut the connection while the screen was off, and there is a way to keep it from that. */
@Composable
private fun HeldBack(model: AppModel): Boolean {
    val held by model.hub.held.collectAsStateWithLifecycle()
    val battery = rememberPermissions(Permission.BATTERY)
    if (!held || battery.granted) return false
    Suggestion(R.drawable.ic_bolt, colours.warn, R.string.held_title, R.string.held_more) {
        WordButton(stringResource(R.string.held_leave)) { model.hub.setHeld(false) }
        QuietButton(stringResource(R.string.allow), onClick = battery.ask)
    }
    return true
}

/** Something the user has to know, and two answers to it. */
@Composable
private fun Suggestion(icon: Int, tint: Color, title: Int, more: Int, answers: @Composable RowScope.() -> Unit) =
    Column(Modifier.padding(top = 10.dp).fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(colours.card).padding(start = 14.dp, top = 12.dp, bottom = 12.dp, end = 14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Plate(icon, tint = tint)
            Column(Modifier.weight(1f).padding(start = 14.dp)) {
                Text(stringResource(title), fontSize = 16.sp, lineHeight = 21.sp)
                Hint(stringResource(more))
            }
        }
        Row(Modifier.align(Alignment.End).padding(top = 10.dp), Arrangement.spacedBy(4.dp), content = answers)
    }

/** That there is a way over the internet, until somebody has answered. Only if the PC knows it as well. */
@Composable
private fun FarOffer(model: AppModel, state: UiState, link: PcLink) {
    val store = model.hub.store
    val answers by model.hub.internet.answers.collectAsStateWithLifecycle()
    var asked by remember { mutableStateOf(store.getBoolean("farAsked", false)) }
    if (asked || state.settings.far || !model.hub.network.far.possible || answers[link.id].let { it == null || it == Internet.Answer.IMPOSSIBLE }) return
    val done = {
        asked = true
        store.edit { putBoolean("farAsked", true) }
    }
    Suggestion(R.drawable.ic_globe, colours.accent, R.string.far_offer, R.string.far_offer_more) {
        WordButton(stringResource(R.string.not_now), onClick = done)
        QuietButton(stringResource(R.string.settings)) {
            done()
            model.show(Screen.SET_CONNECTION)
        }
    }
}

/** Shown until everything is allowed or somebody does not want to see it any more. */
@Composable
private fun MissingPermissions(model: AppModel): Boolean {
    val context = LocalContext.current
    val store = model.hub.store
    var missing by remember { mutableStateOf(0) }
    var hidden by remember { mutableStateOf(store.getInt("permissionsLeft", 0)) }
    LifecycleResumeEffect(Unit) {
        missing = Permission.entries.count { !it.granted(context) }
        onPauseOrDispose {}
    }
    if (missing == 0 || missing <= hidden) return false
    Row(
        Modifier.padding(top = 10.dp).fillMaxWidth().press(RoundedCornerShape(18.dp)) { model.show(Screen.SET_PERMISSIONS) }.background(colours.card).padding(start = 14.dp, top = 6.dp, bottom = 6.dp, end = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Plate(R.drawable.ic_warning, tint = colours.warn)
        Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
            Text(pluralStringResource(R.plurals.home_missing, missing, missing), fontSize = 16.sp, lineHeight = 21.sp)
            Hint(stringResource(R.string.home_missing_more))
        }
        IconAction(R.drawable.ic_close, stringResource(R.string.home_missing_hide)) {
            hidden = missing
            store.edit { putInt("permissionsLeft", missing) }
        }
    }
    return true
}

@Composable
private fun Steering(model: AppModel) {
    Row(Modifier.padding(top = 12.dp).fillMaxWidth().height(IntrinsicSize.Min), Arrangement.spacedBy(8.dp)) {
        TouchpadCard(Modifier.weight(1.35f).fillMaxHeight()) { model.open(Tab.TOUCHPAD) }
        Column(Modifier.weight(1f), Arrangement.spacedBy(8.dp)) {
            Way(R.drawable.ic_air, R.string.tab_air) { model.open(Tab.AIR) }
            Way(R.drawable.ic_keyboard, R.string.tab_keyboard) { model.openKeyboard() }
            Way(R.drawable.ic_remote, R.string.tab_remote) { model.open(Tab.REMOTE) }
        }
    }
}

/** What one of the two can be for the other: the PC a second screen and loudspeakers for the phone, the phone camera and microphone for the PC. */
@Composable
private fun ForEachOther(model: AppModel, state: UiState, link: PcLink) {
    val infos by model.hub.pcStatus.info.collectAsStateWithLifecycle()
    val screen = model.hub.pcScreen
    val heard by screen.heard.collectAsStateWithLifecycle()
    val sound = heard?.takeIf { it.pc == link.id }
    val on = sound != null && sound.phase != PcView.Phase.OVER
    if (infos[link.id]?.screen == true) Pair {
        Way(R.drawable.ic_monitor, R.string.pc_screen, Modifier.weight(1f).fillMaxHeight()) { model.show(Screen.PC_SCREEN) }
        Way(R.drawable.ic_headphones, if (sound?.phase == PcView.Phase.ASKING) R.string.pc_sound_asks else if (on) R.string.pc_sound_stop else R.string.pc_sound, Modifier.weight(1f).fillMaxHeight(), on) {
            if (on) screen.silence() else screen.listen(link)
        }
    }
    if (state.settings.casts) {
        val casts = model.hub.casts
        val all by casts.all.collectAsStateWithLifecycle()
        val runs = { source: Cast.Source -> all.any { it.pc == link && it.agreed && it.source == source } }
        val offer = offering { casts.offer(link, it) }
        Pair {
            Way(R.drawable.ic_webcam, R.string.camera_title, Modifier.weight(1f).fillMaxHeight(), on = runs(Cast.Source.CAMERA)) { model.show(Screen.CAMERA) }
            val talks = runs(Cast.Source.MICROPHONE)
            Way(if (talks) R.drawable.ic_mic else R.drawable.ic_mic_off, if (talks) R.string.microphone_stop else R.string.microphone, Modifier.weight(1f).fillMaxHeight(), talks) {
                if (talks) casts.stop(Cast.Source.MICROPHONE) else offer(Cast.Source.MICROPHONE)
            }
        }
    }
    if (sound?.phase == PcView.Phase.OVER) Hint(screenEnd(sound.error, link.pc.name), Modifier.padding(start = 4.dp, top = 8.dp))
}

@Composable
private fun Pair(content: @Composable RowScope.() -> Unit) = Row(Modifier.padding(top = 8.dp).height(IntrinsicSize.Min), Arrangement.spacedBy(8.dp), content = content)

@Composable
private fun Way(icon: Int, name: Int, modifier: Modifier = Modifier.fillMaxWidth(), on: Boolean = false, onClick: () -> Unit) = Row(
    modifier.heightIn(min = 56.dp).press(RoundedCornerShape(16.dp), onClick = onClick).background(if (on) colours.soft else colours.card).padding(horizontal = 12.dp, vertical = 8.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    Ic(icon, null, tint = colours.accent)
    Fitting(stringResource(name), 15, Modifier.padding(start = 12.dp))
}

/** The way of a finger over the surface: this card is known by its picture. */
@Composable
private fun TouchpadCard(modifier: Modifier, onClick: () -> Unit) = Box(modifier.heightIn(min = 184.dp).press(RoundedCornerShape(20.dp), onClick = onClick).background(colours.plate)) {
    val mark = colours.phoneMark
    val accent = colours.accent
    Canvas(Modifier.fillMaxSize()) { trace(mark, accent) }
    Text(stringResource(R.string.tab_touchpad), Modifier.align(Alignment.BottomStart).padding(16.dp), fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
}

/** Dots that light up along the way of a finger, and the pointer that follows it. */
fun androidx.compose.ui.graphics.drawscope.DrawScope.trace(mark: androidx.compose.ui.graphics.Color, accent: androidx.compose.ui.graphics.Color, reach: Float = 1f) {
    val step = 15.dp.toPx()
    val way = Path()
    fun x(t: Float) = size.width * (0.14f + 0.66f * t * reach + 0.02f)
    fun y(t: Float) = size.height * (0.52f - 0.26f * t + 0.17f * kotlin.math.sin(t * 5.6f))
    way.moveTo(x(0f), y(0f))
    for (i in 1..40) way.lineTo(x(i / 40f), y(i / 40f))
    var across = step
    while (across < size.width - step / 2) {
        var down = step
        while (down < size.height - step / 2) {
            var near = Float.MAX_VALUE
            for (i in 0..20) near = minOf(near, kotlin.math.hypot(x(i / 20f) - across, y(i / 20f) - down))
            val light = (1 - near / (step * 3.2f)).coerceIn(0f, 1f)
            drawCircle(mark, (1.1f + light * 1.1f).dp.toPx(), Offset(across, down), alpha = 0.16f + 0.5f * light)
            down += step
        }
        across += step
    }
    drawPath(way, mark, 0.85f, Stroke(3.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
    val end = Offset(x(1f), y(1f))
    val s = 1.15f * density
    val pointer = Path().apply {
        moveTo(end.x, end.y)
        lineTo(end.x + 17 * s, end.y + 7.6f * s)
        lineTo(end.x + 9.9f * s, end.y + 10.5f * s)
        lineTo(end.x + 6.9f * s, end.y + 17.5f * s)
        close()
    }
    drawPath(pointer, accent)
    drawPath(pointer, accent, style = Stroke(3 * density, join = StrokeJoin.Round))
}

/** The newest notes, side by side. */
@Composable
private fun LatestNotes(model: AppModel) {
    val notes = model.hub.notes
    val all by notes.all.collectAsStateWithLifecycle()
    val latest = remember(all) { sorted(all.values).take(8) }
    if (latest.isEmpty()) return
    val write = { id: String? ->
        notes.open = id
        model.show(Screen.NOTE)
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Section(R.string.notes, Modifier.weight(1f))
        WordButton(stringResource(R.string.notes_all), Modifier.padding(top = 12.dp)) { model.show(Screen.NOTES) }
    }
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).height(IntrinsicSize.Min), Arrangement.spacedBy(8.dp)) {
        val name = stringResource(R.string.notes_write)
        Box(Modifier.width(56.dp).fillMaxHeight().press(RoundedCornerShape(18.dp)) { write(null) }.background(colours.card), Alignment.Center) { Ic(R.drawable.ic_plus, name, tint = colours.accent) }
        for (note in latest) Column(
            Modifier.width(if (latest.size == 1) 250.dp else 164.dp).fillMaxHeight().heightIn(min = 96.dp).press(RoundedCornerShape(18.dp)) { write(note.id) }.background(colours.penPlate(Hue.of(note.hue))).padding(14.dp),
            Arrangement.spacedBy(2.dp),
        ) {
            val lines = note.lines.filter { it.text.isNotBlank() }
            lines.take(4).forEachIndexed { index, line ->
                Text(line.text, color = if (line.done) colours.dim else colours.text, fontSize = 15.sp, lineHeight = 20.sp, maxLines = maxOf(1, 5 - minOf(4, lines.size)), overflow = TextOverflow.Ellipsis,
                    textDecoration = if (line.done) TextDecoration.LineThrough else null, fontWeight = if (index == 0 && note.lines.size > 1) FontWeight.SemiBold else null)
            }
        }
    }
}

/** The page on which the cards below the pair are sorted and hidden. */
@Composable
fun HomeCards(model: AppModel, state: UiState) {
    val order = state.settings.homeOrder
    val hidden = state.settings.homeHidden
    fun swap(at: Int, to: Int) = model.change { it.copy(homeOrder = order.toMutableList().apply { add(to, removeAt(at)) }) }
    Page(stringResource(R.string.home_cards), model::back) {
        Hint(stringResource(R.string.home_cards_more), Modifier.padding(start = 4.dp, end = 4.dp, bottom = 12.dp))
        Group {
            order.forEachIndexed { index, card ->
                key(card) {
                    val (icon, title) = when (card) {
                        HomeCard.STEERING -> R.drawable.ic_touchpad to R.string.home_steering
                        HomeCard.FOR_EACH_OTHER -> R.drawable.ic_monitor to R.string.home_each_other
                        HomeCard.NOTES -> R.drawable.ic_note to R.string.notes
                        HomeCard.TRANSFERS -> R.drawable.ic_swap to R.string.transfers
                        HomeCard.COMMANDS -> R.drawable.ic_deck to R.string.commands
                    }
                    val shown = card !in hidden
                    val name = stringResource(title)
                    Row(Modifier.row().padding(start = 14.dp, top = 6.dp, end = 4.dp, bottom = 6.dp).heightIn(min = 52.dp), verticalAlignment = Alignment.CenterVertically) {
                        Row(Modifier.weight(1f).alpha(if (shown) 1f else 0.5f), verticalAlignment = Alignment.CenterVertically) {
                            Plate(icon)
                            Text(name, Modifier.padding(horizontal = 14.dp), fontSize = 16.sp, lineHeight = 21.sp)
                        }
                        IconAction(R.drawable.ic_up, stringResource(R.string.home_card_up, name), enabled = index > 0) { swap(index, index - 1) }
                        IconAction(R.drawable.ic_down, stringResource(R.string.home_card_down, name), enabled = index < order.lastIndex) { swap(index, index + 1) }
                        IconAction(if (shown) R.drawable.ic_eye else R.drawable.ic_eye_off, stringResource(if (shown) R.string.home_card_hide else R.string.home_card_show, name),
                            tint = if (shown) colours.accent else colours.dim) { model.change { it.copy(homeHidden = if (shown) hidden + card else hidden - card) } }
                    }
                }
            }
        }
    }
}

@Composable
private fun Commands(model: AppModel, link: PcLink) {
    val all by model.hub.pcControl.commands.collectAsStateWithLifecycle()
    val commands = all[link.id].orEmpty()
    val press = rememberDeckPress(model, link, Screen.COMMAND, open = true)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Section(R.string.commands, Modifier.weight(1f))
        if (commands.isNotEmpty()) WordButton(stringResource(R.string.deck_open), Modifier.padding(top = 12.dp)) { model.show(Screen.DECK) }
    }
    if (commands.isEmpty()) Hint(stringResource(R.string.commands_none), Modifier.padding(horizontal = 4.dp))
    BoxWithConstraints {
        val columns = (maxWidth / 108.dp).toInt().coerceIn(2, 5)
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            // the rest is on the page of its own
            for (line in commands.take(columns * 3).chunked(columns)) Row(Modifier.height(IntrinsicSize.Min), Arrangement.spacedBy(8.dp)) {
                for (command in line) DeckKey(model, link, command, true, Modifier.weight(1f).fillMaxHeight().heightIn(min = 92.dp)) { press(command) }
                repeat(columns - line.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

/** What is sent as soon as the PC is back. */
@Composable
private fun Waits(model: AppModel, link: PcLink) {
    val context = LocalContext.current
    val all by model.hub.outbox.items.collectAsStateWithLifecycle()
    val sending by model.hub.outbox.sending.collectAsStateWithLifecycle()
    // what is on its way is among the transfers
    val items = all.filter { it.pc == link.id && it.key !in sending }
    if (items.isEmpty()) return
    Section(R.string.waiting, Modifier.fillMaxWidth())
    Group {
        for (item in items) Row(Modifier.row().padding(start = 14.dp, top = 6.dp, end = 4.dp, bottom = 6.dp).heightIn(min = 50.dp), verticalAlignment = Alignment.CenterVertically) {
            Plate(if (item.message == null) fileIcon(item.title) else if (item.message.has("url")) R.drawable.ic_link else R.drawable.ic_text)
            Column(Modifier.weight(1f).padding(horizontal = 14.dp), Arrangement.spacedBy(2.dp)) {
                Text(item.title, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
                Hint(if (item.message == null) Formatter.formatShortFileSize(context, item.size) else stringResource(if (item.message.has("url")) R.string.waiting_link else R.string.waiting_text))
            }
            IconAction(R.drawable.ic_close, stringResource(R.string.waiting_remove)) { model.hub.outbox.remove(item.key) }
        }
    }
}

@Composable
fun Transfers(model: AppModel) {
    val sharing = model.hub.sharing
    val transfers by sharing.transfers.collectAsStateWithLifecycle()
    if (transfers.isEmpty()) return
    var all by remember { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Section(R.string.transfers, Modifier.weight(1f))
        if (transfers.any { it.state != Transfer.State.RUNNING }) WordButton(stringResource(R.string.transfers_clear), Modifier.padding(top = 12.dp), onClick = sharing::clear)
    }
    val shown = if (all) transfers else transfers.take(3)
    Group { for (transfer in shown) TransferRow(model, transfer) }
    if (shown.size < transfers.size) WordButton(pluralStringResource(R.plurals.transfers_more, transfers.size - 3, transfers.size - 3)) { all = true }
}

@Composable
private fun TransferRow(model: AppModel, transfer: Transfer) {
    val context = LocalContext.current
    val size = Formatter.formatShortFileSize(context, transfer.total)
    val running = transfer.state == Transfer.State.RUNNING
    val detail = when (transfer.state) {
        Transfer.State.RUNNING -> stringResource(R.string.transfer_running, Formatter.formatShortFileSize(context, transfer.done), size)
        Transfer.State.DONE -> stringResource(if (transfer.incoming) R.string.transfer_received else R.string.transfer_sent, size)
        Transfer.State.CANCELLED -> stringResource(R.string.transfer_cancelled)
        Transfer.State.FAILED -> transfer.error.orEmpty()
    }
    // several files that were moved are not in the download folder any more
    val open = if (transfer.incoming && transfer.state == Transfer.State.DONE && (transfer.uri != null || !transfer.moved)) {
        { model.hub.sharing.openReceived(transfer) }
    } else null
    val time = if (running || transfer.time == 0L) "" else ", " + DateUtils.formatSameDayTime(transfer.time, System.currentTimeMillis(), DateFormat.MEDIUM, DateFormat.SHORT)
    Column(Modifier.row().then(if (open != null) Modifier.clickable(role = Role.Button, onClick = open) else Modifier).padding(start = 14.dp, top = 6.dp, end = 4.dp, bottom = 6.dp)) {
        Row(Modifier.fillMaxWidth().heightIn(min = 50.dp), verticalAlignment = Alignment.CenterVertically) {
            if (transfer.state == Transfer.State.FAILED) Plate(R.drawable.ic_warning, tint = colours.warn) else Plate(fileIcon(transfer.title))
            Column(Modifier.weight(1f).padding(horizontal = 14.dp), Arrangement.spacedBy(2.dp)) {
                Text(transfer.title, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
                Hint(detail + time)
            }
            if (transfer.movable) WordButton(stringResource(R.string.save_to)) { runCatching { context.startActivity(SaveActivity.intent(context, transfer)) } }
            if (running) IconAction(R.drawable.ic_close, stringResource(R.string.cancel)) { model.hub.sharing.cancel(transfer.id) }
        }
        if (running) ProgressLine(transfer.progress, Modifier.padding(top = 4.dp, end = 10.dp, bottom = 6.dp))
    }
}
