package net.devemperor.symbolon.features

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Shader
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.View
import android.widget.RemoteViews
import androidx.compose.ui.graphics.toArgb
import androidx.core.content.edit
import androidx.core.graphics.createBitmap
import net.devemperor.symbolon.Hub
import net.devemperor.symbolon.MainActivity
import net.devemperor.symbolon.PcLink
import net.devemperor.symbolon.R
import net.devemperor.symbolon.ui.Theme

/** What this app offers for the home screen. A widget always belongs to the PC that is used first. */
abstract class PcWidget(val title: Int, val description: Int) : AppWidgetProvider() {
    /** [width] and [height] are those it has upright, in dp. */
    protected abstract fun draw(context: Context, hub: Hub, id: Int, width: Int, height: Int): RemoteViews

    fun draw(context: Context, manager: AppWidgetManager, id: Int) {
        val size = manager.getAppWidgetOptions(id)
        // upright, a widget is as wide as the smallest and as high as the largest size Android names
        val width = size.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 0).takeIf { it > 0 } ?: 250
        val height = size.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, 0).takeIf { it > 0 } ?: 110
        manager.updateAppWidget(id, draw(context, Hub.of(context), id, width, height))
    }

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) = ids.forEach { draw(context, manager, it) }
    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, options: Bundle) = draw(context, manager, id)
    override fun onDeleted(context: Context, ids: IntArray) = Hub.of(context).store.edit { for (id in ids) remove(Widgets.key(id)) }

    protected fun views(context: Context, layout: Int) = RemoteViews(context.packageName, layout)

    /** Words in the colour of the theme, whether the home screen is light or dark at the moment. */
    protected fun RemoteViews.colour(view: Int, context: Context, hub: Hub) {
        val settings = hub.settings.value
        val (light, dark) = listOf(false, true).map { Theme.find(context, settings.theme).colours(context, it, settings.ownTint).accent.toArgb() }
        if (Build.VERSION.SDK_INT >= 31) setColorInt(view, "setTextColor", light, dark)
        else setTextColor(view, if (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES) dark else light)
    }

    /** Opens the app. */
    protected fun open(context: Context, tab: String?): PendingIntent = PendingIntent.getActivity(
        context, 0, Intent(context, MainActivity::class.java).setData(Uri.fromParts("open", tab.orEmpty(), null)).putExtra("tab", tab).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    /** The size for the names of [tools], in pixels: smaller when a word would not fit into a button of [width] dp, as words are broken anywhere then. */
    protected fun letters(context: Context, tools: List<Tool>, width: Int): Float {
        val screen = context.resources.displayMetrics
        val paint = Paint().apply { textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 12f, screen) }
        val widest = tools.flatMap { context.getString(it.label).split(' ') }.maxOfOrNull { paint.measureText(it) } ?: 0f
        val room = (width - 5) * screen.density
        return if (widest <= room) paint.textSize else (paint.textSize * room / widest).coerceAtLeast(9 * screen.density)
    }

    /** A row of buttons, each of them [width] dp wide. [columns] may be more than there are tools. Without [letters] the names are left out. */
    protected fun row(context: Context, tools: List<Tool>, width: Int, letters: Float?, columns: Int = tools.size): RemoteViews {
        val row = views(context, R.layout.widget_tools_row)
        // as soon as one name needs a second line, all of them get one. Otherwise its sign would stand higher than the others
        val paint = Paint().apply { textSize = letters ?: 0f }
        val lines = tools.any { paint.measureText(context.getString(it.label)) > (width - 5) * context.resources.displayMetrics.density }
        for (place in 0 until columns) {
            val cell = views(context, R.layout.widget_tool)
            tools.getOrNull(place)?.let { tool ->
                val name = context.getString(tool.label)
                cell.setTextViewCompoundDrawables(R.id.widget_tool_name, 0, tool.icon, 0, 0)
                val short = lines && paint.measureText(name) <= (width - 5) * context.resources.displayMetrics.density
                cell.setTextViewText(R.id.widget_tool_name, if (letters == null) "" else if (short) "$name\n" else name)
                if (letters != null) cell.setTextViewTextSize(R.id.widget_tool_name, TypedValue.COMPLEX_UNIT_PX, letters)
                cell.setContentDescription(R.id.widget_tool, name)
                cell.setOnClickPendingIntent(R.id.widget_tool, Tap(tool).on(context))
            } ?: cell.setViewVisibility(R.id.widget_tool, View.INVISIBLE)
            row.addView(R.id.widget_tools_row, cell)
        }
        return row
    }
}

object Widgets {
    val all = listOf(ToolsWidget(), ToolWidget(), SendWidget(), CommandsWidget(), MediaWidget(), PcStateWidget())
    private val main = Handler(Looper.getMainLooper())
    private var waiting = false

    /** Something they show has changed. Much of it changes at the same time, or several times within a second. */
    fun refresh(context: Context) {
        main.post {
            if (waiting) return@post
            waiting = true
            main.postDelayed({
                waiting = false
                val manager = AppWidgetManager.getInstance(context) ?: return@postDelayed
                for (widget in all) for (id in manager.getAppWidgetIds(ComponentName(context, widget.javaClass))) widget.draw(context, manager, id)
            }, 200)
        }
    }

    /** Where the choice for a widget is kept. */
    fun key(id: Int) = "widget $id"

    fun chosen(hub: Hub, id: Int) = hub.store.getString(key(id), null)?.split(' ')?.mapNotNull(Tool::named)?.takeIf { it.isNotEmpty() }
}

/** A choice of tools. As many as there is room for are shown. */
open class ToolsWidget(
    title: Int = R.string.widget_tools, description: Int = R.string.widget_tools_more,
    val normal: List<Tool> = listOf(Tool.TOUCHPAD, Tool.AIR, Tool.KEYBOARD, Tool.REMOTE, Tool.TERMINAL),
) : PcWidget(title, description) {
    override fun draw(context: Context, hub: Hub, id: Int, width: Int, height: Int): RemoteViews {
        val tools = Widgets.chosen(hub, id) ?: normal
        val across = ((width - 12) / CELL).coerceAtLeast(1)
        val down = ((height - 12) / CELL).coerceAtLeast(1)
        val shown = tools.take(across * down)
        val rows = (shown.size + across - 1) / across
        // seven of them are four and three, and not five and two
        val columns = (shown.size + rows - 1) / rows
        val views = views(context, R.layout.widget_tools)
        views.removeAllViews(android.R.id.background)
        val each = (width - 12) / columns
        val letters = if (height / rows >= 56) letters(context, shown, each) else null
        for (part in shown.chunked(columns)) views.addView(android.R.id.background, row(context, part, each, letters, columns))
        return views
    }

    private companion object {
        /** What a button needs with its name, in dp. */
        const val CELL = 62
    }
}

/** One tool, as small as an app icon. */
class ToolWidget : ToolsWidget(R.string.widget_tool, R.string.widget_tool_more, listOf(Tool.TOUCHPAD))

class SendWidget : ToolsWidget(R.string.widget_send, R.string.widget_send_more, listOf(Tool.SEND_FILES, Tool.SEND_CLIPBOARD, Tool.GET_CLIPBOARD))

/** How the PC is, and what can be done with it. */
class PcStateWidget : PcWidget(R.string.tab_pc, R.string.widget_pc_more) {
    override fun draw(context: Context, hub: Hub, id: Int, width: Int, height: Int): RemoteViews {
        val link = hub.links.value.firstOrNull()
        val views = views(context, R.layout.widget_pc)
        views.setTextViewText(R.id.widget_title, link?.pc?.name ?: context.getString(R.string.app_name))
        views.colour(R.id.widget_title, context, hub)
        views.setTextViewText(R.id.widget_state, state(context, hub, link))
        views.setOnClickPendingIntent(R.id.widget_head, open(context, "HOME".takeIf { link != null }))
        views.removeAllViews(R.id.widget_rows)
        val tools = tools(hub, link).take((width - 12) / 62)
        val room = height >= 104 && tools.isNotEmpty()
        views.setViewVisibility(R.id.widget_rows, if (room) View.VISIBLE else View.GONE)
        val each = (width - 12) / tools.size.coerceAtLeast(1)
        if (room) views.addView(R.id.widget_rows, row(context, tools, each, letters(context, tools, each)))
        return views
    }

    private fun state(context: Context, hub: Hub, link: PcLink?): String {
        if (link == null) return context.getString(R.string.no_pc)
        if (!link.connected) return context.getString(R.string.widget_apart)
        val info = hub.pcStatus.info.value[link.id] ?: PcInfo()
        return listOfNotNull(
            context.getString(if (info.locked) R.string.widget_locked else R.string.widget_connected),
            info.battery?.let { context.getString(if (info.charging) R.string.widget_charging else R.string.widget_battery, it) },
        ).joinToString()
    }

    private fun tools(hub: Hub, link: PcLink?): List<Tool> {
        if (link == null) return emptyList()
        if (!link.connected) return listOf(Tool.WAKE).filter { link.pc.macs.isNotEmpty() }
        val info = hub.pcStatus.info.value[link.id] ?: PcInfo()
        val lock = if (info.locked && "unlock" in info.power) Tool.UNLOCK else Tool.LOCK
        return listOf(lock) + listOf(Tool.SCREEN_OFF, Tool.SLEEP).filter { it.power in info.power } + Tool.RING + listOf(Tool.RESTART, Tool.SHUTDOWN).filter { it.power in info.power }
    }
}

/** What the PC plays. */
class MediaWidget : PcWidget(R.string.remote_media, R.string.widget_media_more) {
    override fun draw(context: Context, hub: Hub, id: Int, width: Int, height: Int): RemoteViews {
        val link = hub.links.value.firstOrNull()
        val there = link?.connected == true
        val player = hub.media.players.value[link?.id]?.firstOrNull()
        val high = height >= 104
        val views = views(context, if (high) R.layout.widget_media else R.layout.widget_media_flat)
        val name = link?.pc?.name ?: context.getString(R.string.app_name)
        views.setTextViewText(R.id.widget_title, player?.title?.ifEmpty { player.name } ?: context.getString(if (there) R.string.widget_media_nothing else R.string.widget_apart))
        views.setTextViewText(R.id.widget_state, player?.let { it.artist.ifEmpty { it.name } } ?: name)
        views.setOnClickPendingIntent(R.id.widget_head, open(context, "REMOTE".takeIf { link != null }))
        val cover = player?.let { hub.media.covers.value[it.art] }
        views.setViewVisibility(R.id.widget_cover, if (cover != null && width >= 180) View.VISIBLE else View.GONE)
        if (cover != null) views.setImageViewBitmap(R.id.widget_cover, rounded(cover))

        fun button(view: Int, tool: Tool, shown: Boolean) {
            views.setViewVisibility(view, if (shown) View.VISIBLE else View.GONE)
            views.setOnClickPendingIntent(view, Tap(tool).on(context))
        }
        button(R.id.widget_previous, Tool.PREVIOUS, player?.canPrevious == true)
        button(R.id.widget_play, Tool.PLAY, player != null)
        button(R.id.widget_next, Tool.NEXT, player?.canNext == true)
        val volume = there && hub.media.sound.value[link?.id]?.output != null && (width >= 230 || player == null)
        button(R.id.widget_quieter, Tool.QUIETER, volume)
        button(R.id.widget_louder, Tool.LOUDER, volume)
        val playing = player?.playing == true
        views.setImageViewResource(R.id.widget_play, if (playing) R.drawable.ic_pause else R.drawable.ic_play)
        views.setContentDescription(R.id.widget_play, context.getString(if (playing) R.string.remote_pause else R.string.remote_play))
        return views
    }

    private var last: Pair<Bitmap, Bitmap>? = null

    /** Small, because it is handed over to another program each time. */
    private fun rounded(cover: Bitmap): Bitmap {
        last?.let { (from, to) -> if (from === cover) return to }
        val side = 270
        val scale = side / minOf(cover.width, cover.height).toFloat()
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        paint.shader = BitmapShader(cover, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
            setLocalMatrix(Matrix().apply {
                setScale(scale, scale)
                postTranslate((side - cover.width * scale) / 2, (side - cover.height * scale) / 2)
            })
        }
        return createBitmap(side, side).also { image ->
            Canvas(image).drawRoundRect(0f, 0f, side.toFloat(), side.toFloat(), 32f, 32f, paint)
            last = cover to image
        }
    }
}
