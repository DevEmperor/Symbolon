#!/bin/sh
# Builds the PC program into linux/build. "./build.sh test" also builds and runs the tests.
set -e
cd "$(dirname "$(readlink -f "$0")")"
mkdir -p build
cd build
qmake6 ../symbolon.pro >/dev/null
make -s -j"$(nproc)"
if [ "$1" = test ]; then
    mkdir -p tests
    cd tests
    qmake6 ../../tests/tests.pro >/dev/null
    make -s -j"$(nproc)"
    ./tests
fi
