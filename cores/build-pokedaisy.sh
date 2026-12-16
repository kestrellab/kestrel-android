#!/usr/bin/env bash
# PokeDaisy's companion core (pokedaisy_gbc_libretro), by Lidor Itzhari: mGBA 0.10.5 with a Pokémon companion (party,
# Pokédex, map, bag, battle hints, a widescreen overworld) drawn into the core's own picture. An optional second core
# for Game Boy, Game Boy Color and Game Boy Advance Pokémon games only (CoreChoice.kt); never a default, never online.
# Built for 64-bit ARM Android from its source at a fixed revision, with only the one submodule it builds (mGBA, at the
# revision PokeDaisy pins, the same as our own mGBA's) and our mGBA patch. Their app's other parts (sign-in, cloud,
# downloads) are not in this core and not fetched. GPL-3.0 with their NOTICE's attribution term (section 7(b)).
# Kept apart from build-alternates.sh so a change here rebuilds only this core.
# Usage: cores/build-pokedaisy.sh. Needs ANDROID_NDK_HOME.
# Output: build/cores/pokedaisy_gbc/libpokedaisy_gbc_libretro.so, with its licences and source link.
set -euo pipefail
cd "$(dirname "$0")/.."
root=$PWD
jobs=${JOBS:-$(nproc)}
core=pokedaisy_gbc
url=https://gitlab.com/pokedaisy/pokedaisy
rev=eba351d61272b13efe396ec53064140047343b02
mgba=26b7884bc25a5933960f3cdcd98bac1ae14d42e2 # 0.10.5, as cores/build-core.sh's mgba
src="$root/build/src-$core"
out="$root/build/cores/$core"
work="$root/build/work-$core"
mkdir -p "$out" "$work"

tools="$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/linux-x86_64/bin"
api=29
stubs="$root/build/stubs"
mkdir -p "$stubs"
for lib in pthread rt; do "$tools/llvm-ar" rcs "$stubs/lib$lib.a"; done
link="-static-libstdc++ -L$stubs -Wl,-z,max-page-size=16384"

if [[ ! -d "$src/.git" ]]; then
  git init -q "$src"
  git -C "$src" remote add origin "$url.git"
fi
git -C "$src" fetch -q --depth=1 --filter=blob:none origin "$rev"
# Only what the core is built from: no game files, kits, apps or the other emulators.
git -C "$src" sparse-checkout set --no-cone /LICENSE /NOTICE /README.md /.gitmodules /libretro/ /3ds/core/ /3ds/host/ /linux/ \
  /shared/src/commonMain/cpp/ /third_party/mgba '!*.gb' '!*.gbc' '!*.gba' '!*.nds' '!*.sav'
git -C "$src" -c advice.detachedHead=false checkout -q --detach "$rev"
pinned=$(git -C "$src" ls-tree "$rev" third_party/mgba | awk '{print $3}')
[[ "$pinned" == "$mgba" ]] || { echo "error: PokeDaisy pins mGBA $pinned, not $mgba" >&2; exit 1; }
m="$src/third_party/mgba"
if [[ ! -d "$m/.git" && ! -f "$m/.git" ]]; then
  rm -rf "$m"
  git init -q "$m"
  git -C "$m" remote add origin https://github.com/mgba-emu/mgba.git
fi
git -C "$m" fetch -q --depth=1 origin "$mgba"
git -C "$m" -c advice.detachedHead=false checkout -q --detach "$mgba"
# Our mGBA's patches, so cheats behave as they do on the console's own core.
for patch in "$root"/cores/patches/mgba-*.patch; do
  [[ -f "$patch" ]] || continue
  if ! git -C "$m" apply --reverse --check "$patch" 2>/dev/null; then
    echo "Applying $(basename "$patch") to its mGBA"
    git -C "$m" apply "$patch"
  fi
done

# Their libretro/CMakeLists.txt, which hides every symbol but retro_* (retro.map), so it loads beside our mGBA. The rest
# of mGBA's options as our own mGBA has them: nothing that reads the network or links a library Android lacks.
cmake -S "$src/libretro" -B "$work" -G Ninja -DCMAKE_BUILD_TYPE=Release -DCMAKE_POLICY_VERSION_MINIMUM=3.5 \
  -DCMAKE_TOOLCHAIN_FILE="$ANDROID_NDK_HOME/build/cmake/android.toolchain.cmake" \
  -DANDROID_ABI=arm64-v8a -DANDROID_PLATFORM=android-$api -DANDROID_STL=c++_static \
  -DCMAKE_SHARED_LINKER_FLAGS="$link" -DCMAKE_MODULE_LINKER_FLAGS="$link" \
  -DBUILD_TEST=OFF -DBUILD_SUITE=OFF -DBUILD_PERF=OFF -DBUILD_EXAMPLE=OFF -DBUILD_PYTHON=OFF -DBUILD_HEADLESS=OFF \
  -DBUILD_UPDATER=OFF -DUSE_ZLIB=OFF -DUSE_MINIZIP=OFF -DUSE_JSON_C=OFF -DUSE_EPOXY=OFF -DUSE_GDB_STUB=OFF \
  -DUSE_EDITLINE=OFF -DENABLE_SCRIPTING=OFF -DSKIP_GIT=ON
cmake --build "$work" --target pokedaisy_gbc_libretro -j "$jobs" -- -k 0
built=$(find "$work" -maxdepth 1 -name 'pokedaisy_gbc_libretro*.so' | head -1)
[[ -n "$built" ]] || { echo "error: no library was built for $core" >&2; exit 1; }
library="$out/lib${core}_libretro.so"
"$tools/llvm-strip" --strip-unneeded -o "$library" "$built"

# Their licence and NOTICE (its attribution term), then mGBA's and those of the parts of mGBA built in.
{
  cat "$src/NOTICE"
  printf '\n\n==== LICENSE ====\n\n'
  cat "$src/LICENSE"
  find "$m/LICENSE" "$m/src/third-party/blip_buf" "$m/src/third-party/inih" -maxdepth 1 -type f \
    \( -iname 'LICENSE*' -o -iname 'COPYING*' \) 2>/dev/null | sort | while read -r text; do
    printf '\n\n==== %s ====\n\n' "${text#$src/}"
    cat "$text"
  done
} > "$out/${core}_libretro.LICENSE.txt"
echo "$url/-/tree/$rev (mGBA: https://github.com/mgba-emu/mgba/tree/$mgba)" > "$out/${core}_libretro.SOURCE.txt"

# The library must be arm64, export the libretro calls and nothing else (a second mGBA stays out of our mGBA's way),
# need nothing but Android's own libraries, and reach no network.
"$tools/llvm-readelf" -h "$library" | grep AArch64 > /dev/null
symbols=$("$tools/llvm-nm" -D --defined-only "$library" | awk '{print $3}')
grep -qx retro_run <<< "$symbols"
others=$(grep -v '^retro_' <<< "$symbols" || true)
[[ -z "$others" ]] || { echo "error: exports more than retro_*: $others" >&2; exit 1; }
imports=$("$tools/llvm-nm" -D --undefined-only "$library" | awk '{print $NF}')
network=$(grep -xE 'socket|connect|getaddrinfo|gethostbyname|gethostbyname_r|sendto|recvfrom|bind|listen|accept' <<< "$imports" || true)
[[ -z "$network" ]] || { echo "error: uses the network: $network" >&2; exit 1; }
needed=$("$tools/llvm-readelf" -d "$library" | sed -n 's/.*(NEEDED).*\[\(.*\)\]/\1/p')
echo "Needs: $needed"
for lib in $needed; do
  case $lib in libc.so|libm.so|libdl.so|liblog.so|libandroid.so|libz.so) ;;
    *) echo "error: needs $lib" >&2; exit 1 ;; esac
done
ls -la "$out"
