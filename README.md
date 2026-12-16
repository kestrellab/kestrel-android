# Kestrel Lab for Android

Your own games from classic consoles, in one library. Free, with no ads.

This version plays 47 consoles, from the Channel F to the Dreamcast and Nintendo DS, on 64-bit ARM devices with Android 10 or newer.
A few need a file from your own console. More consoles are on the way: see [docs/PLAN.md](docs/PLAN.md).

Kestrel Lab comes with no games and doesn't help find any. Use the ones you own: choose the folder they are in, and they
stay where they are.

## Installing

Download [KestrelLab.apk](https://github.com/kestrellab/kestrel-android/releases/latest/download/KestrelLab.apk) on the
phone or tablet and open it. If Android asks, allow your browser to install apps. A newer one installs over it and keeps
your games and saves.

## Building

GitHub Actions builds everything (`.github/workflows/build.yml`): each core from its published source at a fixed
revision (`cores/build-core.sh`, `cores/build-more.sh`), then the app, then a self-test on an emulated tablet and phone.

## Licence

GPL-3.0 (see [LICENSE](LICENSE)). The credits are in [NOTICE](NOTICE).

The Pokémon companion core for Game Boy, Game Boy Color and GBA Pokémon games: Based on PokeDaisy by Lidor Itzhari - https://pokedaisy.com
