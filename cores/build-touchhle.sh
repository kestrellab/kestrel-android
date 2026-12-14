#!/usr/bin/env bash
# Builds touchHLE as iDared 32bit ships it (github.com/iDared32bit-emu/iDared32bit, MPL-2.0; old iPhone OS 2-4 apps and
# games) for 64-bit ARM Android from source at its v1.6.0 release, the same revision as the iPhone and Windows apps.
# It is not a libretro core: it draws through SDL2 (dynamically linked, as touchHLE's own Android build does), so the
# app runs it in an SDLActivity of its own (org.libsdl.app, sdl-java.zip) that loads libSDL2 and libtouchHLE. Its
# resources are read from the APK's assets (touchhle_assets.zip: dylibs/, fonts/, touchHLE_default_options.txt). No
# games are downloaded or included; players add their own unencrypted .ipa or .app.
# Guest libraries (32-bit ARM code that the emulated CPU runs):
#   libz, libsqlite3, libxml2: built from source by cores/build-touchhle-guest-libs.sh.
#   libstdc++.6.0.9 and libgcc_s.1: taken as they are from the emulator's source (from Apple's iPhoneOS 4.0 SDK, GPL v2
#   or later; they can't practically be rebuilt). The owner allowed them with their licences and a copy of their source,
#   kept at github.com/kestrellab/kestrel-third-party-source.
# Needs ANDROID_NDK_HOME, Rust and cargo-ndk.
# Output: build/touchhle (libtouchHLE.so, libSDL2.so, libc++_shared.so, touchhle_assets.zip, sdl-java.zip, licences).
set -euo pipefail
cd "$(dirname "$0")/.."
root=$PWD
repo=iDared32bit-emu/iDared32bit
tag=v1.6.0
rev=343b16d607859b9e35c6f89c49e4ea9bd1e38566
src="$root/build/src-touchhle"
guest="$root/build/touchhle-guest"
out="$root/build/touchhle"
bash cores/build-touchhle-guest-libs.sh
if [[ ! -d "$src/.git" ]]; then
  git init -q "$src"
  git -C "$src" remote add origin "https://github.com/$repo.git"
fi
git -C "$src" fetch -q --depth=1 origin "$rev"
git -C "$src" -c advice.detachedHead=false checkout -q --force --detach "$rev"
git -C "$src" submodule update -q --init --depth=1 --recursive
for patch in cores/patches/touchhle-*.patch; do
  [[ -e "$patch" ]] || continue
  git -C "$src" apply "$root/$patch"
done
export ANDROID_NDK="$ANDROID_NDK_HOME"
# SDL 2.26 asks for CMake 3.0 compatibility, which CMake 4 removed.
export CMAKE_POLICY_VERSION_MINIMUM=3.5
# sdl2-sys copies libSDL2 into the target's deps folder, which a fresh build hasn't made yet when it runs.
mkdir -p "$src/target/aarch64-linux-android/release/deps"
(cd "$src" && cargo ndk -t arm64-v8a --platform 26 build --release --locked --lib --no-default-features --features sdl2/bundled)
rel="$src/target/aarch64-linux-android/release"
rm -rf "$out" && mkdir -p "$out" "$root/build/touchhle-assets/dylibs" "$root/build/touchhle-assets/fonts"
cp "$rel/libtouchHLE.so" "$rel/libc++_shared.so" "$out/"
sdl=$(find "$src/target/aarch64-linux-android" -name libSDL2.so | head -1)
[[ -n "$sdl" ]] || { echo "libSDL2.so is missing"; exit 1; }
cp "$sdl" "$out/"
assets="$root/build/touchhle-assets"
cp "$src/dylibs/libstdc++.6.0.9.dylib" "$src/dylibs/libgcc_s.1.dylib" "$src/dylibs/COPYING.libstdcxx" \
   "$src/dylibs/COPYING.libgcc" "$src/dylibs/README.md" "$assets/dylibs/"
cp "$guest/"*.dylib "$guest/"COPYING.* "$assets/dylibs/"
cp "$guest/SOURCE.txt" "$assets/dylibs/SOURCE-built-here.txt"
cp "$src/fonts/"* "$assets/fonts/"
cp "$src/touchHLE_default_options.txt" "$assets/"
(cd "$assets" && zip -qr -X "$out/touchhle_assets.zip" .)
(cd "$src/vendor/SDL/android-project/app/src/main/java" && zip -qr -X "$out/sdl-java.zip" org)
cp "$src/LICENSE" "$out/touchhle.LICENSE.txt"
cp "$src/vendor/SDL/LICENSE.txt" "$out/SDL2.LICENSE.txt"
mkdir -p "$out/licenses" && cp "$src/src/licenses/"* "$out/licenses/"
cat > "$out/SOURCE.txt" <<SRC
touchHLE as iDared 32bit $tag ships it: https://github.com/$repo/tree/$rev (MPL-2.0)
SDL2: its vendor/SDL submodule at $(git -C "$src/vendor/SDL" rev-parse HEAD) (zlib licence)
Guest libraries: libz, libsqlite3, libxml2 built from source here (dylibs/SOURCE-built-here.txt in the assets);
libstdc++.6.0.9 from apple-oss-distributions/libstdcxx libstdcxx-39 and libgcc_s.1 from apple-oss-distributions/gcc
gcc-5664 (GPL v2 or later), taken as they are; Kestrel Lab keeps a copy of both sources at
https://github.com/kestrellab/kestrel-third-party-source/releases/tag/touchhle-guest-libs
The iDared 32bit name, logo and icon are not used.
SRC
ls -la "$out"
