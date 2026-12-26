# Security and privacy

## Who can see what goes over the network

Nobody but your phone and your PC. They talk directly to each other in your network, and there is no server in between. Everything is encrypted
from one to the other with AES-256-GCM: movements of the mouse, what you type, notifications, files, the screen, the camera and the sound.

- **Pairing:** both sides make a key together that never goes over the network. The QR code, or the six digits you compare, make sure that nobody
  is in between.
- **Every connection** has new keys. Even if somebody records everything and gets hold of your phone years later, they cannot open what they
  recorded.
- **Changed or repeated packets** are noticed and thrown away.

What somebody in the same network can still see: that two devices talk to each other and how much, and the name of the PC, when an app looks for
one.

**Over the internet,** if you switch that on, everything is encrypted in the same way. A relay helps the two to find each other. It sees their internet
addresses and how much they send, but not what it is. [Connect over the internet](Connect-over-the-internet#who-can-see-what) has the details.

**Quick Share and LocalSend** are encrypted as well, in the way that Google and LocalSend have laid down for them.

**The page for browsers is not encrypted.** It is off until you open it. See [Share with any device](Share-with-any-device#browser).

The exact description is in [PROTOCOL.md](https://github.com/DevEmperor/Symbolon/blob/main/docs/PROTOCOL.md). No independent expert has checked
Symbolon yet.

## What the phone may do on the PC

*Settings*, *What the phone may do* on the PC has a switch for each: mouse and keyboard, power, looking through the home folder, the screen,
the camera, unlocking, and the terminal. The last four are off, or the PC asks for each phone first.

## What the PC may do on the phone

<p>
<img src="pictures/phone-rights.webp" width="250" alt="Rights of the PC">
<img src="pictures/phone-lock.webp" width="250" alt="App lock">
</p>

*More*, *Rights of the PC* has the same in the other direction. The camera and the microphone ask on the phone each time. So does the screen, until
the [helper](Apps-in-windows#start-the-helper) was started once. From then on the PC can show it without a question, unless you switch off
**Show the screen without asking**. A notification on the phone always says that it is shown.

If you let the PC [start the helper over Wi-Fi](Apps-in-windows#keep-it-running), wireless debugging is on for a few seconds each time, and only
in networks that you have allowed on the phone. Only PCs that you have allowed over the cable can use it.

## App lock

*More*, *App lock* lets Symbolon open only with your fingerprint or the PIN of the phone. Widgets, sharing and the clipboard button ask as
well. The buttons for music and volume do not. You decide how soon it locks again.

The terminal and unlocking the PC always ask, also without the app lock.

## If you lose the phone

Open *Settings*, *Paired phones* on the PC and remove it. From then on it cannot connect any more, and the PC does not answer it.

## Data

The developer gets nothing: there are no accounts, no statistics and no crash reports. What is stored where, and what Symbolon has to do with the
internet, is in the [privacy policy](https://github.com/DevEmperor/Symbolon/blob/main/PRIVACY_POLICY.md).

## You have found a weakness?

Please report it [here](https://github.com/DevEmperor/Symbolon/security/advisories/new), where only the developer can read it.
