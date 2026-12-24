# Share with any device

For guests, for friends, and for your own devices without Symbolon: the page *Share* on the PC exchanges files, folders, links and texts with
nearly everything in the same network.

<img src="pictures/pc-share.webp" width="720" alt="The page Share">

| The other device | What it needs |
|---|---|
| Android phone | Nothing. **Quick Share** is already there |
| iPhone, Windows, Mac, Linux | The free app **LocalSend**, from [localsend.org](https://localsend.org) |
| Everything else | A **browser** |

## Send

Drop the files on the page, or press **Choose files**. Then choose the device under *Devices nearby*.

**Quick Share:** open it on the other phone, and let everyone nearby see the phone. Then it appears in the list. Both sides show the same four
digits. If a phone does not appear, press **Show the code** and scan the code with its camera. Quick Share opens there, and gets everything
without another question.

**LocalSend:** open the app on the other device. The switch *LocalSend* on the page has to be on.

## Receive

**Let others find this PC** has a switch each for Quick Share and LocalSend. Both are off at first. While one is on, others in the network see the
name of this PC and can send something to it. The PC asks each time before anything arrives.

On an Android phone, choose *Share*, *Quick Share*, and then the name of the PC.

## Browser

**Open for any browser** shows a QR code. Whoever scans it sees a page with your files in the browser, and can load them one by one or all as a
ZIP. **Let others send** adds a button there for the way back.

> This page is **not encrypted**, because a browser would show warnings otherwise. Everybody in the network who has the link can open it. It ends
> after ten minutes, or when you press **Stop sharing**. In a foreign Wi-Fi, better use one of the other ways for anything secret.

## Nobody appears?

A firewall usually is the reason. **Let them through** on the page opens what is needed. If you want to do that yourself:

| Way | Port |
|---|---|
| Quick Share | 5353 UDP and 47821 TCP |
| LocalSend | 53317 UDP and TCP |
| Browser | 47820 TCP, the same as for your own phone |

Guest networks and the Wi-Fi of hotels often keep devices apart. Then only a network of your own helps, for example the hotspot of a phone.
