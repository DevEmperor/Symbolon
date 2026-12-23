package net.devemperor.symbolon

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Computer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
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
import net.devemperor.symbolon.ui.SymbolonTheme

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
            0 -> fail(R.string.not_connected)
            1 -> send(connected.single())
            else -> choices.value = connected
        }
    }

    private suspend fun send(pc: PcLink) {
        choices.value = null
        withTimeoutOrNull(6000) { pc.state.first { it == LinkState.CONNECTED } } ?: return fail(R.string.not_connected)
        val uris: List<Uri> = when (intent.action) {
            Intent.ACTION_SEND_MULTIPLE -> IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
            else -> listOfNotNull(IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java))
        }
        val text = intent.getStringExtra(Intent.EXTRA_TEXT)
        if (uris.isNotEmpty()) {
            val sources = withContext(Dispatchers.IO) { hub.sharing.openSources(uris) }
            hub.sharing.send(pc, sources)
            if (sources.isNotEmpty()) Toast.makeText(this, getString(R.string.sending_to, pc.pc.name), Toast.LENGTH_SHORT).show()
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
        AlertDialog(
            onDismissRequest = ::finish,
            confirmButton = { TextButton(onClick = ::finish) { Text(stringResource(R.string.cancel)) } },
            title = { Text(stringResource(if (pcs == null) R.string.send_preparing else R.string.send_where), fontSize = 20.sp) },
            text = {
                val list = pcs
                if (list == null) {
                    CircularProgressIndicator(Modifier.size(28.dp), strokeWidth = 2.5.dp)
                } else Column {
                    for (pc in list) Row(
                        Modifier.fillMaxWidth().clickable { lifecycleScope.launch { send(pc) } }.padding(vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Outlined.Computer, null, tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.size(14.dp))
                        Text(pc.pc.name, fontSize = 17.sp)
                    }
                }
            },
        )
    }
}
