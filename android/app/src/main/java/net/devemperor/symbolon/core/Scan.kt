package net.devemperor.symbolon.core

import java.io.ByteArrayOutputStream
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

/** What makes a sheet of paper out of a photo. Pictures are rows of pixels, colours are 0xRRGGBB. */
object Scan {
    /**
     * The corners of the brightest large thing in the picture: top left, top right, bottom right, bottom left, each as x and y
     * from 0 to 1. Nothing if there is no sheet that stands out. [light] is the brightness (0 … 255) of a small picture.
     */
    fun findPage(light: IntArray, width: Int, height: Int): FloatArray? {
        val smooth = blurred(light, width, height)
        val limit = threshold(smooth)
        // the largest patch that is brighter than the rest
        val patch = IntArray(light.size)
        var best = 0
        var most = 0
        var number = 0
        val open = IntArray(light.size)
        for (start in light.indices) {
            if (patch[start] != 0 || smooth[start] <= limit) continue
            number++
            var end = 0
            var at = 0
            open[end++] = start
            patch[start] = number
            while (at < end) {
                val p = open[at++]
                val x = p % width
                if (x > 0) (p - 1).let { if (patch[it] == 0 && smooth[it] > limit) { patch[it] = number; open[end++] = it } }
                if (x < width - 1) (p + 1).let { if (patch[it] == 0 && smooth[it] > limit) { patch[it] = number; open[end++] = it } }
                if (p >= width) (p - width).let { if (patch[it] == 0 && smooth[it] > limit) { patch[it] = number; open[end++] = it } }
                if (p < light.size - width) (p + width).let { if (patch[it] == 0 && smooth[it] > limit) { patch[it] = number; open[end++] = it } }
            }
            if (end > most) {
                most = end
                best = number
            }
        }
        if (best == 0) return null

        var filled = 0  // with the writing on it
        val corners = IntArray(8)
        var topLeft = Int.MAX_VALUE
        var bottomRight = Int.MIN_VALUE
        var topRight = Int.MIN_VALUE
        var bottomLeft = Int.MAX_VALUE
        for (y in 0 until height) {
            var first = -1
            var last = -1
            for (x in 0 until width) if (patch[y * width + x] == best) {
                if (first < 0) first = x
                last = x
            }
            if (first < 0) continue
            filled += last - first + 1
            for (x in intArrayOf(first, last)) {
                if (x + y < topLeft) { topLeft = x + y; corners[0] = x; corners[1] = y }
                if (x - y > topRight) { topRight = x - y; corners[2] = x; corners[3] = y }
                if (x + y > bottomRight) { bottomRight = x + y; corners[4] = x; corners[5] = y }
                if (x - y < bottomLeft) { bottomLeft = x - y; corners[6] = x; corners[7] = y }
            }
        }
        val all = width * height
        val area = area(FloatArray(8) { corners[it].toFloat() })
        // too small, the whole picture, or nothing with four corners
        if (area < all * 0.1f || filled > all * 0.97f || area < filled * 0.82f || area > filled * 1.2f) return null
        return FloatArray(8) { (corners[it] + 0.5f) / if (it % 2 == 0) width else height }
    }

    fun area(c: FloatArray): Float {
        var sum = 0f
        for (i in 0..3) {
            val n = (i + 1) % 4
            sum += c[2 * i] * c[2 * n + 1] - c[2 * n] * c[2 * i + 1]
        }
        return abs(sum) / 2
    }

    /** Whether the corners still go around once, so that a sheet can be made out of them. */
    fun convex(c: FloatArray): Boolean {
        var sign = 0f
        for (i in 0..3) {
            val a = 2 * i
            val b = 2 * ((i + 1) % 4)
            val d = 2 * ((i + 2) % 4)
            val cross = (c[b] - c[a]) * (c[d + 1] - c[b + 1]) - (c[b + 1] - c[a + 1]) * (c[d] - c[b])
            if (abs(cross) < 1e-5f) return false
            if (sign == 0f) sign = cross else if (sign * cross < 0) return false
        }
        return true
    }

    /**
     * How much wider than high the sheet really is. A sheet that was not photographed from straight above looks
     * shorter than it is; how much, its four corners tell, because the lens of a phone is known well enough.
     */
    fun shape(corners: FloatArray, photoWidth: Int, photoHeight: Int): Float? {
        // seen from the middle of the photo
        fun point(i: Int) = doubleArrayOf(corners[2 * i] - photoWidth / 2.0, corners[2 * i + 1] - photoHeight / 2.0, 1.0)
        fun cross(a: DoubleArray, b: DoubleArray) = doubleArrayOf(a[1] * b[2] - a[2] * b[1], a[2] * b[0] - a[0] * b[2], a[0] * b[1] - a[1] * b[0])
        fun times(a: DoubleArray, b: DoubleArray) = a[0] * b[0] + a[1] * b[1] + a[2] * b[2]
        val (first, right, last, below) = List(4, ::point)
        val diagonal = cross(first, last)
        val across = times(diagonal, below) / times(cross(right, last), below)
        val down = times(diagonal, right) / times(cross(below, last), right)
        val x = DoubleArray(3) { across * right[it] - first[it] }
        val y = DoubleArray(3) { down * below[it] - first[it] }
        // as the main cameras of phones see: about 25 mm on small film
        val size = hypot(photoWidth.toDouble(), photoHeight.toDouble())
        val seen = -(x[0] * y[0] + x[1] * y[1]) / (x[2] * y[2])
        val lens = (if (seen > 0) kotlin.math.sqrt(seen) else 0.0).takeIf { it / size in 0.45..0.8 } ?: (0.57 * size)
        fun long(v: DoubleArray) = kotlin.math.sqrt((v[0] * v[0] + v[1] * v[1]) / (lens * lens) + v[2] * v[2])
        return (long(x) / long(y)).toFloat().takeIf { it.isFinite() && it in 0.05f..20f }
    }

    /** How large the sheet becomes. [corners] in pixels of the photo. What is nearly DIN A4 becomes exactly that. */
    fun sheet(corners: FloatArray, most: Int, photoWidth: Int, photoHeight: Int): Pair<Int, Int> {
        fun far(a: Int, b: Int) = hypot(corners[2 * a] - corners[2 * b], corners[2 * a + 1] - corners[2 * b + 1])
        var width = maxOf(far(0, 1), far(3, 2)).coerceAtLeast(1f)
        var height = maxOf(far(0, 3), far(1, 2)).coerceAtLeast(1f)
        val shape = shape(corners, photoWidth, photoHeight)
        // corners that were set by hand to something else than a sheet can say anything
        if (shape != null && shape / (width / height) in 0.6f..1.7f) { if (shape > width / height) width = height * shape else height = width / shape }
        val a4 = 1.4142f
        if (height > width) { if (height / width in a4 * 0.9f..a4 * 1.1f) height = width * a4 }
        else if (width / height in a4 * 0.9f..a4 * 1.1f) width = height * a4
        val scale = minOf(1f, most / maxOf(width, height))
        return (width * scale).roundToInt().coerceAtLeast(16) to (height * scale).roundToInt().coerceAtLeast(16)
    }

    /**
     * Takes the shadows off the paper, so that it is white everywhere. [black] leaves nothing but the writing.
     * Changes the [pixels] themselves.
     */
    fun clear(pixels: IntArray, width: Int, height: Int, black: Boolean) {
        // the paper is what is brightest around each place
        val step = maxOf(8, maxOf(width, height) / 48)
        val columns = (width + step - 1) / step
        val rows = (height + step - 1) / step
        val paper = Array(3) { FloatArray(columns * rows) }
        val counts = IntArray(64)
        for (row in 0 until rows) for (column in 0 until columns) {
            counts.fill(0)
            var seen = 0
            val xs = column * step until minOf(width, (column + 1) * step)
            val ys = row * step until minOf(height, (row + 1) * step)
            for (y in ys step 2) for (x in xs step 2) {
                counts[light(pixels[y * width + x]) shr 2]++
                seen++
            }
            var limit = 63
            var above = counts[63]
            while (limit > 0 && above < seen * 0.3f) above += counts[--limit]
            val sum = FloatArray(3)
            var n = 0
            for (y in ys step 2) for (x in xs step 2) {
                val p = pixels[y * width + x]
                if (light(p) shr 2 < limit) continue
                for (k in 0..2) sum[k] += (p shr (16 - 8 * k) and 0xff).toFloat()
                n++
            }
            for (k in 0..2) paper[k][row * columns + column] = sum[k] / maxOf(n, 1)
        }
        for (k in 0..2) {
            // a picture or a black bar is no paper: there it is as bright as next to it
            val brightest = paper[k].maxOrNull() ?: 255f
            for (i in paper[k].indices) paper[k][i] = maxOf(paper[k][i], brightest * 0.42f)
            paper[k] = widened(paper[k], columns, rows)
        }
        for (y in 0 until height) {
            val fy = ((y + 0.5f) / step - 0.5f).coerceIn(0f, rows - 1f)
            val y0 = fy.toInt()
            val y1 = minOf(y0 + 1, rows - 1)
            val ty = fy - y0
            for (x in 0 until width) {
                val fx = ((x + 0.5f) / step - 0.5f).coerceIn(0f, columns - 1f)
                val x0 = fx.toInt()
                val x1 = minOf(x0 + 1, columns - 1)
                val tx = fx - x0
                val i = y * width + x
                val p = pixels[i]
                var out = 0
                var sum = 0f
                for (k in 0..2) {
                    val map = paper[k]
                    val top = map[y0 * columns + x0] * (1 - tx) + map[y0 * columns + x1] * tx
                    val bottom = map[y1 * columns + x0] * (1 - tx) + map[y1 * columns + x1] * tx
                    val value = (p shr (16 - 8 * k) and 0xff) / maxOf(top * (1 - ty) + bottom * ty, 1f)
                    sum += value * WEIGHTS[k]
                    // dark a little darker, and what is nearly white, white
                    val clear = ((value - 0.14f) / 0.78f).coerceIn(0f, 1f)
                    out = out shl 8 or (clear * 255 + 0.5f).toInt()
                }
                if (black) {
                    val t = ((sum - 0.52f) / 0.26f).coerceIn(0f, 1f)
                    val grey = (t * t * (3 - 2 * t) * 255 + 0.5f).toInt()
                    out = grey shl 16 or (grey shl 8) or grey
                }
                pixels[i] = out or (0xff shl 24)
            }
        }
    }

    private val WEIGHTS = floatArrayOf(0.299f, 0.587f, 0.114f)
    fun light(p: Int) = ((p shr 16 and 0xff) * 77 + (p shr 8 and 0xff) * 150 + (p and 0xff) * 29) shr 8

    /** Each place gets the largest value around it, and then the mean of those. */
    private fun widened(map: FloatArray, columns: Int, rows: Int): FloatArray {
        fun around(from: FloatArray, join: (Float, Float) -> Float, divide: Boolean) = FloatArray(from.size) { i ->
            var value = 0f
            var n = 0
            for (y in maxOf(0, i / columns - 1)..minOf(rows - 1, i / columns + 1)) for (x in maxOf(0, i % columns - 1)..minOf(columns - 1, i % columns + 1)) {
                value = join(value, from[y * columns + x])
                n++
            }
            if (divide) value / n else value
        }
        return around(around(map, ::maxOf, false), Float::plus, true)
    }

    private fun blurred(light: IntArray, width: Int, height: Int): IntArray = IntArray(light.size) { i ->
        var sum = 0
        var n = 0
        for (y in maxOf(0, i / width - 1)..minOf(height - 1, i / width + 1)) for (x in maxOf(0, i % width - 1)..minOf(width - 1, i % width + 1)) {
            sum += light[y * width + x]
            n++
        }
        sum / n
    }

    /** The brightness that separates the two groups best (Otsu). */
    private fun threshold(light: IntArray): Int {
        val counts = IntArray(256)
        for (value in light) counts[value.coerceIn(0, 255)]++
        val total = counts.indices.sumOf { it.toDouble() * counts[it] }
        var below = 0
        var sum = 0.0
        var best = 0
        var most = -1.0
        for (t in 0..254) {
            below += counts[t]
            sum += t.toDouble() * counts[t]
            if (below == 0 || below == light.size) continue
            val difference = sum / below - (total - sum) / (light.size - below)
            val between = below.toDouble() * (light.size - below) * difference * difference
            if (between > most) {
                most = between
                best = t
            }
        }
        return best
    }

    // --- PDF ------------------------------------------------------------------------------------------------

    class Sheet(val jpeg: ByteArray, val width: Int, val height: Int)

    /** A document with one picture on each page, as wide as DIN A4 upright, or as high lying. The pictures stay the JPEGs they are. */
    fun pdf(sheets: List<Sheet>): ByteArray {
        val out = ByteArrayOutputStream()
        val places = ArrayList<Int>()
        fun text(s: String) = out.write(s.toByteArray(Charsets.ISO_8859_1))
        fun thing(content: () -> Unit) {
            places += out.size()
            text("${places.size} 0 obj\n")
            content()
            text("\nendobj\n")
        }
        text("%PDF-1.4\n%\u00e2\u00e3\u00cf\u00d3\n")
        thing { text("<< /Type /Catalog /Pages 2 0 R >>") }
        thing { text("<< /Type /Pages /Count ${sheets.size} /Kids [${sheets.indices.joinToString(" ") { "${3 + 3 * it} 0 R" }}] >>") }
        sheets.forEachIndexed { i, sheet ->
            val lying = sheet.width > sheet.height
            val scale = if (lying) 595f / sheet.height else 595f / sheet.width
            val w = (sheet.width * scale).toInt()
            val h = (sheet.height * scale).toInt()
            thing { text("<< /Type /Page /Parent 2 0 R /MediaBox [0 0 $w $h] /Resources << /XObject << /P ${5 + 3 * i} 0 R >> >> /Contents ${4 + 3 * i} 0 R >>") }
            val draw = "q $w 0 0 $h 0 0 cm /P Do Q"
            thing { text("<< /Length ${draw.length} >>\nstream\n$draw\nendstream") }
            thing {
                text("<< /Type /XObject /Subtype /Image /Width ${sheet.width} /Height ${sheet.height} /ColorSpace /DeviceRGB /BitsPerComponent 8 /Filter /DCTDecode /Length ${sheet.jpeg.size} >>\nstream\n")
                out.write(sheet.jpeg)
                text("\nendstream")
            }
        }
        val table = out.size()
        text("xref\n0 ${places.size + 1}\n0000000000 65535 f \n")
        for (place in places) text(place.toString().padStart(10, '0') + " 00000 n \n")
        text("trailer\n<< /Size ${places.size + 1} /Root 1 0 R >>\nstartxref\n$table\n%%EOF\n")
        return out.toByteArray()
    }
}
