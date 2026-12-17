# Online play between every Kestrel Lab: cores, large consoles and saves

**Draft 3, 2026-12-12. Nothing here is coded.** The Windows emulators and iPhone sessions have checked it, by reading source;
the Windows app's too. It adds to docs/netplay.md, which stays as it is for the consoles it
lists. Nobody codes the wire format or turns a console on until the iPhone, Windows and Android sessions agree on its part.
"Measured" below means shown by the test in "First"; everything else is a proposal.

## The rule on cores (the owner's)

Each device keeps its fastest core as the default. A shared core is used only for an online session with a device that
lacks the usual one, and only for that session. The saved choice is never changed. A core is not made worse for online.

## 1. Agreeing on a core

A **build** is one text for everything that has to match:

    <core>@<first 8 of the revision>+<patch set>:<cpu>      pcsx_rearmed_libretro@7b0e8f8f+k1:interp

- `core` as in `welcome` today, in lower case, without `.dll` or `.so`. A build is only letters, digits and `_ - @ + :`;
  an app accepts one only if it is on its own list for that console.
- `patch set`: a name from the table in section 6. It stands for everything else that has to match: the patches that
  affect emulation, the compiler's floating-point flags, and files that come with the core (Dolphin's `Sys`).
- `cpu`: `interp` or `jit`. Two kinds of interpreter that are measured to agree may both be `interp`. `jit` matches `jit`
  only on the same kind of processor (`jit-arm64`, `jit-x64`), until measured otherwise.

The mode is mostly set by an option and not by how the core was built, so a device lists **every mode it can run**, not only
its usual one, and choosing a build also means using that mode's forced options (section 6).

What changes in the lobby's messages (unknown fields are ignored today, so older apps are not disturbed):

1. `welcome` gains `"v": 2` and, in `game`, `"build"`.
2. A joiner that has that build goes on as today.
3. The joiner looks first for the game, then for the BIOS, then at its cores, because which core it can use may depend on
   both. One that hasn't the build answers `no` as today, with two more fields: `"code": "core"` and `"can": [builds]`, every build
   it has for this console, best first. If the `welcome` said `v` 2, it stays in the room for 60 seconds for a second
   `welcome`, and the host keeps its seat as long. It leaves, with a message of its own, if the host goes or the time is up.
   The second `welcome` has the same `slot` and a new `token`, so that late packets of the first are dropped. Without `v` 2 it leaves, as today.
4. The host takes the first build in **its own** order that the joiner has too.
   - Nobody else is in the game: the host is asked, "Alex's iPhone needs another emulator for this game. Change to it and
     start again from your last save?" On yes it starts the game again with that build and sends a new `welcome`.
   - Others are playing: they are not interrupted. The joiner gets `{"kind":"full","why":"…"}`.
   - No build in common: the joiner is told "Your device and Alex's have no emulator in common for PlayStation."
5. The host remembers `can` for the room, so a third player's answer is judged against everyone's.

The host knows which of its builds only it has, so it can open a room straight away on the shared one if the player picks
"Friends on any device". By default it opens on its usual core.

`options` stay the host's. An option that only changes the picture or sound is left out of them; section 6 lists the ones
that are forced. A joiner applies the host's, with the forced ones on top.

## 2. The same BIOS

`game.bios` is a list of `{"name", "sha256"}` for the files the host's core uses. An app can't see
what a core opens, so each core has a list of names in the order it tries them, and the first one present counts. Empty when the core uses its
own replacement. A joiner looks for a file with that SHA-256, whatever its name, and uses it for the session. If there is
none it answers `no` with `"code": "bios"`.

- PlayStation: the host then offers the core's own replacement, as it offers another core in section 1.
- Atari 5200: the same, with the Altirra OS built into the core.
- Saturn, Neo Geo, ColecoVision (`colecovision.rom`, `coleco.rom`), Intellivision (`exec.bin`, `grom.bin`): the joiner is told which file, by name, has to be the same as the host's.

A BIOS is never sent, offered or linked to. Only its fingerprint is.

How Android does it (2026-12-13), for the others to match: `"bios": [{"name": "aes.zip", "sha256": "…"}]` in the game,
left out when empty; the whole file is hashed, a zip too. Which names, from the options the joiner will run with (the
host's):

| Console | Names, in the order the core tries them | Only when |
|---|---|---|
| `colecoVision` | `colecovision.rom`, `coleco.rom` | |
| `intellivision` | `exec.bin`; `grom.bin` (two files) | |
| `neoGeo` | `aes.zip`, or `neogeo.zip` | `geolith_system_type` is `aes`, or not |
| `atari5200` | `5200.rom` | `a5200_bios` is `official` |
| `masterSystem`, `gameGear` | `bios.sms`, `bios.gg` | `gearsystem_bios_sms` / `_gg` is `Enabled` |

A joiner whose file under the first name present differs, or who has none, answers `no` with `"code": "bios"` and is told
which file. It doesn't look for the same file under another name yet: a player's files are never renamed.

## 3. Buttons

The 12 bytes a player stay. Today bits 0 to 15 of the buttons are used and the rest are cut off before sending. The rest
get a meaning by console, only in rooms with `v` 2:

| Consoles | Bits 16 to 31 |
|---|---|
| ColecoVision, Intellivision, Atari 5200 | 16 to 27: 1 2 3 4 5 6 7 8 9, then * (Clear), 0, # (Enter): the order the Windows keypad patches have. 28 to 31 zero |
| GameCube | 16 to 23 the left trigger, 24 to 31 the right one: the core's 0 to 32767 divided by 128, whole numbers. The core gets that times 128, and 255 as 32767 |
| All others | zero |

The keypad patches for a5200, gearcoleco and freeintv read the keyboard's number row, for **port 0 only**: a keyboard has no
player. For both players, the patch in all three apps also asks, for ports 0 and 1 and `i` from 0 to 11 in the order above,
`input_state_cb(port, RETRO_DEVICE_JOYPAD, 0, 16 + i)` (plain joypad: frontends mask a subclass away before answering), which the app answers from these bits. Port 0
keeps the number row too, for playing alone. A new patch set; a game without a keypad press is not changed.
What is rounded for sending is rounded for the player who pressed it too: everyone's core gets the same number.
Keyboards and mice are still not sent, so MSX is for games played with a joystick.

## 4. Small and large consoles

**Small**: a state that packs to at most 2 MB, measured per console and written in the table, never decided while playing. As today: the host's state goes to everyone, and friends may come and go.

Two or more devices on **the same build** play a large console this way too, with friends joining mid-game, as two PCs
play PlayStation today (its states pack to 0.7 to 1.9 MB). That is the owner's rule again: nobody loses what they have
because another device might join. A room changes to the large-console way only when its builds differ.

**Large**: PlayStation, Nintendo 64, GameCube, Saturn, Arcade, Neo Geo CD, and any other that turns out larger. No state
is ever sent:

1. Friends gather. The host's game waits at the start. The host presses Start, and the room is closed to others from then.
2. The host sends message **20 start**: generation, length, chunk count (int32 each), clock (int64, seconds since 1970, for
   the console's own clock), then the chunks as type 13. They are one zlib stream of the save package: for each file, a
   name length (byte), the name (UTF-8), its size (uint32), its bytes. 16 MB unpacked at most.
   A name with a slash, a backslash or `..` ends the session.
3. Every device, the host too, starts the game from cold with a fresh temporary **save** folder that has only those files
   in it (the core's own files stay where they are), four controllers plugged in, and the host's clock, and answers **14 ready** before frame 0. Then **15 go**, as today.
   Some cores start with random memory, seeded from the clock (Stella, Gearcoleco; others probably too). A large console's
   core must not: the shared patch reads a seed from the core option `kestrel_seed` and uses it in place of the clock, or
   the core isn't offered the large-console way. An option and not an environment variable, which on Windows may not reach
   the core. The test sets it to 1. Patches for Stella's Random and Gearcoleco's first, then geolith, blueMSX, mupen.
4. A player who leaves becomes a controller nobody touches, still plugged in, from a frame the host names. The others go on. Nobody can join until the host starts again.

**20 start, exactly** (Android, 2026-12-14, `NetplaySession`; for the others to match):

- Which consoles: `gamecube` (the wire's name, as the iPhone's) for now (its states are too large to send). Saturn and Nintendo 64 are played the small way between
  devices on the same build, checked by memory.
- 20 is reliable: type byte 20, generation, unpacked length, chunk count (int32 each), clock (int64, seconds since 1970), 21
  bytes in all, little-endian. The chunks follow as 13, exactly as a state's after 12. An empty package has length 0 and
  no chunks. More than 16 MB unpacked, or a bad name, ends the session.
- The package's names: `battery` is the emulator's save memory (`RETRO_MEMORY_SAVE_RAM`, what a .srm holds: Saturn's backup
  RAM, Nintendo 64's whole `saved_memory`); every other name is a file of the console's save folder (GameCube: slot A's
  .gci files).
- The host starts a match when a friend's 10 hello arrives (so far there is no Start key: the first friend starts it).
  From then the room is closed: a newcomer gets `{"kind":"full","why":"The match has begun. Ask the host to start again to join."}`.
- Every device, the host too, starts its game again from cold with only those saves and the room's options plus
  `kestrel_seed` 1 and the clock: `kestrel_rtc` for Saturn (mednafen_saturn-0001), `dolphin_netplay_rtc` for GameCube. It
  sends 14 ready (a joiner) or counts itself ready (the host) once the new game waits before frame 0; 15 go as today.
- Checked by memory (21). A difference ends the match for everyone; so does a player leaving (for now: the frame the host
  names for a player who leaves is to come). Each device plays on alone.
- A guest's saves are never opened or written. The host's match saves go to a folder of their own and become its save
  when its game ends.

### Checks

- Small: as today, the SHA-1 of the state every 300 frames. Where a core's states differ while the game doesn't (the four
  in docs/netplay.md), the table can name "memory" instead.
- Memory and all large consoles: message **21 memory**, host to joiners: generation, frame (int32 each), 8 bytes. It is the
  first 8 bytes of the SHA-1 of one piece of the console's main memory (`RETRO_MEMORY_SYSTEM_RAM`, the emulator's own byte
  order, which is the same on all our devices; Dolphin's is big-endian everywhere). Nintendo 64's is always the 8 MB size. MAME's is its best guess among the machine's
  memories: the same everywhere, but not always the main processor's. Piece i of 120 is bytes `size*i/120` up to `size*(i+1)/120`, in whole numbers; frame f checks piece f mod 120, and the
  message is sent once, at the end of every 120 frames, for the SHA-1 of those 120 results.
- **21 memory, exactly** (Android, 2026-12-13, `NetplaySession`; for the others to match):
  - Which consoles: `game.system` is `ps1` or `intellivision` for now, and every large console when that way comes. For
    them the host sends 21 and never 16; for every other console 16 and never 21. A device ignores the kind it doesn't
    expect (an older app's stray), so mixing versions loses the checks, nothing else.
  - The frame count is the room's own: 0 at the first frame after `go`, back to 0 at every new generation.
  - Every device, just before it runs frame f (f frames have run since 0), takes piece `p = f mod 120` of
    `RETRO_MEMORY_SYSTEM_RAM`: with `size` its size in bytes, bytes `size*p/120` up to, not including, `size*(p+1)/120`
    (64-bit products, whole-number division). It feeds the 20-byte SHA-1 of that piece into a running SHA-1. A core that
    gives no memory gives an empty piece. Each frame is taken once, however often the device waits before running it.
  - Just after taking piece 119 (f = 120k + 119), the running SHA-1 is finished and starts again. Its first 8 bytes are
    the check for frame f + 1 (120, 240, …).
  - The host sends it as reliable message 21: type byte 21, generation (int32), frame f + 1 (int32), the 8 bytes; little-
    endian like every message. 17 bytes in all, the same layout as 16.
  - A joiner keeps its own and compares when both are there. A difference does what a difference of 16 does: in the small
    way, message 17 asks for the host's state again (with the same waits); in the large way, the match ends for everyone.
  - Not taken while the room is syncing, or while only one player is in it.
- MAME's memory can't be read safely: its libretro port gives the first memory bank's start with the size of another RAM
  entry. So Arcade is always checked by state: each device takes the SHA-1 of its state every 600 frames (frame % 600 == 0),
  sent as 16 check, never 21 (Android, 2026-12-16, `NetplaySession.STATE_SYSTEMS`). A game that can't make states is not offered.
- FreeIntv gives a quarter of its memory: the first 64 KB of a table of 32-bit words, addresses $0000 to $3FFF, which holds
  all of the console's own RAM. It is checked by that memory, because its state holds pointers that differ on every run
  (measured 2026-12-13: memory equal on Android and Windows at all 30 checks, every state line different).
- States keep values that loading doesn't put back. Windows measured two in PCSX ReARMed's (a count of states saved, and
  the GPU's last buffer reset): with those cleared, two PCs' states matched at every check. This is why PlayStation is
  checked by memory here, whatever its size. A console whose state is to be hashed whole needs a list of such places,
  the same in every app and checked against the state's header first; without one, it is checked by memory.
- Large and different: the match ends for everyone with "The two games no longer match." The host keeps its save: its own
  game was a sound one throughout. Nothing is sent again.

### The relay's allowance

The relay gives about 20 GB a month for **all** players together. So: direct paths first, as today; over the relay, a
state goes again at most once in 10 seconds, then 20, 40, 80 (the waits in docs/netplay.md apply to all three apps); large
consoles send nothing but buttons and one check every 2 seconds. A guess for two players over the relay: 30 to 60 MB an
hour, most of it packet headers. To be measured.

## 5. Saves

- `welcome` says where the match starts: `game.save` is `"own"` (the host's usual save), `"copy"` (a copy in the shared
  core's own format) or `"none"`. The host sees it in words before opening: "Starts from your save" or "Starts without a
  save, because this emulator can't read yours."
- **A guest's own save is never opened and never written.** Guests keep nothing afterwards.
- The host's usual save is written only when the match runs on the host's usual core, or when the table says that the two
  cores' saves are the same. Otherwise what the match saves is kept apart, as "Online save", for the next match on that
  core.
- No automatic state, rewind, run-ahead, fast-forward or cheats for anyone, as today.
- **A memory card outside the state** (agreed by Windows and Android, 2026-12-13; `ps1` only for now): PCSX ReARMed's
  states leave out its card (`RETRO_MEMORY_SAVE_RAM`, 128 KB). In the small way, the state a host sends, and loads
  itself, is the core's state, then the card as it is, then the card's length as a little-endian uint32 in the last 4
  bytes. Loading splits it off and refuses the whole thing unless the length is at most the total less 4 and equals the
  core's own save-memory size. It puts the card in that memory, then loads the rest. A guest never writes the card
  anywhere. The memory check doesn't cover the card, and the console's memory is what is compared. An app without this
  can't load such a state, so the game "didn't load" there.

## 6. The consoles

The Windows app's usual core for each of these is already the one named, at that revision, so it needs no second copies.
Its recompilers (PlayStation, Nintendo 64, GameCube) can each be switched to the interpreter by an option.

**Patches that count** (Windows' list by its emulators session, Android's from `cores/patches`; the iPhone's
by its own session):

| Core | Affects emulation | iPhone | Windows | Android |
|---|---|---|---|---|
| dolphin | determinism (iPhone's and Android's 0010) | yes | yes (dolphin-0011, which reads the live process environment) | yes |
| dolphin | 0003 interpreter fast paths, 0005 threaded cached interpreter | yes | yes | yes (from 96935c9) |
| dolphin | 0006 motion and disc changes | yes | yes | yes |
| mame | alg-laserdisc, for American Laser Games machines only; nvram-flush counted too, to be safe | yes | yes | yes (0001, 0002) |
| mame | 0003 netplay clock: KESTREL_NETPLAY_RTC as the machine's time, in universal time; nothing without it | not yet | not yet | yes |
| mupen64plus_next | 0003 room clock and seed: core options `kestrel_rtc` (the cartridge's and 64DD's clock = `kestrel_rtc` + frames run / 60, universal time) and `kestrel_seed` (Controller Pak ids); nothing without them | not yet | yes (the PC's file) | yes (the same code; only the context of one hunk differs, as Android has no 0001) |
| mednafen_saturn | 0001 room clock: core option `kestrel_rtc` | yes | yes | yes |
| gearcoleco, freeintv, a5200 | keypad for both players (Android's gearcoleco-0002, freeintv-0001, a5200-0001: joypad ids 16 to 27 on ports 0 and 1) | gearcoleco yes; the others with their programs | yes | yes |

Windows' own dolphin-0010 is something else: networking, off by default. The numbers differ between the apps, so a patch set is
defined by what is in it and never by numbers. Not counted: dolphin 0004 and 0007 to 0009, mupen64plus-next 0001 and 0002
(0001's part in libretro.c is still to be compared), pcsx_rearmed 0001, clownmdemu 0001 and 0002, and the stella 0001 of
the iPhone and Android. Windows has no patches for stella,
geolith, bluemsx and Beetle Saturn. An .smd file and the same game as .bin don't match by fingerprint.

"Today" is already played by room code (docs/netplay.md) and stays. Patch set `k1` is each core's patches that are the same
on all three apps now: for stella its 0002 seed and 0003 no timed input clear, for gearcoleco the seed and the keypad, for freeintv
and a5200 the keypad. A patch set is **per core**: when a counted patch changes, that core's set becomes `k2`, and other consoles'
rooms between old and new apps go on. Patches that only make a core build and can't change what it emulates (the iPhone's
stella-0001 for the iOS 18 SDK, Android's for its compiler) don't count, and each app keeps its own.

| Console | Shared build | Size | Forced options | Before it can be turned on |
|---|---|---|---|---|
| `atari2600` | stella @ f8fa2f1f, interp, seed and no timed input clear (the iPhone session found that Stella cleared every input half a second of real time after starting, on another thread: a different frame on each device) | small | | the iPhone moves from fb8838d8, five commits older, once its CI has loaded an old state in the new core. Android's patch is for reading numbers only |
| `colecoVision` | gearcoleco @ cc4bea36, interp, seed | small | | keypad patch for both players; same BIOS; Windows and iPhone build it for online if they use another |
| `intellivision` | freeintv @ 23fdc033, interp, keypad | small | | two BIOS files. Checked by memory, not state: its state holds the voice chip's pointers, which differ on every run (they are not loaded back, so a state moves between devices safely) |
| `atari5200` | a5200 @ 40c6f2f1, interp, keypad | small | `a5200_bios` as the host's | which BIOS: the built-in one needs no file. Checked by state: the core shows no memory |
| `segaCD` | clownmdemu @ 004044c2, interp | small, to be measured | | how a disc of several files is fingerprinted (below); no BIOS is used |
| `neoGeo` | geolith @ b165a0df, interp | small, to be measured | `geolith_system_type` as the host's | same BIOS |
| `neoGeoCD` | the same | large | the same | the same, and the disc |
| `msx` | blueMSX @ 75de53a3, interp | small | `bluemsx_msxtype` fixed by the host | Android has no core yet; its machine files must be the same everywhere |
| `arcade` | `mame_libretro@cbcc8281+k3:interp`: 0001 to 0004 | large | software lists, mouse, cheats, button profiles, boot to OSD off; rotation internal | on in Android (2026-12-16): the package is the set's NVRAM files by name (MAME's mame/nvram/<set>/), checked by state every 600 frames, clock by KESTREL_NETPLAY_RTC; contentKey `mame:<set>:<sha256 of the set's and its parent, BIOS and device sets' CRC-32s present, sorted, hex, one a line>`. E:\Kestrel\notes\arcade-online-android.md. The iPhone and PC need 0003 |
| `ps1` | pcsx_rearmed @ 7b0e8f8f, interp | large (small way while builds are the same) | `pcsx_rearmed_drc=disabled`; `pcsx_rearmed_bios=HLE` for now | on in Android and Windows, the small way, memory card with the state; the interpreter's speed on real phones to be seen |
| `saturn` | `mednafen_saturn_libretro@673f3e5b+k2:interp`: 0001, nothing fused | large | `kestrel_rtc` the room's clock | same BIOS; Yabause is never matched with Beetle; speed on Android. `k2` because Android's builds before 2026-12-17 fused (k1) |
| `n64` | `mupen64plus_next_libretro@15bada85+k2:interp`: 0003, nothing fused, no fast-math. Android and the PC play rooms on a second copy (Android's libmupen64plus_next_online_libretro.so); the label still names the core | large | cached interpreter, RSP hle, GLideN64, `ThreadedRenderer` False, those below, `kestrel_rtc` and `kestrel_seed` | speed on Android; whether the picture ever feeds back into the game |
| `gameCube` | `dolphin_libretro@0863ee37+k2:interp`: 0003, 0005, 0006, determinism, nothing fused | large | `dolphin_cpu_core=5`, one thread, DSP HLE, and the list in the iPhone's Netplay; clock and slot A by `KESTREL_NETPLAY_RTC` and `KESTREL_NETPLAY_GCI_A` | speed of the cached interpreter on the tablet; slot A only. `k2` because Android's Dolphin fused before 2026-12-17 |

Two devices that both have a recompiler for the same processor (two Androids) may use `jit-arm64` for PlayStation and
Nintendo 64, once measured. That is where the owner's rule matters most: they shouldn't play a slower game because an iPhone
would need it.

### GameCube and Nintendo 64 options

- GameCube, forced besides the ones in docs of the iPhone's Netplay: `efb_access_enable`, `bbox_enabled` and
  `per_queries_enable` disabled, `efb_to_texture` and `xfb_to_texture_enable` enabled, so that nothing the graphics chip
  draws gets back into the game. Games that look or play wrong without them are not offered.
- GameCube, the host's: widescreen (the console's own), progressive scan, pal60, language, cpu_clock_rate, main_mmu,
  main_accurate_cpu_cache, sync_gpu. Each player's own: efb_scale, anti-aliasing, filtering, aspect, crop, widescreen hack,
  shader compilation, the enhance and texture pack options, pixel lighting, fog, true colour.
- GameCube: the console's clock (above 0, 32 bits) and slot A's folder (also when there is no save) are given before the
  game loads. Today the patch reads them from `KESTREL_NETPLAY_RTC` and `KESTREL_NETPLAY_GCI_A` with `getenv`, which on
  Windows probably doesn't see what .NET sets. So they become two core options, `dolphin_netplay_rtc` and
  `dolphin_netplay_gci_a`, in the shared patch, the same in all three apps. **For now (2026-12-17) they stay the
  environment variables**: the PC's 0011/0012 read them from the live environment, and Android sets them where the core's
  own C library reads them (Native.env).
- Nintendo 64, forced: EnableCopyColorToRDRAM, EnableCopyDepthToRDRAM and EnableCopyAuxToRDRAM off. The host's:
  EnableFBEmulation, EnableCopyColorFromRDRAM, CountPerOp, CountPerOpDenomPot, virefresh, Framerate, FrameDuping,
  ForceDisableExtraMem, IgnoreTLBExceptions, pak1 to pak4, and the ones the core applies to buttons after it gets them:
  alt-map, astick-deadzone, astick-sensitivity, the cbutton ones. Each player's own: screen sizes, aspect, MultiSampling,
  FXAA, BilinearMode, HybridFilter, dithering, tx, overscan.

### Fractions

A compiler may join a multiplication and an addition into one step on ARM and not on x64, which changes the last digit. Our ARM builds
use clang, which does this unless told not to; Windows builds Dolphin with MSVC, which doesn't. So the shared builds of Nintendo 64, GameCube and Saturn need `-ffp-contract=off` and no fast-math in every app. mupen64plus-next's own makefile
asks for `-Ofast -ffast-math`, and pcsx_rearmed's for `-ffast-math`, so in those it has to be taken out, not only left unset
(PlayStation may not mind: its arithmetic is in whole numbers. The test says). Measure
what that costs playing alone first: where it slows a core, the online build is a second copy, and the usual one stays.
Dolphin's 0003 and 0005 change its interpreter, so every app has both in the shared build.

**Android, 2026-12-17** (cores/build-more.sh): Saturn and Dolphin are built with `-ffp-contract=off`, their only build;
fused multiply-adds left in the old builds: Saturn 98 among 2.0 million instructions, Dolphin 1,194 among 1.9 million
(its recompilers, the usual way to play, write their own code, and its own `std::fma` stays). Nintendo 64's usual core
had 791 and keeps them, with its recompiler; rooms load the second copy, `-ffp-contract=off -fno-fast-math
-fno-unsafe-math-optimizations` (its makefile adds no fast-math for 64-bit ARM). The iPhone builds with clang too, which
fuses unless told not to: it needs the same flags for these three. MAME (cores/build-mame.sh) too: `ARCHOPTS=-ffp-contract=off`
on every compile line; the old build had 34,660 fused multiply-adds among 14.4 million instructions; the Arcade
self-test's speed line is the check that it costs nothing measurable. Its label was `mame_libretro@cbcc8281+k2:interp`.

**MAME, 2026-12-17, k3** (mame-0004, from the PC): MAME saves every timer's index, but numbered only the running ones, so a
disabled timer kept leftover memory there and two identical machines wrote different states (Space Invaders: 114 bytes,
rooms stopped at the first check). The disabled timers are numbered too and a new timer starts at 0; loading and playing are
unchanged. A k2 build still writes leftover bytes, so it never meets a k3 one: `mame_libretro@cbcc8281+k3:interp` on every app.

**If an interpreter is too slow on a device**, that device doesn't list the build. The message then says so, instead of
offering a match that stutters for everybody.

**A disc of several files**: `contentKey` is `disc:<SHA-256>:<total size>`, over the `ends:` or `crc:` key of each track's
file, in the order of the .cue or .gdi, one per line. File names don't count. Exactly: the lower-case hex SHA-256 of the UTF-8 text made of each
track's key followed by a line feed (`\n`, also after the last), with the sizes added up. A file named twice counts once. In a .gdi the name is the
fifth field, bare or in double quotes. A .chd has its own key, so it matches only an
equal .chd; matching it with a .cue would mean reading the whole disc.

## 7. The room lobby (agreed 2026-12-17)

Everyone joins first; the host presses Start. Proposal: E:\Kestrel\notes\room-lobby.md (the iPhone chat).

- **Which apps:** the host's lobby welcome says `"v": 3`, and a joiner says `"v": 3` in its lobby `hello` signal (the one
  with its candidates). A v3 joiner meeting a v1 or v2 host plays as today. For now a v3 host takes a joiner without
  `"v": 3` the old way (no lobby for them), so today's apps keep working; refusing them comes later, when every app has v3.
- **Hello no longer starts anything.** A joiner's 10 hello only takes a seat in the lobby. A large console's match counts
  as started at Start, never at a hello: a joiner who leaves the lobby leaves the room as it was.
- **23 `status`**, joiner → host, reliable: the type byte, then UTF-8 JSON
  `{"status": "checking" | "ready" | "missing" | "file" | "bios" | "old", "builds": [labels this device can run for
  the console, its own default first], "device": "iphone" | "android" | "pc"}`. Sent after hello and whenever it
  changes. `file` is a different file of the game; `bios` names a missing system file in `"need"`.
- **22 `lobby`**, host → all, reliable: the type byte, then UTF-8 JSON `{"players": [{"seat": 1-4, "name", "device",
  "status"}], "build": null | label}`; a player's `need` is not sent in 22. The host is seat 1, status `ready`. Sent on every change.
- **Start:** enabled when at least one friend is seated and everyone seated is `ready`. A host reads at most 16 labels of
  a joiner's `builds`. The host's build is its own default if every joiner lists it, else
  the first build in the host's list that every joiner lists (a shared one), else Start says who has nothing in common.
  The host starts its game on that build if it isn't running on it, sends 22 with `build` set, then the usual 12 begin
  (small) or 20 start (large); nothing changes from there. A v3 joiner opens its game only when that first 12 or 20
  arrives, and the host stays syncing until the joiner's 14 ready: a few seconds while the joiner loads.
- **Seats:** the host may remove players before Start: the lobby's `full` signal with `why` "The host removed you from
  the room.", then 18 leave (every app, 2026-12-17); moving seats is optional (the
  iPhone has only remove). After Start, seats stay.
- **Late joiners:** small consoles take them mid-game as today, after their 23 says `ready` and they list the room's
  build. Large consoles keep them in the lobby (`status` as sent, the room's 22 with `build` set) until the host's
  Restart with everyone, which is a new Start with everyone seated.
- **Android, as built (2026-12-17, `NetplaySession`):** the host's game runs 60 frames, so it has a state to give, then waits
  until Start. A joiner connects as soon as it is welcomed and sends 10 hello then 23 (`checking`, then `ready` or why
  not once it has looked for the game); it opens its game at the first 12 or 20. A joiner without `"v": 3` plays the old
  way: its hello starts the room, taking along whoever is ready in the lobby; in a large console's room already started
  it gets the old "The match has begun" `full`. A removed player gets the lobby's `full` with `why` "The host removed you
  from the room.", then 18 leave. No seat moving. Android has one build for each console, so its Start picks its own or
  says who has nothing in common.

## First, before any of it is coded

The same program with the same recorded buttons, run on each platform, and the memory compared.

**Recording** (`.kinp`, little-endian): `KINP`, version 1 (byte), players (byte), frames (int32), then for every frame
and player the 12 bytes of docs/netplay.md.

**Running it**: the core with an empty temporary system and save folder; after `retro_load_game` every port up to the player
count is set to `RETRO_DEVICE_JOYPAD` with `retro_set_controller_port_device`, as rooms do (a5200 reads its buttons differently
until it is told); ports at or above the player count read nothing;
frame f (from 0) gets record f. Before frame `frames / 2` runs, the state is saved and loaded straight back.

**Result** (text, lower-case hex): a first line `<core>@<the core's library_version>:<platform>` (`windows-x64`,
`android-arm64`, `ios-arm64`), only for people to read. Then, after every 120 frames have run (120, 240, …),
`<frames run> <SHA-1 of the state> <SHA-1 of RETRO_MEMORY_SYSTEM_RAM>`, with `-` for what the core hasn't got. On a failure,
`error: …` and exit code 1. Windows: `KestrelLab.exe --netplay-test <core> <game> <recording> <result>`.

- Programs and recordings are our own (`tools/make_test_roms.py`). A program that only turns the screen blue proves little:
  each needs one that uses the buttons, the sound and a lot of arithmetic, above all a multiplication and
  an addition of fractions together. Halfway, the state is saved and loaded.
- Android in its CI emulator (ARM code, translated, so it shows sameness, not speed), Windows in its CI, the iPhone on an ARM
  Mac in CI.
- `python3 tools/make_test_roms.py --netplay <folder>` writes them. So far: Atari 2600, ColecoVision (with a stand-in BIOS of
  ours that only starts the cartridge), Intellivision (stand-in exec and GROM) and Atari 5200 (the core's built-in OS), and a
  recording of two players over 3,600 frames that also holds keypad keys. Atari 2600 and ColecoVision give the same memory and
  state on all three apps (netplay3, 2026-12-13); Intellivision (memory) and Atari 5200 (state) too, once every app set its
  ports to joypads (netplay4, 2026-12-13). Android plays all four online with devices that name the same build.
  Neo Geo (`stir.neo` with `aes.zip`, a stand-in AES startup program of ours; `geolith_system_type=aes`; its 68000 code is
  stored with each word's bytes swapped, as Neo Geo files are) and Sega CD (`stir.iso`, read by ClownMDEmu's own startup
  program, without Sega's security code; programs for both processors, talking through the communication registers) run
  on Android (netplay5). Neo Geo is compared by memory: geolith's state holds the clock chip, started from the device's time.
  The PC matches both by memory on every line (PC build 453). Sega CD is compared by memory too: ClownMDEmu writes its
  structures as they lie in memory, and clowncommon's C89 types make `long` fields 8 bytes on Android and the iPhone
  (LP64) but 4 on Windows (LLP64): the PC's state is 680 bytes smaller and can't be shared. The iPhone matches Android
  by memory on every line and by state from frame 600 on: from a cold start, two fields of the CD drive (state offsets
  0xe20d0 and 0x101f98) reach the same values a little later on one than the other. A room starts every device from
  the host's state, so that start doesn't reach online play. The PC's clownmdemu-0002 gives its `long` fields LP64's size
  (PC build 456): its Sega CD state then equals Android's on every line, and the disc key of `stir2.cue` matches too.
- MSX (`msx/stir.rom`, a cartridge for C-BIOS's MSX2+ machine, joystick and keyboard row 8, with `bluemsx_msxtype` Auto
  and `bluemsx_rtc_source` "fixed epoch" so two cold starts agree; a room carries the RTC in the host's state). blueMSX's
  states held the host's clock, file paths and leftover memory; patches bluemsx-0001 to 0006, the same in all three apps
  and part of patch set k1, take them out. With 0001-0005, Android (build 90) and the iPhone agree on all 30 lines, state
  and memory; the PC's memory lines agree, and its states follow 0006. Rooms carry the joypads only, no keyboard.
- PlayStation (`ps1/stir.exe`, a PS-X EXE run with `pcsx_rearmed_drc` disabled and `pcsx_rearmed_bios` HLE, so no BIOS
  file is read: both pads through the SIO, the SPU and GPU touched). The PC (build 493) and Android (run 49139470934)
  agree on memory on all 30 lines; states differ, as measured before, so a room is checked by memory (message 21) and
  sends the memory card with the state (section 5). Played the small way for now, between devices whose builds are the
  same: every Android and the PC run the interpreter. The large way, and the player's own BIOS, come later.
- The programs clear all memory and set every flag they use, because some cores start random. Those cores also keep their
  random generator in their states, so for them only the memory lines are compared (Stella and Gearcoleco: "memory"), unless
  they have the seed patch. A program reads only the bits a console really drives.
- Before comparing two apps, each app compares two of its own runs, one of them having saved a state on the way, to find
  what states keep apart from the game (Windows: `KESTREL_NETPLAY_DUMP`).
- Equal results turn a console from "proposed" to "may be coded". Ours passing doesn't prove that every game stays in step.

## Order

1. The test above, with Atari 2600, ColecoVision and Intellivision.
2. Section 1 (builds), section 3 (keypads) and those three, with Atari 5200.
3. Sega CD and Neo Geo. Then MSX (done).
4. Sections 2, 4 and 5, with PlayStation (on, the small way, with the replacement BIOS). Then Saturn, Nintendo 64, GameCube, Neo Geo CD, Arcade.

## To be answered

**Windows app**: does all this fit its
netplay code?

**Android (mine)**: the speed of the PlayStation, Saturn, Nintendo 64 and GameCube interpreters on the owner's tablet.
