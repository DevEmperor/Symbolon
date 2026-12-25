package net.devemperor.symbolon.helper

import android.annotation.SuppressLint
import android.os.Build
import android.os.IBinder
import android.util.Log
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.system.exitProcess

/**
 * Switches off the light of the screen while the phone goes on as if it was on, so that the PC still sees everything and can use it.
 * There has never been an official way to do that, and it is another one in almost every version of Android. Since Android 15 the system
 * can also switch off the whole screen for an app, but then it takes no more clicks.
 */
@SuppressLint("PrivateApi", "DiscouragedPrivateApi", "BlockedPrivateApi", "SoonBlockedPrivateApi")
internal object Dark {
    /** The first word for a process that only does this. */
    const val WORD = "dark"
    private const val TRY = "try"
    private const val LIGHT = 2
    private const val NONE = 0

    /** The code of the system server is needed there. Some phones end every process that loads it, and that must not be the helper. */
    private val apart = Build.VERSION.SDK_INT >= 34
    private var dark = false

    val possible by lazy {
        if (apart) begin(TRY) else runCatching { overSurface() }.onFailure { Log.w(HelperMain.TAG, "The screen of this phone cannot be darkened", it) }.isSuccess
    }

    @Synchronized
    fun set(on: Boolean): Boolean {
        if (!on && !dark) return true
        val mode = if (on) NONE else LIGHT
        val done = if (apart) begin(mode.toString()) else overSurface()(mode).let { true }
        if (done) dark = on
        return done
    }

    private fun begin(word: String): Boolean {
        val process = ProcessBuilder("app_process", "/system/bin", HelperMain::class.java.name, WORD, word).redirectErrorStream(true).redirectOutput(File("/dev/null")).start()
        if (process.waitFor(8, TimeUnit.SECONDS)) return process.exitValue() == 0
        process.destroyForcibly()
        return false
    }

    /** What the process of its own does. */
    fun main(word: String): Nothing {
        try {
            val set = overServer()
            if (word != TRY) set(word.toInt())
            exitProcess(0)
        } catch (e: Throwable) {
            Log.w(HelperMain.TAG, "The screen of this phone cannot be darkened", e)
            exitProcess(1)
        }
    }

    private val setMode get() = Class.forName("android.view.SurfaceControl").getMethod("setDisplayPowerMode", IBinder::class.java, Int::class.javaPrimitiveType)

    private fun overSurface(): (Int) -> Unit {
        val token = Class.forName("android.view.SurfaceControl").getMethod("getInternalDisplayToken")
        val set = setMode
        return { mode -> set.invoke(null, token.invoke(null), mode) }
    }

    /** Since Android 14, the numbers of the screens are only known in the code of the system server. */
    private fun overServer(): (Int) -> Unit {
        val loader = Class.forName("com.android.internal.os.ClassLoaderFactory")
            .getDeclaredMethod("createClassLoader", String::class.java, String::class.java, String::class.java, ClassLoader::class.java, Int::class.javaPrimitiveType, Boolean::class.javaPrimitiveType, String::class.java)
            .invoke(null, System.getenv("SYSTEMSERVERCLASSPATH"), null, null, ClassLoader.getSystemClassLoader(), 0, true, null) as ClassLoader
        val control = loader.loadClass("com.android.server.display.DisplayControl")
        Runtime::class.java.getDeclaredMethod("loadLibrary0", Class::class.java, String::class.java).apply { isAccessible = true }.invoke(Runtime.getRuntime(), control, "android_servers")
        val token = control.getMethod("getPhysicalDisplayToken", Long::class.javaPrimitiveType)
        val tokens = (control.getMethod("getPhysicalDisplayIds").invoke(null) as LongArray).map { checkNotNull(token.invoke(null, it)) }
        check(tokens.isNotEmpty())
        val set = setMode
        return { mode -> tokens.forEach { set.invoke(null, it, mode) } }
    }
}
