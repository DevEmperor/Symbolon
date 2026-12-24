package net.devemperor.symbolon

import java.io.File
import net.devemperor.symbolon.core.Seam
import org.junit.Assert.assertEquals
import org.junit.Test

/** PC and phone must draw the same line for the same pair. */
class SeamTest {
    @Test
    fun sameAsOnThePc() {
        val cases = generateSequence(File("").absoluteFile) { it.parentFile }.map { File(it, "design/seam-cases.json") }.first { it.exists() }.readText()
        val found = Regex("\"key\": \"([0-9a-f]{64})\",\\s*\"points\": \\[(.*?)]\\s*]", RegexOption.DOT_MATCHES_ALL).findAll(cases).toList()
        assertEquals(6, found.size)
        for (case in found) {
            val key = case.groupValues[1].chunked(2).map { it.toInt(16).toByte() }.toByteArray()
            val wanted = Regex("-?\\d+(\\.\\d+)?").findAll(case.groupValues[2]).map { it.value.toFloat() }.toList()
            val points = Seam.of(key).points
            assertEquals(18, wanted.size)
            for (i in 0 until 18) assertEquals("$i of ${case.groupValues[1]}", wanted[i], points[i], 1e-5f)
        }
    }

    @Test
    fun neverTheSameTwice() {
        for (seed in 0..255) {
            val points = Seam.of(ByteArray(32) { seed.toByte() }).points
            for (i in 1..6) {
                assert(kotlin.math.abs(points[2 * i + 1] - points[2 * i + 3]) > 0.5f)
                assert(points[2 * i + 2] > points[2 * i])
            }
        }
    }
}
