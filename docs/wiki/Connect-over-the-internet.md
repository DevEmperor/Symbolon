# Connect over the internet

At first, phone and PC only talk to each other in the same network. If you like, they also stay connected when the phone is somewhere else, with
mobile data or in another Wi-Fi. This is off until you switch it on, needs no account and costs nothing.

<p>
<img src="pictures/phone-internet.webp" width="250" alt="The switch on the phone">
</p>

## Switch it on

1. Both need Symbolon 0.18 or newer, and have to be [connected in the same Wi-Fi](Getting-started) once.
2. On the phone, open *More*, *Connection*, and switch on **Connect over the internet**. On the PC, the same switch is in *Settings*, *Connection*.
   One of the two is enough, the other side does the same.
3. The phone says that your PC **can be reached from anywhere**. Now you can leave.

The PC has to be on and connected to the internet, and Symbolon has to run there. Nothing has to be set up in the router.

## What works that way

Nearly everything: the touchpad, the clipboard, notifications, messages, files, the terminal, the screens, sound and camera. How well depends on
the way that the two find:

- **Directly.** Then only the internet connections of both decide how fast it is.
- **Over a relay,** a computer on the internet that passes the data on. This happens if one of the networks does not let the two through to each
  other, as some mobile networks and company networks do. The public relays only let about 50 KB through per second. That is enough for the mouse, texts,
  notifications and small files. Pictures get coarse, and large files take long.

The start page and *More*, *Connection* say which way it is at the moment. It can begin over a relay and become direct a few seconds later.
Pictures begin simple when you are away, and get better as far as the connection allows. Sound needs about 1.5 Mbit per second, so it breaks up over a
public relay. If a screen comes with sound and there is not enough room for both, the picture goes on and the sound pauses for a while.

These things wait until the phone is in the same Wi-Fi again:

- [Synced folders](Synced-folders) and the copy of all [photos](Photos), to save mobile data. The switch **Copy photos and folders that way, too** on
  the PC changes that. You can always start a sync by hand
- Starting the [helper](Apps-in-windows#keep-it-running) without a cable
- [The page for browsers, Quick Share and LocalSend](Share-with-any-device), which are made for devices that are near

## When Symbolon is closed

Away from home, a lasting connection costs battery. So it ends about a minute and a half after you leave the app, if nothing is running. It comes back within
a few seconds when you open the app, share something with the PC or use a widget.

If notifications and the clipboard should arrive at any time, switch on **Stay connected while Symbolon is closed** in *More*, *Connection*. At
home nothing changes, there the connection stays as always.

## Who can see what

Everything is encrypted from the phone to the PC, just like at home, and once more on the way over the internet. Only a phone that is paired with the PC
gets in.

So that the two find each other, each one keeps in touch with a relay. The public ones belong to
[iroh](https://www.iroh.computer), the free software that Symbolon uses for this. A relay sees the internet addresses of both, a random number for each of them, and
when and how much they send. It cannot see what that is. The number is not your name, and has nothing to do with your phone number.

There is no promise that the public relays always run. If you switch the feature off, neither side contacts them any more.

## A relay of your own

If you have a server on the internet, you can run a relay there. It is then as fast as your server, and nobody else is involved. The program is called
`iroh-relay`, and its [description](https://github.com/n0-computer/iroh/tree/main/iroh-relay) says how to set it up.

Enter its address on the PC in *Settings*, *Connection*, **Relays**, for example `https://relay.example.org`. The phones learn it from the PC. Several
addresses are separated by spaces. The public relays are not used then.

## If it does not connect

- **"Connect once in the same Wi-Fi":** the PC has not yet told the phone how to find it. Connect both at home, with Symbolon open.
- **"No relay can be reached"** on the PC: it has no internet, or the network does not let it through. The PC tries again and again.
- **It worked, and now the phone finds nothing:** is the PC asleep? A PC that sleeps cannot be woken over the internet.
- **It is always over a relay:** both networks change the addresses of their devices too strictly. This happens most often with mobile data, and only
  the operator of the network could change it.

## With a VPN instead

If phone and PC are already in a VPN such as WireGuard or Tailscale, you do not need any of this. Enter the address that the PC has there under *More*,
*Connection*, in the menu of the PC, **Address outside your home**. The app uses it when the PC does not answer in the Wi-Fi.
