#!/bin/sh
# Builds the way between a phone and a PC that are not in the same network. Needs Rust.
#
#     far/build.sh pc          the program for the PC: target/release/symbolon-far
#     far/build.sh app         the library for the app, in target/android, where the app looks for it. Needs the Rust target
#                              aarch64-linux-android as well, and an NDK in the Android SDK
#     far/build.sh emulator    the same for an emulator on a PC. ./gradlew -Psymbolon.far=emulator takes it
#
# What comes after that is for cargo. CARGO_TARGET_DIR names another place for everything but the library.
# far/rust.sh far/build.sh ... does it with exactly the Rust that a release is made with.
set -eu
cd "$(dirname "$(readlink -f "$0")")"
what=${1:-pc}
[ $# -eq 0 ] || shift

# where it was built is nobody's business
CARGO_ENCODED_RUSTFLAGS=$(printf '%s\037%s\037%s' "--remap-path-prefix=$PWD=/far" "--remap-path-prefix=${CARGO_TARGET_DIR:-$PWD/target}=/target" \
    "--remap-path-prefix=${CARGO_HOME:-$HOME/.cargo}=/cargo")
export CARGO_ENCODED_RUSTFLAGS

case $what in
    pc) exec cargo build --release --locked --bin symbolon-far "$@" ;;
    # what phones have
    app) target=aarch64-linux-android; upper=AARCH64_LINUX_ANDROID; lower=aarch64_linux_android; folder=android/arm64-v8a ;;
    emulator) target=x86_64-linux-android; upper=X86_64_LINUX_ANDROID; lower=x86_64_linux_android; folder=emulator/x86_64 ;;
    *) echo "Unknown: $what" >&2; exit 1 ;;
esac

sdk=${ANDROID_HOME:-$(sed -n 's/^sdk\.dir=//p' ../android/local.properties 2>/dev/null || true)}
ndk=${ANDROID_NDK_HOME:-$(find "$sdk/ndk" -mindepth 1 -maxdepth 1 2>/dev/null | sort -V | tail -n 1)}
if [ ! -d "$ndk/toolchains/llvm/prebuilt" ]; then
    echo "No NDK found. Set ANDROID_NDK_HOME, or install one with: sdkmanager 'ndk;29.0.14206865'" >&2
    exit 1
fi
tools=$(find "$ndk/toolchains/llvm/prebuilt" -mindepth 1 -maxdepth 1 | head -n 1)/bin

# 29 is the oldest Android the app runs on
env "CARGO_TARGET_${upper}_LINKER=$tools/${target}29-clang" "CC_$lower=$tools/${target}29-clang" "AR_$lower=$tools/llvm-ar" \
    cargo build --release --locked --lib --target "$target" "$@"
mkdir -p "target/$folder"
cp -f "${CARGO_TARGET_DIR:-target}/$target/release/libsymbolon_far.so" "target/$folder/"
