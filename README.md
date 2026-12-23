# Symbolon

Use an Android phone as touchpad, air mouse, keyboard and remote control for a Linux PC. Phone and PC talk
directly to each other in the home Wi-Fi: no account, no server, nothing leaves the network.

## Install

**PC** (Arch, Manjaro):

```bash
linux/packaging/build.sh
sudo pacman -U linux/packaging/out/symbolon-*.pkg.tar.zst
```

Start "Symbolon" from the menu. It sits in the tray; "Start when I log in" is a switch in its window.

**Phone** (Android 10 or newer): install the APK. To build it yourself: `cd android && ./gradlew :app:assembleRelease`.

**Pair once:** the app lists the PCs it finds. Tap yours, compare the six digits on both screens and confirm on both.
If a PC is not found, type its address. The firewall of the PC has to let UDP port 47820 in.

## Use

| Touchpad | |
|---|---|
| One finger | Move the pointer |
| Tap | Click |
| Tap, then touch again and move | Drag |
| Tap with two fingers / three fingers | Right click / middle click |
| Move two fingers | Scroll; a flick runs on, a touch stops it |
| Spread two fingers | Zoom (Ctrl + wheel) |
| Three fingers sideways | Switch desktop |
| Three fingers up / down | Overview / show desktop |

Below the surface are the left button, the wheel and the right button. They can be held while another finger moves.

**Air mouse:** hold the surface and move the phone; let go to reposition the hand. Tapping clicks, tap and hold drags.
The volume keys are the left and right button. In the settings the pointer can also follow all the time.

**Keyboard:** what you type appears at the caret of the PC, with umlauts, Greek, Hebrew and emoji, whatever layout is
active there. Ctrl, Alt, Shift and Meta stay held for the next key.

**Remote:** slides, music, volume, clipboard in both directions, lock the PC.

## How it feels calm and exact

The phone filters trembling only as long as the finger or hand is slow. The faster it moves, the further a millimetre or
a degree goes. Pressing a button in the air holds the pointer still for a moment. The PC replays the movement with the
time stamps of the phone a few milliseconds later, so uneven Wi-Fi does not become a jerky pointer, and it moves in
quarters of a pixel (KDE Plasma).

## Develop

- `docs/PROTOCOL.md`: what goes over the network, and how it is encrypted
- `linux/build.sh test`: build the PC program and run its tests
- `python3 linux/tests/phone.py linux/build/symbolon`: an independent phone in Python against the real program
- `cd android && ./gradlew :app:testDebugUnitTest`: gestures and simulated hands, prints the measurements
- `linux/build/symbolon --log FILE --store FILE --accept-all`: writes down what it would do and leaves the desktop alone
- `android/tools/fingers.py`: several real fingers on an emulator

`VERSION` holds the version of both programs.
