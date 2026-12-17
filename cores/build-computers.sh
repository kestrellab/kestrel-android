#!/usr/bin/env bash
# Builds the home computers' libretro cores, and the other machines the iPhone added after them, for 64-bit ARM Android
# from their source, at the revisions the iPhone pins (Tools/build_core_extra.sh on cores/computers,
# Tools/build_core_computers2.sh), with its patches. Kept apart from build-more.sh so adding a core here never rebuilds
# those. Usage: cores/build-computers.sh <core>, or "list" for every core as a JSON array. Needs ANDROID_NDK_HOME.
# Output: build/cores/<core>/lib<core>_libretro.so, with its licence and source link.
#
# None of them carries a system ROM it may not share: the players' own come from the system folder (the patches below
# take the built-in ones out), as on the iPhone and the PC.
set -euo pipefail
cd "$(dirname "$0")/.."
root=$PWD
jobs=${JOBS:-$(nproc)}
if [[ "${1:-}" == list ]]; then
  { sed -n 's/^  \([a-z0-9_]*\)) *url=.*/\1/p' "$0"; sed -n 's/^  \(vice_[a-z0-9_|]*\))$/\1/p' "$0" | tr '|' '\n'; } \
    | sed 's/.*/"&"/' | paste -sd, - | sed 's/.*/[&]/'
  exit
fi
# build: ndk (the core's own jni/Android.mk, as libretro's Android builds use), make (its libretro makefile) or cmake.
build=ndk dir=. makefile= license= target=
args=()
# Patches are cores/patches/<patchset>-*.patch; the VICE machines share one set.
patchset=${1:-}
case "${1:-}" in
  # PC-FX discs, read where they are (cores/files.c). Also listed in build-more.sh, which no workflow builds it from.
  mednafen_pcfx) url=https://github.com/libretro/beetle-pcfx-libretro; rev=c1650bad5fbdcc3c3ccd45e29e3983e1ccf16cff; build=make
              disc=1 ;;
  # Commodore 64, VIC-20, PET, Plus/4 and C128: VICE, one source, one core per machine, with no Commodore ROMs inside
  # (patches vice-0002 and vice-0003): the player's own come from system/vice/<machine> and system/vice/DRIVES.
  vice_x64sc|vice_xpet|vice_xvic|vice_xplus4|vice_x128)
              url=https://github.com/libretro/vice-libretro;        rev=9dba3735d988a857a596cabcc0281ad20bcc90e4; patchset=vice
              args=("EMUTYPE=${1#vice_}") ;;
  # Amiga: PUAE, with AROS built in when the player has no Kickstart of their own.
  puae)       url=https://github.com/libretro/libretro-uae;         rev=f239f06419b39829881cd3b4d4511ea4a54df4a3 ;;
  # DOS: DOSBox Pure 1.0-preview8, with its ARM recompiler (allowed here, as on the PC).
  dosbox_pure) url=https://github.com/libretro/dosbox-pure;         rev=e39497e7c2a32c67c26e6598dd14f6d58c384bfd ;;
  # Apple II: AppleWin with only its own firmware inside (applewin-0001); Apple's ROMs come from system/applewin.
  # applewin-0002 lets it start where its build folder doesn't exist (every phone).
  applewin)   url=https://github.com/audetto/AppleWin;              rev=6e6df2cb7503af105422a01cfa08a0ebc48486a3; build=cmake
              args=(-DBUILD_LIBRETRO=ON -DBUILD_APPLEN=OFF -DBUILD_QAPPLE=OFF -DBUILD_SA2=OFF -DENABLE_NETWORKING=OFF) ;;
  # Atari 8-bit: the player's OS and BASIC when there are, otherwise Altirra's free ones, built in.
  atari800)   url=https://github.com/libretro/libretro-atari800;    rev=87ed799f7c7f4366f4253169a1cddc7efb9ab80d; license=atari800/COPYING ;;
  # ZX81 and ZX Spectrum: Amstrad allows their ROMs to be shared, not sold; they are built in.
  81)         url=https://github.com/libretro/81-libretro;          rev=fa7094910d040baa5fd8b11dbf6a1a618330ecd9; dir=build ;;
  fuse)       url=https://github.com/libretro/fuse-libretro;        rev=17dc5532aa29448a764a922a1b99f57d5e308dde; dir=build ;;
  # Sharp X1: the player's own IPL ROM (system/xmil).
  x1)         url=https://github.com/libretro/xmil-libretro;        rev=3106aa54ffb244cca4019a6e95dacaa698781bc3; dir=libretro ;;
  # PC-98: without fmgen (its licence forbids commercial use) and without MAME's GPL FM code (np2kai-0001).
  np2kai)     url=https://github.com/libretro/NP2kai;               rev=1ea561cd7fd62b33f4e7b3f1c2e30fc3e6089f28
              args=(SUPPORT_ASYNC_CPU=0 SUPPORT_NET=0) ;;
  # Amstrad CPC: its ROMs are built in, with the same permission as the Spectrum's. cap32-0002 lets a second game start.
  cap32)      url=https://github.com/libretro/libretro-cap32;       rev=06ad0da5d003ab8f2359300ebce4cf31d4c55b6e; license=cap32/COPYING.txt ;;
  # Macintosh II: the player's own MacII.ROM (system).
  minivmac)   url=https://github.com/libretro/libretro-minivmac;    rev=babdf7b53d361a7225858b68a8a64efe8b06f5e5; license=minivmac/COPYING.txt ;;
  # Atari ST: without the IPF library (not free software). The player's own TOS.
  hatari)     url=https://github.com/libretro/hatari;               rev=97182f74909036b99ac898f9fc6b6f420a6a7941; build=cmake; license=gpl.txt
              target=hatari_libretro
              args=(-DENABLE_LIBRETRO=ON -DENABLE_HATARI=OFF -DENABLE_TOOLS=OFF -DCMAKE_DISABLE_FIND_PACKAGE_CapsImage=ON
                    -DCMAKE_DISABLE_FIND_PACKAGE_SDL2=ON -DCMAKE_DISABLE_FIND_PACKAGE_PNG=ON -DCMAKE_DISABLE_FIND_PACKAGE_Readline=ON
                    -DCMAKE_DISABLE_FIND_PACKAGE_PortMidi=ON -DCMAKE_DISABLE_FIND_PACKAGE_Capstone=ON
                    -DCMAKE_DISABLE_FIND_PACKAGE_Udev=ON -DCMAKE_DISABLE_FIND_PACKAGE_X11=ON
                    -DCMAKE_DISABLE_FIND_PACKAGE_LibArchive=ON) ;;
  *) echo "Usage: $0 <core>|list" >&2; exit 2 ;;
esac
core=$1
src="$root/build/src-$core"
out="$root/build/cores/$core"
work="$root/build/work-$core"
mkdir -p "$out" "$work"

tools="$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/linux-x86_64/bin"
api=29
# Android keeps threads and timers in libc, so makefiles asking for these libraries get empty ones.
stubs="$root/build/stubs"
mkdir -p "$stubs"
for lib in pthread rt; do "$tools/llvm-ar" rcs "$stubs/lib$lib.a"; done
link="-static-libstdc++ -L$stubs -Wl,-z,max-page-size=16384"
# The disc machines read the player's folder without a copy (cores/files.c).
files=
if [[ -n ${disc:-} ]]; then
  "$tools/aarch64-linux-android$api-clang" -O2 -fPIC -c "$root/cores/files.c" -o "$root/build/files.o"
  files="$root/build/files.o"
  for call in fopen fopen64 open open64 __open_2 stat stat64 lstat access; do files="$files -Wl,--wrap=$call"; done
fi

if [[ ! -d "$src/.git" ]]; then
  git init -q "$src"
  git -C "$src" remote add origin "$url.git"
fi
git -C "$src" fetch -q --depth=1 origin "$rev"
git -C "$src" -c advice.detachedHead=false checkout -q --force --detach "$rev"
git -C "$src" submodule update -q --init --recursive --depth 1 2>/dev/null || git -C "$src" submodule update -q --init --recursive
for patch in "$root"/cores/patches/"$patchset"-*.patch; do
  [[ -f "$patch" ]] || continue
  if ! git -C "$src" apply --reverse --check "$patch" 2>/dev/null; then
    echo "Applying $(basename "$patch")"
    git -C "$src" apply "$patch"
  fi
done

built=
case "$build" in
  ndk)
    "$ANDROID_NDK_HOME/ndk-build" -C "$src/$dir/jni" -j"$jobs" APP_ABI=arm64-v8a APP_PLATFORM=android-$api \
      APP_STL=c++_static APP_LDFLAGS="-Wl,-z,max-page-size=16384 $files" NDK_DEBUG=0 NDK_OUT="$work/obj" \
      NDK_LIBS_OUT="$work/libs" ${args[@]+"${args[@]}"}
    built=$(find "$work/libs" -name '*.so' ! -name 'libc++*' | head -1) ;;
  make)
    [[ -n $makefile ]] && args=(-f "$makefile" ${args[@]+"${args[@]}"})
    # The link settings ride with the compilers: LDFLAGS on make's command line would replace the makefile's own.
    make -C "$src/$dir" -j"$jobs" platform=unix ARCH=arm64 \
      CC="$tools/aarch64-linux-android$api-clang -Qunused-arguments $link $files" \
      CXX="$tools/aarch64-linux-android$api-clang++ -Qunused-arguments $link $files" \
      AR="$tools/llvm-ar" ${args[@]+"${args[@]}"}
    built=$(find "$src/$dir" -maxdepth 2 -name '*libretro*.so' | head -1) ;;
  cmake)
    cmake -S "$src/$dir" -B "$work" -G Ninja -DCMAKE_BUILD_TYPE=Release -DCMAKE_POLICY_VERSION_MINIMUM=3.5 \
      -DCMAKE_TOOLCHAIN_FILE="$ANDROID_NDK_HOME/build/cmake/android.toolchain.cmake" \
      -DANDROID_ABI=arm64-v8a -DANDROID_PLATFORM=android-$api -DANDROID_STL=c++_static \
      -DCMAKE_SHARED_LINKER_FLAGS="$link $files" -DCMAKE_MODULE_LINKER_FLAGS="$link $files" ${args[@]+"${args[@]}"}
    cmake --build "$work" --target "${target:-${core}_libretro}" -j "$jobs" -- -k 0 # every error at once
    built=$(find "$work" -name '*libretro*.so' | head -1) ;;
esac
[[ -n "$built" ]] || { echo "error: no library was built for $core" >&2; exit 1; }
library="$out/lib${core}_libretro.so"
"$tools/llvm-strip" --strip-unneeded -o "$library" "$built"
for candidate in $license LICENSE LICENSE.md LICENSE.txt COPYING COPYING.txt License.txt license.txt; do
  if [[ -f "$src/$candidate" ]]; then cp "$src/$candidate" "$out/${core}_libretro.LICENSE.txt"; break; fi
done
[[ -f "$out/${core}_libretro.LICENSE.txt" ]] || { echo "error: no licence found for $core" >&2; exit 1; }
echo "$url/tree/$rev" > "$out/${core}_libretro.SOURCE.txt"

# The library must be arm64, export the libretro calls, and need nothing but Android's own libraries.
# Read whole first: a reader stopping early (grep -q) makes LLVM's tools fail on the closed pipe (exit 74).
"$tools/llvm-readelf" -h "$library" > "$work/header.txt"; grep -q AArch64 "$work/header.txt"
"$tools/llvm-nm" -D --defined-only "$library" > "$work/symbols.txt"; grep -q ' retro_run$' "$work/symbols.txt"
needed=$("$tools/llvm-readelf" -d "$library" | sed -n 's/.*(NEEDED).*\[\(.*\)\]/\1/p')
echo "Needs: $needed"
for lib in $needed; do
  case $lib in libc.so|libm.so|libdl.so|liblog.so|libandroid.so|libz.so|libEGL.so|libGLESv3.so|libGLESv2.so) ;;
    *) echo "error: needs $lib" >&2; exit 1 ;; esac
done
ls -la "$out"
