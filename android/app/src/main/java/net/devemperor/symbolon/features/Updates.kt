package net.devemperor.symbolon.features

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.os.Build
import android.util.Base64
import androidx.core.content.IntentCompat
import androidx.core.content.edit
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.security.PublicKey
import java.security.cert.CertificateFactory
import kotlin.math.abs
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import net.devemperor.symbolon.BuildConfig
import net.devemperor.symbolon.Feature
import net.devemperor.symbolon.Hub
import net.devemperor.symbolon.MainActivity
import net.devemperor.symbolon.Notes
import net.devemperor.symbolon.R
import net.devemperor.symbolon.Screen
import net.devemperor.symbolon.core.Release
import org.json.JSONException
import org.json.JSONObject

/**
 * Newer versions of this app. Once a day it reads one small file from the releases at GitHub, and tells the user when there is something new.
 * Nothing is installed without their word. "Updates" in docs/PROTOCOL.md says what is in the file, and who has signed it.
 */
class Updates(hub: Hub) : Feature(hub) {
    enum class State {
        IDLE, LOOKING, LOADING,

        /** Here and as it should be, but something is running that would be interrupted. */
        READY,

        /** Android has it. */
        INSTALLING, FAILED
    }

    /** The newer [release], if there is one, and what is going on with it. [problem] says why it did not work. */
    data class Now(val state: State = State.IDLE, val release: Release? = null, val done: Long = 0, val problem: String? = null)

    /** Carries a sentence for the user. */
    private class Problem(text: String) : IOException(text)

    val now = MutableStateFlow(Now())
    private var clock: Job? = null
    private var work: Job? = null
    @Volatile private var loading: HttpURLConnection? = null
    private val folder = File(context.cacheDir, "update")

    /** When GitHub answered last, in milliseconds since 1970. */
    val looked get() = hub.store.getLong("updatesLooked", 0)

    /** The newest version the user has heard of. */
    private val told get() = hub.store.getString("updateTold", null) ?: "0"

    override fun start() {
        clock = hub.scope.launch {
            delay(5.seconds)
            // one that was found before this start is still there
            if (hub.settings.value.updates && now.value.release == null && Release.newer(told, BuildConfig.VERSION_NAME)) look(asked = false)
            while (isActive) {
                // the phone may sleep in between, which nobody counts here
                if (hub.settings.value.updates && abs(System.currentTimeMillis() - looked) >= DAY) look(asked = false)
                delay(30.minutes)
            }
        }
    }

    override fun stop() {
        clock?.cancel()
    }

    @Synchronized
    fun look(asked: Boolean = true) {
        if (now.value.state !in setOf(State.IDLE, State.FAILED)) return
        now.update { it.copy(state = State.LOOKING, problem = null) }
        work = hub.scope.launch(Dispatchers.IO) {
            try {
                val release = read(get("/latest/download/release.json") { stream, _ -> stream.readNBytesUpTo(MOST_OF_NEWS) })
                    ?: throw Problem(context.getString(R.string.update_not_signed))
                hub.store.edit { putLong("updatesLooked", System.currentTimeMillis()) }
                val newer = release.takeIf { Release.newer(it.version, BuildConfig.VERSION_NAME) }
                now.value = Now(release = newer)
                if (newer != null && told != newer.version) {
                    hub.store.edit { putString("updateTold", newer.version) }
                    if (!asked) tell(newer)
                }
            } catch (e: CancellationException) {
                now.update { it.copy(state = State.IDLE) }
                throw e
            } catch (e: IOException) {
                // on its own, it simply tries again later
                if (!asked) now.update { it.copy(state = State.IDLE) }
                else fail(e.takeIf { it is Problem }?.message ?: context.getString(R.string.update_unreachable, e.message ?: e.javaClass.simpleName))
            }
        }
    }

    /** Loads the new version, looks at it, and hands it to Android as soon as nothing would be interrupted. */
    @Synchronized
    fun update() {
        val release = now.value.release ?: return
        if (now.value.state !in setOf(State.IDLE, State.FAILED)) return
        Notes.cancel(context, NOTE)
        now.value = Now(State.LOADING, release)
        work = hub.scope.launch(Dispatchers.IO) {
            val file = File(folder, "new.apk")
            try {
                folder.mkdirs()
                load(release, file)
                now.update { it.copy(state = State.READY) }
                while (busy()) delay(2.seconds)
                install(release, file)
            } catch (e: CancellationException) {
                now.value = Now(release = release)
                throw e
            } catch (e: IOException) {
                // whoever cancels also closes the connection
                if (!isActive) now.value = Now(release = release)
                else fail(e.takeIf { it is Problem }?.message ?: context.getString(R.string.update_interrupted, e.message ?: e.javaClass.simpleName))
            } finally {
                file.delete()
            }
        }
    }

    @Synchronized
    fun cancel() {
        if (now.value.state !in setOf(State.LOADING, State.READY)) return
        work?.cancel()
        hub.scope.launch(Dispatchers.IO) { loading?.disconnect() }
    }

    private fun busy() = hub.sharing.transfers.value.any { it.state == Transfer.State.RUNNING } || hub.casts.all.value.isNotEmpty() || hub.pcScreen.shown.value != null

    private fun fail(problem: String) = now.update { it.copy(state = State.FAILED, problem = problem) }

    private fun load(release: Release, file: File) {
        val hash = MessageDigest.getInstance("SHA-256")
        get("/download/v${release.version}/${release.file}") { stream, job ->
            file.outputStream().use { out ->
                val buffer = ByteArray(64 * 1024)
                var done = 0L
                while (true) {
                    job.ensureActive()
                    val length = stream.read(buffer)
                    if (length < 0) break
                    done += length
                    if (done > release.size) throw Problem(context.getString(R.string.update_wrong_file))
                    hash.update(buffer, 0, length)
                    out.write(buffer, 0, length)
                    now.update { it.copy(done = done) }
                }
            }
        }
        if (hash.digest().joinToString("") { "%02x".format(it) } != release.sha256) throw Problem(context.getString(R.string.update_wrong_file))
    }

    /** Android asks once more if it wants to, and only takes what is signed like this app. Then it ends the app and starts it again. */
    private fun install(release: Release, file: File) {
        now.update { it.copy(state = State.INSTALLING) }
        val installer = context.packageManager.packageInstaller
        // what an earlier try has left
        installer.mySessions.forEach { runCatching { installer.abandonSession(it.sessionId) } }
        val parameters = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(context.packageName)
            setSize(file.length())
            // the user has just said yes in this app
            if (Build.VERSION.SDK_INT >= 31) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }
        try {
            installer.openSession(installer.createSession(parameters)).use { session ->
                session.openWrite("symbolon", 0, file.length()).use { out ->
                    file.inputStream().use { it.copyTo(out) }
                    session.fsync(out)
                }
                hub.store.edit(commit = true) { putString("updating", release.version) }
                val answer = Intent(context, Answer::class.java)
                // Android writes its answer into it
                session.commit(PendingIntent.getBroadcast(context, 0, answer, PendingIntent.FLAG_UPDATE_CURRENT or if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0).intentSender)
            }
        } catch (e: SecurityException) {
            throw Problem(context.getString(R.string.update_refused, e.message.orEmpty()))
        }
    }

    /** What Android says about the installation. If it works, the new version is the one that hears it. */
    class Answer : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = Hub.of(context).updates.answered(intent)
    }

    private fun answered(intent: Intent) {
        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_SUCCESS -> {}
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val question = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java) ?: return
                question.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                if (hub.visible) runCatching { context.startActivity(question) }
                else Notes.show(context, NOTE, Notes.builder(context, Notes.UPDATES)
                    .setContentTitle(context.getString(R.string.update_question, hub.store.getString("updating", "")))
                    .setContentText(context.getString(R.string.update_question_more))
                    .setContentIntent(PendingIntent.getActivity(context, Notes.OPEN_INSTALLER, question, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
                    .setAutoCancel(true)
                    .build())
            }
            PackageInstaller.STATUS_FAILURE_ABORTED -> now.update { it.copy(state = State.IDLE) }
            PackageInstaller.STATUS_FAILURE_BLOCKED -> fail(context.getString(R.string.update_blocked))
            else -> fail(context.getString(R.string.update_refused, intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE).orEmpty()))
        }
    }

    /** The first start after an update. The app may have disappeared from under somebody's finger, so it says why. */
    fun replaced() {
        val version = hub.store.getString("updating", null) ?: return
        hub.store.edit { remove("updating") }
        folder.deleteRecursively()
        if (version != BuildConfig.VERSION_NAME) return
        Notes.show(context, NOTE, Notes.builder(context, Notes.UPDATES)
            .setContentTitle(context.getString(R.string.update_done, version))
            .setContentText(context.getString(R.string.update_done_more))
            .setContentIntent(PendingIntent.getActivity(context, Notes.OPEN_NEWS, Intent(context, MainActivity::class.java).putExtra("screen", Screen.NEWS.name), PendingIntent.FLAG_IMMUTABLE))
            .setAutoCancel(true)
            .setTimeoutAfter(10 * 60_000)
            .build())
    }

    private fun tell(release: Release) {
        val text = release.notes.take(3).joinToString("\n")
        Notes.show(context, NOTE, Notes.builder(context, Notes.UPDATES)
            .setContentTitle(context.getString(R.string.update_there, release.version))
            .setContentText(release.notes.firstOrNull())
            .setStyle(androidx.core.app.NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(open())
            .setAutoCancel(true)
            .addAction(0, context.getString(R.string.update), PendingIntent.getBroadcast(context, 0, Intent(context, Start::class.java), PendingIntent.FLAG_IMMUTABLE))
            .build())
    }

    private fun open() = PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)

    /** The button of the notification. */
    class Start : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val updates = Hub.of(context).updates
            Notes.cancel(context, NOTE)
            // the app may have been started again since then and know nothing of it any more
            if (updates.now.value.release != null) updates.update()
            else updates.hub.scope.launch {
                updates.look()
                updates.work?.join()
                updates.update()
            }
        }
    }

    // --- GitHub ---------------------------------------------------------------------------------------------

    private fun <T> get(path: String, read: (InputStream, Job) -> T): T {
        val connection = URL(BuildConfig.RELEASES + path).openConnection() as HttpURLConnection
        val job = work ?: Job()
        // a cancelled download must not wait for the next piece
        loading = connection
        try {
            connection.connectTimeout = 15_000
            connection.readTimeout = 30_000
            connection.setRequestProperty("User-Agent", "Symbolon")
            if (connection.responseCode != 200) throw IOException("HTTP ${connection.responseCode}")
            return connection.inputStream.use { read(it, job) }
        } finally {
            loading = null
            connection.disconnect()
        }
    }

    private fun InputStream.readNBytesUpTo(most: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            val length = read(buffer)
            if (length < 0) return out.toByteArray()
            out.write(buffer, 0, length)
            if (out.size() > most) throw Problem(context.getString(R.string.update_not_signed))
        }
    }

    /** The key that has signed this app signs the news as well. */
    @Suppress("PackageManagerGetSignatures")
    private fun key(): PublicKey {
        val signer = context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES).signingInfo!!.apkContentsSigners.first()
        return CertificateFactory.getInstance("X.509").generateCertificate(signer.toByteArray().inputStream()).publicKey
    }

    private fun read(file: ByteArray): Release? = try {
        val outside = JSONObject(String(file))
        val text = outside.getString("signed")
        if (!Release.signed(text, Base64.decode(outside.getString("signature"), Base64.DEFAULT), key())) null
        else JSONObject(text).let { news ->
            val mine = news.getJSONObject("files").getJSONObject("android")
            val notes = news.optJSONArray("notes")
            Release(news.getString("version"), List(notes?.length() ?: 0) { notes!!.getString(it) }, mine.getString("name"), mine.getLong("size"), mine.getString("sha256")).takeIf { it.sound }
        }
    } catch (_: JSONException) {
        null
    } catch (_: IllegalArgumentException) {
        null
    }

    private companion object {
        const val DAY = 24 * 60 * 60_000L
        const val MOST_OF_NEWS = 256 * 1024
        const val NOTE = "update"
    }
}
