# Kestrel Lab for Android

Your own games from classic consoles, in one library. Free, with no ads.

This version plays NES, Super NES, Genesis, Game Boy, Game Boy Color and Game Boy Advance on 64-bit ARM devices with
Android 10 or newer. More consoles are on the way: see [docs/PLAN.md](docs/PLAN.md).

Kestrel Lab comes with no games and doesn't help find any. Use the ones you own: choose the folder they are in, and they
stay where they are.

## Building

GitHub Actions builds everything (`.github/workflows/build.yml`): each core from its published source at a fixed
revision (`cores/build-core.sh`), then the app, then a self-test on an emulated tablet and phone.

## Licence

GPL-3.0 (see [LICENSE](LICENSE)). The credits are in [NOTICE](NOTICE).
