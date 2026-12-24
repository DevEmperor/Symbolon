# Symbolon

Connects an Android phone with a Linux PC. The phone is touchpad, keyboard, webcam and game controller for the PC, the PC
shows the screen, photos, messages and calls of the phone, and both share files, clipboard and notes. Phone and PC talk
directly to each other in the home Wi-Fi, encrypted. There is no account and no server.

## Install

**PC** (Arch, Manjaro):

```bash
desktop/packaging/build.sh
sudo pacman -U desktop/packaging/out/symbolon-*.pkg.tar.zst
```

Start "Symbolon" from the menu. It sits in the tray. "Start when I log in" is a switch in its settings.

**Phone** (Android 10 or newer): install the APK. To build it yourself: `cd android && ./gradlew assembleRelease`.

**Pair once:** open Symbolon on both and scan the code on the PC with the phone. Without a camera, the app lists the PCs it
finds: tap yours and compare the six digits on both screens. If a PC is not found, type its address. The firewall of the PC
has to let port 47820 in, for UDP and TCP. The PC program notices a firewall and offers to set it up.

After pairing, the app shows the permissions it can use and what each of them is for. Everything works without the ones
you leave out, except the feature that needs it. Android blocks some of them for apps that do not come from a store:
open the app info, tap the three dots and choose "Allow restricted settings".

## The phone controls the PC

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

**Remote:** music and volume of the PC, also for each program, slides with a clock and a light spot. The volume keys turn
the slides even while the phone is locked.

**Screen of the PC:** see it on the phone and use it there, by touch or with a pointer. Spread two fingers to look closer.
With several monitors, choose one. If the desktop offers it, the phone can also be another monitor. The sound of the PC
comes along, or on its own.

**Camera of the PC:** see on the phone what is in front of the PC. The PC asks the first time, and shows as long as somebody
looks.

**Deck:** your own buttons on the phone, made on the PC: programs, keys, texts, links, things such as "Mute", commands,
several in a row, and switches that show whether they are on. On pages, in the desk clock and as a widget.

**Game controller:** two sticks, triggers, vibration. Games see an Xbox controller. **Drawing tablet:** with pressure, if the
phone has a pen.

**Terminal:** a shell of the PC on the phone, with colours, several at a time, and the keys a phone lacks. Pinch to change
the size of the letters, hold to select. What runs in it goes on while the phone is away. The PC asks once whether the
phone may do this, and shows when a terminal is open. On the phone, every opening needs the fingerprint or the PIN.
Terminals end when the program on the PC ends.

**Power:** lock, unlock with the fingerprint, sleep, restart, shut down, wake up over the network.

**Desk clock:** the time, what is playing and your deck while the phone charges, also as the screen saver of the phone.

## The PC uses the phone

**Screen of the phone:** in a window, with its sound, used with mouse and keyboard. Take pictures of it, record it, show it
in a window of its own or on the full screen.

**Webcam and microphone:** Firefox, OBS and the programs of GNOME find the camera of the phone by themselves. For all other
programs, "Set it up" installs a virtual camera once (v4l2loopback). Front or back, zoom, light, up to 4K. The microphone of
the phone appears as one of the PC.

**Photos:** the albums of the phone on the PC, with a large view, saving, dragging out, copying and deleting. If you like, all
photos are copied to a folder of the PC, sorted by year and month. "Take a photo" and "Scan a document" open the camera of the
phone, and the result is on the PC.

**Notifications, calls and messages:** answer and dismiss notifications on the PC, copy one-time codes, see how far a
delivery or a download is. Accept, decline and dial calls, look through the list of calls, write SMS, send pictures and sound
as MMS, write to a group, and choose the SIM card if the phone has two. Each app can be left out, or only show that there is
something.

**Copies of the phone:** contacts as a file that every address book reads (vCard), SMS and the list of calls as XML files.
Each is saved on the PC when you press the button.

**Controls:** ringer, do not disturb, torch, rotation, brightness, volumes, and the music of the phone. Let it ring, see its
battery, open its apps and install APK files.

**Apps in windows, Wi-Fi, Bluetooth and hotspot:** Android only allows this to what a PC has started over a cable. The page
"Apps" explains the few steps: switch on USB debugging once, connect the cable, "Start the helper". Then each app of the phone
opens in a window of its own on the PC, as large as you pull it, while the screen of the phone stays free. Mouse, keyboard,
Ctrl+C and Ctrl+V work in it, and Ctrl and + or - change the size of the letters. The sound stays on the phone. What you copy
on the phone can then also go to the PC by itself. The helper runs without the cable until the phone restarts. The PC needs
the program `adb` for it (package `android-tools` or `adb`).

## Shared by both

**Files:** share them from any app to the PC, also whole folders. The PC shows where they arrived, and "Save to…" puts them
somewhere else. In the other direction, drop files on the window or use "Send to phone" in Dolphin, GNOME Files, Nemo or
Thunar. The PC can look through the phone, with pictures, and the phone through the home folder of the PC. In Dolphin, the
phone is in the sidebar while it is connected, and its files work like any other folder. What cannot be sent now waits until
the other side is back.

**Synced folders:** a folder of the PC and one of the phone stay the same, in one direction or in both. If a file was changed on
both sides, both are kept. What was deleted lies in the trash.

**Clipboard:** text and pictures, with a history on the PC that can be searched and pinned. From the PC to the phone it happens
by itself. Android lets an app read the clipboard only while it is on the screen, so the other direction needs a tap on the
notification or the tile in the quick settings, or the helper for apps in windows.

**Notes:** the same on phone and PC, with colours and things to tick off. **Voice memo** and **Scan a document** on the phone
put a file on the PC.

**Rules:** when the phone is away, comes back, rings, is charged or when the PC is locked, something happens on the other side.
For example: lock the PC when the phone is away for three minutes.

**Share with any device:** the page "Share" shows the devices nearby that have no Symbolon and sends them files, folders,
links and texts.

- **Quick Share** is on every newer Android phone. Open it there and let everyone nearby see the phone, then it appears on the
  PC. A phone that does not appear can scan a code instead. Both sides show the same PIN.
- **LocalSend** is a free app for iPhones, Windows, Macs and others, see [localsend.org](https://localsend.org).
- **Any browser:** a QR code opens a page with your files, and others can send you something there. This page is not encrypted,
  ends after ten minutes and is only there when you open it.

So that others can send something to the PC, there is a switch each for Quick Share and LocalSend. Both are off at first, and
the PC asks each time before anything arrives. A firewall has to let in port 5353 (UDP) and 47821 (TCP) for Quick Share, and
port 53317 (UDP and TCP) for LocalSend. A button on the page does that.

## How it looks

Eight themes, light and dark. Each is one colour in different strengths: six ready ones, one takes the accent colour of the
system, and one is a colour of your choice. The icon of the app has the same colour. Search with Ctrl+K in the PC program finds pages, settings and actions. A click on the tray icon
opens a small panel. The start page can be arranged on both sides. On the phone there are widgets for tools, the clipboard, the
deck, the music and the state of the PC.

**App lock:** if you switch it on, Symbolon opens only with the fingerprint or the PIN of the phone. This includes
widgets, sharing and the clipboard button. The buttons for music and volume work without it.

## From the command line

| | |
|---|---|
| `symbolon send FILE…` | Sends files and folders to the phone |
| `symbolon run make` | Runs a command and tells the phone when it has ended |
| `symbolon notify "Title" "Text"` | Shows a notification on the phone |
| `symbolon note "Buy milk"` | Writes a note |
| `symbolon ring` | Lets the phone ring |
| `symbolon screen` | Shows the screen of the phone |
| `symbolon share FILE…` | Shares files by QR code |
| `symbolon quickshare DEVICE FILE…` | Sends files with Quick Share |
| `symbolon localsend DEVICE FILE…` | Sends files with LocalSend |
| `symbolon panel` | Opens the small panel, useful for a shortcut |
| `symbolon --help` | Everything else |

## Develop

- `docs/PROTOCOL.md`: what goes over the network, and how it is encrypted
- `desktop/build.sh`: build the PC program (Qt 6, libxkbcommon, wayland, openssl, libpulse, libpipewire, FFmpeg, dbus)
- `desktop/src/platform/linux`: everything that only exists on Linux. The rest is meant to run on other systems later
- `desktop/kde`: two small plugins for Dolphin (KDE Frameworks 6), built as well if KIO is installed
- `desktop/tests/run.sh`: all tests of the PC program, with an independent phone in Python and a desktop of their own
- `desktop/tests/vm.sh`: the tests that need a kernel of their own (virtual camera, game controller), in QEMU
- `cd android && ./gradlew testDebugUnitTest`: gestures and simulated hands, prints the measurements
- `desktop/build/symbolon --log FILE --store FILE --port 47999 --accept-all`: writes down what it would do and leaves the
  desktop alone
- `android/tools/fingers.py`: several real fingers on an emulator
- `design/`: the themes and icons of both programs, and the scripts that make them

`VERSION` holds the version of both programs.

## License

GPL-3.0-or-later, see `LICENSE`. What the app does with your data: `PRIVACY_POLICY.md`.

- Commissioner by Kostas Bartsokas, the font of both programs, SIL Open Font License 1.1 (`design/fonts/OFL.txt`)
- [Hack](https://github.com/source-foundry/Hack), the font of the terminal, with the icons of
  [Nerd Fonts](https://github.com/ryanoasis/nerd-fonts). Its license is in `android/app/src/main/assets/licenses`
- [ZXing](https://github.com/zxing/zxing), which reads QR codes on the phone, Apache License 2.0
