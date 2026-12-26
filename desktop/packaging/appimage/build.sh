#!/usr/bin/env bash
# Builds the PC program as one file that runs on nearly every Linux: Symbolon-<version>-x86_64.AppImage
#
#     desktop/packaging/appimage/build.sh [folder for the result]
#
# The system that builds it does not matter: compiler, Qt and an old C library (2.28) come from conda-forge into a folder of their own,
# ~/.cache/symbolon-build (about 4.5 GB, SYMBOLON_BUILD names another one). Only curl, python3 and readelf have to be there.
# Delete that folder to start from scratch, or its folder "own" to build only FFmpeg and layer-shell-qt again.
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd)
desktop=$(cd "$here/../.." && pwd)
out=$(mkdir -p "${1:-$desktop/packaging/out}" && cd "${1:-$desktop/packaging/out}" && pwd)
cache=${SYMBOLON_BUILD:-$HOME/.cache/symbolon-build}
version=$(cat "$desktop/../VERSION")

FFMPEG=9.1
FFMPEG_SHA=1a4d394ae63d190a526cd052eb4415c156b5c5e2df37efab41a7de0b8fde2433
LAYERSHELL=6.8.4
LAYERSHELL_SHA=56a82dfa65ac139561bc27c68768746ba4ad521eb85112b3c41308bf301c9130
ECM=6.30.0
ECM_SHA=22c9f7ff930dae7329faebf2942d2424f4a298c43bb3f11e217be6b12f227f6e
RUNTIME_SHA=617aa77314d57c8b8e4fae9c3f0b35af7b30d5529cb69e98f64f92510ed98a46

mkdir -p "$cache/bin" "$cache/src"
cd "$cache"

fetch() { # address, file, sha256
    [ -f "$2" ] || { curl -fL --retry 3 -o "$2.part" "$1" && mv -f "$2.part" "$2"; }
    [ -z "$3" ] || echo "$3  $2" | sha256sum -c --quiet
}

# --- compiler and libraries ---------------------------------------------------------------------------------------
export MAMBA_ROOT_PREFIX=$cache/mamba
env=$cache/mamba/envs/build
if [ ! -x "$env/bin/cmake" ]; then
    fetch https://github.com/mamba-org/micromamba-releases/releases/latest/download/micromamba-linux-64 bin/micromamba ""
    chmod +x bin/micromamba
    bin/micromamba create -y -q -n build -c conda-forge --platform linux-64 \
        gxx_linux-64 sysroot_linux-64=2.28 cmake ninja make nasm pkg-config patchelf squashfs-tools \
        qt6-main qt6-wayland x264 libva libdrm wayland wayland-protocols libxkbcommon pulseaudio-client pipewire dbus openssl \
        libgl-devel libegl-devel libopengl-devel
fi
export PATH=$env/bin:/usr/bin:/bin CONDA_PREFIX=$env CONDA_BUILD_SYSROOT=$env/x86_64-conda-linux-gnu/sysroot
export PKG_CONFIG_LIBDIR=$env/lib/pkgconfig:$env/share/pkgconfig PKG_CONFIG_PATH=
export CC=$env/bin/x86_64-conda-linux-gnu-gcc CXX=$env/bin/x86_64-conda-linux-gnu-g++
unset CFLAGS CXXFLAGS LDFLAGS LD_LIBRARY_PATH QT_PLUGIN_PATH
jobs=$(nproc)

# --- FFmpeg with nothing but what Symbolon uses: H.264 in both directions, the pictures of webcams, and recordings -------
if [ ! -f own/lib/libavcodec.so ]; then
    fetch "https://ffmpeg.org/releases/ffmpeg-$FFMPEG.tar.xz" "src/ffmpeg-$FFMPEG.tar.xz" "$FFMPEG_SHA"
    rm -rf ffmpeg && mkdir ffmpeg
    tar xf "src/ffmpeg-$FFMPEG.tar.xz" -C src
    (cd ffmpeg && "../src/ffmpeg-$FFMPEG/configure" --prefix="$cache/own" --cc="$CC" --cxx="$CXX" --ld="$CC" \
        --extra-cflags="-I$env/include" --extra-ldflags="-L$env/lib -Wl,-rpath-link,$env/lib" --pkg-config=pkg-config \
        --enable-shared --disable-static --disable-programs --disable-doc --disable-debug --disable-autodetect --disable-network \
        --disable-avdevice --disable-avfilter --disable-swresample --disable-everything --enable-gpl --enable-version3 \
        --enable-libx264 --enable-vaapi --enable-libdrm --enable-hwaccel=h264_vaapi --enable-decoder=h264,mjpeg \
        --enable-encoder=libx264,h264_vaapi,aac --enable-parser=h264,aac --enable-muxer=mp4 --enable-protocol=file \
        --enable-bsf=aac_adtstoasc,h264_mp4toannexb,extract_extradata
        make -j"$jobs" && make install) >ffmpeg.log 2>&1 || { tail -n 30 ffmpeg.log; exit 1; }
fi

# --- the panel next to the tray, for Wayland ----------------------------------------------------------------------
if [ ! -d own/lib/qt6/qml/org/kde/layershell ]; then
    fetch "https://download.kde.org/stable/plasma/$LAYERSHELL/layer-shell-qt-$LAYERSHELL.tar.xz" "src/layer-shell-qt-$LAYERSHELL.tar.xz" "$LAYERSHELL_SHA"
    fetch "https://download.kde.org/stable/frameworks/${ECM%.*}/extra-cmake-modules-$ECM.tar.xz" "src/extra-cmake-modules-$ECM.tar.xz" "$ECM_SHA"
    rm -rf layershell ecm
    tar xf "src/layer-shell-qt-$LAYERSHELL.tar.xz" -C src
    tar xf "src/extra-cmake-modules-$ECM.tar.xz" -C src
    (cmake -G Ninja -S "src/extra-cmake-modules-$ECM" -B ecm -DCMAKE_INSTALL_PREFIX="$cache/own" -DBUILD_TESTING=OFF -DBUILD_HTML_DOCS=OFF \
        -DBUILD_MAN_DOCS=OFF && cmake --install ecm
        cmake -G Ninja -S "src/layer-shell-qt-$LAYERSHELL" -B layershell -DCMAKE_BUILD_TYPE=Release -DBUILD_TESTING=OFF -DCMAKE_PREFIX_PATH="$cache/own;$env" \
        -DCMAKE_EXE_LINKER_FLAGS="-Wl,--as-needed,-rpath-link,$env/lib" -DCMAKE_SHARED_LINKER_FLAGS="-Wl,--as-needed,-rpath-link,$env/lib" \
        -DCMAKE_MODULE_LINKER_FLAGS="-Wl,--as-needed,-rpath-link,$env/lib" -DCMAKE_INSTALL_PREFIX="$cache/own" -DKDE_INSTALL_LIBDIR=lib \
        -DKDE_INSTALL_QMLDIR=lib/qt6/qml -DKDE_INSTALL_QTPLUGINDIR=lib/qt6/plugins
        cmake --build layershell && cmake --install layershell) >layershell.log 2>&1 || { tail -n 30 layershell.log; exit 1; }
fi

# --- the program --------------------------------------------------------------------------------------------------
mkdir -p program
(cd program && PKG_CONFIG_LIBDIR=$cache/own/lib/pkgconfig:$PKG_CONFIG_LIBDIR qmake6 "$desktop/symbolon.pro" QMAKE_CC="$CC" QMAKE_CXX="$CXX" QMAKE_LINK="$CXX" \
    && make -j"$jobs") >program.log 2>&1 || { grep -n "error" program.log | head -20; tail -n 5 program.log; exit 1; }

# the way over the internet, with a Rust that comes into the same folder as everything else
SYMBOLON_BUILD=$cache CARGO_TARGET_X86_64_UNKNOWN_LINUX_GNU_LINKER=$CC "$desktop/../far/rust.sh" "$desktop/../far/build.sh" pc >far.log 2>&1 || { tail -n 30 far.log; exit 1; }

app=$cache/AppDir
python3 "$here/collect.py" "$env" "$cache" "$app"
"$CC" -O2 -Wall -Wextra -s -o "$app/AppRun" "$here/launcher.c" -ldl
mkdir -p "$app/usr/lib/symbolon" "$app/usr/share/licenses"
"$CC" -O2 -Wall -s -o "$app/usr/lib/symbolon/symbolon-camera" "$desktop/camera/symbolon-camera.c"
cp "$cache/rust/target/release/symbolon-far" "$app/usr/lib/symbolon/"
# the compiler writes its own folder into everything
for file in "$app/AppRun" "$app/usr/lib/symbolon/"*; do
    "$env/bin/patchelf" --set-rpath / "$file"
    "$env/bin/patchelf" --remove-rpath "$file"
    ! grep -q "$cache" "$file" || { echo "$file says where it was built" >&2; exit 1; }
done
cp "$desktop/data/net.devemperor.Symbolon.svg" "$app/net.devemperor.Symbolon.svg"
ln -s net.devemperor.Symbolon.svg "$app/.DirIcon"
# menus see this one only when another program puts the AppImage into them. Symbolon itself does it better
sed "s/^SingleMainWindow/X-AppImage-Version=$version\n&/" "$desktop/data/net.devemperor.Symbolon.desktop" >"$app/net.devemperor.Symbolon.desktop"
cp "$desktop/../LICENSE" "$app/usr/share/licenses/Symbolon.txt"
cp "$desktop/../THIRD_PARTY.md" "$app/usr/share/licenses/"
cp "$desktop/../android/app/src/main/assets/licenses/far.txt" "$app/usr/share/licenses/symbolon-far.txt"

# --- one file -----------------------------------------------------------------------------------------------------
fetch https://github.com/AppImage/type2-runtime/releases/download/continuous/runtime-x86_64 runtime-x86_64 "$RUNTIME_SHA"
rm -f app.squashfs
mksquashfs "$app" app.squashfs -root-owned -noappend -quiet -no-progress -comp zstd -Xcompression-level 19 -b 256K -mkfs-time 0 >/dev/null
result=$out/Symbolon-$version-x86_64.AppImage
cat runtime-x86_64 app.squashfs >"$result.part"
chmod 755 "$result.part"
mv -f "$result.part" "$result"
echo "$result  $(du -h "$result" | cut -f1)"
