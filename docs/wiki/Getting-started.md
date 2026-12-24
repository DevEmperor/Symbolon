# Getting started

You need a PC with Linux (x86_64) and a phone with Android 10 or newer, both in the same network. The PC can also be connected by cable to
the router.

## 1. The PC program

1. Download `Symbolon-….AppImage` from the [newest release](https://github.com/DevEmperor/Symbolon/releases/latest).
2. Allow the file to be run. In most file managers this is a switch in its properties. In a terminal:

   ```bash
   chmod +x ~/Downloads/Symbolon-*.AppImage
   ```
3. Open it.

The program asks whether to install itself. With **Install**, it is copied to `~/.local/bin`, and Symbolon appears in the menu and in the file
manager. The settings can undo that. **Keep the downloaded file** is on, so the file you have opened stays where it is. Switch it off, and the
file is deleted once the copy is there.

<img src="pictures/pc-settle.webp" width="720" alt="The question at the first start">

With **Not now**, Symbolon runs from where it is. *Settings*, *This program*, **Install** brings the question back.

If the PC says that the file cannot be started because of FUSE, see [Troubleshooting](Troubleshooting#the-appimage-does-not-start).

**Mouse and keyboard:** Linux does not let every program move the pointer. If yours does not, *Settings*, *Connection* shows it with a button.
It asks for your password once.

Closing the window does not end Symbolon. It stays in the tray, so that the phone can reach it. To have it there after every start of the PC,
switch on *Settings*, *This program*, **Start when I log in**.

## 2. The app

1. Open the [newest release](https://github.com/DevEmperor/Symbolon/releases/latest) on the phone and download `Symbolon-….apk`.
2. Open the file. Android asks whether your browser may install apps. Allow it.
3. If the phone refuses, see [Troubleshooting](Troubleshooting#the-phone-does-not-install-the-app). Samsung phones have a switch for that.

## 3. Pair them

Open Symbolon on both. The PC shows a code.

<img src="pictures/pc-pairing.webp" width="620" alt="The code on the PC">

**With the camera:** tap **Scan the code** in the app and point the phone at it. That is all.

**Without the camera:** the app lists the PCs in your network. Tap yours. Both now show six digits. If they are the same, confirm on both
sides. If they are not, somebody else is answering, so cancel.

**If the PC is not in the list:** tap **Enter the address** and type the address the PC shows below its code.

<p>
<img src="pictures/phone-start.webp" width="230" alt="The app looks for PCs">
<img src="pictures/phone-pairing.webp" width="230" alt="The six digits">
<img src="pictures/phone-welcome.webp" width="230" alt="Choosing a look">
</p>

The PC waits ten minutes for a new phone, then it closes the door. *Settings*, *Paired phones*, **Pair a phone** opens it again. You can pair
several phones with a PC, and several PCs with a phone.

## 4. Permissions

After pairing, the app shows what it can use and what each permission is for. Allow what you want. Everything else works without it, and you
can come back later under *More*, *Permissions*.

Android blocks some permissions for apps that do not come from a store: notifications, accessibility and others. Then

1. open the app info of Symbolon (the page has a button for it),
2. tap the three dots at the top right,
3. choose **Allow restricted settings**,
4. go back and try again.

## 5. Look around

The start page of the PC shows the phone, what is going on there, and what you need often. **Ctrl+K** finds every page, setting and action.
On the phone, *Home* has the same for the PC, *Control* is the touchpad and its neighbours, *Files* are the files of the PC, and *More* is
everything else.

<p>
<img src="pictures/pc-home.webp" width="620" alt="Start page of the PC">
<img src="pictures/phone-home.webp" width="200" alt="Start page of the phone">
</p>
