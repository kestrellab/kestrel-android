#!/usr/bin/env bash
# Builds the Arcade core, MAME's libretro port (GPL-2.0-or-later), for 64-bit ARM Android from its source, at the revision
# the iPhone and Windows apps pin (MAME 0.289 with libretro's fixes), with their two patches (cores/patches/mame-0001 and
# 0002) and their list of drivers below, so that ROM sets, saves and online rooms are the same on all three. mame-0003 gives
# an online match's machine the room's clock (docs/online-cores.md); outside a room it changes nothing. MAME's own Android
# build (Makefile.libretro, platform android-arm64) uses no recompiler (NOASM), as on the iPhone: the CPUs run in C.
# A script of its own: MAME takes over an hour to build, and changing another core's script must not rebuild it.
# Usage: cores/build-mame.sh. Needs ANDROID_NDK_HOME.
# Output: build/cores/mame/libmame_libretro.so, with its licence and source link.
set -euo pipefail
cd "$(dirname "$0")/.."
root=$PWD
jobs=${JOBS:-$(nproc)}
url=https://github.com/libretro/mame
core=mame
# In the others' form, so the app's build reads the revision for online play's build names (app/build.gradle.kts).
case $core in
  mame) rev=cbcc82810e126c0fdb6fbae4ecef66bf71ff3dde ;;
esac
src="$root/build/src-$core"
out="$root/build/cores/$core"
mkdir -p "$out"
tools="$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/linux-x86_64/bin"

# The driver files compiled in: the iPhone's Tools/arcade/sources.txt and the PC's cores/mame-sources.txt, the same list.
# Each brings all of its games (clones and bootlegs too) and the devices they need. arcade_games.json in the app's assets
# is MAME's game list for exactly these.
sources=$(grep -v '^\s*#' <<'EOF' | grep . | paste -sd, -
# Capcom
src/mame/capcom/cps1.cpp
src/mame/capcom/cps2.cpp
src/mame/capcom/cps3.cpp
src/mame/capcom/1942.cpp
src/mame/capcom/1943.cpp
src/mame/capcom/commando.cpp
src/mame/capcom/gng.cpp
# SNK Neo Geo (MVS)
src/mame/snk/neogeo.cpp
# Sega
src/mame/sega/segas16a.cpp
src/mame/sega/segas16b.cpp
src/mame/sega/segas18.cpp
src/mame/sega/segaorun.cpp
src/mame/sega/segahang.cpp
# Namco and Pac-Man
src/mame/pacman/pacman.cpp
src/mame/namco/galaga.cpp
src/mame/namco/mappy.cpp
src/mame/namco/pacland.cpp
src/mame/namco/polepos.cpp
src/mame/namco/namcos1.cpp
src/mame/galaxian/galaxian.cpp
# Nintendo
src/mame/nintendo/dkong.cpp
src/mame/nintendo/mario.cpp
src/mame/nintendo/popeye.cpp
# Konami
src/mame/konami/tmnt.cpp
src/mame/konami/simpsons.cpp
src/mame/konami/xmen.cpp
src/mame/konami/nemesis.cpp
src/mame/konami/vendetta.cpp
src/mame/konami/gradius3.cpp
src/mame/konami/contra.cpp
# Williams / Midway / Bally
src/mame/williams/williams.cpp
src/mame/williams/midyunit.cpp
src/mame/williams/midtunit.cpp
src/mame/williams/midwunit.cpp
src/mame/bally/mcr.cpp
src/mame/bally/mcr3.cpp
src/mame/midw8080/mw8080bw.cpp
# Others
src/mame/atari/asteroid.cpp
src/mame/atari/centiped.cpp
src/mame/taito/bublbobl.cpp
src/mame/irem/m72.cpp
src/mame/technos/ddragon.cpp
src/mame/gottlieb/gottlieb.cpp
src/mame/dataeast/btime.cpp
# American Laser Games (Amiga 500 + Sony LDP-1450 laserdisc, light gun): mame-0001 wires the player to the Amiga's
# serial port, which MAME 0.289 leaves unconnected
src/mame/amiga/alg.cpp
EOF
)

if [[ ! -d "$src/.git" ]]; then
  git init -q "$src"
  git -C "$src" remote add origin "$url.git"
fi
git -C "$src" fetch -q --depth=1 origin "$rev"
git -C "$src" -c advice.detachedHead=false checkout -q --detach "$rev"
for patch in "$root"/cores/patches/"$core"-*.patch; do
  [[ -f "$patch" ]] || continue
  if ! git -C "$src" apply --reverse --check "$patch" 2>/dev/null; then
    echo "Applying $(basename "$patch")"
    git -C "$src" apply "$patch"
  fi
done

echo "MAME drivers: $sources"
# Android 10 and newer (API 29), pages of up to 16 KB like every library in the app. MAME's makefile finds the NDK's
# compilers itself; ARCH and CC from the environment would confuse it.
unset ARCH CC CXX
log="$root/build/mame.log"
# ARCHOPTS goes on every compile line (scripts/genie.lua): nothing fused, as the PC's build and online rooms' other devices
# (clang joins a multiplication and an addition into one step unless told not to; docs/online-cores.md, "Fractions").
if ! make -C "$src" -f Makefile.libretro -j"$jobs" platform=android-arm64 SUBTARGET=arcade "SOURCES=$sources" \
    ARCHOPTS=-ffp-contract=off \
    PYTHON_EXECUTABLE=python3 ANDROID_NDK_HOME="$ANDROID_NDK_HOME" ANDROID_NDK_ROOT="$ANDROID_NDK_HOME" \
    "LDOPTS=-Wl,-z,max-page-size=16384" > "$log" 2>&1; then
  grep -n -B2 -A8 'error:' "$log" | head -200 >&2 || true
  tail -80 "$log" >&2
  exit 1
fi
tail -5 "$log"
grep -rq -- '-ffp-contract=off' "$src/build/projects" --include='*.make' \
  || { echo "error: MAME's compile lines don't have -ffp-contract=off" >&2; exit 1; }
echo "MAME's compile lines: $(grep -rl -- '-ffp-contract=off' "$src/build/projects" --include='*.make' | wc -l) project files with -ffp-contract=off"
built=$(find "$src" -maxdepth 1 -name '*_libretro_android.so' | head -1)
[[ -n "$built" ]] || { echo "error: no library was built for $core" >&2; ls "$src" >&2; exit 1; }
library="$out/lib${core}_libretro.so"
"$tools/llvm-strip" --strip-unneeded -o "$library" "$built"
cp "$src/COPYING" "$out/${core}_libretro.LICENSE.txt"
echo "$url/tree/$rev" > "$out/${core}_libretro.SOURCE.txt"

# The library must be arm64, aligned for 16 KB pages, export the libretro calls (and the patch's NVRAM flush), and need
# nothing but Android's own libraries (MAME's libretro port also links EGL and GLES, which every Android device has).
"$tools/llvm-readelf" -h "$library" | grep AArch64 > /dev/null
"$tools/llvm-readelf" -l "$library" | awk '$1=="LOAD" && $NF!="0x4000" {bad=1} END {exit bad}' \
  || { echo "error: not aligned for 16 KB pages" >&2; "$tools/llvm-readelf" -l "$library" >&2; exit 1; }
"$tools/llvm-nm" -D --defined-only "$library" | grep ' retro_run$' > /dev/null
"$tools/llvm-nm" -D --defined-only "$library" | grep ' retro_kestrel_nvram_flush$' > /dev/null
needed=$("$tools/llvm-readelf" -d "$library" | sed -n 's/.*(NEEDED).*\[\(.*\)\]/\1/p')
echo "Needs: $needed"
for lib in $needed; do
  case $lib in libc.so|libm.so|libdl.so|liblog.so|libandroid.so|libz.so|libEGL.so|libGLESv1_CM.so|libGLESv2.so) ;;
    *) echo "error: needs $lib" >&2; exit 1 ;; esac
done
echo "$(basename "$library"): $("$tools/llvm-objdump" -d --no-show-raw-insn "$library" | grep -cE '\b(fmadd|fmsub|fnmadd|fnmsub|fmla|fmls)\b' || true) fused multiply-adds"
ls -la "$out"
