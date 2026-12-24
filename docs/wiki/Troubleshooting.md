# Troubleshooting

*Settings*, *Connection* on the PC, and *More*, *Connection* on the phone, check the usual reasons themselves and offer a way to solve them. Look
there first.

## Phone and PC do not find each other

**Are both in the same network?** A guest Wi-Fi is another network. Some routers also keep the devices of a Wi-Fi apart. The setting is
called *AP isolation*, *client isolation* or similar, and has to be off.

**Is a firewall on?** Fedora, openSUSE, Manjaro and others have one. Symbolon notices it and has the button **Let it through**, which asks for
your password and only opens the way for your own network. By hand:

```bash
sudo firewall-cmd --permanent --add-port=47820/tcp --add-port=47820/udp && sudo firewall-cmd --reload
```

```bash
sudo ufw allow from 192.168.0.0/16 to any port 47820
```

**Is a VPN on?** It may lead the connection past the other device. Allow local networks in it, or switch it off to try.

**Enter the address.** The PC shows its address below the code and under *Settings*, *This program*. Type it in the app under *Enter the
address*. If this works, but the list stays empty, your network does not pass on the search. After pairing, that no longer matters.

## The connection breaks off when the screen is off

Many phones put apps to sleep to save power. Allow Symbolon to stay awake: *More*, *Permissions*, **Stay connected**. On Samsung phones, also look
under *Settings*, *Battery*, *Background usage limits*, and take Symbolon out of the sleeping apps. The page
[dontkillmyapp.com](https://dontkillmyapp.com) has the steps for other manufacturers.

## The AppImage does not start

**It is not allowed to run.** `chmod +x Symbolon-….AppImage` changes that.

**FUSE is missing.** The message in the terminal says so. Install the package `fuse3`, or start it once without:

```bash
APPIMAGE_EXTRACT_AND_RUN=1 ./Symbolon-*.AppImage
```

**GLIBC is too old.** Symbolon needs 2.28 or newer, which every distribution since 2019 has.

## Mouse and keyboard do not work

Linux only lets programs add a mouse if they are allowed to. *Settings*, *Connection* shows *Mouse and keyboard do not work* with the button
**Allow**, which asks for your password once. After installing a package, it is enough to log out and in again.

If the line speaks of the module `uinput`, load it with `sudo modprobe uinput`.

## The phone does not install the app

**Samsung:** the *Auto Blocker* forbids apps from outside the stores. It is in the settings under *Security and privacy*. Switch it off, install
Symbolon, and switch it on again if you like. While it is on, updates of Symbolon do not work either.

**"App not installed":** an app with the same name but another signature is there, for example one you have built yourself. Uninstall it first.

**Play Protect** may warn that it does not know the app. That is right, because Symbolon is not in the Play Store. Compare the source with
`github.com/DevEmperor/Symbolon`.

## Android blocks a permission

*Restricted setting* appears with apps that do not come from a store. Open the app info of Symbolon, tap the three dots at the top right, and choose
**Allow restricted settings**. On some phones, the three dots only have this entry after you have tried to give the permission once.

## The screen of the PC does not appear

The desktop has to offer it to other programs. The package is called `xdg-desktop-portal`, together with the one for your desktop, such as
`xdg-desktop-portal-kde`, `-gnome`, `-wlr` or `-hyprland`. The question of the desktop which screen to share may also be hidden behind other
windows.

*This phone cannot show the picture* means that its video decoder gave up. Close other apps that play videos, and try again.

## The screen of the phone stays black, or cannot be used

Apps with secret content forbid others to see them, see [Screen of the phone](Phone-screen#what-stays-black). If you see the picture, but clicks do
nothing, the permission *Accessibility* is missing. Some phones switch it off after an update of the app. On Samsung phones, Symbolon is one page
further, under *Installed apps*.

## Zoom, Discord or Chrome do not see the camera

They need a virtual device, see [Webcam and microphone](Webcam-and-microphone#use-it-in-other-programs). Start the other program again after
setting it up. As a Flatpak or Snap, it may also need the right to use cameras.

## The helper does not start

- `adb` has to be on the PC: `android-tools` on Arch, Manjaro and Fedora, `adb` on Debian and Ubuntu
- Some cables only charge. Try another one
- The phone asks *Allow USB debugging?* only while its screen is on and unlocked
- On Samsung phones, the *Auto Blocker* also blocks commands over USB
- Xiaomi phones have a second switch in the developer options, *USB debugging (Security settings)*

## The phone is not in the tray, or the tray is missing

GNOME has no tray of its own. The extension *AppIndicator and KStatusNotifierItem Support* adds one. Without it, opening Symbolon again from the
menu shows its window.

## Something else

Start the program in a terminal and see what it says. End it in the tray before:

```bash
symbolon
```

Then [report it](https://github.com/DevEmperor/Symbolon/issues/new/choose), with the versions of Symbolon and Android, and your distribution and
desktop. Please leave out names, numbers and messages.
