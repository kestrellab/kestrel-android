# Kestrel Lab for Android: plan

The iPhone app (branch `exp/reskin`) is the specification: the same screens, words, colours, sizes and timings. The
Windows app shows how each was ported before. This file says what there is, what changes on Android, what can't be done,
and how far the work is. It is kept up to date with each build.

## Where it stands

| Step | What | State |
| --- | --- | --- |
| 1 | This plan, the rules (CLAUDE.md), cores built in CI | Done |
| 2 | First APK: home screen, games from a folder, touch buttons, controllers, save states, six consoles with sound | Written. The self-test starts, saves and continues a game on each console. Not yet tried on a real device or with a real controller |
| 3 | The rest of the design | Home layouts, tiles, themes, icons, game page, settings written; list below |
| 4 | More consoles | Written: 37 more that need no graphics chip or disc, among them Master System, PC Engine, Atari 2600 to Jaguar, Neo Geo, WonderSwan, Virtual Boy, DS and the fantasy consoles. PlayStation, Nintendo 64, Saturn, Dreamcast and PSP are written: cores/files.c lets an emulator read a disc in the player's folder without a copy, the host gives 3D emulators an OpenGL ES context of their own, and their resolution can be chosen. None has been played on a real device. Discs on several .cue files are listed one by one; changing disc mid-game is to do. GameCube, Wii and 3DS are written. So is PlayStation 2 (ARMSX2): the self-test runs it with a startup program of our own, so a real game with a real BIOS has not been tried, nor its speed. To do for it: more than one disc, an old save's memory cards from the iPhone, texture packs. Neo Geo and Game & Watch have no test program of ours |
| 5 | Extras | Fast-forward written; the rest not started |
| 6 | The heaviest consoles, original Xbox first | Not started. They go inside the main app, not as add-ons. Check each licence against GPL-3.0 before building |

## The iPhone's features

### Library and look

| iPhone | Android |
| --- | --- |
| Home: Jump back in (Spotlight, Book stacks, Cinema, Spines), console chips, grid | Written |
| Tile styles (5), colour themes, app icons, Home design with a live preview | Written. Icons are activity aliases; some launchers take a moment to follow |
| Console grid, with its own choice for touch and controller | Written. Hold A options and menu sounds: to do |
| Menu music | Written: `music/`, the iPhone's seven tracks made by the app, or the player's songs |
| Game page | Cover, facts, saves, rename, remove. To do: wide art, notes, cheats, per-game settings, compatibility |
| Box art by name | libretro-thumbnails, written. SteamGridDB and ScreenScraper need logins, kept in GitHub secrets: to do |
| Collections, genres, release years | To do |
| Adding games | Android's folder picker. Games stay where they are and are read in place. Zip: written. 7z: to do |
| What's new, tips, welcome pages, help and feedback, 9 languages | To do |

### Playing

| iPhone | Android |
| --- | --- |
| Pause card | Sound, save, load, saves, speed, restart, exit and a few settings written. The rest comes with each feature |
| Touch buttons, skins, moving buttons | One built-in set with size and opacity. Editing and skins: to do |
| Controllers, remapping, several players | Standard Android controllers, with mappings for a console or a game, rumble and held touch buttons |
| Save states, resume | Written. Each records its core; another core refuses it with a sentence |
| Run-ahead, screen effects, sound delay, language, per-game settings, clock, frame rate | Written. To do: the effects' live preview in Settings, and the offer to turn one off when a game slows |
| Rewind and its timeline | Written: the moments are kept in the host, `ui/Rewind.kt` shows them |
| Cheats, picture adjust, core options | To do (step 5) |
| Save backup and import | Written: `library/SaveFiles.kt`. A backup has the iPhone's layout; save states are only for this app |
| Settings still to port | Welcome and what's new, Kestrel Labs |
| Core choice per console and game | To do, after the first core of each console |
| RetroAchievements | To do: rcheevos at the iPhone's revision |
| Picture in Picture, playing on a TV | Android's own picture-in-picture and second display: to do |
| Game translation | To do: needs an on-device text reader with a free licence |
| Online play by room code | Written: `netplay/` (the iPhone session's), `emulation/OnlinePlay.kt`, `ui/Online.kt`; docs/netplay.md is the design. The owner has played Super Mario Bros. online with it; other games and consoles are not yet tried on real devices |
| Covers from SteamGridDB, and a search by name | Written: after the box art collection. Needs the STEAMGRIDDB_KEY secret |
| Room codes for every console the iPhone plays online, between Android, iPhone and PC | To do, after PS2; the owner asked for it on 2026-12-12. Missing: PlayStation, Nintendo 64, GameCube, Saturn, Sega CD, Neo Geo, Neo Geo CD, ColecoVision, Intellivision, Atari 2600, Atari 5200, and MSX and Arcade, which Android has no emulator for yet. First the shared design in docs/netplay.md: which core, revision, patches and options each console uses on all three, big states, the host's memory card, and few resends, because the relay's monthly allowance is shared by every player |
| Phones as controllers: the rest of what the iPhone has | To do: a button to remove one connected phone, and this app as the controller for a Kestrel Lab on an iPhone, PC or Android (for a PC or Android, a phone's browser does that today, without motion; an iPhone takes only the app). Protocol: the Windows app's docs/phone-pad.md |
| Game manuals, with a search online | Written: the player's own PDF, CBZ or pictures, and ScreenScraper, with the SCREENSCRAPER_DEV_ID and SCREENSCRAPER_DEV_PASSWORD secrets and, if they like, the player's own login |
| DS and Wii online through community servers | To do |
| From Texel 1.0.6 and 1.0.7 (the owner, 2026-12-13: add them all but the translations) | After MSX online, in this order: touch-button colours and the three new screen effects (Game Boy green, soft LCD, arcade CRT); 3DS tilt (the host's sensor interface); the controller's buttons sheet; problem reports by email, also after a crash; help articles; Wii, PSP, Vita and Wii U save export and import (the iPhone's zip); a second display; RetroAchievements (rcheevos v12.5.0, as on the iPhone and the PC). No Ideas screen (the owner, 2026-12-13: "Don't add the screen too suggest and vote on features either"). Dreamcast: Texel turned Flycast's threaded rendering off because it ran games too fast; here the self-test finds Dreamcast's speed right, so it stays unless a device shows otherwise |
| Sync over Wi-Fi with an iPhone | Written: docs/sync-on-request.md |
| Google Drive sync | Next, before PlayStation 2 (the owner's order, 2026-12-12): first getting the iPhone's games and saves from Drive, then sending. The device's own Google account through Android's AccountManager, so no Google library and no client secret; the Android client is registered by package name and certificate. The iPhone's way: the player signs in, and the library is in a folder they can see in My Drive, "Kestrel Lab Sync", found by its appProperties (`kestrel` = `sync`) and not by its name, with the sync format's own folders inside (Devices, Games, Saves) and files over 32 MB in `.part-N` pieces. The scope is `drive.file`, which only shows files made through the same Google project, so the Android client ID has to be in the iPhone's. iPhones connected before stay in the old hidden folder until the player switches them. Copy the details from a tested iPhone build (`Texel/Sync/AccountSyncStorage.swift`) |
| Adding games from Google Drive | To do with it, as on the iPhone and Windows: read only, and only the games the player picks |

### Consoles, in the order they will be added

1. Now: NES (Mesen), Super NES (Mesen-S), Genesis (ClownMDEmu), Game Boy, Color and Advance (mGBA).
2. Light: Master System, Game Gear, SG-1000, Sega CD, PC Engine, Atari 2600, 5200, 7800, Lynx, Jaguar, Virtual Boy,
   Neo Geo Pocket, WonderSwan, ColecoVision, Intellivision, Pokémon Mini and the other small systems.
3. Recompilers and the graphics chip: PlayStation, Nintendo 64, DS, PSP, Dreamcast, Saturn.
4. Heavy: GameCube, Wii, 3DS, PlayStation 2.
5. Arcade, Neo Geo, home computers, fantasy consoles, game engines.

Each needs: a pinned build, a test program of our own, its row in `GameSystem`, its touch buttons, a check that its
states load, and the player's own system files where it needs any.

## What is different on Android

- Recompilers (JIT) are allowed, so they are on wherever a core has one for 64-bit ARM.
- Files are reached through Android's document picker. A disc game has to be opened by a core without a path: the host
  will give cores a file interface over Android's file descriptors (step 4).
- The edges belong to the system: back gesture, cutouts, rounded corners. The picture uses the whole screen.
- Screens run at 60, 90, 120 or 144 Hz. The sound paces the game, and each frame is shown on the next refresh.
- Phones differ more than iPhones. Picture resolution for the heavy consoles starts low and is the player's to raise.

## What can't be done

- Anything that needs Apple: iCloud, SharePlay, Game Center, Live Activities, Apple's on-device translation.
- An iPhone or PC save state loads here only where the same core at the same revision can read it across processors. That
  is checked core by core; battery saves always carry over.
- Widevine or any other protected content plays no part here, and nothing is fetched from Nintendo or Sony.
