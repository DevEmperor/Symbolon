#!/bin/sh
# Runs a command with a Rust of its own, so that a release does not depend on what the system has:
#
#     far/rust.sh far/build.sh app
#
# It is fetched the first time, into ~/.cache/symbolon-build/rust (about 1.3 GB, SYMBOLON_BUILD names another folder instead of
# ~/.cache/symbolon-build). What is built with it stays there as well.
set -eu
RUST=1.100.1
RUSTUP=1.29.4
RUSTUP_SHA=dd881cd289f588cae10e098b675fe77e2dc66cba7246a2ef2381f33a0f363c13

place=${SYMBOLON_BUILD:-$HOME/.cache/symbolon-build}/rust
export RUSTUP_HOME="$place/rustup" CARGO_HOME="$place/cargo" CARGO_TARGET_DIR="${CARGO_TARGET_DIR:-$place/target}" RUSTUP_TOOLCHAIN="$RUST"
if [ ! -d "$place/rustup/toolchains/$RUST-x86_64-unknown-linux-gnu/lib/rustlib/aarch64-linux-android" ]; then
    mkdir -p "$place/setup"
    curl -fL --retry 3 -o "$place/setup/rustup-init" "https://static.rust-lang.org/rustup/archive/$RUSTUP/x86_64-unknown-linux-gnu/rustup-init"
    echo "$RUSTUP_SHA  $place/setup/rustup-init" | sha256sum -c --quiet
    chmod +x "$place/setup/rustup-init"
    # without the toolchain above, because that one does not exist yet
    env -u RUSTUP_TOOLCHAIN "$place/setup/rustup-init" -y -q --no-modify-path --profile minimal --default-toolchain "$RUST" --target aarch64-linux-android
fi
PATH="$place/cargo/bin:$PATH" exec "$@"
