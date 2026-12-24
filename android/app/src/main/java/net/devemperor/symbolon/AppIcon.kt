package net.devemperor.symbolon

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Canvas
import androidx.core.graphics.createBitmap
import androidx.core.graphics.drawable.IconCompat
import net.devemperor.symbolon.ui.Theme

/**
 * The icon on the home screen, in the colour of the theme. Android reads it from the manifest, which therefore has a way into
 * the app for every tint. Exactly one of them is switched on.
 */
object AppIcon {
    private fun way(context: Context, tint: String) = ComponentName(context, "${context.packageName}.Icon${tint.replaceFirstChar(Char::uppercase)}")

    /** Only while nothing of the app is to be seen: some launchers close what was opened by the way that disappears. True if the icon is another one now. */
    fun fit(hub: Hub): Boolean {
        val context = hub.app
        val wanted = tint(hub).id
        val packages = context.packageManager
        fun set(tint: String, on: Boolean): Boolean {
            val state = if (on) PackageManager.COMPONENT_ENABLED_STATE_ENABLED else PackageManager.COMPONENT_ENABLED_STATE_DISABLED
            val before = packages.getComponentEnabledSetting(way(context, tint))
            val usual = if (tint == USUAL) PackageManager.COMPONENT_ENABLED_STATE_ENABLED else PackageManager.COMPONENT_ENABLED_STATE_DISABLED
            if ((if (before == PackageManager.COMPONENT_ENABLED_STATE_DEFAULT) usual else before) == state) return false
            packages.setComponentEnabledSetting(way(context, tint), state, PackageManager.DONT_KILL_APP)
            return true
        }
        // first the new one, so that there is always a way in
        val changed = set(wanted, true)
        for (tint in Theme.book(context).tints) if (tint.id != wanted) set(tint.id, false)
        return changed
    }

    /** A PC in the share sheet, in the same colour. */
    fun pc(hub: Hub): IconCompat {
        val size = (108 * hub.app.resources.displayMetrics.density).toInt()
        val picture = createBitmap(size, size)
        Canvas(picture).apply {
            drawColor(colour(hub))
            hub.app.getDrawable(R.drawable.ic_shortcut_pc)?.run {
                setBounds(0, 0, size, size)
                draw(this@apply)
            }
        }
        return IconCompat.createWithAdaptiveBitmap(picture)
    }

    /** For what Android paints itself, such as the sign of a notification. */
    fun colour(hub: Hub) = tint(hub).icon

    private fun tint(hub: Hub) = hub.settings.value.let { Theme.find(hub.app, it.theme).tint(hub.app, it.ownTint) }

    /** The one that the manifest switches on. */
    private const val USUAL = "24"
}
