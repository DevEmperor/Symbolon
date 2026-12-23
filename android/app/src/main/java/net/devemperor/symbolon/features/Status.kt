package net.devemperor.symbolon.features

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.telephony.TelephonyManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import net.devemperor.symbolon.Feature
import net.devemperor.symbolon.Hub
import net.devemperor.symbolon.PcLink
import net.devemperor.symbolon.net.Message
import org.json.JSONObject

/** Tells the PC how full the battery is and how good the mobile network. */
class Status(hub: Hub) : Feature(hub) {
    private var battery: JSONObject? = null
    private var signal: JSONObject? = null
    private var registered = false

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
            val now = JSONObject()
                .put("level", intent.getIntExtra(BatteryManager.EXTRA_LEVEL, 0) * 100 / scale)
                .put("charging", intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0)
            if (now.toString() != battery?.toString()) {
                battery = now
                if (hub.settings.value.battery) hub.broadcast("battery", now)
            }
            // the battery reports often enough to look at the network at the same time
            val network = measureSignal()
            if (network.toString() != signal?.toString()) {
                signal = network
                hub.broadcast("signal", network)
            }
        }
    }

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
        context.registerReceiver(receiver, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
    }

    override fun stop() {
        if (registered) context.unregisterReceiver(receiver)
        registered = false
    }

    override fun connected(pc: PcLink) {
        if (hub.settings.value.battery) battery?.let { pc.send("battery", JSONObject(it.toString())) }
        signal?.let { pc.send("signal", JSONObject(it.toString())) }
    }
}

/** What the PC tells about itself. */
data class PcInfo(val battery: Int? = null, val charging: Boolean = false, val locked: Boolean = false, val ringing: Boolean = false)

class PcStatus(hub: Hub) : Feature(hub) {
    /** By the id of the PC. */
    val info = MutableStateFlow<Map<String, PcInfo>>(emptyMap())

    private fun change(pc: PcLink, change: (PcInfo) -> PcInfo) = info.update { it + (pc.id to change(it[pc.id] ?: PcInfo())) }

    override fun received(pc: PcLink, message: Message): Boolean {
        val body = message.body
        when (message.type) {
            "pc-status" -> change(pc) {
                it.copy(battery = if (body.has("battery")) body.getInt("battery") else null, charging = body.optBoolean("charging"), locked = body.optBoolean("locked"))
            }
            "pc-ringing" -> change(pc) { it.copy(ringing = body.optBoolean("on")) }
            else -> return false
        }
        return true
    }

    override fun disconnected(pc: PcLink) = info.update { it - pc.id }

    fun ring(pc: PcLink, on: Boolean) = pc.send("ring-pc", JSONObject().put("on", on))
}
