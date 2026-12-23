package net.devemperor.symbolon

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings as SystemSettings
import androidx.core.app.NotificationManagerCompat

/** What Android wants the user to allow. Some of it with a question, some on a page of the system settings. */
enum class Permission(val key: String, val runtime: List<String> = emptyList()) {
    NOTIFY("notify", if (Build.VERSION.SDK_INT >= 33) listOf(Manifest.permission.POST_NOTIFICATIONS) else emptyList()),
    BATTERY("background"),
    OVERLAY("overlay");

    fun granted(context: Context): Boolean = when (this) {
        BATTERY -> context.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(context.packageName)
        OVERLAY -> SystemSettings.canDrawOverlays(context)
        NOTIFY -> NotificationManagerCompat.from(context).areNotificationsEnabled()
        else -> runtime.all { context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }
    }

    /** The page of the system settings, for those that cannot be asked for directly. */
    @SuppressLint("BatteryLife")
    fun page(context: Context): Intent? {
        val self = Uri.fromParts("package", context.packageName, null)
        return when (this) {
            BATTERY -> Intent(SystemSettings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, self)
            OVERLAY -> Intent(SystemSettings.ACTION_MANAGE_OVERLAY_PERMISSION, self)
            NOTIFY -> Intent(SystemSettings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(SystemSettings.EXTRA_APP_PACKAGE, context.packageName)
        }
    }

    companion object {
        /** Everything Android knows about this app. */
        fun appPage(context: Context) =
            Intent(SystemSettings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
    }
}
