# Contributing

Thank you for wanting to help. There are several ways, and most of them need no code.

## Report what goes wrong

Symbolon meets many different phones, desktops and graphics cards, and I only have a few. A [report](https://github.com/DevEmperor/Symbolon/issues/new/choose)
is worth a lot, even if it only says "this works on that phone". The PC program shows its version under *Settings*, *This program*, and what is
missing for the connection under *Settings*, *Connection*.

Anything that concerns security goes [another way](SECURITY.md).

## Suggest something

Open an issue and describe what you want to do, not only the button you are missing. Often there is a simpler way to get there.

## Change the code

Please open an issue before you begin with something larger, so that your work is not in vain.

1. Build both parts as the [README](../README.md#build-it-yourself) describes.
2. Change what you want to change, and only that.
3. Run the tests: `desktop/build.sh test`, `desktop/tests/run.sh`, and `./gradlew testDebugUnitTest` in `android`. After a change in `far`, also
   `cargo test` there and `desktop/tests/far.py`.
4. Open a pull request that says what is different for the user, with a picture if one can see it.

A few things that keep the project in shape:

- **Phone and PC change together.** Whatever goes over the network is described in `docs/PROTOCOL.md`. Older versions of the other side must still
  work or be told clearly that they are too old.
- **The tests describe how it should work.** `desktop/tests/features.py` plays the phone. A new feature gets a part there, and a repaired
  bug a check that failed before.
- **Nothing new without a reason.** Symbolon starts with the PC and always runs, so it has to stay small. Please ask before you add a
  library.
- **What only Linux knows** belongs into `desktop/src/platform/linux`, so that the program can come to other systems.
- **The texts** are short and in plain English. A button says what happens, and hints have no period at the end.
- **The look** comes from `design`. Colours, icons and fonts are made there by scripts for both sides and are not changed in the programs.

To try things out without touching your own desktop, start the PC program like this. It writes down what it would do and leaves everything
alone:

```bash
desktop/build/symbolon --log /tmp/log --store /tmp/devices.json --port 47999 --accept-all
```

In the emulator, choose *Enter the address* and type `10.0.2.2:47999`.

## The license

What you contribute is published under the [GNU General Public License](../LICENSE), version 3 or later, like the rest. You keep your copyright.
