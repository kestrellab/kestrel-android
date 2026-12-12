# Kestrel Lab for Android

Kotlin and Jetpack Compose over a C++ libretro host. `docs/PLAN.md` says what exists and what comes next.

## Rules

- Free: never charges, no tip jar, no ads. GPL-3.0. The source stays public, with the licence and the credits to Texel
  and to every core.
- Never supply, download or help obtain games, BIOS, firmware or keys, and build nothing that fetches them. Cores that
  need system files use the player's own.
- Never connect to Nintendo's or Sony's servers. Community servers are fine.
- The Kestrel name and icon only. Texel's logo is proprietary, and its theme and icon names are not used.
- Every core is built from upstream source at a pinned revision with our patches: no prebuilt third-party binaries. The
  iPhone's revisions, unless there is a reason not to: online play and sync depend on matching versions.
- A change for one core must not slow another.
- No secrets in the repository. The signing key and any service login are GitHub secrets. Every build is signed with the
  same key.
- The owner's games and data folders are read only. Tests use only programs we wrote (`tools/make_test_roms.py`).
- The iPhone and Windows folders are read only: other sessions work there.
- Compile in GitHub Actions. Don't install SDKs on the owner's PC without asking.
- Commits end with the Co-Authored-By line; no model names anywhere in the repository.

## Where things are

- `cores/build-core.sh`, `cores/patches`: the cores. `.github/workflows/build.yml`: cores, app, self-test.
- `app/src/main/cpp/host.cpp`: the libretro host: one game, its thread, its picture (GLES 3) and sound (AAudio).
- `emulation/`: `Session` is the game being played, `SaveStates` its files, `Pads` controllers and touch, `Native` the
  host's door.
- `library/`: the games, where they are, their covers. `ui/`: the screens, each named for what it shows.
- `src/debug/.../SelfTest.kt`: the whole app driven on the CI's emulator; `tools/selftest.sh` takes the pictures.

## Habits

- Every screen works by touch and by controller, upright and sideways, on a phone and a tablet.
- What moves is moved in placement or drawing, not by composing again. Covers are decoded once, off the main thread.
- Say plainly what was tested and what wasn't. The CI's emulator translates ARM code: it shows that things work, not how
  fast they are on a real device.
