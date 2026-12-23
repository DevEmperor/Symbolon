package net.devemperor.symbolon.features

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.widget.RemoteViews
import android.widget.Toast
import net.devemperor.symbolon.Hub
import net.devemperor.symbolon.MainActivity
import net.devemperor.symbolon.R

/** The commands of the PC on the home screen. One tap runs them, without opening the app. */
class CommandsWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) = ids.forEach { draw(context, manager, it) }

    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, options: Bundle) = draw(context, manager, id)

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != RUN) return super.onReceive(context, intent)
        val hub = Hub.of(context)
        val link = hub.links.value.find { it.id == intent.getStringExtra("pc") } ?: return
        val command = hub.pcControl.remembered(link.id).find { it.id == intent.getStringExtra("command") } ?: return
        if (link.connected) hub.pcControl.start(link, command)
        else Toast.makeText(context, context.getString(R.string.widget_not_connected, link.pc.name), Toast.LENGTH_SHORT).show()
    }

    companion object {
        private const val RUN = "net.devemperor.symbolon.RUN"
        private const val HEADER = 44
        private const val ROW = 44

        /** Something it shows has changed. */
        fun refresh(context: Context) {
            val manager = AppWidgetManager.getInstance(context) ?: return
            for (id in manager.getAppWidgetIds(ComponentName(context, CommandsWidget::class.java))) draw(context, manager, id)
        }

        private fun draw(context: Context, manager: AppWidgetManager, id: Int) {
            val hub = Hub.of(context)
            val link = hub.links.value.firstOrNull()
            val views = RemoteViews(context.packageName, R.layout.widget_commands)
            views.setOnClickPendingIntent(R.id.widget_title, open(context, null))
            views.removeAllViews(R.id.widget_rows)
            views.setTextViewText(R.id.widget_title, link?.pc?.name ?: context.getString(R.string.app_name))
            val commands = link?.let { hub.pcControl.remembered(it.id) }.orEmpty()
            views.setViewVisibility(R.id.widget_empty, if (commands.isEmpty()) View.VISIBLE else View.GONE)
            // upright, the height is the largest one Android names
            val height = manager.getAppWidgetOptions(id).getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, 180)
            for (command in commands.take(((height - HEADER) / ROW).coerceIn(1, 12))) {
                val row = RemoteViews(context.packageName, R.layout.widget_command)
                row.setTextViewText(R.id.widget_name, command.name)
                row.setTextViewText(R.id.widget_state, state(context, hub.pcControl.news(command).takeIf { link?.connected == true }))
                row.setOnClickPendingIntent(R.id.widget_row, if (command.ask) open(context, command) else run(context, link!!.id, command))
                views.addView(R.id.widget_rows, row)
            }
            manager.updateAppWidget(id, views)
        }

        private fun state(context: Context, run: CommandRun?) = when (run?.code) {
            null -> if (run == null) "" else context.getString(R.string.command_runs)
            0 -> context.getString(R.string.command_done)
            -1 -> context.getString(R.string.command_stopped)
            else -> context.getString(R.string.command_failed, run.code)
        }

        private fun run(context: Context, pc: String, command: PcCommand) = PendingIntent.getBroadcast(
            // the address only keeps the buttons apart
            context, 0, Intent(context, CommandsWidget::class.java).setAction(RUN).setData(Uri.fromParts("command", command.id, null)).putExtra("pc", pc).putExtra("command", command.id),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        /** The page with the commands. One that wants to be confirmed asks there. */
        private fun open(context: Context, command: PcCommand?) = PendingIntent.getActivity(
            context, 0, Intent(context, MainActivity::class.java).setData(Uri.fromParts("command", command?.id.orEmpty(), null)).putExtra("tab", "PC").putExtra("command", command?.id)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }
}
