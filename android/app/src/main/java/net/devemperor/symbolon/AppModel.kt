package net.devemperor.symbolon

import android.app.Application
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings as SystemSettings
import android.widget.Toast
import androidx.core.content.edit
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import net.devemperor.symbolon.core.TextMirror
import net.devemperor.symbolon.net.Crypto
import net.devemperor.symbolon.net.Link
import net.devemperor.symbolon.net.LinkState
import net.devemperor.symbolon.net.LocalNetwork
import net.devemperor.symbolon.net.Pairing
import net.devemperor.symbolon.net.Pc
import net.devemperor.symbolon.net.fromHex
import net.devemperor.symbolon.net.toHex
import org.json.JSONArray
import org.json.JSONObject

class SymbolonApp : Application()

data class Settings(
    val pointerSpeed: Float = 1f,
    val tapToClick: Boolean = true,
    val airSpeed: Float = 1f,
    val airCalm: Float = 0.5f,
    val airAlways: Boolean = false,
    val scrollSpeed: Float = 1f,
    val scrollNatural: Boolean = true,
    val volumeKeys: Boolean = true,
    val haptics: Boolean = true,
)

enum class Screen { CONNECT, CONTROL, SETTINGS }

enum class Mode { TOUCHPAD, AIR, REMOTE }

/** A key like Ctrl: held for the next key, or until it is tapped again. */
enum class Hold { OFF, ONCE, LOCKED }

data class UiState(
    val screen: Screen = Screen.CONNECT,
    val pcs: List<Pc> = emptyList(),
    val pc: Pc? = null,
    val link: LinkState = LinkState.OFF,
    val roundTrip: Int? = null,
    val paused: Boolean = false,
    val mode: Mode = Mode.TOUCHPAD,
    val keyboard: Boolean = false,
    val holds: Map<Int, Hold> = emptyMap(),
    val settings: Settings = Settings(),
    /** Counts up when the text field has to start afresh, because the caret on the PC may have moved. */
    val typingRound: Int = 0,
    /** The hints on the touch surface go away once somebody has used it. */
    val touched: Boolean = false,
)

class AppModel(application: Application) : AndroidViewModel(application), Link.Listener {
    private val store: SharedPreferences = application.getSharedPreferences("symbolon", Context.MODE_PRIVATE)
    private val phoneId: ByteArray = store.getString("phoneId", null)?.fromHex()
        ?: Crypto.randomBytes(16).also { store.edit { putString("phoneId", it.toHex()) } }
    private val main = Handler(Looper.getMainLooper())

    val network = LocalNetwork(application)
    val link = Link(network, phoneId, this)

    private val mutableState = MutableStateFlow(load())
    val state: StateFlow<UiState> = mutableState
    val pairing = MutableStateFlow<Pairing?>(null)

    private val mirror = TextMirror()
    private var visible = false

    // --- connection -----------------------------------------------------------------------------------------

    /** The app is on the screen: connect, so that the first swipe already works. */
    fun appeared() {
        visible = true
        network.stayAwake(true)
        state.value.pc?.let(link::connect)
    }

    fun disappeared() {
        visible = false
        releaseHolds()
        link.disconnect()
        network.stayAwake(false)
    }

    fun use(pc: Pc) {
        mutableState.update { state ->
            val others = state.pcs.filter { it.id != pc.id }
            state.copy(screen = Screen.CONTROL, pc = pc, pcs = listOf(pc) + others, roundTrip = null, paused = false)
        }
        savePcs()
        pairing.value = null
        if (visible) link.connect(pc)
    }

    fun startPairing(addresses: List<String>) {
        pairing.value?.cancel()
        pairing.value = Pairing(viewModelScope, network, phoneId, phoneName(), addresses)
    }

    fun endPairing() {
        pairing.value?.cancel()
        pairing.value = null
    }

    fun choosePc() {
        link.disconnect()
        mutableState.update { it.copy(screen = Screen.CONNECT, pc = null, keyboard = false, holds = emptyMap()) }
    }

    private fun phoneName() = SystemSettings.Global.getString(getApplication<Application>().contentResolver, SystemSettings.Global.DEVICE_NAME)
        ?: Build.MODEL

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

    override fun paused(paused: Boolean) {
        if (state.value.paused != paused) mutableState.update { it.copy(paused = paused) }
    }

    override fun moved(pc: Pc) {
        mutableState.update { state -> state.copy(pc = pc, pcs = state.pcs.map { if (it.id == pc.id) pc else it }) }
        savePcs()
    }

    // --- screens --------------------------------------------------------------------------------------------

    fun show(screen: Screen) = mutableState.update { it.copy(screen = screen, keyboard = false) }

    fun setMode(mode: Mode) = mutableState.update { it.copy(mode = mode, keyboard = if (mode == Mode.REMOTE) false else it.keyboard) }

    fun setKeyboard(open: Boolean) {
        if (open == state.value.keyboard) return
        if (!open) releaseHolds()
        mirror.forget()
        mutableState.update {
            it.copy(keyboard = open, typingRound = it.typingRound + 1, mode = if (open && it.mode == Mode.REMOTE) Mode.TOUCHPAD else it.mode)
        }
    }

    fun touched() {
        if (!state.value.touched) mutableState.update { it.copy(touched = true) }
    }

    fun change(settings: Settings) {
        mutableState.update { it.copy(settings = settings) }
        store.edit {
            putFloat("pointerSpeed", settings.pointerSpeed)
            putBoolean("tapToClick", settings.tapToClick)
            putFloat("airSpeed", settings.airSpeed)
            putFloat("airCalm", settings.airCalm)
            putBoolean("airAlways", settings.airAlways)
            putFloat("scrollSpeed", settings.scrollSpeed)
            putBoolean("scrollNatural", settings.scrollNatural)
            putBoolean("volumeKeys", settings.volumeKeys)
            putBoolean("haptics", settings.haptics)
        }
    }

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

    // --- clipboard ------------------------------------------------------------------------------------------

    private val clipboard get() = getApplication<Application>().getSystemService(ClipboardManager::class.java)

    fun sendClipboard() {
        val text = clipboard.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(getApplication())?.toString()
        if (text.isNullOrEmpty()) return toast(R.string.clipboard_empty)
        link.sendClipboard(text)
        toast(R.string.clipboard_sent)
    }

    override fun clipboard(text: String) {
        main.post {
            if (text.isEmpty()) return@post toast(R.string.clipboard_empty)
            clipboard.setPrimaryClip(ClipData(ClipDescription("Symbolon", arrayOf(ClipDescription.MIMETYPE_TEXT_PLAIN)), ClipData.Item(text)))
            toast(R.string.clipboard_received)
        }
    }

    private fun toast(text: Int) = Toast.makeText(getApplication(), text, Toast.LENGTH_SHORT).show()

    // --- storage --------------------------------------------------------------------------------------------

    private fun load(): UiState {
        val pcs = runCatching {
            val list = JSONArray(store.getString("pcs", "[]"))
            (0 until list.length()).map { list.getJSONObject(it) }
                .map { Pc(it.getString("id"), it.getString("name"), it.getString("address"), it.getString("key")) }
        }.getOrDefault(emptyList())
        val normal = Settings()
        return UiState(
            screen = if (pcs.isEmpty()) Screen.CONNECT else Screen.CONTROL,
            pcs = pcs,
            pc = pcs.firstOrNull(),
            settings = Settings(
                pointerSpeed = store.getFloat("pointerSpeed", normal.pointerSpeed),
                tapToClick = store.getBoolean("tapToClick", normal.tapToClick),
                airSpeed = store.getFloat("airSpeed", normal.airSpeed),
                airCalm = store.getFloat("airCalm", normal.airCalm),
                airAlways = store.getBoolean("airAlways", normal.airAlways),
                scrollSpeed = store.getFloat("scrollSpeed", normal.scrollSpeed),
                scrollNatural = store.getBoolean("scrollNatural", normal.scrollNatural),
                volumeKeys = store.getBoolean("volumeKeys", normal.volumeKeys),
                haptics = store.getBoolean("haptics", normal.haptics),
            ),
        )
    }

    private fun savePcs() {
        val list = JSONArray()
        for (pc in state.value.pcs) {
            list.put(JSONObject().put("id", pc.id).put("name", pc.name).put("address", pc.address).put("key", pc.key))
        }
        store.edit { putString("pcs", list.toString()) }
    }

    override fun onCleared() {
        link.disconnect()
        network.stayAwake(false)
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
