package net.devemperor.symbolon.core

import java.util.ArrayDeque

/** How a character looks, in one number: its colour, the colour behind it, and the rest. */
object Style {
    const val PLAIN = 0L
    const val BOLD = 1L shl 50
    const val FAINT = 1L shl 51
    const val ITALIC = 1L shl 52
    const val UNDERLINE = 1L shl 53
    const val INVERSE = 1L shl 54
    const val HIDDEN = 1L shl 55
    const val STRIKE = 1L shl 56
    private const val COLOUR = (1L shl 25) - 1

    /** Set in a colour that is not one of the 256. */
    const val RGB = 1 shl 24

    /** 0 is the usual colour, 1 to 256 are the numbered ones, and with [RGB] it is the colour itself. */
    fun text(style: Long) = (style and COLOUR).toInt()
    fun ground(style: Long) = (style ushr 25 and COLOUR).toInt()
    fun withText(style: Long, colour: Int) = style and COLOUR.inv() or colour.toLong()
    fun withGround(style: Long, colour: Int) = style and (COLOUR shl 25).inv() or (colour.toLong() shl 25)

    /** What an erased place looks like. */
    fun erased(style: Long) = style and (COLOUR shl 25)
}

/** One line of the terminal. */
class VtLine(columns: Int, style: Long = Style.PLAIN) {
    /** Unicode, 0 where nothing has been written, [TAIL] for the second half of a wide character. */
    var text = IntArray(columns)
        private set
    var styles = LongArray(columns) { style }
        private set

    /** Accents and the like that belong to the character at this column. */
    var marks: HashMap<Int, String>? = null

    /** The text was too long and goes on in the next line. */
    var goesOn = false

    fun set(column: Int, char: Int, style: Long) {
        text[column] = char
        styles[column] = style
        marks?.remove(column)
    }

    fun erase(from: Int, to: Int, style: Long) {
        for (column in from until to) set(column, 0, style)
    }

    fun copy(from: VtLine, start: Int, end: Int, at: Int) {
        // the marks first, the lines may be the same one
        val moved = from.marks?.filterKeys { it in start until end }
        from.text.copyInto(text, at, start, end)
        from.styles.copyInto(styles, at, start, end)
        marks?.keys?.removeAll { it in at until at + end - start }
        if (!moved.isNullOrEmpty()) for ((column, mark) in moved) (marks ?: HashMap<Int, String>().also { marks = it })[column - start + at] = mark
    }

    fun widen(columns: Int) {
        val old = text.size
        text = text.copyOf(columns)
        styles = styles.copyOf(columns)
        marks?.keys?.removeAll { it >= columns }
        // half a character is none
        if (columns < old && columns > 0 && width(text[columns - 1]) == 2) text[columns - 1] = 0
    }

    /** The column after the last one that shows something. */
    fun end(): Int {
        var end = text.size
        while (end > 0 && text[end - 1] == 0 && Style.ground(styles[end - 1]) == 0) end--
        return end
    }

    fun text(from: Int, to: Int) = buildString {
        for (column in from until minOf(to, text.size)) {
            val char = text[column]
            if (char == TAIL) continue
            appendCodePoint(if (char == 0) ' '.code else char)
            marks?.get(column)?.let(::append)
        }
    }

    companion object {
        const val TAIL = -1

        /** How many columns a character takes. */
        fun width(char: Int): Int = when {
            char < 0x300 -> if (char == 0xad) 0 else 1
            char in WIDE_ONES -> 2
            else -> when (Character.getType(char).toByte()) {
                Character.NON_SPACING_MARK, Character.ENCLOSING_MARK, Character.FORMAT -> 0
                else -> if (char in 0x1160..0x11ff) 0 else if (WIDE.any { char in it }) 2 else 1
            }
        }

        private val WIDE_ONES = intArrayOf(
            0x231a, 0x231b, 0x2329, 0x232a, 0x23e9, 0x23ea, 0x23eb, 0x23ec, 0x23f0, 0x23f3, 0x25fd, 0x25fe, 0x2614, 0x2615, 0x267f, 0x2693, 0x26a1,
            0x26aa, 0x26ab, 0x26bd, 0x26be, 0x26c4, 0x26c5, 0x26ce, 0x26d4, 0x26ea, 0x26f2, 0x26f3, 0x26f5, 0x26fa, 0x26fd, 0x2705, 0x270a, 0x270b,
            0x2728, 0x274c, 0x274e, 0x2753, 0x2754, 0x2755, 0x2757, 0x2795, 0x2796, 0x2797, 0x27b0, 0x27bf, 0x2b1b, 0x2b1c, 0x2b50, 0x2b55,
            0x1f004, 0x1f0cf, 0x1f18e, 0x1f3f4, 0x1f440, 0x1f57a, 0x1f595, 0x1f596, 0x1f5a4, 0x1f6cc,
        ).toHashSet()
        private val WIDE = listOf(
            0x2648..0x2653, 0x1100..0x115f, 0x2e80..0x303e, 0x3041..0x33ff, 0x3400..0x4dbf, 0x4e00..0xa4cf, 0xa960..0xa97f, 0xac00..0xd7a3, 0xf900..0xfaff,
            0xfe10..0xfe19, 0xfe30..0xfe6f, 0xff01..0xff60, 0xffe0..0xffe6, 0x16fe0..0x18cff, 0x1aff0..0x1b2ff, 0x1f191..0x1f19a, 0x1f200..0x1f320,
            0x1f32d..0x1f335, 0x1f337..0x1f37c, 0x1f37e..0x1f393, 0x1f3a0..0x1f3ca, 0x1f3cf..0x1f3d3, 0x1f3e0..0x1f3f0, 0x1f3f8..0x1f43e, 0x1f442..0x1f4fc,
            0x1f4ff..0x1f53d, 0x1f54b..0x1f54e, 0x1f550..0x1f567, 0x1f5fb..0x1f64f, 0x1f680..0x1f6c5, 0x1f6d0..0x1f6d2, 0x1f6d5..0x1f6d7, 0x1f6dc..0x1f6df,
            0x1f6eb..0x1f6ec, 0x1f6f4..0x1f6fc, 0x1f7e0..0x1f7eb, 0x1f7f0..0x1f7f0, 0x1f90c..0x1f93a, 0x1f93c..0x1f945, 0x1f947..0x1f9ff, 0x1fa70..0x1faff,
            0x20000..0x3fffd,
        )
    }
}

/**
 * What a program in a terminal writes, as a screen: an xterm with 256 and more colours, as far as programs of today use
 * it. It is not safe for several threads, whoever has some takes this object as the lock.
 */
class Vt(columns: Int, rows: Int, private val reply: (String) -> Unit = {}) {
    private class Cursor(val row: Int = 0, val column: Int = 0, val style: Long = Style.PLAIN, val drawing: BooleanArray = BooleanArray(2), val shifted: Int = 0, val origin: Boolean = false)

    var columns = columns
        private set
    var rows = rows
        private set
    private var lines = ArrayList<VtLine>().apply { repeat(rows) { add(VtLine(columns)) } }

    /** The usual screen while a program uses the other one. */
    private var behind: ArrayList<VtLine>? = null
    private var behindCursor = Cursor()
    private var past = ArrayDeque<VtLine>()

    /** The lines that have left the screen at the top, the oldest one first. */
    private var pastList: List<VtLine>? = null
    val pastSize get() = if (alternate) 0 else past.size

    /** Counts the lines that have left the screen, so that somebody who reads further up can stay there. */
    var scrolled = 0L
        private set

    var row = 0
        private set
    var column = 0
        private set
    private var wraps = false  // the line is full, the next character begins a new one
    private var style = Style.PLAIN
    private var saved = Cursor()
    private var top = 0
    private var bottom = rows - 1
    private var tabs = freshTabs(columns)
    private var drawing = BooleanArray(2)  // G0 and G1 have the characters for frames
    private var shifted = 0
    private var last = 0

    private var autoWrap = true
    private var insert = false
    private var origin = false
    private var newLine = false
    var cursorVisible = true
        private set

    /** As in DECSCUSR: 1 and 2 a block, 3 and 4 a line below, 5 and 6 a line in front. */
    var cursorShape = 0
        private set
    var applicationCursor = false
        private set
    var bracketedPaste = false
        private set
    var focusWanted = false
        private set

    /** 0, 1000 for presses, 1002 and 1003 for movements as well. */
    var mouse = 0
        private set
    private var mouseSgr = false
    val alternate get() = behind != null
    var title = ""
        private set
    var bells = 0
        private set

    /** 0xrrggbb, for programs that ask. */
    var textColour = 0xffffff
    var groundColour = 0x000000

    /** What has been seen before must not be answered again. */
    var mute = false

    private fun answer(text: String) {
        if (!mute) reply(text)
    }

    /** Lines from -[pastSize] on, 0 is the first one on the screen. */
    fun line(index: Int): VtLine = if (index >= 0) lines[index] else (pastList ?: past.toList().also { pastList = it }).let { it[it.size + index] }

    /** The text from one place up to and including another one. */
    fun text(fromLine: Int, fromColumn: Int, toLine: Int, toColumn: Int) = buildString {
        for (index in fromLine..toLine) {
            val line = line(index)
            val whole = index < toLine
            val part = line.text(if (index == fromLine) fromColumn else 0, if (whole) columns else toColumn + 1)
            if (whole && line.goesOn) append(part) else append(part.trimEnd(' '))
            if (whole && !line.goesOn) append('\n')
        }
    }

    fun reset() {
        behind = null
        past.clear()
        pastList = null
        lines = ArrayList<VtLine>().apply { repeat(rows) { add(VtLine(columns)) } }
        softReset()
        row = 0
        column = 0
        tabs = freshTabs(columns)
        mouse = 0
        mouseSgr = false
        bracketedPaste = false
        focusWanted = false
        cursorShape = 0
        newLine = false
        title = ""
        state = State.TEXT
        missing = 0
    }

    private fun softReset() {
        style = Style.PLAIN
        saved = Cursor()
        top = 0
        bottom = rows - 1
        drawing = BooleanArray(2)
        shifted = 0
        autoWrap = true
        insert = false
        origin = false
        cursorVisible = true
        applicationCursor = false
        wraps = false
    }

    private fun freshTabs(columns: Int) = BooleanArray(columns) { it % 8 == 0 }

    // --- the size -------------------------------------------------------------------------------------------

    fun resize(newColumns: Int, newRows: Int) {
        if (newColumns == columns && newRows == rows) return
        if (newColumns != columns) tabs = freshTabs(newColumns)
        val usual = behind
        if (usual == null) {
            val (at, to) = fit(lines, row, column, newColumns, newRows)
            row = at
            column = to
        } else {
            for (line in lines) line.widen(newColumns)
            while (lines.size > newRows) if (row < lines.size - 1) lines.removeAt(lines.size - 1) else { lines.removeAt(0); row-- }
            while (lines.size < newRows) lines.add(VtLine(newColumns))
            val (at, to) = fit(usual, behindCursor.row, behindCursor.column, newColumns, newRows)
            behindCursor = with(behindCursor) { Cursor(at, to, style, drawing, shifted, origin) }
        }
        columns = newColumns
        rows = newRows
        top = 0
        bottom = rows - 1
        row = row.coerceIn(0, rows - 1)
        column = column.coerceIn(0, columns - 1)
        wraps = false
    }

    /** Brings the usual screen to a new size, together with what has left it. Returns where the cursor is then. */
    private fun fit(screen: ArrayList<VtLine>, row: Int, column: Int, newColumns: Int, newRows: Int): Pair<Int, Int> {
        var at = row.coerceIn(0, screen.size - 1)
        var to = column
        if (newColumns != columns) {
            var used = screen.size
            while (used > at + 1 && screen[used - 1].end() == 0) used--
            val old = past + screen.subList(0, used)
            val cursorLine = past.size + at
            val fresh = ArrayList<VtLine>(old.size)
            var foundRow = 0
            var index = 0
            while (index < old.size) {
                // everything that belongs together
                var next = index
                while (next < old.size - 1 && old[next].goesOn) next++
                var line = VtLine(newColumns)
                var filled = 0
                for (part in index..next) {
                    val from = old[part]
                    var end = from.end()
                    // the last column stays empty when a wide character does not fit into it
                    if (part < next && end < from.text.size - 1) end = from.text.size
                    if (part == cursorLine) end = maxOf(end, minOf(column + 1, from.text.size))
                    var k = 0
                    while (k < end) {
                        val wide = k + 1 < from.text.size && from.text[k + 1] == VtLine.TAIL
                        val size = if (wide) 2 else 1
                        if (filled + size > newColumns) {
                            line.goesOn = true
                            fresh += line
                            line = VtLine(newColumns)
                            filled = 0
                        }
                        if (size <= newColumns) line.copy(from, k, k + size, filled)
                        if (part == cursorLine && column in k until k + size) {
                            foundRow = fresh.size
                            to = filled
                        }
                        filled += size
                        k += size
                    }
                }
                fresh += line
                index = next + 1
            }
            val start = minOf(maxOf(0, fresh.size - newRows), foundRow)
            past.clear()
            for (k in 0 until start) past.addLast(fresh[k])
            screen.clear()
            for (k in start until minOf(fresh.size, start + newRows)) screen += fresh[k]
            at = foundRow - start
        } else {
            while (screen.size > newRows && screen.size - 1 > at && screen.last().end() == 0) screen.removeAt(screen.size - 1)
            while (screen.size > newRows) if (at > 0) {
                past.addLast(screen.removeAt(0))
                at--
            } else screen.removeAt(screen.size - 1)
            while (screen.size < newRows && past.isNotEmpty()) {
                screen.add(0, past.removeLast())
                at++
            }
        }
        while (screen.size < newRows) screen.add(VtLine(newColumns))
        while (past.size > MOST) past.removeFirst()
        pastList = null
        return at to to
    }

    // --- reading --------------------------------------------------------------------------------------------

    private enum class State { TEXT, ESCAPE, CONTROL, COMMAND, IGNORED }

    private var state = State.TEXT
    private var missing = 0  // bytes of a character
    private var char = 0
    private var least = 0
    private val numbers = IntArray(32)
    private val attached = BooleanArray(32)  // to the one before, with a colon
    private var count = 0
    private var marker = 0
    private var between = 0
    private val command = StringBuilder()

    fun feed(bytes: ByteArray, from: Int = 0, to: Int = bytes.size) {
        for (index in from until to) {
            val byte = bytes[index].toInt() and 0xff
            if (missing > 0) {
                if (byte in 0x80..0xbf) {
                    char = char shl 6 or (byte and 0x3f)
                    if (--missing == 0) take(if (char < least || char > 0x10ffff || char in 0xd800..0xdfff) 0xfffd else char)
                    continue
                }
                missing = 0
                take(0xfffd)
            }
            when {
                byte < 0x80 -> take(byte)
                byte in 0xc2..0xdf -> begin(1, byte and 0x1f, 0x80)
                byte in 0xe0..0xef -> begin(2, byte and 0x0f, 0x800)
                byte in 0xf0..0xf4 -> begin(3, byte and 0x07, 0x10000)
                else -> take(0xfffd)
            }
        }
    }

    fun feed(text: String) = feed(text.toByteArray())

    private fun begin(bytes: Int, bits: Int, smallest: Int) {
        missing = bytes
        char = bits
        least = smallest
    }

    private fun take(c: Int) {
        if (c == 0x1b) {
            // it also ends a command: what follows is the rest of ESC \
            if (state == State.COMMAND) commanded()
            state = State.ESCAPE
            between = 0
            return
        }
        if (c == 0x18 || c == 0x1a) {
            state = State.TEXT
            return
        }
        when (state) {
            State.TEXT -> if (c < 0x20) control(c) else if (c !in 0x7f..0x9f) print(c)
            State.ESCAPE -> escape(c)
            State.CONTROL -> parameter(c)
            State.COMMAND -> when {
                c == 7 -> {
                    commanded()
                    state = State.TEXT
                }
                command.length < 4096 -> command.appendCodePoint(c)
            }
            State.IGNORED -> if (c == 7) state = State.TEXT
        }
    }

    private fun control(c: Int) {
        when (c) {
            7 -> bells++
            8 -> {
                if (column > 0) column--
                wraps = false
            }
            9 -> tab(1)
            10, 11, 12 -> {
                lineFeed()
                if (newLine) column = 0
            }
            13 -> {
                column = 0
                wraps = false
            }
            14 -> shifted = 1
            15 -> shifted = 0
        }
    }

    private fun escape(c: Int) {
        if (c < 0x20) return control(c)
        if (c in 0x20..0x2f) {
            between = c
            return
        }
        state = State.TEXT
        if (between != 0) {
            when (between.toChar()) {
                '(' -> drawing[0] = c == '0'.code
                ')' -> drawing[1] = c == '0'.code
                '#' -> if (c == '8'.code) {
                    for (line in lines) {
                        for (k in 0 until columns) line.set(k, 'E'.code, Style.PLAIN)
                        line.goesOn = false
                    }
                    top = 0
                    bottom = rows - 1
                    go(0, 0)
                }
            }
            return
        }
        when (c.toChar()) {
            '[' -> {
                state = State.CONTROL
                count = 0
                numbers[0] = -1
                attached[0] = false
                marker = 0
            }
            ']' -> {
                state = State.COMMAND
                command.clear()
            }
            'P', 'X', '^', '_' -> state = State.IGNORED
            '7' -> saved = remember()
            '8' -> restore(saved)
            'D' -> lineFeed()
            'E' -> {
                column = 0
                lineFeed()
            }
            'H' -> tabs[column] = true
            'M' -> {
                wraps = false
                if (row == top) scrollDown(top, bottom, 1) else if (row > 0) row--
            }
            'c' -> reset()
        }
    }

    private fun parameter(c: Int) {
        when {
            c < 0x20 -> control(c)
            c in 0x30..0x39 -> if (count < numbers.size) numbers[count] = minOf(maxOf(numbers[count], 0) * 10 + (c - 0x30), 65535)
            c == 0x3a || c == 0x3b -> {
                if (++count < numbers.size) {
                    numbers[count] = -1
                    attached[count] = c == 0x3a
                }
            }
            c in 0x3c..0x3f -> marker = c
            c in 0x20..0x2f -> between = c
            c in 0x40..0x7e -> {
                state = State.TEXT
                count = minOf(count + 1, numbers.size)
                sequence(c.toChar())
            }
        }
    }

    /** A number that is missing or 0 counts as [otherwise]. */
    private fun number(index: Int, otherwise: Int = 1) = if (index < count && numbers[index] > 0) numbers[index] else otherwise

    private fun sequence(last: Char) {
        val n = number(0)
        when (between.toChar()) {
            ' ' -> {
                if (last == 'q') cursorShape = number(0, 0)
                return
            }
            '!' -> {
                if (last == 'p') softReset()
                return
            }
            '$' -> {
                if (last == 'p') askedFor(number(0, 0))
                return
            }
            '\u0000' -> {}
            else -> return
        }
        when (marker.toChar()) {
            '?' -> {
                when (last) {
                    'h', 'l' -> for (k in 0 until count) mode(numbers[k], last == 'h')
                    'J', 'K' -> erase(last, number(0, 0))
                    'n' -> if (n == 6) answer("\u001b[?${row + 1};${column + 1}R")
                }
                return
            }
            '>' -> {
                if (last == 'c') answer("\u001b[>41;320;0c")
                return
            }
            '\u0000' -> {}
            else -> return
        }
        when (last) {
            // behind a full line there is nothing to insert, remove or erase
            '@' -> if (!wraps) shiftRight(minOf(n, columns - column))
            'A' -> go(maxOf(row - n, if (row >= top) top else 0), column)
            'B', 'e' -> go(minOf(row + n, if (row <= bottom) bottom else rows - 1), column)
            'C', 'a' -> go(row, column + n)
            'D' -> go(row, column - n)
            'E' -> go(minOf(row + n, if (row <= bottom) bottom else rows - 1), 0)
            'F' -> go(maxOf(row - n, if (row >= top) top else 0), 0)
            'G', '`' -> go(row, n - 1)
            'H', 'f' -> goTo(n - 1, number(1) - 1)
            'I' -> tab(n)
            'J', 'K' -> erase(last, number(0, 0))
            'L' -> if (row in top..bottom) scrollDown(row, bottom, n)
            'M' -> if (row in top..bottom) scrollUp(row, bottom, n, false)
            'P' -> if (!wraps) {
                val line = lines[row]
                val many = minOf(n, columns - column)
                halve(line, column)
                halve(line, column + many)
                line.copy(line, column + many, columns, column)
                line.erase(columns - many, columns, Style.erased(style))
                line.goesOn = false
            }
            'S' -> scrollUp(top, bottom, n, true)
            'T' -> if (count <= 1) scrollDown(top, bottom, n)
            'X' -> if (!wraps) erase(lines[row], column, minOf(columns, column + n))
            'Z' -> tab(-n)
            'b' -> if (this.last != 0) repeat(minOf(n, columns * rows)) { print(this.last) }
            'c' -> answer("\u001b[?62;22c")
            'd' -> goTo(n - 1, column)
            'g' -> if (number(0, 0) == 0) tabs[column] = false else if (n == 3) tabs.fill(false)
            'h', 'l' -> for (k in 0 until count) when (numbers[k]) {
                4 -> insert = last == 'h'
                20 -> newLine = last == 'h'
            }
            'm' -> look()
            'n' -> if (n == 5) answer("\u001b[0n") else if (n == 6) answer("\u001b[${row + 1 - if (origin) top else 0};${column + 1}R")
            'r' -> {
                val from = n - 1
                val to = minOf(number(1, rows), rows) - 1
                if (from < to) {
                    top = from
                    bottom = to
                    goTo(0, 0)
                }
            }
            's' -> saved = remember()
            't' -> if (n == 18) answer("\u001b[8;$rows;${columns}t")
            'u' -> restore(saved)
        }
    }

    private fun mode(number: Int, on: Boolean) {
        when (number) {
            1 -> applicationCursor = on
            6 -> {
                origin = on
                goTo(0, 0)
            }
            7 -> autoWrap = on
            25 -> cursorVisible = on
            47, 1047 -> other(on)
            1048 -> if (on) saved = remember() else restore(saved)
            1049 -> other(on)
            1000, 1002, 1003 -> mouse = if (on) number else 0
            1004 -> focusWanted = on
            1006 -> mouseSgr = on
            2004 -> bracketedPaste = on
        }
    }

    /** A program wants to know whether a mode is on. */
    private fun askedFor(number: Int) {
        if (marker != '?'.code) return answer("\u001b[$number;0\$y")
        val on = when (number) {
            1 -> applicationCursor
            6 -> origin
            7 -> autoWrap
            25 -> cursorVisible
            47, 1047, 1049 -> alternate
            1000, 1002, 1003 -> mouse == number
            1004 -> focusWanted
            1006 -> mouseSgr
            2004 -> bracketedPaste
            else -> return answer("\u001b[?$number;0\$y")
        }
        answer("\u001b[?$number;${if (on) 1 else 2}\$y")
    }

    /** Programs that fill the whole screen use one of their own, and what was there before comes back afterwards. */
    private fun other(on: Boolean) {
        if (on == alternate) return
        if (on) {
            behindCursor = remember()
            behind = lines
            lines = ArrayList<VtLine>().apply { repeat(rows) { add(VtLine(columns, Style.erased(style))) } }
        } else {
            lines = behind!!
            behind = null
            restore(behindCursor)
        }
        wraps = false
    }

    private fun commanded() {
        val number = command.takeWhile { it.isDigit() }.toString().toIntOrNull() ?: return
        val text = command.substring(minOf(command.length, command.indexOf(";").let { if (it < 0) command.length else it + 1 }))
        fun colour(value: Int) = "rgb:%02x%02x/%02x%02x/%02x%02x".format(value shr 16 and 255, value shr 16 and 255, value shr 8 and 255, value shr 8 and 255, value and 255, value and 255)
        when (number) {
            0, 2 -> title = text.filter { it >= ' ' }.take(200)
            10, 12 -> if (text == "?") answer("\u001b]$number;${colour(textColour)}\u001b\\")
            11 -> if (text == "?") answer("\u001b]11;${colour(groundColour)}\u001b\\")
        }
    }

    // --- colours --------------------------------------------------------------------------------------------

    private fun look() {
        var k = 0
        while (k < count) {
            val n = maxOf(numbers[k], 0)
            // what is attached with colons belongs to this one
            var end = k + 1
            while (end < count && attached[end]) end++
            when (n) {
                0 -> style = Style.PLAIN
                1 -> style = style or Style.BOLD
                2 -> style = style or Style.FAINT
                3 -> style = style or Style.ITALIC
                4 -> style = if (end > k + 1 && numbers[k + 1] == 0) style and Style.UNDERLINE.inv() else style or Style.UNDERLINE
                21 -> style = style or Style.UNDERLINE
                7 -> style = style or Style.INVERSE
                8 -> style = style or Style.HIDDEN
                9 -> style = style or Style.STRIKE
                22 -> style = style and (Style.BOLD or Style.FAINT).inv()
                23 -> style = style and Style.ITALIC.inv()
                24 -> style = style and Style.UNDERLINE.inv()
                27 -> style = style and Style.INVERSE.inv()
                28 -> style = style and Style.HIDDEN.inv()
                29 -> style = style and Style.STRIKE.inv()
                in 30..37 -> style = Style.withText(style, n - 30 + 1)
                39 -> style = Style.withText(style, 0)
                in 40..47 -> style = Style.withGround(style, n - 40 + 1)
                49 -> style = Style.withGround(style, 0)
                in 90..97 -> style = Style.withText(style, n - 90 + 9)
                in 100..107 -> style = Style.withGround(style, n - 100 + 9)
                38, 48, 58 -> {
                    var colour = -1
                    if (end > k + 1) {
                        // 38:5:n, 38:2:r:g:b, 38:2:space:r:g:b
                        if (numbers[k + 1] == 5 && end > k + 2) colour = numbered(numbers[k + 2])
                        else if (numbers[k + 1] == 2 && end >= k + 5) colour = mixed(end - 3)
                    } else if (k + 2 < count && numbers[k + 1] == 5) {
                        colour = numbered(numbers[k + 2])
                        end = k + 3
                    } else if (k + 4 < count && numbers[k + 1] == 2) {
                        colour = mixed(k + 2)
                        end = k + 5
                    }
                    if (colour >= 0 && n == 38) style = Style.withText(style, colour)
                    if (colour >= 0 && n == 48) style = Style.withGround(style, colour)
                }
            }
            k = end
        }
    }

    private fun numbered(n: Int) = maxOf(n, 0).let { if (it > 255) -1 else it + 1 }

    private fun mixed(at: Int): Int {
        fun part(k: Int) = maxOf(numbers[k], 0).coerceAtMost(255)
        return Style.RGB or (part(at) shl 16) or (part(at + 1) shl 8) or part(at + 2)
    }

    // --- writing --------------------------------------------------------------------------------------------

    private fun print(c: Int) {
        val char = if (drawing[shifted] && c in 0x5f..0x7e) FRAMES[c - 0x5f].code else c
        val width = VtLine.width(char)
        if (width == 0) {
            // belongs to the one before
            var at = if (wraps) column else column - 1
            val line = lines[row]
            if (at > 0 && line.text[at] == VtLine.TAIL) at--
            if (at < 0 || line.text[at] == 0) return
            val marks = line.marks ?: HashMap<Int, String>().also { line.marks = it }
            val before = marks[at].orEmpty()
            if (before.length < 16) marks[at] = before + String(Character.toChars(char))
            return
        }
        last = c
        if (width > columns) return
        if (wraps && autoWrap || column + width > columns && autoWrap) {
            if (!wraps) erase(lines[row], column, columns)
            lines[row].goesOn = true
            column = 0
            lineFeed()
        }
        if (column + width > columns) column = columns - width
        if (insert) shiftRight(width)
        val line = lines[row]
        halve(line, column)
        halve(line, column + width)
        line.set(column, char, style)
        if (width == 2) line.set(column + 1, VtLine.TAIL, style)
        if (column + width >= columns) line.goesOn = false
        column += width
        wraps = column >= columns
        if (wraps) column = columns - 1
    }

    /** A wide character that is cut in front of this column disappears. */
    private fun halve(line: VtLine, column: Int) {
        if (column !in 1 until columns || line.text[column] != VtLine.TAIL) return
        line.set(column - 1, 0, line.styles[column - 1])
        line.set(column, 0, line.styles[column])
    }

    private fun shiftRight(many: Int) {
        val line = lines[row]
        halve(line, column)
        halve(line, columns - many)
        line.copy(line, column, columns - many, column + many)
        line.erase(column, column + many, Style.erased(style))
        line.goesOn = false
    }

    private fun erase(line: VtLine, from: Int, to: Int) {
        halve(line, from)
        halve(line, to)
        line.erase(from, to, Style.erased(style))
        if (to == columns) line.goesOn = false
    }

    private fun erase(what: Char, part: Int) {
        val line = lines[row]
        when (part) {
            0 -> {
                if (!wraps) erase(line, column, columns)
                if (what == 'J') for (k in row + 1 until rows) erase(lines[k], 0, columns)
            }
            1 -> {
                erase(line, 0, column + 1)
                if (what == 'J') for (k in 0 until row) erase(lines[k], 0, columns)
            }
            2 -> if (what == 'J') for (each in lines) erase(each, 0, columns) else erase(line, 0, columns)
            3 -> if (what == 'J' && !alternate) {
                past.clear()
                pastList = null
            }
        }
    }

    private fun lineFeed() {
        wraps = false
        if (row == bottom) scrollUp(top, bottom, 1, true) else if (row < rows - 1) row++
    }

    private fun scrollUp(from: Int, to: Int, many: Int, keep: Boolean) {
        repeat(minOf(many, to - from + 1)) {
            val gone = lines.removeAt(from)
            if (keep && from == 0 && !alternate) {
                past.addLast(gone)
                if (past.size > MOST) past.removeFirst()
                pastList = null
                scrolled++
            }
            lines.add(to, VtLine(columns, Style.erased(style)))
        }
        // what goes on somewhere else does not go on any more
        if (!keep && from > 0) lines[from - 1].goesOn = false
    }

    private fun scrollDown(from: Int, to: Int, many: Int) {
        repeat(minOf(many, to - from + 1)) {
            lines.removeAt(to)
            lines.add(from, VtLine(columns, Style.erased(style)))
        }
        if (from > 0) lines[from - 1].goesOn = false
        lines[to].goesOn = false
    }

    private fun tab(many: Int) {
        wraps = false
        repeat(kotlin.math.abs(many).coerceAtMost(columns)) {
            if (many > 0) {
                do column++ while (column < columns - 1 && !tabs[column])
                column = minOf(column, columns - 1)
            } else if (column > 0) do column-- while (column > 0 && !tabs[column])
        }
    }

    private fun go(toRow: Int, toColumn: Int) {
        row = toRow.coerceIn(0, rows - 1)
        column = toColumn.coerceIn(0, columns - 1)
        wraps = false
    }

    /** Counted from the scrolling part, if the program has asked for that. */
    private fun goTo(toRow: Int, toColumn: Int) = if (origin) go((toRow + top).coerceIn(top, bottom), toColumn) else go(toRow, toColumn)

    private fun remember() = Cursor(row, column, style, drawing.copyOf(), shifted, origin)

    private fun restore(cursor: Cursor) {
        style = cursor.style
        drawing = cursor.drawing.copyOf()
        shifted = cursor.shifted
        origin = cursor.origin
        go(cursor.row, cursor.column)
    }

    // --- the mouse ------------------------------------------------------------------------------------------

    /** What the program is to be told about a button of the mouse, 64 and 65 are the wheel. Null if it does not want to know. */
    fun pointed(button: Int, column: Int, row: Int, pressed: Boolean): String? {
        if (mouse == 0) return null
        val x = column.coerceIn(0, columns - 1) + 1
        val y = row.coerceIn(0, rows - 1) + 1
        if (mouseSgr) return "\u001b[<$button;$x;$y${if (pressed) 'M' else 'm'}"
        // the old way ends at column 95, further characters would not be single bytes
        if (x > 95 || y > 95) return null
        return "\u001b[M" + (32 + if (pressed) button else 3).toChar() + (32 + x).toChar() + (32 + y).toChar()
    }

    companion object {
        /** So many lines are kept. */
        const val MOST = 5000
        private const val FRAMES = " ◆▒␉␌␍␊°±␤␋┘┐┌└┼⎺⎻─⎼⎽├┤┴┬│≤≥π≠£·"
    }
}

/** The keys that are no characters. [code] is the number or letter in what a terminal sends for them. */
enum class VtKey(val code: String) {
    UP("A"), DOWN("B"), RIGHT("C"), LEFT("D"), HOME("H"), END("F"), INSERT("2"), DELETE("3"), PAGE_UP("5"), PAGE_DOWN("6"),
    ENTER("\r"), TAB("\t"), ESCAPE("\u001b"), BACKSPACE("\u007f"),
    F1("P"), F2("Q"), F3("R"), F4("S"), F5("15"), F6("17"), F7("18"), F8("19"), F9("20"), F10("21"), F11("23"), F12("24");

    /** What a program gets when it is pressed. */
    fun send(shift: Boolean = false, alt: Boolean = false, ctrl: Boolean = false, applicationCursor: Boolean = false): String {
        val held = 1 + (if (shift) 1 else 0) + (if (alt) 2 else 0) + (if (ctrl) 4 else 0)
        return when (this) {
            ENTER, ESCAPE -> (if (alt) "\u001b" else "") + code
            TAB -> if (shift) "\u001b[Z" else (if (alt) "\u001b" else "") + code
            BACKSPACE -> (if (alt) "\u001b" else "") + if (ctrl) "\b" else code
            UP, DOWN, RIGHT, LEFT, HOME, END -> if (held > 1) "\u001b[1;$held$code" else if (applicationCursor) "\u001bO$code" else "\u001b[$code"
            F1, F2, F3, F4 -> if (held > 1) "\u001b[1;$held$code" else "\u001bO$code"
            else -> if (held > 1) "\u001b[$code;$held~" else "\u001b[$code~"
        }
    }

    companion object {
        /** A character, together with the keys that are being held. */
        fun send(char: Int, alt: Boolean, ctrl: Boolean): String {
            val held = if (!ctrl) char else when (char) {
                in 'a'.code..'z'.code -> char - 0x60
                in '@'.code..'_'.code -> char - 0x40
                ' '.code, '2'.code -> 0
                in '3'.code..'7'.code -> char - '3'.code + 0x1b
                '8'.code, '?'.code -> 0x7f
                '/'.code, '-'.code -> 0x1f
                else -> char
            }
            return (if (alt) "\u001b" else "") + String(Character.toChars(held))
        }
    }
}
