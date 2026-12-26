package net.devemperor.symbolon

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.IntentCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import net.devemperor.symbolon.net.LinkState
import net.devemperor.symbolon.ui.Ic
import net.devemperor.symbolon.ui.Sheet
import net.devemperor.symbolon.ui.SymbolonTheme
import net.devemperor.symbolon.ui.colours
import net.devemperor.symbolon.ui.press

/** What other apps share arrives here. With one PC there is nothing to ask. */
class SendActivity : ComponentActivity() {
    private val hub get() = Hub.of(this)
    private val choices = mutableStateOf<List<PcLink>?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        hub.appeared(this)
        hub.lock.ask(this, refused = ::finish) {
            setContent { SymbolonTheme { Dialog() } }
            lifecycleScope.launch { choose() }
        }
    }

    override fun onDestroy() {
        hub.disappeared(this)
        super.onDestroy()
    }

    private suspend fun choose() {
        val links = hub.links.value
        // the direct entry of the share sheet names the PC
        val named = intent.getStringExtra(Intent.EXTRA_SHORTCUT_ID)
        val wanted = links.find { it.id == named }
        if (links.isEmpty()) return fail(R.string.no_pc)
        // the entry of a PC that was removed must not lead to another one
        if (named != null && wanted == null) return fail(R.string.status_not_paired)
        val single = wanted ?: links.singleOrNull()
        if (single != null) return send(single)
        delay(400)
        val connected = links.filter { it.connected }
        when (connected.size) {
            // it can also wait for one that is away
            0 -> if (hub.outbox.patient) choices.value = links else fail(R.string.not_connected)
            1 -> send(connected.single())
            else -> choices.value = connected
        }
    }

    private suspend fun send(pc: PcLink) {
        choices.value = null
        val there = withTimeoutOrNull(if (hub.outbox.patient) 2500L else hub.patience) { pc.state.first { it == LinkState.CONNECTED } } != null
        if (!there && !hub.outbox.patient) return fail(R.string.not_connected)
        val uris: List<Uri> = when (intent.action) {
            Intent.ACTION_SEND_MULTIPLE -> IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
            else -> listOfNotNull(IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java))
        }
        // text that was marked somewhere comes under another name
        val text = intent.getStringExtra(Intent.EXTRA_TEXT) ?: intent.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)?.toString()
        if (uris.isNotEmpty()) {
            val sources = withContext(Dispatchers.IO) { hub.sharing.openSources(uris).also { hub.sharing.send(pc, it) } }
            if (there && sources.isNotEmpty()) Toast.makeText(this, getString(R.string.sending_to, pc.pc.name), Toast.LENGTH_SHORT).show()
        } else if (!text.isNullOrBlank()) {
            hub.sharing.sendText(pc, text)
        }
        finish()
    }

    private fun fail(text: Int) {
        Toast.makeText(this, text, Toast.LENGTH_LONG).show()
        finish()
    }

    @androidx.compose.runtime.Composable
    private fun Dialog() {
        val pcs by choices
        val list = pcs
        Sheet(stringResource(if (list == null) R.string.send_preparing else R.string.send_where), ::finish) {
            if (list == null) CircularProgressIndicator(Modifier.padding(4.dp).size(28.dp), colours.accent, 3.dp)
            else for (pc in list) Row(
                Modifier.padding(bottom = 6.dp).fillMaxWidth().heightIn(min = 68.dp).press(RoundedCornerShape(16.dp)) { lifecycleScope.launch { send(pc) } }.background(colours.pc).padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Ic(R.drawable.ic_monitor, null, size = 28.dp, tint = colours.pcMark)
                Text(pc.pc.name, Modifier.padding(start = 16.dp), fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}
