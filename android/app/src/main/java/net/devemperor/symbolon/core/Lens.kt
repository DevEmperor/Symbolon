package net.devemperor.symbolon.core

import kotlin.math.max
import kotlin.math.min

/** Which part of a large picture a small view shows. Everything about the view in dp, places in the picture from 0 to 1. */
class Lens {
    var width = 0.0
        private set
    var height = 0.0
        private set
    var pictureWidth = 0.0
        private set
    var pictureHeight = 0.0
        private set

    /** How many times larger than it would be as a whole. */
    var zoom = 1.0
        private set

    /** Where the picture begins, seen from the corner of the view. */
    var left = 0.0
        private set
    var top = 0.0
        private set

    private val whole get() = min(width / pictureWidth, height / pictureHeight)

    /** One pixel of the picture on the view. Above the keyboard there is only a strip, in which the whole picture would be tiny. */
    val scale get() = max(whole, min(width / pictureWidth * LEAST_WIDTH, height / pictureHeight * 3)) * zoom
    val wide get() = pictureWidth * scale
    val high get() = pictureHeight * scale

    val ready get() = width > 0 && height > 0 && pictureWidth > 0 && pictureHeight > 0

    /** The view is as large as this from now on, and what was in the middle stays there. */
    fun view(width: Double, height: Double) = keepMiddle {
        this.width = width
        this.height = height
    }

    /** Another picture: seen as a whole at first. The same one in another resolution changes nothing. */
    fun picture(width: Double, height: Double) {
        if (width == pictureWidth && height == pictureHeight) return
        pictureWidth = width
        pictureHeight = height
        zoom = 1.0
        if (ready) centre(0.5, 0.5)
    }

    private inline fun keepMiddle(change: () -> Unit) {
        val x = if (ready) (width / 2 - left) / wide else 0.5
        val y = if (ready) (height / 2 - top) / high else 0.5
        change()
        if (ready) centre(x, y)
    }

    private fun centre(x: Double, y: Double) {
        left = width / 2 - x * wide
        top = height / 2 - y * high
        hold()
    }

    /** What is smaller than the view lies in the middle, everything else leaves no gap at the edges. */
    private fun hold() {
        left = if (wide <= width) (width - wide) / 2 else left.coerceIn(width - wide, 0.0)
        top = if (high <= height) (height - high) / 2 else top.coerceIn(height - high, 0.0)
    }

    /** What is at this place of the view stays there. */
    fun zoom(factor: Double, x: Double, y: Double) {
        if (!ready) return
        val atX = (x - left) / wide
        val atY = (y - top) / high
        zoom = (zoom * factor).coerceIn(1.0, MOST)
        left = x - atX * wide
        top = y - atY * high
        hold()
    }

    fun pan(dx: Double, dy: Double) {
        if (!ready) return
        left += dx
        top += dy
        hold()
    }

    /** Keeps this place of the picture away from the edges of the view. */
    fun follow(x: Double, y: Double) {
        if (!ready) return
        val marginX = min(width, wide) * 0.18
        val marginY = min(height, high) * 0.18
        val atX = left + x * wide
        val atY = top + y * high
        left += atX.coerceIn(marginX, width - marginX) - atX
        top += atY.coerceIn(marginY, height - marginY) - atY
        hold()
    }

    fun pictureX(x: Double) = ((x - left) / wide).coerceIn(0.0, 1.0)
    fun pictureY(y: Double) = ((y - top) / high).coerceIn(0.0, 1.0)

    private companion object {
        const val MOST = 8.0
        const val LEAST_WIDTH = 0.6
    }
}
