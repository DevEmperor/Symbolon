# Symbolon protocol, version 1

One UDP socket on the PC (port 47820), one phone at a time. All numbers are big-endian.
Every packet starts with `'S' 'Y' version type`.

UDP instead of TCP: a lost packet must never hold back the ones after it. Movement is sent as a running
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
* Both people-facing sides confirm the code. The PC keeps the key once both have; the phone once it receives state 1.
* The phone repeats its packets; the PC only answers.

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
| 6 CLIPBOARD | last, then UTF-8 piece: text for the PC's clipboard |
| 7 CLIPBOARD_WANTED | – |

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
| 2 CLIPBOARD | last, then UTF-8 piece |

### Timing

* Movement goes out at most every 5 ms, clicks and keys at once. Unconfirmed events are repeated every 20 ms.
* The phone sends something at least every 100 ms while in use and every 250 ms otherwise, and the PC answers.
  This is not politeness: a PC on Wi-Fi with power saving takes up to 0.4 s to wake up, and 2 ms while awake.
* The PC plays the movement back a few milliseconds late, evenly spaced by `sampleTime`, so that the uneven
  arrival of Wi-Fi packets does not show as stutter.
* If the phone falls silent for 1.5 s, the PC lets go of every held button and key.
