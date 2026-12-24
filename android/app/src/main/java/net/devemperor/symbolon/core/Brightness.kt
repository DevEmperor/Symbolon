package net.devemperor.symbolon.core

import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Between the brightness Android stores (1 to 255, in light) and the position of a slider (0 to 100, as the eye sees it).
 * The curve is the one for television pictures in ITU-R BT.2100 (hybrid log-gamma), which Android's own slider follows too.
 */
object Brightness {
    private const val MOST = 255
    private const val A = 0.17883277
    private const val B = 0.28466892
    private const val C = 0.55991073

    fun percent(value: Int): Int {
        val light = (value - 1).coerceIn(0, MOST - 1) * 12.0 / (MOST - 1)
        return ((if (light <= 1) sqrt(light) / 2 else A * ln(light - B) + C) * 100).roundToInt().coerceIn(0, 100)
    }

    fun value(percent: Int): Int {
        val position = percent.coerceIn(0, 100) / 100.0
        val light = if (position <= 0.5) 4 * position * position else exp((position - C) / A) + B
        return (1 + light / 12 * (MOST - 1)).roundToInt().coerceIn(1, MOST)
    }
}

/** What is new or different, or everything if nothing was known before. */
fun changes(before: Map<String, Any>?, now: Map<String, Any>): Map<String, Any> = if (before == null) now else now.filter { (name, value) -> before[name] != value }
