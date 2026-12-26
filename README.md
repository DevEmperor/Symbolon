<p align="center">
  <img src="desktop/data/net.devemperor.Symbolon.svg" width="104" alt="">
</p>

<h1 align="center">Symbolon</h1>

<p align="center">
  Connects your Android phone with your Linux PC, directly and encrypted.<br>
  No account, no advertising, no server needed.
</p>

<p align="center">
  <a href="https://github.com/DevEmperor/Symbolon/releases/latest"><img src="https://img.shields.io/github/v/release/DevEmperor/Symbolon?label=version&color=8c3b3b" alt="Newest version"></a>
  <a href="LICENSE"><img src="https://img.shields.io/badge/license-GPL--3.0--or--later-8c3b3b" alt="License: GPL 3.0 or later"></a>
  <img src="https://img.shields.io/badge/Android-10%2B-8c3b3b" alt="Android 10 or newer">
  <img src="https://img.shields.io/badge/Linux-x86__64-8c3b3b" alt="Linux on x86_64">
</p>

<p align="center">
  <a href="#install">Install</a> &nbsp;
  <a href="https://github.com/DevEmperor/Symbolon/wiki">Wiki</a> &nbsp;
  <a href="CHANGELOG.md">Changelog</a> &nbsp;
  <a href="PRIVACY_POLICY.md">Privacy</a> &nbsp;
  <a href=".github/CONTRIBUTING.md">Contribute</a>
</p>

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/pictures/both-dark.webp">
  <img src="docs/pictures/both.webp" alt="The start page of the PC program, and in front of it the start page of the app">
</picture>

A *symbolon* was a token in ancient Greece that two friends broke in half. Each kept a piece, and because only these two fit together, they
recognised each other by them. Your phone and your PC do the same here: they are paired once, and from then on they know each other.

## What it does

**The phone controls the PC.** It is a touchpad with gestures, an air mouse, a keyboard, a game controller, a drawing tablet and a remote for
music and slides. It shows the screen of the PC, and opens a terminal there after your fingerprint. A deck of your own buttons starts
programs, presses keys and runs commands.

**The PC uses the phone.** Its screen appears in a window and is used with mouse and keyboard. You answer notifications, accept calls, and
write SMS and MMS. All photos and files of the phone are there. It is also the webcam and the microphone for video calls, and single apps
open in windows of their own.

**Both share what they have.** That is files and whole folders, the clipboard, notes, and folders that stay the same on both sides. Rules
connect them: lock the PC when the phone is away, or pause the music when it rings.

**Others can take part too.** The PC exchanges files with Android phones through Quick Share, with iPhones, Windows and Macs through LocalSend,
and with everything that has a browser.

**It works away from home, if you like.** Switch on *Connect over the internet*, and the phone also reaches the PC with mobile data or from another
Wi-Fi. The [wiki](https://github.com/DevEmperor/Symbolon/wiki/Connect-over-the-internet) says how that works and what it can do.

| ![Photos of the phone on the PC](docs/pictures/pc-photos.webp) | ![Messages](docs/pictures/pc-messages.webp) |
|:---:|:---:|
| The photos of the phone | SMS and MMS |
| ![The living screen of the phone](docs/pictures/pc-phone-live.webp) | ![Devices nearby](docs/pictures/pc-share.webp) |
| The screen of the phone | Files for any device |
| ![Rules](docs/pictures/pc-rules.webp) | ![Clipboard](docs/pictures/pc-clipboard.webp) |
| Rules | The history of the clipboard |

<p align="center">
  <img src="docs/pictures/phone-touchpad.webp" width="19%" alt="Touchpad">
  <img src="docs/pictures/phone-remote.webp" width="19%" alt="Remote for music and slides">
  <img src="docs/pictures/phone-deck.webp" width="19%" alt="Deck">
  <img src="docs/pictures/phone-files.webp" width="19%" alt="Files of the PC">
  <img src="docs/pictures/phone-terminal.webp" width="19%" alt="Terminal">
</p>

The [wiki](https://github.com/DevEmperor/Symbolon/wiki) describes everything in detail, with pictures.

## Install

You need both parts from the [newest release](https://github.com/DevEmperor/Symbolon/releases/latest). They look for new versions there once
a day and install them after you agree.

**PC:** download `Symbolon-….AppImage`, allow it to be run, and open it. In most file managers that is a switch under *Properties*, in a
terminal it is:

```bash
chmod +x ~/Downloads/Symbolon-*.AppImage
```

It runs on nearly every distribution since 2019 (glibc 2.28 or newer), under Wayland and X11. At the first start it offers to install itself
into your home folder and the menu, without a password. If something is still missing, such as the right to move the mouse, the program says so and has a button for it.

**Phone:** open `Symbolon-….apk` on the phone. Android asks once whether your browser may install apps. Android 10 or newer is needed.

**Pair them once:** open Symbolon on both, in the same Wi-Fi, and scan the code on the PC with the phone. If the phone does not reach the PC,
a firewall is usually in the way. The program notices the common ones and offers to let Symbolon through. There is more about it under
[Getting started](https://github.com/DevEmperor/Symbolon/wiki/Getting-started) and
[Troubleshooting](https://github.com/DevEmperor/Symbolon/wiki/Troubleshooting).

## Security

- Phone and PC talk directly to each other in your network. There is no server in between.
- Connecting over the internet is off until you switch it on. A public relay then helps the two to find each other, and passes data on if there is no
  direct way. It cannot read any of it.
- Everything between them is encrypted end to end with AES-256-GCM. Each connection has new keys, so a key that gets lost later does not
  open what was recorded before.
- Pairing works by a QR code or by comparing six digits, so that nobody can place themselves in between.
- The terminal, the screen and the camera of the PC each need a separate yes on the PC.
- New versions are only installed if they are signed with the release key of Symbolon.

One of the tests records every packet between both sides and looks for anything readable. [docs/PROTOCOL.md](docs/PROTOCOL.md) has the
details, and the [privacy policy](PRIVACY_POLICY.md) says what happens with your data.

There is one exception: the page for browsers is not encrypted. It is off until you open it, and ends after ten minutes. If you find a
weakness, please report it [privately](.github/SECURITY.md).

## What works where

| System | State |
|---|---|
| KDE Plasma 6 with Wayland | Developed and tested here |
| Other desktops | The pointer, typing, files, notifications and music work everywhere. Showing the screen of the PC needs a desktop with the ScreenCast portal, which GNOME, Sway, Hyprland and others have |
| Distributions | Tested on Manjaro, and started on Ubuntu 22.04 and Fedora 45 |
| Android | 10 to 16 |
| Windows and macOS | Not yet. Most of the PC program is written so that it can follow |

Symbolon is young and made by one person. Much depends on the phone, the desktop and the graphics card, so
[reports](https://github.com/DevEmperor/Symbolon/issues) are welcome.

## Themes

![The start page in three themes](docs/pictures/themes.webp)

Eight themes, light and dark. Each is one colour in different strengths, and the icon of the app follows it. One of them takes the colour of
your system, and one is a colour of your choice.

## Build it yourself

```bash
desktop/build.sh          # the PC program, into desktop/build
desktop/build.sh test     # and the tests of its single parts
desktop/tests/run.sh      # everything, with a phone written in Python and a desktop of its own
```

This needs Qt 6 (Quick, SVG, DBus and WaylandClient), OpenSSL, libxkbcommon, Wayland, PipeWire, PulseAudio and FFmpeg. On Arch,
`desktop/packaging/build.sh` makes packages. `desktop/packaging/appimage/build.sh FOLDER` makes the AppImage on any distribution.

```bash
cd android && ./gradlew assembleDebug testDebugUnitTest
```

The way over the internet is a small part in Rust. Both programs also work without it, and do not offer the switch then. If `cargo` is there,
`desktop/build.sh` builds it by itself. For the app, run `far/build.sh app` first, which needs the Android NDK as well. `far/rust.sh` in front of a command
loads the right version of Rust and uses it:

```bash
far/rust.sh far/build.sh app
```

| Folder | What is in it |
|---|---|
| `desktop/src` | The PC program in C++. Everything that only exists on Linux is in `platform/linux` |
| `desktop/qml` | Its window |
| `android/app` | The app, in Kotlin with Jetpack Compose |
| `far` | The way over the internet for both, in Rust with [iroh](https://github.com/n0-computer/iroh) |
| `design` | Themes, icons and fonts of both, and the scripts that make them |
| `docs/PROTOCOL.md` | What goes over the network |

[CONTRIBUTING](.github/CONTRIBUTING.md) says how you can help.

## License

Symbolon is free software under the [GNU General Public License](LICENSE), version 3 or later. [THIRD_PARTY.md](THIRD_PARTY.md) names the work
of others in it.

[KDE Connect](https://kdeconnect.kde.org), [NectarLink](https://github.com/thtbee/nectarlink) and [Sefirah](https://github.com/shrimqy/Sefirah)
have shown what is possible between phone and PC. They run on more systems, so have a look at them if Symbolon does not fit you.
