package net.devemperor.symbolon.ui

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import net.devemperor.symbolon.AppModel
import net.devemperor.symbolon.Permission
import net.devemperor.symbolon.R
import net.devemperor.symbolon.UiState
import net.devemperor.symbolon.core.Seam
import net.devemperor.symbolon.net.FoundPc
import net.devemperor.symbolon.net.Invitation
import net.devemperor.symbolon.net.LinkState
import net.devemperor.symbolon.net.Pairing
import net.devemperor.symbolon.net.fromHex

/** The two halves lie apart: the PCs nearby are in the upper one, this phone is the lower one. */
@Composable
fun ConnectScreen(model: AppModel, state: UiState) {
    val pairing by model.pairing.collectAsStateWithLifecycle()
    pairing?.let { return PairingSteps(model, it) }

    val invited by model.invited.collectAsStateWithLifecycle()
    invited?.let { invitation ->
        Question(stringResource(R.string.pair_with, invitation.pcName.ifEmpty { stringResource(R.string.pair_your_pc) }), stringResource(R.string.pair_with_more),
            stringResource(R.string.pair_with_yes), { model.invite(null) }) { model.startPairing(invitation.addresses, invitation) }
    }
    val context = LocalContext.current
    var scanning by rememberSaveable { mutableStateOf(false) }
    val mayLook = { context.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED }
    val ask = rememberQuestion { silent -> if (mayLook()) scanning = true else if (silent) runCatching { context.startActivity(Permission.appPage(context)) } }
    if (scanning && mayLook()) return ScanPage(model) { scanning = false }

    val search = remember { model.network.discover() }
    val found by search.collectAsStateWithLifecycle(emptyList())
    val wifi by model.network.present.collectAsStateWithLifecycle()
    var manual by rememberSaveable { mutableStateOf(false) }

    Page(stringResource(R.string.connect_title), if (state.pcs.isEmpty()) null else model::back) {
        Joint(
            Seam.plain, false, Modifier.fillMaxWidth(), searching = found.isEmpty() && wifi, firstColour = colours.pc,
            first = {
                Column(Modifier.heightIn(min = 170.dp).padding(start = 14.dp, top = 14.dp, end = 14.dp, bottom = 10.dp), Arrangement.spacedBy(8.dp)) {
                    for (pc in found) {
                        // one that has forgotten this phone has to be paired like a new one
                        val refused = model.hub.link(pc.id)?.state?.collectAsStateWithLifecycle()?.value == LinkState.NOT_PAIRED
                        val known = state.pcs.find { it.id == pc.id }.takeUnless { refused }
                        PcRow(pc, known != null) {
                            if (known != null) model.use(known.copy(address = pc.address, name = pc.name)) else model.startPairing(pc.addresses)
                        }
                    }
                    if (found.isEmpty()) Column(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 18.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Ic(if (wifi) R.drawable.ic_monitor else R.drawable.ic_wifi, null, size = 44.dp, tint = colours.pcMark)
                        Text(stringResource(if (wifi) R.string.connect_searching else R.string.connect_no_wifi), Modifier.padding(top = 14.dp),
                            fontSize = 17.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
                        Hint(stringResource(R.string.connect_help), Modifier.padding(top = 5.dp), align = TextAlign.Center)
                    }
                }
            },
            second = { ThisPhone(model.hub.phoneName, Modifier.padding(start = 20.dp, top = 12.dp, end = 20.dp, bottom = 20.dp)) },
        )
        Spacer(Modifier.height(18.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            MainButton(stringResource(R.string.connect_scan), icon = R.drawable.ic_scan) { if (mayLook()) scanning = true else ask(listOf(Manifest.permission.CAMERA)) }
            if (!manual) QuietButton(stringResource(R.string.connect_manual), icon = R.drawable.ic_keyboard, ground = colours.key) { manual = true }
        }
        Hint(stringResource(R.string.connect_scan_more), Modifier.padding(start = 4.dp, top = 12.dp))
        if (manual) {
            Spacer(Modifier.height(18.dp))
            var address by rememberSaveable { mutableStateOf("") }
            val go = { if (address.isNotBlank()) model.startPairing(listOf(address.trim())) }
            Field(
                address, { address = it }, stringResource(R.string.connect_manual_hint), icon = R.drawable.ic_globe,
                keyboard = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go), actions = KeyboardActions(onGo = { go() }),
            )
            Spacer(Modifier.height(10.dp))
            QuietButton(stringResource(R.string.connect_manual_go), enabled = address.isNotBlank(), ground = colours.key, onClick = go)
        }
    }
}

/** The camera looks through the half of the PC, since that is what is still missing. */
@Composable
private fun ScanPage(model: AppModel, close: () -> Unit) {
    val haptics = LocalHapticFeedback.current
    var problem by remember { mutableStateOf<Int?>(null) }
    BackHandler(onBack = close)
    Page(stringResource(R.string.connect_scan), close) {
        Joint(
            Seam.plain, false, Modifier.fillMaxWidth(), firstColour = colours.pc,
            first = {
                Box(Modifier.padding(start = 10.dp, top = 10.dp, end = 10.dp, bottom = 4.dp).fillMaxWidth().aspectRatio(if (isLandscape()) 2.2f else 1f).clip(RoundedCornerShape(16.dp)).background(Color.Black)) {
                    if (problem != R.string.scan_no_camera) Scanner(Modifier.fillMaxSize(), { problem = R.string.scan_no_camera }) { text ->
                        val invitation = Invitation.parse(text)
                        if (invitation == null) problem = R.string.scan_other
                        else if (model.pairing.value == null) {
                            haptics.performHapticFeedback(HapticFeedbackType.Confirm)
                            close()
                            model.startPairing(invitation.addresses, invitation)
                        }
                    }
                }
            },
            second = {
                Row(Modifier.fillMaxWidth().padding(start = 20.dp, top = 12.dp, end = 20.dp, bottom = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                    Ic(R.drawable.ic_phone, null, size = 30.dp, tint = colours.phoneMark)
                    Text(stringResource(problem ?: R.string.scan_help), Modifier.padding(start = 16.dp), fontSize = 15.sp, lineHeight = 21.sp)
                }
            },
        )
    }
}

@Composable
private fun ThisPhone(name: String, modifier: Modifier) = Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
    Ic(R.drawable.ic_phone, null, size = 30.dp, tint = colours.phoneMark)
    Column(Modifier.padding(start = 16.dp)) {
        Text(name, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Hint(stringResource(R.string.connect_this_phone))
    }
}

@Composable
private fun PcRow(pc: FoundPc, known: Boolean, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().heightIn(min = 72.dp).press(RoundedCornerShape(16.dp), onClick = onClick).background(colours.pcTile).padding(horizontal = 16.dp, vertical = 12.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    Ic(R.drawable.ic_monitor, null, size = 30.dp, tint = colours.pcMark)
    Column(Modifier.weight(1f).padding(horizontal = 16.dp)) {
        Text(pc.name, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Hint(stringResource(if (known) R.string.connect_paired else R.string.connect_new))
    }
    Ic(R.drawable.ic_forward, null, size = 20.dp, tint = colours.pcMark)
}

/** Both halves have to say yes. Then they come together, along a line only these two have. */
@Composable
private fun PairingSteps(model: AppModel, pairing: Pairing) {
    val step by pairing.state.collectAsState()
    val haptics = LocalHapticFeedback.current
    val calm = LocalCalm.current
    BackHandler { model.endPairing() }
    LaunchedEffect(step) {
        (step as? Pairing.State.Done)?.let {
            haptics.performHapticFeedback(HapticFeedbackType.Confirm)
            if (!calm) delay(1100)
            model.use(it.pc)
        }
    }
    val now = step
    val name = (now as? Pairing.State.Done)?.pc?.name ?: (now as? Pairing.State.Compare)?.pcName ?: ""
    val seam = remember(now is Pairing.State.Done) { (now as? Pairing.State.Done)?.let { Seam.of(it.pc.key.fromHex()) } ?: Seam.plain }
    Column(Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(20.dp), Arrangement.Center, Alignment.CenterHorizontally) {
        if (now is Pairing.State.Closed || now is Pairing.State.Refused || now is Pairing.State.Expired || now is Pairing.State.NoAnswer) {
            Empty(R.drawable.ic_monitor, stringResource(when (now) {
                Pairing.State.Closed -> R.string.pair_closed
                Pairing.State.Refused -> R.string.pair_refused
                Pairing.State.Expired -> R.string.pair_expired
                else -> R.string.pair_no_answer
            }), when (now) {
                Pairing.State.Closed -> stringResource(R.string.pair_closed_more)
                Pairing.State.Expired -> stringResource(R.string.pair_expired_more)
                Pairing.State.NoAnswer -> stringResource(R.string.pair_no_answer_more)
                else -> null
            }) { QuietButton(stringResource(R.string.back), ground = colours.key, onClick = model::endPairing) }
            return@Column
        }
        val compare = now as? Pairing.State.Compare
        Joint(
            seam, now is Pairing.State.Done, Modifier.widthIn(max = 520.dp), searching = compare == null || compare.confirmed, gap = if (compare?.confirmed == true) 9.dp else 20.dp, firstColour = colours.pc,
            first = {
                Row(Modifier.fillMaxWidth().padding(start = 22.dp, top = 24.dp, end = 22.dp, bottom = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Ic(R.drawable.ic_monitor, null, size = 32.dp, tint = colours.pcMark)
                    Column(Modifier.weight(1f).padding(start = 16.dp)) {
                        Text(name.ifEmpty { stringResource(R.string.pair_your_pc) }, fontSize = 19.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Hint(stringResource(when {
                            now is Pairing.State.Done -> R.string.status_connected
                            compare == null -> R.string.pair_asking
                            compare.confirmed -> R.string.pair_wait
                            else -> R.string.pair_same
                        }))
                    }
                    if (compare == null && now !is Pairing.State.Done) CircularProgressIndicator(Modifier.size(24.dp), colours.pcMark, 2.5.dp)
                }
            },
            second = {
                Column(Modifier.fillMaxWidth().padding(start = 20.dp, top = 12.dp, end = 20.dp, bottom = 22.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    if (compare != null) Row(Modifier.semantics(true) { contentDescription = compare.code }, Arrangement.spacedBy(6.dp)) {
                        for ((i, digit) in compare.code.withIndex()) Box(Modifier.padding(start = if (i == 3) 8.dp else 0.dp).size(42.dp, 58.dp).background(colours.phoneTile, RoundedCornerShape(12.dp)), Alignment.Center) {
                            Text(digit.toString(), fontSize = 30.sp, fontWeight = FontWeight.SemiBold, style = tabular)
                        }
                    } else ThisPhone(model.hub.phoneName, Modifier)
                }
            },
        )
        if (compare != null) {
            Text(stringResource(R.string.pair_compare), Modifier.padding(top = 26.dp, bottom = 18.dp).semantics { heading() }, fontSize = 20.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center, lineHeight = 26.sp)
            if (!compare.confirmed) MainButton(stringResource(R.string.pair_yes), icon = R.drawable.ic_check, onClick = pairing::confirm)
            else Hint(stringResource(R.string.pair_wait), Modifier.heightIn(min = 48.dp), align = TextAlign.Center)
        }
        if (now !is Pairing.State.Done) WordButton(stringResource(R.string.cancel), Modifier.padding(top = 6.dp), onClick = model::endPairing)
    }
}
