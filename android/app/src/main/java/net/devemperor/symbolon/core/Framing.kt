package net.devemperor.symbolon.core

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Where the picture of a camera goes on the one that is sent. That one always lies, since a program on the PC does not expect a
 * camera to change its shape. What is up in the room is up in it, however the phone is held. Knows nothing about Android.
 *
 * [sensor] says by how many degrees the picture has to be turned to the right for a phone that is held upright.
 */
class Framing(private val sensor: Int, private val front: Boolean) {
    /** How the phone is held: 90 means turned to the right by a quarter, as somebody sees it who looks at its screen. */
    fun turn(held: Int) = ((sensor + if (front) -held else held) % 360 + 360) % 360

    /**
     * The four corners, each as x and y from -1 to 1 with up as positive, and its place in the picture of the camera from 0 to 1,
     * counted from the first pixel. In the order of a strip of two triangles.
     *
     * [crop] is the part of the memory with the picture in it. If [fill], nothing stays black, and the rest is cut off instead.
     */
    fun corners(width: Int, height: Int, turn: Int, toWidth: Int, toHeight: Int, fill: Boolean, crop: Crop = Crop()): FloatArray {
        val across = turn % 180 != 0
        val upWidth = (if (across) height * crop.height else width * crop.width).toDouble()
        val upHeight = (if (across) width * crop.width else height * crop.height).toDouble()
        val scale = if (fill) max(toWidth / upWidth, toHeight / upHeight) else min(toWidth / upWidth, toHeight / upHeight)
        val drawnX = upWidth * scale / toWidth
        val drawnY = upHeight * scale / toHeight
        val result = FloatArray(16)
        var i = 0
        for (sideY in intArrayOf(1, -1)) for (sideX in intArrayOf(-1, 1)) {
            // from the middle of the upright picture, down is positive
            val x = sideX * min(1.0, 1 / drawnX) / 2
            val y = sideY * min(1.0, 1 / drawnY) / 2
            val (u, v) = when (turn) {
                90 -> y to -x
                180 -> -x to -y
                270 -> -y to x
                else -> x to y
            }
            result[i++] = (sideX * min(1.0, drawnX)).toFloat()
            result[i++] = (-sideY * min(1.0, drawnY)).toFloat()
            result[i++] = (crop.left + (0.5 + u) * crop.width).toFloat()
            result[i++] = (crop.top + (0.5 + v) * crop.height).toFloat()
        }
        return result
    }

    data class Crop(val left: Float = 0f, val top: Float = 0f, val width: Float = 1f, val height: Float = 1f)

    companion object {
        /**
         * The memory of a picture can be larger than the picture. Android tells it with a matrix that, depending on the device, also
         * turns and mirrors, and that part is left out here.
         */
        fun crop(matrix: FloatArray): Crop {
            val xs = floatArrayOf(matrix[12], matrix[12] + matrix[0], matrix[12] + matrix[4], matrix[12] + matrix[0] + matrix[4])
            val ys = floatArrayOf(matrix[13], matrix[13] + matrix[1], matrix[13] + matrix[5], matrix[13] + matrix[1] + matrix[5])
            val crop = Crop(xs.min(), ys.min(), xs.max() - xs.min(), ys.max() - ys.min())
            return if (crop.width > 0.1f && crop.height > 0.1f) crop else Crop()
        }

        /**
         * How many pictures a second the camera takes, out of what it offers. In the dark it may take its time, since fewer pictures
         * are better than ones full of noise. But below half of the [wanted] ones, somebody who moves is only seen in jerks.
         */
        fun speed(offered: List<IntRange>, wanted: Int): IntRange? {
            val goal = minOf(wanted, offered.maxOfOrNull { it.last } ?: return null)
            val able = offered.filter { it.last >= goal }
            val top = able.minOf { it.last }
            val (steady, slow) = able.filter { it.last == top }.partition { it.first * 2 >= goal }
            return if (wanted > 30 || steady.isEmpty()) (steady + slow).maxBy { it.first } else steady.minBy { it.first }
        }

        /** Held between two positions, the picture does not jump back and forth. [now] is one of 0, 90, 180 and 270. */
        fun held(now: Int, degrees: Int): Int {
            val away = abs((degrees - now + 540) % 360 - 180)
            return if (away <= 55) now else (degrees + 45) / 90 % 4 * 90
        }
    }
}
