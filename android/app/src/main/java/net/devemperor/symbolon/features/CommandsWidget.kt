package net.devemperor.symbolon.features

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.view.View
import android.widget.RemoteViews
import net.devemperor.symbolon.Hub
import net.devemperor.symbolon.MainActivity
import net.devemperor.symbolon.R

/** The commands of the PC on the home screen. One tap runs them, without opening the app. */
class CommandsWidget : PcWidget(R.string.commands, R.string.widget_description) {
    override fun draw(context: Context, hub: Hub, id: Int, width: Int, height: Int): RemoteViews {
        val link = hub.links.value.firstOrNull()
        val views = views(context, R.layout.widget_commands)
        views.setOnClickPendingIntent(R.id.widget_title, open(context, "HOME".takeIf { link != null }))
        views.removeAllViews(R.id.widget_rows)
        views.setTextViewText(R.id.widget_title, link?.pc?.name ?: context.getString(R.string.app_name))
        views.colour(R.id.widget_title, context, hub)
        val commands = link?.let { hub.pcControl.remembered(it.id) }.orEmpty()
        views.setViewVisibility(R.id.widget_empty, if (commands.isEmpty()) View.VISIBLE else View.GONE)
        for (command in commands.take(((height - HEADER) / ROW).coerceIn(1, 12))) {
            val row = views(context, R.layout.widget_command)
            row.setTextViewText(R.id.widget_name, command.name)
            row.setTextViewText(R.id.widget_state, state(context, hub.pcControl.news(command).takeIf { link?.connected == true }))
            row.setOnClickPendingIntent(R.id.widget_row, if (command.ask) ask(context, command) else Tap(null, command.id).on(context))
            views.addView(R.id.widget_rows, row)
        }
        return views
    }

    private fun state(context: Context, run: CommandRun?) = when (run?.code) {
        null -> if (run == null) "" else context.getString(R.string.command_runs)
        0 -> context.getString(R.string.command_done)
        -1 -> context.getString(R.string.command_stopped)
        else -> context.getString(R.string.command_failed, run.code)
    }

    /** One that wants to be confirmed asks on the page with the commands. */
    private fun ask(context: Context, command: PcCommand) = PendingIntent.getActivity(
        context, 0, Intent(context, MainActivity::class.java).setData(Uri.fromParts("command", command.id, null)).putExtra("tab", "HOME").putExtra("command", command.id)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private companion object {
        const val HEADER = 44
        const val ROW = 44
    }
}
