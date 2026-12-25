package net.devemperor.symbolon

import android.annotation.SuppressLint
import android.app.UiModeManager
import android.content.Intent
import android.content.pm.ActivityInfo
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.core.content.edit
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import net.devemperor.symbolon.core.Button
import net.devemperor.symbolon.net.Invitation
import net.devemperor.symbolon.ui.AirSettings
import net.devemperor.symbolon.ui.AppsScreen
import net.devemperor.symbolon.ui.Bars
import net.devemperor.symbolon.ui.CameraPage
import net.devemperor.symbolon.ui.CommandScreen
import net.devemperor.symbolon.ui.ConnectScreen
import net.devemperor.symbolon.ui.ConnectionSettings
import net.devemperor.symbolon.ui.ControlPadView
import net.devemperor.symbolon.ui.DeckScreen
import net.devemperor.symbolon.ui.DeskScreen
import net.devemperor.symbolon.ui.DeskSettings
import net.devemperor.symbolon.ui.GamePadScreen
import net.devemperor.symbolon.ui.GamePadView
import net.devemperor.symbolon.ui.GesturesScreen
import net.devemperor.symbolon.ui.LockScreen
import net.devemperor.symbolon.ui.LockSettings
import net.devemperor.symbolon.ui.LookSettings
import net.devemperor.symbolon.ui.MainScreen
import net.devemperor.symbolon.ui.NewsScreen
import net.devemperor.symbolon.ui.NoteScreen
import net.devemperor.symbolon.ui.NotesScreen
import net.devemperor.symbolon.ui.NoticesSettings
import net.devemperor.symbolon.ui.HelloScreen
import net.devemperor.symbolon.ui.HomeCards
import net.devemperor.symbolon.ui.PcCameraPage
import net.devemperor.symbolon.ui.PcScreenPage
import net.devemperor.symbolon.ui.PermissionsScreen
import net.devemperor.symbolon.ui.PhotoScreen
import net.devemperor.symbolon.ui.RecorderScreen
import net.devemperor.symbolon.ui.RightsSettings
import net.devemperor.symbolon.ui.ScanScreen
import net.devemperor.symbolon.ui.SharingSettings
import net.devemperor.symbolon.ui.SymbolonTheme
import net.devemperor.symbolon.ui.TabletScreen
import net.devemperor.symbolon.ui.TerminalScreen
import net.devemperor.symbolon.ui.TouchpadSettings
import net.devemperor.symbolon.ui.TryScreen
import net.devemperor.symbolon.ui.WidgetSettings
import net.devemperor.symbolon.ui.colours

/** For those who switched the vibrations off. */
private object NoHaptics : HapticFeedback {
    override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) = Unit
}

class MainActivity : ComponentActivity() {
    private val model: AppModel by viewModels()

    /** The surface on the screen, so that the volume keys click through it. */
    var pad: ControlPadView? = null

    /** The one for games, so that a real controller goes through it as well. */
    private var gamepad: GamePadView? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) follow(intent)
        // without a veil behind the buttons of Android; whether they are light or dark is up to the theme
        enableEdgeToEdge(SystemBarStyle.dark(Color.TRANSPARENT), SystemBarStyle.dark(Color.TRANSPARENT))
        setContent {
            val state by model.state.collectAsStateWithLifecycle()
            // full screen while steering: no bar to hit by accident, and swipes from the edge belong to the pointer
            LaunchedEffect(state.fullScreen) {
                val bars = WindowCompat.getInsetsController(window, window.decorView)
                bars.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                if (state.fullScreen) bars.hide(WindowInsetsCompat.Type.systemBars())
                else bars.show(WindowInsetsCompat.Type.systemBars())
            }
            // slides are talked about for longer than a screen stays on, that is why the remote counts as well
            LaunchedEffect(state.stayOn) {
                if (state.stayOn) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
            // while the phone is waved about as an air mouse, the screen must not turn
            val waving = state.open && (state.screen == Screen.MAIN && state.tab == Tab.AIR || state.screen == Screen.SET_AIR)
            val playing = state.open && state.screen == Screen.GAMEPAD
            LaunchedEffect(waving, playing) {
                requestedOrientation = when {
                    waving -> ActivityInfo.SCREEN_ORIENTATION_LOCKED
                    // held with both hands, whatever the phone thinks about turning
                    playing -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                    else -> ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                }
            }
            // a page stays where it was scrolled to while the pages below it are open, and is forgotten after that
            val pages = rememberSaveableStateHolder()
            LaunchedEffect(state.screen) {
                val open = generateSequence(state.screen) { it.parent }.toSet()
                Screen.entries.filter { it !in open }.forEach { pages.removeState(it.name) }
            }
            val touch = LocalHapticFeedback.current
            LaunchedEffect(state.settings.lock) { hideFromOverview(state.settings.lock) }
            LaunchedEffect(state.open) { sendClipboard() }
            LaunchedEffect(state.settings.appearance) { tellAndroid(state.settings.appearance) }
            Drawn(state.open)
            SymbolonTheme {
                val shells by model.hub.terminals.shells.collectAsStateWithLifecycle()
                Bars(colours.dark || state.open && state.screen == Screen.TERMINAL && shells[state.pc?.id]?.allowed == true)
                CompositionLocalProvider(LocalHapticFeedback provides if (state.settings.haptics) touch else NoHaptics) { Surface(Modifier.fillMaxSize()) {
                    if (!state.open) LockScreen(model) else pages.SaveableStateProvider(state.screen.name) { when (state.screen) {
                        Screen.CONNECT -> ConnectScreen(model, state)
                        Screen.MAIN -> MainScreen(model, state, onPad = { pad = it })
                        Screen.HELLO -> HelloScreen(model, state)
                        Screen.TRY -> TryScreen(model, state)
                        Screen.HOME_CARDS -> HomeCards(model, state)
                        Screen.PERMISSIONS, Screen.SET_PERMISSIONS -> PermissionsScreen(model, state)
                        Screen.COMMAND, Screen.DECK_OUTPUT -> CommandScreen(model, state)
                        Screen.DECK -> DeckScreen(model, state)
                        Screen.PHOTO -> PhotoScreen(model, state)
                        Screen.SCAN -> ScanScreen(model, state)
                        Screen.RECORDER -> RecorderScreen(model, state)
                        Screen.DESK -> DeskScreen(model, state)
                        Screen.SET_DESK -> DeskSettings(model, state)
                        Screen.TERMINAL -> TerminalScreen(model, state)
                        Screen.TABLET -> TabletScreen(model, state)
                        Screen.GAMEPAD -> GamePadScreen(model, state) { gamepad = it }
                        Screen.PC_SCREEN -> PcScreenPage(model, state)
                        Screen.PC_CAMERA -> PcCameraPage(model, state)
                        Screen.CAMERA -> CameraPage(model, state)
                        Screen.NOTES -> NotesScreen(model)
                        Screen.NOTE -> NoteScreen(model)
                        Screen.SET_LOOK -> LookSettings(model, state)
                        Screen.SET_NOTICES -> NoticesSettings(model, state)
                        Screen.SET_APPS -> AppsScreen(model)
                        Screen.SET_SHARING -> SharingSettings(model, state)
                        Screen.SET_RIGHTS -> RightsSettings(model, state)
                        Screen.SET_TOUCHPAD -> TouchpadSettings(model, state)
                        Screen.SET_AIR -> AirSettings(model, state)
                        Screen.SET_CONNECTION -> ConnectionSettings(model, state)
                        Screen.SET_LOCK -> LockSettings(model, state)
                        Screen.SET_WIDGETS -> WidgetSettings(model, state)
                        Screen.GESTURES -> GesturesScreen(model)
                        Screen.NEWS -> NewsScreen(model)
                    } }
                } }
                BackHandler(enabled = state.canGoBack) { model.back() }
            }
        }
    }

    /** So that already the first picture of the app is as light or as dark as the app itself. */
    private fun tellAndroid(appearance: Appearance) {
        if (Build.VERSION.SDK_INT < 31) return
        val mode = when (appearance) {
            Appearance.SYSTEM -> UiModeManager.MODE_NIGHT_AUTO
            Appearance.DARK -> UiModeManager.MODE_NIGHT_YES
            Appearance.LIGHT -> UiModeManager.MODE_NIGHT_NO
        }
        // Android remembers it, and every call may draw the widgets again
        if (model.hub.store.getInt("nightMode", UiModeManager.MODE_NIGHT_AUTO) == mode) return
        getSystemService(UiModeManager::class.java).setApplicationNightMode(mode)
        model.hub.store.edit { putInt("nightMode", mode) }
    }

    // --- app lock -------------------------------------------------------------------------------------------

    private val content get() = findViewById<View>(android.R.id.content)
    /** The pages of the app are what the window has drawn last. */
    private var openDrawn = false

    @Composable
    private fun Drawn(open: Boolean) = SideEffect {
        openDrawn = open
        content.alpha = 1f
    }

    /** The overview of open apps shows a picture of each. */
    private fun hideFromOverview(hide: Boolean) {
        if (Build.VERSION.SDK_INT >= 33) setRecentsScreenshotEnabled(!hide)
        else if (hide) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
    }

    override fun onUserInteraction() {
        super.onUserInteraction()
        model.hub.lock.used()
    }

    @Deprecated("The way every other screen is opened goes through here")
    override fun startActivityForResult(intent: Intent, requestCode: Int, options: Bundle?) {
        model.hub.lock.outing()
        @Suppress("DEPRECATION")
        super.startActivityForResult(intent, requestCode, options)
    }

    /** Notifications lead to a page of the app. */
    private fun follow(intent: Intent?) {
        intent?.dataString?.let(Invitation::parse)?.let(model::invite)
        intent?.getStringExtra("pc")?.let { id -> model.hub.pcs.value.find { it.id == id } }?.takeIf { it.id != model.state.value.pc?.id }?.let(model::use)
        intent?.getStringExtra("screen")?.let { name -> Screen.entries.find { it.name == name } }?.let { if (model.state.value.pc != null) model.show(it) }
        intent?.getStringExtra("tab")?.let { name -> Tab.entries.find { it.name == name } }?.let { if (model.state.value.pc != null) { model.show(Screen.MAIN); model.setTab(it) } }
        intent?.getStringExtra("command")?.let { model.hub.pcControl.asked.value = it }
        if (intent?.getBooleanExtra("keyboard", false) == true) model.openKeyboard()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        follow(intent)
    }

    override fun onStart() {
        super.onStart()
        model.appeared()
        // not even for the moment until the lock screen is drawn
        if (openDrawn && !model.hub.lock.isOpen) content.alpha = 0f
    }

    override fun onResume() {
        super.onResume()
        // back from the system settings, where permissions are given and taken away
        model.hub.tellPermissions()
    }

    override fun onStop() {
        super.onStop()
        model.disappeared()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        sendClipboard()
    }

    /** The clipboard can only be read while the window has the focus. */
    private fun sendClipboard() {
        if (hasWindowFocus() && model.hub.lock.isOpen) model.hub.clipboards.look()
    }

    /** Air mouse: the volume keys are mouse buttons, felt without looking. Otherwise they change the PC's volume. */
    private fun volumeKey(code: Int, down: Boolean, repeats: Int = 0): Boolean {
        val state = model.state.value
        val repeated = repeats > 0
        val up = code == KeyEvent.KEYCODE_VOLUME_UP
        if (!up && code != KeyEvent.KEYCODE_VOLUME_DOWN || !state.open) return false
        // during a talk they turn the slides on every page
        if (model.hub.slides.pc.value != null) {
            if (down && !repeated) model.hub.slides.turn(up)
            return true
        }
        if (state.screen != Screen.MAIN || !state.settings.volumeKeys) return false
        if (state.link != net.devemperor.symbolon.net.LinkState.CONNECTED) return false
        if (state.tab == Tab.AIR) {
            if (!repeated) pad?.press(if (up) Button.LEFT else Button.RIGHT, down)
            return true
        }
        // every other repetition while it is held is fast enough
        if (!down || repeats % 2 != 0) return true
        val pc = state.pc?.let { model.hub.link(it.id) }
        val volume = pc?.let { model.hub.media.sound.value[it.id]?.output?.volume }
        // louder than 100 % is up to the PC itself, and so is everything if it says nothing about its speakers
        if (pc == null || volume == null || volume > 100 || volume == 100 && up) model.press(if (up) Keys.VOLUME_UP else Keys.VOLUME_DOWN)
        else model.hub.media.step(pc, up)
        return true
    }

    // before anything else, or Android would go back with one button and move the focus with another
    @SuppressLint("RestrictedApi")
    override fun dispatchKeyEvent(event: KeyEvent) = gamepad?.key(event) == true || super.dispatchKeyEvent(event)

    override fun dispatchGenericMotionEvent(event: MotionEvent) = gamepad?.motion(event) == true || super.dispatchGenericMotionEvent(event)

    override fun onKeyDown(keyCode: Int, event: KeyEvent) =
        volumeKey(keyCode, true, event.repeatCount) || super.onKeyDown(keyCode, event)

    override fun onKeyUp(keyCode: Int, event: KeyEvent) =
        volumeKey(keyCode, false) || super.onKeyUp(keyCode, event)
}
