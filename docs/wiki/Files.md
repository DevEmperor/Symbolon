# Files

## From the phone to the PC

- In any app, tap **Share** and choose Symbolon. That works with photos, documents, links and texts
- *Send files*, *Send photos* and *Take a photo* are on the start page of the app
- *More*, *Send a folder* takes everything that is in it

The PC shows a pop-up when something has arrived. **Save to…** puts it somewhere else. Received files land in your download folder, unless you
choose another one under *Settings*, *Files and clipboard*, **Save received files in**, or let it **Ask every time where to save**.

Files keep the date they had, in both directions. Android takes the place out of photos when an app hands them on. With the permission *All files*, the app
sends the original, and the place stays in it.

## From the PC to the phone

- Drop files or folders on the window of Symbolon
- *Send files* on its start page
- In Dolphin, GNOME Files, Nemo and Thunar, right-click a file and choose **Send to phone**
- `symbolon send FILE…` in a terminal

On the phone, they are under *Files*, *Received here*, and in its download folder.

## Look through the phone

<img src="pictures/pc-files.webp" width="720" alt="The files of the phone on the PC">

The page *Files* on the PC shows the storage of the phone. Open files, save them, rename and delete them, make folders, and drop files into
the one you see. The app needs the permission *All files*. What you delete here is gone, there is no trash for it.

**In the file manager:** *Open in the file manager* shows the phone like any other folder, so every program can open files from it. In Dolphin,
the phone is also in the sidebar while it is connected.

## Look through the PC

<img src="pictures/phone-files.webp" width="250" alt="The files of the PC on the phone">

*Files*, *On the PC* in the app shows the home folder of the PC. Tap a file to open it, or copy it to the phone. Hidden files and everything
outside of the home folder stay invisible. *Settings*, *What the phone may do*, **Look through my home folder** switches it off.

## When the other side is away

Files, links and texts wait and are sent as soon as phone and PC meet again, also after a restart of either. How long they wait is under
*Settings*, *Files and clipboard* on the PC, and under *More*, *Sharing* on the phone. If the connection is lost in the middle, the rest is sent as
soon as it is back. A file that was only there in part is sent again from its beginning, and files that have already arrived are not saved twice.

## Links

A link that you share from the phone opens on the PC at once. In the other direction use `symbolon open https://…`. Both sides can show a
notification instead of opening it.
