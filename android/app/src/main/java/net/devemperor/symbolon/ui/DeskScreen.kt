package net.devemperor.symbolon.ui

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.BatteryManager
import android.os.SystemClock
import android.provider.Settings
import android.text.format.DateFormat
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.FirstBaseline
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.constrainWidth
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import net.devemperor.symbolon.AppModel
import net.devemperor.symbolon.Hub
import net.devemperor.symbolon.PcLink
import net.devemperor.symbolon.R
import net.devemperor.symbolon.Screen
import net.devemperor.symbolon.Tab
import net.devemperor.symbolon.UiState
import net.devemperor.symbolon.core.Seam
import net.devemperor.symbolon.features.PcInfo
import net.devemperor.symbolon.features.Tool
import net.devemperor.symbolon.net.LinkState
import net.devemperor.symbolon.net.fromHex

/**
 * The phone as a clock next to the PC. The whole screen is the token: the hours are on the half of the PC, the minutes on
 * the half of the phone, and they fit together as long as the two are connected.
 */
@Composable
fun DeskScreen(model: AppModel, state: UiState) {
    val links by model.hub.links.collectAsStateWithLifecycle()
    val link = links.find { it.id == state.pc?.id }
    val s = state.settings
    val dark = rememberDarkRoom(s.deskDim)
    var chosen by remember { mutableStateOf<Boolean?>(null) }
    // what was chosen by hand holds until the light changes
    LaunchedEffect(dark) { chosen = null }
    val night = chosen ?: dark
    StayAwake(night)

    val pager = rememberPagerState { 2 }
    val scope = rememberCoroutineScope()
    BackHandler(pager.currentPage > 0) { scope.launch { pager.animateScrollToPage(0) } }
    var touched by remember { mutableLongStateOf(0) }
    LaunchedEffect(touched) {
        if (touched == 0L) return@LaunchedEffect
        delay(7000)
        touched = 0
    }
    HorizontalPager(pager, Modifier.fillMaxSize()) { page ->
        if (page == 1) DeskColours(s.deskBlack || night) { Box(Modifier.fillMaxSize().background(if (s.deskBlack || night) Color.Black else colours.ground).safeDrawingPadding()) {
            if (link != null) Deck(model, state, link, Modifier.fillMaxSize()) {
                IconAction(R.drawable.ic_back, stringResource(R.string.back)) { scope.launch { pager.animateScrollToPage(0) } }
            }
        } } else DeskColours(s.deskBlack || night) {
            Box(Modifier.fillMaxSize().background(if (s.deskBlack || night) Color.Black else colours.ground)) {
                val name = stringResource(R.string.desk_controls)
                Box(Modifier.fillMaxSize().clickable(null, null, onClickLabel = name) { touched = if (touched == 0L) SystemClock.elapsedRealtime() else 0 }) {
                    DeskFace(model.hub, link, s.deskBlack, night, s.deskSeconds && !night)
                }
                AnimatedVisibility(
                    touched != 0L, Modifier.align(Alignment.BottomCenter).safeDrawingPadding().padding(12.dp),
                    enter = fadeIn() + slideInVertically { it / 3 }, exit = fadeOut() + slideOutVertically { it / 3 },
                ) {
                    Tray(model, link, night, { touched = SystemClock.elapsedRealtime() }, { chosen = !night }) { scope.launch { pager.animateScrollToPage(1) } }
                }
            }
        }
    }
}

/** On black, the colours have to be those of the dark theme, whichever is chosen. */
@Composable
private fun DeskColours(black: Boolean, content: @Composable () -> Unit) {
    val dark = Palette.terminal.takeIf { black && !colours.dark }
    if (dark == null) content() else SymbolonTheme(dark, content = content)
}

/** The clock itself, as large as there is room. */
@Composable
fun DeskFace(hub: Hub, link: PcLink?, black: Boolean, night: Boolean, seconds: Boolean, modifier: Modifier = Modifier) = BoxWithConstraints(modifier.fillMaxSize()) {
    val now = rememberNow(seconds)
    val there = if (link == null) false else link.state.collectAsStateWithLifecycle().value == LinkState.CONNECTED
    val seam = remember(link?.pc?.key) { link?.let { Seam.of(it.pc.key.fromHex()) } ?: Seam.plain }
    val lying = maxWidth > maxHeight
    val hours = DateFormat.is24HourFormat(LocalContext.current).let { if (it) "HH" else "h" }
    val c = colours
    val bare = black || night
    val high = maxHeight
    // moves a little every minute, so that nothing burns into the screen
    val step = now.minute % 8
    val shift = remember(step) { SHIFTS[step] }
    val digits = { mine: Color -> if (night) mine.copy(alpha = 0.55f) else mine }
    val time = DateFormat.getTimeFormat(LocalContext.current).format(java.util.Date.from(now.atZone(java.time.ZoneId.systemDefault()).toInstant()))
    val halfWidth = if (lying) maxWidth / 2 else maxWidth
    val swing = if (lying) 13.dp else 11.dp
    // both halves reach under the line between them
    val halfHeight = if (lying) high - 16.dp else high / 2 - 8.dp - swing
    val part = Modifier.height(halfHeight)
    // two digits side by side, and two lines below them
    val size = minOf((halfWidth - 64.dp) / 1.26f, (halfHeight - 104.dp) / DIGIT)
    Joint(
        seam, there, Modifier.offset(shift.first.dp, shift.second.dp).padding(8.dp).fillMaxSize().semantics { contentDescription = time }, upright = lying,
        progress = if (seconds) now.second / 59f else null, swing = swing, corner = 32.dp, gap = 18.dp,
        firstColour = if (bare) Color.Black else if (there) c.pc else c.tile, secondColour = if (bare) Color.Black else c.phone,
        line = if (bare) c.edge.copy(alpha = if (night) 0.5f else 1f) else c.ground,
        first = {
            Half(now.format(DateTimeFormatter.ofPattern(hours)), size, digits(if (there) c.pcMark else c.dim), part) { PcLine(hub, link, there, night) }
        },
        second = {
            Half(now.format(DateTimeFormatter.ofPattern("mm")), size, digits(c.phoneMark), part) { PhoneLine(now, night) }
        },
    )
}

/** How high a digit is, by the size of the letters. */
private const val DIGIT = 0.72f
private val SHIFTS = listOf(0 to 0, 2 to 1, 3 to -1, 1 to -3, -1 to -2, -3 to -1, -2 to 2, -1 to 3)

@Composable
private fun Half(digits: String, size: Dp, colour: Color, modifier: Modifier, below: @Composable () -> Unit) = Column(
    modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp), Arrangement.Center, Alignment.CenterHorizontally,
) {
    // as large as calculated, however large the letters of the phone are set
    val letters = with(LocalDensity.current) { size.toSp() }
    // digits have nothing below their line, so the room for it is given to them
    val tight = Modifier.layout { text, limits ->
        val shown = text.measure(Constraints())
        val high = (size * DIGIT).roundToPx()
        layout(limits.constrainWidth(shown.width), high) { shown.place((limits.constrainWidth(shown.width) - shown.width) / 2, high - shown[FirstBaseline]) }
    }
    Text(digits, tight.clearAndSetSemantics {}, color = colour, fontSize = letters, fontWeight = FontWeight.SemiBold, style = tabular, maxLines = 1, softWrap = false)
    Box(Modifier.padding(top = 26.dp).heightIn(min = 50.dp), Alignment.Center) { below() }
}

/** What the PC plays, or how it is. */
@Composable
private fun PcLine(hub: Hub, link: PcLink?, there: Boolean, night: Boolean) {
    val infos by hub.pcStatus.info.collectAsStateWithLifecycle()
    val players by hub.media.players.collectAsStateWithLifecycle()
    val covers by hub.media.covers.collectAsStateWithLifecycle()
    if (link == null) return Line(R.drawable.ic_monitor, stringResource(R.string.not_connected), night)
    val player = players[link.id].orEmpty().find { it.playing }?.takeIf { there && !night }
    val info = infos[link.id] ?: PcInfo()
    if (player != null) Row(Modifier.widthIn(max = 340.dp), verticalAlignment = Alignment.CenterVertically) {
        val cover = covers[player.art]
        if (cover != null) Image(cover.asImageBitmap(), null, Modifier.size(48.dp).clip(RoundedCornerShape(12.dp)), contentScale = ContentScale.Crop)
        else Box(Modifier.size(48.dp).background(colours.pcTile, RoundedCornerShape(12.dp)), Alignment.Center) { Ic(R.drawable.ic_music, null, tint = colours.pcMark) }
        Column(Modifier.padding(start = 12.dp)) {
            Text(player.title.ifEmpty { player.name }, fontSize = 17.sp, lineHeight = 22.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (player.artist.isNotEmpty()) Text(player.artist, color = colours.dim, fontSize = 15.sp, lineHeight = 19.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    } else Line(
        if (info.locked && there) R.drawable.ic_lock else R.drawable.ic_monitor,
        if (!there) stringResource(R.string.widget_not_connected, link.pc.name) else if (info.battery != null) stringResource(R.string.desk_pc_battery, link.pc.name, info.battery) else link.pc.name, night,
    )
}

/** The day, and how full this phone is. */
@Composable
private fun PhoneLine(now: LocalDateTime, night: Boolean) {
    val locale = LocalConfiguration.current.locales[0]
    val day = remember(now.dayOfYear, locale) { now.format(DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, "EEEEdMMMM"), locale)) }
    val battery = rememberBattery()
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(day, color = if (night) colours.dim.copy(alpha = 0.7f) else colours.text, fontSize = 17.sp, lineHeight = 22.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        val percent = stringResource(R.string.percent, battery.level)
        Text(
            when {
                battery.full != null && battery.full >= 60 -> stringResource(R.string.desk_full_hours, percent, battery.full / 60, battery.full % 60)
                battery.full != null -> stringResource(R.string.desk_full_minutes, percent, battery.full)
                battery.charging -> stringResource(R.string.desk_charging, percent)
                else -> percent
            },
            color = if (night) colours.dim.copy(alpha = 0.6f) else colours.dim, fontSize = 15.sp, lineHeight = 19.sp, style = tabular, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun Line(icon: Int, text: String, night: Boolean) = Row(verticalAlignment = Alignment.CenterVertically) {
    val colour = if (night) colours.dim.copy(alpha = 0.7f) else colours.dim
    Ic(icon, null, size = 20.dp, tint = colour)
    Text(text, Modifier.padding(start = 9.dp), color = colour, fontSize = 16.sp, lineHeight = 20.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

/** Comes up when the clock is touched. */
@Composable
private fun Tray(model: AppModel, link: PcLink?, night: Boolean, touched: () -> Unit, dim: () -> Unit, deck: () -> Unit) {
    val there = if (link == null) false else link.state.collectAsStateWithLifecycle().value == LinkState.CONNECTED
    val infos by model.hub.pcStatus.info.collectAsStateWithLifecycle()
    val players by model.hub.media.players.collectAsStateWithLifecycle()
    val sounds by model.hub.media.sound.collectAsStateWithLifecycle()
    val player = players[link?.id].orEmpty().let { all -> all.find { it.playing } ?: all.firstOrNull() }
    val output = sounds[link?.id]?.output
    Column(Modifier.widthIn(max = 620.dp).fillMaxWidth().clip(RoundedCornerShape(26.dp)).background(colours.top).clickable(null, null) { touched() }.padding(8.dp)) {
        if (link != null && there && (player != null || output != null)) Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            if (player != null) {
                fun act(action: String) {
                    touched()
                    model.hub.media.control(link, player, action)
                }
                if (player.lengthy) SkipAction(model.hub.media, link, player, false, colours.text, done = touched)
                else IconAction(R.drawable.ic_previous, stringResource(R.string.remote_track_previous), tint = colours.text, enabled = player.canPrevious) { act("previous") }
                Box(Modifier.size(48.dp).press(CircleShape) { act("play-pause") }.background(colours.pcTile), Alignment.Center) {
                    Ic(if (player.playing) R.drawable.ic_pause else R.drawable.ic_play, stringResource(if (player.playing) R.string.remote_pause else R.string.remote_play), tint = colours.pcMark)
                }
                if (player.lengthy) SkipAction(model.hub.media, link, player, true, colours.text, done = touched)
                else IconAction(R.drawable.ic_next, stringResource(R.string.remote_track_next), tint = colours.text, enabled = player.canNext) { act("next") }
            }
            if (output != null) {
                val name = stringResource(R.string.remote_volume)
                IconAction(if (output.muted) R.drawable.ic_muted else R.drawable.ic_volume, stringResource(if (output.muted) R.string.remote_unmute else R.string.remote_mute), tint = if (output.muted) colours.accent else colours.text) {
                    touched()
                    model.hub.media.setVolume(link, output, muted = !output.muted)
                }
                ThinSlider(output.volume.toFloat(), { touched(); model.hub.media.setVolume(link, output, volume = it.toInt()) },
                    Modifier.weight(1f).padding(end = 10.dp).semantics { contentDescription = name }, 0f..maxOf(100, output.volume).toFloat(), filled = colours.pcMark)
            }
        }
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
            if (link != null && there) {
                TrayKey(R.drawable.ic_deck, R.string.commands, Modifier.weight(1f), deck)
                TrayKey(R.drawable.ic_remote, R.string.tab_remote, Modifier.weight(1f)) { model.open(Tab.REMOTE) }
                if (infos[link.id]?.locked != true) TrayKey(R.drawable.ic_lock, R.string.tool_lock, Modifier.weight(1f)) {
                    touched()
                    Tool.LOCK.act(model.hub, link)
                }
            } else if (link != null && link.pc.macs.isNotEmpty()) TrayKey(R.drawable.ic_power, R.string.tool_wake, Modifier.weight(1f)) {
                touched()
                Tool.WAKE.act(model.hub, link)
            }
            TrayKey(if (night) R.drawable.ic_sun else R.drawable.ic_moon, if (night) R.string.desk_day else R.string.desk_night, Modifier.weight(1f)) {
                touched()
                dim()
            }
            TrayKey(R.drawable.ic_sliders, R.string.desk_look, Modifier.weight(1f)) { model.show(Screen.SET_DESK) }
            TrayKey(R.drawable.ic_close, R.string.desk_close, Modifier.weight(1f), model::back)
        }
    }
}

@Composable
private fun TrayKey(icon: Int, name: Int, modifier: Modifier, onClick: () -> Unit) =
    Column(modifier.heightIn(min = 62.dp).press(RoundedCornerShape(18.dp), onClick = onClick).padding(vertical = 9.dp, horizontal = 2.dp), Arrangement.spacedBy(5.dp), Alignment.CenterHorizontally) {
        Ic(icon, null, tint = colours.text)
        Fitting(stringResource(name), 13, lines = 1)
    }

// --- the page with its switches -----------------------------------------------------------------------------

@Composable
fun DeskSettings(model: AppModel, state: UiState) {
    val s = state.settings
    val change = model::change
    val context = LocalContext.current
    val links by model.hub.links.collectAsStateWithLifecycle()
    Page(stringResource(R.string.desk), model::back) {
        // the clock itself in small: whoever changes something sees it here
        val density = LocalDensity.current
        CompositionLocalProvider(LocalDensity provides Density(density.density * 0.5f, 1f)) {
            DeskColours(s.deskBlack) {
                Box(Modifier.align(Alignment.CenterHorizontally).widthIn(max = 820.dp).fillMaxWidth().aspectRatio(2f).clip(RoundedCornerShape(40.dp)).background(if (s.deskBlack) Color.Black else colours.ground)) {
                    DeskFace(model.hub, links.find { it.id == state.pc?.id }, s.deskBlack, false, s.deskSeconds)
                }
            }
        }
        Group(Modifier.padding(top = 16.dp)) {
            Choice(R.string.desk_black, R.string.desk_black_more, s.deskBlack) { on -> change { it.copy(deskBlack = on) } }
            Choice(R.string.desk_seconds, null, s.deskSeconds) { on -> change { it.copy(deskSeconds = on) } }
            Choice(R.string.desk_dim, R.string.desk_dim_more, s.deskDim) { on -> change { it.copy(deskDim = on) } }
        }
        Group(Modifier.padding(top = 16.dp)) {
            Entry(stringResource(R.string.desk_saver), stringResource(R.string.desk_saver_more), R.drawable.ic_moon, onClick = {
                model.hub.lock.outing()
                val page = Intent(Settings.ACTION_DREAM_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                // some phones have hidden that page, but not the one above it
                runCatching { context.startActivity(page) }.recoverCatching { context.startActivity(Intent(Settings.ACTION_DISPLAY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            }) { Ic(R.drawable.ic_open, null, size = 20.dp, tint = colours.dim) }
        }
    }
}

// --- what the clock needs to know ---------------------------------------------------------------------------

@Composable
private fun rememberNow(seconds: Boolean): LocalDateTime {
    val unit = if (seconds) ChronoUnit.SECONDS else ChronoUnit.MINUTES
    var now by remember(unit) { mutableStateOf(LocalDateTime.now().truncatedTo(unit)) }
    LaunchedEffect(unit) {
        while (true) {
            val exact = LocalDateTime.now()
            now = exact.truncatedTo(unit)
            val rest = ChronoUnit.MILLIS.between(exact, now.plus(1, unit)) + 5
            // the clock may be set, or the phone may travel
            delay(rest.coerceIn(5, 10_000))
        }
    }
    return now
}

private data class Battery(val level: Int = 100, val charging: Boolean = false, /** Minutes until it is full. */ val full: Int? = null)

@Composable
private fun rememberBattery(): Battery {
    val context = LocalContext.current
    var battery by remember { mutableStateOf(Battery()) }
    DisposableEffect(Unit) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, 0) * 100 / intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
                val plugged = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
                val rest = if (plugged && level < 100) context.getSystemService(BatteryManager::class.java).computeChargeTimeRemaining() else -1
                battery = Battery(level, plugged && level < 100, (rest / 60_000).toInt().takeIf { it > 0 })
            }
        }
        context.registerReceiver(receiver, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        onDispose { context.unregisterReceiver(receiver) }
    }
    return battery
}

/** Whether it is so dark that a bright clock would disturb. It takes a while, so that a shadow changes nothing. */
@Composable
fun rememberDarkRoom(wanted: Boolean): Boolean {
    val context = LocalContext.current
    var dark by remember { mutableStateOf(false) }
    var next by remember { mutableStateOf(false) }
    LifecycleResumeEffect(wanted) {
        val sensors = context.getSystemService(SensorManager::class.java)
        val sensor = sensors.getDefaultSensor(Sensor.TYPE_LIGHT)
        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                val light = event.values[0]
                if (light < DARK) next = true else if (light > BRIGHT) next = false
            }

            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
        }
        if (wanted && sensor != null) sensors.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_NORMAL) else next = false
        onPauseOrDispose { sensors.unregisterListener(listener) }
    }
    LaunchedEffect(next) {
        delay(if (next) 4000 else 1500)
        dark = next
    }
    return dark
}

private const val DARK = 3f
private const val BRIGHT = 9f

/** On while the phone is charged, and otherwise for ten minutes after the last touch. As dim as possible at [night]. */
@Composable
private fun StayAwake(night: Boolean) {
    val view = LocalView.current
    val window = LocalActivity.current?.window
    val battery = rememberBattery()
    DisposableEffect(battery.charging || battery.level == 100, night) {
        view.keepScreenOn = true
        val rest = Runnable { view.keepScreenOn = false }
        if (!battery.charging && battery.level < 100) view.postDelayed(rest, 10 * 60_000L)
        window?.attributes = window?.attributes?.apply { screenBrightness = if (night) 0.01f else WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE }
        onDispose {
            view.removeCallbacks(rest)
            view.keepScreenOn = false
            window?.attributes = window?.attributes?.apply { screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE }
        }
    }
}
