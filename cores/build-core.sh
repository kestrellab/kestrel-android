#!/usr/bin/env bash
# Builds one libretro core for 64-bit ARM Android from its source, at the revision the iPhone app pins
# (Tools/build_core_*.sh in kestrellab/switch-interp-lab), with the same patches.
# Needs ANDROID_NDK_HOME. Output: build/cores/<core>/lib<core>_libretro.so, with its licence and source link.
set -euo pipefail
cd "$(dirname "$0")/.."
root=$PWD
jobs=${JOBS:-$(nproc)}
keep=()
case "${1:-}" in
  mesen)      repo=libretro/Mesen;                  rev=0102910c39ad1a62bc3f784466f3f67ca9eae335 ;;
  mesens)     repo=libretro/Mesen-S;                rev=9e4fdeb9b336470bc96beb8765b2e79c86a2da1e ;;
  mgba)       repo=mgba-emu/mgba;                   rev=26b7884bc25a5933960f3cdcd98bac1ae14d42e2 # 0.10.5
              keep=('/src/platform/test/') ;;
  clownmdemu) repo=Clownacy/clownmdemu-libretro;    rev=004044c2cee2b3e3c7452145a40f7b5ea648d8c4 ;;
  *) echo "Usage: $0 {mesen|mesens|mgba|clownmdemu}" >&2; exit 2 ;;
esac
core=$1
src="$root/build/src-$core"
out="$root/build/cores/$core"
mkdir -p "$out"

tools="$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/linux-x86_64/bin"
api=29
# Android keeps threads and timers in libc, so makefiles asking for these libraries get empty ones.
stubs="$root/build/stubs"
mkdir -p "$stubs"
for lib in pthread rt; do "$tools/llvm-ar" rcs "$stubs/lib$lib.a"; done
# Each core carries its own C++ runtime, and 16 KB pages suit newer devices.
link="-static-libstdc++ -L$stubs -Wl,-z,max-page-size=16384"
cc="$tools/aarch64-linux-android$api-clang"
cxx="$tools/aarch64-linux-android$api-clang++"

if [[ ! -d "$src/.git" ]]; then
  git init -q "$src"
  git -C "$src" remote add origin "https://github.com/$repo.git"
fi
git -C "$src" fetch -q --depth=1 --filter=blob:none origin "$rev"
# No game files from the source tree (test ROMs and the like) ever reach a build.
git -C "$src" sparse-checkout set --no-cone '/*' '!**/tests/' '!**/test/' '!**/samples/' '!**/demos/' '!/cinema/' \
  ${keep[@]+"${keep[@]}"} '!*.nes' '!*.sfc' '!*.smc' '!*.gb' '!*.gbc' '!*.gba'
git -C "$src" -c advice.detachedHead=false checkout -q --detach "$rev"
[[ $core != clownmdemu ]] || git -C "$src" submodule update -q --init --recursive --depth 1
for patch in "$root"/cores/patches/"$core"-*.patch; do
  [[ -f "$patch" ]] || continue
  if ! git -C "$src" apply --reverse --check "$patch" 2>/dev/null; then
    echo "Applying $(basename "$patch")"
    git -C "$src" apply "$patch"
  fi
done

cmake_args=(-G Ninja -DCMAKE_BUILD_TYPE=Release -DCMAKE_POLICY_VERSION_MINIMUM=3.5
  -DCMAKE_TOOLCHAIN_FILE="$ANDROID_NDK_HOME/build/cmake/android.toolchain.cmake"
  -DANDROID_ABI=arm64-v8a -DANDROID_PLATFORM=android-$api -DANDROID_STL=c++_static
  -DCMAKE_SHARED_LINKER_FLAGS="$link" -DCMAKE_MODULE_LINKER_FLAGS="$link")
work="$root/build/cmake-$core"
if [[ $core == clownmdemu ]]; then
  # Sega CD discs are read where the player keeps them, through cores/files.c, as the other disc emulators' are.
  "$cc" -O2 -fPIC -c "$root/cores/files.c" -o "$root/build/files.o"
  files="$root/build/files.o"
  for call in fopen fopen64 open open64 __open_2 stat stat64 lstat access; do files="$files -Wl,--wrap=$call"; done
  cmake_args+=(-DCMAKE_SHARED_LINKER_FLAGS="$link $files" -DCMAKE_MODULE_LINKER_FLAGS="$link $files")
fi
case "$core" in
  mgba)
    cmake -S "$src" -B "$work" "${cmake_args[@]}" \
      -DBUILD_LIBRETRO=ON -DBUILD_QT=OFF -DBUILD_SDL=OFF -DBUILD_SHARED=OFF -DBUILD_STATIC=OFF \
      -DBUILD_GL=OFF -DBUILD_GLES2=OFF -DBUILD_GLES3=OFF -DBUILD_TEST=OFF -DBUILD_SUITE=OFF \
      -DBUILD_PERF=OFF -DBUILD_EXAMPLE=OFF -DBUILD_PYTHON=OFF -DBUILD_HEADLESS=OFF -DBUILD_UPDATER=OFF \
      -DUSE_FFMPEG=OFF -DUSE_ZLIB=OFF -DUSE_MINIZIP=OFF -DUSE_PNG=OFF -DUSE_LIBZIP=OFF -DUSE_SQLITE3=OFF \
      -DUSE_ELF=OFF -DUSE_LUA=OFF -DUSE_JSON_C=OFF -DUSE_LZMA=OFF -DUSE_DISCORD_RPC=OFF -DUSE_EPOXY=OFF \
      -DUSE_GDB_STUB=OFF -DUSE_EDITLINE=OFF -DUSE_DEBUGGERS=OFF -DENABLE_SCRIPTING=OFF -DSKIP_GIT=ON \
      -DSKIP_LIBRARY=ON
    cmake --build "$work" --target mgba_libretro -j "$jobs"
    built=$(find "$work" -name '*mgba_libretro*.so' | head -1) ;;
  clownmdemu)
    # Its version names the commit git finds where it runs: its own, not this app's, or every build would be a new version
    # and refuse the last one's save states.
    GIT_DIR="$src/.git" cmake -S "$src" -B "$work" "${cmake_args[@]}" -DUNITY_BUILD=ON
    cmake --build "$work" -j "$jobs"
    built=$(find "$work" -name '*clownmdemu_libretro*.so' | head -1) ;;
  mesen|mesens)
    make -C "$src/Libretro" -j"$jobs" platform=unix CC="$cc" CXX="$cxx" AR="$tools/llvm-ar" LDFLAGS="$link"
    built=$(find "$src/Libretro" -maxdepth 1 -name '*_libretro.so' | head -1) ;;
esac
[[ -n "$built" ]] || { echo "error: no library was built for $core" >&2; exit 1; }
target="$out/lib${core}_libretro.so"
"$tools/llvm-strip" --strip-unneeded -o "$target" "$built"
for license in LICENSE LICENSE.txt LICENCE.txt COPYING; do
  if [[ -f "$src/$license" ]]; then cp "$src/$license" "$out/${core}_libretro.LICENSE.txt"; break; fi
done
echo "https://github.com/$repo/tree/$rev" > "$out/${core}_libretro.SOURCE.txt"

# The library must be arm64, export the libretro calls, and need nothing but Android's own libraries.
"$tools/llvm-readelf" -h "$target" | grep -q AArch64
"$tools/llvm-nm" -D --defined-only "$target" | grep -q ' retro_run$'
needed=$("$tools/llvm-readelf" -d "$target" | sed -n 's/.*(NEEDED).*\[\(.*\)\]/\1/p')
echo "Needs: $needed"
for lib in $needed; do
  case $lib in libc.so|libm.so|libdl.so|liblog.so|libandroid.so|libz.so|libEGL.so|libGLESv3.so|libGLESv2.so) ;;
    *) echo "error: needs $lib" >&2; exit 1 ;; esac
done
