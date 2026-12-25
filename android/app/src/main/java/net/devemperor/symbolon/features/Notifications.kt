package net.devemperor.symbolon.features

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationManager
import android.app.RemoteInput
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.drawable.Icon
import android.os.Bundle
import android.provider.Telephony
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.edit
import androidx.core.graphics.drawable.toBitmap
import java.io.ByteArrayOutputStream
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.MutableStateFlow
import net.devemperor.symbolon.Feature
import net.devemperor.symbolon.Hub
import net.devemperor.symbolon.Notes
import net.devemperor.symbolon.PcLink
import net.devemperor.symbolon.R
import net.devemperor.symbolon.net.Message
import org.json.JSONArray
import org.json.JSONObject

/** Android hands every notification of the phone to this service once the user has allowed it. */
class NotificationListener : NotificationListenerService() {
    private val notifications get() = Hub.of(this).notifications

    override fun onListenerConnected() = notifications.listening(this)
    override fun onListenerDisconnected() = notifications.listening(null)
    override fun onNotificationPosted(note: StatusBarNotification) = notifications.posted(note)
    override fun onNotificationRemoved(note: StatusBarNotification) = notifications.gone(note)
}

/** How much of the notifications of an app the PC gets to see. */
enum class Share { ALL, NAME, NONE }

/** The notifications of the phone on the PC, with their buttons and answers, and those of the PC here. */
class Notifications(hub: Hub) : Feature(hub) {
    private var listener: NotificationListener? = null
    private val worker = Executors.newSingleThreadScheduledExecutor()
    /** What the PCs know, to leave out updates that change nothing. */
    private val sent = HashMap<String, String>()
    /** The apps that are not shared completely, by package. */
    val limited = MutableStateFlow(loadLimited())

    /** Other parts of this app that depend on the same permission. */
    var onListening: (NotificationListener?) -> Unit = {}

    fun listening(service: NotificationListener?) {
        listener = service
        onListening(service)
        if (service != null) hub.links.value.filter { it.connected }.forEach(::sendAll)
    }

    override fun appeared() {
        // after an update of the app, Android sometimes forgets to connect the service again
        if (listener == null && allowed(context)) NotificationListenerService.requestRebind(ComponentName(context, NotificationListener::class.java))
    }

    override fun connected(pc: PcLink) = sendAll(pc)

    /** Other apps fill their notifications in the strangest ways. None of them may end this app. */
    private fun work(task: () -> Unit) = worker.execute { runCatching(task).onFailure { Log.w("Symbolon", "Notification failed", it) } }

    private fun sendAll(pc: PcLink) = work {
        val all = active()
        pc.send("notifications", JSONObject().put("keys", JSONArray(all.map { it.key })))
        for (note in all.sortedBy { it.postTime }) describe(note)?.let { (body, picture) -> pc.send("notification", body.put("known", true), picture) }
        val now = if (hub.settings.value.notifications) runCatching { listener?.activeNotifications }.getOrNull().orEmpty().filter { runs(it) } else emptyList()
        for (key in running.keys.filter { key -> now.none { it.key == key } }) {
            running -= key
            hub.broadcast("live", JSONObject().put("key", key).put("gone", true))
        }
        for (note in now) {
            running.getOrPut(note.key) { "" to 0L }
            sayRunning(note, pc)
        }
    }

    /** Who has something to say at the moment, also parts of the system without an icon on the home screen. */
    fun senders(): Set<String> = runCatching { listener?.activeNotifications }.getOrNull().orEmpty().map { it.packageName }.toSet()

    private fun active(): List<StatusBarNotification> {
        if (!hub.settings.value.notifications) return emptyList()
        val all = runCatching { listener?.activeNotifications }.getOrNull().orEmpty()
        return all.filter { wanted(it) }
    }

    private fun wanted(note: StatusBarNotification): Boolean {
        val flags = note.notification.flags
        if (note.packageName == context.packageName || share(note.packageName) == Share.NONE || runs(note)) return false
        if (flags and (Notification.FLAG_LOCAL_ONLY or Notification.FLAG_GROUP_SUMMARY) != 0) return false
        // music, navigation, downloads: things that run, not news
        if (flags and (Notification.FLAG_ONGOING_EVENT or Notification.FLAG_FOREGROUND_SERVICE) != 0) return false
        return note.notification.category !in setOf(Notification.CATEGORY_TRANSPORT, Notification.CATEGORY_SERVICE, Notification.CATEGORY_PROGRESS, Notification.CATEGORY_CALL)
    }

    // --- what runs: a delivery, a route, a timer, a download --------------------------------------------------

    /** What was last said about each of them, and when. */
    private val running = HashMap<String, Pair<String, Long>>()
    private val later = HashSet<String>()

    private fun runs(note: StatusBarNotification): Boolean {
        val notification = note.notification
        val flags = notification.flags
        if (note.packageName == context.packageName || share(note.packageName) != Share.ALL || flags and Notification.FLAG_GROUP_SUMMARY != 0) return false
        val extras = notification.extras
        val measured = extras.getInt(Notification.EXTRA_PROGRESS_MAX) > 0 || extras.getBoolean(Notification.EXTRA_PROGRESS_INDETERMINATE)
        if (flags and (Notification.FLAG_ONGOING_EVENT or Notification.FLAG_FOREGROUND_SERVICE) == 0) return measured && notification.category == Notification.CATEGORY_PROGRESS
        return measured || countdown(notification) > 0 || extras.getBoolean("android.requestPromotedOngoing") ||
            notification.category in setOf(Notification.CATEGORY_NAVIGATION, Notification.CATEGORY_STOPWATCH, Notification.CATEGORY_WORKOUT)
    }

    /** When it ends, for a timer. */
    private fun countdown(notification: Notification) = with(notification) {
        if (extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER) && extras.getBoolean(Notification.EXTRA_CHRONOMETER_COUNT_DOWN)) `when` else 0L
    }

    /** At most one message a second for each, because downloads count every percent. */
    private fun tellRunning(note: StatusBarNotification) = work {
        val said = running[note.key]
        val wait = if (said == null) 0 else said.second + 1000 - System.currentTimeMillis()
        if (wait <= 0) {
            sayRunning(note, null)
        } else if (later.add(note.key)) {
            // the state it has by then
            worker.schedule({
                later -= note.key
                runCatching {
                    val now = listener?.getActiveNotifications(arrayOf(note.key))?.firstOrNull()
                    if (now != null && running.containsKey(note.key)) sayRunning(now, null)
                }
            }, wait, TimeUnit.MILLISECONDS)
        }
    }

    /** To one PC, or to all of them if something has changed. */
    private fun sayRunning(note: StatusBarNotification, pc: PcLink?) {
        val notification = note.notification
        val extras = notification.extras
        val most = extras.getInt(Notification.EXTRA_PROGRESS_MAX)
        val open = extras.getBoolean(Notification.EXTRA_PROGRESS_INDETERMINATE)
        val (title, text) = words(notification)
        val body = JSONObject().put("key", note.key).put("app", appName(context, note.packageName)).put("title", title).put("text", text.take(300))
        if (most > 0 && !open) body.put("progress", extras.getInt(Notification.EXTRA_PROGRESS).toDouble() / most)
        if (open) body.put("running", true)
        countdown(notification).takeIf { it > 0 }?.let { body.put("until", it) }
        if (pc != null) {
            pc.send("live", body, picture(note, true))
            return
        }
        val before = running[note.key]
        if (before?.first == body.toString()) return
        running[note.key] = body.toString() to System.currentTimeMillis()
        hub.broadcast("live", body, if (before == null) picture(note, true) else ByteArray(0))
    }

    fun posted(note: StatusBarNotification) {
        if (hub.settings.value.notifications && runs(note)) return tellRunning(note)
        if (running.containsKey(note.key)) stopped(note)
        if (!hub.settings.value.notifications || !wanted(note)) return
        work {
            val (body, picture) = describe(note) ?: return@work
            // what was written, even if the PC is only told that something was
            val now = "${words(note.notification)}\n" + listOf("title", "text", "actions").joinToString("\n") { "${body.opt(it)}" }
            val before = sent.put(note.key, now)
            if (before == now) return@work
            if (before != null && note.notification.flags and Notification.FLAG_ONLY_ALERT_ONCE != 0 || hub.calls.alreadyTold(note.packageName)) body.put("silent", true)
            hub.broadcast("notification", body, picture)
        }
    }

    private fun stopped(note: StatusBarNotification) = work {
        if (running.remove(note.key) != null) hub.broadcast("live", JSONObject().put("key", note.key).put("gone", true))
    }

    fun gone(note: StatusBarNotification) = work {
        if (running.remove(note.key) != null) hub.broadcast("live", JSONObject().put("key", note.key).put("gone", true))
        if (sent.remove(note.key) != null || wanted(note)) hub.broadcast("notification-gone", JSONObject().put("key", note.key))
    }

    private fun describe(note: StatusBarNotification): Pair<JSONObject, ByteArray>? {
        val notification = note.notification
        val app = appName(context, note.packageName)
        val body = JSONObject().put("key", note.key).put("package", note.packageName).put("app", app).put("time", note.postTime).put("clearable", note.isClearable)
            // Android itself also tells something, and there is nothing to open then
            .put("launch", context.packageManager.getLaunchIntentForPackage(note.packageName) != null)
        val ranking = NotificationListenerService.Ranking()
        val ranked = runCatching { listener?.currentRanking?.getRanking(note.key, ranking) }.getOrNull() == true
        if (ranked && ranking.importance <= NotificationManager.IMPORTANCE_LOW) body.put("silent", true)

        if (share(note.packageName) == Share.NAME) {
            body.put("title", app).put("text", context.getString(R.string.notification_hidden))
            return body to picture(note, false)
        }
        val shown = words(notification)
        val (title, text) = if (shown.second == concealed) message(note.packageName) ?: shown else shown
        if (title.isEmpty() && text.isEmpty()) return null
        body.put("title", title.ifEmpty { app }).put("text", text)
        val actions = JSONArray()
        notification.actions?.forEachIndexed { index, action ->
            val field = action.remoteInputs?.firstOrNull { it.allowFreeFormInput }
            if (field != null) {
                if (!body.has("reply")) body.put("reply", field.label?.toString().orEmpty().ifEmpty { action.title?.toString().orEmpty() }.ifEmpty { "…" }).put("replyLabel", action.title?.toString().orEmpty())
            }
            else if (!action.title.isNullOrBlank()) actions.put(JSONObject().put("index", index).put("label", action.title.toString()))
        }
        if (actions.length() > 0) body.put("actions", actions)
        return body to picture(note, true)
    }

    /** What Android writes in place of a notification with a login code before it hands it on. */
    private val concealed: String? by lazy {
        val system = Resources.getSystem()
        @SuppressLint("DiscouragedApi") val id = system.getIdentifier("redacted_notification_message", "string", "android")
        if (id == 0) null else system.getString(id)
    }

    /** With the permission for text messages, the message itself can be read. */
    private fun message(app: String) = if (app == Telephony.Sms.getDefaultSmsPackage(context)) hub.messages.justArrived() else null

    private fun words(notification: Notification): Pair<String, String> {
        val extras = notification.extras
        fun line(key: String) = extras.getCharSequence(key)?.toString()?.trim().orEmpty()
        val chat = runCatching { NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(notification) }.getOrNull()
        if (chat != null && chat.messages.isNotEmpty()) {
            val group = chat.conversationTitle?.toString().orEmpty()
            val messages = chat.messages.takeLast(6)
            val title = group.ifEmpty { messages.last().person?.name?.toString() ?: line(Notification.EXTRA_TITLE) }
            val text = messages.joinToString("\n") { message ->
                val name = message.person?.name?.toString()
                if (name != null && name != title) "$name: ${message.text ?: ""}" else (message.text ?: "").toString()
            }
            return title to text
        }
        val lines = extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)?.joinToString("\n").orEmpty()
        val title = line(Notification.EXTRA_TITLE).ifEmpty { line(Notification.EXTRA_TITLE_BIG) }
        val text = line(Notification.EXTRA_BIG_TEXT).ifEmpty { lines }.ifEmpty { line(Notification.EXTRA_TEXT) }.ifEmpty { line(Notification.EXTRA_SUB_TEXT) }
        return title.take(400) to text.take(4000)
    }

    /** The face of who has written, if there is one, otherwise the icon of the app. */
    private fun picture(note: StatusBarNotification, faces: Boolean): ByteArray {
        val large: Icon? = if (faces) note.notification.getLargeIcon() else null
        val bitmap = runCatching { large?.loadDrawable(context)?.toBitmap(96, 96) }.getOrNull()
            ?: runCatching { context.packageManager.getApplicationIcon(note.packageName).toBitmap(96, 96) }.getOrNull()
        return bitmap?.let(::png) ?: ByteArray(0)
    }

    // --- from the PC ----------------------------------------------------------------------------------------

    override fun received(pc: PcLink, message: Message): Boolean {
        val body = message.body
        val key = body.optString("key")
        when (message.type) {
            "notification-dismiss" -> find(key)?.let { runCatching { listener?.cancelNotification(key) } }
            "notification-action" -> find(key, Share.ALL)?.notification?.actions?.getOrNull(body.optInt("index"))?.let { action ->
                runCatching { action.actionIntent.send() }.onFailure { Log.w("Symbolon", "Action failed", it) }
            }
            "notification-reply" -> find(key, Share.ALL)?.let { reply(it, body.optString("text")) }
            "pc-notification" -> show(pc, message)
            else -> return false
        }
        return true
    }

    /** The PC can only do something with what it is shown. The buttons belong to what is shown completely. */
    private fun find(key: String, atLeast: Share = Share.NAME): StatusBarNotification? {
        if (!hub.settings.value.notifications) return null
        val note = runCatching { listener?.getActiveNotifications(arrayOf(key))?.firstOrNull() }.getOrNull() ?: return null
        return note.takeIf { wanted(it) && share(it.packageName) <= atLeast }
    }

    private fun reply(note: StatusBarNotification, text: String) {
        val action = note.notification.actions?.firstOrNull { a -> a.remoteInputs?.any { it.allowFreeFormInput } == true } ?: return
        val intent = Intent()
        val answers = Bundle()
        for (input in action.remoteInputs) answers.putCharSequence(input.resultKey, text)
        RemoteInput.addResultsToIntent(action.remoteInputs, intent, answers)
        runCatching { action.actionIntent.send(context, 0, intent) }.onFailure { Log.w("Symbolon", "Reply failed", it) }
    }

    /** A notification of the PC. */
    private fun show(pc: PcLink, message: Message) {
        val title = message.text("title")
        val text = message.text("text")
        val icon = picture(message.blob, 512)
        Notes.show(context, "pc-${pc.id}-${message.text("id")}", Notes.builder(context, Notes.PC)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setSubText(listOf(message.text("app"), pc.pc.name).filter { it.isNotEmpty() && it != title }.joinToString())
            .setLargeIcon(icon)
            .setAutoCancel(true)
            // one that only changes, such as the progress of a download, does not sound again
            .setOnlyAlertOnce(true)
            .build())
    }

    // --- which apps -----------------------------------------------------------------------------------------

    private fun share(app: String) = limited.value[app] ?: Share.ALL

    fun limit(app: String, share: Share) {
        limited.value = if (share == Share.ALL) limited.value - app else limited.value + (app to share)
        hub.store.edit { putString("limitedApps", JSONObject(limited.value.mapValues { it.value.name }).toString()) }
        hub.links.value.filter { it.connected }.forEach(::sendAll)
    }

    private fun loadLimited(): Map<String, Share> = runCatching {
        val all = JSONObject(hub.store.getString("limitedApps", "{}")!!)
        all.keys().asSequence().associateWith { Share.valueOf(all.getString(it)) }
    }.getOrDefault(emptyMap())

    /** The switch for all of it has been moved. */
    fun switched() = hub.links.value.filter { it.connected }.forEach(::sendAll)

    companion object {
        fun allowed(context: Context) =
            context.getSystemService(NotificationManager::class.java).isNotificationListenerAccessGranted(ComponentName(context, NotificationListener::class.java))

        fun appName(context: Context, app: String): String =
            runCatching { context.packageManager.run { getApplicationLabel(getApplicationInfo(app, 0)).toString() } }.getOrDefault(app)

        /** A picture from the PC, however large it claims to be, with sides of about [longest] at most. */
        fun picture(data: ByteArray, longest: Int): Bitmap? {
            if (data.isEmpty()) return null
            val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(data, 0, data.size, size)
            if (size.outWidth <= 0 || size.outHeight <= 0) return null
            val options = BitmapFactory.Options().apply { inSampleSize = maxOf(1, (maxOf(size.outWidth, size.outHeight) + longest - 1) / longest) }
            return runCatching { BitmapFactory.decodeByteArray(data, 0, data.size, options) }.getOrNull()
        }

        fun png(bitmap: Bitmap): ByteArray = ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
    }
}
