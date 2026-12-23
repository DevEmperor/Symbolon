package net.devemperor.symbolon.core

import java.text.BreakIterator

/**
 * Keeps the PC in step with the text field on the phone. Keyboards do not type letter by letter: they swipe
 * whole words, correct them afterwards, or insert dictated sentences. So this compares what the field
 * contains now with what the PC has, and says how much to erase and what to type.
 */
class TextMirror {
    class Change(val erase: Int, val insert: String) {
        val empty get() = erase == 0 && insert.isEmpty()
    }

    private var sent = ""

    fun update(text: String): Change {
        var same = sent.commonPrefixWith(text).length
        // never cut through an emoji or an accented letter
        while (same > 0 && !(isBoundary(sent, same) && isBoundary(text, same))) same--
        val change = Change(countCharacters(sent.substring(same)), text.substring(same))
        sent = text
        return change
    }

    /** The caret on the PC may be somewhere else now: what was typed before is out of reach. */
    fun forget() {
        sent = ""
    }

    private fun isBoundary(text: String, at: Int): Boolean {
        if (at >= text.length) return true
        return BreakIterator.getCharacterInstance().run {
            setText(text)
            isBoundary(at)
        }
    }

    private fun countCharacters(text: String): Int {
        val characters = BreakIterator.getCharacterInstance()
        characters.setText(text)
        var count = 0
        while (characters.next() != BreakIterator.DONE) count++
        return count
    }
}
