#!/usr/bin/env bash
# Builds the second and third cores for consoles that already have one (CoreChoice.kt: Settings > Emulator cores and each
# game's Game settings > Core) for 64-bit ARM Android from their source, at the revisions the iPhone and Windows apps pin
# (the iPhone's Tools/build_core_alternates.sh, build_core_consoles3.sh, build_core_saturn.sh and build_core_play.sh;
# the PC's cores/build-core-alternates.sh), with our patches. Android allows a JIT, so each keeps its recompiler where it
# has one for ARM: gpSP's, SwanStation's, Beetle PSX's Lightrec and Play!'s. JollyCV, the ColecoVision's second core, is
# build-more.sh's: the same library serves both.
# Kept apart from build-core.sh and build-more.sh so adding a core here never rebuilds those: their cache keys hash them.
# Gambatte is left out: its licence is the GPL version 2 only, which can't be combined with this app's GPL-3.0.
# Usage: cores/build-alternates.sh <core>, or "list" for every core as a JSON array. Needs ANDROID_NDK_HOME.
# Output: build/cores/<core>/lib<core>_libretro.so, with its licence and source link.
set -euo pipefail
cd "$(dirname "$0")/.."
root=$PWD
jobs=${JOBS:-$(nproc)}
if [[ "${1:-}" == list ]]; then
  sed -n 's/^  \([a-z0-9_]*\)) *url=.*/"\1"/p' "$0" | paste -sd, - | sed 's/.*/[&]/'
  exit
fi
# build: ndk (the core's own jni/Android.mk) or cmake. parts: folders of the source whose licences go in after the core's.
build=ndk dir=. license= target= parts=()
args=()
case "${1:-}" in
  # NES and the Famicom Disk System (GPL-2.0-or-later). Disk games need the player's own disksys.rom.
  fceumm)      url=https://github.com/libretro/libretro-fceumm;     rev=fb919fb6fa881aaa6279b765d480220579e5c606; license=Copying ;;
  nestopia)    url=https://github.com/libretro/nestopia;            rev=42058b8d0dd3f1cad84dce3ada9cc42724b57e69; dir=libretro ;;
  # bsnes 115 with the fast PPU and HD Mode 7 (GPL-3.0); its Game Boy part is SameBoy's (MIT).
  bsnes)       url=https://github.com/libretro/bsnes-libretro;      rev=f9344df74b3a6de49996cd4841038443ef595502; dir=bsnes/target-libretro
               license=LICENSE.txt ;;
  # Game Boy, Game Boy Color and Super Game Boy (MIT). Its own free boot ROMs, from its source, are built in.
  sameboy)     url=https://github.com/libretro/SameBoy;             rev=aa158a889a48b538a0302873704a34577c8eb67d; dir=libretro ;;
  # Game Boy Advance (GPL-2.0-or-later), with its ARM64 recompiler. Its own free BIOS is built in; the player's
  # gba_bios.bin is used when it is in System files.
  gpsp)        url=https://github.com/libretro/gpsp;                rev=5819380c2ffb0900219d700a382ee68c464ebb99 ;;
  # Nintendo DS (GPL-2.0-or-later). Its JIT is for 32-bit ARM and x86 only: the interpreter here, as on the iPhone.
  desmume)     url=https://github.com/libretro/desmume;             rev=95b4d798731caa809125b6c3c11d17cc332ff6ef
               dir=desmume/src/frontend/libretro; license=desmume/COPYING ;;
  # PlayStation (GPL-3.0), with its ARM64 recompiler. Its free OpenBIOS (MIT, from PCSX-Redux) is part of its source,
  # for players without their own PS1 BIOS.
  swanstation) url=https://github.com/libretro/swanstation;         rev=631f0fb31b809e0f889d7c551fe695788e39c1d3; build=cmake
               parts=(dep) ;;
  # Beetle PSX HW (GPL-2.0-or-later), drawn with OpenGL ES 3 (no Vulkan: cores/patches/mednafen_psx_hw-0001), with
  # Lightrec, its recompiler (LGPL-2.1-or-later), on a thread of its own. Needs the player's BIOS.
  mednafen_psx_hw) url=https://github.com/libretro/beetle-psx-libretro; rev=f7878da1395dafc42c1d096d71956c67e152bbeb
               args=(HAVE_HW=1 HAVE_VULKAN=0 HAVE_LIGHTREC=1); parts=(deps) ;;
  # PC Engine and SuperGrafx (GPL-3.0).
  geargrafx)   url=https://github.com/drhelius/Geargrafx;            rev=d86e6254dd4a30d32a4c3fe3959a3b48f71e07e7; dir=platforms/libretro
               parts=(platforms/shared/dependencies) ;;
  # Beetle Lynx (GPL-2.0-or-later; its Handy parts zlib). Needs the player's own lynxboot.img.
  mednafen_lynx) url=https://github.com/libretro/beetle-lynx-libretro; rev=fcdefcfb3c11d6d2e71be076a5d3df2e88ab73ed ;;
  # Sega Saturn (GPL-2.0-or-later), with a built-in stand-in BIOS for players without one. Its SH-2 recompiler is for
  # 32-bit ARM and x86 only, so it interprets, as everywhere else.
  yabause)     url=https://github.com/libretro/yabause;             rev=8926b0c6c347f8c5c755911ddb0ac695420ffbf8; dir=yabause/src/libretro
               license=yabause/COPYING; parts=(yabause/src/libchdr) ;;
  # PlayStation 2 (BSD-2-Clause), with its own high-level BIOS: no BIOS from the player. Its ARM64 code generator (the
  # iPhone swaps in an interpreter) and its OpenGL ES renderer.
  play)        url=https://github.com/jpd002/Play-;                 rev=1f27232772e484bfb79364b751b84f41f4c87481; build=cmake
               license=License.txt; target=play_libretro; parts=(deps)
               args=(-DBUILD_PLAY=OFF -DBUILD_TESTS=OFF -DBUILD_LIBRETRO_CORE=ON -DENABLE_AMAZON_S3=OFF -DUSE_AOT_CACHE=OFF) ;;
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
# The disc consoles' cores open the player's discs through cores/files.c, as the first cores do.
files=
case "$core" in swanstation|mednafen_psx_hw|yabause|play)
  "$tools/aarch64-linux-android$api-clang" -O2 -fPIC -c "$root/cores/files.c" -o "$root/build/files.o"
  files="$root/build/files.o"
  for call in fopen fopen64 open open64 __open_2 stat stat64 lstat access; do files="$files -Wl,--wrap=$call"; done ;;
esac

if [[ ! -d "$src/.git" ]]; then
  git init -q "$src"
  git -C "$src" remote add origin "$url.git"
fi
git -C "$src" fetch -q --depth=1 origin "$rev"
git -C "$src" -c advice.detachedHead=false checkout -q --detach "$rev"
git -C "$src" submodule update -q --init --recursive --depth 1 2>/dev/null || git -C "$src" submodule update -q --init --recursive
for patch in "$root"/cores/patches/"$core"-*.patch; do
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
for candidate in $license LICENSE LICENSE.md LICENSE.txt COPYING Copying License.txt; do
  if [[ -f "$src/$candidate" ]]; then cp "$src/$candidate" "$out/${core}_libretro.LICENSE.txt"; break; fi
done
[[ -f "$out/${core}_libretro.LICENSE.txt" ]] || { echo "error: no licence found for $core" >&2; exit 1; }
# The licences of the parts built into it follow the core's own, each under its path.
for part in ${parts[@]+"${parts[@]}"}; do
  find "$src/$part" -maxdepth 4 -type f \( -iname 'LICENSE*' -o -iname 'LICENCE*' -o -iname 'COPYING*' \) \
    ! -path '*/.git/*' ! -iname '*.html' ! -iname '*.py' ! -iname '*.h' ! -iname '*.c' ! -iname '*.cpp' | sort | while read -r text; do
    printf '\n\n==== %s ====\n\n' "${text#$src/}"
    cat "$text"
  done >> "$out/${core}_libretro.LICENSE.txt"
done
echo "$url/tree/$rev" > "$out/${core}_libretro.SOURCE.txt"

# The library must be arm64, export the libretro calls, and need nothing but Android's own libraries.
"$tools/llvm-readelf" -h "$library" | grep AArch64 > /dev/null
"$tools/llvm-nm" -D --defined-only "$library" | grep ' retro_run$' > /dev/null
needed=$("$tools/llvm-readelf" -d "$library" | sed -n 's/.*(NEEDED).*\[\(.*\)\]/\1/p')
echo "Needs: $needed"
for lib in $needed; do
  case $lib in libc.so|libm.so|libdl.so|liblog.so|libandroid.so|libz.so|libEGL.so|libGLESv3.so|libGLESv2.so|libOpenSLES.so) ;;
    *) echo "error: needs $lib" >&2; exit 1 ;; esac
done
ls -la "$out"
