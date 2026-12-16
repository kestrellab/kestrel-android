#!/usr/bin/env bash
# Builds melonDS DS (Nintendo DS with Wi-Fi to the internet, GPL-3.0, github.com/JesseTG/melonds-ds) for 64-bit ARM
# Android from source, at the revision the iPhone and Windows apps pin (release 1.4.0). Kestrel Lab plays a DS game on
# it only while Nintendo Wi-Fi is on for that game (emulation/CommunityOnline.kt), through the community server the
# player picks; the usual DS core stays melonDS, which has no Wi-Fi to the internet. A script of its own, so building it
# never rebuilds the cores of build-core.sh and build-more.sh. Its CMake project fetches melonDS and its libraries
# (libslirp, libretro-common, fmt, glm, zlib...) as source at the versions its release pins.
# Usage: cores/build-melondsds.sh. Needs ANDROID_NDK_HOME.
# Output: build/cores/melondsds/libmelondsds_libretro.so, with its licence and source link.
set -euo pipefail
cd "$(dirname "$0")/.."
root=$PWD
jobs=${JOBS:-$(nproc)}
url=https://github.com/JesseTG/melonds-ds
rev=f394adbacb5722ee97c1b37c8064da9a25818310
core=melondsds
src="$root/build/src-$core"
work="$root/build/work-$core"
out="$root/build/cores/$core"
mkdir -p "$out" "$work"
tools="$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/linux-x86_64/bin"
api=29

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

# The software renderer, as on the iPhone (the picture is the usual DS core's: one layout, no gap); no OpenGL and no
# recompiler, as there. Networking (libslirp, built in) is what online needs.
cmake -S "$src" -B "$work" -G Ninja -Wno-deprecated -DCMAKE_BUILD_TYPE=Release -DCMAKE_POLICY_VERSION_MINIMUM=3.5 \
  -DCMAKE_TOOLCHAIN_FILE="$ANDROID_NDK_HOME/build/cmake/android.toolchain.cmake" \
  -DANDROID_ABI=arm64-v8a -DANDROID_PLATFORM=android-$api -DANDROID_STL=c++_static \
  -DCMAKE_SHARED_LINKER_FLAGS="-static-libstdc++ -Wl,-z,max-page-size=16384" \
  -DENABLE_JIT=OFF -DENABLE_OPENGL=OFF -DENABLE_NETWORKING=ON -DTRACY_ENABLE=OFF -DBUILD_TESTING=OFF
cmake --build "$work" --target melondsds_libretro -j "$jobs" -- -k 0 # every error at once
built=$(find "$work" -name '*melondsds_libretro*.so' | head -1)
[[ -n "$built" ]] || { echo "error: no library was built for $core" >&2; exit 1; }
library="$out/lib${core}_libretro.so"
"$tools/llvm-strip" --strip-unneeded -o "$library" "$built"
cp "$src/LICENSE" "$out/${core}_libretro.LICENSE.txt"
echo "$url/tree/$rev" > "$out/${core}_libretro.SOURCE.txt"

# The library must be arm64, export the libretro calls, and need nothing but Android's own libraries.
"$tools/llvm-readelf" -h "$library" | grep AArch64 > /dev/null
"$tools/llvm-nm" -D --defined-only "$library" | grep ' retro_run$' > /dev/null
needed=$("$tools/llvm-readelf" -d "$library" | sed -n 's/.*(NEEDED).*\[\(.*\)\]/\1/p')
echo "Needs: $needed"
for lib in $needed; do
  case $lib in libc.so|libm.so|libdl.so|liblog.so|libandroid.so|libz.so) ;;
    *) echo "error: needs $lib" >&2; exit 1 ;; esac
done
ls -la "$out"
