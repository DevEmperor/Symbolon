package net.devemperor.symbolon

import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.size
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import net.devemperor.symbolon.features.Tap
import net.devemperor.symbolon.features.Tool
import net.devemperor.symbolon.net.LinkState
import net.devemperor.symbolon.ui.Question
import net.devemperor.symbolon.ui.SymbolonTheme

/**
 * Comes to the front, mostly unseen, for a tap outside the app that needs more than a tap: the app lock, a question, files,
 * a connection that is not there yet, or the clipboard, which Android only shows to whoever is in front.
 */
class TapActivity : ComponentActivity() {
    private enum class Shows { NOTHING, CONNECTING, QUESTION }

    private val hub get() = Hub.of(this)
    private val tap by lazy { Tap.of(intent) }
    private val shows = mutableStateOf(Shows.NOTHING)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        tap.tool?.let { setTitle(it.title) }
        val link = hub.links.value.firstOrNull() ?: return fail(getString(R.string.no_pc))
        hub.appeared(this)
        val picker = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
            lifecycleScope.launch {
                if (uris.isNotEmpty()) {
                    val sources = withContext(Dispatchers.IO) { hub.sharing.openSources(uris) }
                    if (!hub.outbox.patient && !connected(link)) return@launch
                    withContext(Dispatchers.IO) { hub.sharing.send(link, sources) }
                    if (link.connected && sources.isNotEmpty()) Tool.tell(hub, R.string.sending_to, link)
                }
                finish()
            }
        }
        // the choice of the files is still open
        if (savedInstanceState != null) return if (tap.tool == Tool.SEND_FILES) Unit else finish()
        setContent { SymbolonTheme { Dialog(link) } }
        allowed(link) {
            lifecycleScope.launch {
                if (tap.tool == Tool.SEND_FILES) return@launch runCatching { picker.launch(arrayOf("*/*")) }.onFailure { finish() }.let { }
                if (tap.tool != Tool.WAKE && !connected(link)) return@launch
                if (tap.tool == Tool.RESTART || tap.tool == Tool.SHUTDOWN) shows.value = Shows.QUESTION else act(link)
            }
        }
    }

    override fun onDestroy() {
        hub.disappeared(this)
        super.onDestroy()
    }

    /** Unlocking the PC asks for the owner in any case, and then not twice. */
    private fun allowed(link: PcLink, act: () -> Unit) {
        if (tap.free) return act()
        if (tap.tool != Tool.UNLOCK) return hub.lock.ask(this, ::finish, act)
        Identity.confirm(this, getString(R.string.pc_unlock_who, link.pc.name), ::finish) {
            hub.lock.recognised()
            act()
        }
    }

    /** Waits for the PC, and for what it says about itself right after that. */
    private suspend fun connected(link: PcLink): Boolean {
        // the clipboard goes to every PC that is there
        if (tap.tool == Tool.SEND_CLIPBOARD && hub.links.value.any { it.connected }) return true
        val patience = lifecycleScope.launch {
            delay(400)
            shows.value = Shows.CONNECTING
        }
        val there = withTimeoutOrNull(hub.patience) { link.state.first { it == LinkState.CONNECTED } } != null
        if (there && tap.tool?.power != null) withTimeoutOrNull(1500) { hub.pcStatus.info.first { link.id in it } }
        if (there && tap.tool?.group == Tool.Group.MUSIC) withTimeoutOrNull(1500) {
            hub.media.sound.first { link.id in it }
            hub.media.players.first { link.id in it }
        }
        patience.cancel()
        shows.value = Shows.NOTHING
        if (!there) fail(getString(R.string.widget_not_connected, link.pc.name))
        return there
    }

    private suspend fun act(link: PcLink) {
        if (tap.tool == Tool.SEND_CLIPBOARD) {
            // a dialog may still be on its way out
            withTimeoutOrNull(2000) { while (!hasWindowFocus()) delay(20) }
            hub.clipboards.send()
        } else {
            tap.act(hub, link)
        }
        // without the connection in the background it ends together with this screen
        if (!hub.settings.value.background) delay(1500)
        finish()
    }

    private fun fail(text: String) {
        Toast.makeText(this, text, Toast.LENGTH_LONG).show()
        finish()
    }

    override fun finish() {
        super.finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
    }

    @androidx.compose.runtime.Composable
    private fun Dialog(link: PcLink) {
        val now by shows
        when (now) {
            Shows.NOTHING -> Unit
            Shows.CONNECTING -> AlertDialog(
                onDismissRequest = ::finish,
                confirmButton = { TextButton(onClick = ::finish) { Text(stringResource(R.string.cancel)) } },
                title = { Text(stringResource(R.string.send_preparing), fontSize = 20.sp) },
                text = { CircularProgressIndicator(Modifier.size(28.dp), strokeWidth = 2.5.dp) },
            )
            Shows.QUESTION -> {
                val restart = tap.tool == Tool.RESTART
                Question(
                    stringResource(if (restart) R.string.power_restart_ask else R.string.power_shutdown_ask), stringResource(R.string.power_ask_more),
                    stringResource(if (restart) R.string.power_restart else R.string.power_shutdown),
                    // it closes first and acts after that
                    close = {
                        shows.value = Shows.NOTHING
                        window.decorView.post { if (!sure) finish() }
                    },
                ) {
                    sure = true
                    lifecycleScope.launch { act(link) }
                }
            }
        }
    }

    private var sure = false
}
