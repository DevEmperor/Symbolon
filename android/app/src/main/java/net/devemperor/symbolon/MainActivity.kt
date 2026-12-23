package net.devemperor.symbolon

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
import net.devemperor.symbolon.ui.ConnectScreen
import net.devemperor.symbolon.ui.ControlPadView
import net.devemperor.symbolon.ui.ControlScreen
import net.devemperor.symbolon.ui.SymbolonTheme
import net.devemperor.symbolon.ui.SettingsScreen

class MainActivity : ComponentActivity() {
    private val model: AppModel by viewModels()

    /** The surface on the screen, so that the volume keys click through it. */
    var pad: ControlPadView? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(SystemBarStyle.dark(Color.TRANSPARENT), SystemBarStyle.dark(Color.TRANSPARENT))
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContent {
            val state by model.state.collectAsStateWithLifecycle()
            // full screen while steering: no bar to hit by accident, and swipes from the edge belong to the pointer
            LaunchedEffect(state.screen, state.keyboard) {
                val bars = WindowCompat.getInsetsController(window, window.decorView)
                bars.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                if (state.screen == Screen.CONTROL && !state.keyboard) bars.hide(WindowInsetsCompat.Type.systemBars())
                else bars.show(WindowInsetsCompat.Type.systemBars())
            }
            SymbolonTheme {
                Surface(Modifier.fillMaxSize()) {
                    when (state.screen) {
                        Screen.CONNECT -> ConnectScreen(model, state)
                        Screen.CONTROL -> ControlScreen(model, state, onPad = { pad = it })
                        Screen.SETTINGS -> SettingsScreen(model, state)
                    }
                }
                BackHandler(enabled = state.keyboard) { model.setKeyboard(false) }
                BackHandler(enabled = state.screen == Screen.SETTINGS) { model.show(Screen.CONTROL) }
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

    /** Air mouse: the volume keys are mouse buttons, felt without looking. Otherwise they change the PC's volume. */
    private fun volumeKey(code: Int, down: Boolean, repeated: Boolean): Boolean {
        val state = model.state.value
        val up = code == KeyEvent.KEYCODE_VOLUME_UP
        if (!up && code != KeyEvent.KEYCODE_VOLUME_DOWN || state.screen != Screen.CONTROL || !state.settings.volumeKeys) return false
        if (repeated) return true
        if (state.mode == Mode.AIR) pad?.press(if (up) Button.LEFT else Button.RIGHT, down)
        else model.link.key(if (up) Keys.VOLUME_UP else Keys.VOLUME_DOWN, down)
        return true
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent) =
        volumeKey(keyCode, true, event.repeatCount > 0) || super.onKeyDown(keyCode, event)

    override fun onKeyUp(keyCode: Int, event: KeyEvent) =
        volumeKey(keyCode, false, false) || super.onKeyUp(keyCode, event)
}
