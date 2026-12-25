# Command line

`symbolon` talks to the program that is already running. Once it is [installed](Getting-started#1-the-pc-program), the command is
available in every terminal whose `PATH` has `~/.local/bin`. Otherwise use the AppImage itself: `./Symbolon-….AppImage status`.

| Command | What it does |
|---|---|
| `symbolon status` | Shows the paired phones |
| `symbolon send FILE…` | Sends files and folders to the phone |
| `symbolon open LINK` | Opens a link on the phone. `tel:NUMBER` goes to its dialler |
| `symbolon text "TEXT"` | Puts a text on the clipboard of the phone |
| `symbolon clipboard` | Sends the clipboard of this PC |
| `symbolon ring` and `symbolon ring stop` | Lets the phone ring |
| `symbolon ping "TEXT"` | Shows a short message on the phone |
| `symbolon notify "TITLE" "TEXT"` | Shows a notification on the phone that stays there |
| `symbolon run COMMAND…` | Runs a command and tells the phone when it has ended |
| `symbolon note "TEXT"` | Writes a [note](Notes-scans-and-voice-memos) |
| `symbolon screen` | Shows the [screen of the phone](Phone-screen) |
| `symbolon panel` | Opens or closes the small panel |
| `symbolon window` | Opens or closes the window |
| `symbolon share FILE…` | Shares files with any [browser](Share-with-any-device#browser) by a QR code |
| `symbolon quickshare` | Lists the phones nearby with Quick Share |
| `symbolon quickshare DEVICE FILE…` | Sends files to one of them |
| `symbolon localsend` and `symbolon localsend DEVICE FILE…` | The same with LocalSend |

With several phones, `--phone NAME` says which one is meant. `symbolon --help` has the whole list.

## Examples

Tell me when the build is done, and whether it worked:

```bash
symbolon run make -j8
```

Send today's report every evening, with cron:

```bash
0 18 * * * ~/.local/bin/symbolon send ~/reports/today.pdf
```

Tell the phone when a disk gets full:

```bash
[ $(df --output=pcent / | tail -1 | tr -dc 0-9) -gt 90 ] && symbolon notify "Disk nearly full" "$(df -h / | tail -1)"
```
