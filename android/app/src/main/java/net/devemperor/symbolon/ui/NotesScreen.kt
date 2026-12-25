package net.devemperor.symbolon.ui

import android.content.Intent
import android.text.format.DateUtils
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import net.devemperor.symbolon.AppModel
import net.devemperor.symbolon.R
import net.devemperor.symbolon.Screen
import net.devemperor.symbolon.features.Note

/** As they lie on the table: the pinned ones first, then the newest. */
fun sorted(notes: Collection<Note>): List<Note> = notes.filterNot { it.gone }.sortedWith(compareByDescending<Note> { it.pinned }.thenByDescending { it.made })

/** Sheets of paper on a table. The same ones lie on the PC. */
@Composable
fun NotesScreen(model: AppModel) {
    val notes = model.hub.notes
    val all by notes.all.collectAsStateWithLifecycle()
    var search by rememberSaveable { mutableStateOf("") }
    var removed by remember { mutableStateOf<String?>(null) }
    val list = remember(all) { sorted(all.values) }
    val shown = remember(list, search) { list.filter { it.text.contains(search.trim(), ignoreCase = true) } }
    // the one that was just deleted, here or on its own page
    LaunchedEffect(all) {
        val last = all.values.filter { it.gone && it.text.isNotBlank() }.maxByOrNull { it.time }
        if (last == null || System.currentTimeMillis() - last.time > 5000) return@LaunchedEffect
        removed = last.id
        delay(5000)
        removed = null
    }
    fun write(id: String?) {
        notes.open = id
        model.show(Screen.NOTE)
    }
    Box(Modifier.fillMaxSize().safeDrawingPadding()) {
        Column(Modifier.fillMaxSize()) {
            TitleBar(stringResource(R.string.notes), model::back)
            if (list.size > 5) Field(search, { search = it }, stringResource(R.string.notes_search), Modifier.widthIn(max = 640.dp).padding(start = 16.dp, end = 16.dp, bottom = 10.dp), R.drawable.ic_search)
            if (list.isEmpty()) Empty(R.drawable.ic_note, stringResource(R.string.notes_none), stringResource(R.string.notes_none_more), Modifier.weight(1f)) {
                MainButton(stringResource(R.string.notes_write), icon = R.drawable.ic_plus) { write(null) }
            } else if (shown.isEmpty()) Empty(R.drawable.ic_search, stringResource(R.string.notes_nothing), modifier = Modifier.weight(1f))
            else LazyVerticalStaggeredGrid(
                StaggeredGridCells.Adaptive(155.dp), Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 96.dp),
                verticalItemSpacing = 8.dp, horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) { items(shown, { it.id }) { note -> Sheet(note, Modifier.animateItem(), { line -> notes.write(note.id, note.ticked(line)) }) { write(note.id) } } }
        }
        if (list.isNotEmpty()) Box(Modifier.align(Alignment.BottomEnd).padding(18.dp)) {
            val name = stringResource(R.string.notes_write)
            Named(name) {
                Box(Modifier.size(60.dp).press(RoundedCornerShape(20.dp)) { write(null) }.background(colours.fill), Alignment.Center) {
                    Ic(R.drawable.ic_plus, name, size = 28.dp, tint = androidx.compose.ui.graphics.Color.White)
                }
            }
        }
        AnimatedVisibility(removed != null, Modifier.align(Alignment.BottomStart).padding(start = 16.dp, end = 94.dp, bottom = 22.dp), fadeIn(), fadeOut()) {
            // the last one, also while it fades
            val id = remember { removed }
            Row(Modifier.background(colours.top, RoundedCornerShape(16.dp)).padding(start = 18.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.note_deleted), Modifier.weight(1f, fill = false), fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                WordButton(stringResource(R.string.undo)) {
                    id?.let(notes::restore)
                    removed = null
                }
            }
        }
    }
}

@Composable
private fun Sheet(note: Note, modifier: Modifier, tick: (Int) -> Unit, onClick: () -> Unit) {
    val hue = Hue.of(note.hue)
    val lines = remember(note.text) { note.lines }
    Column(modifier.fillMaxWidth().press(RoundedCornerShape(18.dp), onClick = onClick).background(colours.penPlate(hue)).padding(14.dp), Arrangement.spacedBy(3.dp)) {
        lines.take(10).forEachIndexed { index, line ->
            if (line.check) Row(
                Modifier.fillMaxWidth().press(RoundedCornerShape(10.dp), role = Role.Checkbox) { tick(index) }.heightIn(min = 40.dp).semantics { toggleableState = ToggleableState(line.done) },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Tick(line.done, hue)
                Text(
                    line.text, Modifier.padding(start = 10.dp), color = if (line.done) colours.dim else colours.text, fontSize = 15.sp, lineHeight = 20.sp,
                    textDecoration = if (line.done) TextDecoration.LineThrough else null, maxLines = 3, overflow = TextOverflow.Ellipsis,
                )
            } else Text(
                line.text, fontSize = 15.sp, lineHeight = 20.sp, maxLines = if (lines.size == 1) 10 else 5, overflow = TextOverflow.Ellipsis,
                // the first line is the title of a longer note
                fontWeight = if (index == 0 && lines.size > 1) FontWeight.SemiBold else null,
            )
        }
        if (lines.size > 10) Hint("…")
        Row(Modifier.padding(top = 6.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            val now = System.currentTimeMillis()
            Text(
                if (now - note.time < DateUtils.MINUTE_IN_MILLIS) stringResource(R.string.just_now)
                else DateUtils.getRelativeTimeSpanString(note.time, now, DateUtils.MINUTE_IN_MILLIS, DateUtils.FORMAT_ABBREV_ALL).toString(),
                Modifier.weight(1f), color = colours.dim, fontSize = 13.sp, maxLines = 1,
            )
            if (note.pinned) Ic(R.drawable.ic_pin, stringResource(R.string.note_pinned), size = 17.dp, tint = colours.accent)
        }
    }
}

@Composable
private fun Tick(on: Boolean, hue: Hue) = Box(
    Modifier.size(21.dp).then(if (on) Modifier.background(colours.pen(hue), RoundedCornerShape(7.dp)) else Modifier.border(1.8.dp, colours.pen(hue), RoundedCornerShape(7.dp))), Alignment.Center,
) { if (on) Ic(R.drawable.ic_check, null, size = 15.dp, tint = colours.penPlate(hue)) }

/** One note, as large as the screen. */
@Composable
fun NoteScreen(model: AppModel) {
    val context = LocalContext.current
    val notes = model.hub.notes
    val all by notes.all.collectAsStateWithLifecycle()
    // it gets an id with the first letter
    var id by rememberSaveable { mutableStateOf(notes.open) }
    val note = id?.let(all::get)
    var colour by rememberSaveable { mutableStateOf(note?.hue.orEmpty()) }
    var value by rememberSaveable(stateSaver = TextFieldValue.Saver) { mutableStateOf(TextFieldValue(note?.text.orEmpty(), TextRange(note?.text?.length ?: 0))) }
    val place = remember { FocusRequester() }
    fun keep() {
        val text = value.text
        val now = id
        when {
            now != null -> if (notes.all.value[now]?.let { !it.gone && it.text != text } == true) notes.write(now, text)
            text.isNotBlank() -> notes.add(text, colour).let {
                id = it
                notes.open = it
            }
        }
    }
    // after a short pause, and in any case when the page is left
    LaunchedEffect(value.text) {
        delay(700)
        keep()
    }
    LifecycleResumeEffect(Unit) { onPauseOrDispose { keep() } }
    LaunchedEffect(Unit) { if (id == null) place.requestFocus() }

    val hue = Hue.of(colour)
    val ground by animateColorAsState(colours.penPlate(hue), label = "ground")
    Column(Modifier.fillMaxSize().background(ground).safeDrawingPadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            IconAction(R.drawable.ic_back, stringResource(R.string.back), tint = colours.text, onClick = model::back)
            Spacer(Modifier.weight(1f))
            if (value.text.isNotBlank()) IconAction(R.drawable.ic_send, stringResource(R.string.share)) {
                val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, value.text)
                model.hub.lock.outing()
                runCatching { context.startActivity(Intent.createChooser(send, null)) }
            }
            if (note != null) {
                IconAction(R.drawable.ic_pin, stringResource(if (note.pinned) R.string.note_unpin else R.string.note_pin), tint = if (note.pinned) colours.accent else colours.dim) {
                    notes.change(note.id) { it.copy(pinned = !it.pinned) }
                }
                IconAction(R.drawable.ic_trash, stringResource(R.string.note_delete)) {
                    keep()
                    notes.remove(note.id)
                    model.back()
                }
            }
        }
        val hint = stringResource(R.string.notes_write)
        // a tap anywhere on the page begins to write
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) { Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
            BasicTextField(
                value, { value = continued(value, it) }, Modifier.widthIn(max = 720.dp).fillMaxWidth().heightIn(min = this@BoxWithConstraints.maxHeight).padding(horizontal = 20.dp, vertical = 8.dp).focusRequester(place).semantics { contentDescription = hint },
                textStyle = LocalTextStyle.current.copy(color = colours.text, fontSize = 18.sp, lineHeight = 27.sp), cursorBrush = SolidColor(colours.pen(hue)),
                keyboardOptions = KeyboardOptions(KeyboardCapitalization.Sentences), visualTransformation = Boxes,
            ) { field ->
                Box {
                    if (value.text.isEmpty()) Text(hint, color = colours.dim, fontSize = 18.sp, lineHeight = 27.sp)
                    field()
                }
            }
        } }
        Row(Modifier.fillMaxWidth().padding(start = 10.dp, end = 8.dp, top = 4.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f)) { for (choice in Hue.entries) {
                val chosen = choice == hue
                val name = stringResource(R.string.note_colour, stringResource(choice.label))
                Box(Modifier.weight(1f, fill = false).widthIn(max = 44.dp).heightIn(min = 48.dp).press(CircleShape, role = Role.RadioButton) {
                    colour = if (choice == Hue.THEME) "" else choice.name.lowercase()
                    id?.let { now -> notes.change(now) { it.copy(hue = colour) } }
                }.padding(horizontal = 3.dp).semantics { contentDescription = name }, Alignment.Center) {
                    Box(Modifier.size(if (chosen) 28.dp else 20.dp).background(colours.pen(choice), CircleShape).then(if (chosen) Modifier.border(3.dp, colours.text, CircleShape) else Modifier))
                }
            } }
            WordButton(stringResource(R.string.note_tick), icon = R.drawable.ic_check) {
                value = toggled(value)
                place.requestFocus()
            }
        }
    }
}

private val Hue.label
    get() = when (this) {
        Hue.THEME -> R.string.hue_theme
        Hue.AMBER -> R.string.hue_amber
        Hue.MOSS -> R.string.hue_moss
        Hue.PETROL -> R.string.hue_petrol
        Hue.BLUE -> R.string.hue_blue
        Hue.VIOLET -> R.string.hue_violet
        Hue.ROSE -> R.string.hue_rose
    }

private const val BOX = "- [ ] "

/** Shows a box instead of "- [ ]". The rest becomes letters without a width, so every place in the text stays the same. */
internal object Boxes : VisualTransformation {
    private val sign = Regex("""^- \[([ xX])]""", RegexOption.MULTILINE)

    override fun filter(text: AnnotatedString): TransformedText {
        val shown = sign.replace(text.text) { (if (it.groupValues[1] == " ") "\u2610" else "\u2713") + "\u200B".repeat(3) + " " }
        return TransformedText(AnnotatedString(shown), OffsetMapping.Identity)
    }
}

/** Enter in a list to tick off begins the next line of it, and in an empty line it ends the list. */
internal fun continued(old: TextFieldValue, new: TextFieldValue): TextFieldValue {
    val at = new.selection.start
    if (new.text.length != old.text.length + 1 || !new.selection.collapsed || at < 1 || new.text[at - 1] != '\n' || new.text.removeRange(at - 1, at) != old.text) return new
    val start = new.text.lastIndexOf('\n', at - 2) + 1
    val line = new.text.substring(start, at - 1)
    if (!Regex("""- \[[ xX]].*""").matches(line)) return new
    return if (line.length <= BOX.length) TextFieldValue(new.text.removeRange(start, at), TextRange(start))
    else TextFieldValue(new.text.replaceRange(at, at, BOX), TextRange(at + BOX.length))
}

/** The line with the cursor becomes one to tick off, or an ordinary one again. */
internal fun toggled(value: TextFieldValue): TextFieldValue {
    val at = value.selection.end
    val start = value.text.lastIndexOf('\n', at - 1) + 1
    val box = Regex("""- \[[ xX]] ?""").matchAt(value.text, start)?.value
    return if (box != null) TextFieldValue(value.text.removeRange(start, start + box.length), TextRange(maxOf(start, at - box.length)))
    else TextFieldValue(value.text.replaceRange(start, start, BOX), TextRange(at + BOX.length))
}
