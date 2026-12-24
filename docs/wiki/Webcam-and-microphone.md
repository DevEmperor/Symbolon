# Webcam and microphone

The camera of a phone is usually much better than that of a laptop. The page *Camera* on the PC makes it a webcam, and the phone a microphone.

<img src="pictures/pc-camera.webp" width="720" alt="The camera of the phone on the PC">

## Start it

Press **Start the camera**, and allow it on the phone. You can also start it there, with *Webcam* and *Microphone* on the start page.

On the page you choose front or back, zoom, light and how fine the picture is, from 720p to 4K. **60 pictures a second** is smoother, if the
phone can do it. **Fill the picture** avoids black at the sides while the phone stands upright. **Mirror the front camera here** only
changes what you see, others see you the right way round. You can save a picture and record a video, too.

The camera goes on while the screen of the phone is off. The notification on the phone shows that it runs, and stops it.

## Use it in other programs

**Firefox, OBS and the programs of GNOME** find the phone by themselves, under the name *Phone (Symbolon)*.

**Zoom, Discord, Chrome** and others only know cameras that look like a device. Press **Set it up** under *All programs*. Symbolon asks for your
password once and adds such a device. It stays there after a restart. This needs the kernel module v4l2loopback:

| Distribution | Package |
|---|---|
| Arch, Manjaro | `v4l2loopback-dkms`, with the headers of your kernel |
| Debian, Ubuntu | `v4l2loopback-dkms` |
| Fedora | `v4l2loopback` from RPM Fusion |

If you already have a virtual camera, for example that of OBS, it stays as it is. **Remove it** takes the device of Symbolon away again.

**Always offer it** keeps the camera in the lists of other programs even while the phone is off. As soon as a program wants the
picture, the phone asks whether it should begin.

## Microphone

It appears as *Microphone of* and the name of your phone, wherever a program lets you choose one. **Clear voice** takes echo and noise out. It
is better without it for music.
