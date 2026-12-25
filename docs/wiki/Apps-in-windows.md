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

## Keep it running

When the helper runs for the first time, the PC offers two things that spare you the cable from then on. Both are also on the phone, under
*More*, *Rights of the PC*.

- **Only charge.** Many phones are set to offer their files on every cable. Android then starts USB anew each time the phone is locked and
  unlocked, and that ends the helper. With this, the phone only charges at first. You can still choose file transfer in its notification when
  you need it. If your phone does not have this problem, you do not see the offer.
- **Allow Wi-Fi.** The PC can start the helper without a cable, for example after a restart of the phone. Android asks once in each network
  whether wireless debugging is all right there. Choose *Always allow on this network*, and it does not ask again. It needs Android 11.

After that, the PC brings the helper back by itself within a few seconds. Without *Allow Wi-Fi*, it does so as soon as the phone is on the cable.
You can switch this off under *Settings*, *Connection*.

> With *Allow Wi-Fi*, Symbolon switches wireless debugging on for the few seconds of the start and off again afterwards. Only PCs that you have
> allowed over the cable get in. Android usually forgets them after seven days without a cable. This is switched off as long as you use it.

> A PC that is allowed over USB can do nearly everything on the phone. Only allow your own, and never confirm that question at a public
> charger. You can take it back in the developer options with *Revoke USB debugging authorisations*.

## What the helper also makes possible

- Wi-Fi, Bluetooth and the hotspot of the phone can be switched from the PC, see [Phone controls](Phone-controls)
- The PC shows the screen of the phone without a question each time, see [Screen of the phone](Phone-screen#without-a-question-on-the-phone)
- What you copy on the phone is on the PC at once, see [Clipboard](Clipboard)

On the phone, *More*, *Rights of the PC* has the switches for all of this. **Also while this phone is locked** is off at first, because
whoever sits at the PC can then open your apps without your fingerprint. *Stop* ends the helper.
