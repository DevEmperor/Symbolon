package net.devemperor.symbolon.core

import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlin.math.abs
import kotlin.math.hypot

/**
 * The line along which the token of a pair has been broken. PC and phone calculate the same one from the key they share,
 * so every pair has its own. It says nothing about the key. The PC has the same rule in `seam.cpp`, and both are tested
 * with `design/seam-cases.json`.
 */
class Seam(
    /** Nine times: how far along the line (0 … 1), and how far to its side (−1 … 1). */
    val points: FloatArray,
) {
    companion object {
        /** Used until there is a pair whose line could be shown. */
        val plain = Seam(floatArrayOf(0f, 0f, 0.13f, -0.43f, 0.24f, 0.71f, 0.38f, -0.14f, 0.5f, 1f, 0.63f, -0.71f, 0.75f, 0.43f, 0.88f, -0.43f, 1f, 0f))

        fun of(key: ByteArray): Seam {
            val mac = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(key, "HmacSHA256")) }
            val seed = mac.doFinal("symbolon seam".toByteArray()).map { it.toInt() and 0xff }
            val points = FloatArray(18)
            var before = -9
            for (i in 0..8) {
                points[2 * i] = i / 8f
                if (i == 0 || i == 8) continue
                // eight steps to choose from, and never nearly the same one twice in a row
                var step = seed[i] and 7
                while (abs(step - before) < 2) step = (step + 3) and 7
                before = step
                points[2 * i] = ((i + (seed[8 + i] / 255.0 - 0.5) * 0.4) / 8).toFloat()
                points[2 * i + 1] = (step * 2 / 7.0 - 1).toFloat()
            }
            return Seam(points)
        }
    }

    interface Pen {
        fun line(x: Float, y: Float)
        /** Around the corner at ([cornerX], [cornerY]) to ([x], [y]). */
        fun bend(cornerX: Float, cornerY: Float, x: Float, y: Float)
    }

    /** Draws the line from (0, [level]) to ([length], [level]), or [back]. Its corners are a little [worn]. */
    fun trace(pen: Pen, length: Float, level: Float, swing: Float, worn: Float, back: Boolean) {
        fun x(i: Int) = points[2 * i] * length
        fun y(i: Int) = level + points[2 * i + 1] * swing
        for (n in 0..8) {
            val i = if (back) 8 - n else n
            if (n == 0 || n == 8) {
                pen.line(x(i), y(i))
                continue
            }
            val before = if (back) i + 1 else i - 1
            val after = if (back) i - 1 else i + 1
            fun part(to: Int): Float {
                val far = hypot(x(to) - x(i), y(to) - y(i))
                return if (far > 0) minOf(worn / far, 0.45f) else 0f
            }
            val a = part(before)
            val b = part(after)
            pen.line(x(i) + (x(before) - x(i)) * a, y(i) + (y(before) - y(i)) * a)
            pen.bend(x(i), y(i), x(i) + (x(after) - x(i)) * b, y(i) + (y(after) - y(i)) * b)
        }
    }
}
