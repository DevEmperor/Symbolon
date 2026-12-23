package net.devemperor.symbolon

import android.content.pm.ActivityInfo
import android.graphics.Color
import android.os.Bundle
import android.view.KeyEvent
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import net.devemperor.symbolon.core.Button
import net.devemperor.symbolon.ui.AirSettings
import net.devemperor.symbolon.ui.ConnectScreen
import net.devemperor.symbolon.ui.ConnectionSettings
import net.devemperor.symbolon.ui.ControlPadView
import net.devemperor.symbolon.ui.FeaturesScreen
import net.devemperor.symbolon.ui.GesturesScreen
import net.devemperor.symbolon.ui.MainScreen
import net.devemperor.symbolon.ui.SettingsScreen
import net.devemperor.symbolon.ui.SymbolonTheme
import net.devemperor.symbolon.ui.TouchpadSettings

class MainActivity : ComponentActivity() {
    private val model: AppModel by viewModels()

    /** The surface on the screen, so that the volume keys click through it. */
    var pad: ControlPadView? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(SystemBarStyle.dark(Color.TRANSPARENT), SystemBarStyle.dark(Color.TRANSPARENT))
        setContent {
            val state by model.state.collectAsStateWithLifecycle()
            // full screen while steering: no bar to hit by accident, and swipes from the edge belong to the pointer
            LaunchedEffect(state.steering, state.keyboard) {
                val bars = WindowCompat.getInsetsController(window, window.decorView)
                bars.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                if (state.steering && !state.keyboard) bars.hide(WindowInsetsCompat.Type.systemBars())
                else bars.show(WindowInsetsCompat.Type.systemBars())
                if (state.steering) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
            // while the phone is waved about as an air mouse, the screen must not turn
            val waving = state.screen == Screen.MAIN && state.tab == Tab.AIR || state.screen == Screen.SET_AIR
            LaunchedEffect(waving) {
                requestedOrientation = if (waving) ActivityInfo.SCREEN_ORIENTATION_LOCKED else ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            }
            SymbolonTheme {
                Surface(Modifier.fillMaxSize()) {
                    when (state.screen) {
                        Screen.CONNECT -> ConnectScreen(model, state)
                        Screen.MAIN -> MainScreen(model, state, onPad = { pad = it })
                        Screen.FEATURES, Screen.SET_FEATURES -> FeaturesScreen(model, state)
                        Screen.SETTINGS -> SettingsScreen(model, state)
                        Screen.SET_TOUCHPAD -> TouchpadSettings(model, state)
                        Screen.SET_AIR -> AirSettings(model, state)
                        Screen.SET_CONNECTION -> ConnectionSettings(model, state)
                        Screen.GESTURES -> GesturesScreen(model)
                    }
                }
                BackHandler(enabled = state.keyboard || state.screen.parent != null && state.pc != null) { model.back() }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        model.appeared()
    }

    override fun onStop() {
        super.onStop()
        model.disappeared()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        // the clipboard can only be read now
        if (hasFocus && model.hub.settings.value.clipboardOnOpen) model.hub.clipboards.send(onlyNew = true, quiet = true)
    }

    /** Air mouse: the volume keys are mouse buttons, felt without looking. Otherwise they change the PC's volume. */
    private fun volumeKey(code: Int, down: Boolean, repeated: Boolean): Boolean {
        val state = model.state.value
        val up = code == KeyEvent.KEYCODE_VOLUME_UP
        if (!up && code != KeyEvent.KEYCODE_VOLUME_DOWN || state.screen != Screen.MAIN || !state.settings.volumeKeys) return false
        if (state.link != net.devemperor.symbolon.net.LinkState.CONNECTED) return false
        if (repeated) return true
        if (state.tab == Tab.AIR) pad?.press(if (up) Button.LEFT else Button.RIGHT, down)
        else model.link.key(if (up) Keys.VOLUME_UP else Keys.VOLUME_DOWN, down)
        return true
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent) =
        volumeKey(keyCode, true, event.repeatCount > 0) || super.onKeyDown(keyCode, event)

    override fun onKeyUp(keyCode: Int, event: KeyEvent) =
        volumeKey(keyCode, false, false) || super.onKeyUp(keyCode, event)
}
