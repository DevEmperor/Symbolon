package net.devemperor.symbolon.features

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.edit
import net.devemperor.symbolon.Hub
import net.devemperor.symbolon.R
import net.devemperor.symbolon.ui.Hint
import net.devemperor.symbolon.ui.Page
import net.devemperor.symbolon.ui.Section
import net.devemperor.symbolon.ui.SymbolonTheme

/** Which tools a widget shows. The home screen opens this when one is added, and later on by holding it. */
class WidgetActivity : ComponentActivity() {
    private val id by lazy { intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // whoever turns back does not get the widget
        setResult(RESULT_CANCELED, answer())
        val provider = AppWidgetManager.getInstance(this)?.getAppWidgetInfo(id)?.provider?.className
        val widget = Widgets.all.find { it.javaClass.name == provider } as? ToolsWidget ?: return finish()
        val before = Widgets.chosen(Hub.of(this), id)
        enableEdgeToEdge(SystemBarStyle.dark(Color.TRANSPARENT), SystemBarStyle.dark(Color.TRANSPARENT))
        setContent {
            SymbolonTheme { Surface(Modifier.fillMaxSize()) { if (widget is ToolWidget) One(before?.first()) else Some(before ?: widget.normal) } }
        }
    }

    private fun answer() = Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)

    private fun choose(tools: List<Tool>) {
        Hub.of(this).store.edit { putString(Widgets.key(id), tools.joinToString(" ") { it.name }) }
        Widgets.refresh(this)
        setResult(RESULT_OK, answer())
        finish()
    }

    @Composable
    private fun One(before: Tool?) = Page(stringResource(R.string.widget_choose_one), ::finish) {
        Tools({ it == before }, null) { choose(listOf(it)) }
    }

    @Composable
    private fun Some(before: List<Tool>) {
        var chosen by rememberSaveable { mutableStateOf(before.map { it.name }) }
        Page(stringResource(R.string.widget_choose_some), ::finish, buttons = {
            Button(onClick = { choose(Tool.entries.filter { it.name in chosen }) }, enabled = chosen.isNotEmpty()) { Text(stringResource(R.string.done)) }
        }) {
            Hint(stringResource(R.string.widget_choose_more))
            Tools({ it.name in chosen }, Role.Checkbox) { tool -> chosen = if (tool.name in chosen) chosen - tool.name else chosen + tool.name }
        }
    }

    @Composable
    private fun Tools(chosen: (Tool) -> Boolean, role: Role?, tapped: (Tool) -> Unit) {
        for ((group, tools) in Tool.entries.groupBy { it.group }) {
            Section(group.title)
            for (tool in tools) Row(
                Modifier.fillMaxWidth().toggleable(chosen(tool), role = role ?: Role.Button) { tapped(tool) }.heightIn(min = 52.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(painterResource(tool.icon), null, Modifier.size(24.dp), tint = if (role == null && chosen(tool)) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.size(18.dp))
                Text(stringResource(tool.title), Modifier.weight(1f).padding(vertical = 8.dp), fontSize = 16.sp)
                if (role != null) Checkbox(chosen(tool), null)
            }
        }
    }

    companion object {
        /** Opens as soon as the home screen has taken the widget. Android adds which one it is, so it must be able to change this. */
        fun after(context: Context): PendingIntent =
            PendingIntent.getBroadcast(context, 0, Intent(context, Added::class.java), PendingIntent.FLAG_UPDATE_CURRENT or if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
    }

    /** The home screen may not open the page itself, but this app may, because it is in front. */
    class Added : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val id = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
            runCatching { context.startActivity(Intent(context, WidgetActivity::class.java).putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        }
    }
}
