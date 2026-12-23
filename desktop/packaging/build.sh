#!/bin/sh
# Builds the Arch package of the PC program into desktop/packaging/out. Install it with: sudo pacman -U <file>
set -e
cd "$(dirname "$(readlink -f "$0")")"
mkdir -p out
PKGDEST="$PWD/out" BUILDDIR="${TMPDIR:-/tmp}/symbolon-package" MAKEFLAGS="-j$(nproc)" makepkg -f --noconfirm
ls -t out/*.pkg.tar.* | head -1
