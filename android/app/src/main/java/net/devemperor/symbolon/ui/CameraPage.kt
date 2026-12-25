package net.devemperor.symbolon.ui

import android.Manifest
import android.annotation.SuppressLint
import android.content.pm.PackageManager
import android.graphics.SurfaceTexture
import android.view.Surface
import android.view.TextureView
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlin.math.ln
import kotlin.math.pow
import net.devemperor.symbolon.AppModel
import net.devemperor.symbolon.Permission
import net.devemperor.symbolon.R
import net.devemperor.symbolon.UiState
import net.devemperor.symbolon.media.CameraCast
import net.devemperor.symbolon.media.CameraState
import net.devemperor.symbolon.media.Cast
import net.devemperor.symbolon.media.MicrophoneCast
import org.json.JSONObject

/** This phone as the camera of the PC: what the PC sees, and what a camera has to be set. It goes on after this page is left. */
@Composable
fun CameraPage(model: AppModel, state: UiState) {
    val links by model.hub.links.collectAsStateWithLifecycle()
    val link = links.find { it.id == state.pc?.id } ?: return
    val casts = model.hub.casts
    val all by casts.all.collectAsStateWithLifecycle()
    val offered by casts.offered.collectAsStateWithLifecycle()
    val cast = all.firstNotNullOfOrNull { cast -> (cast as? CameraCast)?.takeIf { it.pc == link && it.agreed } }
    val sound = all.firstNotNullOfOrNull { cast -> (cast as? MicrophoneCast)?.takeIf { it.pc == link && it.agreed } }
    val cut by casts.cut.collectAsStateWithLifecycle()
    val waits = Cast.Source.CAMERA in offered || (all + cut).any { it is CameraCast && it.pc == link }
    val offer = offering { source -> casts.offer(link, source) }

    // whoever comes here wants the camera. After an end, it only begins again if somebody says so
    var begun by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        if (!begun && cast == null && !waits) offer(Cast.Source.CAMERA)
        begun = true
    }

    SymbolonTheme(Palette.terminal ?: colours) { Surface(Modifier.fillMaxSize(), color = Color.Black) {
        val picture = @Composable { modifier: Modifier ->
            Box(modifier.aspectRatio(16f / 9).clip(RoundedCornerShape(18.dp)).background(Color(0xff1a1919)), Alignment.Center) {
                if (cast != null) Preview(cast)
                else if (waits) CircularProgressIndicator(color = Color.White, strokeWidth = 3.dp)
                else Column(Modifier.padding(16.dp), Arrangement.spacedBy(14.dp), Alignment.CenterHorizontally) {
                    Hint(stringResource(R.string.camera_off), colour = Color.White, align = TextAlign.Center)
                    MainButton(stringResource(R.string.camera_start), icon = R.drawable.ic_webcam) { offer(Cast.Source.CAMERA) }
                }
            }
        }
        val tools = @Composable { modifier: Modifier -> Tools(model, cast, sound, modifier) { offer(Cast.Source.MICROPHONE) } }
        Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                IconAction(R.drawable.ic_back, stringResource(R.string.back), tint = colours.text, onClick = model::back)
                Text(if (cast != null) stringResource(R.string.cast_camera_runs, link.pc.name) else stringResource(R.string.camera_title), Modifier.weight(1f).padding(horizontal = 6.dp).semantics { heading() },
                    fontSize = 18.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (isLandscape()) Row(Modifier.fillMaxSize().padding(start = 12.dp, end = 12.dp, bottom = 10.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
                Box(Modifier.weight(1f).fillMaxHeight(), Alignment.Center) { picture(Modifier) }
                tools(Modifier.width(232.dp))
            } else Column(Modifier.fillMaxSize().padding(horizontal = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.weight(1f).widthIn(max = 720.dp), Alignment.Center) { picture(Modifier.fillMaxWidth()) }
                tools(Modifier.widthIn(max = 480.dp).fillMaxWidth().padding(bottom = 14.dp))
            }
        }
    } }
}

/** Asks for what Android wants to be asked for, and then tells the PC. */
@Composable
fun offering(offer: (Cast.Source) -> Unit): (Cast.Source) -> Unit {
    val context = LocalContext.current
    var wanted by rememberSaveable { mutableStateOf(Cast.Source.CAMERA) }
    val needed = { source: Cast.Source -> if (source == Cast.Source.CAMERA) Manifest.permission.CAMERA else Manifest.permission.RECORD_AUDIO }
    val granted = { source: Cast.Source -> context.checkSelfPermission(needed(source)) == PackageManager.PERMISSION_GRANTED }
    val ask = rememberQuestion { silent -> if (granted(wanted)) offer(wanted) else if (silent) runCatching { context.startActivity(Permission.appPage(context)) } }
    return { source ->
        wanted = source
        if (granted(source)) offer(source) else ask(listOf(needed(source)))
    }
}

@SuppressLint("ClickableViewAccessibility")
@Composable
private fun Preview(cast: CameraCast) {
    val state by cast.state.collectAsStateWithLifecycle()
    val name = stringResource(R.string.camera_title)
    AndroidView(
        factory = { context -> TextureView(context).apply {
            surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                private var surface: Surface? = null
                override fun onSurfaceTextureAvailable(texture: SurfaceTexture, width: Int, height: Int) {
                    surface = Surface(texture).also { cast.showOn(it, width, height) }
                }

                override fun onSurfaceTextureSizeChanged(texture: SurfaceTexture, width: Int, height: Int) = cast.showOn(surface, width, height)
                override fun onSurfaceTextureDestroyed(texture: SurfaceTexture): Boolean {
                    cast.showOn(null)
                    surface?.release()
                    return true
                }

                override fun onSurfaceTextureUpdated(texture: SurfaceTexture) {}
            }
        } },
        // one's own face is known from the mirror. The PC gets it the right way round
        update = { it.scaleX = if (state.front) -1f else 1f },
        modifier = Modifier.fillMaxSize().alpha(if (state.visible) 1f else 0f).semantics { contentDescription = name }.pointerInput(cast) {
            detectTransformGestures { _, _, by, _ -> if (by != 1f) cast.change(JSONObject().put("zoom", (cast.state.value.zoom * by).toDouble())) }
        },
    )
}

@Composable
private fun Tools(model: AppModel, cast: CameraCast?, sound: MicrophoneCast?, modifier: Modifier, offerSound: () -> Unit) = Column(modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(16.dp), Alignment.CenterHorizontally) {
    val state = cast?.state?.collectAsStateWithLifecycle()?.value ?: CameraState()
    val set = { what: String, value: Any -> cast?.change(JSONObject().put(what, value)) }
    val zooms = cast != null && state.most > state.least + 0.05f
    Row(Modifier.fillMaxWidth().alpha(if (zooms) 1f else 0.35f), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
        Ic(R.drawable.ic_zoom)
        // every step feels the same this way
        val range = if (zooms) ln(state.least)..ln(state.most) else 0f..1f
        val label = stringResource(R.string.camera_zoom)
        ThinSlider(if (zooms) ln(state.zoom) else 0f, { set("zoom", Math.E.pow(it.toDouble())) }, Modifier.weight(1f).semantics { contentDescription = label }, range, enabled = zooms)
        Text(stringResource(R.string.camera_times, state.zoom), Modifier.width(44.dp), color = colours.dim, fontSize = 14.sp, textAlign = TextAlign.End, maxLines = 1)
    }
    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
        val word = @Composable { id: Int -> stringResource(id) }
        Round(R.drawable.ic_flip, word(R.string.camera_flip), enabled = state.both) { set("front", !state.front) }
        Round(R.drawable.ic_torch, word(R.string.camera_light), state.torch, state.hasTorch) { set("torch", !state.torch) }
        Round(R.drawable.ic_crop, word(R.string.camera_fill), state.fill, cast != null) { set("fill", !state.fill) }
        Round(if (sound != null) R.drawable.ic_mic else R.drawable.ic_mic_off, word(R.string.camera_sound), sound != null) { if (sound != null) model.hub.casts.stop(Cast.Source.MICROPHONE) else offerSound() }
    }
    if (cast != null) {
        MainButton(stringResource(R.string.cast_stop), Modifier.fillMaxWidth(), R.drawable.ic_stop) { model.hub.casts.stop(Cast.Source.CAMERA) }
        Hint(stringResource(R.string.camera_goes_on), align = TextAlign.Center)
    }
}

/** A round button with its name below. */
@Composable
private fun Round(icon: Int, name: String, on: Boolean = false, enabled: Boolean = true, onClick: () -> Unit) =
    Column(Modifier.width(60.dp).alpha(if (enabled) 1f else 0.35f).press(RoundedCornerShape(18.dp), enabled, onClick = onClick).padding(vertical = 4.dp), Arrangement.spacedBy(6.dp), Alignment.CenterHorizontally) {
        Box(Modifier.size(52.dp).background(if (on) Color.White else colours.tile, CircleShape), Alignment.Center) {
            Ic(icon, null, tint = if (on) Color.Black else colours.text)
        }
        Fitting(name, 13, align = TextAlign.Center, lines = 1)
    }
