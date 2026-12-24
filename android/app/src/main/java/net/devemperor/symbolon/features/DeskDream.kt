package net.devemperor.symbolon.features

import android.service.dreams.DreamService
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import net.devemperor.symbolon.Hub
import net.devemperor.symbolon.ui.DeskFace
import net.devemperor.symbolon.ui.Palette
import net.devemperor.symbolon.ui.SymbolonTheme
import net.devemperor.symbolon.ui.rememberDarkRoom

/** The clock as the screen saver of Android: it comes by itself while the phone is charged. Any touch ends it. */
class DeskDream : DreamService(), LifecycleOwner, SavedStateRegistryOwner {
    private val life = LifecycleRegistry(this)
    private val saved = SavedStateRegistryController.create(this)
    override val lifecycle: Lifecycle get() = life
    override val savedStateRegistry get() = saved.savedStateRegistry

    override fun onCreate() {
        super.onCreate()
        saved.performRestore(null)
        life.currentState = Lifecycle.State.CREATED
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        isInteractive = false
        isFullscreen = true
        val hub = Hub.of(this)
        Palette.load(this)
        window.decorView.setViewTreeLifecycleOwner(this)
        window.decorView.setViewTreeSavedStateRegistryOwner(this)
        setContentView(ComposeView(this).apply {
            setContent {
                val settings by hub.settings.collectAsStateWithLifecycle()
                val links by hub.links.collectAsStateWithLifecycle()
                val night = rememberDarkRoom(settings.deskDim)
                LaunchedEffect(night) { isScreenBright = !night }
                SymbolonTheme {
                    // black, whatever is chosen for the app: it may shine all night
                    SymbolonTheme(Palette.terminal ?: return@SymbolonTheme) {
                        Box(Modifier.fillMaxSize().background(Color.Black)) { DeskFace(hub, links.firstOrNull(), black = true, night = night, seconds = settings.deskSeconds && !night) }
                    }
                }
            }
        })
    }

    override fun onDreamingStarted() {
        super.onDreamingStarted()
        life.currentState = Lifecycle.State.RESUMED
    }

    override fun onDreamingStopped() {
        life.currentState = Lifecycle.State.CREATED
        super.onDreamingStopped()
    }

    override fun onDestroy() {
        life.currentState = Lifecycle.State.DESTROYED
        super.onDestroy()
    }
}
