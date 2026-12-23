package net.devemperor.symbolon.ui

import android.annotation.SuppressLint
import android.content.Context
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.util.TypedValue
import android.view.KeyEvent
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputConnectionWrapper
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardBackspace
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.KeyboardHide
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.outlined.KeyboardReturn
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.core.content.getSystemService
import kotlinx.coroutines.delay
import net.devemperor.symbolon.AppModel
import net.devemperor.symbolon.Hold
import net.devemperor.symbolon.Keys
import net.devemperor.symbolon.R
import net.devemperor.symbolon.UiState

/** The keys a phone keyboard lacks, the text field, and below both the phone's own keyboard. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun KeyboardPanel(model: AppModel, state: UiState) {
    // swiped away with the back gesture: then this panel goes as well
    val visible = WindowInsets.isImeVisible
    var wasVisible by remember { mutableStateOf(false) }
    val focused = LocalWindowInfo.current.isWindowFocused
    LaunchedEffect(visible, focused) {
        // Android puts it away when another app comes to the front, and the panel stays for later
        if (!focused) wasVisible = false
        else if (visible) wasVisible = true
        else if (wasVisible) {
            // while the phone is being turned, its keyboard is gone for a moment
            delay(400)
            model.setKeyboard(false)
        }
    }
    var functions by remember { mutableStateOf(false) }
    val close = LocalSoftwareKeyboardController.current

    Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        val special = @Composable {
            for ((code, name) in listOf(Keys.CTRL to R.string.key_ctrl, Keys.ALT to R.string.key_alt, Keys.SHIFT to R.string.key_shift, Keys.META to R.string.key_meta)) {
                HoldKey(stringResource(name), state.holds[code] ?: Hold.OFF) { model.tapHold(code) }
            }
            PressKey(model, Keys.ESC, stringResource(R.string.key_esc))
            PressKey(model, Keys.TAB, stringResource(R.string.key_tab))
            PressKey(model, Keys.DELETE, stringResource(R.string.key_delete))
            Chip(stringResource(R.string.key_copy)) { model.shortcut(Keys.CTRL, "c") }
            Chip(stringResource(R.string.key_paste)) { model.shortcut(Keys.CTRL, "v") }
            Chip(stringResource(R.string.key_undo)) { model.shortcut(Keys.CTRL, "z") }
        }
        val moving = @Composable {
            if (functions) {
                Chip(stringResource(R.string.key_function), active = true) { functions = false }
                for (number in 1..12) PressKey(model, Keys.function(number), "F$number")
            } else {
                PressKey(model, Keys.LEFT, stringResource(R.string.key_left), Icons.AutoMirrored.Outlined.KeyboardArrowLeft)
                PressKey(model, Keys.RIGHT, stringResource(R.string.key_right), Icons.AutoMirrored.Outlined.KeyboardArrowRight)
                PressKey(model, Keys.UP, stringResource(R.string.key_up), Icons.Outlined.KeyboardArrowUp)
                PressKey(model, Keys.DOWN, stringResource(R.string.key_down), Icons.Outlined.KeyboardArrowDown)
                PressKey(model, Keys.HOME, stringResource(R.string.key_home))
                PressKey(model, Keys.END, stringResource(R.string.key_end))
                PressKey(model, Keys.PAGE_UP, stringResource(R.string.key_page_up))
                PressKey(model, Keys.PAGE_DOWN, stringResource(R.string.key_page_down))
                Chip(stringResource(R.string.key_function)) { functions = true }
            }
        }
        if (isLandscape()) {
            KeyRow {
                moving()
                special()
            }
        } else {
            KeyRow { special() }
            KeyRow { moving() }
        }
        Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f).height(46.dp).clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.surfaceVariant)) {
                val hint = stringResource(R.string.type_hint)
                AndroidView(
                    factory = { context -> TypeField(context, model).also { it.hint = hint } },
                    update = { it.round(state.typingRound) },
                    modifier = Modifier.fillMaxWidth().height(46.dp),
                )
            }
            IconButton(onClick = {
                close?.hide()
                model.setKeyboard(false)
            }) {
                Icon(Icons.Outlined.KeyboardHide, stringResource(R.string.keyboard_hide), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun KeyRow(content: @Composable () -> Unit) = Row(
    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp),
    horizontalArrangement = Arrangement.spacedBy(6.dp),
) { content() }

/** Held as long as the finger is on it; the PC repeats it by itself, like a real key. */
@Composable
private fun PressKey(model: AppModel, code: Int, name: String, icon: ImageVector? = null) {
    var down by remember { mutableStateOf(false) }
    val currentCode by rememberUpdatedState(code)
    KeyShape(
        active = down,
        modifier = Modifier
            .semantics {
                contentDescription = name
                role = Role.Button
                onClick { model.press(code); true }
            }
            .pointerInput(Unit) {
                detectTapGestures(onPress = {
                    // the row can be scrolled: a swipe across a key must not press it
                    val pressed = currentCode
                    val quick = kotlinx.coroutines.withTimeoutOrNull(90) { tryAwaitRelease() }
                    when (quick) {
                        true -> model.press(pressed)
                        false -> {}
                        null -> {
                            down = true
                            model.key(pressed, true)
                            tryAwaitRelease()
                            model.key(pressed, false)
                            down = false
                        }
                    }
                })
            },
    ) {
        if (icon != null) Icon(icon, null, Modifier.size(22.dp)) else Text(name, fontSize = 14.sp, maxLines = 1)
    }
}

@Composable
private fun HoldKey(name: String, hold: Hold, onClick: () -> Unit) = Chip(name, hold != Hold.OFF, locked = hold == Hold.LOCKED, onClick = onClick)

@Composable
private fun Chip(name: String, active: Boolean = false, locked: Boolean = false, onClick: () -> Unit) {
    val currentClick by rememberUpdatedState(onClick)
    KeyShape(
        active,
        Modifier.semantics {
            contentDescription = name
            role = Role.Button
            onClick { onClick(); true }
        }.pointerInput(Unit) { detectTapGestures { currentClick() } },
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(name, fontSize = 14.sp, maxLines = 1)
            if (locked) Box(Modifier.padding(top = 2.dp).size(width = 14.dp, height = 2.dp).background(MaterialTheme.colorScheme.onPrimaryContainer))
        }
    }
}

@Composable
private fun KeyShape(active: Boolean, modifier: Modifier, content: @Composable () -> Unit) {
    val colours = MaterialTheme.colorScheme
    Box(
        Modifier.clip(RoundedCornerShape(12.dp)).background(if (active) colours.primaryContainer else colours.surfaceVariant).then(modifier)
            .defaultMinSize(minWidth = 48.dp).height(44.dp).padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center,
    ) { content() }
}

/**
 * A normal text field, so that swiping, corrections and dictation work as everywhere; the model compares its
 * content with what the PC already has. The invisible character at the beginning is there for Backspace:
 * keyboards do not report it when the field is empty.
 */
@SuppressLint("ViewConstructor", "AppCompatCustomView")
private class TypeField(context: Context, private val model: AppModel) : EditText(context) {
    private var round = -1
    private var changing = false

    init {
        background = null
        maxLines = 1
        isSingleLine = false
        setHorizontallyScrolling(true)
        setTextColor(Palette.TEXT)
        setHintTextColor(Palette.TEXT_FAINT)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
        val side = (14 * resources.displayMetrics.density).toInt()
        setPadding(side, 0, side, 0)
        gravity = android.view.Gravity.CENTER_VERTICAL
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
        // what is typed for the PC, passwords included, is none of the keyboard's business
        imeOptions = EditorInfo.IME_FLAG_NO_EXTRACT_UI or EditorInfo.IME_FLAG_NO_FULLSCREEN or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING or
            EditorInfo.IME_ACTION_NONE
        importantForAutofill = IMPORTANT_FOR_AUTOFILL_NO
        addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(text: Editable) = changed(text)
        })
    }

    private fun changed(text: Editable) {
        if (changing) return
        if (!text.startsWith(MARK)) {
            // Backspace reached the invisible character
            val empty = text.isEmpty()
            changing = true
            text.insert(0, MARK)
            changing = false
            if (empty) model.erasedEmpty(1)
        }
        model.typed(text.toString().replace(MARK, ""))
    }

    fun round(value: Int) {
        if (value == round) return
        round = value
        // later: the keyboard is still in the middle of its own change
        post {
            changing = true
            setText(MARK)
            setSelection(1)
            changing = false
            context.getSystemService<InputMethodManager>()?.restartInput(this)
        }
    }

    /** The hint disappears with the first character, and the invisible one counts: so draw it here. */
    override fun onDraw(canvas: android.graphics.Canvas) {
        super.onDraw(canvas)
        if (text.length <= 1 && !hint.isNullOrEmpty()) {
            val before = paint.color
            paint.color = Palette.TEXT_FAINT
            val fitting = android.text.TextUtils.ellipsize(hint, paint, (width - paddingLeft - paddingRight).toFloat(), android.text.TextUtils.TruncateAt.END)
            canvas.drawText(fitting, 0, fitting.length, scrollX + paddingLeft.toFloat(), baseline.toFloat(), paint)
            paint.color = before
        }
    }

    override fun onSelectionChanged(start: Int, end: Int) {
        super.onSelectionChanged(start, end)
        // never in front of the invisible character
        if (start == 0 && end == 0 && text.isNotEmpty()) setSelection(1)
    }

    override fun onCreateInputConnection(info: EditorInfo): InputConnection? {
        val connection = super.onCreateInputConnection(info) ?: return null
        return object : InputConnectionWrapper(connection, true) {
            override fun sendKeyEvent(event: KeyEvent): Boolean {
                // keyboards that send keys instead of changing the text
                if (event.keyCode == KeyEvent.KEYCODE_DEL && text.length <= 1) {
                    if (event.action == KeyEvent.ACTION_DOWN) model.erasedEmpty(1)
                    return true
                }
                return super.sendKeyEvent(event)
            }
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        showKeyboard()
    }

    /** Back from another app. */
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) showKeyboard()
    }

    private fun showKeyboard() = post {
        requestFocus()
        context.getSystemService<InputMethodManager>()?.showSoftInput(this, 0)
    }

    /** However the panel was closed: without this field, the keyboard of the phone has nothing to type into. */
    override fun onDetachedFromWindow() {
        context.getSystemService<InputMethodManager>()?.hideSoftInputFromWindow(windowToken, 0)
        super.onDetachedFromWindow()
    }

    private companion object {
        const val MARK = "\u200b"
    }
}
