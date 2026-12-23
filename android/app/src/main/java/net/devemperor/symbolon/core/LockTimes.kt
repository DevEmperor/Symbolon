package net.devemperor.symbolon.core

/** When a locked app may be used. [now] in milliseconds comes from outside, so that a day passes quickly in a test. */
class LockTimes(private val now: () -> Long) {
    private var open = false
    private var closes = NEVER
    private var used = 0L
    private var onScreen = false
    private var outing = false

    /** The phone has recognised its owner. */
    @Synchronized
    fun open(after: Long) {
        open = true
        used = now()
        closes = if (onScreen) NEVER else now() + maxOf(after, GRACE)
    }

    @Synchronized
    fun close() {
        open = false
    }

    /** The app is on the screen. */
    @Synchronized
    fun came() {
        isOpen()
        onScreen = true
        outing = false
        used = now()
        closes = NEVER
    }

    /** It is not any more, and may be opened again without a question for [after] milliseconds. */
    @Synchronized
    fun left(after: Long) {
        onScreen = false
        closes = now() + if (outing) maxOf(after, OUTING) else after
        outing = false
    }

    /** The app itself leads somewhere else, to a list of files for example, and the user is about to come back. */
    @Synchronized
    fun outing() {
        outing = true
    }

    /** The phone lies there or is put away, whatever the user was about to do. */
    @Synchronized
    fun darkened(after: Long) {
        closes = minOf(closes, now() + after)
    }

    @Synchronized
    fun used() {
        used = now()
    }

    @Synchronized
    fun isOpen(): Boolean {
        if (open && (now() >= closes || onScreen && now() - used >= IDLE)) open = false
        return open
    }

    companion object {
        private const val NEVER = Long.MAX_VALUE
        /** For one tap on the home screen, and until the app is back after the PIN. */
        const val GRACE = 5_000L
        const val OUTING = 60_000L
        /** Nobody has touched it for so long. The touchpad keeps the screen on, so the phone would not lock itself. */
        const val IDLE = 300_000L
    }
}
