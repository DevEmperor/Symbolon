# Apps in windows

The page *Apps* on the PC lists the apps of the phone. Search for one, pin the ones you need often, and open them **on the phone**, together
with its screen, or **in a window** of their own on the PC.

<img src="pictures/pc-apps.webp" width="720" alt="The apps of the phone">

A right click on an app has the other ways, *App info*, and *Uninstall*, for which the phone asks once more. **Install an app** takes an
APK file from the PC, sends it to the phone and opens it there.

## In a window

The app runs in a window on the PC while the screen of the phone shows something else, or nothing. Several can be open at the same time. Pull
the window as large as you like. Mouse, keyboard, Ctrl+C and Ctrl+V work as you expect, and Ctrl with + or - changes the size of the letters.

- **Files** that you drop on the window go to the phone, into its download folder
- **Sound of the phone here** plays the sound on the PC, from Android 12 on. Android cannot tell the apps apart, so one window gets everything that
  the phone plays, and the phone itself is silent meanwhile. Switch it off in the menu with the three dots
- **Keep in front** in the same menu keeps the window above all others
- **Add to the start menu** puts the app next to the programs of the PC, with its icon. `symbolon app NAME` in a terminal does the same as a click on it
- The menu of a [notification](Notifications) opens its app in a window as well

Android does not allow this to normal apps. It only allows it to something a PC has started over a cable. That is the **helper**.

## Start the helper

You need a cable once, and the program `adb` on the PC. Its package is called `android-tools` on Arch, Manjaro and Fedora, and `adb` on Debian
and Ubuntu. The page *Apps* leads through these steps:

1. **USB debugging.** Open the settings of the phone, look for the build number and tap it seven times. On Samsung phones it is under *About
   phone*, *Software information*. Then switch on *USB debugging* under *Developer options*, which are new in the settings.
2. **Cable.** Connect the phone to the PC. Press **Start the helper**, and allow the PC on the phone.
3. **Done.** You can remove the cable.

The helper runs until the phone restarts or USB debugging is switched off. After a restart, it is enough to connect the cable: the PC starts it
again by itself, unless you switch that off under *Settings*, *Connection*.

> A PC that is allowed over USB can do nearly everything on the phone. Only allow your own, and never confirm that question at a public
> charger. You can take it back in the developer options with *Revoke USB debugging authorisations*.

## What the helper also makes possible

- Wi-Fi, Bluetooth and the hotspot of the phone can be switched from the PC, see [Phone controls](Phone-controls)
- The PC shows the screen of the phone without a question each time, see [Screen of the phone](Phone-screen#without-a-question-on-the-phone)
- What you copy on the phone is on the PC at once, see [Clipboard](Clipboard)

On the phone, *More*, *Rights of the PC* has the switches for all of this. **Also while this phone is locked** is off at first, because
whoever sits at the PC can then open your apps without your fingerprint. *Stop* ends the helper.
