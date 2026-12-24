package net.devemperor.symbolon.ui

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.FileProvider
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import net.devemperor.symbolon.AppModel
import net.devemperor.symbolon.BuildConfig
import net.devemperor.symbolon.PcLink

class Sending(val files: () -> Unit, val photos: () -> Unit, val camera: () -> Unit)

/** The ways to choose something for the PC. */
@Composable
fun rememberSending(model: AppModel, link: PcLink): Sending {
    val context = LocalContext.current
    val sharing = model.hub.sharing
    // the picker outlives the page, therefore not the scope of the page
    fun send(uris: List<Uri>) {
        if (uris.isNotEmpty()) model.hub.scope.launch(Dispatchers.IO) { sharing.send(link, sharing.openSources(uris)) }
    }
    val files = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments(), ::send)
    val photos = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(), ::send)
    // the camera app may take so much memory that Android ends this one meanwhile
    var taken by rememberSaveable { mutableStateOf<String?>(null) }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { done -> if (done) taken?.let { send(listOf(Uri.parse(it))) } }
    fun take() {
        val folder = File(context.cacheDir, "photos").apply { mkdirs() }
        // what was sent long ago is not needed any more
        folder.listFiles()?.filter { System.currentTimeMillis() - it.lastModified() > 24 * 3600_000L }?.forEach { it.delete() }
        val name = "Photo_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.ROOT).format(Date()) + ".jpg"
        val uri = FileProvider.getUriForFile(context, BuildConfig.APPLICATION_ID + ".files", File(folder, name))
        taken = uri.toString()
        runCatching { camera.launch(uri) }
    }
    val question = rememberQuestion { silent ->
        // without the permission, Android does not even let the camera app do it
        if (!silent && context.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) take()
    }
    return Sending(
        { runCatching { files.launch(arrayOf("*/*")) } },
        { runCatching { photos.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)) } },
        { if (context.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) take() else question(listOf(Manifest.permission.CAMERA)) },
    )
}
