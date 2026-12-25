package net.devemperor.symbolon.helper

import android.annotation.SuppressLint
import android.content.AttributionSource
import android.content.ClipboardManager
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Binder
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.Process
import android.util.Log
import android.view.InputEvent
import android.view.Surface
import androidx.annotation.Keep
import androidx.annotation.RequiresApi
import java.lang.reflect.Method
import java.lang.reflect.Proxy
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.system.exitProcess
import net.devemperor.symbolon.BuildConfig

/**
 * Runs on the phone outside of the app, with the rights that Android gives to USB debugging. The PC starts it by cable:
 *
 *     CLASSPATH=<file of the app> app_process /system/bin net.devemperor.symbolon.helper.HelperMain <secret>
 *
 * It offers itself to the app and does only what [IHelper] says, and only for the app. It uses parts of Android that are
 * not meant for apps, so each of them may be missing on some phone.
 */
@Keep
@SuppressLint("PrivateApi", "DiscouragedPrivateApi", "BlockedPrivateApi", "SoonBlockedPrivateApi")
object HelperMain {
    const val TAG = "SymbolonHelper"
    const val HERE = "net.devemperor.symbolon.HELPER"
    /** Out of android.media.AudioSystem. */
    private const val DEVICE_OUT_REMOTE_SUBMIX = 0x8000
    /** Only the system and USB debugging have it, so nobody else can pretend to be the helper. */
    const val RIGHT = "android.permission.INTERACT_ACROSS_USERS_FULL"

    private lateinit var secret: String
    private lateinit var context: Context
    private lateinit var main: Handler
    private var client: IHelperClient? = null
    private var tries = 0
    private var uid = -1

    @JvmStatic
    fun main(args: Array<String>) {
        if (args.size == 2 && args[0] == Dark.WORD) Dark.main(args[1])
        try {
            secret = args[0]
            @Suppress("DEPRECATION")
            Looper.prepareMainLooper()
            main = Handler(Looper.getMainLooper())
            context = ShellContext(systemContext())
            uid = context.packageManager.getPackageUid(BuildConfig.APPLICATION_ID, 0)
            offer()
            println("started")
        } catch (e: Throwable) {
            Log.e(TAG, "The helper cannot start", e)
            println("failed: $e")
            exitProcess(1)
        }
        Looper.loop()
    }

    private fun systemContext(): Context {
        val type = Class.forName("android.app.ActivityThread")
        val thread = type.getDeclaredMethod("systemMain").invoke(null)
        return type.getDeclaredMethod("getSystemContext").invoke(thread) as Context
    }

    /** The app hears this only while it runs, so somebody has to say it again after it was away. */
    private fun offer() {
        if (client != null) return
        // a phone without the app, or one on which it does not know this secret
        if (tries++ > 20 && !known) exitProcess(0)
        val intent = Intent(HERE).setPackage(BuildConfig.APPLICATION_ID).putExtra("secret", secret).addFlags(Intent.FLAG_RECEIVER_REGISTERED_ONLY or Intent.FLAG_RECEIVER_FOREGROUND)
            .putExtras(Bundle().apply { putBinder("helper", binder) })
        runCatching { context.sendBroadcast(intent) }.onFailure { Log.w(TAG, "Nobody hears it", it) }
        main.postDelayed(::offer, if (known) 3000L else 1000L)
    }

    /** The app has been here at least once. */
    private var known = false

    /** The next one is on its way, and one is enough. */
    private var renewed = false

    private val displays = HashMap<Int, VirtualDisplay>()

    private val binder = object : IHelper.Stub() {
        override fun onTransact(code: Int, data: android.os.Parcel, reply: android.os.Parcel?, flags: Int): Boolean {
            // the same app of another user has another number
            if (Binder.getCallingUid() != uid) throw SecurityException("Only for Symbolon")
            return super.onTransact(code, data, reply, flags)
        }

        override fun version() = BuildConfig.VERSION_CODE

        override fun watch(client: IHelperClient) {
            client.asBinder().linkToDeath({ main.post(::left) }, 0)
            main.post {
                known = true
                this@HelperMain.client = client
                listen()
            }
        }

        @Synchronized
        override fun renew(apk: String) {
            if (renewed) return
            renewed = true
            ProcessBuilder("setsid", "app_process", "/system/bin", HelperMain::class.java.name, secret).apply { environment()["CLASSPATH"] = apk }
                .redirectErrorStream(true).redirectOutput(java.io.File("/dev/null")).start()
            stop()
        }

        override fun stop() {
            main.post {
                runCatching { Dark.set(false) }
                exitProcess(0)
            }
        }

        override fun open(surface: Surface, width: Int, height: Int, density: Int, name: String): Int = shielded(-1) {
            val display = displayManager.createVirtualDisplay(name, width, height, density, surface, flags) ?: return@shielded -1
            val id = display.display.displayId
            synchronized(displays) { displays[id] = display }
            withoutKeyboard(id)
            id
        }

        override fun resize(display: Int, width: Int, height: Int, density: Int, surface: Surface?) = shielded(Unit) {
            val known = find(display) ?: return@shielded
            known.resize(width, height, density)
            known.surface = surface
        }

        override fun close(display: Int) {
            shielded(Unit) { synchronized(displays) { displays.remove(display) }?.release() }
        }

        override fun start(display: Int, component: String, user: Int): Boolean {
            if (find(display) == null) return false
            val said = run(
                "cmd", "activity", "start-activity", "--display", "$display", "--user", "$user", "-a", Intent.ACTION_MAIN, "-c", Intent.CATEGORY_LAUNCHER,
                "-f", "0x" + (Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED).toString(16), "-n", component,
            ) ?: return false
            return "Error" !in said && "Exception" !in said
        }

        override fun count(display: Int): Int = shielded(-1) {
            if (Build.VERSION.SDK_INT < 31) return@shielded -1
            val tasks = tasks.getMethod("getAllRootTaskInfosOnDisplay", Int::class.java).invoke(taskManager, display) as List<*>
            tasks.count { task -> task != null && task.javaClass.getField("topActivity").get(task) != null }
        }

        override fun input(display: Int, event: InputEvent) = shielded(Unit) {
            if (find(display) == null) return@shielded
            setDisplay.invoke(event, display)
            inject.invoke(inputManager, event, 0)
        }

        override fun set(what: String, on: Boolean): Boolean {
            val word = if (on) "enable" else "disable"
            return when (what) {
                "wifi" -> run("svc", "wifi", word) != null
                "bluetooth" -> (if (Build.VERSION.SDK_INT >= 33) run("cmd", "bluetooth_manager", word) else run("svc", "bluetooth", word)) != null
                "hotspot" -> shielded(false) { hotspot(on) }
                "dnd" -> run("cmd", "notification", "set_dnd", if (on) "priority" else "off") != null
                else -> false
            }
        }

        override fun clip(): String = shielded("") { text() }

        override fun screenAtOnce(on: Boolean) {
            shielded("") { run("cmd", "appops", "set", "--user", "${uid / 100_000}", BuildConfig.APPLICATION_ID, "PROJECT_MEDIA", if (on) "allow" else "default") }
        }

        override fun able(): String = shielded("") { listOfNotNull("dark".takeIf { Dark.possible }, "sound".takeIf { Build.VERSION.SDK_INT >= 31 }).joinToString(" ") }

        override fun dark(on: Boolean): Boolean = shielded(false) { Dark.set(on) }

        override fun sound(): ParcelFileDescriptor? = shielded(null) { if (Build.VERSION.SDK_INT >= 31) record() else null }

        override fun usbDefault(): Long = shielded(-1) { usbType.getMethod("getScreenUnlockedFunctions").invoke(usb) as Long }

        override fun setUsbDefault(functions: Long) = shielded(Unit) {
            usbType.getMethod("setScreenUnlockedFunctions", Long::class.java).invoke(usb, functions)
            Unit
        }

        override fun allowSettings(): Boolean = shielded(false) {
            run("pm", "grant", "--user", "${uid / 100_000}", BuildConfig.APPLICATION_ID, android.Manifest.permission.WRITE_SECURE_SETTINGS) != null
        }
    }

    private val usbType by lazy { Class.forName("android.hardware.usb.IUsbManager") }
    private val usb by lazy { service("usb", "android.hardware.usb.IUsbManager") }

    /** Whoever asks gets a clear answer, whatever this phone does not know. */
    private fun <T> shielded(otherwise: T, work: () -> T): T {
        val caller = Binder.clearCallingIdentity()
        return try {
            work()
        } catch (e: Throwable) {
            Log.w(TAG, "This phone does not do that", e)
            otherwise
        } finally {
            Binder.restoreCallingIdentity(caller)
        }
    }

    /** The app is gone, and with it everybody who looks. */
    private fun left() {
        client = null
        runCatching { Dark.set(false) }
        synchronized(displays) { displays.values.toList().also { displays.clear() } }.forEach { runCatching { it.release() } }
        offer()
    }

    // --- displays -------------------------------------------------------------------------------------------

    private fun find(display: Int) = synchronized(displays) { displays[display] }

    private val displayManager by lazy { DisplayManager::class.java.getDeclaredConstructor(Context::class.java).apply { isAccessible = true }.newInstance(context) }

    /** Most of these flags have no public name. */
    private val flags: Int
        get() {
            val touch = 1 shl 6
            val endsItsApps = 1 shl 8
            var flags = DisplayManager.VIRTUAL_DISPLAY_FLAG_PUBLIC or DisplayManager.VIRTUAL_DISPLAY_FLAG_PRESENTATION or DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY or touch or endsItsApps
            if (Build.VERSION.SDK_INT >= 33) {
                val trusted = 1 shl 10
                val ownGroup = 1 shl 11
                val unlocked = 1 shl 12
                val withoutTouchSounds = 1 shl 13
                flags = flags or trusted or ownGroup or unlocked or withoutTouchSounds
            }
            if (Build.VERSION.SDK_INT >= 34) {
                val ownFocus = 1 shl 14
                val deviceGroup = 1 shl 15
                flags = flags or ownFocus or deviceGroup
            }
            return flags
        }

    /** Whoever types there has a real keyboard, and the one of the phone would open on the phone. */
    private fun withoutKeyboard(display: Int) {
        runCatching {
            val type = Class.forName("android.view.IWindowManager")
            val windows = service("window", "android.view.IWindowManager")
            if (Build.VERSION.SDK_INT >= 31) type.getMethod("setDisplayImePolicy", Int::class.java, Int::class.java).invoke(windows, display, 2)
            else type.getMethod("setShouldShowIme", Int::class.java, Boolean::class.java).invoke(windows, display, false)
        }.onFailure { Log.w(TAG, "The keyboard stays", it) }
    }

    private val tasks by lazy { Class.forName("android.app.IActivityTaskManager") }
    private val taskManager by lazy { service("activity_task", "android.app.IActivityTaskManager") }

    // --- input ----------------------------------------------------------------------------------------------

    private val inputType by lazy { if (Build.VERSION.SDK_INT >= 34) Class.forName("android.hardware.input.InputManagerGlobal") else Class.forName("android.hardware.input.InputManager") }
    private val inputManager by lazy { inputType.getDeclaredMethod("getInstance").invoke(null) }
    private val inject: Method by lazy { inputType.getMethod("injectInputEvent", InputEvent::class.java, Int::class.java) }
    private val setDisplay: Method by lazy { InputEvent::class.java.getMethod("setDisplayId", Int::class.java) }

    // --- switches -------------------------------------------------------------------------------------------

    /** What it said, or nothing if it did not work. */
    private fun run(vararg command: String): String? = runCatching {
        val process = ProcessBuilder(*command).redirectErrorStream(true).start()
        process.outputStream.close()
        val said = process.inputStream.bufferedReader().readText()
        if (!process.waitFor(10, TimeUnit.SECONDS)) process.destroy()
        if (process.exitValue() != 0) Log.w(TAG, "${command.joinToString(" ")}: $said")
        said.takeIf { process.exitValue() == 0 }
    }.getOrNull()

    /** The hotspot as it is set on the phone. */
    private fun hotspot(on: Boolean): Boolean {
        if (Build.VERSION.SDK_INT < 30) return false
        val type = Class.forName("android.net.TetheringManager")
        val manager = context.getSystemService("tethering")
        type.declaredFields.find { it.type == Context::class.java }?.let { field ->
            // it says who asks, and that has to be the one whose rights these are
            field.isAccessible = true
            field.set(manager, context)
        }
        type.declaredFields.find { it.name == "mCallerPkg" }?.let { field ->
            field.isAccessible = true
            runCatching { field.set(manager, context.packageName) }
        }
        val wifi = 0
        if (!on) {
            type.getMethod("stopTethering", Int::class.java).invoke(manager, wifi)
            return true
        }
        val answer = Class.forName("android.net.TetheringManager\$StartTetheringCallback")
        val done = CountDownLatch(1)
        var worked = false
        val listener = Proxy.newProxyInstance(answer.classLoader, arrayOf(answer)) { _, method, values ->
            if (method.name == "onTetheringStarted") worked = true
            if (method.name == "onTetheringFailed") Log.w(TAG, "No hotspot: ${values?.firstOrNull()}")
            if (method.name.startsWith("onTethering")) done.countDown()
            null
        }
        val here = java.util.concurrent.Executor { it.run() }
        type.getMethod("startTethering", Int::class.java, java.util.concurrent.Executor::class.java, answer).invoke(manager, wifi, here, listener)
        return done.await(8, TimeUnit.SECONDS) && worked
    }

    // --- sound ----------------------------------------------------------------------------------------------

    /** Android then plays everything into this recording instead of the speaker. */
    @RequiresApi(31)
    @SuppressLint("MissingPermission")
    private fun record(): ParcelFileDescriptor {
        val format = AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(48_000).setChannelMask(AudioFormat.CHANNEL_IN_STEREO).build()
        val record = AudioRecord.Builder().setContext(context).setAudioSource(MediaRecorder.AudioSource.REMOTE_SUBMIX).setAudioFormat(format).setBufferSizeInBytes(1920 * 8).build()
        record.startRecording()
        if (record.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
            record.release()
            throw IllegalStateException("Android does not record")
        }
        val (end, start) = ParcelFileDescriptor.createPipe()
        thread(name = "sound") {
            Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
            // writing fails as soon as the app has closed its end, or is gone
            runCatching {
                ParcelFileDescriptor.AutoCloseOutputStream(start).use { out ->
                    val packet = ByteArray(1920)
                    var packets = 0
                    var loud = false
                    while (true) {
                        val got = record.read(packet, 0, packet.size)
                        if (got <= 0) break
                        out.write(packet, 0, got)
                        // Android may need a moment to turn the sound over to this
                        if (!loud && packets < 200 && packets++ % 10 == 0) loud = loud()
                    }
                }
            }
            runCatching { record.stop() }
            record.release()
        }
        return end
    }

    /**
     * Android has a volume of its own for what is recorded like this, and it begins low. The PC can make it quieter better than louder.
     * Nothing happens as long as the sound still comes out of something else, because that would become loud. False: not yet.
     */
    private fun loud(): Boolean = runCatching {
        val audio = context.getSystemService(AudioManager::class.java)
        val devices = AudioManager::class.java.getMethod("getDevicesForStream", Int::class.java).invoke(audio, AudioManager.STREAM_MUSIC)
        if (devices != DEVICE_OUT_REMOTE_SUBMIX) return false
        audio.setStreamVolume(AudioManager.STREAM_MUSIC, audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC), 0)
        true
    }.onFailure { Log.w(TAG, "The volume stays as it is", it) }.getOrDefault(true)

    // --- clipboard ------------------------------------------------------------------------------------------

    private val clipboard by lazy {
        val manager = context.getSystemService(ClipboardManager::class.java)
        // it says who reads, see above
        ClipboardManager::class.java.getDeclaredField("mContext").apply { isAccessible = true }.set(manager, context)
        manager
    }
    private var listening = false

    private fun listen() {
        if (listening) return
        listening = true
        runCatching {
            clipboard.addPrimaryClipChangedListener {
                runCatching {
                    val client = client ?: return@runCatching
                    val text = text()
                    val secret = clipboard.primaryClipDescription?.extras?.getBoolean("android.content.extra.IS_SENSITIVE") == true
                    if (text.isNotEmpty()) client.copied(text, secret)
                    else if (!secret) image()?.use { client.copiedImage(it) }
                }.onFailure { Log.w(TAG, "The clipboard stays closed", it) }
            }
        }.onFailure { Log.w(TAG, "The clipboard does not say when it changes", it) }
    }

    /** What is larger does not fit into one message. */
    private fun text(): String = clipboard.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text?.toString()?.take(200_000).orEmpty()

    /** A picture lies in the app it was copied in. Whoever may read the clipboard may read it there, and the app gets it through a pipe. */
    private fun image(): ParcelFileDescriptor? {
        val clip = clipboard.primaryClip?.takeIf { it.itemCount > 0 && it.description.hasMimeType("image/*") } ?: return null
        val uri = clip.getItemAt(0).uri ?: return null
        // what lies in this app came from a PC
        if (uri.scheme != "content" || uri.authority == "${BuildConfig.APPLICATION_ID}.files") return null
        val (end, start) = ParcelFileDescriptor.createPipe()
        val process = ProcessBuilder("content", "read", "--uri", "$uri", "--user", "${Process.myUid() / 100_000}").start()
        thread { runCatching { process.inputStream.use { from -> ParcelFileDescriptor.AutoCloseOutputStream(start).use { from.copyTo(it) } } } }
        return end
    }

    // --------------------------------------------------------------------------------------------------------

    private fun service(name: String, type: String): Any {
        val binder = Class.forName("android.os.ServiceManager").getMethod("getService", String::class.java).invoke(null, name) as IBinder
        return Class.forName("$type\$Stub").getMethod("asInterface", IBinder::class.java).invoke(null, binder)!!
    }

    /** Android asks which app does something, and for these rights it is this one. */
    private class ShellContext(base: Context) : ContextWrapper(base) {
        override fun getPackageName() = "com.android.shell"
        override fun getOpPackageName() = "com.android.shell"
        override fun getApplicationContext() = this
        @RequiresApi(31)
        override fun getAttributionSource(): AttributionSource = AttributionSource.Builder(Process.myUid()).setPackageName("com.android.shell").build()
    }
}
