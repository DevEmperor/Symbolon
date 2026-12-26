# Symbolon protocol, version 1

Port 47820 on the PC, for UDP and TCP. All numbers are big-endian. Every packet starts with `'S' 'Y' version type`.

* **UDP** carries the pointer, keys and the pen, for one phone at a time.
* **TCP** carries everything else, for all paired phones at once: see "Channel" at the end.

UDP for the pointer: a lost packet must never hold back the ones after it. Movement is sent as a running
total, so the next packet repairs a lost one by itself. Clicks, keys and text are numbered and repeated
until the other side has confirmed them, so none is lost and none arrives twice or out of order.

## Finding the PC

| Type | Name | Direction | Content |
|---|---|---|---|
| `0x01` | DISCOVER | phone → PC | nonce[8], zeros up to 120 bytes (an answer is never longer than the question) |
| `0x02` | ANNOUNCE | PC → phone | nonce[8], pcId[16], flags (1 = pairing is open), string name |

The phone asks by broadcast, and by one packet to every address of its /24 network if nothing answers.
`string` = one length byte + UTF-8.

## Pairing (once)

The code comparison works like Bluetooth's: the phone commits to its key before it sees the PC's key, so
somebody in between has one guess in a million and cannot search for matching codes.

| Type | Name | Direction | Content |
|---|---|---|---|
| `0x10` | PAIR_START | phone → PC | phoneId[16], commit[32] = SHA-256(phonePub ‖ phoneNonce), string name |
| `0x11` | PAIR_ANSWER | PC → phone | phoneId[16], status (0 ok, 1 pairing closed, 2 busy), pcId[16], pcPub[65], pcNonce[16], string name |
| `0x12` | PAIR_REVEAL | phone → PC | phoneId[16], phonePub[65], phoneNonce[16], confirmed, mac[32] |
| `0x13` | PAIR_STATE | PC → phone | phoneId[16], state (0 waiting, 1 accepted, 2 refused), mac[32] |

* Keys are P-256, public keys uncompressed (65 bytes).
* `pairKey = HKDF-SHA256(ikm = ECDH, salt = phoneNonce ‖ pcNonce, info = "symbolon pair", 32)`
* `code = first 4 bytes of SHA-256("symbolon code" ‖ phonePub ‖ pcPub ‖ phoneNonce ‖ pcNonce ‖ phoneId ‖ pcId) mod 1 000 000`
* mac of PAIR_REVEAL: `HMAC(pairKey, "phone" ‖ phoneId ‖ confirmed)`; mac of PAIR_STATE: `HMAC(pairKey, "pc" ‖ phoneId ‖ state)`
* **With the QR code** nobody compares anything. It says
  `symbolon:pair?id=<pcId>&key=<secret>&port=47820&at=<addresses, comma>&name=<name>`, `id` and `key` as base64url
  without padding. The secret is 16 random bytes, works once, and is replaced whenever pairing opens or it was used.
  * PAIR_REVEAL gets 32 more bytes: `HMAC(secret, "scanned" ‖ phonePub ‖ pcPub ‖ phoneNonce ‖ pcNonce ‖ phoneId ‖ pcId)`,
    with confirmed = 1. If the proof is right, the PC accepts at once. If not, it answers state 2: the code is not valid any more.
  * PAIR_STATE gets 32 more bytes: `HMAC(secret, "shown" ‖ the same ‖ state)`. The phone believes state 1 only with this proof.
  * The phone ignores answers from any other pcId than the one in the code.
  * A `symbolon:` link can be opened by any app or website, so the phone asks before it pairs that way.
* Without the QR code, both people-facing sides confirm the code. The PC keeps the key once both have; the phone once it receives state 1.
* The phone repeats its packets; the PC only answers.
* After five attempts that lead to nothing, the PC closes pairing until it is opened there again.

## Session (every connection)

| Type | Name | Direction | Content |
|---|---|---|---|
| `0x20` | HELLO | phone → PC | phoneId[16], pub[65], nonce[16], mac[32] = HMAC(pairKey, "hello" ‖ packet so far) |
| `0x21` | WELCOME | PC → phone | phoneId[16], session u32, pub[65], nonce[16], mac[32] = HMAC(pairKey, "welcome" ‖ HELLO ‖ packet so far) |
| `0x22` | UNKNOWN | PC → phone | phoneId[16], nonce[16] of the HELLO: this phone is not paired here |
| `0x30` | DATA | both | session u32, counter u64, AES-256-GCM ciphertext with tag |

* `keys = HKDF-SHA256(ikm = ECDH ‖ pairKey, salt = phoneNonce ‖ pcNonce, info = "symbolon session", 64)`:
  the first 32 bytes encrypt phone → PC, the last 32 PC → phone.
* The keys come from fresh key pairs each time: a pairKey that leaks later does not open recorded sessions.
* GCM nonce: 4 zero bytes ‖ counter. Additional data: the 16 bytes before the ciphertext. Counters start at 1
  and only count up; a packet with a counter that was already seen (window of 64) is dropped.
* A new session replaces the old one only with its first valid DATA packet, so a replayed HELLO changes nothing.

### DATA phone → PC

```
sampleTime u32 (µs, wraps)   when the movement below was measured
sendTime   u32 (µs, wraps)   returned by the PC, for the round-trip time
ack        u32               last event of the PC that arrived in order
x y        i32 i32           running total of the pointer movement, 1/256 px (wraps)
sx sy      i32 i32           running total of scrolling, 1/256 of a 1/120 wheel notch (wraps)
zoom       i32               running total of zooming, same unit
flags      u8                1 = something is held down, 2 = goodbye
count      u8
events     count × { id u32, time u32, x i32, y i32, type u8, length u16, payload }
```

x and y of an event are the running totals at the moment of the event: the PC moves exactly there before
it presses the button.

| Event | Payload |
|---|---|
| 1 BUTTON | button (0 left, 1 right, 2 middle, 3 back, 4 forward), down |
| 2 KEY | Linux key code u16, down |
| 3 TEXT | UTF-8 to type at the caret |
| 4 ERASE | number of backspaces u16 |
| 5 ACTION | 1 desktop left, 2 desktop right, 3 overview, 4 show desktop, 5 lock |
| 6 PEN | x u16, y u16 (0 to 65535 across the screen), pressure u16, state (1 near, 2 touches, 4 button, 8 eraser, 0 gone) |
| 7 PAD | the whole game controller: buttons u16 (from the lowest bit: A, B, X, Y, left and right shoulder, back, start, guide, left and right stick, up, down, left, right), left stick x y i16, right stick x y i16 (down is positive), left and right trigger u8. Empty: it is put away. Repeated every 10 seconds while it is in use, since the PC unplugs a controller it has not heard of for a minute |

### DATA PC → phone

```
echoTime u32    sendTime of the packet this answers
ack      u32    last event of the phone that arrived in order
flags    u8     1 = paused on the PC, 2 = goodbye
count    u8
events   count × { id u32, type u8, length u16, payload }
```

| Event | Payload |
|---|---|
| 1 INFO | screen width u16, height u16 (logical pixels), string name |
| 2 RUMBLE | what a game does with the controller: strong motor u16, weak motor u16, milliseconds u16. All zero: be still |

### Timing

* Movement goes out at most every 5 ms, clicks and keys at once. Unconfirmed events are repeated every 20 ms.
* The phone sends something at least every 100 ms while in use and every 250 ms otherwise, and the PC answers.
  This is not politeness: a PC on Wi-Fi with power saving takes up to 0.4 s to wake up, and 2 ms while awake.
* The PC plays the movement back a few milliseconds late, evenly spaced by `sampleTime`, so that the uneven
  arrival of Wi-Fi packets does not show as stutter.
* If the phone falls silent for 1.5 s, the PC lets go of every held button and key.

## Knock

A PC that has just started or woken up tells its phones that it is there, so that they connect at once.

| Type | Name | Direction | Content |
|---|---|---|---|
| `0x2a` | KNOCK | PC → phone (UDP) | pcId[16], unix time u64, random[8], mac[32] = HMAC(pairKey, "knock" ‖ packet so far) |

## Channel

TCP to the same port. The phone always connects, because the PC cannot reach a sleeping phone.

| Type | Name | Direction | Content |
|---|---|---|---|
| `0x28` | CHANNEL_HELLO | phone → PC | phoneId[16], pub[65], nonce[16], ticket u32, mac[32] = HMAC(pairKey, "channel" ‖ packet so far) |
| `0x29` | CHANNEL_WELCOME | PC → phone | phoneId[16], pub[65], nonce[16], mac[32] = HMAC(pairKey, "channel welcome" ‖ CHANNEL_HELLO ‖ packet so far) |
| `0x22` | UNKNOWN | PC → phone | phoneId[16], nonce[16]: this phone is not paired here |

* `keys = HKDF-SHA256(ikm = ECDH ‖ pairKey, salt = phoneNonce ‖ pcNonce, info = "symbolon channel", 64)`, first half
  phone → PC.
* After that, both sides send pieces: `length u32 ‖ AES-256-GCM(piece)`. The nonce is a counter that starts at 1.
* A message is a piece with `jsonLength u32 ‖ JSON ‖ bytes`. The bytes are a picture that belongs to it. At most 8 MB.
* The first message decides what the connection is for:
  * `{"type":"control"}`: the lasting connection with the messages below. One per phone, a new one replaces the old one.
  * ticket ≠ 0: a stream the PC has asked for with `stream{ticket}`.
  * `{"kind":"files"}`, `{"kind":"browse"}`, `{"kind":"terminal"}`, `{"kind":"speed"}`, `{"kind":"pc-screen"}`,
    `{"kind":"pc-camera"}` or `{"kind":"pc-sound"}` with ticket 0: a stream that the phone wants.
* The PC sends `alive` every 30 s and the phone answers it. The phone gives up after 45 s without a word, the PC after 75 s.
* While somebody looks at the app, the phone sends `alive` with `ask: true` every 3 s, and the PC answers it with `alive` and
  `answer: true`. The phone gives up when an answer is missing for 8 s. A PC that has never answered does not know the question, and
  nothing follows from its silence.
* When the control connection begins anew, both sides end the streams between them that have been waiting for 4 s. After an outage,
  TCP itself might take half a minute to notice that they are of no use any more.
* If the PC is silent in the same Wi-Fi, the phone asks for a direct link (TDLS) and ends it again. That clears up links that only
  one side still believes in. It tries this at once, and then after 8, 20, 60 and every 300 seconds until the PC answers.
* Unknown messages and unknown fields are ignored, so that phone and PC may have different versions.

### Messages phone → PC

| Message | Content |
|---|---|
| `hello` | name, model, version |
| `can` | what the phone allows, by feature: `yes`, `permission` (Android has not been asked yet) or `off` (switched off in the app). `helper` is `yes`, `gone` (there was one until the phone ended it) or `none`, see below. While it runs, `helper-ends` is `yes` if locking the phone will end it. `helper-wireless` says whether it can be started over the Wi-Fi: `yes`, `no` (not allowed yet) or `none` (this phone cannot). `screen-asks` is `yes` if Android asks before the screen is shown, `no` once the helper has put an end to that, and `chosen` if somebody wants to be asked. `dark` (its light can go out while the PC shows it) and `windowSound` (the sound of its apps can go to the PC) are only `yes` while the helper runs, and only if this phone can do that |
| `helper-secret` | secret: 32 hexadecimal digits, the answer to `helper-wanted`. If that was `wireless`, also the port where the phone lets the PC in, 0 = it does not |
| `helper-refused` | nobody has allowed what `helper-change` wanted |
| `sims` | sims: the SIM cards (id, name). sms, call: the ids of the ones the phone usually takes. Empty without the permission for calls. mms: how many bytes a picture message may have, 0 = the phone cannot send any |
| `phone-screen` | width, height |
| `phone-shape` | what the phone looks like, for the drawing on the PC, and its wallpaper as a small picture |
| `controls` | state: torch, ringer, dnd, rotate, brightness, music and so on, only what has changed. can: for each of them `yes`, or which permission is missing. wifi, bluetooth and hotspot need the `helper`, and are left out as long as there has never been one |
| `control-refused` | what, reason |
| `battery` | level (-1 = not shown on the PC), charging, saving (Android saves power and may cut the connection) |
| `signal` | network, bars |
| `clipboard` | text, or a PNG. asked = somebody pressed a button for it, otherwise it follows the switch. age = how many milliseconds ago it was copied, 0 if just now. Without `asked`, both sides only take it if what they have is older, or if they do not know how old that is and it was copied within the last 10 minutes. secret = marked as such by the app it comes from (a password) |
| `clipboard-wanted` | |
| `text`, `link` | text, url: shared from another app |
| `ping`, `ring-pc`, `ringing` | on |
| `notifications` | keys of all that are there |
| `notification` | key, package, app, time, title, text, clearable, actions, reply (what the empty field says), replyLabel, silent, known, launch (false: there is no app that could be opened), and a PNG |
| `notification-gone` | key |
| `live` | something that runs, such as a delivery or a download: key, app, title, text, progress (0 to 1), running (no measure), until (end of a countdown), or gone. At most once a second for each. The PNG only comes with the first one |
| `call` | state (ringing, talking, missed, over), number, name, time, quiet (it makes no sound, so it cannot be silenced), and a picture |
| `sms-threads`, `sms-messages`, `sms-picture`, `sms-sent`, `sms-changed`, `contacts` | answers to the questions below. A message has id, text, mine, failed, from, time, sim, pictures (numbers of the parts) and others (part, kind, name) |
| `call-log`, `face`, `dialled`, `calls-changed` | calls (id, number, name, kind in/out/missed/declined/blocked, time, seconds), older, more / number and a picture / how: calling, ready (the number stands in the phone app), failed |
| `apps`, `app-icon`, `app-started`, `apps-changed` | apps (id, name, own) / id and a PNG / id, how: open, waiting (in the notifications), failed |
| `copy-made` | what, error: the answer to `make-copy` |
| `picture-asked` | how: open (the camera is), waiting (in the notifications), off (the phone does not allow it) |
| `phone-media` | what the phone plays, or nothing |
| `player`, `set-volume`, `set-microphone` | the controls of the PC's players and speakers. `player` has id, action (play-pause, next, previous, stop, position, skip) and value: where to go for position, how far for skip, in ms. With `show`, `set-volume` also appears on the screen of the PC |
| `run-command`, `stop-command` | id. Presses a button of the deck. Only what was set up on the PC can be done |
| `deck-pictures` | names: the pictures of the deck that the phone does not have yet, at most as many as there are buttons |
| `pc-power` | action: lock, unlock, screen-off, sleep, restart, shutdown. With minutes, the PC does it by itself after that time: pause (the music), lock, screen-off, sleep or shutdown. There is only one such plan, and minutes 0 takes it back |
| `laser` | on, dx, dy (steps of a screen that is 1920 wide) |
| `slide` | next |
| `want-file` | path of a file in the home folder of the PC |
| `terminal-ask` | key: the public key (P-256, 65 bytes in hex) that proves who opens a terminal. The PC asks whether this phone may |
| `terminals-wanted` | |
| `terminal-end` | number, 0 for all of them |

### Messages in both directions

| Message | Content |
|---|---|
| `apart` | Somebody has disconnected the two by hand. Whoever says it closes the connection. A phone that was disconnected on the PC gets this as the first and only message when it comes back, and asks again only every 15 s while somebody looks at the app and every 5 minutes otherwise, or when the PC knocks |
| `far` | whether the two may meet over the internet, see "From outside". on, possible (the program for it is there), and with `on` also id: how this side is called out there. From the PC also relay (where it waits) and own (its relays, with spaces between them, if it does not use the public ones). Both say it when the connection begins and whenever something changes. now = somebody has switched it, so the other side does the same and answers with `far`. It is said again at every connection until the other side has said anything about it, because that may have an older version. Without relay, the PC is about to move to the relays in own |
| `notes` | notes (id, text, hue, pinned, made, time; a deleted one only id, time, gone). All of them when the connection begins, after that what has changed. Whoever gets one that is newer than its own takes it, and the PC tells the other phones. A line that begins with `- [ ]` or `- [x]` can be ticked off |

### Messages PC → phone

| Message | Content |
|---|---|
| `hello` | name, version, macs (to wake the PC up) |
| `pc-status` | battery, charging, locked, awake, files, screen (may be seen), camera (there is one, and it may be seen), power, width, height, plans (what `pc-power` can do later), plan and planIn (what it is going to do, and in how many milliseconds) |
| `control` | what, value: change one of the things from `controls` |
| `stream` | ticket: the phone opens a connection with it |
| `clipboard`, `clipboard-wanted`, `text`, `link`, `ping`, `ring`, `pc-ringing` | as above |
| `ask-permission` | permission that is missing for something the user wants to do on the PC |
| `helper-wanted` | the PC is about to start the helper. With wireless, it has found no cable and wants to come over the Wi-Fi. With quiet, nobody waits for it, so the phone does not ask anybody |
| `helper-change` | what, on: `stay` (locking the phone does not end it any more) or `wireless` (it may be started over the Wi-Fi). Only while the helper runs. The answer is a new `can`, or `helper-refused` |
| `ask-picture` | what: photo or scan. The phone opens its camera. What is taken there comes as `files` with `asked`, and the PC also puts a photo on the clipboard, but only if it has asked within the last half hour |
| `notification-dismiss`, `notification-action`, `notification-reply` | key, index, text |
| `pc-notification` | id, app, title, text, and a PNG |
| `call-action` | accept, decline, silence, decline-with-text |
| `sms-threads`, `sms-messages`, `sms-picture`, `sms-send`, `contacts` | thread, before, part, to, text, sim, query. An unknown sim, such as -1, means the usual one. `sms-send` also has parts (ids of files that came with `sms-part`) and group. With either of them it goes out as one MMS to all, otherwise as an SMS to each |
| `sms-part` | id, name, kind, and the file. The phone keeps it for the next `sms-send` that names it, at most ten and 40 MB for each PC, and forgets all of them when the PC is gone |
| `sms-save` | part: a file that came with a message. The phone sends it as `files` |
| `call-log`, `face`, `dial` | before / number / number, sim. Codes with `*` and `#` are only put into the phone app |
| `apps`, `app-icons`, `app-start`, `app-page` | nothing / ids / id / id, what: info, remove |
| `make-copy` | what: contacts, messages or calls. The phone writes them into a file, sends it as `files`, and answers `copy-made` with what and error (empty, or `empty`, `off`, `permission`, `failed`) |
| `players`, `cover`, `volume` | what the PC plays (`skip`: that action is possible, `waiting`: it plays, but its time stands still while more is loaded, `art`: the name of its cover, which arrives before), its speakers, and in `programs` the volume of each program (`set-volume` with `program` changes it) |
| `program-icon` | id of such a program, with its icon as a PNG |
| `phone-media-action` | action, value |
| `deck-picture` | name, and the picture as a PNG: an answer to `deck-pictures` |
| `commands` | the deck: `commands` with id, name, kind, ask, icon, picture (instead of the icon, by a name that changes with its content), hue and page, and `pages` with id and name. The PC does not say what a button does, only its kind: `command`, `keys`, `text`, `open`, `do`, `several` or `switch` |
| `lit` | `on`: ids of the buttons that are switched on or whose thing is going on |
| `command-output` | id, text, over, code. Only for the kind `command` |
| `phone-input` | kind (begin, end, at, move, down, up, scroll, zoom, text, erase, enter, key), dx, dy, x, y, by, text, key (back, home, recents, switches, power, up, down, start, end, tab, delete, all, undo, copy, cut) |
| `terminals` | allowed, shells: number, name (what runs in it), shown. Sent at the beginning and with every change |

### Files

* `{"kind":"files","files":[{"name","size","time"}],"asked","again"}`, then the contents one after the other in pieces of
  at most 256 KB. The receiver answers `{"ok":true}` or `{"ok":false,"error"}`. Names may contain folders (`a/b.txt`). The
  receiver takes nothing that leads out of the target folder. With `again`, the connection was lost the first time: a file
  that is there already with the same content is not saved twice. Whoever sends keeps what it could not send, also over a
  restart, and tries it when the other side is back. The other side does not need to know about that.
* `{"kind":"browse"}`, then questions and answers in turn. The PC asks the phone: `roots`, `recent`, `list`, `stat`,
  `read`, `write`, `mkdir`, `delete`, `move`, `copy`, `thumb`. The phone asks the PC only for `list`, and only sees the
  home folder without hidden files.
* For folders that are kept the same, the PC does all the work and the phone only answers. `tree` with path, hidden, from
  and count gives every file below a folder with its name from there, size and time, then `next` and `more`, and in `blind`
  the folders that could not be read. `sum` gives the SHA-256 of a file. `write` with `was` (size and time, a size of -1 for
  a file that was not there) and `discard` with size and time only do something if the file is still as the PC knows it,
  otherwise the answer has `changed`. `discard` puts the file into the trash and removes folders that are empty after it, up
  to `below`. `mkdir` with `parents` makes everything that is missing on the way.
* The same line has the photos: `albums` gives id, name, count and cover, `photos` with album (empty: all), from and count
  gives path, name, time, size, video, length, width and height, the latest first, then `next` and `more`. `trash` with
  paths puts photos into the trash of the phone. `thumb` takes a size, up to 512 the small picture that Android keeps, up to
  4096 the photo itself, upright and as a JPEG. `photos-changed` says that there is something else to see, with `new` for
  one that was just taken.
* "Open in the file manager" starts a small WebDAV server on the PC. It listens on localhost only, and its address
  contains a secret that changes with every start. For KDE programs, the plugin in `desktop/kde/worker` shows the same folders as
  `symbolon://phone-ID/`. It asks the running program for the address over D-Bus.

### Speed

`{"kind":"speed"}`, and whoever has asked for the stream measures. `ping` is answered with `ping`. Any number of `take` with
bytes and then `over` is answered with `took{bytes}`. `give{ms}` is answered with `take` for so long, at most 3 s, and `over`.

### Terminal

A phone may open one only after somebody has allowed it on the PC, which then keeps the key from `terminal-ask`. The private
half lies in the secure hardware of the phone, which uses it only for a few seconds after the fingerprint or the PIN.

1. Phone: `{"kind":"terminal","number","have","columns","rows","grant"}`. number 0 is a new one, have is how many bytes of
   it the phone already knows, grant is left out if there is none.
2. Without a valid grant, the PC answers `{"ok":true,"challenge"}` (32 bytes in hex), and the phone `{"signature"}`: ECDSA
   with SHA-256 over "symbolon terminal" ‖ pcId ‖ phoneId ‖ challenge.
3. PC: `{"ok":true,"grant"}`. The grant is valid for further terminals and connections as long as one is open, and five
   minutes longer.
4. PC: `{"ok":true,"number","at","fresh","end"}`. at is the number of the first byte that follows. fresh = the phone has to
   begin with an empty screen. Everything before end was said before this connection.

An answer with `"ok":false` has an `error` that can be shown. After that, each piece begins with a byte for what it is:

| Phone → PC | |
|---|---|
| 0 | typed bytes |
| 1 | the size of the screen: columns u16, rows u16 |
| 2 | confirms everything up to this byte: u64 |
| 3 | ends the shell |
| 4 | sign of life |

| PC → phone | |
|---|---|
| 0 | what the shell says |
| 1 | the shell is over: u32, 128 + the signal if one has ended it |
| 2 | the size that the screen had from the next byte on: columns u16, rows u16. Only for what was said before `end` |

At most 128 KiB are on the way without being confirmed, so that Ctrl+C takes effect at once. The PC keeps the last MiB of
each shell, up to eight shells for each phone, and ends the ones that nobody has looked at for a day.

### Screen, camera and sound

Every picture or sound has a stream of its own, so that nothing else has to wait for it. The PC opens the ones from the phone
with `{"kind":"screen"}`, `{"kind":"camera"}` or `{"kind":"microphone"}`, the phone the ones from the PC with
`{"kind":"pc-screen"}`, `{"kind":"pc-camera"}` or `{"kind":"pc-sound"}`. What is wanted stands beside it: size (pixels of the
longer side), fps, rate (bits per second), sound, and for the screen of the PC monitor and second (a monitor that only exists on
the phone). The cameras of a PC are chosen like monitors, and have no pointer. For the camera of the phone: front, zoom, torch,
fill (cut off instead of black bars), turn (degrees). For the microphone: muted, clear (Android takes away noise and echo).

The answer `{"ok":true}` or `{"ok":false,"error"}` may take two minutes, since somebody may have to agree first. Errors that
both sides know are `refused`, `off`, `background` (Android does not let the app begin now), `replaced`, `lost`, `busy` (another
app has the camera), `missing` (no such camera), `failed`, `locked`, `stopped` (on the other side); anything else is a sentence
that can be shown.

If the camera or the microphone is started on the phone, it says `cast-offer {"kind":"camera"}` or `{"kind":"microphone"}`. The
PC opens the stream then, and for ten seconds the phone does not ask its user again.

If the network cuts off a stream from the phone, the PC asks for it again as soon as the phone is back, for up to two minutes. In that time
the phone does not ask its user a second time, as long as nobody has stopped it there. Only a stream that ended without packet 7 counts as
cut off. For the screen, Android itself still asks, unless the helper has told it not to.

For the screen of the phone, `dark` switches off its light while it goes on as if it was on, so that the PC still sees everything and can
use it. The light comes back when the stream ends, and `dark` can also be changed with packet 6.

`{"kind":"app"}` is one app of the phone in a window of the PC, with app (its id from `apps`), width, height, density (dots per
inch, as Android counts them), fps, rate and sound. With sound, the phone sends everything it plays instead of playing it itself, and
only once, even if several apps are open. It needs the helper. Nobody is asked, but the answer can be `helper` (it is not
running), `notHere` (the app cannot run there) or `locked`. It ends with `closed` when somebody has gone back out of the app. The PC
changes width, height and density with the size of its window, and sends the mouse and the keyboard as
`{"input":{"kind"}}` with packet 6: `at` (x, y from 0 to 1), `down`, `up`, `scroll` (dx, dy, 96 for each notch), `zoom` (by), `text`
(text), `press` (code, meta: the numbers that Android gives its keys), `copy`, `cut`. While the window is minimized, `pause`
switches the display off.

| Sender → receiver | kind u8, number u32, time u32 in µs, then |
|---|---|
| 0 | what follows, as JSON: width, height, sound; for a phone also screenWidth, screenHeight; for a PC monitors (name, width, height), monitor, point (it takes the pointer) |
| 1, 2 | a picture, H.264 with start codes. 2 = can be shown without the ones before, and begins with SPS and PPS |
| 3 | sound: 48 kHz, 16 bit, 10 ms, stereo or as many channels as the format said (the microphone has one). Silence is not sent |
| 7 | the end, and why |
| 8 | sign of life |
| 10 | how the camera or the microphone is set now, as JSON: front, both (there are two to choose from), zoom, least, most, torch, hasTorch, fill, turn, muted, clear. Comes at the start and whenever something changes, on either side |

| Receiver → sender | kind u8, then |
|---|---|
| 4 | has got the picture with this number (u32). The sender measures the delay with it, and sends less if it grows |
| 5 | needs a picture of kind 2 |
| 6 | wants something changed: pause, size, fps, rate, sound, monitor, or what the camera and the microphone know, as JSON |
| 7 | the end |
| 8 | sign of life, every five seconds |
| 9 | only for the screen of a PC, one or more of: 0 = pointer to x u16, y u16 (0 to 65535), 1 = button u8, down u8, 2 = wheel vertical i16, horizontal i16 in 1/120 notches |

Whoever ends it says so and closes only their own half, so that the other side still gets everything.

### The helper

Android lets only its own shell make displays on which other apps run, and switch Wi-Fi, Bluetooth and the hotspot. A PC on the
cable that is allowed to debug can start a program as this shell. The helper is such a program. It is a part of the app file, and
the PC starts it with `adb shell` and `app_process`:

1. The PC says `helper-wanted`, and the phone answers `helper-secret` over the encrypted connection.
2. The PC starts `net.devemperor.symbolon.helper.HelperMain SECRET` on every phone on the cable. The secret has to look like one, since it
   ends up in a command line.
3. The helper offers itself to the app with a broadcast. The app takes it only if the secret is right and the sender has a right
   that only the shell and the system have. The helper ends if no app takes it within twenty seconds.
4. From then on it only does what an app with the user id of Symbolon asks for. It has no connection of its own.

It goes on without the cable, until the phone restarts, USB debugging is switched off or somebody stops it in the app. After an
update of the app, it starts the new version of itself.

Android ends everything that was started with `adb` whenever it changes what USB does. If file transfer is the default for new
connections, this happens each time the phone is locked and unlocked. `helper-change` with `stay` sets this default to nothing, and
keeps the old one to put it back.

Without a cable, the PC can also come over the Wi-Fi. For this, the helper gives the app the right `WRITE_SECURE_SETTINGS` when
somebody switches `wireless` on:

1. The PC says `helper-wanted` with `wireless`. The app switches on wireless debugging. In a new network, Android asks first.
2. The app finds the port and sends it with `helper-secret`. The PC goes there with `adb connect`. Android only lets it in if it was
   allowed over the cable before.
3. The PC starts the helper as above. The app then switches wireless debugging off again, if it was off before. The helper stays.

## From outside

If somebody has switched it on, a phone that is not in the same network reaches the PC over the internet. Everything above stays as it is, it only
takes another way. The code for that is in `far`, and is the same on both sides. It is built on [iroh](https://github.com/n0-computer/iroh), which finds a
direct way between two devices behind routers, uses a relay as long as there is none, and encrypts from one end to the other (QUIC with
TLS 1.3).

1. Each side has a key pair for this alone (Ed25519). The public half is its `id` in the message `far`, which only goes over a connection that
   exists already. So both know each other before they meet outside. Nothing is published anywhere, and nobody can look up an id.
2. The PC waits at the nearest relay and tells its phones which one that is. It only does so while a paired phone has told it an id.
3. The phone calls the id of the PC at that relay, and after 5 s at all relays it knows. The protocol is called `symbolon/1`. The PC closes the
   connection at once if the id of the phone is not on its list.
4. On the phone, each PC gets a port on 127.0.0.1, for TCP and UDP. Only sockets that the app has announced get in there, so that other apps
   cannot use it. On the PC, everything comes out at the usual port, from the address 127.0.0.2.
5. There, the phone has to prove who it is as always: "Session" and "Channel". The way itself gives no rights. The PC takes no pairing, no browser and
   no search from this address.

| In the QUIC connection | |
|---|---|
| a stream in both directions, opened by the phone | one TCP connection |
| a datagram: number u16, content | a UDP packet. number is the socket of the phone, and the answer has the same one |
| a stream in one direction with the same content | a UDP packet that is too large for a datagram |
| number 0, then stream u64, bytes u64 | how much of this stream the receiver has passed on, every 64 KB or 50 ms |
| a stream in one direction with one byte | nothing. That it arrives shows that the other side is still there |

A relay may be very slow, and whatever waits in front of it holds up everything else. Therefore the sender sends only as much of a stream ahead of these
reports as fits on the way three times, plus a quarter of a second, and between 96 KB and 4 MB. The whole connection slows down as soon as its packets have to
wait for more than 100 ms (`far/src/calm.rs`).

The phone looks for the PC in the Wi-Fi first, and goes back there as soon as it answers. Transfers that are running are finished on the way where they began.
Away from home, the phone ends the connection 90 s after the app was last visible, if nothing is running and nobody has chosen to stay connected.

## Sharing with a browser

A connection that begins with `GET `, `HEAD` or `POST` is one of a browser. It is only answered while somebody shares something
on the PC, only for devices of the networks this PC is in, and only below `/SECRET/`, where SECRET are 128 random bits
that are new each time. Everything else is a 404. There is no encryption here, because a browser would warn of the
certificate of a PC at home.

| Request | Answer |
|---|---|
| `GET /SECRET/` | the page |
| `GET /SECRET/state` | version (changes with everything that is shared) |
| `GET /SECRET/file/ID/NAME` | a file, also in parts (`Range`), or a folder as a ZIP |
| `GET /SECRET/all` | everything as one ZIP |
| `GET /SECRET/small/ID` | a small picture |
| `POST /SECRET/up?name=NAME` | takes the body as a file, if this is allowed: 200, or 403, 411, 500 and 507 with the reason |

## Sharing with Quick Share

This is not part of the protocol of Symbolon. Nobody has published how Quick Share works, so this is a list of what the PC
program relies on. It comes from the notes of [NearDrop](https://github.com/grishka/NearDrop/blob/master/PROTOCOL.md) and was
compared with [rquickshare](https://github.com/Martichou/rquickshare). No code was taken from either of them. The code is in
`desktop/src/quickline.cpp` (the line), `quickshare.cpp` (what goes over it), `mdns.cpp` and `platform/linux/beacon.cpp` (finding
each other). `desktop/tests/quickshare.py` is a phone for the tests that shares nothing with the program.

1. **Finding each other:** whoever can receive something offers the service `_FC9F5ED42C8A._tcp` by multicast DNS, on port 47821
   of this PC. The name and the kind of the device are in the text `n=`. Phones do so while Quick Share is open on them, or
   after somebody close by has said over Bluetooth that there is something to share (service data `fe2c`).
2. **Keys:** the one who sends connects and says who it is. Then both agree on keys with UKEY2 (P-256, with a promise of the
   second message in the first one). A PIN of four digits comes from the same secret.
3. **Messages:** AES-256-CBC and HMAC-SHA256, with a number that counts up in each direction. A wrong one ends the connection.
4. **Who are you:** devices of the same Google account know each other by certificates. This PC has none and always says so.
5. **What there is:** names, sizes and kinds of everything. The other side accepts or declines, then the files come in pieces of
   512 KB.
6. **The code:** the link behind the QR code holds a public key. A phone that has scanned it shows itself with a value made from
   that key. The PC proves with a signature that the code was its own, and the phone takes everything without a question.

What is missing on purpose: other ways than the network the PC is in (Bluetooth, Wi-Fi Direct, a hotspot of its own), and
everything that needs a Google account.

## Updates

Phone and PC look for new versions separately, over HTTPS and never through each other. Once a day each reads

    https://github.com/DevEmperor/Symbolon/releases/latest/download/release.json

`tools/release.py` makes this file. It has two entries:

* `signed`: a text that is JSON itself, see below
* `signature`: base64 of the signature over `Symbolon release`, a line break and that text (RSA, PKCS#1 v1.5, SHA-256)

```json
{"format": 1, "version": "0.14.0", "date": "2026-12-24", "notes": ["What is new"],
 "files": {"linux-x86_64": {"name": "Symbolon-0.14.0-x86_64.AppImage", "size": 1, "sha256": "…"},
           "android": {"name": "Symbolon-0.14.0.apk", "size": 1, "sha256": "…", "code": 1400}}}
```

* The key is the one the app itself is signed with. The PC program has its public half inside (`desktop/data/release-key.pem`), the
  app takes it from its own signature.
* Nothing in the text is looked at before the signature is right. An older or the same version is ignored, so an old file that somebody plays
  back changes nothing.
* The file is loaded from `releases/download/v<version>/<name>` after the user has agreed. Size and SHA-256 have to match, otherwise it is
  deleted.
* The PC program puts the new AppImage in the place of the old one in a single step, and starts anew when nothing is running that this would
  interrupt. The app hands the APK to Android, which checks the signature of the app once more.
