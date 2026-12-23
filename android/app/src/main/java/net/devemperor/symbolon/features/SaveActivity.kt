package net.devemperor.symbolon.features

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.IntentCompat
import net.devemperor.symbolon.Hub
import net.devemperor.symbolon.R

/** Asks where to put what has arrived: one file with its name, several into a folder. */
class SaveActivity : ComponentActivity() {
    private val files by lazy { IntentCompat.getParcelableArrayListExtra(intent, FILES, Uri::class.java).orEmpty() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val single = files.size == 1
        val file = registerForActivityResult(ActivityResultContracts.CreateDocument(intent.getStringExtra(MIME) ?: "application/octet-stream")) { chosen(it, false) }
        val folder = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { chosen(it, true) }
        if (files.isEmpty()) return finish()
        if (savedInstanceState != null) return  // turned while the question is open
        Hub.of(this).lock.ask(this, refused = ::finish) {
            runCatching { if (single) file.launch(intent.getStringExtra(NAME).orEmpty()) else folder.launch(null) }.onFailure {
                Toast.makeText(this, R.string.files_not_saved, Toast.LENGTH_LONG).show()
                finish()
            }
        }
    }

    private fun chosen(place: Uri?, folder: Boolean) {
        if (place != null) {
            // without this, the permission would end together with this screen, in the middle of the work
            runCatching { contentResolver.takePersistableUriPermission(place, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION) }
            Hub.of(this).sharing.move(intent.getIntExtra(ID, 0), files, place, folder)
        }
        finish()
    }

    companion object {
        private const val ID = "id"
        private const val FILES = "files"
        private const val NAME = "name"
        private const val MIME = "mime"

        fun intent(context: Context, transfer: Transfer): Intent = Intent(context, SaveActivity::class.java)
            .putExtra(ID, transfer.id)
            .putParcelableArrayListExtra(FILES, ArrayList(transfer.saved))
            .putExtra(NAME, transfer.title)
            .putExtra(MIME, transfer.mime)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}
