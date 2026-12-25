# Screen of the phone

The page *Screen* on the PC shows the phone, live and with its sound, and lets you use it.

<img src="pictures/pc-phone-live.webp" width="720" alt="The screen of the phone in the window of the PC">

## Start it

Press **Show the screen**. Android asks on the phone whether that is all right. If it offers a choice, take the whole screen, not a single app.

### Without a question on the phone

Android asks each time, unless the [helper](Apps-in-windows#start-the-helper) has told it once that Symbolon may do this. Start the helper, and
from then on the screen appears on the PC as soon as you press the button. Android remembers that, also after a restart of the phone, when the
helper no longer runs. A notification on the phone still says that its screen is shown.

If you would rather be asked, switch off **Show the screen without asking** in the app, under *More*, *Rights of the PC*.

To use the phone from the PC, Symbolon needs the permission that Android calls *Accessibility*. Without it you can only look.

## Use it

| On the PC | On the phone |
|---|---|
| Click | Tap |
| Hold the button | Long press |
| Hold and move | Swipe |
| Wheel | Scroll |
| Ctrl and wheel | Zoom |
| Right button | Back |
| Middle button | Home screen |
| Keyboard | Types into the text field you have tapped |
| Ctrl+C and Ctrl+V | Copy and paste between phone and PC |

The bar next to the picture has back, home, the recent apps, the notifications and the quick settings. It also takes a **picture**, records a
**video**, switches the **sound**, and moves the phone **into a window of its own**, which F11 makes as large as the screen.

<img src="pictures/pc-mirror.webp" width="330" alt="The phone in a window of its own">

**Keep in front** keeps that window above all others. It is there in KDE Plasma and under X11. Elsewhere, use the menu of your desktop.

### Keep the phone dark

With the [helper](Apps-in-windows#start-the-helper), **Keep the phone dark** switches off the light of the phone while the PC shows its screen. The phone
goes on as if it was on, so nobody next to it sees what you do, and it needs less power. The light comes back when you stop, or when you press the
power button of the phone. Not every phone lets the helper do that. If yours does not, the switch is not there.

## Picture

Before you start, choose what matters more:

- **Sharp:** every small letter is clear. Needs a fast Wi-Fi
- **Balanced:** smooth and clear in most networks
- **Light:** for a weak Wi-Fi

**With sound** plays the sound of the phone on the PC, and the phone itself is silent meanwhile. Some apps do not let others hear them, for
example during calls.

## When the connection is lost

If the Wi-Fi is gone for a moment, the PC waits up to two minutes and then goes on by itself. **Cancel** ends the waiting. The same goes for app
windows, the camera and the microphone.

The phone does not ask you again for that. Only for its screen Android does, if it [asks each time](#without-a-question-on-the-phone) anyway.

## What stays black

Banking apps, password managers and films with copy protection forbid other apps to see them. Android then shows black there, and
Symbolon cannot change that.
