#!/usr/bin/env bash
# Builds one of the later libretro cores for 64-bit ARM Android from its source, at the revision the iPhone and Windows
# apps pin, with their patches. Kept apart from build-core.sh so adding a core here never rebuilds the first ones.
# Usage: cores/build-more.sh <core>, or "list" for every core as a JSON array. Needs ANDROID_NDK_HOME.
# Output: build/cores/<core>/lib<core>_libretro.so, with its licence and source link.
set -euo pipefail
cd "$(dirname "$0")/.."
root=$PWD
jobs=${JOBS:-$(nproc)}
if [[ "${1:-}" == list ]]; then
  sed -n 's/^  \([a-z0-9_]*\)) *url=.*/"\1"/p' "$0" | paste -sd, - | sed 's/.*/[&]/'
  exit
fi
# build: ndk (the core's own jni/Android.mk, with its ARM recompilers and assembly), make (its libretro makefile) or cmake.
build=make dir=. makefile= license= target= modules=all
args=()
case "${1:-}" in
  # Consoles and handhelds.
  gearsystem) url=https://github.com/drhelius/Gearsystem;           rev=82c7ed2319afab047633a9df4a72b18ac03fe1df; dir=platforms/libretro ;;
  gearcoleco) url=https://github.com/drhelius/Gearcoleco;           rev=cc4bea36410d185f97a706f78caf0a96b2d59095; dir=platforms/libretro ;;
  mednafen_pce_fast) url=https://github.com/libretro/beetle-pce-fast-libretro; rev=2e08e70fdb558ad865b738d48ffab5b03c4716e7 ;;
  mednafen_supergrafx) url=https://github.com/libretro/beetle-supergrafx-libretro; rev=9c11dcd213a79d57d2c86313971631af801f2cdc ;;
  mednafen_vb) url=https://github.com/libretro/beetle-vb-libretro;  rev=3d8052cfee21bf3987545edc684c37f150155d4f ;;
  mednafen_ngp) url=https://github.com/libretro/beetle-ngp-libretro; rev=a50d5ac288a81f2104ddf43195a4efdd15c72227 ;;
  mednafen_wswan) url=https://github.com/libretro/beetle-wswan-libretro; rev=4b01295838ea89e3f1355bbe4cb5cf98aa6108cd ;;
  mednafen_pcfx) url=https://github.com/libretro/beetle-pcfx-libretro; rev=c1650bad5fbdcc3c3ccd45e29e3983e1ccf16cff ;;
  stella)     url=https://github.com/stella-emu/stella;             rev=f8fa2f1f10d4495a2fee99ca7a2eb2bf92c247af; dir=src/os/libretro ;;
  handy)      url=https://github.com/libretro/libretro-handy;       rev=bc55d462f0b2d6b073ea93dc552ebd73cec60fd1; license=lynx/license.txt ;;
  virtualjaguar) url=https://github.com/libretro/virtualjaguar-libretro; rev=cf21e71681b244439e17762811c52b12cd534c64 ;;
  prosystem)  url=https://github.com/libretro/prosystem-libretro;   rev=8a88014287c7a01cd568067e5a557d0a2b2a051f ;;
  a5200)      url=https://github.com/libretro/a5200;                rev=40c6f2f1ad4a3145b328d5baaf010fae6c7e752b ;;
  freeintv)   url=https://github.com/libretro/FreeIntv;             rev=23fdc03330c31dc7c866ef216a74baf25e4095e5 ;;
  pokemini)   url=https://github.com/libretro/PokeMini;             rev=132111b76343559860532a1ccc094f93f1ed5650; makefile=Makefile.libretro ;;
  vecx)       url=https://github.com/libretro/libretro-vecx;        rev=dccff5402a16d1ea7c112095a8e42632bf149506; makefile=Makefile.libretro; args=(HAS_GPU=0) ;;
  gw)         url=https://github.com/libretro/gw-libretro;          rev=91d599b951e7bfe7e040347f58667cba20074adc; makefile=Makefile.libretro ;;
  o2em)       url=https://github.com/libretro/libretro-o2em;        rev=679d6fec04963f6e70a7ec217e3d0ebb1fe472fc ;;
  freechaf)   url=https://github.com/libretro/FreeChaF;             rev=76c7a84f1f7e80f3e6f2bba96fe100cb24e99124 ;;
  potator)    url=https://github.com/libretro/potator;              rev=227c5f6f3ce74d32e9002ce24c1420288559a860; dir=platform/libretro ;;
  sameduck)   url=https://github.com/libretro/sameduck;             rev=040e19c379f00dae10afe0eb0c1b2b019b985bbe; dir=libretro ;;
  jollycv)    url=https://github.com/libretro/jollycv;              rev=2790d59c7194d29e83f8603ffd7e9da17f11575e; dir=libretro ;;
  vemulator)  url=https://github.com/libretro/vemulator-libretro;   rev=27a062f6ae532e5028e4fb54f523cc689e78146a ;;
  emuscv)     url=https://gitlab.com/MaaaX-EmuSCV/libretro-emuscv;  rev=33900ce24f45c429b533fdae7844e04d64a9a1b9; makefile=Makefile.libretro; license=licence.txt ;;
  # MSX: the iPhone's and the PC's revision, so that rooms run the same frames. Its machines and databases are made into
  # bluemsx_assets.zip below.
  bluemsx)    url=https://github.com/libretro/blueMSX-libretro;     rev=75de53a3c851e1e951f09add6b59314cdf06b46b; license=license.txt
              # Its handlers take their own types where a void pointer is declared: an error in this NDK's clang, a warning
              # in the iPhone's and the PC's compilers. Only how it is compiled, not what it does.
              cflags="-Wno-error=incompatible-function-pointer-types" ;;
  geolith)    url=https://github.com/libretro/geolith-libretro;     rev=b165a0dfbfcb3b048f6da3f61cbeab2cc57f9a43; dir=libretro ;;
  # Fantasy consoles and homebrew machines.
  uzem)       url=https://github.com/libretro/libretro-uzem;        rev=d991ee94547c8294abc1c4cb73d63116aa58b5bc; makefile=Makefile.libretro; license=avr8.cpp ;;
  fake08)     url=https://github.com/jtothebell/fake-08;            rev=814991a2571ad3970e386cef48f3b148aa1c27b9; dir=platform/libretro ;;
  lowresnx)   url=https://github.com/timoinutilis/lowres-nx;        rev=12aeb1690108c5fe3f404475d59f86a12a21949d; dir=platform/LibRetro ;;
  jaxe)       url=https://github.com/kurtjd/jaxe;                   rev=c767afd785e01a15bcd575a2d93b737add82b675; makefile=Makefile.libretro ;;
  gametank)   url=https://github.com/SundownerSport/gametank-libretro; rev=b9d0436ba70786912e9ef2dda9b3b3ee8e1c3c13 ;;
  uw8)        url=https://github.com/libretro/uw8-libretro;         rev=1a64f4bde9662cb3dc04214d2b9f8ead19c85f0a; license=UNLICENSE ;;
  arduous)    url=https://github.com/libretro/arduous;              rev=831b83e67ad46e8c86b8165649ff81bc6fc6c157; build=cmake; args=(-DWERROR=OFF) ;;
  wasm4)      url=https://github.com/aduros/wasm4;                  rev=a79314df03c7c859239f81a3958152c09c3aeaf9; dir=runtimes/native; build=cmake; args=(-DLIBRETRO=ON -DWASM_BACKEND=wasm3) ;;
  tic80)      url=https://github.com/nesbox/TIC-80;                 rev=f0b6a95eb1c1ae8d522ec9468cadb810abdd4f3a; build=cmake
              args=(-DBUILD_PLAYER=OFF -DBUILD_SOKOL=OFF -DBUILD_SDL=OFF -DBUILD_DEMO_CARTS=OFF -DBUILD_LIBRETRO=ON
                    -DBUILD_WITH_MRUBY=OFF -DBUILD_TOOLS=OFF -DBUILD_STATIC=ON) ;;
  # Recompilers and the graphics chip.
  melonds)    url=https://github.com/libretro/melonDS;              rev=4081e8358e66f1ea11879560be6b813dfeaab75a; build=ndk ;;
  pcsx_rearmed) url=https://github.com/libretro/pcsx_rearmed;       rev=7b0e8f8fadfbce3d170d195b9d9eecaabfa08c8e; build=ndk ;;
  # Nintendo 64, and a second copy for online rooms only (libmupen64plus_next_online_libretro.so, below): the PC's and
  # the iPhone's arithmetic, with nothing fused (docs/online-cores.md, "Fractions"). The usual one stays the fastest.
  mupen64plus_next) url=https://github.com/libretro/mupen64plus-libretro-nx; rev=15bada85906593376e8fd697f1b0b3af3a20f512; build=ndk; dir=libretro
              room=1 ;;
  # Saturn: clang joins a multiplication and an addition into one step unless told not to, which the PC's compiler
  # doesn't, and the last digit of a fraction differs. It had 98 of them among 2 million instructions: nothing to measure.
  mednafen_saturn) url=https://github.com/libretro/beetle-saturn-libretro; rev=673f3e5bd5f410bb8a824f27fb591c904e365fcf
              cflags="-ffp-contract=off" ;;
  flycast)    url=https://github.com/flyinghead/flycast;            rev=105342d53fc181493cd372c8f1ebf5c49621ed1a; build=cmake
              args=(-DLIBRETRO=ON -DUSE_OPENGL=ON -DUSE_GLES=ON -DUSE_VULKAN=OFF -DUSE_BREAKPAD=OFF -DUSE_HOST_LIBZIP=OFF
                    -DUSE_LUA=OFF -DUSE_OPENMP=OFF -DENABLE_CTEST=OFF) ;;
  # With the FFmpeg it carries in its own source (LGPL, for the games' videos), never the prebuilt one.
  ppsspp)     url=https://github.com/hrydgard/ppsspp;               rev=77106069bf68fd80d4a7a5a519ae9d06b5677c4b; build=cmake; license=LICENSE.TXT
              args=(-DLIBRETRO=ON -DUSE_FFMPEG=ON -DUSE_SYSTEM_FFMPEG=OFF -DUSE_DISCORD=OFF -DUSE_MINIUPNPC=OFF
                    -DUSE_SYSTEM_LIBPNG=OFF -DUSE_CCACHE=OFF) ;;
  # GameCube and Wii, drawing with OpenGL like the others here.
  dolphin)    url=https://github.com/libretro/dolphin;              rev=0863ee3700978e826b0d95b72d4742e537a7325b; build=cmake
              license=LICENSES/GPL-2.0-or-later.txt
              args=(-DLIBRETRO=ON -DENABLE_VULKAN=OFF -DUSE_MGBA=ON -DENABLE_QT=OFF -DENABLE_TESTS=OFF -DENABLE_ANALYTICS=OFF
                    -DENABLE_AUTOUPDATE=OFF -DUSE_DISCORD_PRESENCE=OFF -DUSE_RETRO_ACHIEVEMENTS=OFF -DENCODE_FRAMEDUMPS=OFF
                    -DUSE_UPNP=OFF -DUSE_SYSTEM_LIBS=OFF)
              # Nothing fused, as the PC's build (MSVC) and the room's other devices: the interpreters online rooms run
              # give the same fractions everywhere. The recompilers, the usual way to play, write their own code.
              fp="-ffp-contract=off" ;;
  # 3DS at the iPhone's revision, drawing with OpenGL ES (its Android libretro build), with its CPU recompiler. No
  # built-in key blob: the player's own aes_keys.txt only.
  azahar)     url=https://github.com/azahar-emu/azahar;             rev=6f293a24daa292bd02b4ffee1a2adb5435e1ae00; build=cmake
              license=license.txt
              args=(-DENABLE_LIBRETRO=ON -DENABLE_OPENGL=ON -DENABLE_VULKAN=OFF -DENABLE_TESTS=OFF
                    -DENABLE_BUILTIN_KEYBLOB=OFF -DENABLE_LTO=OFF -DCITRA_USE_PRECOMPILED_HEADERS=OFF
                    -DCITRA_WARNINGS_AS_ERRORS=OFF) ;;
  # PS2: ARMSX2, PCSX2's ARM64 port with its recompilers (JIT, allowed here), at the iPhone's revision, through its own
  # libretro core and its OpenGL renderer on OpenGL ES. Its libraries are built from source first (build/deps-armsx2).
  armsx2)     url=https://github.com/ARMSX2/ARMSX2;                 rev=f41b5b5eb1d31727acdda895abd9cde85a7e1fb7; build=cmake
              license=COPYING.GPLv3; target=pcsx2-libretro
              args=(-DENABLE_LIBRETRO=ON -DENABLE_QT_UI=OFF -DENABLE_SDL_FRONTEND=OFF -DENABLE_GSRUNNER=OFF -DENABLE_TESTS=OFF
                    -DENABLE_RECOMPILER_TEST_HOOKS=OFF -DUSE_OPENGL=ON -DUSE_VULKAN=OFF -DUSE_BACKTRACE=OFF -DX11_API=OFF
                    -DWAYLAND_API=OFF -DCMAKE_DISABLE_PRECOMPILE_HEADERS=ON -DCMAKE_PREFIX_PATH="$root/build/deps-armsx2"
                    -DCMAKE_FIND_ROOT_PATH="$root/build/deps-armsx2") ;;
  # PS Vita: Vita3K, with its ARM recompiler and its OpenGL ES renderer, through a libretro core of ours
  # (cores/patches/vita3k-0001). Its FFmpeg and OpenSSL are built from source first (build/deps-vita3k).
  vita3k)     url=https://github.com/Vita3K/Vita3K;                 rev=8ce5acaa34cbe48cf8cb37795249fc17cd454f68; build=cmake
              license=COPYING.txt; target=vita3k; ndk=30.0.16248370
              args=(-DKESTREL_LIBRETRO=ON -DKESTREL_FFMPEG_DIR="$root/build/deps-vita3k/ffmpeg"
                    -DOPENSSL_ROOT_DIR="$root/build/deps-vita3k/openssl" -DOPENSSL_USE_STATIC_LIBS=TRUE
                    -DUSE_DISCORD_RICH_PRESENCE=OFF -DUSE_LTO=NEVER -DSDL_CAMERA=OFF -DSDL_OPENGLES=OFF -DSDL_SHARED=OFF -DSDL_STATIC=ON
                    -DSDL_TEST_LIBRARY=OFF -DBUILD_TESTING=OFF -DCMAKE_FIND_ROOT_PATH="$root/build/deps-vita3k/openssl")
              vita3k_zlib=1 ;; # Android's own zlib, set below once the NDK is known
  # Wii U: Cemu's Android port (its Vulkan renderer and ARM recompiler) through a libretro core of ours
  # (cores/patches/cemu-0001). Its libraries are built from source first (build/deps-cemu); its curl has no network
  # protocols, so nothing it runs can reach a server.
  cemu)       url=https://github.com/SSimco/Cemu;                   rev=7c2324eda01a3974ff89aa1e4ee7a594d278662a; build=cmake
              license=LICENSE.txt; target=cemu_libretro; ndk=29.0.14206865
              args=(-DKESTREL_LIBRETRO=ON -DENABLE_VCPKG=OFF -DENABLE_SDL=OFF -DENABLE_HIDAPI=OFF -DENABLE_WXWIDGETS=OFF
                    -DENABLE_OPENGL=OFF -DENABLE_BLUEZ=OFF -DENABLE_DISCORD_RPC=OFF -DENABLE_LIBUSB=OFF -DENABLE_WAYLAND=OFF
                    -DENABLE_CUBEB=OFF -DENABLE_FERAL_GAMEMODE=OFF
                    -DCMAKE_PREFIX_PATH="$root/build/deps-cemu" -DCMAKE_FIND_ROOT_PATH="$root/build/deps-cemu"
                    -DOPENSSL_ROOT_DIR="$root/build/deps-cemu" -DOPENSSL_USE_STATIC_LIBS=TRUE -DBoost_USE_STATIC_LIBS=ON) ;;
  # Original Xbox: hakuX's own core (an HLE kernel on a FEX fork: no BIOS from the player) through a libretro core of
  # ours (cores/patches/hakux-0001), in place of its app's SDL front end. Its Vulkan libraries' sources are fetched at
  # the revisions its android/README.md names (build/deps-hakux); no SDL3 and no adrenotools. Network off, its default.
  hakux)      url=https://github.com/rfandango/hakuX;               rev=a7cdb5a975e31730d488c47f6f10440b16c1e6f4; build=cmake
              dir=native; target=hakux_libretro; ndk=29.0.14206865
              args=(-DKESTREL_LIBRETRO=ON -DNC_DEPS="$root/build/deps-hakux") ;;
  *) echo "Usage: $0 <core>|list" >&2; exit 2 ;;
esac
core=$1
if [[ -n ${ndk:-} ]]; then
  # A core whose code needs another NDK than the others' gets the one its own Android build uses. Each core carries its
  # own C++ library, so the others are untouched.
  [[ -d "$ANDROID_HOME/ndk/$ndk" ]] || yes | "$ANDROID_HOME/cmdline-tools/latest/bin/sdkmanager" "ndk;$ndk" > /dev/null || true
  export ANDROID_NDK_HOME="$ANDROID_HOME/ndk/$ndk"
fi
if [[ -n ${vita3k_zlib:-} ]]; then
  sysroot="$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/linux-x86_64/sysroot/usr"
  args+=(-DZLIB_INCLUDE_DIR="$sysroot/include" -DZLIB_LIBRARY="$sysroot/lib/aarch64-linux-android/29/libz.so")
fi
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
# Emulators that open discs themselves get cores/files.c, which lets them read the player's folder without a copy.
files=
case "$core" in pcsx_rearmed|mednafen_saturn|flycast|ppsspp|dolphin|azahar|armsx2|vita3k|cemu|hakux|geolith)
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
if [[ $core == flycast ]]; then
  git -C "$src" submodule update -q --init --recursive --depth 1 -- core/deps/libchdr core/deps/asio core/deps/libjuice \
    core/deps/tinygettext core/deps/xbyak core/deps/vixl core/deps/rcheevos 2>/dev/null \
    || git -C "$src" submodule update -q --init --recursive --depth 1
elif [[ $core == ppsspp ]]; then # only what it builds from: its test suites stay behind
  git -C "$src" submodule update -q --init --recursive --depth 1 -- libretro/libretro-common ext/armips ext/glslang \
    ext/SPIRV-Cross ext/rapidjson ext/miniupnp ext/zstd ext/cpu_features ext/rcheevos ext/libchdr ext/lua ext/nanosvg \
    ext/aemu_postoffice ext/libadrenotools ext/OpenXR-SDK
elif [[ $core == dolphin ]]; then # the iPhone's list: none of the desktop app's
  (cd "$src/Externals" && git submodule update -q --init --recursive --depth 1 -- SFML/SFML Vulkan-Headers \
    VulkanMemoryAllocator bzip2/bzip2 cpp-optparse/cpp-optparse curl/curl enet/enet fmt/fmt glslang/glslang imgui/imgui \
    implot/implot libspng/libspng lz4/lz4 mGBA/mgba minizip-ng/minizip-ng pugixml/pugixml spirv_cross/SPIRV-Cross \
    tinygltf/tinygltf watcher/watcher xxhash/xxHash zlib-ng/zlib-ng zstd/zstd)
elif [[ $core == cemu ]]; then # not vcpkg, cubeb or Apple's Metal headers
  git -C "$src" submodule update -q --init --recursive --depth 1 -- dependencies/Vulkan-Headers dependencies/ZArchive \
    dependencies/imgui dependencies/libadrenotools dependencies/xbyak_aarch64
elif [[ $core == hakux ]]; then # the FEX fork, and only the parts of it its core builds
  git -C "$src" submodule update -q --init --depth 1 -- external/fex
  git -C "$src/external/fex" submodule update -q --init --depth 1 -- External/fmt External/range-v3 External/rpmalloc \
    External/unordered_dense External/xxhash Source/Common/cpp-optparse
elif [[ $core != mupen64plus_next ]]; then # its tree already holds what it builds, and one submodule has no address
  git -C "$src" submodule update -q --init --recursive --depth 1 2>/dev/null || git -C "$src" submodule update -q --init --recursive
fi
for patch in "$root"/cores/patches/"$core"-*.patch; do
  [[ -f "$patch" ]] || continue
  if ! git -C "$src" apply --reverse --check "$patch" 2>/dev/null; then
    echo "Applying $(basename "$patch")"
    git -C "$src" apply "$patch"
  fi
done

if [[ $core == hakux ]]; then
  # The sources its CMake builds from (native/cmake/hle.cmake, native/CMakeLists.txt), unmodified, at its pins.
  cp "$root/app/src/main/cpp/libretro.h" "$src/native/libretro/libretro.h"
  deps="$root/build/deps-hakux"
  hakux_dep() { # <folder> <url> <commit>
    [[ -d "$deps/$1" ]] && return
    git init -q "$deps/$1" && git -C "$deps/$1" fetch -q --depth 1 "$2" "$3" && git -C "$deps/$1" checkout -q FETCH_HEAD
  }
  hakux_dep volk https://github.com/zeux/volk 0b17a763ba5643e32da1b2152f8140461b3b7345                      # 1.4.304
  hakux_dep glslang https://github.com/KhronosGroup/glslang b5782e52ee2f7b3e40bb9c80d15b47016e008bc9         # 16.1.0
  hakux_dep spirv_reflect https://github.com/KhronosGroup/SPIRV-Reflect ef913b3ab3da1becca3cf46b15a10667c67bebe5 # vulkan-sdk-1.4.328.0
  hakux_dep vma https://github.com/GPUOpen-LibrariesAndSDKs/VulkanMemoryAllocator 1d8f600fd424278486eade7ed3e877c99f0846b1 # v3.3.0
  hakux_dep root/subprojects/nv2a_vsh_cpu https://github.com/abaire/nv2a_vsh_cpu 561fe80da57a881f89000256b459440c0178a7ce
  hakux_dep libslirp https://gitlab.freedesktop.org/slirp/libslirp.git 26be815b86e8d49add8c9a8b320239b9594ff03d # 4.7.0+
  echo "Fetched hakuX's libraries"
fi
if [[ $core == cemu ]]; then
  # The libraries Cemu finds with find_package, at the versions its vcpkg list names, static, from their source.
  cp "$root/app/src/main/cpp/libretro.h" "$src/src/libretro/libretro.h"
  deps="$root/build/deps-cemu"
  depsrc="$root/build/depsrc-cemu"
  mkdir -p "$deps" "$depsrc"
  cemu_dep() { # <folder> <cmake source subfolder> <cmake options...>, from a source tree already in $depsrc/<folder>
    local name=$1 sub=$2; shift 2
    cmake -S "$depsrc/$name/$sub" -B "$depsrc/$name/b" -G Ninja -DCMAKE_BUILD_TYPE=Release -DCMAKE_POLICY_VERSION_MINIMUM=3.5 \
      -DCMAKE_TOOLCHAIN_FILE="$ANDROID_NDK_HOME/build/cmake/android.toolchain.cmake" -DANDROID_ABI=arm64-v8a \
      -DANDROID_PLATFORM=android-$api -DANDROID_STL=c++_static -DCMAKE_POSITION_INDEPENDENT_CODE=ON -DBUILD_SHARED_LIBS=OFF \
      -DCMAKE_INSTALL_PREFIX="$deps" -DCMAKE_PREFIX_PATH="$deps" -DCMAKE_FIND_ROOT_PATH="$deps" "$@" > /dev/null
    cmake --build "$depsrc/$name/b" -j "$jobs" > /dev/null
    cmake --install "$depsrc/$name/b" > /dev/null
    echo "Built $name"
  }
  clone() { # <url> <tag or commit> <folder>
    [[ -d "$depsrc/$3" ]] && return
    git init -q "$depsrc/$3" && git -C "$depsrc/$3" fetch -q --depth 1 "$1" "$2" && git -C "$depsrc/$3" checkout -q FETCH_HEAD
  }
  if [[ ! -f "$deps/lib/libcrypto.a" ]]; then
    clone https://github.com/openssl/openssl openssl-3.5.4 openssl
    (cd "$depsrc/openssl" && PATH="$tools:$PATH" ANDROID_NDK_ROOT="$ANDROID_NDK_HOME" ./Configure android-arm64 \
      -D__ANDROID_API__=$api no-shared no-tests no-docs no-apps no-module --prefix="$deps" --libdir=lib > /dev/null \
      && PATH="$tools:$PATH" make -j"$jobs" build_libs > /dev/null && make install_dev > /dev/null)
    echo "Built OpenSSL 3.5.4"
  fi
  if [[ ! -f "$deps/lib/libboost_container.a" ]]; then
    # Boost's own source release for CMake (its checksum is the one published with it).
    curl -sSfL -o "$depsrc/boost.tar.xz" https://github.com/boostorg/boost/releases/download/boost-1.88.0/boost-1.88.0-cmake.tar.xz
    echo "f48b48390380cfb94a629872346e3a81370dc498896f16019ade727ab72eb1ec  $depsrc/boost.tar.xz" | sha256sum -c --quiet
    tar -xf "$depsrc/boost.tar.xz" -C "$depsrc" && mv "$depsrc/boost-1.88.0" "$depsrc/boost" && rm "$depsrc/boost.tar.xz"
    cemu_dep boost . -DBOOST_INCLUDE_LIBRARIES="program_options;filesystem;nowide;context;iostreams;container;algorithm;tokenizer;random;predef;asio;signals2;optional;static_string;stacktrace;ptr_container;property_tree;iterator;functional;bind" \
      -DBOOST_IOSTREAMS_ENABLE_BZIP2=OFF -DBOOST_IOSTREAMS_ENABLE_LZMA=OFF -DBOOST_IOSTREAMS_ENABLE_ZSTD=OFF \
      -DBOOST_STACKTRACE_ENABLE_BACKTRACE=OFF -DBOOST_STACKTRACE_ENABLE_ADDR2LINE=OFF -DBOOST_STACKTRACE_ENABLE_WINDBG=OFF \
      -DBOOST_STACKTRACE_ENABLE_WINDBG_CACHED=OFF -DBOOST_STACKTRACE_ENABLE_FROM_EXCEPTION=OFF -DBOOST_ENABLE_PYTHON=OFF \
      -DBOOST_ENABLE_MPI=OFF -DBUILD_TESTING=OFF
  fi
  [[ -f "$deps/lib/libfmt.a" ]] || { clone https://github.com/fmtlib/fmt 12.1.0 fmt; cemu_dep fmt . -DFMT_TEST=OFF -DFMT_DOC=OFF; }
  [[ -f "$deps/lib/libpugixml.a" ]] || { clone https://github.com/zeux/pugixml v1.15 pugixml; cemu_dep pugixml .; }
  [[ -d "$deps/include/rapidjson" ]] || { clone https://github.com/Tencent/rapidjson 24b5e7a8b27f42fa16b96fc70aade9106cf7102f rapidjson
    cemu_dep rapidjson . -DRAPIDJSON_BUILD_DOC=OFF -DRAPIDJSON_BUILD_EXAMPLES=OFF -DRAPIDJSON_BUILD_TESTS=OFF; }
  [[ -d "$deps/include/glm" ]] || { clone https://github.com/g-truc/glm 1.0.1 glm
    cemu_dep glm . -DGLM_BUILD_TESTS=OFF -DGLM_BUILD_LIBRARY=OFF -DGLM_BUILD_INSTALL=ON; }
  [[ -f "$deps/lib/libzstd.a" ]] || { clone https://github.com/facebook/zstd v1.5.7 zstd
    cemu_dep zstd build/cmake -DZSTD_BUILD_SHARED=OFF -DZSTD_BUILD_STATIC=ON -DZSTD_BUILD_PROGRAMS=OFF -DZSTD_BUILD_TESTS=OFF; }
  [[ -f "$deps/lib/libpng.a" ]] || { clone https://github.com/pnggroup/libpng v1.6.51 libpng
    cemu_dep libpng . -DPNG_SHARED=OFF -DPNG_STATIC=ON -DPNG_TESTS=OFF -DPNG_TOOLS=OFF -DPNG_FRAMEWORK=OFF; }
  [[ -f "$deps/lib/libzip.a" ]] || { clone https://github.com/nih-at/libzip v1.11.4 libzip
    cemu_dep libzip . -DBUILD_TOOLS=OFF -DBUILD_REGRESS=OFF -DBUILD_OSSFUZZ=OFF -DBUILD_EXAMPLES=OFF -DBUILD_DOC=OFF \
      -DENABLE_BZIP2=OFF -DENABLE_LZMA=OFF -DENABLE_ZSTD=OFF -DENABLE_OPENSSL=OFF -DENABLE_GNUTLS=OFF -DENABLE_MBEDTLS=OFF \
      -DENABLE_COMMONCRYPTO=OFF -DENABLE_WINDOWS_CRYPTO=OFF; }
  [[ -f "$deps/lib/libglslang.a" ]] || { clone https://github.com/KhronosGroup/glslang 15.1.0 glslang
    cemu_dep glslang . -DENABLE_OPT=OFF -DGLSLANG_TESTS=OFF -DGLSLANG_ENABLE_INSTALL=ON -DENABLE_GLSLANG_BINARIES=OFF \
      -DENABLE_SPVREMAPPER=OFF; }
  # curl for the console's own HTTP library and Cemu's online parts, with every network protocol left out: requests fail
  # before anything is sent, so no game, update or account can reach Nintendo's servers or any other.
  [[ -f "$deps/lib/libcurl.a" ]] || { clone https://github.com/curl/curl curl-8_14_1 curl
    cemu_dep curl . -DBUILD_CURL_EXE=OFF -DBUILD_TESTING=OFF -DBUILD_EXAMPLES=OFF -DBUILD_LIBCURL_DOCS=OFF -DBUILD_MISC_DOCS=OFF \
      -DENABLE_CURL_MANUAL=OFF -DCURL_ENABLE_SSL=OFF -DCURL_USE_LIBPSL=OFF -DCURL_USE_LIBSSH2=OFF -DUSE_LIBIDN2=OFF \
      -DUSE_NGHTTP2=OFF -DCURL_BROTLI=OFF -DCURL_ZSTD=OFF -DCURL_DISABLE_HTTP=ON -DCURL_DISABLE_FTP=ON -DCURL_DISABLE_FILE=ON \
      -DCURL_DISABLE_DICT=ON -DCURL_DISABLE_GOPHER=ON -DCURL_DISABLE_IMAP=ON -DCURL_DISABLE_LDAP=ON -DCURL_DISABLE_LDAPS=ON \
      -DCURL_DISABLE_MQTT=ON -DCURL_DISABLE_POP3=ON -DCURL_DISABLE_RTSP=ON -DCURL_DISABLE_SMB=ON -DCURL_DISABLE_SMTP=ON \
      -DCURL_DISABLE_TELNET=ON -DCURL_DISABLE_TFTP=ON -DCURL_DISABLE_WEBSOCKETS=ON -DCURL_DISABLE_IPFS=ON; }
fi

if [[ $core == armsx2 ]]; then
  # The libraries ARMSX2 finds with find_package, at the tags its own Android script pins, static, from their source.
  # Not shaderc: that is only for its Vulkan renderer, which isn't built here.
  deps="$root/build/deps-armsx2"
  depsrc="$root/build/depsrc-armsx2"
  mkdir -p "$deps" "$depsrc"
  dep() { # <url> <tag> <folder> <cmake source subfolder> <cmake options...>
    local url=$1 tag=$2 name=$3 sub=$4; shift 4
    [[ -d "$depsrc/$name" ]] || git clone -q --depth 1 --branch "$tag" "$url" "$depsrc/$name"
    cmake -S "$depsrc/$name/$sub" -B "$depsrc/$name/b" -G Ninja -DCMAKE_BUILD_TYPE=Release -DCMAKE_POLICY_VERSION_MINIMUM=3.5 \
      -DCMAKE_TOOLCHAIN_FILE="$ANDROID_NDK_HOME/build/cmake/android.toolchain.cmake" -DANDROID_ABI=arm64-v8a \
      -DANDROID_PLATFORM=android-$api -DANDROID_STL=c++_static -DCMAKE_POSITION_INDEPENDENT_CODE=ON -DBUILD_SHARED_LIBS=OFF \
      -DCMAKE_INSTALL_PREFIX="$deps" -DCMAKE_PREFIX_PATH="$deps" -DCMAKE_FIND_ROOT_PATH="$deps" "$@" > /dev/null
    cmake --build "$depsrc/$name/b" -j "$jobs" > /dev/null
    cmake --install "$depsrc/$name/b" > /dev/null
    echo "Built $name $tag"
  }
  dep https://github.com/pnggroup/libpng v1.6.51 libpng . -DPNG_SHARED=OFF -DPNG_STATIC=ON -DPNG_TESTS=OFF -DPNG_TOOLS=OFF \
    -DPNG_FRAMEWORK=OFF
  dep https://github.com/libjpeg-turbo/libjpeg-turbo 3.1.4.1 libjpeg-turbo . -DENABLE_SHARED=OFF -DENABLE_STATIC=ON \
    -DWITH_TURBOJPEG=OFF
  dep https://github.com/facebook/zstd v1.5.7 zstd build/cmake -DZSTD_BUILD_SHARED=OFF -DZSTD_BUILD_STATIC=ON \
    -DZSTD_BUILD_PROGRAMS=OFF -DZSTD_BUILD_TESTS=OFF
  dep https://github.com/lz4/lz4 v1.10.0 lz4 build/cmake -DLZ4_BUILD_CLI=OFF -DLZ4_BUILD_LEGACY_LZ4C=OFF
  dep https://github.com/webmproject/libwebp v1.6.0 libwebp . -DWEBP_BUILD_ANIM_UTILS=OFF -DWEBP_BUILD_CWEBP=OFF \
    -DWEBP_BUILD_DWEBP=OFF -DWEBP_BUILD_GIF2WEBP=OFF -DWEBP_BUILD_IMG2WEBP=OFF -DWEBP_BUILD_VWEBP=OFF \
    -DWEBP_BUILD_WEBPINFO=OFF -DWEBP_BUILD_WEBPMUX=OFF -DWEBP_BUILD_EXTRAS=OFF
  # Picture and sound go out through libretro: SDL has no audio (on Android it links OpenSL ES) and no OpenGL ES (it
  # links GLES 1). Its video part stays, as SDL's Android glue needs it.
  dep https://github.com/libsdl-org/SDL release-3.2.26 sdl3 . -DSDL_SHARED=OFF -DSDL_STATIC=ON -DSDL_TESTS=OFF -DSDL_AUDIO=OFF \
    -DSDL_OPENGLES=OFF -DSDL_EXAMPLES=OFF
  dep https://github.com/freetype/freetype VER-2-14-1 freetype . -DFT_DISABLE_HARFBUZZ=ON -DFT_DISABLE_BROTLI=ON \
    -DFT_DISABLE_PNG=ON -DFT_DISABLE_ZLIB=ON -DFT_DISABLE_BZIP2=ON
  dep https://github.com/sammycage/plutovg v1.3.2 plutovg . -DPLUTOVG_BUILD_EXAMPLES=OFF
  dep https://github.com/sammycage/plutosvg v0.0.7 plutosvg . -DPLUTOSVG_ENABLE_FREETYPE=ON -DPLUTOSVG_BUILD_EXAMPLES=OFF
  dep https://github.com/curl/curl curl-8_11_1 curl . -DCURL_ENABLE_SSL=OFF -DBUILD_CURL_EXE=OFF -DCURL_DISABLE_LDAP=ON \
    -DCURL_DISABLE_LDAPS=ON -DCURL_USE_LIBPSL=OFF -DBUILD_TESTING=OFF -DBUILD_EXAMPLES=OFF
  dep https://github.com/the-tcpdump-group/libpcap libpcap-1.10.5 libpcap . -DDISABLE_DBUS=ON -DDISABLE_RDMA=ON \
    -DDISABLE_DAG=ON -DDISABLE_SEPTEL=ON -DDISABLE_SNF=ON -DDISABLE_TC=ON -DDISABLE_NETMAP=ON -DDISABLE_DPDK=ON \
    -DDISABLE_BLUETOOTH=ON -DDISABLE_LINUX_USBMON=ON -DBUILD_WITH_LIBNL=OFF -DENABLE_REMOTE=OFF
  # Its shaders and game list are compiled in from its source. So is patches.zip (the widescreen and no-interlacing
  # patches its options offer), which its CMake would otherwise download ready-made: here it is zipped flat, as PCSX2
  # reads it, from PCSX2's own patch collection at a fixed revision.
  patches="$root/build/src-pcsx2_patches"
  if [[ ! -d "$patches/.git" ]]; then git init -q "$patches"; git -C "$patches" remote add origin https://github.com/PCSX2/pcsx2_patches.git; fi
  git -C "$patches" fetch -q --depth=1 origin 835dc05900b9d2360eaccda5f7d75e94ed1241a3
  git -C "$patches" -c advice.detachedHead=false checkout -q --detach FETCH_HEAD
  python3 -c 'import os, sys, zipfile
folder = sys.argv[2]
names = sorted(n for n in os.listdir(folder) if n.endswith(".pnach"))
assert names, "no patches"
with zipfile.ZipFile(sys.argv[1], "w", zipfile.ZIP_DEFLATED) as out:
    for name in names: out.writestr(zipfile.ZipInfo(name), open(os.path.join(folder, name), "rb").read(), zipfile.ZIP_DEFLATED)
print(len(names), "patches")' "$work/patches.zip" "$patches/patches"
  args+=(-DARMSX2_PATCHES_ZIP="$work/patches.zip" -DARMSX2_PATCHES_ZIP_URL=none)
fi

if [[ $core == vita3k ]]; then
  # The libretro header the host is built with, for the core of ours the patch adds.
  cp "$root/app/src/main/cpp/libretro.h" "$src/vita3k/libretro/libretro.h"
  deps="$root/build/deps-vita3k"
  depsrc="$root/build/depsrc-vita3k"
  mkdir -p "$deps" "$depsrc"
  # OpenSSL, for the console's package and save encryption. Its LTS release, static, without its programs.
  if [[ ! -f "$deps/openssl/lib/libcrypto.a" ]]; then
    [[ -d "$depsrc/openssl" ]] || git clone -q --depth 1 --branch openssl-3.5.4 https://github.com/openssl/openssl "$depsrc/openssl"
    (cd "$depsrc/openssl" && PATH="$tools:$PATH" ANDROID_NDK_ROOT="$ANDROID_NDK_HOME" ./Configure android-arm64 \
      -D__ANDROID_API__=$api no-shared no-tests no-docs no-apps no-module --prefix="$deps/openssl" --libdir=lib > /dev/null \
      && PATH="$tools:$PATH" make -j"$jobs" build_libs > /dev/null && make install_dev > /dev/null)
    echo "Built OpenSSL 3.5.4"
  fi
  # FFmpeg at the version Vita3K's own builds use, with the same decoders and nothing else (its external/ffmpeg).
  if [[ ! -f "$deps/ffmpeg/lib/libavcodec.a" ]]; then
    [[ -d "$depsrc/ffmpeg" ]] || git clone -q --depth 1 --branch n7.1.1 https://github.com/FFmpeg/FFmpeg "$depsrc/ffmpeg"
    parts=(--enable-decoder={aac,aac_latm,atrac3,atrac3p,atrac9,mp3,pcm_s16le,pcm_s8,h264,mpeg4,mpeg2video,mjpeg,mjpegb}
      --enable-encoder={pcm_s16le,ffv1,mpeg4,mjpeg} --enable-muxer=avi
      --enable-demuxer={h264,m4v,mp3,mpegvideo,mpegps,mjpeg,mov,avi,aac,pmp,oma,pcm_s16le,pcm_s8,wav}
      --enable-parser={h264,mpeg4video,mpegaudio,mpegvideo,mjpeg,aac,aac_latm,hevc} --enable-protocol=file --enable-bsf=mjpeg2jpeg)
    # (the HEVC parser only because FFmpeg 7.1.1's H.264 SEI code needs its film grain part to link)
    (cd "$depsrc/ffmpeg" && ./configure --prefix="$deps/ffmpeg" --target-os=android --arch=aarch64 --enable-cross-compile \
      --cc="$tools/aarch64-linux-android$api-clang" --cxx="$tools/aarch64-linux-android$api-clang++" --ar="$tools/llvm-ar" \
      --nm="$tools/llvm-nm" --ranlib="$tools/llvm-ranlib" --strip="$tools/llvm-strip" --enable-pic --disable-doc \
      --enable-runtime-cpudetect --disable-autodetect --disable-shared --enable-static --disable-programs --disable-debug \
      --disable-everything "${parts[@]}" > /dev/null && make -j"$jobs" > /dev/null && make install > /dev/null \
      && cp "$src/external/ffmpeg/include/libavcodec/codec_internal.h" "$deps/ffmpeg/include/libavcodec/")
    # Vita3K calls a decoder directly, through the copy of this internal header its own FFmpeg builds carry
    echo "Built FFmpeg 7.1.1"
  fi
fi

built=
case "$build" in
  ndk)
    "$ANDROID_NDK_HOME/ndk-build" -C "$src/$dir/jni" -j"$jobs" APP_ABI=arm64-v8a APP_PLATFORM=android-$api \
      APP_STL=c++_static APP_LDFLAGS="$files" NDK_DEBUG=0 NDK_OUT="$work/obj" NDK_LIBS_OUT="$work/libs" ${args[@]+"${args[@]}"}
    built=$(find "$work/libs" -name '*.so' ! -name 'libc++*' | head -1)
    if [[ -n ${room:-} ]]; then
      # The rooms' copy: the same source and patches, with no fused arithmetic (its makefile asks for no fast-math on
      # 64-bit ARM; neither is allowed here). Played only in an online room (CoreChoice.forGame).
      "$ANDROID_NDK_HOME/ndk-build" -C "$src/$dir/jni" -j"$jobs" APP_ABI=arm64-v8a APP_PLATFORM=android-$api \
        APP_STL=c++_static APP_LDFLAGS="$files" APP_CFLAGS="-ffp-contract=off -fno-fast-math -fno-unsafe-math-optimizations" \
        NDK_DEBUG=0 NDK_OUT="$work/obj-online" NDK_LIBS_OUT="$work/libs-online" ${args[@]+"${args[@]}"}
      room=$(find "$work/libs-online" -name '*.so' ! -name 'libc++*' | head -1)
    fi ;;
  make)
    [[ -n $makefile ]] && args=(-f "$makefile" ${args[@]+"${args[@]}"})
    # The link settings ride with the compilers: LDFLAGS on make's command line would replace the makefile's own. So
    # does files.c, for the disc consoles built this way.
    make -C "$src/$dir" -j"$jobs" platform=unix ARCH=arm64 \
      CC="$tools/aarch64-linux-android$api-clang -Qunused-arguments ${cflags:-} $link $files" \
      CXX="$tools/aarch64-linux-android$api-clang++ -Qunused-arguments ${cflags:-} $link $files" \
      AR="$tools/llvm-ar" ${args[@]+"${args[@]}"}
    built=$(find "$src/$dir" -maxdepth 2 -name '*libretro*.so' | head -1) ;;
  cmake)
    # CFLAGS and CXXFLAGS come before the NDK's own flags, which they would replace as -D settings.
    env ${fp:+CFLAGS="$fp" CXXFLAGS="$fp"} cmake -S "$src/$dir" -B "$work" -G Ninja -DCMAKE_BUILD_TYPE=Release -DCMAKE_POLICY_VERSION_MINIMUM=3.5 \
      -DCMAKE_TOOLCHAIN_FILE="$ANDROID_NDK_HOME/build/cmake/android.toolchain.cmake" \
      -DANDROID_ABI=arm64-v8a -DANDROID_PLATFORM=android-$api -DANDROID_STL=c++_static \
      -DCMAKE_SHARED_LINKER_FLAGS="$link $files" -DCMAKE_MODULE_LINKER_FLAGS="$link $files" ${args[@]+"${args[@]}"}
    cmake --build "$work" --target "${target:-${core}_libretro}" -j "$jobs" -- -k 0 # every error at once
    built=$(find "$work" "$src" -name '*libretro*.so' | head -1) ;;
esac
[[ -n "$built" ]] || { echo "error: no library was built for $core" >&2; exit 1; }
library="$out/lib${core}_libretro.so"
"$tools/llvm-strip" --strip-unneeded -o "$library" "$built"
libraries=("$library")
if [[ -n ${room:-} ]]; then
  [[ -f $room ]] || { echo "error: no rooms' copy was built for $core" >&2; exit 1; }
  "$tools/llvm-strip" --strip-unneeded -o "$out/lib${core}_online_libretro.so" "$room"
  libraries+=("$out/lib${core}_online_libretro.so")
fi
for candidate in $license LICENSE LICENSE.md LICENSE.MD LICENSE.txt LICENCE.txt COPYING License.txt licence.txt UNLICENSE; do
  if [[ -f "$src/$candidate" ]]; then cp "$src/$candidate" "$out/${core}_libretro.LICENSE.txt"; break; fi
done
[[ -f "$out/${core}_libretro.LICENSE.txt" ]] || { echo "error: no licence found for $core" >&2; exit 1; }
echo "$url/tree/$rev" > "$out/${core}_libretro.SOURCE.txt"
if [[ $core == ppsspp ]]; then
  # What it reads while running, all from its source: the host puts this in <system folder>/PPSSPP. The fonts are PPSSPP's
  # own free ones, not Sony's, and the two lists name community servers (they are read here, never downloaded).
  (cd "$src/assets" && python3 -c 'import os, sys, zipfile
with zipfile.ZipFile(sys.argv[1], "w", zipfile.ZIP_DEFLATED) as out:
    for top in sys.argv[2:]:
        files = [top] if os.path.isfile(top) else sorted(os.path.join(d, f) for d, _, fs in os.walk(top) for f in fs)
        assert files, top + " is missing"
        for name in files: out.writestr(zipfile.ZipInfo(name), open(name, "rb").read(), zipfile.ZIP_DEFLATED)
' "$out/ppsspp_assets.zip" compat.ini flash0 ppge_atlas.meta ppge_atlas.zim font_atlas.meta font_atlas.zim \
    asciifont_atlas.meta asciifont_atlas.zim langregion.ini lang/en_US.ini adhoc-servers.json infra-dns.json)
  cat "$src/ext/ffmpeg/COPYING.LGPLv2.1" > "$out/ppsspp_ffmpeg.LICENSE.txt"
fi
if [[ $core == vita3k ]]; then
  # What it reads while running, all from its source: the host puts this in <system folder>/Vita3K. Its OpenGL shaders
  # and the trophy icons; the console's own fonts and firmware are the player's.
  (cd "$src/vita3k" && python3 -c 'import os, sys, zipfile
with zipfile.ZipFile(sys.argv[1], "w", zipfile.ZIP_DEFLATED) as out:
    for top in sys.argv[2:]:
        files = sorted(os.path.join(d, f) for d, _, fs in os.walk(top) for f in fs if "/vulkan" not in d)
        assert files, top + " is missing"
        for name in files: out.writestr(zipfile.ZipInfo(name), open(name, "rb").read(), zipfile.ZIP_DEFLATED)
' "$out/vita3k_assets.zip" shaders-builtin icons)
  echo "Made vita3k_assets.zip"
  cp "$depsrc/ffmpeg/COPYING.LGPLv2.1" "$out/vita3k_ffmpeg.LICENSE.txt"
  cp "$depsrc/openssl/LICENSE.txt" "$out/vita3k_openssl.LICENSE.txt"
fi
if [[ $core == hakux ]]; then
  # Its LICENSE is a summary: the GPL's text (COPYING) and the licences of its parts and libraries (FEX, its CPU, among
  # them) follow it in the one file.
  { cat "$src/LICENSE"; for f in "$src/COPYING" "$src"/licenses/*; do printf '\n\n==== %s ====\n\n' "${f#$src/}"; cat "$f"; done; } \
    > "$out/hakux_libretro.LICENSE.txt"
fi
if [[ $core == bluemsx ]]; then
  # Its support files, as the iPhone and the PC ship them (the PC's cores/bluemsx-assets.sh): the media databases, C-BIOS
  # (a free MSX BIOS, BSD 2-clause, cbios.txt) for its MSX, MSX2 and MSX2+ machines, and its "MSX2+" machine trimmed to
  # the three ROMs a player adds in System files. None of the proprietary ROMs in its tree. The host unpacks it into
  # Engines/bluemsx, and gives blueMSX Engines as its system folder.
  from="$src/system/bluemsx"; stage="$root/build/bluemsx-assets"; to="$stage/bluemsx"
  rm -rf "$stage"; mkdir -p "$to/Databases" "$to/Machines/MSX2+"
  cp "$from"/Databases/*.xml "$to/Databases/"
  for machine in "MSX - C-BIOS" "MSX2 - C-BIOS" "MSX2+ - C-BIOS"; do
    mkdir -p "$to/Machines/$machine"
    cp "$from/Machines/$machine/config.ini" "$from/Machines/$machine/cbios.txt" "$from/Machines/$machine"/cbios_*.rom "$to/Machines/$machine/"
    if grep -E '\.rom"' "$to/Machines/$machine/config.ini" | grep -v '/cbios_'; then echo "error: $machine opens a ROM that isn't C-BIOS's" >&2; exit 1; fi
  done
  grep -v -E 'Shared Roms/(KANJI|MOONSOUND|MSX2PMUS|MSXKANJI|XBASIC2)\.rom' "$from/Machines/MSX2+/config.ini" > "$to/Machines/MSX2+/config.ini"
  for rom in MSX2P MSX2PEXT PANASONICDISK; do
    grep -q "Shared Roms/$rom.rom" "$to/Machines/MSX2+/config.ini" || { echo "error: the MSX2+ machine doesn't open $rom.rom" >&2; exit 1; }
  done
  [[ $(grep -c 'Shared Roms/' "$to/Machines/MSX2+/config.ini") == 3 ]] || { echo "error: the MSX2+ machine opens other ROMs" >&2; exit 1; }
  (cd "$to" && python3 -c 'import os, sys, zipfile
with zipfile.ZipFile(sys.argv[1], "w", zipfile.ZIP_DEFLATED) as out:
    for name in sorted(os.path.relpath(os.path.join(d, f)) for d, _, fs in os.walk(".") for f in fs):
        out.writestr(zipfile.ZipInfo(name), open(name, "rb").read(), zipfile.ZIP_DEFLATED)
' "$out/bluemsx_assets.zip")
  echo "Made bluemsx_assets.zip"
fi
if [[ $core == cemu ]]; then
  # What it reads while running, all from its source: the host puts this in <system folder>/Cemu. Its game profiles and
  # its shared fonts (Noto Sans, SIL Open Font License, renamed as the console's). Not its translations.
  (cd "$src/bin" && python3 -c 'import os, sys, zipfile
with zipfile.ZipFile(sys.argv[1], "w", zipfile.ZIP_DEFLATED) as out:
    for top in sys.argv[2:]:
        files = sorted(os.path.join(d, f) for d, _, fs in os.walk(top) for f in fs)
        assert files, top + " is missing"
        for name in files: out.writestr(zipfile.ZipInfo(name), open(name, "rb").read(), zipfile.ZIP_DEFLATED)
' "$out/cemu_assets.zip" gameProfiles resources/sharedFonts)
  echo "Made cemu_assets.zip"
  # The licences of what is built into the core, beside Cemu's own: cemu_<part>.LICENSE.txt.
  licence() { # <part> <candidate files...>: the first that exists
    local part=$1; shift
    for candidate in "$@"; do
      if [[ -f "$candidate" ]]; then cp "$candidate" "$out/cemu_$part.LICENSE.txt"; return; fi
    done
    echo "error: no licence found for $part" >&2; exit 1
  }
  licence openssl "$depsrc/openssl/LICENSE.txt"
  licence boost "$depsrc/boost/LICENSE_1_0.txt"
  licence fmt "$depsrc/fmt/LICENSE" "$depsrc/fmt/LICENSE.rst"
  licence pugixml "$depsrc/pugixml/LICENSE.md"
  licence rapidjson "$depsrc/rapidjson/license.txt"
  licence glm "$depsrc/glm/copying.txt"
  licence zstd "$depsrc/zstd/LICENSE"
  licence libpng "$depsrc/libpng/LICENSE"
  licence libzip "$depsrc/libzip/LICENSE"
  licence glslang "$depsrc/glslang/LICENSE.txt"
  licence curl "$depsrc/curl/COPYING"
  licence ih264d "$src/dependencies/ih264d/NOTICE"
  licence zarchive "$src/dependencies/ZArchive/LICENSE"
  licence imgui "$src/dependencies/imgui/LICENSE.txt"
  # Vulkan-Headers: its statement, then the two licences it names (its LICENSES folder).
  cat "$src/dependencies/Vulkan-Headers/LICENSE.md" "$src/dependencies/Vulkan-Headers/LICENSES/Apache-2.0.txt" \
    "$src/dependencies/Vulkan-Headers/LICENSES/MIT.txt" > "$out/cemu_vulkan_headers.LICENSE.txt"
  licence libadrenotools "$src/dependencies/libadrenotools/LICENSE"
  licence xbyak_aarch64 "$src/dependencies/xbyak_aarch64/LICENSE"
  # stb_image keeps its licence at the end of the header itself.
  sed -n '/^This software is available under 2 licenses/,$p' "$src/dependencies/stb/include/stb_image.h" > "$out/cemu_stb.LICENSE.txt"
  [[ -s "$out/cemu_stb.LICENSE.txt" ]] || { echo "error: no licence found for stb" >&2; exit 1; }
fi
if [[ $core == dolphin ]]; then
  # The same files the iPhone app carries, all from its source: the host puts this in <system folder>/dolphin-emu.
  (cd "$src/Data" && zip -qr "$out/dolphin_assets.zip" $(for item in GameSettings GC Wii Shaders Maps Load codehandler.bin \
    totaldb.dsy wiitdb-en.txt; do [[ -e "Sys/$item" ]] && echo "Sys/$item"; done))
  cp "$src/Externals/licenses.md" "$out/dolphin_parts.LICENSE.txt"
fi

# The library must be arm64, export the libretro calls, and need nothing but Android's own libraries.
for library in "${libraries[@]}"; do
"$tools/llvm-readelf" -h "$library" | grep AArch64 > /dev/null # all of it read: grep -q can close the pipe early
"$tools/llvm-nm" -D --defined-only "$library" | grep ' retro_run$' > /dev/null
needed=$("$tools/llvm-readelf" -d "$library" | sed -n 's/.*(NEEDED).*\[\(.*\)\]/\1/p')
echo "Needs: $needed"
for lib in $needed; do
  case $lib in libc.so|libm.so|libdl.so|liblog.so|libandroid.so|libz.so|libEGL.so|libGLESv3.so|libGLESv2.so|libOpenSLES.so) ;;
    *) echo "error: needs $lib" >&2; exit 1 ;; esac
done
done
case $core in mupen64plus_next|mednafen_saturn|dolphin)
  # Online rooms' cores: how many fused multiply-adds are left (the ones the source asks for itself, like Dolphin's
  # std::fma), for docs/online-cores.md's "Fractions".
  for library in "${libraries[@]}"; do
    echo "$(basename "$library"): $("$tools/llvm-objdump" -d --no-show-raw-insn "$library" | grep -cE '\b(fmadd|fmsub|fnmadd|fnmsub|fmla|fmls)\b' || true) fused multiply-adds"
  done ;;
esac
# The rooms' clock and seed (mupen64plus_next-0003) are in both Nintendo 64 copies.
if [[ $core == mupen64plus_next ]]; then
  for library in "${libraries[@]}"; do
    grep -q kestrel_seed "$library" && grep -q kestrel_rtc "$library" || { echo "error: $library has no room clock" >&2; exit 1; }
  done
fi
ls -la "$out"
