#!/bin/sh
# Builds the PC program into desktop/build, with the way over the internet if there is Rust, and the plugins for Dolphin into
# desktop/build/kde if KDE's headers are there.
# "./build.sh test" also builds and runs the tests.
set -e
cd "$(dirname "$(readlink -f "$0")")"
mkdir -p build
cd build
qmake6 ../symbolon.pro >/dev/null
make -s -j"$(nproc)"
cc -O2 -Wall -Wextra -o symbolon-camera ../camera/symbolon-camera.c
# the way over the internet is written in Rust. Without that, everything else works all the same, and the program does not offer it
if command -v cargo >/dev/null; then
    ../../far/build.sh pc --quiet
    cp -f "${CARGO_TARGET_DIR:-../../far/target}/release/symbolon-far" .
else
    echo "Without the connection over the internet: there is no Rust on this system" >&2
fi
if [ -e /usr/include/KF6/KIOWidgets/KAbstractFileItemActionPlugin ]; then
    mkdir -p kde
    (cd kde && qmake6 ../../kde/kde.pro >/dev/null 2>&1 && make -s -j"$(nproc)" 2>&1 | grep -v "CacheControl\|Wdeprecated" || true)
fi
if [ "$1" = test ]; then
    mkdir -p tests
    cd tests
    qmake6 ../../tests/tests.pro >/dev/null
    make -s -j"$(nproc)"
    ./tests
fi
