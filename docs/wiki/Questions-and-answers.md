# Questions and answers

**Does it cost anything?**
No. Symbolon is free software under the GPL, without advertising.

**Does it work over the internet?**
Not by itself. Phone and PC have to reach each other in a network. That is on purpose, because everything else needs a server of somebody. With a
VPN such as WireGuard or Tailscale on both, it works from everywhere. Enter the address that the PC has there under *More*, *Connection*, in the menu
of the PC, **Address outside your home**. The app uses it when the PC does not answer in the Wi-Fi.

**Can I disconnect the two for a while?**
Yes, on either side. On the PC it is in the menu of the phone at the top left, on the phone behind the three dots of the start page. They stay
paired, and nothing goes back and forth until you connect them again on the side where you have disconnected them.

**Can I change the name of a phone or a PC?**
Yes. The PC has it under *Settings*, *Paired phones*, the app under *More*, *Connection*. The name is only for you, the other side keeps its own.

**Does it work without Wi-Fi?**
Yes, with the hotspot of the phone. Connect the PC to it, and both are in the same network.

**Can I use KDE Connect at the same time?**
Yes. They do not get in each other's way, but you will see your notifications twice.

**Do I need KDE?**
No. It is developed with KDE Plasma, and the plugins for Dolphin are extra. Everything else does not depend on it.

**Why is it not in the Play Store?**
The store does not allow several of the permissions that Symbolon needs, such as SMS and all files, for this kind of app.

**Is there a version for iPhones, Windows or macOS?**
No version for iPhones, since Apple does not allow most of this. Windows and macOS may come later. Until then you can exchange files with them, see
[Share with any device](Share-with-any-device).

**How much memory and power does it need?**
The PC program does nothing while nothing happens, and loads its window only when you open it. On the phone, a quiet connection costs little.
Showing the screen or using the camera costs as much as a video call.

**Can several people use the same PC with their phones?**
Several phones can be paired and connected at the same time. The terminal, the screen and the camera of the PC are allowed for each one
separately, the other rights are the same for all.

**What does the name mean?**
A *symbolon* was a token in ancient Greece that two friends broke in half. The two pieces fit only together, and so they recognised each other. The
broken line is in the icon and in both programs.

**Where are my settings?**
On the PC in `~/.config/symbolon`, together with what the program remembers, such as the history of the clipboard. *Settings*, *This program*, **Copy of
the settings** saves the settings, the deck and the rules in one file, and loads them again on this or another PC. Paired phones and the history are
not in it.
