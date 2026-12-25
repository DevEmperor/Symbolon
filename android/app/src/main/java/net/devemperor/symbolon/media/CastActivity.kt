package net.devemperor.symbolon.media

import android.Manifest
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import net.devemperor.symbolon.Hub
import net.devemperor.symbolon.MainActivity
import net.devemperor.symbolon.R
import net.devemperor.symbolon.Screen
import net.devemperor.symbolon.ui.Question
import net.devemperor.symbolon.ui.SymbolonTheme

/** The question whether the PC may see or hear something of this phone. For the screen, it is the one of Android itself. */
class CastActivity : ComponentActivity() {
    private val hub get() = Hub.of(this)
    private val cast by lazy { hub.casts.find(intent.getIntExtra("cast", 0)) }

    /** The older way, since only this one can also take the question of Android back. */
    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != PROJECTION) return
        cast?.answer(Cast.Consent(resultCode == RESULT_OK && data != null, resultCode, data))
        finish()
    }

    private val permission = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        // without the permission for sound, there is still a picture
        if (cast?.source == Cast.Source.SCREEN) askAndroid() else decide()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val cast = cast
        if (cast == null || !cast.waiting) return finish()
        if (Build.VERSION.SDK_INT >= 27) setTurnScreenOn(true)
        // the PC does not want it any more, or the phone has not answered in time
        lifecycleScope.launch {
            hub.casts.all.first { cast !in it }
            finishActivity(PROJECTION)
            finish()
        }
        if (savedInstanceState != null) return
        val locked = getSystemService(KeyguardManager::class.java)
        if (locked.isKeyguardLocked) locked.requestDismissKeyguard(this, null)
        if (cast.source != Cast.Source.SCREEN) return ask(cast)
        // Android would not ask, but the user wants to be asked. Not again after the network was gone for a moment
        if (Casts.unasked(this) && !hub.settings.value.screenAtOnce && hub.casts.before(cast) == null) ask(cast) else begin(cast)
    }

    private fun begin(cast: Cast) {
        val sound = cast.request.optBoolean("sound") && checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED
        val store = hub.store
        // whoever has said no to it once is not asked every time
        if (sound && !store.getBoolean("askedForSound", false)) {
            store.edit().putBoolean("askedForSound", true).apply()
            permission.launch(arrayOf(Manifest.permission.RECORD_AUDIO))
        } else {
            askAndroid()
        }
    }

    private fun askAndroid() {
        val manager = getSystemService(MediaProjectionManager::class.java)
        // the choice of a single app would only lead to a picture nobody wants
        val intent = if (Build.VERSION.SDK_INT >= 34) manager.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay()) else manager.createScreenCaptureIntent()
        @Suppress("DEPRECATION")
        runCatching { startActivityForResult(intent, PROJECTION) }.onFailure { finish() }
    }

    private fun needed() = if (cast?.source == Cast.Source.CAMERA) Manifest.permission.CAMERA else Manifest.permission.RECORD_AUDIO

    private fun ask(cast: Cast) = setContent {
        SymbolonTheme {
            var open by remember { mutableStateOf(true) }
            if (open) {
                Question(stringResource(cast.source.asks, cast.pc.pc.name), stringResource(R.string.cast_more), stringResource(R.string.allow), { open = false }) {
                    agreed = true
                    if (cast.source == Cast.Source.SCREEN) begin(cast)
                    else if (checkSelfPermission(needed()) == PackageManager.PERMISSION_GRANTED) decide() else permission.launch(arrayOf(needed()))
                }
            } else {
                // the question closes first, and only then says what the answer was
                LaunchedEffect(Unit) { if (!agreed) finish() }
            }
        }
    }

    private var agreed = false

    private fun decide() {
        val granted = checkSelfPermission(needed()) == PackageManager.PERMISSION_GRANTED
        cast?.answer(Cast.Consent(granted))
        // where one sees what the PC sees
        cast?.takeIf { granted && it.source == Cast.Source.CAMERA }?.let { startActivity(Intent(this, MainActivity::class.java).putExtra("pc", it.pc.id).putExtra("screen", Screen.CAMERA.name)) }
        // Android looks at who is in front when the service starts
        window.decorView.postDelayed(::finish, 600)
    }

    override fun onDestroy() {
        if (isFinishing) cast?.answer(Cast.Consent(false))
        super.onDestroy()
    }

    override fun finish() {
        super.finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
    }

    companion object {
        private const val PROJECTION = 1

        fun intent(context: Context, cast: Cast): Intent =
            Intent(context, CastActivity::class.java).putExtra("cast", cast.number).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_MULTIPLE_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
    }
}
