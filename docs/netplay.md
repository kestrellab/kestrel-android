# Online play by room code

The protocol Kestrel Lab speaks between Android, the iPhone (`Texel/Emulation/Netplay/PCNetplay*.swift`) and Windows
(`src/Kestrel/Netplay` and `server/lobby`). Where this page and that code differ, the code is right. Android's half of the
network is the `netplay` package; `host.cpp` and the screens are the other half.

docs/online-cores.md is the draft for the consoles still to come, and for agreeing on a core. None of it is in use.

The iPhone's other online mode, phone to phone, goes through Game Center, so Android can't join it. Room codes are the
way in.

## How it works

Up to four players. Each device runs the same game from the same state, and runs a frame only once it has every player's
buttons for it (lockstep). The host is the hub: it collects the buttons and sends each complete frame to the others. No
game is ever sent: every player needs their own copy of the same file. A joiner's game continues from the host's state.

## Which consoles

All of these are needed for two devices to stay in step: the same core, the same revision, the same patches that affect
emulation, and the same core options. These are the iPhone's `crossPlayCores`. Android already pins all of them to the
same revisions:

| Console (`system`) | `core` | Revision |
|---|---|---|
| nes | mesen_libretro | 0102910c |
| snes | mesens_libretro | 9e4fdeb9, and patch 0001 |
| genesis | clownmdemu_libretro | 004044c2, and patch 0001 |
| gb, gbc, gba | mgba_libretro | 26b7884b, and patch 0001 |
| sg1000, masterSystem, gameGear | gearsystem_libretro | 82c7ed23 |
| pcEngine (HuCards only) | mednafen_pce_fast_libretro | 2e08e70f |
| ngp | mednafen_ngp_libretro | a50d5ac2 |
| wonderSwan | mednafen_wswan_libretro | 4b012958 |
| lynx | handy_libretro | bc55d462 |
| virtualBoy | mednafen_vb_libretro | 3d8052cf |
| atari7800 | prosystem_libretro | 8a880142 |

- The shared patches are the same on all three. Android's extra `clownmdemu-0002` only refreshes the converted colours
  after loading a state, and those aren't in the state, so it shouldn't put a game out of step.
- **Changing one of these pins or patches breaks online play until the iPhone and Windows change too.**
- Left out on purpose: PlayStation and DS (Windows runs recompilers, the iPhone interpreters), Atari 2600 (different
  revisions), Atari 5200 (an iPhone-only patch), MSX (keyboards aren't sent), Pokémon mini (its BIOS may differ).
- The `system` and `core` strings are the iPhone's, exactly. Compare `core` without regard to case.

## The lobby

`https://kestrel-lobby.kestrellab.workers.dev`: Kestrel Lab's own Cloudflare Worker. It sees room codes, names, network
addresses and the game's title and fingerprint. No game data passes through it.

1. The host sends `POST /rooms` and gets `{"code":"ABC234"}`: six characters from `ABCDEFGHJKLMNPQRSTUVWXYZ23456789`.
2. Everyone opens a WebSocket to `/rooms/<code>` and first sends
   `{"t":"hello","name":"…","app":"kestrel-android","v":1}`. Names are cut to 40 characters. Send a WebSocket ping every
   20 seconds.
3. The server sends:
   - `joined`: `you`, `host` (ids), `players`, and `iceServers` (one STUN address, and TURN logins made for this join)
   - `peer` (`id`, `name`), `left` (`id`), `full`
   - `signal`: `from`, `data`
4. To reach one player: `{"t":"signal","to":"<id>","data":{…}}`. The `data` between players:

| `kind` | From | Contents |
|---|---|---|
| `welcome` | host | `slot` 1 to 3, `token` (int32), `host` (name), `game`, `candidates` |
| `hello` | joiner | `candidates`. Sent once its own game is open and ready |
| `no` | joiner | `why`, when it can't play |
| `full` | host | no free slot |

`game` is `title`, `system`, `sha256`, `contentKey`, `size`, `core` and `options` (every core option's value, as text).
The host starts its game before it sends `welcome`, because `options` come from the running core. A joiner waits 20
seconds for `welcome`. After `candidates` arrive, each side tries to connect for 25 seconds.

**The same game** means an equal `sha256` or an equal `contentKey`:
- `sha256`: lower-case hex, for files up to 64 MB; otherwise null.
- `contentKey`: `crc:<CRC-32, 8 hex digits>:<size>` up to 512 MB; larger, `ends:<SHA-256 of the first MB and the last MB
  together>:<size>`.
- The iPhone takes both from the game file itself. For a zipped game, use the CRC and size of the game inside the zip, so
  that `contentKey` still matches a friend's unzipped copy.

## Connecting

One IPv4 UDP socket carries everything. `candidates` are `"1.2.3.4:5678"` strings: the local addresses, the internet
address from STUN (RFC 5389), and the relay address from TURN (RFC 5766: Allocate, CreatePermission, Send and Data
indications, refreshed every 4 minutes). Allow the other side's candidates on the relay before probing.

Both sides send a probe to every candidate every 100 ms, directly and, for internet addresses, through their own relay.
The first path that answers is used, and a direct path replaces a relayed one. A STUN packet has its top two bits clear
and the magic cookie `2112A442` at byte 4; Kestrel's own start with `C5`.

## Packets

All numbers are little-endian. Every packet starts with 7 bytes: `C5`, kind, sender's slot, token (int32). Drop anything
with another token, and anything from a slot that can't be talking to this device.

| Kind | After the 7 bytes |
|---|---|
| 1 probe, 2 probe answer | nothing |
| 3 inputs | see below |
| 4 reliable | sequence (int32, from 0), then one message |
| 5 acknowledge | sequence (int32) |
| 6 ping, 7 pong | 8 bytes the sender chooses; a pong returns them unchanged |

- Ping every 500 ms. Round trip: 80% of the old value, 20% of the new.
- Nothing heard for 10 seconds: that player is gone.
- Reliable: acknowledge every one, deliver in order, keep early ones (up to 4,096 ahead). At most 128 unanswered at once.
  Resend after twice the round trip, between 80 and 1,000 ms (200 ms before it is known).

### Inputs (kind 3)

| Byte | |
|---|---|
| 7 | generation, low byte |
| 8 to 11 | newest frame received from the other side (int32) |
| 12 to 15 | first frame in this packet (int32) |
| 16 on | up to 24 frames: a player mask byte, then for each player in it, lowest slot first, 12 bytes |

The 12 bytes: buttons (int32; bit n is `RETRO_DEVICE_ID_JOYPAD` n, 16 bits used), then left X, left Y, right X, right Y
(int16 each). Triggers, touch and keyboards aren't sent.

Send after every frame, and every 30 ms otherwise, always starting from the first frame the other side hasn't confirmed.
With nothing new, send the newest frame again. A joiner sends only its own slot. The host sends complete frames and
accepts only a player's own buttons from them. Ignore packets of another generation.

### Reliable messages (kind 4)

The first byte is the type.

| Type | From | Then |
|---|---|---|
| 10 hello | joiner | its name, UTF-8 |
| 12 begin | host | generation, state length, chunk count (int32 each) |
| 13 chunk | host | generation, index (int32 each), up to 1,000 bytes |
| 14 ready | joiner | generation (int32) |
| 15 go | host | generation (int32), input delay (byte), player mask (byte), then for each player in the mask a length byte and a name (60 bytes at most) |
| 16 check | host | generation, frame (int32 each), 8 bytes |
| 17 resync | joiner | nothing |
| 18 leave | either | nothing; sent three times without waiting |

The chunks joined together are one zlib stream (RFC 1950, with its header) of the core's state.

## Starting, and starting again

When a player joins or leaves, or a game drifts:

1. The host raises the generation, stops running frames, and takes its state between two frames. **It then loads that
   same state itself**: cores keep a little outside their states.
2. It sends begin and the chunks to everyone.
3. A joiner loads the state and answers ready. **The first time, it loads the state, runs one frame without picture or
   sound, and loads the state again**, so that what the core keeps outside its state comes from the host's game. (Windows measured that this alone leaves 27 bytes
   of PlayStation timing different at the first check, once a match: the host could load the same way. To decide with the
   others.)
4. When all are ready, the host sends go. Everyone starts from frame 0, with the first `delay` frames empty.

Input delay: half the worst round trip in frames, rounded up, plus 2; from 2 to 8. A round trip not yet measured counts as
60 ms. Alone in the room, the host has no delay.

Every 300 frames each device takes the first 8 bytes of the SHA-1 of its state, before running that frame. The host sends
its own. A joiner whose bytes differ asks for a resync, which the host ignores within 3 seconds of the last one. If one
player holds up a frame for 20 seconds, the host drops them.

## What Android's host needs

`host.cpp` has some of this. It doesn't yet have:

1. **A hook before each frame, on the emulation thread**: run this frame, or wait. While it waits, sound and the screen
   must not block, and leaving must still work.
2. **A state to and from memory**, between frames. `save` and `restore` use files, and `restore` also runs a frame, which
   would put the game out of step.
3. **Buttons from the session** for four ports, in place of `pads`, while a room is open. Read this device's player 1
   once a frame and send that. Touch pointer input has to read as nothing.
4. **A pad in every port** (`retro_set_controller_port_device`), whoever is sitting there. An empty port on one side makes
   the games differ.
5. **The host's options before the core loads**, and the final value of every option read back when hosting.
6. **No battery file for a joiner**: don't load one, and don't write one. Nor an automatic state on leaving.
7. **Off during a room**: fast-forward, rewind, run-ahead, loading states, cheats, and pausing that stops only one side.
8. **One extra frame** in a pass when this game is behind (frames confirmed past `frame + delay + 2`).
9. **Frame pacing by the core's own rate**, not the screen's.

`NetplaySession` is the room (lobby, socket, lockstep), with its own threads and a 15 ms ticker under one lock:

- `host(game, name)` and `join(code, name)` return at once. Everything after that shows in `status`.
- The host calls `attach(options, frameRate)` once its core runs. A joiner waits for `FOUND`, looks for `status.game`, and
  calls `accept()` once its own game is open with the host's options, or `decline(why, problem)`.
- For every frame, on the emulation thread: `before(game)`, `pads()`, the frame, `after()`. 0 from `before` means ask again in
  a moment; 2 means run this frame, then ask again at once.
- `leave()` may come from any thread. After `ENDED`, `before` answers 1 and this device is player 1, so the game goes on alone.

With no room open the cost should be one null check a frame, so nothing else slows down.

Android stops an app's connections once it is out of sight, so leaving the app ends the room for that player. Say so on
screen.

## Link cable rooms (Android only, for now)

A Game Boy or Game Boy Color link cable between two devices (`netplay/LinkSession.kt`, `emulation/LinkCable.kt`,
`cores/patches/mgba-0002-link-cable.patch`). Each device plays its own game, with its own save and at its own pace: nothing
is in step but the cable's bytes. The lobby, the addresses, the probes, the relay and pings are a room's, as above, for two
players only; normal rooms are unchanged.

- The host's `welcome` has `"link": 1`, and its `game` has `"system": "gbLink"`, the host's title and no fingerprints, so an
  app without cables declines it ("can't play this console online"). The joiner's `hello` has `"link": 1` and its own `game`.
  A cable joiner given a normal room's welcome declines it.
- Packets after the 7 bytes: 40 bytes (the stream offset of the first byte, int32, then up to 512 bytes), 41 taken (the
  offset of the next byte wanted, int32), 42 leave (sent three times). Every byte not yet taken is sent again after one and a
  half round trips (40 to 1,000 ms). Probes, pings and pongs as in a room.
- The cable in the core: the side whose game clocks a transfer (SC = $81) sends its SB and runs on until the other side's
  byte comes back, which then ends its transfer. The other side answers with its SB as soon as its game is ready
  (SC = $80); if it isn't within about two frames it answers $FF and takes nothing. Two that clock at once take each other's
  byte. One byte goes each way for each transfer, so the stream stays paired however late the network is.
- The cable is in only while the friend is connected: until then a game clocking a transfer gets $FF, as with no cable.
  Run-ahead is off while it is in (its hidden frames would send bytes twice).
- Each byte costs a round trip, so a Pokémon trade over the internet takes longer than over a real cable, but games that
  wait for the other side work. Games that send a byte every frame, at speed, will lag.
- Not yet: the Game Boy Advance's cable (up to four players, 16 bits each way, clocked by the master's timer: its games
  give up far sooner than the Game Boy's when the answer is late), and the iPhone and PC apps.

## Counters in the states

Some cores keep a counter in their states that loading doesn't put back, so every check differs though the games play alike:
Gearsystem (SG-1000, Master System, Game Gear), Handy, and Mednafen's Virtual Boy and WonderSwan in our own test programs.
Sending the game again can't help, and it stops the game for a moment. So after a sending that didn't help, the next waits 20
seconds, then 40, 80 and so on; a check that matches starts this over. The joiner holds back its requests this way, and the
host holds back its answers, for friends whose app asks at every check. Nothing in the packets differs.

## Tests

`gradle :app:testDebugUnitTest` plays whole rooms with a made-up game whose state depends on every button ever pressed: two to
four players, 20% of packets lost and the rest up to 60 ms late, players coming and going, a game that drifts, and a relay
when nothing direct gets through. Two of them play with the Windows app's own code (`tools/netplay-windows`), as host and as
joiner. `[live]` in a commit message adds one with the real lobby and relay. None of this shows that a core is exact, how it
runs on a phone, or that mobile networks let it through.

## Before offering it

- The iPhone and Windows accept any `app` name that speaks this protocol. Their messages say "PC" and "iPhone", so an
  Android player will be called one of those until they change.
- Test each console for drift with our own test programs: Android with Android, then with Windows, then with an iPhone.
  Identical states across the phone's ARM build and the PC's x64 build are expected, not proven here. The checks every 300
  frames show it: no resync in ten minutes is the mark to reach.
- Then test over mobile data, where the relay is most likely to be needed.
