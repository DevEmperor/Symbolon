package net.devemperor.symbolon.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Keyboard
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.KeyboardHide
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import net.devemperor.symbolon.AppModel
import net.devemperor.symbolon.Hold
import net.devemperor.symbolon.Identity
import net.devemperor.symbolon.PcLink
import net.devemperor.symbolon.R
import net.devemperor.symbolon.UiState
import net.devemperor.symbolon.core.VtKey
import net.devemperor.symbolon.features.PcShells
import net.devemperor.symbolon.features.TerminalState
import net.devemperor.symbolon.features.TerminalState.Phase

/** A shell of the PC, or how to get permission for one. */
@Composable
fun TerminalScreen(model: AppModel, state: UiState) {
    val links by model.hub.links.collectAsStateWithLifecycle()
    val link = links.find { it.id == state.pc?.id } ?: return
    val all by model.hub.terminals.shells.collectAsStateWithLifecycle()
    // while the connection is away for a moment, the page stays as it was
    var known by remember(link.id) { mutableStateOf(all[link.id]) }
    LaunchedEffect(all) { all[link.id]?.let { known = it } }
    val shells = all[link.id] ?: known
    if (shells?.allowed == true) Terminal(model, state, link, shells) else NotAllowed(model, link, shells)
}

@Composable
private fun NotAllowed(model: AppModel, link: PcLink, shells: PcShells?) = Page(stringResource(R.string.terminal), model::back) {
    val context = LocalContext.current
    var possible by remember { mutableStateOf(Identity.possible(context)) }
    LifecycleResumeEffect(Unit) {
        possible = Identity.possible(context)
        onPauseOrDispose {}
    }
    val text: @Composable (String) -> Unit = { Text(it, Modifier.padding(top = 14.dp), color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 15.sp, lineHeight = 22.sp) }
    val button: @Composable (Int, () -> Unit) -> Unit = { name, act -> Button(act, Modifier.padding(top = 22.dp).heightIn(min = 50.dp)) { Text(stringResource(name), fontSize = 16.sp) } }
    when {
        shells == null -> text(stringResource(R.string.terminal_no_pc, link.pc.name))
        !possible -> {
            text(stringResource(R.string.terminal_no_lock))
            button(R.string.lock_set_up) { runCatching { context.startActivity(Identity.setUp()) } }
        }
        shells.asked -> {
            text(stringResource(R.string.terminal_asked, link.pc.name))
            button(R.string.terminal_ask_again) { model.hub.terminals.request(link) }
        }
        else -> {
            text(stringResource(R.string.terminal_why, link.pc.name))
            button(R.string.terminal_ask) { model.hub.terminals.request(link) }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Terminal(model: AppModel, state: UiState, link: PcLink, shells: PcShells) {
    val terminals = model.hub.terminals
    val context = LocalContext.current
    val shown by terminals.shown.collectAsStateWithLifecycle()
    val now = shown?.takeIf { it.pc == link.id }
    var ctrl by remember { mutableStateOf(Hold.OFF) }
    var alt by remember { mutableStateOf(Hold.OFF) }
    var functions by rememberSaveable { mutableStateOf(false) }
    var closing by remember { mutableStateOf(false) }
    val view = remember { TerminalView(context) }
    val keyboard = WindowInsets.isImeVisible

    LifecycleStartEffect(link.id) {
        terminals.resume(link)
        onStopOrDispose { terminals.leave() }
    }
    DisposableEffect(view) {
        terminals.onChange = view::changed
        onDispose { terminals.onChange = {} }
    }
    var refused by remember { mutableStateOf(false) }
    fun identify() {
        refused = false
        Identity.confirm(context, context.getString(R.string.terminal_who, link.pc.name), refused = { refused = true }) {
            model.hub.lock.recognised()
            terminals.open(link, now?.session?.number ?: 0)
        }
    }
    LaunchedEffect(now?.phase, now?.session) {
        if (now?.phase == Phase.IDENTITY) identify()
        // ready to type, as in a terminal on the PC
        if (now?.phase == Phase.OPEN && !view.isFocused) {
            view.requestFocus()
            delay(150)
            view.showKeyboard()
        }
    }

    Column(Modifier.fillMaxSize().safeDrawingPadding()) {
        // lying on its side with the keyboard open, every line counts
        if (!isLandscape() || !keyboard) TitleBar(model, link, shells, now, functions, { functions = !functions }, view) { closing = true }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            AndroidView(
                factory = { view },
                update = {
                    it.textSize = state.settings.terminalSize
                    it.haptics = state.settings.haptics
                    it.vt = now?.session?.vt
                    it.onSize = terminals::resize
                    it.onType = terminals::type
                    it.onPaste = terminals::paste
                    it.onTextSize = { size -> model.change { settings -> settings.copy(terminalSize = size) } }
                    it.ctrl = { ctrl != Hold.OFF }
                    it.alt = { alt != Hold.OFF }
                    it.onHoldsUsed = {
                        if (ctrl == Hold.ONCE) ctrl = Hold.OFF
                        if (alt == Hold.ONCE) alt = Hold.OFF
                    }
                },
                modifier = Modifier.fillMaxSize(),
            )
            Notice(now, refused, Modifier.align(Alignment.BottomCenter), identify = ::identify, again = {
                terminals.clear()
                terminals.open(link, 0)
            }, back = model::back)
        }
        Keys(view, keyboard, functions, ctrl, alt, { ctrl = next(ctrl) }, { alt = next(alt) })
    }
    if (closing && now != null) Question(stringResource(R.string.terminal_close_ask), stringResource(R.string.terminal_close_more), stringResource(R.string.terminal_close), { closing = false }) {
        if (!terminals.close(link)) model.back()
    }
}

private fun next(hold: Hold) = when (hold) {
    Hold.OFF -> Hold.ONCE
    Hold.ONCE -> Hold.LOCKED
    Hold.LOCKED -> Hold.OFF
}

@Composable
private fun TitleBar(
    model: AppModel, link: PcLink, shells: PcShells, now: TerminalState?, functions: Boolean, onFunctions: () -> Unit, view: TerminalView, onClose: () -> Unit,
) = Row(Modifier.fillMaxWidth().height(if (isLandscape()) 42.dp else 52.dp).padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
    val terminals = model.hub.terminals
    val number = now?.session?.number ?: 0
    var menu by remember { mutableStateOf(false) }
    IconButton(model::back) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, stringResource(R.string.back)) }
    Text(
        stringResource(R.string.terminal_on, link.pc.name), Modifier.weight(1f).padding(horizontal = 4.dp),
        fontSize = 17.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis,
    )
    Box {
        IconButton({
            terminals.refresh(link)
            menu = true
        }) { Icon(Icons.Outlined.MoreVert, stringResource(R.string.terminal_menu)) }
        DropdownMenu(menu, { menu = false }) {
            @Composable
            fun item(text: String, chosen: Boolean = false, act: () -> Unit) = DropdownMenuItem(
                text = { Text(text, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) }, onClick = { menu = false; act() },
                trailingIcon = if (chosen) ({ Icon(Icons.Outlined.Check, stringResource(R.string.terminal_shown), Modifier.size(20.dp)) }) else null,
            )
            for (shell in shells.shells) item(stringResource(R.string.terminal_named, shell.number, shell.name), shell.number == number) { if (shell.number != number) terminals.open(link, shell.number) }
            item(stringResource(R.string.terminal_new)) { terminals.open(link, 0) }
            HorizontalDivider()
            item(stringResource(R.string.key_paste), act = view::paste)
            item(stringResource(R.string.terminal_functions), functions, onFunctions)
            if (now?.phase == Phase.OPEN) item(stringResource(R.string.terminal_close), act = onClose)
        }
    }
}

/** What stands between the user and the terminal, over its last lines. */
@Composable
private fun Notice(now: TerminalState?, refused: Boolean, modifier: Modifier, identify: () -> Unit, again: () -> Unit, back: () -> Unit) {
    var late by remember { mutableStateOf(false) }
    LaunchedEffect(now?.phase) {
        late = false
        // usually it takes no longer than a blink
        delay(700)
        late = true
    }
    val (text, button, act) = when (now?.phase) {
        Phase.OPEN -> return
        null, Phase.CONNECTING -> if (late) Triple(stringResource(R.string.status_connecting), null, null) else return
        Phase.LOST -> if (late) Triple(stringResource(R.string.terminal_lost), null, null) else return
        Phase.IDENTITY -> if (refused) Triple(stringResource(R.string.terminal_identity), R.string.lock_unlock, identify) else return
        Phase.OVER -> Triple(if (now.exit == 0 || now.exit > 128) stringResource(R.string.terminal_over) else stringResource(R.string.terminal_over_code, now.exit), R.string.terminal_new, again)
        Phase.FAILED -> Triple(now.error.ifEmpty { stringResource(R.string.terminal_failed) }, R.string.terminal_new, again)
    }
    Row(
        modifier.padding(10.dp).clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh).fillMaxWidth().padding(start = 16.dp, end = 10.dp, top = 8.dp, bottom = 8.dp).heightIn(min = 44.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, Modifier.weight(1f), fontSize = 15.sp, lineHeight = 20.sp)
        if (button != null && act != null) {
            Spacer(Modifier.width(10.dp))
            Button(act) { Text(stringResource(button)) }
        }
    }
}

// --- the keys a phone lacks ---------------------------------------------------------------------------------

@Composable
private fun Keys(view: TerminalView, keyboard: Boolean, functions: Boolean, ctrl: Hold, alt: Hold, onCtrl: () -> Unit, onAlt: () -> Unit) {
    val line = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 2.dp)
    val gaps = Arrangement.spacedBy(4.dp)
    Column(Modifier.fillMaxWidth().padding(bottom = 4.dp)) {
        if (functions) for (row in (1..12).chunked(if (isLandscape()) 12 else 6)) Row(line, gaps) {
            for (n in row) Key("F$n", modifier = Modifier.weight(1f)) { view.press(VtKey.valueOf("F$n")) }
        }
        val first: List<@Composable (Modifier) -> Unit> = listOf(
            { Key(stringResource(R.string.key_esc), modifier = it) { view.press(VtKey.ESCAPE) } },
            { Key("/", modifier = it) { view.typeKey("/") } },
            { Key("|", modifier = it) { view.typeKey("|") } },
            { Key("-", modifier = it) { view.typeKey("-") } },
            { Key(stringResource(R.string.key_home), modifier = it) { view.press(VtKey.HOME) } },
            { Key(stringResource(R.string.key_up), Icons.Outlined.KeyboardArrowUp, it) { view.press(VtKey.UP) } },
            { Key(stringResource(R.string.key_end), modifier = it) { view.press(VtKey.END) } },
            { Key(stringResource(R.string.key_page_up), modifier = it, short = stringResource(R.string.key_page_up_short)) { view.press(VtKey.PAGE_UP) } },
        )
        val second: List<@Composable (Modifier) -> Unit> = listOf(
            { Key(stringResource(R.string.key_tab), modifier = it) { view.press(VtKey.TAB) } },
            { Key(stringResource(R.string.key_ctrl), modifier = it, hold = ctrl, act = onCtrl) },
            { Key(stringResource(R.string.key_alt), modifier = it, hold = alt, act = onAlt) },
            {
                Key(stringResource(if (keyboard) R.string.keyboard_hide else R.string.tab_keyboard), if (keyboard) Icons.Outlined.KeyboardHide else Icons.Outlined.Keyboard, it, repeats = false) {
                    if (keyboard) view.hideKeyboard() else view.showKeyboard()
                }
            },
            { Key(stringResource(R.string.key_left), Icons.AutoMirrored.Outlined.KeyboardArrowLeft, it) { view.press(VtKey.LEFT) } },
            { Key(stringResource(R.string.key_down), Icons.Outlined.KeyboardArrowDown, it) { view.press(VtKey.DOWN) } },
            { Key(stringResource(R.string.key_right), Icons.AutoMirrored.Outlined.KeyboardArrowRight, it) { view.press(VtKey.RIGHT) } },
            { Key(stringResource(R.string.key_page_down), modifier = it, short = stringResource(R.string.key_page_down_short)) { view.press(VtKey.PAGE_DOWN) } },
        )
        if (isLandscape()) Row(line, gaps) { for (key in first + second) key(Modifier.weight(1f)) }
        else {
            Row(line, gaps) { for (key in first) key(Modifier.weight(1f)) }
            Row(line, gaps) { for (key in second) key(Modifier.weight(1f)) }
        }
    }
}

/** Works as soon as it is touched and goes on while it is held, except for the ones that hold themselves. */
@Composable
private fun Key(
    name: String, icon: ImageVector? = null, modifier: Modifier = Modifier, short: String = name, hold: Hold? = null, repeats: Boolean = hold == null, act: () -> Unit,
) {
    val current by rememberUpdatedState(act)
    var down by remember { mutableStateOf(false) }
    val colours = MaterialTheme.colorScheme
    val active = down || hold != null && hold != Hold.OFF
    Box(
        modifier.height(42.dp).clip(RoundedCornerShape(10.dp)).background(if (active) colours.primaryContainer else colours.surfaceVariant)
            .semantics {
                contentDescription = name
                role = Role.Button
                onClick { act(); true }
            }
            .pointerInput(repeats) {
                detectTapGestures(onPress = {
                    down = true
                    current()
                    if (repeats && withTimeoutOrNull(420) { tryAwaitRelease() } == null) while (withTimeoutOrNull(55) { tryAwaitRelease() } == null) current()
                    else tryAwaitRelease()
                    down = false
                })
            },
        contentAlignment = Alignment.Center,
    ) {
        if (icon != null) Icon(icon, null, Modifier.size(22.dp))
        else Column(horizontalAlignment = Alignment.CenterHorizontally) {
            // eight keys share the width of the screen, larger letters would be cut off
            val size = with(LocalDensity.current) { minOf(13.sp.toPx(), 14.dp.toPx()).toSp() }
            Text(short, fontSize = size, maxLines = 1, textAlign = TextAlign.Center, softWrap = false)
            if (hold == Hold.LOCKED) Box(Modifier.padding(top = 2.dp).size(width = 14.dp, height = 2.dp).background(colours.onPrimaryContainer))
        }
    }
}
