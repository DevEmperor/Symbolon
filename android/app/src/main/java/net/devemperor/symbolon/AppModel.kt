package net.devemperor.symbolon

import android.app.Application
import androidx.core.content.edit
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import net.devemperor.symbolon.core.TextMirror
import net.devemperor.symbolon.media.Recorder
import net.devemperor.symbolon.net.Link
import net.devemperor.symbolon.net.LinkState
import net.devemperor.symbolon.net.Invitation
import net.devemperor.symbolon.net.Pairing
import net.devemperor.symbolon.net.Pc
import net.devemperor.symbolon.net.Way
import net.devemperor.symbolon.ui.clearOwnFiles

class SymbolonApp : Application() {
    lateinit var hub: Hub
        private set

    override fun onCreate() {
        super.onCreate()
        Notes.createChannels(this)
        hub = Hub(this)
        hub.scope.launch(Dispatchers.IO) { clearOwnFiles(this@SymbolonApp) }
    }
}

/** [parent] is where "back" leads. */
enum class Screen(val parent: Screen? = null) {
    MAIN,
    CONNECT(MAIN),
    /** The introduction after the first PC: a greeting, the permissions, something to try. */
    HELLO(MAIN),
    /** After every pairing, if something is missing. */
    PERMISSIONS(MAIN),
    TRY(MAIN),
    COMMAND(MAIN),
    DECK(MAIN),
    /** What a command says that was started there. */
    DECK_OUTPUT(DECK),
    /** The phone as a clock next to the PC. */
    DESK(MAIN),
    SET_DESK(DESK),
    /** Opens the camera app, and then this is gone again. */
    PHOTO(MAIN),
    /** Paper that becomes a file on the PC. */
    SCAN(MAIN),
    /** A voice memo for the PC. */
    RECORDER(MAIN),
    TERMINAL(MAIN),
    TABLET(MAIN),
    GAMEPAD(MAIN),
    PC_SCREEN(MAIN),
    PC_CAMERA(MAIN),
    /** This phone as the camera of the PC. */
    CAMERA(MAIN),
    NOTES(MAIN),
    NOTE(NOTES),
    /** Which cards the start page has, and in which order. */
    HOME_CARDS(MAIN),
    // the cards of the settings are on the page "More", and some of these pages are also opened from elsewhere
    SET_LOOK(MAIN),
    SET_TOUCHPAD(MAIN),
    SET_AIR(MAIN),
    SET_NOTICES(MAIN),
    SET_APPS(SET_NOTICES),
    SET_SHARING(MAIN),
    SET_RIGHTS(MAIN),
    SET_CONNECTION(MAIN),
    SET_PERMISSIONS(MAIN),
    SET_LOCK(MAIN),
    SET_WIDGETS(MAIN),
    GESTURES(SET_TOUCHPAD),
    /** What has changed in each version. */
    NEWS(MAIN),
}

/** The places of the main screen. Those that [steer] the PC are one in the bar. */
enum class Tab(val steer: Boolean = false) { HOME, FILES, MORE, TOUCHPAD(true), AIR(true), REMOTE(true) }

/** A key like Ctrl: held for the next key, or until it is tapped again. */
enum class Hold { OFF, ONCE, LOCKED }

data class UiState(
    val screen: Screen = Screen.CONNECT,
    val pcs: List<Pc> = emptyList(),
    val link: LinkState = LinkState.OFF,
    val roundTrip: Int? = null,
    val paused: Boolean = false,
    val tab: Tab = Tab.HOME,
    val keyboard: Boolean = false,
    val holds: Map<Int, Hold> = emptyMap(),
    val settings: Settings = Settings(),
    /** Counts up when the text field has to start afresh, because the caret on the PC may have moved. */
    val typingRound: Int = 0,
    /** The hints on the touch surface go away once somebody has used it. */
    val touched: Boolean = false,
    /** Not locked. */
    val open: Boolean = true,
    /** The PCs that have disconnected this phone by hand. */
    val refused: Set<String> = emptySet(),
) {
    val pc get() = pcs.firstOrNull()

    /** Disconnected by hand, on one side or the other. */
    val apart get() = pc?.apart == true || pc?.id in refused

    /** Pointer, pen or keys are in use, so every swipe belongs to the PC. */
    val steering get() = open && (screen == Screen.TABLET || screen == Screen.GAMEPAD || screen == Screen.DECK || screen == Screen.PC_SCREEN || screen == Screen.MAIN && (tab == Tab.TOUCHPAD || tab == Tab.AIR))
    val fullScreen get() = steering && !keyboard || open && (screen == Screen.DESK || screen == Screen.PC_CAMERA)
    val stayOn get() = steering || open && (screen == Screen.PC_CAMERA || screen == Screen.MAIN && tab == Tab.REMOTE || screen == Screen.TERMINAL)
    /** Whether there is something to go back to inside the app. */
    val canGoBack get() = open && (keyboard || pc != null && (screen.parent != null || tab != Tab.HOME))
}

/** What the screens show and do. Pointer and keys go through [link], everything else through the [hub]. */
class AppModel(application: Application) : AndroidViewModel(application), Link.Listener {
    val hub = Hub.of(application)
    val network get() = hub.network
    val link = Link(network, hub.phoneId, this)

    private val mutableState = MutableStateFlow(
        UiState(screen = if (hub.pcs.value.isEmpty()) Screen.CONNECT else Screen.MAIN, pcs = hub.pcs.value, settings = hub.settings.value, open = hub.lock.isOpen, tab = firstTab()),
    )

    private fun firstTab() = when (hub.settings.value.startWith) {
        StartWith.HOME -> Tab.HOME
        StartWith.TOUCHPAD -> Tab.TOUCHPAD
        StartWith.LAST -> Tab.entries.find { it.name == hub.store.getString("lastTab", null) } ?: Tab.HOME
    }
    val state: StateFlow<UiState> = mutableState
    val pairing = MutableStateFlow<Pairing?>(null)
    val invited = MutableStateFlow<Invitation?>(null)

    /** Here, so that turning the phone does not end a recording. */
    val recorder by lazy { Recorder(application, viewModelScope) }

    private val mirror = TextMirror()
    private var visible = false

    init {
        viewModelScope.launch { hub.pcs.collect { pcs -> mutableState.update { it.copy(pcs = pcs) } } }
        viewModelScope.launch { hub.settings.collect { settings -> mutableState.update { it.copy(settings = settings) } } }
        viewModelScope.launch { hub.refused.collect { refused -> mutableState.update { it.copy(refused = refused) } } }
        viewModelScope.launch { hub.lock.open.collect(::locked) }
        link.way = { pc -> hub.link(pc.id)?.way ?: Way(pc.address) }
    }

    /** The app lock has opened or closed. */
    private fun locked(open: Boolean) {
        if (!open) {
            setKeyboard(false)
            releaseHolds()
            endPairing()
            link.disconnect()
        } else if (!state.value.open) {
            reach()
        }
        mutableState.update { it.copy(open = open) }
        if (open && keyboardLater) openKeyboard()
    }

    private var keyboardLater = false

    /** The keyboard was asked for from outside the app, which may be locked. */
    fun openKeyboard() {
        keyboardLater = !hub.lock.isOpen
        if (!keyboardLater && state.value.pc != null) setKeyboard(true)
    }

    fun changeLock(change: (Settings) -> Settings) {
        // the phone has just recognised its owner, so this does not lock anybody out
        hub.lock.recognised()
        change(change)
    }

    // --- connection -----------------------------------------------------------------------------------------

    /** The app is on the screen: connect, so that the first swipe already works. */
    fun appeared() {
        visible = true
        hub.appeared(this)
        network.stayAwake(true)
        reach()
    }

    /** Pointer and keys have a connection of their own while the app is on the screen. */
    private fun reach() {
        val pc = hub.pcs.value.firstOrNull() ?: return
        if (visible && hub.lock.isOpen && !pc.apart) link.connect(pc)
    }

    /** Disconnects a PC by hand, or connects it again. */
    fun part(pc: Pc, apart: Boolean) {
        hub.link(pc.id)?.let { hub.part(it, apart) }
        if (pc.id != state.value.pc?.id) return
        if (apart) {
            releaseHolds()
            link.disconnect()
        } else reach()
    }

    fun disappeared() {
        visible = false
        releaseHolds()
        link.disconnect()
        network.stayAwake(false)
        hub.disappeared(this)
    }

    /** The introduction is going on. */
    private var introducing = false

    /** What comes after the greeting. */
    fun introduce() = if (Permission.entries.all { it.granted(hub.app) }) show(Screen.TRY) else show(Screen.PERMISSIONS)

    fun permissionsDone() = show(if (introducing) Screen.TRY else Screen.MAIN).also { introducing = false }

    fun use(pc: Pc) {
        val isNew = hub.pcs.value.none { it.id == pc.id }
        introducing = hub.pcs.value.isEmpty() && !hub.store.getBoolean("introduced", false)
        if (introducing) hub.store.edit { putBoolean("introduced", true) }
        hub.use(pc)
        pairing.value = null
        val next = when {
            introducing -> Screen.HELLO
            isNew && Permission.entries.any { !it.granted(hub.app) } -> Screen.PERMISSIONS
            else -> Screen.MAIN
        }
        mutableState.update { it.copy(screen = next, pcs = hub.pcs.value, roundTrip = null, paused = false, holds = emptyMap()) }
        reach()
    }

    /** Forgets a PC. */
    fun remove(pc: Pc) {
        val current = state.value.pc?.id == pc.id
        hub.link(pc.id)?.let(hub::remove)
        if (!current) return
        link.disconnect()
        reach()
        if (hub.pcs.value.isEmpty()) mutableState.update { it.copy(screen = Screen.CONNECT, pcs = emptyList(), keyboard = false) }
    }

    fun startPairing(addresses: List<String>, invitation: Invitation? = null) {
        pairing.value?.cancel()
        pairing.value = Pairing(viewModelScope, network, hub.phoneId, hub.phoneName, addresses, invitation)
    }

    /** A link of the kind that is in the QR codes of the PCs. Any app and any website can open it, so it only asks. */
    fun invite(invitation: Invitation?) {
        invited.value = invitation
        if (invitation != null) show(Screen.CONNECT)
    }

    fun endPairing() {
        pairing.value?.cancel()
        pairing.value = null
    }

    override fun state(state: LinkState) = mutableState.update {
        it.copy(link = state, roundTrip = if (state == LinkState.CONNECTED) it.roundTrip else null,
            holds = if (state == LinkState.CONNECTED) it.holds else emptyMap())
    }

    private var smoothRoundTrip = 0.0
    private var shownRoundTrip = 0L

    override fun roundTrip(milliseconds: Double) {
        smoothRoundTrip = if (state.value.roundTrip == null) milliseconds else smoothRoundTrip + 0.1 * (milliseconds - smoothRoundTrip)
        val now = Link.now()
        if (now - shownRoundTrip < 700_000 && state.value.roundTrip != null) return
        shownRoundTrip = now
        mutableState.update { it.copy(roundTrip = smoothRoundTrip.toInt().coerceAtLeast(1)) }
    }

    /** The game controller on the screen, while there is one. */
    @Volatile var onRumble: ((Int, Int, Int) -> Unit)? = null

    override fun rumble(strong: Int, weak: Int, milliseconds: Int) {
        onRumble?.invoke(strong, weak, milliseconds)
    }

    override fun paused(paused: Boolean) {
        if (state.value.paused != paused) mutableState.update { it.copy(paused = paused) }
    }

    override fun moved(pc: Pc) {
        hub.link(pc.id)?.move(pc.address)
    }

    // --- screens --------------------------------------------------------------------------------------------

    fun show(screen: Screen) {
        if (state.value.keyboard) setKeyboard(false)
        mutableState.update { it.copy(screen = screen) }
    }

    fun back() {
        if (state.value.keyboard) return setKeyboard(false)
        if (state.value.screen == Screen.MAIN) setTab(Tab.HOME) else state.value.screen.parent?.let(::show)
    }

    fun setTab(tab: Tab) {
        if (state.value.keyboard && tab != Tab.TOUCHPAD && tab != Tab.AIR) setKeyboard(false)
        mutableState.update { it.copy(tab = tab) }
        hub.store.edit { putString("lastTab", tab.name) }
        if (tab.steer) steeredWith = tab
    }

    private var steeredWith = Tab.TOUCHPAD

    /** Steers the PC in the way that was used last. */
    fun steer() = setTab(steeredWith)

    /** A place of the main screen, from any page. */
    fun open(tab: Tab) {
        show(Screen.MAIN)
        setTab(tab)
    }

    fun setKeyboard(open: Boolean) {
        if (open == state.value.keyboard) return
        if (!open) releaseHolds()
        mirror.forget()
        mutableState.update {
            it.copy(keyboard = open, typingRound = it.typingRound + 1, tab = if (open && it.screen == Screen.MAIN && it.tab != Tab.AIR) Tab.TOUCHPAD else it.tab)
        }
    }

    fun touched() {
        if (!state.value.touched) mutableState.update { it.copy(touched = true) }
    }

    fun change(change: (Settings) -> Settings) = hub.change(change(hub.settings.value))

    // --- typing ---------------------------------------------------------------------------------------------

    /** The text field now contains [text]. */
    fun typed(text: String) {
        val change = mirror.update(text)
        if (change.empty) return
        if (change.erase > 0) link.erase(change.erase)
        if (change.insert.isNotEmpty()) link.text(change.insert)
        // a shortcut such as Ctrl+C is no text, and after Enter the line is done
        if (state.value.holds.any { it.key != Keys.SHIFT } || change.insert.endsWith('\n')) startTypingAfresh()
        releaseOnce()
    }

    /** Backspace in the empty field: the PC may still have something to erase. */
    fun erasedEmpty(count: Int) = link.erase(count)

    /** After a click or an arrow key the caret is somewhere else. */
    fun startTypingAfresh() {
        mirror.forget()
        if (state.value.keyboard) mutableState.update { it.copy(typingRound = it.typingRound + 1) }
    }

    fun key(code: Int, down: Boolean) {
        link.key(code, down)
        if (!down) {
            startTypingAfresh()
            releaseOnce()
        }
    }

    fun press(code: Int) {
        key(code, true)
        key(code, false)
    }

    fun shortcut(modifier: Int, letter: String) {
        link.key(modifier, true)
        link.text(letter)
        link.key(modifier, false)
        startTypingAfresh()
        releaseOnce()
    }

    /** Off, for the next key, until tapped again. */
    fun tapHold(code: Int) {
        val next = when (state.value.holds[code] ?: Hold.OFF) {
            Hold.OFF -> Hold.ONCE
            Hold.ONCE -> Hold.LOCKED
            Hold.LOCKED -> Hold.OFF
        }
        if (next == Hold.ONCE) link.key(code, true)
        if (next == Hold.OFF) link.key(code, false)
        mutableState.update { it.copy(holds = if (next == Hold.OFF) it.holds - code else it.holds + (code to next)) }
    }

    /** A click counts as the next key as well: Ctrl, then a click. */
    fun releaseOnce() {
        val once = state.value.holds.filterValues { it == Hold.ONCE }.keys
        if (once.isEmpty()) return
        once.forEach { link.key(it, false) }
        mutableState.update { it.copy(holds = it.holds - once) }
    }

    private fun releaseHolds() {
        state.value.holds.keys.forEach { link.key(it, false) }
        mutableState.update { it.copy(holds = emptyMap()) }
    }

    override fun onCleared() {
        recorder.discard()
        link.disconnect()
        network.stayAwake(false)
        hub.disappeared(this)
    }
}

/** Linux key codes (linux/input-event-codes.h). */
object Keys {
    const val ESC = 1
    const val BACKSPACE = 14
    const val TAB = 15
    const val ENTER = 28
    const val CTRL = 29
    const val SHIFT = 42
    const val ALT = 56
    const val F1 = 59
    const val F11 = 87
    const val HOME = 102
    const val UP = 103
    const val PAGE_UP = 104
    const val LEFT = 105
    const val RIGHT = 106
    const val END = 107
    const val DOWN = 108
    const val PAGE_DOWN = 109
    const val DELETE = 111
    const val MUTE = 113
    const val VOLUME_DOWN = 114
    const val VOLUME_UP = 115
    const val META = 125
    const val NEXT_TRACK = 163
    const val PLAY_PAUSE = 164
    const val PREVIOUS_TRACK = 165
    const val PERIOD = 52

    fun function(number: Int) = if (number <= 10) F1 + number - 1 else F11 + number - 11
}
