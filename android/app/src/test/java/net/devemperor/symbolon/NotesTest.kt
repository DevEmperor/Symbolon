package net.devemperor.symbolon

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import net.devemperor.symbolon.features.Note
import net.devemperor.symbolon.ui.Boxes
import net.devemperor.symbolon.ui.continued
import net.devemperor.symbolon.ui.toggled
import org.junit.Assert.assertEquals
import org.junit.Test

class NotesTest {
    private fun note(text: String) = Note("a", text, "amber", pinned = false, gone = false, made = 1, time = 1)

    /** Text with the cursor at the bar. */
    private fun at(text: String) = TextFieldValue(text.replace("|", ""), TextRange(text.indexOf('|')))
    private fun TextFieldValue.show() = text.replaceRange(selection.start, selection.start, "|")

    @Test
    fun `lines to tick off`() {
        val lines = note("Trip\n- [ ] Passport\n * [X]Tickets\n- [y] none").lines
        assertEquals(listOf("Trip", "Passport", "Tickets", "- [y] none"), lines.map { it.text })
        assertEquals(listOf(false, true, true, false), lines.map { it.check })
        assertEquals(listOf(false, false, true, false), lines.map { it.done })
        assertEquals("Trip\n- [x] Passport", note("Trip\n- [ ] Passport").ticked(1))
        assertEquals("Trip\n- [ ] Passport", note("Trip\n- [x] Passport").ticked(1))
        assertEquals("Trip\n- [x] Passport", note("Trip\n- [x] Passport").ticked(0))
        assertEquals("Trip", note("Trip").ticked(7))
    }

    @Test
    fun `Enter goes on with the list`() {
        assertEquals("- [x] Bread\n- [ ] |", continued(at("- [x] Bread|"), at("- [x] Bread\n|")).show())
        assertEquals("- [ ] Bread\n- [ ] |butter", continued(at("- [ ] Bread|butter"), at("- [ ] Bread\n|butter")).show())
        assertEquals("- [ ] Bread\n|", continued(at("- [ ] Bread\n- [ ] |"), at("- [ ] Bread\n- [ ] \n|")).show())
        assertEquals("Bread\n|", continued(at("Bread|"), at("Bread\n|")).show())
        assertEquals("|Bread", continued(at("\n|Bread"), at("|Bread")).show())
        assertEquals("\n|", continued(at("|"), at("\n|")).show())
    }

    @Test
    fun `boxes are shown without moving anything`() {
        val text = "Trip\n- [ ] Tent\n- [x] Map\nnot - [ ] here\n- [ ]"
        val shown = Boxes.filter(AnnotatedString(text)).text.text
        assertEquals(text.length, shown.length)
        assertEquals("Trip\n\u2610  Tent\n\u2713  Map\nnot - [ ] here\n\u2610 ", shown.replace("\u200B", ""))
        assertEquals(text.indexOf("Tent"), shown.indexOf("Tent"))
    }

    @Test
    fun `a line gets its box and loses it again`() {
        assertEquals("One\n- [ ] Tw|o", toggled(at("One\nTw|o")).show())
        assertEquals("One\nTw|o", toggled(at("One\n- [x] Tw|o")).show())
        assertEquals("One\n|Two", toggled(at("One\n- |[x] Two")).show())
        assertEquals("- [ ] |", toggled(at("|")).show())
    }
}
