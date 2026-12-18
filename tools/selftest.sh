#!/usr/bin/env bash
# Runs the debug build's self-test on a connected emulator and keeps a picture of every screen it stops at.
# Usage: tools/selftest.sh <debug.apk> <output folder>
set -u
apk=$1; out=$2; package=com.samgoldsteinm.kestrellab.debug
mkdir -p "$out"
# The emulator can die under us: no command waits for it longer than this.
device() { timeout 30 adb "$@" < /dev/null; }

device shell getprop ro.product.cpu.abilist
timeout 120 adb install -r --abi arm64-v8a "$apk" || timeout 120 adb install -r "$apk" || exit 1
device shell settings put global window_animation_scale 0
# The QR scanner (controllers part) asks for the camera; a player answers Android's box, the test can't.
device shell pm grant $package android.permission.CAMERA || true
# The emulator's own launcher stalls now and then; its box would cover the pictures.
device shell settings put global hide_error_dialogs 1
device shell cmd uimode night yes # the setting is read when the configuration changes
device shell pm disable-user --user 0 com.google.android.apps.nexuslauncher
device shell am force-stop com.google.android.apps.nexuslauncher
device shell settings put secure immersive_mode_confirmations confirmed
# A tablet turned upright for a game shows Android's letterbox tip over it the first time; the pictures need the game.
device shell wm set-letterbox-style --isEducationEnabled false || true

run() { # <what> <seconds>
    device logcat -c
    device shell am force-stop $package
    device shell am start -n $package/com.samgoldsteinm.kestrellab.MainActivity --es selftest "$1"
    timeout "$2" adb logcat > "$out/$1-full-log.txt" &
    local log=$! taken=0 sized=0 fonted=0 animated=0 end=$((SECONDS + $2)) began=$SECONDS
    while [ $SECONDS -lt $end ]; do
        sed -n 's/.*KESTREL_TEST: //p' "$out/$1-full-log.txt" | tr -d '\r' > "$out/$1.txt"
        while read -r name; do
            # A system "isn't responding" box, which the emulator shows now and then, would cover the picture and hold it still.
            if device shell dumpsys window windows 2>/dev/null | grep -q 'Application Not Responding'; then
                device shell am broadcast -a android.intent.action.CLOSE_SYSTEM_DIALOGS > /dev/null; sleep 2
            fi
            device exec-out screencap -p > "$out/$name.png"
            taken=$((taken + 1))
        done < <(grep '^SHOT' "$out/$1.txt" | tail -n +$((taken + 1)) | cut -d' ' -f2)
        # A window of another size, as a Chromebook's window is made smaller or upright: "SIZE 1280x800", or "SIZE reset".
        while read -r size; do
            device shell wm size "$size"; sized=$((sized + 1))
        done < <(grep '^SIZE' "$out/$1.txt" | tail -n +$((sized + 1)) | cut -d' ' -f2)
        # Android's font size, as a player who wants large text sets it: "FONT 1.5", "FONT 1.0".
        while read -r scale; do
            device shell settings put system font_scale "$scale"; fonted=$((fonted + 1))
        done < <(grep '^FONT' "$out/$1.txt" | tail -n +$((fonted + 1)) | cut -d' ' -f2)
        # Android's Remove animations, off ("ANIM 1") and on again ("ANIM 0"): its animator scale.
        while read -r scale; do
            device shell settings put global animator_duration_scale "$scale"; animated=$((animated + 1))
        done < <(grep '^ANIM' "$out/$1.txt" | tail -n +$((animated + 1)) | cut -d' ' -f2)
        grep -q '^DONE' "$out/$1.txt" && break
        if [ "$(device get-state 2>/dev/null)" != device ]; then
            echo "FAIL the emulator itself stopped" >> "$out/$1.txt"
            break
        fi
        # End game on a game that stopped responding starts the app again by itself: a moment without it is not a stop.
        if [ $SECONDS -ge $((began + 30)) ] && ! device shell pidof $package > /dev/null && { sleep 5; ! device shell pidof $package > /dev/null; }; then
            # The emulator's own graphics can hang (Android says "Indicates GPU hang"), taking the app with it: once per part,
            # that is the CI's emulator, not the app, and the part is run again from the start.
            if [ -z "${again:-}" ] && grep -q 'Indicates GPU hang' "$out/$1-full-log.txt"; then
                echo "HANG the emulator's graphics hung; this part runs again" >> "$out/$1.txt"
                hung=1
            else
                echo "FAIL the app stopped" >> "$out/$1.txt"
            fi
            # The whole crash report: with ARM code translated, it may name the guest's own address too.
            sleep 3; timeout 30 adb root > /dev/null 2>&1; sleep 2
            timeout 60 adb pull /data/tombstones "$out/tombstones-$1" > /dev/null 2>&1 || true
            break
        fi
        sleep 0.5
    done
    # A part that ran out of time passed what it got to, and nothing after that was checked.
    grep -q '^DONE\|^FAIL the app stopped\|^FAIL the emulator itself\|^HANG' "$out/$1.txt" || echo "FAIL this part ran out of time ($2 seconds)" >> "$out/$1.txt"
    kill $log 2>/dev/null
    cat "$out/$1.txt"
    free -m; sudo dmesg 2>/dev/null | grep -iE "killed|segfault|trap" | tail -5
    if [ "${hung:-}" = 1 ] && [ -z "${again:-}" ]; then
        hung=; again=1
        mv "$out/$1-full-log.txt" "$out/$1-hung-full-log.txt"; mv "$out/$1.txt" "$out/$1-hung.txt"
        run "$@"
        again=
    fi
}

# One part only, or several with commas, each in a fresh start of the app, for a quick look (the workflow's "only" input).
take_dumps() { timeout 60 adb pull /sdcard/Android/data/$package/files/netdump "$out/netdump" > /dev/null 2>&1 || true; }
if [ -n "${ONLY:-}" ]; then
    for part in ${ONLY//,/ }; do
        # The phone part on a phone's screen, and the main part with its whole time, as in a whole run.
        [ "$part" = phone ] && { device shell wm size 1080x2340; device shell wm density 420; sleep 4; }
        # A TV's screen: 1920x1080 sideways at a TV's density; driven by a remote's keys only (SelfTest.tv).
        [ "$part" = tv ] && { device shell wm size 1920x1080; device shell wm density 320; sleep 4; }
        run "$part" $([ "$part" = all ] && echo 4800 || echo 1200)
        [ "$part" = tv ] && { device shell wm size reset; device shell wm density reset; sleep 2; }
    done
    take_dumps
    # A GameCube match boot after an early close (quick-close) beside a cold one (netplay-large): the same memory at every check.
    if [ -s "$out/quick-close.txt" ] && [ -s "$out/netplay-large.txt" ]; then
        cold=$(sed -n 's/^NET gamecube \([0-9][0-9]*\) [0-9a-f-]* \([0-9a-f-]*\)$/\1 \2/p' "$out/netplay-large.txt")
        late=$(sed -n 's/^AFTER-CLOSE gamecube \([0-9][0-9]*\) \([0-9a-f-]*\)$/\1 \2/p' "$out/quick-close.txt")
        if [ -n "$cold" ] && [ "$cold" = "$late" ]; then
            echo "SAME a GameCube match boot after an early close and a cold boot: $(echo "$cold" | wc -l) memory checks"
        else
            echo "FAIL a GameCube match boot after an early close differs from a cold boot"; diff <(echo "$cold") <(echo "$late") | head -6
        fi
    fi
    # Every part asked for has to finish, with nothing wrong.
    bad=0
    for part in ${ONLY//,/ }; do grep -q '^DONE 0' "$out/$part.txt" || { echo "NOT PASSED $part"; bad=1; }; done
    exit $bad
fi
run all 4800
# Timeline, cheats, the shortcuts, Pass Player 1, save export, discs, layouts, profiles and a game that stops responding.
run features 900
# The Mii Channel button, game menus, seats, a game page's Achievements, Add BIOS… and Controls, touch as Player 1, CHD discs.
run finishing 600
# The home computers and the PC-FX: found, played where their ROMs are built in, and saying what they need where not.
run computers 600
# The experimental consoles' emulators: each is in the app, opens, and says plainly what this emulator lacks for it.
run experimental 300
# Menu sounds, Remove animations, what TalkBack is told, and the pause card with large text.
run access 600
# The touch-control editor: tour, drag, size, a combo, lock, this game's own layout, a controller, Reset.
run touch-editor 600
# Controllers: the QR code, a phone controller's motion and aim, the Wii's MotionPlus and motion, the 3D mapping.
run controllers 900
# Imported controller skins, our own (tools/make_test_skin.py): upright, sideways, the DS's two screens.
run skins 600
# Console save folders and memory cards through Cloud Sync to a Dropbox stand-in, and games from anywhere in Google Drive.
run sync 600
# The online test's recordings: lines starting NET, for docs/online-cores.md.
run netplay 1200
take_dumps
# Nintendo 64 and GameCube, in a fresh start of the app.
run netplay-large 1200
take_dumps
# The Game Boy link cable through the real lobby, and on PokeDaisy's core.
run link 600
# The same library on an upright phone.
device shell wm size 1080x2340; device shell wm density 420; sleep 4
run phone 600
grep -q '^DONE 0' "$out/all.txt" && grep -q '^DONE 0' "$out/features.txt" && grep -q '^DONE 0' "$out/finishing.txt" && grep -q '^DONE 0' "$out/computers.txt" && grep -q '^DONE 0' "$out/experimental.txt" && grep -q '^DONE 0' "$out/access.txt" && grep -q '^DONE 0' "$out/touch-editor.txt" && grep -q '^DONE 0' "$out/sync.txt" && grep -q '^DONE 0' "$out/controllers.txt" && grep -q '^DONE 0' "$out/phone.txt"
