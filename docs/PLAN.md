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
| 4 | More consoles | Written: 37 more that need no graphics chip or disc, among them Master System, PC Engine, Atari 2600 to Jaguar, Neo Geo, WonderSwan, Virtual Boy, DS and the fantasy consoles. PlayStation, Nintendo 64, Saturn, Dreamcast and PSP are written: cores/files.c lets an emulator read a disc in the player's folder without a copy, the host gives 3D emulators an OpenGL ES context of their own, and their resolution can be chosen. None has been played on a real device. Discs on several .cue files are listed one by one; changing disc mid-game is to do. GameCube, Wii and 3DS are written. So is PlayStation 2 (ARMSX2): the self-test runs it with a startup program of our own, so a real game with a real BIOS has not been tried, nor its speed. To do for it: more than one disc, an old save's memory cards from the iPhone, texture packs. Neo Geo CD is written (Geolith, as the CDZ: discs as .cue or .chd read in place, with the player's own neocdz.zip). Neo Geo, Neo Geo CD and Game & Watch have no test program of ours |
| 5 | Extras | Fast-forward written; the rest not started |
| 6 | The heaviest consoles, original Xbox first | Xbox written (hakuX, GPL-3.0-or-later): one game each time the app runs, no save states; not run anywhere yet, as the CI's emulator has no Vulkan. The two others come last. They go inside the main app, not as add-ons. Switch and Switch 2 (Eden, Eglantine; experimental, arm64 only) are wired in the app (2026-12-16): library by ending (a folder named Switch 2 for the second), System files rows for <system>/Eden|Eglantine/keys and /firmware with an Add each (linked into a private engine folder before a game), docked or handheld and the resolution per game, no rooms. Their cores are built in the private kestrel-extra-cores and are not in the APK yet (waiting on an access token): until then each console says it isn't included in this build. Credits and licences go in with the cores. Check each licence against GPL-3.0 before building |

## The iPhone's features

## Next, in order (the owner, 2026-12-13)

1. Phones as controllers: the rest of what the iPhone has (the row below).
2. Online play for Saturn, Nintendo 64, GameCube, Neo Geo CD, then Arcade.
3. Smaller gaps: achievements for discs, changing discs, picture-in-picture, collections and genres, cheats and picture
   adjust, touch-button editing and skins, a core per console and game.
   Console save folders in sync (Wi-Fi and Drive), with the iPhone's rule ids and slots: psp, wii, wiiu, vita, the
   GameCube and PS2 cards, and iphoneos-save/<bundle id> (touchHLE's Saves/<bundle id>/ folder, a whole folder like psp).
4. Google Drive sync, after the owner's test of getting games and saves. Sending saves, states, play time, system files and games is written (Cloud Sync): games the player chose and ones another device asks for, smallest first, resumable, held back when Drive is full, with progress and Stop. BIOS, system files and firmware go with every sync, both ways, without picking (the owner, 2026-12-13): a sync of everything on this device up to Drive uploads them too. Bringing them from Drive is done; sending is not built yet. No file is ever sent or kept twice, on any device (the owner, 2026-12-13, through the Windows emulators chat): the catalog lists every kind of file by SHA-256 (games, BIOS, the "textures" and "manuals" extras, as in docs/sync-format.md and the iPhone's SyncLayout); an upload skips any file whose hash is already in a device's catalog or in the folder, under any path; a download skips any file whose hash is here already (system files are still matched by path today: to do); texture packs and manuals from other devices go into the emulator's own folder.
5. The two heaviest consoles' cores, last.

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
| Adding games | Android's folder picker. Games stay where they are and are read in place. Zip: written. 7z, tar, gzip, xz, bzip2 and zips or 7z files with a password: written (Apache Commons Compress and XZ for Java), unpacked into Games › Unpacked after a list of what was found. RAR: left out (no unpacker with a licence that fits GPL-3.0 without adding native code) |
| What's new, tips, welcome pages, help and feedback, 9 languages | What's new (docs/whats-new.md, bundled by the build), help, the report form (share sheet), feedback, the welcome tour and the Adding games guide written. Tips: to do. English only |

### Playing

| iPhone | Android |
| --- | --- |
| Pause card | Sound, save, load, saves, speed, restart, exit and a few settings written. The rest comes with each feature |
| Touch buttons, skins, moving buttons | Console skins, Full view and Move overlay buttons written. Imported Delta skins written (2026-12-16): `emulation/DeltaSkin.kt` reads .deltaskin files as the iPhone's DeltaSkin.swift does (and .manicskin files made the same way), `ui/DeltaSkinPad.kt` draws and feels them (PDFs drawn once by PdfRenderer at the size shown), the host draws a DS skin's two screens apart (Native.pieces); picker in Settings › Controls › Controller skins, per game in Game settings. The self-test's skins part uses skins of our own (tools/make_test_skin.py). Not tried on a real device |
| Controllers, remapping, several players | Standard Android controllers, with mappings for a console or a game, rumble and held touch buttons |
| Save states, resume | Written. Each records its core; another core refuses it with a sentence |
| Run-ahead, screen effects, sound delay, language, per-game settings, clock, frame rate | Written. The offer to turn one off when a game slows, with Keep per game: written. The effects' live preview in their list (the same shader, on a sample or the game's picture): written |
| Battery saver, a 30-second replay | Written (emulation/BatterySaver.kt, emulation/Replay.kt): the self-test's "power" part checks both on the CI's emulator. Not tried on a real device: heat, battery and the encoder's cost there are unknown |
| Rewind and its timeline | Written: the moments are kept in the host, `ui/Rewind.kt` shows them |
| Cheats, picture adjust, core options | To do (step 5) |
| Save backup and import | Written: `library/SaveFiles.kt`. A backup has the iPhone's layout; save states are only for this app |
| Settings still to port | Kestrel Labs has Show touches; heavy rewind and PS2 speed-ups for any game: to do |
| Core choice per console and game | To do, after the first core of each console |
| RetroAchievements | Written: rcheevos v12.5.0, cartridge games, challenge badges, the list of consoles. Discs: to do. Signing in not yet tried |
| Picture in Picture, playing on a TV | Second display written. Picture-in-picture: to do |
| Home Screen: one game on the Home Screen | Written (2026-12-16): Add to Home Screen in a game's menu and page (`library/HomeShortcuts.kt`, Android's pinned shortcuts with the cover as icon), through `GameShortcutDoor` so a game being played is left with its place kept rather than the task cleared; the last four games played when the app's icon is held. A removed game's shortcut says so. The self-test opens shortcuts warm, over another game, to a removed game and from cold; Android's own Add box needs a launcher that takes shortcuts, which the CI's emulator runs without |
| Android TV, Chromebooks | Written (2026-12-16): the TV launcher (LEANBACK_LAUNCHER, our banner from tools/make_tv_banner.py), touch not required, the controller layout from the start without a touch screen, the remote's middle button as A in games and its menu key as Start; resizable windows and the mouse's right button as holding. The self-test's tv part drives home, a game, its pause menu, a game's page and Settings with a remote's keys alone at 1920x1080, and resizes the window mid-game. Not tried on a real TV or Chromebook. 64-bit ARM only, as before: x86 TV boxes are left out; an Intel or AMD Chromebook runs it only through its ARM translation, if at all, and slowly |
| Game translation | To do: needs an on-device text reader with a free licence |
| Online play by room code | Written: `netplay/` (the iPhone session's), `emulation/OnlinePlay.kt`, `ui/Online.kt`; docs/netplay.md is the design. The owner has played Super Mario Bros. online with it; other games and consoles are not yet tried on real devices |
| Covers from SteamGridDB, and a search by name | Written: after the box art collection. Needs the STEAMGRIDDB_KEY secret |
| Room codes for every console the iPhone plays online, between Android, iPhone and PC | On, measured the same as the PC (and the iPhone where it has them): Atari 2600, ColecoVision, Intellivision, Atari 5200, Neo Geo, Sega CD, MSX and PlayStation (2026-12-13; PlayStation the small way, with the replacement BIOS, its memory card sent with the state, checked by memory). docs/online-cores.md is the shared design. Next: Saturn, Nintendo 64, GameCube, Neo Geo CD. Arcade rooms written (2026-12-16): the large way with the set's NVRAM, checked by state every 600 frames, MAME's clock from the room (mame-0003); the iPhone and PC have no Arcade rooms yet (E:\Kestrel\notes\arcade-online-android.md). None tried between real people yet |
| Phones as controllers: the rest of what the iPhone has | To do: a button to remove one connected phone, and this app as the controller for a Kestrel Lab on an iPhone, PC or Android (for a PC or Android, a phone's browser does that today, without motion; an iPhone takes only the app). Protocol: the Windows app's docs/phone-pad.md |
| Game manuals, with a search online | Written: the player's own PDF, CBZ or pictures, and ScreenScraper, with the SCREENSCRAPER_DEV_ID and SCREENSCRAPER_DEV_PASSWORD secrets and, if they like, the player's own login |
| DS and Wii online through community servers | Written, with Dreamcast DCNet, PSP ad hoc and the GameCube's adapter: `emulation/CommunityRules.kt` (tested), `emulation/CommunityOnline.kt`, `ui/OnlineSettings.kt`, `ui/OnlineGuide.kt`; the DS on melonDS DS (`cores/build-melondsds.sh`). The self-test checks the options and variables each core gets; no game has reached a community server yet |
| From Texel 1.0.6 and 1.0.7 (the owner, 2026-12-13: add them all but the translations) | Written: touch-button colours, the three new screen effects, 3DS tilt, the controller's buttons sheet, problem reports by email and after a crash, help articles, Wii, PSP, Vita and Wii U save export and import, a second display, RetroAchievements. No Ideas screen (the owner: "Don't add the screen too suggest and vote on features either"). Dreamcast keeps threaded rendering. None of these tried on a real device yet |
| Sync over Wi-Fi with an iPhone | Written: docs/sync-on-request.md. In-game saves and save states (manual-N, auto-N with their pictures), slot by slot |
| Cloud Sync (Google Drive, a chosen folder, Your PC over Wi-Fi) | Written: `sync/Cloud.kt` on the same engine as the Wi-Fi sync (`Syncer` over a `Store`). Saves, states, play time, BIOS and system files both ways; games from other devices chosen to add; games not sent from here. Drive through AccountManager (drive.file, no client secret); the folder through Android's folder picker; the PC as the iPhone pairs with it. Not run against a real Drive, PC or iPhone yet |
| Google Drive sync | Next, before PlayStation 2 (the owner's order, 2026-12-12): first getting the iPhone's games and saves from Drive, then sending. The device's own Google account through Android's AccountManager, so no Google library and no client secret; the Android client is registered by package name and certificate. The iPhone's way: the player signs in, and the library is in a folder they can see in My Drive, "Kestrel Lab Sync", found by its appProperties (`kestrel` = `sync`) and not by its name, with the sync format's own folders inside (Devices, Games, Saves) and files over 32 MB in `.part-N` pieces. The scope is `drive.file`, which only shows files made through the same Google project, so the Android client ID has to be in the iPhone's. iPhones connected before stay in the old hidden folder until the player switches them. Copy the details from a tested iPhone build (`Texel/Sync/AccountSyncStorage.swift`) |
| Adding games from Google Drive | To do with it, as on the iPhone and Windows: read only, and only the games the player picks |

### Consoles, in the order they will be added

1. Now: NES (Mesen), Super NES (Mesen-S), Genesis (ClownMDEmu), Game Boy, Color and Advance (mGBA).
2. Light: Master System, Game Gear, SG-1000, Sega CD, PC Engine, Atari 2600, 5200, 7800, Lynx, Jaguar, Virtual Boy,
   Neo Geo Pocket, WonderSwan, ColecoVision, Intellivision, Pokémon Mini and the other small systems.
3. Recompilers and the graphics chip: PlayStation, Nintendo 64, DS, PSP, Dreamcast, Saturn.
4. Heavy: GameCube, Wii, 3DS, PlayStation 2.
5. Arcade, Neo Geo, Neo Geo CD, home computers, fantasy consoles, game engines. Arcade written (2026-12-16): MAME at the
   iPhone's revision and drivers (cores/build-mame.sh), sets known by name and checksums (library/ArcadeSets.kt), NAOMI and
   Atomiswave on Flycast. Still to do: Neo Geo MAME sets turned into .neo for Geolith (the iPhone's lithogen), light guns.

Each needs: a pinned build, a test program of our own, its row in `GameSystem`, its touch buttons, a check that its
states load, and the player's own system files where it needs any.

## What is different on Android

- Recompilers (JIT) are allowed, so they are on wherever a core has one for 64-bit ARM.
- Files are reached through Android's document picker. A disc game has to be opened by a core without a path: the host
  will give cores a file interface over Android's file descriptors (step 4).
- The edges belong to the system: back gesture, cutouts, rounded corners. The picture uses the whole screen.
- Screens run at 60, 90, 120 or 144 Hz. The sound paces the game, and each frame is shown on the next refresh.
- Phones differ more than iPhones. Picture resolution for the heavy consoles starts low and is the player's to raise.
- Updates, as on Windows (Settings, About): an opt-in check of this project's GitHub releases, then the download checked
  against GitHub's SHA-256 and handed to Android's installer. Android asks once to allow Kestrel Lab to install apps, and
  asks the player to confirm each update (from the second one on, Android 12 and newer may not ask again).
- Storage (Settings, Data): what the app keeps, by kind, and where the games it stores itself go (from Google Drive, from
  the iPhone, old iPhone games' copies): this device or an SD card Android offers the app. A move takes those already
  here, file by file, and carries on after being stopped. Android deletes the app's folder on the card on uninstall;
  touchHLE's own folder stays on this device, where SDL puts it.

## What can't be done

- Anything that needs Apple: iCloud, SharePlay, Game Center, Live Activities, Apple's on-device translation.
- An iPhone or PC save state loads here only where the same core at the same revision can read it across processors. That
  is checked core by core; battery saves always carry over.
- Widevine or any other protected content plays no part here, and nothing is fetched from Nintendo or Sony.
