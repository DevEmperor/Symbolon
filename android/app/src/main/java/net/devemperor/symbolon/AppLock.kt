package net.devemperor.symbolon

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import net.devemperor.symbolon.core.LockTimes

/** How long the app may be out of sight before it asks again. */
enum class LockAgain(val ms: Long) { AT_ONCE(0), ONE_MINUTE(60_000), FIVE_MINUTES(300_000) }

/**
 * The app lock: Symbolon steers a whole PC, so it can ask for the fingerprint or the PIN before it is used. What phone
 * and PC do for each other by themselves goes on behind it. Nothing about it is written down, a fresh start is locked.
 */
class AppLock(private val hub: Hub) {
    private val times = LockTimes(SystemClock::elapsedRealtime)
    private val main = Handler(Looper.getMainLooper())
    private val on get() = hub.settings.value.lock
    private val after get() = hub.settings.value.lockAgain.ms
    private val mutableOpen = MutableStateFlow(!on)

    /** For the screens. Whoever does something for the user asks [isOpen], which also looks at the clock. */
    val open: StateFlow<Boolean> = mutableOpen
    val isOpen: Boolean get() = (!on || times.isOpen()).also { mutableOpen.value = it }

    private val look = object : Runnable {
        override fun run() {
            main.removeCallbacks(this)
            // somebody who gives a talk does not touch the phone for a long time
            if (hub.slides.pc.value != null) times.used()
            if (isOpen && on) main.postDelayed(this, 5000)
        }
    }

    init {
        val screen = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                times.darkened(after)
                hub.terminals.darkened()
                isOpen
            }
        }
        hub.app.registerReceiver(screen, IntentFilter(Intent.ACTION_SCREEN_OFF))
    }

    fun came() {
        times.came()
        look.run()
    }

    fun left() {
        times.left(after)
        look.run()
    }

    fun outing() = times.outing()
    fun used() = times.used()

    /** The phone has recognised its owner. */
    fun recognised() {
        times.open(after)
        look.run()
    }

    /** Switched on or off. */
    fun switched() = look.run()

    /** Does it at once if the app is open, otherwise after the phone has recognised its owner. */
    fun ask(context: Context, refused: () -> Unit = {}, act: () -> Unit) {
        if (isOpen) return act()
        Identity.confirm(context, context.getString(R.string.lock_open), refused) {
            recognised()
            act()
        }
    }
}
