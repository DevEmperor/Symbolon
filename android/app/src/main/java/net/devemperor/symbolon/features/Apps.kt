package net.devemperor.symbolon.features

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.LauncherActivityInfo
import android.content.pm.LauncherApps
import android.graphics.Bitmap
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.Process
import android.os.UserHandle
import android.os.UserManager
import android.provider.Settings
import android.util.Log
import androidx.core.graphics.drawable.toBitmap
import java.io.ByteArrayOutputStream
import java.util.concurrent.Executors
import net.devemperor.symbolon.Feature
import net.devemperor.symbolon.Hub
import net.devemperor.symbolon.PcLink
import net.devemperor.symbolon.R
import net.devemperor.symbolon.helper.IHelper
import net.devemperor.symbolon.net.Message
import org.json.JSONArray
import org.json.JSONObject

/** The apps of this phone, which the PC lists and opens. */
class Apps(hub: Hub) : Feature(hub) {
    private val worker = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private val launcher get() = context.getSystemService(LauncherApps::class.java)
    private val users get() = context.getSystemService(UserManager::class.java)
    /** What the PC was told last. */
    @Volatile private var known = emptyMap<String, LauncherActivityInfo>()
    private var watching = false

    private val changed = Runnable { if (known.isNotEmpty()) hub.broadcast("apps-changed") }
    private val callback = object : LauncherApps.Callback() {
        private fun change() {
            main.removeCallbacks(changed)
            main.postDelayed(changed, 1500)
        }

        override fun onPackageRemoved(name: String, user: UserHandle) = change()
        override fun onPackageAdded(name: String, user: UserHandle) = change()
        override fun onPackageChanged(name: String, user: UserHandle) {}
        override fun onPackagesAvailable(names: Array<out String>, user: UserHandle, replacing: Boolean) = change()
        override fun onPackagesUnavailable(names: Array<out String>, user: UserHandle, replacing: Boolean) = change()
    }

    override fun start() {
        if (watching) return
        watching = true
        launcher.registerCallback(callback, main)
    }

    override fun stop() {
        if (watching) launcher.unregisterCallback(callback)
        watching = false
    }

    override fun received(pc: PcLink, message: Message): Boolean {
        val body = message.body
        val work: () -> Unit = when (message.type) {
            "apps" -> ({ pc.send("apps", JSONObject().put("apps", list())) })
            "app-icons" -> ({
                val ids = body.getJSONArray("ids")
                for (i in 0 until ids.length()) known[ids.getString(i)]?.let { pc.send("app-icon", JSONObject().put("id", ids.getString(i)), icon(it)) }
            })
            "app-start" -> ({ pc.send("app-started", JSONObject().put("id", body.getString("id")).put("how", start(pc, body.getString("id")))) })
            "app-page" -> ({ page(pc, body.getString("id"), body.getString("what")) })
            else -> return false
        }
        if (hub.settings.value.apps) worker.execute { runCatching(work).onFailure { Log.w("Symbolon", "${message.type} failed", it) } }
        return true
    }

    /** The app of a work profile has the same name as the private one, so the number of the profile belongs to it. */
    private fun idOf(app: LauncherActivityInfo): String {
        val name = app.componentName.flattenToShortString()
        return if (app.user == Process.myUserHandle()) name else name + "#" + users.getSerialNumberForUser(app.user)
    }

    private fun list(): JSONArray {
        val all = LinkedHashMap<String, LauncherActivityInfo>()
        for (user in launcher.profiles) runCatching { launcher.getActivityList(null, user) }.getOrNull()?.forEach { if (it.applicationInfo.packageName != context.packageName) all[idOf(it)] = it }
        known = all
        return JSONArray(all.map { (id, app) ->
            JSONObject().put("id", id).put("name", app.label.toString()).put("own", app.applicationInfo.flags and ApplicationInfo.FLAG_SYSTEM == 0)
        })
    }

    private fun icon(app: LauncherActivityInfo): ByteArray = runCatching {
        ByteArrayOutputStream().also { app.getBadgedIcon(0).toBitmap(96, 96).compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
    }.getOrDefault(ByteArray(0))

    /** In the background, Android only lets apps open something that may draw over others. */
    private val mayOpen get() = hub.visible || Settings.canDrawOverlays(context)

    private fun start(pc: PcLink, id: String): String {
        val component = ComponentName.unflattenFromString(id.substringBefore('#')) ?: return "failed"
        val user = id.substringAfter('#', "").toLongOrNull()?.let(users::getUserForSerialNumber) ?: Process.myUserHandle()
        val app = known[id] ?: launcher.getActivityList(component.packageName, user).find { it.componentName == component } ?: return "failed"
        if (mayOpen) {
            lightUp(context)
            return if (runCatching { launcher.startMainActivity(component, user, null, null) }.isSuccess) "open" else "failed"
        }
        // a notification can only open the apps of this profile
        if (user != Process.myUserHandle()) return "failed"
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setComponent(component).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        hub.sharing.open(pc, intent, app.label.toString(), context.getString(R.string.app_from, pc.pc.name))
        return "waiting"
    }

    /** Opens it on a display of the helper. */
    fun startOn(helper: IHelper, id: String, display: Int): Boolean {
        val component = ComponentName.unflattenFromString(id.substringBefore('#')) ?: return false
        val user = id.substringAfter('#', "").toLongOrNull()?.let(users::getUserForSerialNumber) ?: Process.myUserHandle()
        // only what the launcher of this phone also opens
        val app = known[id] ?: launcher.getActivityList(component.packageName, user).find { it.componentName == component } ?: return false
        return helper.start(display, app.componentName.flattenToString(), user.hashCode())
    }

    private fun page(pc: PcLink, id: String, what: String) {
        val name = ComponentName.unflattenFromString(id.substringBefore('#'))?.packageName ?: return
        val uri = Uri.fromParts("package", name, null)
        val intent = Intent(if (what == "remove") Intent.ACTION_DELETE else Settings.ACTION_APPLICATION_DETAILS_SETTINGS, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        hub.sharing.open(pc, intent, known[id]?.label?.toString() ?: name, context.getString(R.string.app_from, pc.pc.name))
    }
}

/** Somebody who opens something from the PC wants to see it. */
@Suppress("DEPRECATION")
fun lightUp(context: Context) {
    val power = context.getSystemService(PowerManager::class.java)
    if (!power.isInteractive) power.newWakeLock(PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP, "symbolon:app").acquire(3000)
}
