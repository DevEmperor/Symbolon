package net.devemperor.symbolon.net

/**
 * Two devices of the same Wi-Fi may agree to talk directly, past the router (TDLS). Some phones do that by themselves as
 * soon as there is some traffic, and end it a few seconds later. The Wi-Fi card of some PCs misses that end. From then on
 * everything the PC sends to the phone is lost, although both still reach the router.
 *
 * Asking for the direct way once more and then ending it properly clears that up, because both of that goes through the
 * router. A PC that is simply off looks the same from here, so the tries get rarer.
 */
class DirectWay(private val now: () -> Long = Link::now) {
    private class Silence(var tries: Int, var last: Long)

    private val silent = HashMap<String, Silence>()

    /** The PC does not answer. Says whether it is time to clear the direct way to it. */
    @Synchronized
    fun due(pc: String): Boolean {
        val time = now()
        val silence = silent[pc]
        if (silence == null) {
            silent[pc] = Silence(1, time)
            return true
        }
        if (time - silence.last < PAUSES[minOf(silence.tries, PAUSES.size) - 1] * 1_000_000L) return false
        silence.tries++
        silence.last = time
        return true
    }

    /** The PC has answered. */
    @Synchronized
    fun heard(pc: String) {
        silent -= pc
    }

    companion object {
        /** Seconds between one try and the next. */
        private val PAUSES = intArrayOf(8, 20, 60, 300)

        /** How long the direct way stays before it is ended. The PC needs a moment to set it up. */
        const val SETTLE = 1500L
    }
}
