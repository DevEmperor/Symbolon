package net.devemperor.symbolon

import javax.xml.parsers.DocumentBuilderFactory
import net.devemperor.symbolon.features.simNames
import net.devemperor.symbolon.features.xmlLine
import org.junit.Assert.assertEquals
import org.junit.Test

class CopiesTest {
    private fun read(text: String) = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(text.byteInputStream()).documentElement

    @Test
    fun whatWasWrittenComesBack() {
        for (text in listOf("Hello", "a \"b\" & <c> 'd'", "two\nlines\tand a tab\r\n", "Grüße 🎄👨‍👩‍👧", "", " spaces  ", "]]> &amp; &#10;")) {
            assertEquals(text, read(xmlLine("sms", listOf("address" to "+49 1", "body" to text))).getAttribute("body"))
        }
    }

    @Test
    fun simCardsCanBeToldApart() {
        assertEquals(listOf("Telekom", "SIM 2"), simNames(listOf("Telekom", "")))
        assertEquals(listOf("Telekom 1", "Telekom 2"), simNames(listOf("Telekom", "Telekom")))
        assertEquals(emptyList<String>(), simNames(emptyList()))
    }

    @Test
    fun rubbishDoesNotBreakTheFile() {
        assertEquals("a\ufffdb\ufffd", read(xmlLine("sms", listOf("body" to "a\u0000b\ud83c"))).getAttribute("body"))
        assertEquals("null", read(xmlLine("sms", listOf("body" to null))).getAttribute("body"))
    }
}
