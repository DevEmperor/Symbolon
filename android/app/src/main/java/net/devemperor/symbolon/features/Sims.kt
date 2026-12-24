package net.devemperor.symbolon.features

import android.Manifest
import android.annotation.SuppressLint
import android.content.pm.PackageManager
import android.os.Build
import android.telecom.PhoneAccountHandle
import android.telecom.TelecomManager
import android.telephony.SmsManager
import android.telephony.SubscriptionManager
import android.telephony.TelephonyManager
import java.util.concurrent.Executor
import net.devemperor.symbolon.Feature
import net.devemperor.symbolon.Hub
import net.devemperor.symbolon.PcLink
import org.json.JSONArray
import org.json.JSONObject

/** The SIM cards, for a phone with more than one: the PC lets its user choose which one writes and calls. */
@SuppressLint("MissingPermission")
class Sims(hub: Hub) : Feature(hub) {
    private val manager: SubscriptionManager? get() = context.getSystemService(SubscriptionManager::class.java)
    private val allowed get() = context.checkSelfPermission(Manifest.permission.READ_PHONE_STATE) == PackageManager.PERMISSION_GRANTED
    private var told: String? = null
    private var watching = false

    // created only once the permission is there, on old versions of Android it would throw otherwise
    private val listener by lazy {
        object : SubscriptionManager.OnSubscriptionsChangedListener() {
            override fun onSubscriptionsChanged() = tell()
        }
    }

    override fun appeared() = watch()
    override fun connected(pc: PcLink) {
        watch()
        pc.send("sims", describe())
    }

    private fun watch() {
        if (!allowed) return
        if (!watching && Build.VERSION.SDK_INT >= 30) {
            watching = runCatching { manager?.addOnSubscriptionsChangedListener(Executor { it.run() }, listener) }.isSuccess
        }
        tell()
    }

    override fun stop() {
        if (watching) runCatching { manager?.removeOnSubscriptionsChangedListener(listener) }
        watching = false
    }

    /** Only if something has changed: Android calls for all kinds of reasons. */
    @Synchronized
    private fun tell() {
        val now = describe()
        if (now.toString() == told) return
        told = now.toString()
        hub.broadcast("sims", now)
    }

    private fun describe(): JSONObject {
        val cards = if (!allowed) emptyList() else runCatching { manager?.activeSubscriptionInfoList }.getOrNull().orEmpty().sortedBy { it.simSlotIndex }
        val names = simNames(cards.map { it.displayName?.toString().orEmpty() })
        return JSONObject()
            .put("sims", JSONArray(cards.mapIndexed { i, card -> JSONObject().put("id", card.subscriptionId).put("name", names[i]) }))
            .put("sms", SubscriptionManager.getDefaultSmsSubscriptionId())
            .put("call", SubscriptionManager.getDefaultVoiceSubscriptionId())
            .put("mms", hub.messages.mmsLimit())
    }

    /** For a card that is not there any more, the usual one. */
    fun writer(sim: Int): SmsManager? {
        val usual = if (Build.VERSION.SDK_INT >= 31) context.getSystemService(SmsManager::class.java) else @Suppress("DEPRECATION") SmsManager.getDefault()
        if (!allowed || runCatching { manager?.getActiveSubscriptionInfo(sim) }.getOrNull() == null) return usual
        return if (Build.VERSION.SDK_INT >= 31) usual?.createForSubscriptionId(sim) else @Suppress("DEPRECATION") SmsManager.getSmsManagerForSubscriptionId(sim)
    }

    /** What the phone app knows this card as, or null for the usual one. */
    fun caller(sim: Int): PhoneAccountHandle? {
        if (!allowed || sim < 0) return null
        val telephony = context.getSystemService(TelephonyManager::class.java)
        val accounts = runCatching { context.getSystemService(TelecomManager::class.java).callCapablePhoneAccounts }.getOrNull().orEmpty()
        return accounts.find { account -> if (Build.VERSION.SDK_INT >= 30) runCatching { telephony.getSubscriptionId(account) }.getOrNull() == sim else account.id == sim.toString() }
    }
}

/** Two cards of the same network have the same name, and a card may have none. */
internal fun simNames(names: List<String>) = names.mapIndexed { i, name -> if (name.isBlank()) "SIM ${i + 1}" else if (names.count { it == name } > 1) "$name ${i + 1}" else name }
