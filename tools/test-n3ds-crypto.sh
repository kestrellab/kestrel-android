#!/usr/bin/env bash
# The 3DS decryption library's tests on Linux (the CI's unit-test job), with the same sources and CommonCrypto stand-in
# the app builds: the stand-in against published AES and SHA-256 test vectors, then the library's own test, which makes
# synthetic games with made-up keys, encrypts them, decrypts them and compares every byte. No real key is used anywhere.
set -euo pipefail
here=$(cd "$(dirname "$0")/.." && pwd)
lib="$here/app/src/main/cpp/n3ds-crypto"
out=${1:-$(mktemp -d)}
mkdir -p "$out"
flags=(-std=gnu11 -O1 -g -Wall -D_FILE_OFFSET_BITS=64 -fsanitize=address,undefined -I"$lib/port" -I"$lib")
sources=("$lib/n3c_common.c" "$lib/n3c_ncch.c" "$lib/n3c_inplace.c" "$lib/n3c_cia.c" "$lib/port/kestrel_cc.c")
cc "${flags[@]}" -o "$out/test_kestrel_cc" "$lib/test/test_kestrel_cc.c" "$lib/port/kestrel_cc.c" -lpthread
"$out/test_kestrel_cc"
cc "${flags[@]}" -o "$out/test_n3ds_crypto" "$lib/test/test_n3ds_crypto.c" "$lib/test/n3ds_fixture.c" "${sources[@]}" -lpthread
"$out/test_n3ds_crypto" "$out/work"
