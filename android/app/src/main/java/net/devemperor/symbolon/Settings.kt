package net.devemperor.symbolon

import android.content.SharedPreferences
import androidx.core.content.edit

/** Everything that can be changed on the settings pages. */
data class Settings(
    // touchpad
    val pointerSpeed: Float = 1f,
    val tapToClick: Boolean = true,
    val scrollSpeed: Float = 1f,
    val scrollNatural: Boolean = true,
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
    // what the PC gets
    val clipboardFromPc: Boolean = true,
    val clipboardOnOpen: Boolean = false,
    val battery: Boolean = true,
    /** Links from the PC open at once, not only after a tap on the notification. */
    val openLinks: Boolean = false,
) {
    fun save(store: SharedPreferences) = store.edit {
        putFloat("pointerSpeed", pointerSpeed)
        putBoolean("tapToClick", tapToClick)
        putFloat("scrollSpeed", scrollSpeed)
        putBoolean("scrollNatural", scrollNatural)
        putBoolean("haptics", haptics)
        putBoolean("volumeKeys", volumeKeys)
        putFloat("airSpeed", airSpeed)
        putFloat("airCalm", airCalm)
        putBoolean("airHold", airHold)
        putBoolean("background", background)
        putBoolean("clipboardFromPc", clipboardFromPc)
        putBoolean("clipboardOnOpen", clipboardOnOpen)
        putBoolean("battery", battery)
        putBoolean("openLinks", openLinks)
    }

    companion object {
        fun load(store: SharedPreferences) = Settings().run {
            copy(
                pointerSpeed = store.getFloat("pointerSpeed", pointerSpeed),
                tapToClick = store.getBoolean("tapToClick", tapToClick),
                scrollSpeed = store.getFloat("scrollSpeed", scrollSpeed),
                scrollNatural = store.getBoolean("scrollNatural", scrollNatural),
                haptics = store.getBoolean("haptics", haptics),
                volumeKeys = store.getBoolean("volumeKeys", volumeKeys),
                airSpeed = store.getFloat("airSpeed", airSpeed),
                airCalm = store.getFloat("airCalm", airCalm),
                airHold = store.getBoolean("airHold", airHold),
                background = store.getBoolean("background", background),
                clipboardFromPc = store.getBoolean("clipboardFromPc", clipboardFromPc),
                clipboardOnOpen = store.getBoolean("clipboardOnOpen", clipboardOnOpen),
                battery = store.getBoolean("battery", battery),
                openLinks = store.getBoolean("openLinks", openLinks),
            )
        }
    }
}
