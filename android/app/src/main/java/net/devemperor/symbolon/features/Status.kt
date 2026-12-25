package net.devemperor.symbolon.features

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.PowerManager
import android.os.SystemClock
import android.telephony.TelephonyManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import net.devemperor.symbolon.Feature
import net.devemperor.symbolon.Hub
import net.devemperor.symbolon.MainActivity
import net.devemperor.symbolon.Notes
import net.devemperor.symbolon.PcLink
import net.devemperor.symbolon.Permission
import net.devemperor.symbolon.R
import net.devemperor.symbolon.Screen
import net.devemperor.symbolon.net.Message
import org.json.JSONObject

/** Tells the PC how full the battery is and how good the mobile network. */
class Status(hub: Hub) : Feature(hub) {
    private var battery: JSONObject? = null
    private var signal: JSONObject? = null
    private var registered = false
    private val power = context.getSystemService(PowerManager::class.java)

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                Intent.ACTION_SCREEN_ON, PowerManager.ACTION_DEVICE_IDLE_MODE_CHANGED -> return hub.roused()
                PowerManager.ACTION_POWER_SAVE_MODE_CHANGED -> return tell(battery ?: return)
            }
            val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
            tell(JSONObject()
                .put("level", intent.getIntExtra(BatteryManager.EXTRA_LEVEL, 0) * 100 / scale)
                .put("charging", intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0))
            // the battery reports often enough to look at the network at the same time
            val network = measureSignal()
            if (network.toString() != signal?.toString()) {
                signal = network
                hub.broadcast("signal", network)
            }
        }
    }

    /** [state] is the level, and whether it charges. The PC also hears that the connection may end with the screen, and can say why. */
    private fun tell(state: JSONObject) {
        val now = JSONObject(state.toString()).put("saving", power.isPowerSaveMode && !Permission.BATTERY.granted(context))
        if (now.toString() == battery?.toString()) return
        battery = now
        if (hub.settings.value.battery) hub.broadcast("battery", now)
    }

    /** Somebody may have made this app an exception. */
    override fun appeared() = battery?.let(::tell) ?: Unit

    private fun measureSignal(): JSONObject {
        val phone = context.getSystemService(TelephonyManager::class.java)
        val result = JSONObject()
        if (phone.simState != TelephonyManager.SIM_STATE_READY) return result
        val level = runCatching { phone.signalStrength?.level }.getOrNull() ?: return result
        return result.put("network", phone.networkOperatorName.orEmpty()).put("bars", level)
    }

    override fun start() {
        if (registered) return
        registered = true
        context.registerReceiver(receiver, IntentFilter(Intent.ACTION_BATTERY_CHANGED).apply {
            for (action in listOf(Intent.ACTION_SCREEN_ON, PowerManager.ACTION_DEVICE_IDLE_MODE_CHANGED, PowerManager.ACTION_POWER_SAVE_MODE_CHANGED)) addAction(action)
        })
    }

    override fun stop() {
        if (registered) context.unregisterReceiver(receiver)
        registered = false
    }

    /** The setting was changed: without a level, the PC shows none. */
    fun switched() = hub.broadcast("battery", battery.takeIf { hub.settings.value.battery } ?: JSONObject().put("level", -1))

    override fun connected(pc: PcLink) {
        if (hub.settings.value.battery) battery?.let { pc.send("battery", JSONObject(it.toString())) }
        signal?.let { pc.send("signal", JSONObject(it.toString())) }
    }
}

/** What the PC tells about itself. */
data class PcInfo(
    val battery: Int? = null,
    val charging: Boolean = false,
    val locked: Boolean = false,
    val ringing: Boolean = false,
    /** The PC lets its files be seen. */
    val files: Boolean = false,
    /** Its screen can be seen here. */
    val screen: Boolean = false,
    /** It has a camera, and that one as well. */
    val camera: Boolean = false,
    /** What it can do of "sleep", "restart", "shutdown", "screen-off" and "unlock". */
    val power: Set<String> = emptySet(),
    val awake: Boolean = false,
    /** Width of its screen by the height. */
    val shape: Float = 16f / 9,
    /** What it will do by itself, and when, by the clock of this phone since its start. */
    val plan: String = "",
    val planAt: Long = 0,
    /** What it can do that way: "pause", "lock", "screen-off", "sleep" and "shutdown". */
    val plans: Set<String> = emptySet(),
)

/** What the PC tells about itself, and short messages from it. */
class PcStatus(hub: Hub) : Feature(hub) {
    /** By the id of the PC. */
    val info = MutableStateFlow<Map<String, PcInfo>>(emptyMap())

    private fun change(pc: PcLink, change: (PcInfo) -> PcInfo) {
        info.update { it + (pc.id to change(it[pc.id] ?: PcInfo())) }
        Widgets.refresh(context)
    }

    override fun received(pc: PcLink, message: Message): Boolean {
        val body = message.body
        when (message.type) {
            "pc-status" -> change(pc) {
                it.copy(
                    plan = body.optString("plan"), planAt = SystemClock.elapsedRealtime() + body.optLong("planIn"), plans = body.optString("plans").split(' ').filter(String::isNotEmpty).toSet(),
                    battery = if (body.has("battery")) body.getInt("battery") else null, charging = body.optBoolean("charging"), locked = body.optBoolean("locked"),
                    files = body.optBoolean("files"), screen = body.optBoolean("screen"), camera = body.optBoolean("camera"), power = body.optString("power").split(' ').filter(String::isNotEmpty).toSet(), awake = body.optBoolean("awake"),
                    shape = if (body.optInt("height") > 0) (body.optInt("width").toFloat() / body.optInt("height")).coerceIn(0.3f, 4f) else 16f / 9,
                )
            }.also { warn(pc) }
            "pc-ringing" -> change(pc) { it.copy(ringing = body.optBoolean("on")) }
            "ping" -> Notes.show(context, "ping", Notes.builder(context, Notes.RECEIVED)
                .setContentTitle(pc.pc.name)
                .setContentText(message.text("text").ifEmpty { context.getString(R.string.ping) })
                .setAutoCancel(true)
                .build())
            "ask-permission" -> askFor(pc)
            else -> return false
        }
        return true
    }

    /** The PCs whose battery is running low, and that this phone has told about. */
    private val low = mutableSetOf<String>()

    /** Once, until it is plugged in: one often sits in another room while it runs empty. */
    @Synchronized
    private fun warn(pc: PcLink) {
        val now = info.value[pc.id] ?: return
        val level = now.battery
        if (level == null || now.charging || level > LOW + 5) {
            if (low.remove(pc.id)) Notes.cancel(context, "low-${pc.id}")
            return
        }
        if (level > LOW || !hub.settings.value.pcBattery || !low.add(pc.id)) return
        Notes.show(context, "low-${pc.id}", Notes.builder(context, Notes.PC)
            .setContentTitle(context.getString(R.string.pc_low, pc.pc.name))
            .setContentText(context.getString(R.string.pc_low_more, level))
            .setAutoCancel(true)
            .build())
    }

    /** Something on the PC needs a permission: shows the page with all of them. */
    private fun askFor(pc: PcLink) {
        val page = Intent(context, MainActivity::class.java).putExtra("screen", Screen.SET_PERMISSIONS.name).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (hub.visible || Permission.OVERLAY.granted(context)) {
            if (runCatching { context.startActivity(page) }.isSuccess) return
        }
        val open = PendingIntent.getActivity(context, Notes.OPEN_PERMISSIONS, page, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        Notes.show(context, "permission", Notes.builder(context, Notes.RECEIVED)
            .setContentTitle(context.getString(R.string.permission_wanted, pc.pc.name))
            .setContentText(context.getString(R.string.permission_wanted_more))
            .setContentIntent(open)
            .setAutoCancel(true)
            .build())
    }

    override fun disconnected(pc: PcLink) = info.update { it - pc.id }

    private companion object { const val LOW = 15 }

    fun ring(pc: PcLink, on: Boolean) = pc.send("ring-pc", JSONObject().put("on", on))
}
