package net.devemperor.symbolon.ui

import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.io.ByteArrayOutputStream
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.devemperor.symbolon.AppModel
import net.devemperor.symbolon.PcLink
import net.devemperor.symbolon.R
import net.devemperor.symbolon.UiState
import net.devemperor.symbolon.core.Scan

/** One page of a scan: a photo in the cache, the corners of the sheet in it, and how it shall look. */
private data class ScanPage(val file: String, val corners: List<Float>, val look: Look = Look.CLEAR, val turns: Int = 0) {
    enum class Look(val title: Int) { PHOTO(R.string.scan_photo), CLEAR(R.string.scan_clear), BLACK(R.string.scan_black) }

    fun pack() = listOf(file, corners.joinToString(","), look.name, turns).joinToString("|")

    companion object {
        fun unpack(text: String) = text.split('|').let { (file, corners, look, turns) -> ScanPage(file, corners.split(',').map(String::toFloat), Look.valueOf(look), turns.toInt()) }
    }
}

/** The photo upright, at most [most] pixels long. */
private fun photo(file: String, most: Int): Bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(File(file))) { decoder, info, _ ->
    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
    val scale = most.toFloat() / maxOf(info.size.width, info.size.height)
    if (scale < 1) decoder.setTargetSize((info.size.width * scale).roundToInt().coerceAtLeast(1), (info.size.height * scale).roundToInt().coerceAtLeast(1))
}

private val WHOLE = listOf(0.04f, 0.04f, 0.96f, 0.04f, 0.96f, 0.96f, 0.04f, 0.96f)

private fun begin(file: String): ScanPage {
    val small = photo(file, 240)
    val pixels = IntArray(small.width * small.height)
    small.getPixels(pixels, 0, small.width, 0, 0, small.width, small.height)
    for (i in pixels.indices) pixels[i] = Scan.light(pixels[i])
    val found = Scan.findPage(pixels, small.width, small.height) ?: return ScanPage(file, WHOLE)
    // a little less, so that nothing of the table is left at the edges
    val middle = FloatArray(2) { axis -> (0..3).sumOf { found[2 * it + axis].toDouble() }.toFloat() / 4 }
    return ScanPage(file, found.mapIndexed { i, it -> it + (middle[i % 2] - it) * 0.012f })
}

/** The sheet itself: cut out, straightened, cleaned and turned. */
private fun sheet(page: ScanPage, most: Int): Bitmap {
    // the sheet is only a part of the photo
    val photo = photo(page.file, most * 3 / 2)
    val corners = FloatArray(8) { page.corners[it] * if (it % 2 == 0) photo.width else photo.height }
    val (width, height) = Scan.sheet(corners, most, photo.width, photo.height)
    val straight = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    val matrix = android.graphics.Matrix().apply { setPolyToPoly(corners, 0, floatArrayOf(0f, 0f, width.toFloat(), 0f, width.toFloat(), height.toFloat(), 0f, height.toFloat()), 0, 4) }
    android.graphics.Canvas(straight).drawBitmap(photo, matrix, android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG or android.graphics.Paint.ANTI_ALIAS_FLAG))
    if (page.look != ScanPage.Look.PHOTO) {
        val pixels = IntArray(width * height)
        straight.getPixels(pixels, 0, width, 0, 0, width, height)
        Scan.clear(pixels, width, height, page.look == ScanPage.Look.BLACK)
        straight.setPixels(pixels, 0, width, 0, 0, width, height)
    }
    if (page.turns == 0) return straight
    return Bitmap.createBitmap(straight, 0, 0, width, height, android.graphics.Matrix().apply { setRotate(90f * page.turns) }, true)
}

/** Paper becomes a file on the PC. */
@Composable
fun ScanScreen(model: AppModel, state: UiState) {
    val links by model.hub.links.collectAsStateWithLifecycle()
    val link = links.find { it.id == state.pc?.id } ?: return
    val context = LocalContext.current
    var packed by rememberSaveable { mutableStateOf(emptyList<String>()) }
    val pages = remember(packed) { packed.map(ScanPage::unpack) }
    var at by rememberSaveable { mutableIntStateOf(0) }
    /** The photo that comes takes the place of the one that is shown. */
    var instead by rememberSaveable { mutableStateOf(false) }
    var crop by rememberSaveable { mutableStateOf(false) }
    var asDocument by rememberSaveable { mutableStateOf(true) }
    var begun by rememberSaveable { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var leaving by remember { mutableStateOf(false) }

    fun put(index: Int, page: ScanPage) { packed = packed.toMutableList().also { if (index < it.size) it[index] = page.pack() else it += page.pack() } }
    fun arrived(file: File) {
        model.hub.scope.launch(Dispatchers.Default) {
            val page = runCatching { begin(file.path) }.getOrNull()
            withContext(Dispatchers.Main) {
                if (page == null) return@withContext
                val index = if (instead && at < packed.size) at else packed.size
                put(index, page)
                at = index
                crop = true
            }
        }
    }
    val camera = rememberCamera { arrived(it) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri: Uri? ->
        if (uri != null) model.hub.scope.launch(Dispatchers.IO) {
            val file = photoFile(context, "Choice")
            // nothing arrives if the picture is only on a server that cannot be reached
            if (runCatching { context.contentResolver.openInputStream(uri)!!.use { input -> file.outputStream().use(input::copyTo) } }.isSuccess) withContext(Dispatchers.Main) { arrived(file) }
        }
    }
    fun choose() { runCatching { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) } }
    LaunchedEffect(Unit) {
        if (!begun) camera()
        begun = true
    }
    fun leave() { if (pages.isEmpty()) model.back() else leaving = true }
    BackHandler { if (crop) crop = false else leave() }
    if (leaving) Question(stringResource(R.string.scan_leave), null, stringResource(R.string.scan_leave_yes), { leaving = false }) { model.back() }

    fun send() {
        busy = true
        model.hub.scope.launch(Dispatchers.Default) {
            val folder = File(context.cacheDir, "photos").apply { mkdirs() }
            val name = "Scan_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.ROOT).format(Date())
            val files = runCatching {
                val sheets = pages.map { page ->
                    val picture = sheet(page, 2400)
                    val quality = if (page.look == ScanPage.Look.PHOTO) 88 else 80
                    Scan.Sheet(ByteArrayOutputStream().also { picture.compress(Bitmap.CompressFormat.JPEG, quality, it) }.toByteArray(), picture.width, picture.height)
                }
                if (asDocument) listOf(File(folder, "$name.pdf").apply { writeBytes(Scan.pdf(sheets)) })
                else sheets.mapIndexed { i, it -> File(folder, if (sheets.size == 1) "$name.jpg" else "${name}_${i + 1}.jpg").apply { writeBytes(it.jpeg) } }
            }.getOrDefault(emptyList())
            model.hub.sharing.sendOwn(link, files)
            withContext(Dispatchers.Main) { model.back() }
        }
    }

    val page = pages.getOrNull(at)
    Column(Modifier.fillMaxSize().safeDrawingPadding()) {
        TitleBar(stringResource(if (crop && page != null) R.string.scan_crop else R.string.scan), { if (crop) crop = false else leave() }) {
            if (page != null && !crop) {
                IconAction(R.drawable.ic_camera, stringResource(R.string.scan_again)) { instead = true; camera() }
                IconAction(R.drawable.ic_trash, stringResource(R.string.scan_remove)) {
                    packed = packed.filterIndexed { i, _ -> i != at }
                    at = (at - 1).coerceAtLeast(0)
                }
            }
        }
        if (page == null) {
            Box(Modifier.fillMaxSize().padding(24.dp), Alignment.Center) {
                Empty(R.drawable.ic_scan, stringResource(R.string.scan_empty), stringResource(R.string.scan_empty_more)) {
                    Column(Modifier.padding(top = 10.dp).widthIn(max = 280.dp), Arrangement.spacedBy(8.dp), Alignment.CenterHorizontally) {
                        MainButton(stringResource(R.string.scan_open_camera), Modifier.fillMaxWidth(), R.drawable.ic_camera) { instead = false; camera() }
                        WordButton(stringResource(R.string.scan_choose), icon = R.drawable.ic_photos) { instead = false; choose() }
                    }
                }
            }
            return@Column
        }
        val tools: @Composable ColumnScope.() -> Unit = {
            if (crop) {
                Hint(stringResource(R.string.scan_crop_more), Modifier.fillMaxWidth().padding(bottom = 10.dp), align = androidx.compose.ui.text.style.TextAlign.Center)
                Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
                    QuietButton(stringResource(R.string.scan_whole), Modifier.weight(1f)) { put(at, page.copy(corners = listOf(0f, 0f, 1f, 0f, 1f, 1f, 0f, 1f))) }
                    MainButton(stringResource(R.string.scan_crop_done), Modifier.weight(1f)) { crop = false }
                }
            } else {
                Joined(ScanPage.Look.entries.map { Triple(it, stringResource(it.title), null) }, page.look, Modifier.fillMaxWidth(), colours.card) { put(at, page.copy(look = it)) }
                Pages(pages, at, { at = it }, { instead = false; camera() }) { instead = false; choose() }
                if (pages.size > 1 || !asDocument) Joined(
                    listOf(Triple(true, stringResource(R.string.scan_document), R.drawable.ic_file), Triple(false, stringResource(R.string.scan_pictures), R.drawable.ic_image)), asDocument, Modifier.fillMaxWidth().padding(bottom = 10.dp), colours.card,
                ) { asDocument = it } else Row(Modifier.fillMaxWidth(), Arrangement.Center) { WordButton(stringResource(R.string.scan_as_picture)) { asDocument = false } }
                MainButton(stringResource(if (busy) R.string.scan_sending else R.string.scan_send, link.pc.name), Modifier.fillMaxWidth(), R.drawable.ic_send, enabled = !busy && state.link == net.devemperor.symbolon.net.LinkState.CONNECTED) { send() }
            }
        }
        val stage: @Composable (Modifier) -> Unit = { modifier ->
            Box(modifier, Alignment.Center) {
                if (crop) Crop(page) { put(at, page.copy(corners = it)) }
                else Result(page, { crop = true }) { put(at, page.copy(turns = (page.turns + 1) % 4)) }
            }
        }
        if (isLandscape()) Row(Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 8.dp), Arrangement.spacedBy(18.dp)) {
            stage(Modifier.weight(1.2f).fillMaxHeight())
            Column(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()), Arrangement.Center, content = tools)
        } else {
            stage(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp))
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 14.dp), content = tools)
        }
    }
}

/** The finished sheet as it will arrive. */
@Composable
private fun Result(page: ScanPage, crop: () -> Unit, turn: () -> Unit) {
    val picture by produceState<Bitmap?>(null, page) { value = withContext(Dispatchers.Default) { runCatching { sheet(page, 1300) }.getOrNull() } }
    val shown = picture
    Box(Modifier.fillMaxSize(), Alignment.Center) {
        if (shown != null) Image(shown.asImageBitmap(), stringResource(R.string.scan_page), Modifier.fillMaxSize().padding(bottom = 56.dp), contentScale = ContentScale.Fit)
        else Hint(stringResource(R.string.scan_works))
        Row(Modifier.align(Alignment.BottomCenter), Arrangement.spacedBy(8.dp)) {
            WordButton(stringResource(R.string.scan_crop), icon = R.drawable.ic_crop, onClick = crop)
            WordButton(stringResource(R.string.scan_turn), icon = R.drawable.ic_rotate, onClick = turn)
        }
    }
}

/** All pages in small, and the ways to one more. */
@Composable
private fun Pages(pages: List<ScanPage>, at: Int, choose: (Int) -> Unit, take: () -> Unit, pick: () -> Unit) = Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 12.dp), Arrangement.spacedBy(8.dp)) {
    pages.forEachIndexed { index, page ->
        val small by produceState<Bitmap?>(null, page) { value = withContext(Dispatchers.Default) { runCatching { sheet(page, 480) }.getOrNull() } }
        val name = stringResource(R.string.scan_page_number, index + 1)
        Box(
            Modifier.size(52.dp, 70.dp).press(RoundedCornerShape(10.dp)) { choose(index) }.background(colours.card).then(if (index == at) Modifier.border(2.5.dp, colours.accent, RoundedCornerShape(10.dp)) else Modifier)
                .padding(5.dp).semantics { contentDescription = name },
            Alignment.Center,
        ) { small?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize().clip(RoundedCornerShape(5.dp)), contentScale = ContentScale.Fit) } }
    }
    for ((icon, what, act) in listOf(Triple(R.drawable.ic_plus, R.string.scan_add, take), Triple(R.drawable.ic_photos, R.string.scan_add_photo, pick))) Named(stringResource(what)) {
        val first = act === take
        Box(Modifier.size(52.dp, 70.dp).press(RoundedCornerShape(10.dp), onClick = act).background(if (first) colours.soft else colours.card), Alignment.Center) {
            Ic(icon, stringResource(what), tint = if (first) colours.accent else colours.dim)
        }
    }
}

/** The photo with four corners that can be dragged. What lies under the finger is shown larger beside it. */
@Composable
private fun Crop(page: ScanPage, change: (List<Float>) -> Unit) = BoxWithConstraints(Modifier.fillMaxSize(), Alignment.Center) {
    val picture by produceState<Bitmap?>(null, page.file) { value = withContext(Dispatchers.IO) { runCatching { photo(page.file, 1600) }.getOrNull() } }
    val shown = remember(picture) { picture?.asImageBitmap() } ?: return@BoxWithConstraints Hint(stringResource(R.string.scan_works))
    var corners by remember(page.corners) { mutableStateOf(page.corners) }
    var held by remember { mutableIntStateOf(-1) }
    val latest by rememberUpdatedState(change)
    val scale = minOf(constraints.maxWidth.toFloat() / shown.width, constraints.maxHeight.toFloat() / shown.height)
    val density = androidx.compose.ui.platform.LocalDensity.current
    val (wide, high) = with(density) { (shown.width * scale).toDp() to (shown.height * scale).toDp() }
    val accent = colours.accent
    val name = stringResource(R.string.scan_corners)
    Canvas(Modifier.width(wide).height(high).semantics { contentDescription = name }.pointerInput(shown) {
        awaitEachGesture {
            val down = awaitFirstDown()
            fun place(i: Int) = Offset(corners[2 * i] * size.width, corners[2 * i + 1] * size.height)
            // the nearest corner follows the finger, but it does not jump to it
            val index = (0..3).minBy { (place(it) - down.position).getDistance() }
            if ((place(index) - down.position).getDistance() > 64.dp.toPx()) return@awaitEachGesture
            down.consume()
            held = index
            val away = place(index) - down.position
            drag(down.id) { moved ->
                moved.consume()
                val to = moved.position + away
                val next = corners.toMutableList()
                next[2 * index] = (to.x / size.width).coerceIn(0f, 1f)
                next[2 * index + 1] = (to.y / size.height).coerceIn(0f, 1f)
                if (Scan.convex(next.toFloatArray())) corners = next
            }
            held = -1
            latest(corners)
        }
    }) {
        drawImage(shown, dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()))
        val points = List(4) { Offset(corners[2 * it] * size.width, corners[2 * it + 1] * size.height) }
        val sheet = Path().apply {
            moveTo(points[0].x, points[0].y)
            for (i in 1..3) lineTo(points[i].x, points[i].y)
            close()
        }
        drawPath(Path().apply { addRect(Rect(Offset.Zero, size)); addPath(sheet); fillType = PathFillType.EvenOdd }, Color.Black.copy(alpha = 0.5f))
        drawPath(sheet, Color.White, style = Stroke(5.dp.toPx()))
        drawPath(sheet, accent, style = Stroke(2.5.dp.toPx()))
        points.forEachIndexed { i, it ->
            if (i == held) return@forEachIndexed
            drawCircle(Color.White, 13.dp.toPx(), it)
            drawCircle(accent, 9.5.dp.toPx(), it)
        }
        if (held < 0) return@Canvas
        // the glass is on the other side of the finger
        val point = points[held]
        val radius = 58.dp.toPx()
        val middle = Offset(if (point.x < size.width / 2) size.width - radius - 8.dp.toPx() else radius + 8.dp.toPx(), if (hypot(point.x - size.width / 2, point.y) < radius * 2.4f && point.y < radius * 2.4f) size.height - radius - 8.dp.toPx() else radius + 8.dp.toPx())
        val part = radius / 2.4f / scale  // of the photo
        clipPath(Path().apply { addOval(Rect(middle, radius)) }) {
            drawRect(Color.Black, middle - Offset(radius, radius), Size(2 * radius, 2 * radius))
            drawImage(
                shown, IntOffset((corners[2 * held] * shown.width - part).roundToInt(), (corners[2 * held + 1] * shown.height - part).roundToInt()), IntSize((2 * part).roundToInt(), (2 * part).roundToInt()),
                IntOffset((middle.x - radius).roundToInt(), (middle.y - radius).roundToInt()), IntSize((2 * radius).roundToInt(), (2 * radius).roundToInt()),
            )
            for (i in listOf((held + 1) % 4, (held + 3) % 4)) drawLine(accent, middle, middle + (points[i] - point) * 2.4f, 2.5.dp.toPx())
        }
        drawCircle(Color.White, radius, middle, style = Stroke(3.dp.toPx()))
    }
}
