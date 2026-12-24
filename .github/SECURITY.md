# Security

Symbolon carries messages, one-time codes, files and even a terminal between your devices. A weakness in it matters, so please report it.

## Reporting

Please do not open a public issue. Use one of these instead:

- [Report a vulnerability](https://github.com/DevEmperor/Symbolon/security/advisories/new) here at GitHub. Only you and I can read it.
- Write to contact@devemperor.net.

It helps to know

- what somebody could do with it, and what they need for that, for example being in the same Wi-Fi
- how to repeat it
- the version of Symbolon, the Android version and the distribution

You get an answer within a week. Once a new version solves the problem, the changelog says what it was, and names you if you like. Please wait
until then before you write about it elsewhere.

## Versions

Only the newest version gets corrections. Both programs look for it once a day, unless you switch that off, and ask before they install it.

## What to expect of Symbolon

- Whoever is in the same network, listens or changes packets must not learn anything beyond the name of the PC, and must not be able to do
  anything on the phone or the PC.
- A paired phone may do what its owner has allowed on the PC. If the terminal is allowed, that is everything the user of the PC may do.
- A new version is only installed if it is signed with the release key.
- The page for browsers is not encrypted, by design. It is off until somebody opens it, needs its address with a random part, and ends after
  ten minutes.
- Somebody who already controls the phone or the account on the PC is outside of what Symbolon can protect against.

[docs/PROTOCOL.md](../docs/PROTOCOL.md) describes how the devices recognise each other and what is encrypted how. No independent expert has
checked it yet. If you are one, you are very welcome.
