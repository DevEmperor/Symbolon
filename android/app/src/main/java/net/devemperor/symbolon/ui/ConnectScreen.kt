package net.devemperor.symbolon.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Computer
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import net.devemperor.symbolon.AppModel
import net.devemperor.symbolon.R
import net.devemperor.symbolon.UiState
import net.devemperor.symbolon.net.FoundPc
import net.devemperor.symbolon.net.Pairing

@Composable
fun ConnectScreen(model: AppModel, state: UiState) {
    val pairing by model.pairing.collectAsStateWithLifecycle()
    pairing?.let { return PairingSteps(model, it) }

    val search = remember { model.network.discover() }
    val found by search.collectAsStateWithLifecycle(emptyList())
    var manual by rememberSaveable { mutableStateOf(false) }

    Column(Modifier.fillMaxSize().safeDrawingPadding().imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 22.dp)) {
        Spacer(Modifier.height(36.dp))
        Text(stringResource(R.string.connect_title), fontSize = 30.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(8.dp))
        Text(stringResource(R.string.connect_help), color = MaterialTheme.colorScheme.onSurfaceVariant, lineHeight = 22.sp)
        Spacer(Modifier.height(26.dp))

        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            for (pc in found) {
                val known = state.pcs.find { it.id == pc.id }
                PcRow(pc, known != null) {
                    if (known != null) model.use(known.copy(address = pc.address, name = pc.name)) else model.startPairing(pc.addresses)
                }
            }
        }
        if (found.isEmpty()) {
            Row(Modifier.padding(vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                if (model.network.available) {
                    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.size(14.dp))
                }
                Text(stringResource(if (model.network.available) R.string.connect_searching else R.string.connect_no_wifi))
            }
        }
        Spacer(Modifier.height(18.dp))

        if (!manual) {
            TextButton(onClick = { manual = true }) { Text(stringResource(R.string.connect_manual)) }
        } else {
            var address by rememberSaveable { mutableStateOf("") }
            val go = { if (address.isNotBlank()) model.startPairing(listOf(address.trim())) }
            OutlinedTextField(
                address, { address = it }, Modifier.fillMaxWidth(), singleLine = true,
                label = { Text(stringResource(R.string.connect_manual_hint)) },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
                keyboardActions = KeyboardActions(onGo = { go() }),
            )
            Spacer(Modifier.height(10.dp))
            Button(onClick = go, enabled = address.isNotBlank()) { Text(stringResource(R.string.connect_manual_go)) }
        }
    }
}

@Composable
private fun PcRow(pc: FoundPc, known: Boolean, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(MaterialTheme.colorScheme.surfaceVariant)
        .clickable(onClick = onClick).padding(horizontal = 18.dp, vertical = 16.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    Icon(Icons.Outlined.Computer, null, Modifier.size(28.dp), tint = MaterialTheme.colorScheme.primary)
    Spacer(Modifier.size(16.dp))
    Column {
        Text(pc.name, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
        Text(stringResource(if (known) R.string.connect_paired else R.string.connect_new), color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 14.sp)
    }
}

@Composable
private fun PairingSteps(model: AppModel, pairing: Pairing) {
    val step by pairing.state.collectAsState()
    BackHandler { model.endPairing() }
    LaunchedEffect(step) { (step as? Pairing.State.Done)?.let { model.use(it.pc) } }

    Column(
        Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        when (val now = step) {
            is Pairing.State.Compare -> {
                Title(stringResource(R.string.pair_compare))
                Spacer(Modifier.height(20.dp))
                Text(now.code.take(3) + " " + now.code.drop(3), color = MaterialTheme.colorScheme.primary, fontSize = 56.sp, fontWeight = FontWeight.Light)
                Spacer(Modifier.height(24.dp))
                if (now.confirmed) {
                    Text(stringResource(R.string.pair_wait), color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
                } else {
                    Button(onClick = pairing::confirm, Modifier.height(52.dp)) { Text(stringResource(R.string.pair_yes), fontSize = 16.sp) }
                }
                Spacer(Modifier.height(8.dp))
                TextButton(onClick = model::endPairing) { Text(stringResource(R.string.pair_cancel)) }
            }
            Pairing.State.Asking, is Pairing.State.Done -> {
                CircularProgressIndicator()
                Spacer(Modifier.height(18.dp))
                Text(stringResource(R.string.pair_asking))
            }
            else -> {
                Title(stringResource(when (now) {
                    Pairing.State.Closed -> R.string.pair_closed
                    Pairing.State.Refused -> R.string.pair_refused
                    else -> R.string.pair_no_answer
                }))
                Spacer(Modifier.height(22.dp))
                Button(onClick = model::endPairing) { Text(stringResource(R.string.pair_back)) }
            }
        }
    }
}

@Composable
private fun Title(text: String) = Text(text, fontSize = 21.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center, lineHeight = 28.sp)
