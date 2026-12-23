# Symbolon

Connects an Android phone with a Linux PC. The phone becomes touchpad, air mouse, keyboard and remote control, and both
share files, clipboard, notifications, calls, messages and music. Phone and PC talk directly to each other in the home
Wi-Fi, encrypted. There is no account and no server.

## Install

**PC** (Arch, Manjaro):

```bash
desktop/packaging/build.sh
sudo pacman -U desktop/packaging/out/symbolon-*.pkg.tar.zst
```

Start "Symbolon" from the menu. It sits in the tray. "Start when I log in" is a switch in its settings.

**Phone** (Android 10 or newer): install the APK. To build it yourself: `cd android && ./gradlew assembleRelease`.

**Pair once:** the app lists the PCs it finds. Tap yours, compare the six digits on both screens and confirm on both.
If a PC is not found, type its address. The firewall of the PC has to let port 47820 in, for UDP and TCP.

After pairing, the app shows the permissions it can use and what each of them is for. Everything works without the ones
you leave out, except the feature that needs it. Android blocks some of them for apps that do not come from a store:
open the app info, tap the three dots and choose "Allow restricted settings".

## What it does

**Touchpad**

| Fingers | |
|---|---|
| One finger | Move the pointer |
| Tap | Click |
| Tap, then touch again and move | Drag |
| Tap with two or three fingers | Right click or middle click |
| Move two fingers | Scroll. A flick runs on, a touch stops it |
| Spread two fingers | Zoom |
| Three fingers sideways | Switch desktop |
| Three fingers up or down | Overview or show desktop |

**Air mouse:** move the phone, and the pointer follows. A tap clicks and holds the pointer still for a moment, so that a
click does not become a drag. Hold and move to drag. The volume keys are the left and right button. If you prefer, the
pointer only moves while a finger is on the screen.

**Keyboard:** what you type appears at the caret of the PC, with umlauts, Greek, Hebrew and emoji, whatever layout is
active there. Ctrl, Alt, Shift and Meta stay held for the next key.

**Remote:** music and volume of the PC, slides with a clock and a light spot, the volume keys turn the slides even while
the phone is locked.

**Files:** share them from any app to a PC. The PC shows where they arrived, and "Save to…" puts them somewhere else.
In the other direction, drop files on the window or use "Send to phone" in Dolphin, GNOME Files, Nemo or Thunar. The PC
can look through the phone, with pictures, and the phone through the home folder of the PC. In Dolphin, the phone is in
the sidebar while it is connected, and its files work like any other folder.

**Clipboard:** text and pictures. From the PC to the phone it happens by itself. Android lets an app read the clipboard
only while it is on the screen, so the other direction needs a tap on the notification or the tile in the quick settings.

**Notifications, calls and messages:** answer and dismiss notifications on the PC, copy one-time codes, accept or decline
calls, write SMS. Each app can be left out, or only show that there is something.

**The PC from the phone:** lock, unlock with the fingerprint, sleep, restart, shut down, wake up over the network, run
your own commands. Use the phone as a drawing tablet.

**Terminal:** a shell of the PC on the phone, with colours, several at a time, and the keys a phone lacks. Pinch to change
the size of the letters, hold to select. What runs in it goes on while the phone is away. The PC asks once whether the
phone may do this, and shows when a terminal is open. On the phone, every opening needs the fingerprint or the PIN.
Terminals end when the program on the PC ends.

**Widgets:** tools of your choice, a single tool, files and clipboard, your commands, the music, and the state of the PC.
"Widgets" in the settings of the app puts them on the home screen.

**App lock:** if you switch it on, Symbolon opens only with the fingerprint or the PIN of the phone. This includes
widgets, sharing and the clipboard button. The buttons for music and volume work without it.

**The phone from the PC:** let it ring, see its battery, control its music, and use its screen with mouse and keyboard.

From the command line: `symbolon send FILE`, `symbolon ring`, `symbolon --help`.

## Develop

- `docs/PROTOCOL.md`: what goes over the network, and how it is encrypted
- `desktop/build.sh`: build the PC program (Qt 6, libxkbcommon, wayland, openssl, libpulse, dbus)
- `desktop/kde`: two small plugins for Dolphin (KDE Frameworks 6), built as well if KIO is installed
- `desktop/tests/run.sh`: all tests of the PC program, with an independent phone in Python and a desktop of their own
- `cd android && ./gradlew testDebugUnitTest`: gestures and simulated hands, prints the measurements
- `desktop/build/symbolon --log FILE --store FILE --port 47999 --accept-all`: writes down what it would do and leaves the
  desktop alone
- `android/tools/fingers.py`: several real fingers on an emulator

`VERSION` holds the version of both programs.

## License

GPL-3.0-or-later, see `LICENSE`. What the app does with your data: `PRIVACY_POLICY.md`.

The terminal on the phone uses the font [Hack](https://github.com/source-foundry/Hack), whose license is in
`android/app/src/main/assets/licenses`, with the icons of [Nerd Fonts](https://github.com/ryanoasis/nerd-fonts).
