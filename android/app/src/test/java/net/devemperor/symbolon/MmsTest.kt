package net.devemperor.symbolon

import net.devemperor.symbolon.features.MmsPart
import net.devemperor.symbolon.features.MmsWriter
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MmsTest {
    /** Reads what the writer has written, far enough to find every part again. */
    private class Reader(val data: ByteArray) {
        var at = 0
        fun byte() = data[at++].toInt() and 0xff
        fun text() = buildString { while (true) byte().let { if (it == 0) return@buildString else if (it != 0x7f) append(it.toChar()) } }
        fun number(): Int {
            var value = 0
            while (true) byte().let { value = value shl 7 or (it and 0x7f); if (it < 0x80) return value }
        }
        fun length() = byte().let { if (it == 31) number() else it }
        fun take(count: Int) = data.copyOfRange(at, at + count).also { at += count }
    }

    private class Found(val type: String, val head: ByteArray, val data: ByteArray)

    private fun read(pdu: ByteArray): Pair<List<String>, List<Found>> {
        val reader = Reader(pdu)
        val to = ArrayList<String>()
        while (true) when (val field = reader.byte()) {
            0x97 -> to += reader.text()
            0x98 -> reader.text()
            0x89 -> assertArrayEquals(byteArrayOf(0x81.toByte()), reader.take(reader.length()))
            0x84 -> { reader.take(reader.length()); break }
            else -> assertTrue("$field", field in listOf(0x8c, 0x8d, 0x8a, 0x86, 0x90) && reader.byte() >= 0x80)
        }
        val parts = List(reader.number()) {
            val headSize = reader.number()
            val size = reader.number()
            val head = reader.take(headSize)
            Found(Reader(head).run { length(); text() }, head, reader.take(size))
        }
        assertEquals("nothing is left over", pdu.size, reader.at)
        return to to parts
    }

    @Test
    fun `everything is found again`() {
        val picture = ByteArray(300_000) { it.toByte() }
        val sound = ByteArray(90) { 7 }
        val files = MmsWriter.names(listOf(MmsPart("image/jpeg", "Straße nach Süden.JPG", picture), MmsPart("audio/amr", "memo", sound)))
        assertEquals(listOf("image_1.jpg", "audio_2"), files.map { it.name })
        val (to, parts) = read(MmsWriter.write("T1", listOf("+49 (171) 555-1234", "anna@example.org"), "Grüße 🙂", files))
        assertEquals(listOf("+491715551234/TYPE=PLMN", "anna@example.org"), to)
        assertEquals(listOf("application/smil", "image/jpeg", "audio/amr", "text/plain"), parts.map { it.type })
        assertArrayEquals(picture, parts[1].data)
        assertArrayEquals(sound, parts[2].data)
        assertEquals("Grüße 🙂", parts[3].data.decodeToString())
        val smil = parts[0].data.decodeToString()
        assertTrue(smil, "<img src=\"image_1.jpg\"" in smil && "<audio src=\"audio_2\"" in smil && smil.split("<text ").size == 2)
        assertTrue("image_1.jpg" in parts[1].head.toString(Charsets.ISO_8859_1))
    }

    @Test
    fun `a text to a group needs no files`() {
        val (to, parts) = read(MmsWriter.write("T2", listOf("1", "2", "3"), "Hello", emptyList()))
        assertEquals(3, to.size)
        assertEquals(listOf("application/smil", "text/plain"), parts.map { it.type })
    }
}
