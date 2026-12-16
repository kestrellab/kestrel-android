#!/usr/bin/env bash
# Builds lithogen (BSD-3-Clause, by Geolith's author), which turns a MAME Neo Geo set into the .neo file Geolith opens, as
# the iPhone app does (its Tools/lithogen, from the same revision), with Kestrel Lab's door into it (cores/lithogen/jni.c).
# Not a libretro core: a small library the app loads when a Neo Geo game is a MAME zip.
# Usage: cores/build-lithogen.sh. Needs ANDROID_NDK_HOME.
# Output: build/cores/lithogen/liblithogen.so, with its licence and source link.
set -euo pipefail
cd "$(dirname "$0")/.."
root=$PWD
url=https://github.com/carmiker/lithogen
core=lithogen
# In the others' form, for the app's list of revisions.
case $core in
  lithogen) rev=ef0f9bd94e31689def44b49e0f8351e0206b622d ;;
esac
src="$root/build/src-$core"
out="$root/build/cores/$core"
mkdir -p "$out"
tools="$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/linux-x86_64/bin"

if [[ ! -d "$src/.git" ]]; then
  git init -q "$src"
  git -C "$src" remote add origin "$url.git"
fi
git -C "$src" fetch -q --depth 1 origin "$rev"
git -C "$src" checkout -q --force FETCH_HEAD

# Its library and the zip reader it uses (Makefile.am's liblithogen and libzipio with its own miniz); not the command line.
"$tools/aarch64-linux-android24-clang" -std=c99 -O2 -fPIC -shared -fvisibility=hidden -DLITHOGEN_SHARED -DLITHOGEN_BUILD \
  -I"$src/src" -I"$src/src/crypt" -I"$src/miniz" \
  "$src"/src/crypt/*.c "$src/src/games_db.c" "$src/src/meta_db.c" "$src/src/lithogen.c" "$src/src/neowrite.c" \
  "$src/src/recipes.c" "$src/src/regions.c" "$src/src/zipio.c" "$src/miniz/miniz.c" "$root/cores/lithogen/jni.c" \
  -Wl,-z,max-page-size=16384 -Wl,--gc-sections -o "$out/liblithogen.so"
"$tools/llvm-strip" --strip-unneeded "$out/liblithogen.so"
cp "$src/LICENSE" "$out/lithogen.LICENSE.txt"
echo "$url/tree/$rev" > "$out/SOURCE.txt"

"$tools/llvm-readelf" -h "$out/liblithogen.so" | grep AArch64 > /dev/null
"$tools/llvm-nm" -D --defined-only "$out/liblithogen.so" | grep Java_com_samgoldsteinm_kestrellab_library_NeoGeoSets_convert > /dev/null
echo "lithogen: $(stat -c %s "$out/liblithogen.so") bytes"
