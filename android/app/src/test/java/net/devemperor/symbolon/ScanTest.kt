package net.devemperor.symbolon

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import net.devemperor.symbolon.core.Scan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ScanTest {
    private val width = 160
    private val height = 120

    /** A table with some grain, and a sheet with lines of writing on it. */
    private fun photo(corners: FloatArray, table: Int = 90, paper: Int = 215): IntArray {
        fun inside(x: Float, y: Float, margin: Float = 0f) = (0..3).all { i ->
            val n = (i + 1) % 4
            val dx = corners[2 * n] - corners[2 * i]
            val dy = corners[2 * n + 1] - corners[2 * i + 1]
            (dx * (y - corners[2 * i + 1]) - dy * (x - corners[2 * i])) / hypot(dx, dy) >= margin
        }
        return IntArray(width * height) { i ->
            val x = i % width
            val y = i / width
            val grain = (sin(x * 1.7) * 9 + sin(y * 2.3 + x) * 6).toInt()
            if (!inside(x + 0.5f, y + 0.5f)) table + grain
            else if (y % 8 < 3 && x % 11 > 2 && inside(x + 0.5f, y + 0.5f, 5f)) 60 else paper - x / 4 + grain / 3
        }
    }

    @Test
    fun findsTheSheetHoweverItLies() {
        for (corners in listOf(
            floatArrayOf(40f, 14f, 112f, 14f, 112f, 108f, 40f, 108f),
            floatArrayOf(52f, 10f, 120f, 24f, 104f, 112f, 34f, 96f),
            floatArrayOf(30f, 22f, 128f, 12f, 140f, 100f, 18f, 110f),
            floatArrayOf(58f, 8f, 100f, 9f, 124f, 112f, 30f, 110f),
        )) {
            val found = Scan.findPage(photo(corners), width, height)
            assertNotNull(corners.toList().toString(), found)
            for (i in 0..7) assertTrue("corner $i of ${corners.toList()} was found at ${found!![i] * if (i % 2 == 0) width else height}",
                abs(found[i] * (if (i % 2 == 0) width else height) - corners[i]) < 5)
        }
    }

    @Test
    fun saysWhenThereIsNoSheet() {
        assertNull("nothing but a table", Scan.findPage(IntArray(width * height) { 90 + it % 3 }, width, height))
        assertNull("the paper is everywhere", Scan.findPage(IntArray(width * height) { if (it % 13 < 2) 60 else 210 }, width, height))
        assertNull("a small lamp", Scan.findPage(IntArray(width * height) { if (it % width in 70..80 && it / width in 50..60) 250 else 70 }, width, height))
        assertNull("something round", Scan.findPage(IntArray(width * height) { i -> val x = i % width - 80; val y = i / width - 60; if (x * x + y * y < 50 * 50 && (x + y) < 20) 220 else 60 }, width, height))
    }

    @Test
    fun makesAFourOutOfIt() {
        assertEquals("nearly A4 becomes A4", 1000 to 1414, Scan.sheet(floatArrayOf(0f, 0f, 1000f, 0f, 1000f, 1380f, 0f, 1380f), 3000, 1100, 1500))
        assertEquals("and lying as well", 1414 to 1000, Scan.sheet(floatArrayOf(0f, 0f, 1440f, 0f, 1440f, 1000f, 0f, 1000f), 3000, 1500, 1100))
        assertEquals("a receipt stays a receipt", 300 to 1200, Scan.sheet(floatArrayOf(0f, 0f, 300f, 0f, 300f, 1200f, 0f, 1200f), 3000, 1000, 1500))
        assertEquals("not larger than wanted", 1000 to 1414, Scan.sheet(floatArrayOf(0f, 0f, 2000f, 0f, 2000f, 2828f, 0f, 2828f), 1414, 3000, 4000))
        assertTrue(Scan.convex(floatArrayOf(0f, 0f, 1f, 0f, 1f, 1f, 0f, 1f)))
        assertFalse("crossed", Scan.convex(floatArrayOf(0f, 0f, 1f, 1f, 1f, 0f, 0f, 1f)))
        assertFalse("one corner lies between the others", Scan.convex(floatArrayOf(0f, 0f, 1f, 0f, 0.2f, 0.2f, 0f, 1f)))
    }

    /** A4 paper as a phone sees it that is held at an angle. */
    @Test
    fun seesPastTheAngle() {
        for (lens in listOf(0.53, 0.57, 0.62)) for (tilt in listOf(0.0, 0.2, 0.45, 0.65)) for (turn in listOf(0.0, 0.15, 0.4)) for (side in listOf(0.0, 0.2)) {
            val focus = lens * 5000
            val corners = FloatArray(8)
            for ((i, corner) in listOf(-105.0 to -148.5, 105.0 to -148.5, 105.0 to 148.5, -105.0 to 148.5).withIndex()) {
                // turned on the table, then the phone leans back and to the side
                val x0 = corner.first * cos(turn) - corner.second * sin(turn)
                val y0 = corner.first * sin(turn) + corner.second * cos(turn)
                val y1 = y0 * cos(tilt)
                val z1 = y0 * sin(tilt)
                val x2 = x0 * cos(side) + z1 * sin(side)
                val z2 = -x0 * sin(side) + z1 * cos(side) + 420
                corners[2 * i] = (1500 + focus * x2 / z2).toFloat()
                corners[2 * i + 1] = (2000 + focus * y1 / z2).toFloat()
            }
            val shape = Scan.shape(corners, 3000, 4000)!!
            assertEquals("lens $lens, tilt $tilt, turned $turn, side $side", 210f / 297, shape, 0.05f)
            val (width, height) = Scan.sheet(corners, 2000, 3000, 4000)
            assertEquals("$width x $height", 1.4142f, height.toFloat() / width, 0.005f)
        }
    }

    @Test
    fun takesTheShadowAway() {
        val w = 400
        val h = 300
        // paper that gets darker and yellower to the right, with black lines
        fun paper(x: Int) = (230 - x / 4).let { it shl 16 or (it shl 8) or (it * 7 / 8) }
        fun page() = IntArray(w * h) { i -> if (i / w % 20 < 3 && i % w % 30 > 6) 0x303030 else paper(i % w) }
        val clear = page().also { Scan.clear(it, w, h, false) }
        for (x in listOf(10, 200, 390)) {
            assertTrue("white at $x", Scan.light(clear[10 * w + x]) > 246)
            assertTrue("no colour left at $x", abs((clear[10 * w + x] shr 16 and 0xff) - (clear[10 * w + x] and 0xff)) < 8)
        }
        assertTrue("the writing is dark", Scan.light(clear[1 * w + 195]) < 50)
        val black = page().also { Scan.clear(it, w, h, true) }
        assertTrue("only black and white", black.count { Scan.light(it) in 21..234 } < black.size / 100)
        assertTrue("nothing is see-through", black.all { it ushr 24 == 0xff })
    }

    @Test
    fun aRedStampStaysRed() {
        val w = 300
        val page = IntArray(w * w) { i -> if (i % w in 100..140 && i / w in 100..140) 0xc03028 else 0xd8d4c8 }
        Scan.clear(page, w, w, false)
        val stamp = page[120 * w + 120]
        assertTrue((stamp shr 16 and 0xff) > (stamp and 0xff) + 100)
    }

    @Test
    fun thePdfPointsToItsParts() {
        val pdf = String(Scan.pdf(listOf(Scan.Sheet(ByteArray(50) { it.toByte() }, 1000, 1414), Scan.Sheet(ByteArray(70), 1414, 1000))), Charsets.ISO_8859_1)
        assertTrue(pdf.startsWith("%PDF-1.4") && pdf.endsWith("%%EOF\n"))
        val table = pdf.substringAfterLast("startxref\n").substringBefore('\n').toInt()
        assertEquals("xref", pdf.substring(table, table + 4))
        val places = Regex("(\\d{10}) 00000 n ").findAll(pdf.substring(table)).map { it.groupValues[1].toInt() }.toList()
        assertEquals(8, places.size)
        places.forEachIndexed { i, place -> assertTrue("part ${i + 1}", pdf.startsWith("${i + 1} 0 obj", place)) }
        assertTrue("upright", "/MediaBox [0 0 595 841]" in pdf)
        assertTrue("lying", "/MediaBox [0 0 841 595]" in pdf)
        assertTrue(pdf.contains("/Count 2"))
    }
}
