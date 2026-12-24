package net.devemperor.symbolon.ui

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import net.devemperor.symbolon.AppModel
import net.devemperor.symbolon.BuildConfig
import net.devemperor.symbolon.Hub
import net.devemperor.symbolon.PcLink
import net.devemperor.symbolon.R
import net.devemperor.symbolon.UiState

class Sending(val files: () -> Unit, val photos: () -> Unit, val camera: () -> Unit)

/** Asks for a folder and sends it with everything in it. */
@Composable
fun rememberFolderSending(model: AppModel, link: PcLink?): () -> Unit {
    val sharing = model.hub.sharing
    val folder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { tree ->
        if (tree != null && link != null) model.hub.scope.launch(Dispatchers.IO) { sharing.send(link, sharing.openFolder(tree)) }
    }
    return {
        model.hub.lock.outing()
        runCatching { folder.launch(null) }
    }
}

/** The ways to choose something for the PC. */
@Composable
fun rememberSending(model: AppModel, link: PcLink): Sending {
    val sharing = model.hub.sharing
    // the picker outlives the page, therefore not the scope of the page
    fun send(uris: List<Uri>) {
        if (uris.isNotEmpty()) model.hub.scope.launch(Dispatchers.IO) { sharing.send(link, sharing.openSources(uris)) }
    }
    val files = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments(), ::send)
    val photos = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(), ::send)
    val camera = rememberCamera { file -> model.hub.scope.launch(Dispatchers.IO) { sharing.sendOwn(link, listOf(file)) } }
    return Sending(
        { runCatching { files.launch(arrayOf("*/*")) } },
        { runCatching { photos.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)) } },
        camera,
    )
}

/** A place for a photo that is on its way to the PC. */
fun photoFile(context: Context, name: String) = ownFile(context, name, ".jpg")

/** A place for something that is made here and on its way to the PC. */
fun ownFile(context: Context, name: String, ending: String): File {
    val folder = File(context.cacheDir, "photos").apply { mkdirs() }
    clearOwnFiles(context)
    return File(folder, name + "_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.ROOT).format(Date()) + ending)
}

/** What was sent long ago is not needed any more. */
fun clearOwnFiles(context: Context) {
    File(context.cacheDir, "photos").listFiles()?.filter { System.currentTimeMillis() - it.lastModified() > 24 * 3600_000L }?.forEach { it.delete() }
}

/** Opens the camera app of the phone. [cancelled] if nobody has taken a photo there. */
@Composable
fun rememberCamera(cancelled: () -> Unit = {}, taken: (File) -> Unit): () -> Unit {
    val context = LocalContext.current
    // the camera app may take so much memory that Android ends this one meanwhile
    var path by rememberSaveable { mutableStateOf<String?>(null) }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { done ->
        val file = path?.let(::File)
        if (done && file != null && file.length() > 0) taken(file) else cancelled()
    }
    fun take() {
        val file = photoFile(context, "Photo")
        path = file.path
        Hub.of(context).lock.outing()
        runCatching { camera.launch(FileProvider.getUriForFile(context, BuildConfig.APPLICATION_ID + ".files", file)) }.onFailure { cancelled() }
    }
    fun allowed() = context.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
    // without the permission, Android does not even let the camera app do it
    val question = rememberQuestion { if (allowed()) take() else cancelled() }
    return { if (allowed()) take() else question(listOf(Manifest.permission.CAMERA)) }
}

/** The PC wants a photo: the camera opens at once, and the app is only seen for a moment. */
@Composable
fun PhotoScreen(model: AppModel, state: UiState) {
    val links by model.hub.links.collectAsStateWithLifecycle()
    val link = links.find { it.id == state.pc?.id } ?: return
    var begun by rememberSaveable { mutableStateOf(false) }
    val camera = rememberCamera(cancelled = model::back) { file ->
        model.hub.scope.launch(Dispatchers.IO) { model.hub.sharing.sendOwn(link, listOf(file)) }
        model.back()
    }
    LaunchedEffect(Unit) {
        if (!begun) camera()
        begun = true
    }
    Box(Modifier.fillMaxSize().safeDrawingPadding().padding(24.dp), Alignment.Center) { Empty(R.drawable.ic_camera, Hue.VIOLET, stringResource(R.string.photo_for, link.pc.name)) }
}
