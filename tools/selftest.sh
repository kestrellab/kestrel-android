#!/usr/bin/env bash
# Runs the debug build's self-test on a connected emulator and keeps a picture of every screen it stops at.
# Usage: tools/selftest.sh <debug.apk> <output folder>
set -u
apk=$1; out=$2; package=com.samgoldsteinm.kestrellab.debug
mkdir -p "$out"
adb shell getprop ro.product.cpu.abilist
adb install -r --abi arm64-v8a "$apk" || adb install -r "$apk" || exit 1
adb shell settings put global window_animation_scale 0
# The emulator's own launcher stalls now and then; its box would cover the pictures.
adb shell settings put global hide_error_dialogs 1
adb shell settings put secure immersive_mode_confirmations confirmed

run() { # <what> <seconds>
    adb logcat -c
    adb shell am force-stop $package
    adb shell am start -n $package/com.samgoldsteinm.kestrellab.MainActivity --es selftest "$1"
    timeout "$2" adb logcat -v raw -s KESTREL_TEST:I > "$out/$1.txt" &
    local log=$! taken=0 end=$((SECONDS + $2)) began=$SECONDS
    while [ $SECONDS -lt $end ]; do
        while read -r name; do
            adb exec-out screencap -p < /dev/null > "$out/$name.png"
            taken=$((taken + 1))
        done < <(grep '^SHOT' "$out/$1.txt" 2>/dev/null | tail -n +$((taken + 1)) | cut -d' ' -f2)
        grep -q '^DONE' "$out/$1.txt" && break
        [ $SECONDS -lt $((began + 30)) ] || adb shell pidof $package > /dev/null < /dev/null || { echo "FAIL the app stopped" >> "$out/$1.txt"; break; }
        sleep 0.5
    done
    kill $log 2>/dev/null
    adb logcat -d > "$out/$1-full-log.txt"
    cat "$out/$1.txt"
}

run all 420
# The same library on an upright phone.
adb shell wm size 1080x2340; adb shell wm density 420; sleep 4
run phone 150
grep -q '^DONE 0' "$out/all.txt" && grep -q '^DONE 0' "$out/phone.txt"
