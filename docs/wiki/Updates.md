# Updates

Symbolon looks for new versions itself, on both sides. You need no package manager and no store.

Once a day, the PC program and the app ask GitHub which version is the newest. If there is a new one, a notification says so. **Nothing is
installed before you say so.**

<img src="pictures/pc-program.webp" width="720" alt="Updates in the settings of the PC program">

## On the PC

Press **Update** in the notification, or under *Settings*, *This program*. The new version is loaded, checked and put in the place of the old one.
Symbolon starts again when nothing is running that this would interrupt, such as a transfer or a terminal. **Restart now** does not wait. Your settings
and paired phones stay.

If you have built Symbolon yourself or installed it as a package, the button leads to the download page instead.

## On the phone

Press **Update** in the notification, or under *More*, *This app*. The first time, Android asks whether Symbolon may install apps, and once more
whether to install this one. After that, your tap in the app is enough. The app closes for a moment, and connects again by itself.

## What is new

While a new version waits, **What is new** beside **Update** shows what it brings. A click on the notification opens the same list, and so does the one
that appears after an update. You always find it under *Settings*, *This program*, **What is new** on the PC, and under *More*, **What is new** on the
phone, together with the versions before.

## Both versions

Phone and PC do not have to have the same version, but update both soon after each other. A new feature often needs the new version on both
sides.

## How it is protected

The list of versions and the files are signed with the release key of Symbolon. Each side checks that before it installs anything, and deletes what
does not match. Somebody who changes the files on the way, or even at GitHub, cannot give you a wrong version without that key.

## Without the internet

**Check once a day** can be switched off on both sides. You can always load the files from the
[releases](https://github.com/DevEmperor/Symbolon/releases) yourself:

- On the PC, end Symbolon with **Quit** in the menu of the tray, open the new AppImage and press **Replace**.
- On the phone, open the new APK.

An AppImage that is not newer than the installed program does nothing special. It simply opens the installed one.

## Remove Symbolon

On the PC: *Settings*, *This program*, **Remove**. This deletes the program and its entries in the menus. Your paired phones and settings
stay in `~/.config/symbolon`, in case you come back. On the phone, uninstall it like any other app.
