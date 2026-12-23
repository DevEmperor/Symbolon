package net.devemperor.symbolon.ui

import android.os.SystemClock
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import net.devemperor.symbolon.AppModel
import net.devemperor.symbolon.Identity
import net.devemperor.symbolon.LockAgain
import net.devemperor.symbolon.R
import net.devemperor.symbolon.UiState

/** Instead of every page, until the phone has recognised its owner. */
@Composable
fun LockScreen(model: AppModel) {
    val context = LocalContext.current
    var possible by remember { mutableStateOf(Identity.possible(context)) }
    val asking = remember { Asking() }
    fun ask() {
        if (asking.now) return
        asking.now = true
        model.hub.lock.ask(context, refused = asking::over) { asking.over() }
    }
    LifecycleResumeEffect(Unit) {
        possible = Identity.possible(context)
        // asks by itself, but not right again when somebody has just said no
        if (possible && SystemClock.elapsedRealtime() - asking.ended > 1000) ask()
        onPauseOrDispose {}
    }
    Column(
        Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(28.dp),
        Arrangement.Center, Alignment.CenterHorizontally,
    ) {
        Icon(Icons.Outlined.Lock, null, Modifier.size(44.dp), tint = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.height(20.dp))
        Text(stringResource(R.string.lock_locked), Modifier.semantics { heading() }, fontSize = 21.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
        if (!possible) {
            Spacer(Modifier.height(10.dp))
            Text(stringResource(R.string.lock_impossible), color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 15.sp, lineHeight = 21.sp, textAlign = TextAlign.Center)
        }
        Spacer(Modifier.height(26.dp))
        Button(onClick = { if (possible) ask() else runCatching { context.startActivity(Identity.setUp()) } }, Modifier.heightIn(min = 52.dp)) {
            Text(stringResource(if (possible) R.string.lock_unlock else R.string.lock_set_up), fontSize = 16.sp)
        }
    }
}

private class Asking {
    var now = false
    var ended = -10_000L

    fun over() {
        now = false
        ended = SystemClock.elapsedRealtime()
    }
}

@Composable
fun LockSettings(model: AppModel, state: UiState) = Page(stringResource(R.string.set_lock), model::back) {
    val s = state.settings
    val context = LocalContext.current
    var possible by remember { mutableStateOf(Identity.possible(context)) }
    LifecycleResumeEffect(Unit) {
        possible = Identity.possible(context)
        onPauseOrDispose {}
    }
    // everything about the lock needs the fingerprint again, whoever holds the open app
    fun change(change: (net.devemperor.symbolon.Settings) -> net.devemperor.symbolon.Settings) =
        Identity.confirm(context, context.getString(R.string.lock_change)) { model.changeLock(change) }
    if (!possible && !s.lock) {
        Entry(stringResource(R.string.lock_choice), stringResource(R.string.identity_none)) {
            Button(onClick = { runCatching { context.startActivity(Identity.setUp()) } }) { Text(stringResource(R.string.lock_set_up)) }
        }
        return@Page
    }
    Choice(R.string.lock_choice, R.string.lock_choice_more, s.lock) { on -> change { it.copy(lock = on) } }
    if (!s.lock) return@Page
    Section(R.string.lock_again)
    for ((again, name) in listOf(LockAgain.AT_ONCE to R.string.lock_at_once, LockAgain.ONE_MINUTE to R.string.lock_one_minute, LockAgain.FIVE_MINUTES to R.string.lock_five_minutes)) {
        Option(stringResource(name), s.lockAgain == again) { if (s.lockAgain != again) change { it.copy(lockAgain = again) } }
    }
    Spacer(Modifier.height(14.dp))
    Hint(stringResource(R.string.lock_note))
}
