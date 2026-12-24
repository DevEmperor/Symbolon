package net.devemperor.symbolon

import android.Manifest
import android.accessibilityservice.AccessibilityServiceInfo
import android.annotation.SuppressLint
import android.app.AppOpsManager
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.PowerManager
import android.provider.Settings as SystemSettings
import android.view.accessibility.AccessibilityManager
import androidx.core.app.NotificationManagerCompat
import net.devemperor.symbolon.features.NotificationListener
import net.devemperor.symbolon.features.Notifications
import net.devemperor.symbolon.features.PhoneControlService

/** What Android wants the user to allow. Some of it with a question, some on a page of the system settings. */
enum class Permission(val key: String, val title: Int, val reason: Int, val runtime: List<String> = emptyList()) {
    NOTIFY(
        "notify", R.string.permission_notify, R.string.permission_notify_why,
        if (Build.VERSION.SDK_INT >= 33) listOf(Manifest.permission.POST_NOTIFICATIONS) else emptyList(),
    ),
    BATTERY("background", R.string.permission_background, R.string.permission_background_why),
    CALLS(
        "calls", R.string.permission_calls, R.string.permission_calls_why,
        listOf(Manifest.permission.READ_PHONE_STATE, Manifest.permission.READ_CALL_LOG, Manifest.permission.ANSWER_PHONE_CALLS),
    ),
    CONTACTS("contacts", R.string.permission_contacts, R.string.permission_contacts_why, listOf(Manifest.permission.READ_CONTACTS)),
    SMS("sms", R.string.permission_sms, R.string.permission_sms_why, listOf(Manifest.permission.READ_SMS, Manifest.permission.SEND_SMS)),
    NOTIFICATIONS("notifications", R.string.permission_notifications, R.string.permission_notifications_why),
    FILES(
        "files", R.string.permission_files, R.string.permission_files_why,
        if (Build.VERSION.SDK_INT < 30) listOf(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE) else emptyList(),
    ),
    OVERLAY("overlay", R.string.permission_overlay, R.string.permission_overlay_why),
    CONTROL("control", R.string.permission_control, R.string.permission_control_why),
    QUIET("quiet", R.string.permission_quiet, R.string.permission_quiet_why),
    SETTINGS("settings", R.string.permission_settings, R.string.permission_settings_why);

    /** What Android is asked for together. Without the last one, a call from the PC only opens the phone app with the number. */
    val asks get() = if (this == CALLS) runtime + Manifest.permission.CALL_PHONE else runtime

    /** Samsung only lets its own apps open the page with this one, and the page before it does not name Symbolon. */
    val hidden get() = this == CONTROL && Build.MANUFACTURER.equals("samsung", ignoreCase = true)

    @SuppressLint("NewApi")
    fun granted(context: Context): Boolean = when {
        this == BATTERY -> context.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(context.packageName)
        this == OVERLAY -> SystemSettings.canDrawOverlays(context)
        this == NOTIFY -> NotificationManagerCompat.from(context).areNotificationsEnabled()
        this == QUIET -> context.getSystemService(NotificationManager::class.java).isNotificationPolicyAccessGranted
        this == SETTINGS -> SystemSettings.System.canWrite(context)
        this == NOTIFICATIONS -> Notifications.allowed(context)
        this == CONTROL -> context.getSystemService(AccessibilityManager::class.java)
            .getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK).any { it.resolveInfo.serviceInfo.packageName == context.packageName }
        this == FILES && runtime.isEmpty() -> Environment.isExternalStorageManager()
        else -> runtime.all { context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }
    }

    /** The page of the system settings, for those that cannot be asked for directly. */
    @SuppressLint("BatteryLife", "InlinedApi")
    fun page(context: Context): Intent {
        val self = Uri.fromParts("package", context.packageName, null)
        return when (this) {
            BATTERY -> Intent(SystemSettings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, self)
            OVERLAY -> Intent(SystemSettings.ACTION_MANAGE_OVERLAY_PERMISSION, self)
            SETTINGS -> Intent(SystemSettings.ACTION_MANAGE_WRITE_SETTINGS, self)
            // the page of this app alone is only known by its name
            QUIET -> Intent("android.settings.NOTIFICATION_POLICY_ACCESS_DETAIL_SETTINGS", self).takeIf { it.resolveActivity(context.packageManager) != null }
                ?: Intent(SystemSettings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)
            NOTIFY -> Intent(SystemSettings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(SystemSettings.EXTRA_APP_PACKAGE, context.packageName)
            FILES -> if (Build.VERSION.SDK_INT >= 30) Intent(SystemSettings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, self) else appPage(context)
            NOTIFICATIONS -> {
                val service = ComponentName(context, NotificationListener::class.java).flattenToString()
                if (Build.VERSION.SDK_INT >= 30) {
                    Intent(SystemSettings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS).putExtra(SystemSettings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, service)
                } else {
                    Intent(SystemSettings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
                }
            }
            CONTROL -> {
                // the extras make Android scroll to the entry and let it light up
                val service = ComponentName(context, PhoneControlService::class.java).flattenToString()
                Intent(SystemSettings.ACTION_ACCESSIBILITY_SETTINGS).putExtra(":settings:fragment_args_key", service)
                    .putExtra(":settings:show_fragment_args", Bundle().apply { putString(":settings:fragment_args_key", service) })
            }
            else -> appPage(context)
        }
    }

    companion object {
        /** Everything Android knows about this app. */
        fun appPage(context: Context) =
            Intent(SystemSettings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))

        /** Android locks some permissions for apps that do not come from a store, until the user unlocks them in the app info. */
        fun locked(context: Context): Boolean {
            if (Build.VERSION.SDK_INT < 33) return false
            val mode = runCatching {
                context.getSystemService(AppOpsManager::class.java)
                    .unsafeCheckOpNoThrow("android:access_restricted_settings", context.applicationInfo.uid, context.packageName)
            }.getOrDefault(AppOpsManager.MODE_DEFAULT)
            return mode == AppOpsManager.MODE_ERRORED || mode == AppOpsManager.MODE_IGNORED
        }
    }
}
