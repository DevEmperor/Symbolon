# Privacy Policy of Symbolon

Last updated: 26 December 2026

Symbolon (application ID `net.devemperor.symbolon`) connects your Android phone with your own Linux PC. It is made by
DevEmperor. Questions: contact@devemperor.net

## In short

- Your data goes from your phone to the PCs you have paired, and back. The developer never sees any of it.
- There is no account, no server of the developer, no advertising, no analytics and no crash reporting.
- The connection is encrypted. Only devices you have paired yourself can use it.
- At first, phone and PC only talk to each other in your network. If you switch on "Connect over the internet", they also use relays
  of others, which cannot read what is sent. See "What goes to the internet" below.
- The exception is the page "Share with any device" of the PC program, which sends what you choose to devices you have not
  paired. It uses Quick Share or LocalSend. Both are encrypted, and you are asked before anything arrives on the PC. Or it
  opens a page for browsers in your network that have the link. This page is not encrypted, and ends after ten minutes or when
  you stop it.
- Once a day both programs ask GitHub whether there is a new version. This says nothing about you, and you can switch it off.
  See "What goes to the internet" below.

## What is sent to your PC

Only if the feature is switched on and you have given the permission for it:

| Permission | What it is used for |
|---|---|
| Notifications (access) | Shows the notifications of the phone on the PC and lets you answer them there. The same access is needed to show and control the music that plays on the phone, and it lets the connection last without a notification of its own |
| Phone, call log, answering and making calls | Shows who is calling and your list of calls, and lets you accept, decline and begin calls on the PC. If the phone has two SIM cards, the PC is told their names, so that you can choose one |
| Installing and deleting apps | Installs an app file that you send from the PC, and opens the question for uninstalling an app. Android asks you each time. Also installs new versions of Symbolon itself after you have agreed in the app. For these, Android only asks the first time |
| Contacts | Shows names instead of numbers, and finds the recipient of an SMS |
| SMS | Shows your messages on the PC and sends the ones you write there |
| All files | Shows the files of the phone on the PC, and saves received files where you want them |
| Recording the screen (asked each time, unless you have started the helper from your PC and leave "Show the screen without asking" switched on) | Shows the screen of the phone on the PC, with its sound if you want. A notification says so all the time. Nothing is recorded on the phone |
| Camera | Lets the PC use the phone as a webcam, takes photos and scans for the PC, and reads the QR code when you connect. The picture is only taken while you see it in the app or the notification says so |
| Microphone | Lets the PC use the phone as a microphone, records voice memos, and is needed by Android for the sound of the screen |
| Do not disturb, changing system settings | Lets the PC switch these on the phone: sound mode, brightness, rotation and similar |
| Accessibility | Taps, scrolls and types on the phone while you use its screen from the PC. It only looks at the text field you are typing in, and stores nothing |
| Display over other apps | Opens a link that you send from the PC |
| Battery without restrictions | Keeps the connection while the screen is off |
| Showing notifications | Shows received files, the connection and what the PC wants to tell you |

The app also sends the name and model of the phone, its battery level and whether it saves power, its mobile signal and the
clipboard, if these are switched on.

Photos that you send keep the place where they were taken, if they have one and the app may see all files. Only your own PC gets them.

If you start the helper from your PC over a cable, the PC can also show single apps of the phone in windows and use them, and
switch Wi-Fi, Bluetooth and the hotspot. While an app window plays the sound of the phone, the PC gets everything that the phone
plays. If you want, the light of the phone stays off while the PC shows its screen. The helper is a part of the app, runs only on
the phone and only obeys Symbolon. While the phone sends its clipboard to the PC, that includes what you copy in other apps,
without what is marked as a password. The helper also tells Android once that Symbolon may show the screen without asking each
time. You can switch both off in the settings of the app. The helper ends when the phone restarts or when you stop it there.

If you want, your PC may start the helper again over Wi-Fi. This is off at first. The app then switches on the wireless debugging
of Android for a few seconds, and only in networks that you have allowed. It remembers these networks by the address of their
router. This list stays on the phone.

## What is stored on the PC

- The paired phones, your settings, your deck and your rules
- The files you send there, in the folder you choose
- What was copied on the PC or came from the clipboard of the phone, up to the number you choose. Passwords from password
  managers are left out. You can clear it, and switch it off
- The names, sizes and times of the last files that were sent or received
- Files, links and texts that are still waiting for the phone, for as long as you choose
- For synced folders, a list of what lies in them, so that the program notices changes
- If you switch on the copy of all photos, the photos in a folder that you choose, and a list of what has been saved. This is
  off at first, and switching it off leaves the folder alone

Notifications, messages, calls and contacts are not stored. The program shows them while it runs and forgets them when it
ends. The only exception are the copies that you make yourself: a button in the settings saves the contacts, the messages or
the list of calls as a file in your download folder, once each time you press it. These files are not encrypted.

A file of the phone that you only open on the PC is kept in a temporary folder until the program starts the next time.
Pictures and recordings of the screen are only saved when you press the button for it.

Notes that you write in Symbolon are stored on the phone and on every PC that is paired with it, and go to the other phones
of this PC as well. A note that you delete is deleted everywhere as soon as the devices are connected again.

The phone can also show the screen and the camera of the PC and play its sound. Each phone has to be let in on the PC first,
and the PC shows as long as somebody looks. Nothing of it is stored.

If you allow the terminal on the PC, the phone sends what you type there and receives what the PC answers. Symbolon keeps
this in memory only, while the terminal is open. The shell itself may write a history on the PC, as in any terminal.

## What is stored on the phone

The paired PCs with their keys, your settings, your notes, the names and pictures of the deck buttons on the PC, files that are still
waiting for the PC, and the names, sizes and times of the last 30 files that were sent or received. You can clear that list.
This is left out of Android's backups. What belongs to a PC is deleted when you remove it in the app, and
everything when you uninstall the app. A photo, scan or voice memo that you make in Symbolon goes to the PC. The phone
deletes its own copy when it is a day old and Symbolon starts again or makes the next one.

The app lock and the terminal ask for your fingerprint or the PIN of the phone. Android does the checking and only tells the
app whether it was right. The app never sees the fingerprint or the PIN.

## Finding PCs

To find a PC, the app sends a short question to the devices in your Wi-Fi. It contains a random number, and nothing about
you or your phone.

## Quick Share and LocalSend

These are two switches in the PC program, both off at first. While they are on, the PC tells the devices in its network its
name, so that they can find it and send something. With Quick Share this comes with random numbers that are new each time the
program starts, with LocalSend also with the word Linux and a fingerprint of a certificate that is stored on the PC. The program
shows the names of the devices that answer and forgets them when it ends.

While the page is open, the PC asks its network which devices are there. If you have chosen something to send, it also says so
over Bluetooth for a few minutes, with a random number and without a name, because phones only show themselves after that.
The device you send something to gets to know the name of the PC. Symbolon does not use a Google account for Quick Share and
sends nothing to Google.

## What goes to the internet

- **New versions.** Once a day the app and the PC program load a small file from the releases of Symbolon at GitHub, and the new
  version itself if you want it. They only say that they are Symbolon, not which phone or PC they run on. Like every website,
  GitHub sees the address of your internet connection, and handles it as its own
  [privacy statement](https://docs.github.com/site-policy/privacy-policies/github-general-privacy-statement) says. You can switch this
  off in the settings of both, under "This app" and "This program".
- **Album covers.** Some music programs on the PC only give the internet address of a cover. The PC program then loads the picture
  from there, encrypted, as the music program does itself.

- **Connecting over the internet.** This is off until you switch it on, on the phone or on the PC, and you can switch it off again at any
  time in the settings of both, under "Connection". Phone and PC then find each other with the help of a relay, a computer on the
  internet. What they send is encrypted from one to the other. It goes directly between them if possible, and through the relay if not.
  - A relay sees the internet addresses of both, a random number for each that Symbolon has made for this purpose, and when and how
    much they send. It does not see what that is, nor your name or your phone number.
  - The PC stays in contact with a relay while the feature is switched on. The phone does so only while it does not
    find the PC in the Wi-Fi and Symbolon is in use, or all that time if you choose "Stay connected while Symbolon is closed".
  - Now and then the PC asks all of these relays for an answer, to find out which one is the nearest.
  - The public relays are run by number 0, Inc., the makers of [iroh](https://www.iroh.computer), in several parts of the world. What they say
    about data is on [their page](https://www.iroh.computer/legal). You can also enter relays of your own on the PC. Then the public ones are
    not used.

There is nothing else that either of them loads or sends by itself.

## Your choices

Every feature can be switched off in the settings of the app, and every permission can be taken back in the settings of
Android. Removing a PC in the app, or the phone in the PC program, ends the pairing.
