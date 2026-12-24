package net.devemperor.symbolon.ui

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import android.text.InputType
import android.view.ActionMode
import android.view.GestureDetector
import android.view.HapticFeedbackConstants
import android.view.KeyCharacterMap
import android.view.KeyEvent
import android.view.Menu
import android.view.MenuItem
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputMethodManager
import android.widget.OverScroller
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToInt
import net.devemperor.symbolon.R
import net.devemperor.symbolon.core.Style
import net.devemperor.symbolon.core.Vt
import net.devemperor.symbolon.core.VtKey
import net.devemperor.symbolon.core.VtLine

/** Draws a terminal, and is where the keyboard types into. */
@SuppressLint("ViewConstructor")
class TerminalView(context: Context) : View(context) {
    /** Also the lock for its content. */
    var vt: Vt? = null
        set(value) {
            if (field === value) return
            field = value
            scroll = 0f
            seen = value?.let { synchronized(it) { it.scrolled } } ?: 0
            bells = value?.bells ?: 0
            select(null)
            measureCells()
            changed()
        }
    var onType: (String) -> Unit = {}
    var onPaste: (String) -> Unit = {}
    var onSize: (columns: Int, rows: Int) -> Unit = { _, _ -> }
    var onTextSize: (Float) -> Unit = {}

    /** The keys that are being held on the screen, for the next character. */
    var ctrl: () -> Boolean = { false }
    var alt: () -> Boolean = { false }
    var onHoldsUsed: () -> Unit = {}
    var haptics = true

    /** In sp. */
    var textSize = 12f
        set(value) {
            if (field == value) return
            field = value
            measureCells()
            invalidate()
        }

    private val plain = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG or Paint.LINEAR_TEXT_FLAG).apply { typeface = resources.getFont(R.font.hack_regular) }
    private val bold = Paint(plain).apply { typeface = resources.getFont(R.font.hack_bold) }
    /** For what the font of the terminal lacks, such as Chinese. */
    private val foreign = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.DEFAULT }
    private val fill = Paint()
    private var cellWidth = 1f
    private var cellHeight = 1f
    private var baseline = 0f
    private var columns = 0
    private var rows = 0
    private val side = (4 * resources.displayMetrics.density).roundToInt().toFloat()

    // --- size -----------------------------------------------------------------------------------------------

    private fun measureCells() {
        val pixels = textSize * resources.displayMetrics.scaledDensity
        for (paint in listOf(plain, bold, foreign)) {
            paint.textSize = pixels
            paint.textScaleX = 1f
        }
        // whole pixels, so that frames and coloured areas have no gaps
        val natural = plain.measureText("M")
        cellWidth = maxOf(1, natural.roundToInt()).toFloat()
        plain.textScaleX = cellWidth / natural
        bold.textScaleX = cellWidth / natural
        val metrics = plain.fontMetrics
        cellHeight = maxOf(1f, (metrics.descent - metrics.ascent).toInt().toFloat())
        baseline = -metrics.ascent
        fit()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        fit()
    }

    private fun fit() {
        if (width == 0 || height == 0) return
        val c = ((width - 2 * side) / cellWidth).toInt().coerceIn(4, 500)
        val r = (height / cellHeight).toInt().coerceIn(2, 300)
        val now = vt
        if (c == columns && r == rows && (now == null || now.columns == c && now.rows == r)) return
        columns = c
        rows = r
        select(null)
        onSize(c, r)
    }

    // --- what is seen ---------------------------------------------------------------------------------------

    /** How far up somebody has gone, in lines. */
    private var scroll = 0f
    private var seen = 0L
    private var bells = 0
    private var asked = false

    /** From any thread. */
    fun changed() {
        if (asked) return
        asked = true
        postOnAnimation {
            asked = false
            val vt = vt ?: return@postOnAnimation
            synchronized(vt) {
                // whoever reads further up stays there
                if (scroll > 0) scroll = minOf(scroll + (vt.scrolled - seen), vt.pastSize.toFloat())
                seen = vt.scrolled
                if (bells != vt.bells) {
                    bells = vt.bells
                    if (haptics) performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                }
            }
            invalidate()
        }
    }

    override fun onDraw(canvas: Canvas) {
        // what is scrolled looks out at the top and at the bottom
        canvas.clipRect(0, 0, width, height)
        val vt = vt ?: return
        synchronized(vt) {
            val whole = ceil(scroll).toInt().coerceAtMost(vt.pastSize)
            val shift = (scroll - whole) * cellHeight
            for (k in 0..vt.rows) {
                val index = k - whole
                if (index < -vt.pastSize || index >= vt.rows) continue
                drawLine(canvas, vt, index, k * cellHeight + shift)
            }
            if (vt.cursorVisible) drawCursor(canvas, vt, (vt.row + whole) * cellHeight + shift)
            drawHandles(canvas, vt, whole, shift)
        }
    }

    private fun drawLine(canvas: Canvas, vt: Vt, index: Int, y: Float) {
        val line = vt.line(index)
        val size = minOf(line.text.size, vt.columns)
        val marked = selection?.columns(index + vt.scrolled, size)
        var from = 0
        while (from < size) {
            val style = line.styles[from]
            val chosen = marked != null && from in marked
            var to = from + 1
            while (to < size && line.styles[to] == style && (marked != null && to in marked) == chosen) to++
            drawCells(canvas, line, from, to, style, chosen, y)
            from = to
        }
    }

    private val run = StringBuilder()

    private fun drawCells(canvas: Canvas, line: VtLine, from: Int, to: Int, style: Long, chosen: Boolean, y: Float) {
        var text = colour(Style.text(style), Palette.TERMINAL_TEXT)
        var ground = colour(Style.ground(style), Palette.TERMINAL_GROUND)
        if (style and Style.INVERSE != 0L) text = ground.also { ground = text }
        if (style and Style.FAINT != 0L) text = mixed(text, ground)
        if (chosen) {
            ground = SELECTED
            text = Palette.TERMINAL_TEXT
        }
        val left = side + from * cellWidth
        val right = side + to * cellWidth
        if (ground != Palette.TERMINAL_GROUND) {
            fill.color = ground
            canvas.drawRect(left, y, right, y + cellHeight, fill)
        }
        if (style and Style.HIDDEN != 0L) return
        val paint = if (style and Style.BOLD != 0L) bold else plain
        paint.color = text
        paint.textSkewX = if (style and Style.ITALIC != 0L) -0.2f else 0f
        var start = from
        run.clear()
        fun draw() {
            if (run.isNotBlank()) canvas.drawText(run, 0, run.length, side + start * cellWidth, y + baseline, paint)
            run.clear()
        }
        for (column in from until to) {
            val char = line.text[column]
            if (char <= 0 || char < 0x2500 && line.marks?.containsKey(column) != true) {
                if (run.isEmpty()) start = column
                run.append(if (char <= 0) ' ' else char.toChar())
                continue
            }
            draw()
            drawSingle(canvas, line, column, char, paint, y)
        }
        draw()
        if (style and (Style.UNDERLINE or Style.STRIKE) != 0L) {
            fill.color = text
            val thick = maxOf(1f, cellHeight / 16)
            if (style and Style.UNDERLINE != 0L) canvas.drawRect(left, y + baseline + thick, right, y + baseline + 2 * thick, fill)
            if (style and Style.STRIKE != 0L) canvas.drawRect(left, y + baseline * 0.66f, right, y + baseline * 0.66f + thick, fill)
        }
    }

    /** Symbols, characters of other writings, and what has accents: each stays in its own place. */
    private fun drawSingle(canvas: Canvas, line: VtLine, column: Int, char: Int, paint: Paint, y: Float) {
        val text = String(Character.toChars(char)) + line.marks?.get(column).orEmpty()
        val x = side + column * cellWidth
        val own = if (paint.hasGlyph(text)) paint else plain.takeIf { it.hasGlyph(text) }
        if (own != null) {
            own.color = paint.color
            canvas.drawText(text, x, y + baseline, own)
            return
        }
        val room = cellWidth * if (column + 1 < line.text.size && line.text[column + 1] == VtLine.TAIL) 2 else 1
        foreign.color = paint.color
        foreign.isFakeBoldText = paint === bold
        foreign.textScaleX = 1f
        val width = foreign.measureText(text)
        if (width > room) foreign.textScaleX = room / width
        canvas.drawText(text, x + maxOf(0f, (room - width) / 2), y + baseline, foreign)
    }

    private fun drawCursor(canvas: Canvas, vt: Vt, y: Float) {
        val x = side + vt.column * cellWidth
        fill.color = Palette.TERMINAL_TEXT
        val thin = maxOf(2f, cellWidth / 6)
        when (vt.cursorShape) {
            3, 4 -> canvas.drawRect(x, y + cellHeight - thin, x + cellWidth, y + cellHeight, fill)
            5, 6 -> canvas.drawRect(x, y, x + thin, y + cellHeight, fill)
            else -> {
                val line = vt.line(vt.row)
                val char = line.text[vt.column]
                val wide = vt.column + 1 < line.text.size && line.text[vt.column + 1] == VtLine.TAIL
                canvas.drawRect(x, y, x + cellWidth * if (wide) 2 else 1, y + cellHeight, fill)
                if (char > 0) {
                    plain.color = Palette.TERMINAL_GROUND
                    plain.textSkewX = 0f
                    drawSingle(canvas, line, vt.column, char, plain, y)
                }
            }
        }
    }

    private fun colour(code: Int, usual: Int) = when {
        code == 0 -> usual
        code and Style.RGB != 0 -> code and 0xffffff or (0xff shl 24)
        else -> COLOURS[code - 1]
    }

    private fun mixed(a: Int, b: Int): Int {
        fun part(shift: Int) = ((a shr shift and 255) * 3 + (b shr shift and 255) * 2) / 5 shl shift
        return part(0) or part(8) or part(16) or (0xff shl 24)
    }

    // --- fingers --------------------------------------------------------------------------------------------

    private val scroller = OverScroller(context)
    private var flung = 0
    /** What has not become a turn of the wheel yet, in lines. */
    private var wheel = 0f
    private var atColumn = 0
    private var atRow = 0

    /** Down is towards older lines. */
    private fun scrollBy(lines: Float) {
        val vt = vt ?: return
        val steps = synchronized(vt) {
            if (vt.mouse == 0 && !vt.alternate) {
                scroll = (scroll + lines).coerceIn(0f, vt.pastSize.toFloat())
                invalidate()
                return
            }
            wheel += lines
            val step = if (vt.mouse != 0) 2 else 1
            val many = (wheel / step).toInt()
            wheel -= many * step
            // programs without a mouse get the arrow keys instead
            val one = vt.pointed(if (many > 0) 64 else 65, atColumn, atRow, true) ?: (if (many > 0) VtKey.UP else VtKey.DOWN).send(applicationCursor = vt.applicationCursor)
            one.repeat(abs(many))
        }
        if (steps.isNotEmpty()) onType(steps)
    }

    override fun computeScroll() {
        if (!scroller.computeScrollOffset()) return
        val y = scroller.currY
        scrollBy((y - flung) / cellHeight)
        flung = y
        postInvalidateOnAnimation()
    }

    private fun place(event: MotionEvent) {
        atColumn = ((event.x - side) / cellWidth).toInt()
        atRow = (event.y / cellHeight).toInt()
    }

    private val gestures = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(event: MotionEvent): Boolean {
            scroller.forceFinished(true)
            place(event)
            wheel = 0f
            return true
        }

        override fun onSingleTapUp(event: MotionEvent): Boolean {
            if (selection != null) {
                select(null)
                return true
            }
            val click = vt?.let { vt -> synchronized(vt) { if (scroll > 0) null else vt.pointed(0, atColumn, atRow, true)?.plus(vt.pointed(0, atColumn, atRow, false)) } }
            if (click != null) onType(click) else showKeyboard()
            return true
        }

        override fun onScroll(first: MotionEvent?, event: MotionEvent, dx: Float, dy: Float): Boolean {
            if (dragged == null && !zoom.isInProgress) scrollBy(-dy / cellHeight)
            return true
        }

        override fun onFling(first: MotionEvent?, event: MotionEvent, vx: Float, vy: Float): Boolean {
            if (dragged != null || abs(vy) < abs(vx)) return true
            flung = 0
            scroller.fling(0, 0, 0, vy.toInt(), 0, 0, Int.MIN_VALUE / 2, Int.MAX_VALUE / 2)
            postInvalidateOnAnimation()
            return true
        }

        override fun onLongPress(event: MotionEvent) {
            if (zoom.isInProgress) return
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            selectWord()
            dragged = 1
            lift = 0f
        }
    })

    private val zoom = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        private var began = 0f

        override fun onScaleBegin(detector: ScaleGestureDetector): Boolean {
            began = textSize
            return true
        }

        override fun onScale(detector: ScaleGestureDetector): Boolean {
            began *= detector.scaleFactor
            textSize = (began * 2).roundToInt().coerceIn(12, 56) / 2f
            return true
        }

        override fun onScaleEnd(detector: ScaleGestureDetector) = onTextSize(textSize)
    }).apply { isQuickScaleEnabled = false }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        zoom.onTouchEvent(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> dragged = handleAt(event)
            MotionEvent.ACTION_MOVE -> if (dragged != null) {
                dragTo(event)
                // the detector would take it for scrolling
                if (selection != null) return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> if (dragged != null) {
                dragged = null
                gestures.onTouchEvent(MotionEvent.obtain(event).apply { action = MotionEvent.ACTION_CANCEL })
                showTools()
                return true
            }
        }
        if (dragged != null && event.actionMasked == MotionEvent.ACTION_DOWN) return true
        return gestures.onTouchEvent(event)
    }

    // --- selecting ------------------------------------------------------------------------------------------

    /** From one place to another one, both included. The lines are counted from the first one that ever was. */
    private data class Selection(val line: Long, val column: Int, val toLine: Long, val toColumn: Int) {
        fun columns(at: Long, size: Int) = if (at !in line..toLine) null else (if (at == line) column else 0)..(if (at == toLine) toColumn else size - 1)
    }

    private var selection: Selection? = null
    /** 0 for the beginning, 1 for the end. */
    private var dragged: Int? = null
    /** How far the finger is below the text: the handles hang under it. */
    private var lift = 0f
    private var tools: ActionMode? = null

    private fun select(new: Selection?) {
        selection = new
        if (new == null) {
            tools?.finish()
            tools = null
        } else tools?.hide(ActionMode.DEFAULT_HIDE_DURATION.toLong())
        invalidate()
    }

    /** The line below the finger, as [Vt.line] counts. */
    private fun lineAt(vt: Vt, y: Float) = ((y / cellHeight) - scroll).let { kotlin.math.floor(it).toInt() }.coerceIn(-vt.pastSize, vt.rows - 1)

    private fun selectWord() {
        val vt = vt ?: return
        synchronized(vt) {
            val index = lineAt(vt, atRow * cellHeight + cellHeight / 2)
            val line = vt.line(index)
            val at = atColumn.coerceIn(0, vt.columns - 1)
            fun word(column: Int) = line.text[column].let { it == VtLine.TAIL || it > 0x20 && (Character.isLetterOrDigit(it) || it in WORD) }
            var from = at
            var to = at
            if (word(at)) {
                while (from > 0 && word(from - 1)) from--
                while (to < vt.columns - 1 && word(to + 1)) to++
            }
            select(Selection(index + vt.scrolled, from, index + vt.scrolled, to))
        }
    }

    private fun handleAt(event: MotionEvent): Int? {
        val selection = selection ?: return null
        val near = 28 * resources.displayMetrics.density
        lift = cellHeight / 2 + 9 * resources.displayMetrics.density
        fun distance(place: Pair<Float, Float>) = kotlin.math.hypot(event.x - place.first, event.y - place.second)
        val vt = vt ?: return null
        val (begin, end) = synchronized(vt) { handles(vt, selection) }
        return listOf(distance(begin), distance(end)).withIndex().minBy { it.value }.takeIf { it.value < near }?.index
    }

    /** Where the round handles are: below the line, at both ends. */
    private fun handles(vt: Vt, selection: Selection): Pair<Pair<Float, Float>, Pair<Float, Float>> {
        val radius = 9 * resources.displayMetrics.density
        fun below(line: Long) = (line - vt.scrolled + scroll + 1) * cellHeight + radius
        return (side + selection.column * cellWidth to below(selection.line)) to (side + (selection.toColumn + 1) * cellWidth to below(selection.toLine))
    }

    private fun drawHandles(canvas: Canvas, vt: Vt, whole: Int, shift: Float) {
        val selection = selection ?: return
        fill.color = Palette.TERMINAL_ACCENT
        fill.isAntiAlias = true
        val radius = 9 * resources.displayMetrics.density
        for ((x, y) in handles(vt, selection).toList()) canvas.drawCircle(x, y, radius, fill)
        fill.isAntiAlias = false
    }

    private fun dragTo(event: MotionEvent) {
        val vt = vt ?: return
        val old = selection ?: return
        synchronized(vt) {
            val line = lineAt(vt, event.y - lift) + vt.scrolled
            val column = ((event.x - side) / cellWidth - if (dragged == 1) 1 else 0).roundToInt().coerceIn(0, vt.columns - 1)
            var new = if (dragged == 0) old.copy(line = line, column = column) else old.copy(toLine = line, toColumn = column)
            if (new.line > new.toLine || new.line == new.toLine && new.column > new.toColumn) {
                // past the other end: from now on it is that one
                new = Selection(new.toLine, new.toColumn, new.line, new.column)
                dragged = 1 - dragged!!
            }
            if (new != old) select(new)
        }
    }

    private fun showTools() {
        if (selection == null) return
        tools?.let {
            it.hide(0)
            it.invalidateContentRect()
            return
        }
        tools = startActionMode(object : ActionMode.Callback2() {
            override fun onCreateActionMode(mode: ActionMode, menu: Menu): Boolean {
                menu.add(0, COPY, 0, R.string.key_copy)
                menu.add(0, PASTE, 1, R.string.key_paste)
                return true
            }

            override fun onPrepareActionMode(mode: ActionMode, menu: Menu) = false

            override fun onActionItemClicked(mode: ActionMode, item: MenuItem): Boolean {
                if (item.itemId == COPY) copy() else paste()
                select(null)
                return true
            }

            override fun onDestroyActionMode(mode: ActionMode) {
                tools = null
                if (selection != null) select(null)
            }

            override fun onGetContentRect(mode: ActionMode, view: View, out: Rect) {
                val vt = vt ?: return
                val selection = selection ?: return
                synchronized(vt) {
                    val (begin, end) = handles(vt, selection)
                    out.set(minOf(begin.first, end.first).toInt(), (begin.second - 2 * cellHeight).toInt().coerceIn(0, height), maxOf(begin.first, end.first).toInt(), end.second.toInt().coerceIn(0, height))
                }
            }
        }, ActionMode.TYPE_FLOATING)
    }

    private val clipboard get() = context.getSystemService(ClipboardManager::class.java)

    private fun copy() {
        val vt = vt ?: return
        val from = selection ?: return
        val text = synchronized(vt) {
            val first = maxOf(from.line - vt.scrolled, -vt.pastSize.toLong()).toInt()
            vt.text(first, from.column, (from.toLine - vt.scrolled).toInt().coerceIn(first, vt.rows - 1), from.toColumn)
        }
        clipboard.setPrimaryClip(ClipData.newPlainText(null, text))
    }

    fun paste() {
        val text = clipboard.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)
        if (!text.isNullOrEmpty()) onPaste(text.toString())
        scroll = 0f
    }

    // --- typing ---------------------------------------------------------------------------------------------

    private val keyboard get() = context.getSystemService(InputMethodManager::class.java)
    private var composing = ""
    private var accent = 0

    init {
        isFocusable = true
        isFocusableInTouchMode = true
        // with a real keyboard, Android would tint the whole terminal
        defaultFocusHighlightEnabled = false
        importantForAutofill = IMPORTANT_FOR_AUTOFILL_NO
        contentDescription = context.getString(R.string.terminal)
    }

    fun showKeyboard() {
        requestFocus()
        keyboard.showSoftInput(this, 0)
    }

    fun hideKeyboard() = keyboard.hideSoftInputFromWindow(windowToken, 0)

    private fun send(text: String) {
        if (text.isEmpty()) return
        if (scroll > 0) {
            scroll = 0f
            invalidate()
        }
        if (selection != null) select(null)
        onType(text)
    }

    private fun type(text: CharSequence) {
        val ctrl = ctrl()
        val alt = alt()
        send(buildString {
            for (char in text.toString().codePoints()) append(if (char == '\n'.code) VtKey.ENTER.send(alt = alt) else VtKey.send(char, alt, ctrl))
        })
        if (ctrl || alt) onHoldsUsed()
    }

    fun press(key: VtKey, shift: Boolean = false, alt: Boolean = this.alt(), ctrl: Boolean = this.ctrl()) {
        send(key.send(shift, alt, ctrl, vt?.applicationCursor == true))
        if (alt() || ctrl()) onHoldsUsed()
    }

    fun typeKey(text: String) = type(text)

    override fun onCheckIsTextEditor() = true

    override fun onCreateInputConnection(info: EditorInfo): InputConnection {
        // every character counts at once, so nothing may be corrected or held back
        info.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        info.imeOptions = EditorInfo.IME_FLAG_NO_FULLSCREEN or EditorInfo.IME_FLAG_NO_EXTRACT_UI or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING or EditorInfo.IME_ACTION_NONE
        composing = ""
        return object : BaseInputConnection(this, false) {
            /** Some keyboards change what they have already typed: only the difference is sent. */
            private fun replace(text: String) {
                val same = composing.commonPrefixWith(text).let { if (it.isNotEmpty() && it.last().isHighSurrogate()) it.dropLast(1) else it }
                val gone = composing.substring(same.length)
                send(VtKey.BACKSPACE.code.repeat(gone.codePointCount(0, gone.length)))
                if (text.length > same.length) type(text.substring(same.length))
            }

            override fun commitText(text: CharSequence, cursor: Int): Boolean {
                replace(text.toString())
                composing = ""
                return true
            }

            override fun setComposingText(text: CharSequence, cursor: Int): Boolean {
                replace(text.toString())
                composing = text.toString()
                return true
            }

            override fun finishComposingText(): Boolean {
                composing = ""
                return true
            }

            override fun deleteSurroundingText(before: Int, after: Int): Boolean {
                repeat(before.coerceAtMost(500)) { press(VtKey.BACKSPACE) }
                repeat(after.coerceAtMost(500)) { press(VtKey.DELETE) }
                return true
            }

            override fun deleteSurroundingTextInCodePoints(before: Int, after: Int) = deleteSurroundingText(before, after)

            override fun performEditorAction(action: Int): Boolean {
                press(VtKey.ENTER)
                return true
            }

            override fun performContextMenuAction(id: Int): Boolean {
                if (id == android.R.id.paste) this@TerminalView.paste()
                return true
            }
        }
    }

    override fun onKeyPreIme(code: Int, event: KeyEvent): Boolean {
        // Escape of a real keyboard would only close the keyboard on the screen
        if (code == KeyEvent.KEYCODE_ESCAPE && event.action == KeyEvent.ACTION_DOWN) {
            press(VtKey.ESCAPE)
            return true
        }
        return super.onKeyPreIme(code, event)
    }

    override fun onKeyDown(code: Int, event: KeyEvent): Boolean {
        val key = KEYS[code]
        if (key != null) {
            if (event.isShiftPressed && (key == VtKey.PAGE_UP || key == VtKey.PAGE_DOWN) && vt?.alternate == false) scrollBy(if (key == VtKey.PAGE_UP) rows - 1f else 1f - rows)
            else press(key, event.isShiftPressed, event.isAltPressed || alt(), event.isCtrlPressed || ctrl())
            return true
        }
        if (event.isCtrlPressed && event.isShiftPressed && code == KeyEvent.KEYCODE_V) {
            paste()
            return true
        }
        // the right Alt key makes further characters, the left one is for the program
        val left = event.metaState and KeyEvent.META_ALT_LEFT_ON != 0
        var char = event.getUnicodeChar(event.metaState and (KeyEvent.META_CTRL_MASK or if (left) KeyEvent.META_ALT_MASK else 0).inv())
        if (char == 0) return super.onKeyDown(code, event)
        if (char and KeyCharacterMap.COMBINING_ACCENT != 0) {
            accent = char and KeyCharacterMap.COMBINING_ACCENT_MASK
            return true
        }
        if (accent != 0) {
            KeyCharacterMap.getDeadChar(accent, char).let { if (it != 0) char = it }
            accent = 0
        }
        send(VtKey.send(char, left || alt(), event.isCtrlPressed || ctrl()))
        if (alt() || ctrl()) onHoldsUsed()
        return true
    }

    override fun onDetachedFromWindow() {
        tools?.finish()
        hideKeyboard()
        super.onDetachedFromWindow()
    }

    private companion object {
        const val COPY = 1
        const val PASTE = 2
        const val SELECTED = 0xff6e2429.toInt()

        /** Belongs to a word as well: paths, addresses, options. */
        val WORD = "_-./~+@:%=".map { it.code }.toSet()

        /** The sixteen named ones, bright enough for the dark ground, then the cube and the greys. */
        val COLOURS = intArrayOf(
            0xff3b353e.toInt(), 0xffe5595e.toInt(), 0xff6cc07a.toInt(), 0xffdcb25a.toInt(), 0xff6ba3ee.toInt(), 0xffc785e0.toInt(), 0xff56bcc4.toInt(), 0xffd6d1d7.toInt(),
            0xff827b85.toInt(), 0xffff8286.toInt(), 0xff93dc9d.toInt(), 0xfff2d183.toInt(), 0xff97c1ff.toInt(), 0xffe0aaf3.toInt(), 0xff85dce2.toInt(), 0xffffffff.toInt(),
        ) + IntArray(216) { n ->
            fun step(k: Int) = if (k == 0) 0 else 55 + 40 * k
            (0xff shl 24) or (step(n / 36) shl 16) or (step(n / 6 % 6) shl 8) or step(n % 6)
        } + IntArray(24) { n -> (8 + 10 * n).let { (0xff shl 24) or (it shl 16) or (it shl 8) or it } }

        val KEYS = mapOf(
            KeyEvent.KEYCODE_DPAD_UP to VtKey.UP, KeyEvent.KEYCODE_DPAD_DOWN to VtKey.DOWN, KeyEvent.KEYCODE_DPAD_LEFT to VtKey.LEFT, KeyEvent.KEYCODE_DPAD_RIGHT to VtKey.RIGHT,
            KeyEvent.KEYCODE_MOVE_HOME to VtKey.HOME, KeyEvent.KEYCODE_MOVE_END to VtKey.END, KeyEvent.KEYCODE_PAGE_UP to VtKey.PAGE_UP, KeyEvent.KEYCODE_PAGE_DOWN to VtKey.PAGE_DOWN,
            KeyEvent.KEYCODE_INSERT to VtKey.INSERT, KeyEvent.KEYCODE_FORWARD_DEL to VtKey.DELETE, KeyEvent.KEYCODE_DEL to VtKey.BACKSPACE, KeyEvent.KEYCODE_TAB to VtKey.TAB,
            KeyEvent.KEYCODE_ENTER to VtKey.ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER to VtKey.ENTER, KeyEvent.KEYCODE_ESCAPE to VtKey.ESCAPE,
        ) + VtKey.entries.filter { it >= VtKey.F1 }.associateBy { KeyEvent.KEYCODE_F1 + (it.ordinal - VtKey.F1.ordinal) }
    }
}
