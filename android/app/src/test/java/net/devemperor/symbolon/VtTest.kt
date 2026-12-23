package net.devemperor.symbolon

import java.io.File
import net.devemperor.symbolon.core.Style
import net.devemperor.symbolon.core.Vt
import net.devemperor.symbolon.core.VtKey
import net.devemperor.symbolon.core.VtLine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VtTest {
    private val answers = StringBuilder()

    private fun vt(columns: Int = 10, rows: Int = 4, text: String = "") = Vt(columns, rows) { answers.append(it) }.apply { feed(text) }
    private fun Vt.shown() = (0 until rows).map { line(it).text(0, columns).trimEnd() }
    private fun Vt.past() = (-pastSize until 0).map { line(it).text(0, columns).trimEnd() }

    @Test
    fun writesAndWraps() {
        val vt = vt(text = "0123456789")
        assertEquals("a full line does not wrap yet", 0, vt.row)
        vt.feed("ab\r\ncd")
        assertEquals(listOf("0123456789", "ab", "cd", ""), vt.shown())
        assertTrue(vt.line(0).goesOn)
        assertFalse(vt.line(1).goesOn)
        assertEquals("0123456789ab\ncd", vt.text(0, 0, 2, 9))
        assertEquals("89a", vt.text(0, 8, 1, 0))
    }

    @Test
    fun keepsWhatLeavesTheScreen() {
        val vt = vt(text = "1\r\n2\r\n3\r\n4\r\n5\r\n6")
        assertEquals(listOf("3", "4", "5", "6"), vt.shown())
        assertEquals(listOf("1", "2"), vt.past())
        assertEquals(2, vt.scrolled)
        vt.feed("\u001b[3J")
        assertEquals(0, vt.pastSize)
    }

    @Test
    fun movesAndErases() {
        val vt = vt(text = "aaaaaaaaaa\r\nbbbbbbbbbb\r\ncccccccccc\r\ndddddddddd")
        vt.feed("\u001b[2;3H\u001b[K\u001b[3;3H\u001b[1K\u001b[1;2H\u001b[3P\u001b[4;2H\u001b[2@")
        assertEquals(listOf("aaaaaaa", "bb", "   ccccccc", "d  ddddddd"), vt.shown())
        vt.feed("\u001b[2;1H\u001b[M\u001b[L")
        assertEquals(listOf("aaaaaaa", "", "   ccccccc".trimEnd(), "d  ddddddd").let { listOf(it[0], "", it[2], it[3]) }, vt.shown())
        vt.feed("\u001b[2J")
        assertEquals(listOf("", "", "", ""), vt.shown())
    }

    @Test
    fun scrollsOnlyAPart() {
        val vt = vt(text = "1\r\n2\r\n3\r\n4\u001b[2;3r\u001b[3;1H\n5")
        assertEquals(listOf("1", "3", "5", "4"), vt.shown())
        assertEquals(0, vt.pastSize)
        vt.feed("\u001b[2;1H\u001bM6\u001b[r")
        assertEquals(listOf("1", "6", "3", "4"), vt.shown())
    }

    @Test
    fun colours() {
        val vt = vt(20, 2, "\u001b[1;31ma\u001b[38;5;200;48;2;1;2;3mb\u001b[38:2::9:8:7;4:3mc\u001b[4:0;22md\u001b[me\u001b[>4;2mf\u001b[97;100mg")
        val styles = vt.line(0).styles
        assertEquals(Style.BOLD, styles[0] and Style.BOLD)
        assertEquals(2, Style.text(styles[0]))
        assertEquals(201, Style.text(styles[1]))
        assertEquals(Style.RGB or 0x010203, Style.ground(styles[1]))
        assertEquals(Style.RGB or 0x090807, Style.text(styles[2]))
        assertEquals(Style.UNDERLINE, styles[2] and Style.UNDERLINE)
        assertEquals(0L, styles[3] and (Style.UNDERLINE or Style.BOLD))
        assertEquals(Style.PLAIN, styles[4])
        assertEquals("not a colour", Style.PLAIN, styles[5])
        assertEquals(16, Style.text(styles[6]))
        assertEquals(9, Style.ground(styles[6]))
    }

    @Test
    fun charactersOfEveryKind() {
        val vt = vt(text = "grün €😀e\u0301x")
        assertEquals("grün €😀e\u0301x".take(20), vt.line(0).text(0, 10) + vt.line(1).text(0, 10).trimEnd())
        assertEquals(VtLine.TAIL, vt.line(0).text[7])
        // a wide one that does not fit goes to the next line
        vt.feed("\r\n\u001b[2J\u001b[H123456789中")
        assertEquals(listOf("123456789", "中"), vt.shown().take(2))
        // half of it is overwritten
        vt.feed("\u001b[2;2Hx")
        assertEquals(" x", vt.line(1).text(0, 10).trimEnd())
        // bytes that come in pieces, and ones that are none
        vt.feed("\u001b[2J\u001b[H")
        for (byte in "ä→😀".toByteArray()) vt.feed(byteArrayOf(byte))
        vt.feed(byteArrayOf(0xc3.toByte(), 'a'.code.toByte(), 0xff.toByte()))
        assertEquals("ä→😀\ufffda\ufffd", vt.line(0).text(0, 10).trimEnd())
        vt.feed("\u001b[2J\u001b[H\u001b(0lqk\u001b(Bq")
        assertEquals("┌─┐q", vt.shown()[0])
    }

    @Test
    fun theOtherScreen() {
        val vt = vt(text = "one\r\ntwo\u001b[?1049h\u001b[2J\u001b[Hvim\r\n\n\n\n\n")
        assertTrue(vt.alternate)
        assertEquals(0, vt.pastSize)
        vt.feed("\u001b[?1049l!")
        assertEquals(listOf("one", "two!", "", ""), vt.shown())
        assertEquals(0, vt.pastSize)
    }

    @Test
    fun answers() {
        val vt = vt(text = "\u001b[2;5H\u001b[6n\u001b[c\u001b[5n\u001b[?2004h\u001b[?2004\$p\u001b[?5000\$p\u001b[18t\u001b]11;?\u0007")
        assertEquals("\u001b[2;5R\u001b[?62;22c\u001b[0n\u001b[?2004;1\$y\u001b[?5000;0\$y\u001b[8;4;10t\u001b]11;rgb:0000/0000/0000\u001b\\", answers.toString())
        answers.clear()
        vt.mute = true
        vt.feed("\u001b[6n")
        assertEquals("", answers.toString())
    }

    @Test
    fun titlesAndThingsNobodyNeeds() {
        val vt = vt(30, 2, "\u001b]0;vim – notes\u0007a\u001b]8;;https://example.org\u001b\\b\u001b]8;;\u001b\\\u001bP+q544e\u001b\\c\u001b]52;c;aGFsbG8=\u0007d\u001b[?u\u001b[>1u\u001b[=1ue")
        assertEquals("vim – notes", vt.title)
        assertEquals("abcde", vt.shown()[0])
        assertEquals("", answers.toString())
    }

    @Test
    fun widerAndNarrower() {
        val vt = vt(text = "first\r\n0123456789abcdef\r\n$ ")
        assertEquals(listOf("first", "0123456789", "abcdef", "$"), vt.shown())
        vt.resize(20, 4)
        assertEquals(listOf("first", "0123456789abcdef", "$", ""), vt.shown())
        assertEquals(2 to 2, vt.row to vt.column)
        vt.resize(5, 4)
        assertEquals(listOf("56789", "abcde", "f", "$"), vt.shown())
        assertEquals(listOf("first", "01234"), vt.past())
        assertEquals(3 to 2, vt.row to vt.column)
        vt.resize(10, 4)
        assertEquals(listOf("first", "0123456789", "abcdef", "$"), vt.shown())
        assertEquals(0, vt.pastSize)
    }

    @Test
    fun higherAndLower() {
        val vt = vt(text = "1\r\n2\r\n3\r\n4")
        vt.resize(10, 2)
        assertEquals(listOf("3", "4"), vt.shown())
        assertEquals(1, vt.row)
        vt.resize(10, 5)
        assertEquals(listOf("1", "2", "3", "4", ""), vt.shown())
        assertEquals(3, vt.row)
        // empty lines below go first
        val other = vt(text = "$ ")
        other.resize(10, 2)
        assertEquals(0, other.pastSize)
        assertEquals(0, other.row)
        // a program with a screen of its own
        vt.feed("\u001b[?1049h\u001b[5;1Hbottom")
        vt.resize(12, 3)
        vt.resize(8, 6)
        vt.feed("\u001b[?1049l")
        assertEquals(listOf("1", "2", "3", "4", "", ""), vt.shown())
    }

    @Test
    fun theMouse() {
        val vt = vt()
        assertNull(vt.pointed(0, 1, 1, true))
        vt.feed("\u001b[?1000h")
        assertEquals("\u001b[M \"#", vt.pointed(0, 1, 2, true))
        vt.feed("\u001b[?1006h")
        assertEquals("\u001b[<64;2;3M", vt.pointed(64, 1, 2, true))
        assertEquals("\u001b[<0;10;4m", vt.pointed(0, 99, 99, false))
        vt.feed("\u001b[?1000l")
        assertNull(vt.pointed(0, 1, 1, true))
    }

    @Test
    fun keys() {
        assertEquals("\u001b[A", VtKey.UP.send())
        assertEquals("\u001bOA", VtKey.UP.send(applicationCursor = true))
        assertEquals("\u001b[1;5C", VtKey.RIGHT.send(ctrl = true, applicationCursor = true))
        assertEquals("\u001b[3~", VtKey.DELETE.send())
        assertEquals("\u001b[5;2~", VtKey.PAGE_UP.send(shift = true))
        assertEquals("\u001bOP", VtKey.F1.send())
        assertEquals("\u001b[24~", VtKey.F12.send())
        assertEquals("\u001b[Z", VtKey.TAB.send(shift = true))
        assertEquals("\u0003", VtKey.send('c'.code, alt = false, ctrl = true))
        assertEquals("\u0003", VtKey.send('C'.code, alt = false, ctrl = true))
        assertEquals("\u0000", VtKey.send(' '.code, alt = false, ctrl = true))
        assertEquals("\u001bx", VtKey.send('x'.code, alt = true, ctrl = false))
        assertEquals("ä", VtKey.send('ä'.code, alt = false, ctrl = true))
    }

    /** Whatever arrives, nothing breaks. */
    @Test
    fun anything() {
        val random = java.util.Random(7)
        val pieces = listOf("\u001b[", "\u001b]", "\u001b", ";", "?", "m", "H", "J", "K", "r", "L", "M", "P", "@", "X", "S", "T", "h", "l", "\n", "\r", "\t", "\b", "中", "e\u0301", "😀", "abc", "1049", "9", "20", "65536", "\u001b(0", "\u000e", ":", "$", "p", "b", "\u001bM", "\u001b7", "\u001b8", "6")
        repeat(300) {
            val vt = vt(1 + random.nextInt(30), 1 + random.nextInt(10))
            repeat(400) {
                vt.feed(pieces[random.nextInt(pieces.size)])
                if (random.nextInt(8) == 0) vt.feed(ByteArray(4) { random.nextInt(256).toByte() })
                if (random.nextInt(25) == 0) vt.resize(1 + random.nextInt(30), 1 + random.nextInt(10))
                assertTrue(vt.row in 0 until vt.rows && vt.column in 0 until vt.columns)
            }
            vt.text(-vt.pastSize, 0, vt.rows - 1, vt.columns - 1)
        }
    }

    /**
     * Recorded output of real programs, next to what tmux has made of it: NAME.raw, and NAME.txt with the cursor in the
     * first line. Only if the folder is given as SYMBOLON_VT.
     */
    @Test
    fun likeTmux() {
        val folder = File(System.getenv("SYMBOLON_VT") ?: return)
        val wrong = folder.listFiles { file -> file.extension == "raw" }!!.sorted().mapNotNull { raw ->
            val expected = raw.resolveSibling(raw.nameWithoutExtension + ".txt").readText().lines()
            val (columns, rows) = expected[0].split(' ').take(2).map(String::toInt)
            val vt = Vt(columns, rows).apply { feed(raw.readBytes()) }
            val shown = listOf("$columns $rows ${vt.column} ${vt.row}") + vt.shown()
            val other = expected.take(rows + 1).map { it.trimEnd() }
            if (shown == other) null else raw.name + "\n" + shown.zip(other).filter { it.first != it.second }.joinToString("\n") { "  here ${it.first}\n  tmux ${it.second}" }
        }
        assertTrue(wrong.joinToString("\n\n"), wrong.isEmpty())
    }
}
