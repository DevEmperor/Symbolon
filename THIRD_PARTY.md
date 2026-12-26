# Work by others in Symbolon

Symbolon itself is free software under the GNU General Public License, version 3 or later, see [LICENSE](LICENSE). It is built on the work
of many others. Thank you.

## Both programs

| Work | Use and licence |
|---|---|
| [Commissioner](https://github.com/kosbarts/Commissioner) by Kostas Bartsokas | The font of both programs, SIL Open Font License 1.1. `design/make_font.py` made it smaller, and `design/fonts/OFL.txt` is the licence |
| [iroh](https://github.com/n0-computer/iroh) by number 0 | Finds the way over the internet, MIT License or Apache License 2.0 |

The icons and the drawings in both programs are our own, see `design/make_icons.py`.

iroh brings along many small packages in [Rust](https://www.rust-lang.org), among them [Tokio](https://tokio.rs) and
[rustls](https://github.com/rustls/rustls). `android/app/src/main/assets/licenses/far.txt` names all of them and has their licences. It is a part of
both programs.

## The app

| Work | Use and licence |
|---|---|
| [AndroidX, Jetpack Compose and Material 3](https://developer.android.com/jetpack/androidx) | Apache License 2.0 |
| [Kotlin and its coroutines](https://github.com/Kotlin/kotlinx.coroutines) | Apache License 2.0 |
| [ZXing](https://github.com/zxing/zxing) | Reads QR codes, Apache License 2.0 |
| [Hack](https://github.com/source-foundry/Hack) | The font of the terminal, MIT License and Bitstream Vera License |
| [Nerd Fonts](https://github.com/ryanoasis/nerd-fonts) | Adds the icons below to that font, SIL Open Font License 1.1 and MIT License |

The icons in the terminal font come from [Codicons](https://github.com/microsoft/vscode-codicons) and
[Font Awesome](https://github.com/FortAwesome/Font-Awesome) (both CC BY 4.0), [Pomicons](https://github.com/gabrielelana/pomicons) and
[Weather Icons](https://github.com/erikflowers/weather-icons) (both SIL Open Font License 1.1),
[Devicons](https://github.com/devicons/devicon), [Font Awesome Extension](https://github.com/AndreLZGava/font-awesome-extension),
[IEC Power Symbols](https://github.com/jloughry/Unicode), [Octicons](https://github.com/primer/octicons),
[Powerline Extra Symbols](https://github.com/ryanoasis/powerline-extra-symbols) and [Seti-UI](https://github.com/jesseweed/seti-ui) (all MIT
License), [Font Logos](https://github.com/lukas-w/font-logos) (Unlicense) and [Powerline Symbols](https://github.com/powerline/powerline).
The licences are in `android/app/src/main/assets/licenses`.

## The PC program

It uses [Qt 6](https://www.qt.io) (LGPL 3), [FFmpeg](https://ffmpeg.org), [OpenSSL](https://www.openssl.org), PipeWire, PulseAudio, Wayland,
libxkbcommon and D-Bus. The plugins for Dolphin use KDE Frameworks. Packages of a distribution take all of these from the system.

The **AppImage** brings along most of them, so that it runs on nearly every Linux:

- FFmpeg with [x264](https://www.videolan.org/developers/x264.html), built with only the parts Symbolon needs, under the GPL 3 or later
- [LayerShellQt](https://invent.kde.org/plasma/layer-shell-qt) of KDE, LGPL 3 or later
- Qt and all other libraries as they are built by [conda-forge](https://conda-forge.org)
- the [runtime of AppImage](https://github.com/AppImage/type2-runtime), MIT License

The folder `usr/share/licenses` in the AppImage lists every library with its version and has all the licence texts.
`Symbolon-….AppImage --appimage-extract` unpacks it. `desktop/packaging/appimage/build.sh` builds the same file from the sources, and
names where each part comes from.

## What Symbolon speaks

These are protocols of others that Symbolon has written anew, without code from their programs:

- **Quick Share** by Google. Its messages were made understandable by [NearDrop](https://github.com/grishka/NearDrop) and
  [rquickshare](https://github.com/Martichou/rquickshare)
- **LocalSend**, from its [open description](https://github.com/localsend/protocol)

[KDE Connect](https://kdeconnect.kde.org), [NectarLink](https://github.com/thtbee/nectarlink) and [Sefirah](https://github.com/shrimqy/Sefirah)
showed what phone and PC can do together. Android, Quick Share, LocalSend, KDE and the other names belong to their owners, who have nothing to
do with Symbolon.
