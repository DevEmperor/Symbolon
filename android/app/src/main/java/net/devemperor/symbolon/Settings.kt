package net.devemperor.symbolon

import android.content.SharedPreferences
import androidx.core.content.edit

/** Light or dark. */
enum class Appearance { SYSTEM, DARK, LIGHT }

/** What the app shows when it is opened. */
enum class StartWith { HOME, TOUCHPAD, LAST }

/** What stands on the start page below the pair, in its first order. */
enum class HomeCard {
    STEERING, FOR_EACH_OTHER, NOTES, TRANSFERS, COMMANDS;

    companion object {
        /** Whatever was not there yet when the order was chosen comes last. */
        fun order(names: String): List<HomeCard> = (names.split(',').mapNotNull { name -> entries.find { it.name == name } } + entries).distinct()
    }
}

/** Everything that can be changed on the settings pages. What needs a permission only works once Android agrees. */
data class Settings(
    // look
    val theme: String = "clay",
    /** The colour of the theme for which the user picks one, an id from `design/themes.json`. */
    val ownTint: String = "204",
    val appearance: Appearance = Appearance.SYSTEM,
    /** No animations, even if the phone itself has them. */
    val calm: Boolean = false,
    val startWith: StartWith = StartWith.HOME,
    val homeOrder: List<HomeCard> = HomeCard.entries,
    val homeHidden: Set<HomeCard> = emptySet(),
    // touchpad
    val pointerSpeed: Float = 1f,
    val tapToClick: Boolean = true,
    val scrollSpeed: Float = 1f,
    val scrollNatural: Boolean = true,
    /** One finger on the right edge of the surface scrolls. */
    val scrollEdge: Boolean = false,
    val haptics: Boolean = true,
    val volumeKeys: Boolean = true,
    // air mouse
    val airSpeed: Float = 1f,
    val airCalm: Float = 0.5f,
    /** The pointer only follows while a finger rests on the surface. */
    val airHold: Boolean = false,
    // connection
    /** Stay connected while the app is not on the screen. */
    val background: Boolean = true,
    /** A notification says all the time what the connection is like. Without the permission to read notifications, there has to be one. */
    val statusNote: Boolean = false,
    /** PCs are reached over the internet as well, see [net.devemperor.symbolon.net.Far]. */
    val far: Boolean = false,
    /** Even while nobody uses the app, which costs battery. */
    val farAlways: Boolean = false,
    // app lock
    val lock: Boolean = false,
    val lockAgain: LockAgain = LockAgain.AT_ONCE,
    // what the PC gets
    val clipboardFromPc: Boolean = true,
    val clipboardToPc: Boolean = true,
    val battery: Boolean = true,
    /** Links from the PC open at once, not only after a tap on the notification. */
    val openLinks: Boolean = true,
    /** So many hours, something waits for a PC that is away. -1 is for ever, 0 not at all. */
    val waitFor: Int = 24,
    val notifications: Boolean = true,
    /** Says when the battery of the PC runs low. */
    val pcBattery: Boolean = true,
    val calls: Boolean = true,
    val messages: Boolean = true,
    /** The PC may look at the files of the phone. */
    val browsing: Boolean = true,
    /** Mouse and keyboard of the PC work here. */
    val control: Boolean = true,
    /** The PC shows and controls what plays here. */
    val phoneMedia: Boolean = true,
    /** The music of the PC in the notification area and on the lock screen. */
    val mediaNotification: Boolean = true,
    /** The letters of the terminal, in sp. Two fingers change it. */
    val terminalSize: Float = 12f,
    /** The PC may switch the torch, the sound and the like. */
    val switches: Boolean = true,
    /** The PC may ask for the screen, the camera and the microphone. Each time, somebody has to agree here. */
    val casts: Boolean = true,
    /** The PC sees the screen without a question. Only the helper can tell Android so. */
    val screenAtOnce: Boolean = true,
    /** The PC lists the apps of this phone and opens them. */
    val apps: Boolean = true,
    /** The PC opens apps of this phone in windows of its own. Only works with the helper. */
    val windows: Boolean = true,
    /** Even while this phone is locked. */
    val windowsLocked: Boolean = false,
    /** A PC may start the helper over the Wi-Fi, for which wireless debugging is on for a moment. */
    val helperWireless: Boolean = false,
    /** On the screen of the PC, a finger moves the pointer instead of being it. */
    val screenPointer: Boolean = false,
    /** The screen of the PC comes with its sound. */
    val screenSound: Boolean = false,
    // the clock next to the PC
    val deskBlack: Boolean = false,
    val deskSeconds: Boolean = false,
    /** As dim as possible while the room is dark. */
    val deskDim: Boolean = true,
    /** Asks GitHub once a day whether there is a newer version. */
    val updates: Boolean = true,
) {
    fun save(store: SharedPreferences) = store.edit {
        putString("theme", theme)
        putString("ownTint", ownTint)
        putString("appearance", appearance.name)
        putBoolean("calm", calm)
        putString("startWith", startWith.name)
        putString("homeOrder", homeOrder.joinToString(",") { it.name })
        putStringSet("homeHidden", homeHidden.map { it.name }.toSet())
        putBoolean("switches", switches)
        putBoolean("casts", casts)
        putBoolean("screenAtOnce", screenAtOnce)
        putBoolean("apps", apps)
        putBoolean("windows", windows)
        putBoolean("windowsLocked", windowsLocked)
        putBoolean("helperWireless", helperWireless)
        putFloat("pointerSpeed", pointerSpeed)
        putBoolean("tapToClick", tapToClick)
        putFloat("scrollSpeed", scrollSpeed)
        putBoolean("scrollNatural", scrollNatural)
        putBoolean("scrollEdge", scrollEdge)
        putBoolean("pcBattery", pcBattery)
        putBoolean("haptics", haptics)
        putBoolean("volumeKeys", volumeKeys)
        putFloat("airSpeed", airSpeed)
        putFloat("airCalm", airCalm)
        putBoolean("airHold", airHold)
        putBoolean("background", background)
        putBoolean("statusNote", statusNote)
        putBoolean("far", far)
        putBoolean("farAlways", farAlways)
        putBoolean("lock", lock)
        putString("lockAgain", lockAgain.name)
        putBoolean("clipboardFromPc", clipboardFromPc)
        putBoolean("clipboardToPc", clipboardToPc)
        putBoolean("battery", battery)
        putBoolean("openLinks", openLinks)
        putInt("waitFor", waitFor)
        putBoolean("notifications", notifications)
        putBoolean("calls", calls)
        putBoolean("messages", messages)
        putBoolean("browsing", browsing)
        putBoolean("control", control)
        putBoolean("phoneMedia", phoneMedia)
        putBoolean("mediaNotification", mediaNotification)
        putFloat("terminalSize", terminalSize)
        putBoolean("screenPointer", screenPointer)
        putBoolean("screenSound", screenSound)
        putBoolean("deskBlack", deskBlack)
        putBoolean("deskSeconds", deskSeconds)
        putBoolean("deskDim", deskDim)
        putBoolean("updates", updates)
    }

    companion object {
        fun load(store: SharedPreferences) = Settings().run {
            copy(
                theme = store.getString("theme", theme)!!,
                ownTint = store.getString("ownTint", ownTint)!!,
                appearance = Appearance.entries.find { it.name == store.getString("appearance", null) } ?: appearance,
                calm = store.getBoolean("calm", calm),
                startWith = StartWith.entries.find { it.name == store.getString("startWith", null) } ?: startWith,
                homeOrder = HomeCard.order(store.getString("homeOrder", "")!!),
                homeHidden = store.getStringSet("homeHidden", emptySet())!!.let { hidden -> HomeCard.entries.filter { it.name in hidden }.toSet() },
                switches = store.getBoolean("switches", switches),
                casts = store.getBoolean("casts", casts),
                screenAtOnce = store.getBoolean("screenAtOnce", screenAtOnce),
                apps = store.getBoolean("apps", apps),
                windows = store.getBoolean("windows", windows),
                windowsLocked = store.getBoolean("windowsLocked", windowsLocked),
                helperWireless = store.getBoolean("helperWireless", helperWireless),
                pointerSpeed = store.getFloat("pointerSpeed", pointerSpeed),
                tapToClick = store.getBoolean("tapToClick", tapToClick),
                scrollSpeed = store.getFloat("scrollSpeed", scrollSpeed),
                scrollNatural = store.getBoolean("scrollNatural", scrollNatural),
                scrollEdge = store.getBoolean("scrollEdge", scrollEdge),
                pcBattery = store.getBoolean("pcBattery", pcBattery),
                haptics = store.getBoolean("haptics", haptics),
                volumeKeys = store.getBoolean("volumeKeys", volumeKeys),
                airSpeed = store.getFloat("airSpeed", airSpeed),
                airCalm = store.getFloat("airCalm", airCalm),
                airHold = store.getBoolean("airHold", airHold),
                background = store.getBoolean("background", background),
                statusNote = store.getBoolean("statusNote", statusNote),
                far = store.getBoolean("far", far),
                farAlways = store.getBoolean("farAlways", farAlways),
                lock = store.getBoolean("lock", lock),
                lockAgain = LockAgain.entries.find { it.name == store.getString("lockAgain", null) } ?: lockAgain,
                clipboardFromPc = store.getBoolean("clipboardFromPc", clipboardFromPc),
                clipboardToPc = store.getBoolean("clipboardToPc", clipboardToPc),
                battery = store.getBoolean("battery", battery),
                openLinks = store.getBoolean("openLinks", openLinks),
                waitFor = store.getInt("waitFor", waitFor),
                notifications = store.getBoolean("notifications", notifications),
                calls = store.getBoolean("calls", calls),
                messages = store.getBoolean("messages", messages),
                browsing = store.getBoolean("browsing", browsing),
                control = store.getBoolean("control", control),
                phoneMedia = store.getBoolean("phoneMedia", phoneMedia),
                mediaNotification = store.getBoolean("mediaNotification", mediaNotification),
                terminalSize = store.getFloat("terminalSize", terminalSize),
                screenPointer = store.getBoolean("screenPointer", screenPointer),
                screenSound = store.getBoolean("screenSound", screenSound),
                deskBlack = store.getBoolean("deskBlack", deskBlack),
                deskSeconds = store.getBoolean("deskSeconds", deskSeconds),
                deskDim = store.getBoolean("deskDim", deskDim),
                updates = store.getBoolean("updates", updates),
            )
        }
    }
}
