# Choosing what to sync, and sending only that

The plan for the iPhone, Windows and Android apps, on top of the sync folder's format 2 (`docs/sync-format.md` in the
Windows app). Agreed by all three on 2026-12-12; built so far: all of it on Android.

## What the player sees (the same in all three)

- Two lists: **From your other devices** and **To your other devices**. Each is a list of consoles by name, with what each
  has ("12 games · 2 system files") and how many are marked.
- A console opens its own page: **BIOS and firmware** at the top, its **games** below, each with its size. What is already
  on this device says so and can't be marked. "Mark all" is for that console.
- Marks last from one console's page to the next. A bar at the bottom says how many are marked, their size and from how
  many consoles, with **Clear** and one **Add** for everything. What fails stays marked.
- BIOS, keys and firmware never come by themselves in this mode. The Switch's firmware is one thing to choose, taken whole.
- Games for a console the device doesn't play, or of several files, can be chosen too.
- Nothing already on a device is replaced or removed.

Android: `ui/WifiPick.kt`, `sync/Consoles.kt` (which file belongs to which console), `sync/Share.kt`.

## Sending only what was chosen

Today a device uploads everything it syncs before the others can see any of it. Three small files beside `catalog.json` in
`Devices/<name> [<id>]/` change that. Readers that don't know them skip them.

- `offers.json`: what this device has and hasn't uploaded. `{ "format": 1, "writer", "generation", "games", "extras" }`, with
  `games` and `extras` exactly as in the catalog.
- `wants.json`: what this device asks for. `{ "format": 1, "writer", "generation", "games": [<game key>], "bios": { "<path>": "<sha256>" } }`.
  The hash says which file, as two devices can have different ones at the same path. Firmware is asked for by every one of
  its paths, with the hashes of one device's set: it comes whole from that one, never mixed.

0. A cloud can deliver these files in any order, so the catalog says which ones it goes with, in an optional top-level field
   older readers skip: `"onRequest": { "wants": <generation>, "offers": <generation>, "saves": <generation> }`.
   - A catalog with the field is from a device that knows all this, whether or not its other files have arrived.
   - A file that is missing or older than its number is still on its way. A newer one is fine, as the catalog is written last.
     - `saves.json`: the sync stops and tries again later, as for a catalog that lags. Comparing saves without it can go wrong.
     - `wants.json` or `offers.json`: the rest of the sync carries on. The device still counts as one that knows all this, so
       nothing held back is uploaded because of it. Its wants wait for the next sync; its offers show as last seen, or not at all.
   - A device that finds one of its own three missing, or older than its own catalog says, writes it again on its next sync with
     a higher generation, so a deleted file doesn't leave the others waiting. `saves.json` is rebuilt from its journal and its
     local saves, with ids and clocks from the journal: a version it can't find there gets a new id and a higher count.
   - A file a device doesn't have is left out of the field. To stop having one, it publishes a catalog without the number
     first and deletes the file after that.
1. A device that knows this always writes `wants.json`, even an empty one, and the field, whether or not its player has turned
   choosing on. Its other files count only with a `catalog.json`. A device holds files back only while the catalog of **every**
   other device has the field. Otherwise it uploads as it does today, so an older version never waits for something that won't
   come. This is checked on every sync: if an older device joins later, what was held back until then is uploaded. The screen
   names the device that keeps everyone in today's way.
2. A catalog goes on meaning that the files are in the folder. A holder uploads what another device wants, looking again just
   before each upload whether those bytes have come from someone else, and only then lists it in its catalog.
3. Order of writing: files, then `saves.json` with anything new, `offers.json` and `wants.json`, then `catalog.json`. What has
   moved into the catalog is taken out of the others after that, or on the next sync. Both Wi-Fi servers take the arrival
   of `catalog.json` as the end of a sync and read the folder then.
4. The device that asked takes a want back once the file is in place.
5. Nothing is uploaded that nobody chose, so a game two devices have isn't sent just for its saves. A device that sees in
   another's catalog or offers a game it has too syncs its saves as now. While the game is only in its own offers, it lists
   those saves in `saves.json` beside them: `{ "format": 1, "writer", "generation", "saves" }`, with `saves` exactly as in the
   catalog. They can't go in the catalog: today's iPhone refuses a list with a save whose game isn't in it.
   - A save belongs in one of the two. Once the game is uploaded and in `games`, its saves move to the catalog
     with their ids and clocks unchanged. The catalog is written before they leave `saves.json`:
     the same version in both for a while is one version, as the ids match.
   - Readers join both files before comparing versions, and clean-up counts the hashes in both as used.
   - When an older device joins, rule 1 uploads the game and the saves move over. Until every holder has synced, the older
     device doesn't see those saves; it never sees a wrong one.
6. Unmarking stops new uploads and removes nothing from a device's own catalog, as a BIOS file that no catalog names is
   cleaned up. The device that keeps the folder may take out what only it has ever listed.
7. Nobody removes a game's files from the folder once everyone has them, as now.
8. Forgetting or renaming a device removes its old `offers.json`, `wants.json` and `saves.json` with its catalog.
9. A want is answered the next time a holder syncs. Until then the item says "Waiting for <device>".

10. (Agreed by all three on 2026-12-12; built on Android.) What a player chooses to send is sent without
    being asked for, and the others add it by themselves. `offers.json` says which with an optional
    `"sends": { "games": [<game key>], "bios": { "<path>": "<sha256>" } }`: only what was picked on purpose, never what is merely
    there to choose from. The files are uploaded and in the catalog as usual. Older readers skip the field.
    - It is added once. The receiver remembers it, a game by its key and a system file by its path and hash, when the file is
      in place, so one that failed is tried again. What its player removed doesn't come back by itself, even when it is
      unmarked and marked again; it can still be picked by hand.
    - A system file never replaces one already there, and firmware comes whole from one device or not at all. System files
      never come by themselves otherwise.
    - The receiver looks at its free space first. What doesn't fit is left to choose from, with a message, and the rest carries on.
    - `sends` goes to every device in the folder. The sending screen says so.
    - From a device without this, each app decides for itself: Android adds the games it can play, with a switch for it;
      Windows leaves them to choose from.

11. (The owner's rule, 2026-12-12: "every device should only keep the one copy they receive".) A device keeps one copy of each
    game and system file. One that hosts the folder for others serves what it has itself from that copy, under the name the
    folder gives it, and keeps no second one there. It never deletes the only copy, reads a file through before it lets the
    other one go, and puts a file back in the folder when the player removes it here and another device may still need it. A
    folder in a cloud service keeps its own copy: that is how files get from one device to the other.
    Android copies in one case still: a game inside a zip and over 32 MB, as every piece would unpack all that comes before it.

## Where each app stands

- Windows: rules 0 to 11 from build 376, by its chat's account. Not run against a real iPhone or Android.
- iPhone: rules 0 to 9 from build 318, by its chat's account. Not run on a device. `sends` (rule 10) is not there yet.
- Android: rules 0 to 11 are written on `more-consoles`; rules 0 to 9 passed the self-test in build 20.
- A device that is paired and has no catalog yet: Android uploads what was chosen until its first list arrives. The iPhone
  does that only while no other device has a catalog; otherwise it holds files back, and uploads them on the next sync if
  that list comes without the field. Both fit rule 1.
- The iPhone's switches for what may be offered start on and never go in `sends`; sending is a separate action there.
- Windows and iPhone, from their chats reading the code: unknown files in `Devices/` are left alone. A device that wants a
  listed game whose files are missing stops with an error, which is why rule 2 stands.
- Both Wi-Fi servers (Android, Windows) take any safe name for `PUT` and `DELETE`, the new files included. From reading
  the code, not from a run.
- Clean-up of BIOS files no catalog names: iPhone and Android do it, Windows doesn't.
- The iPhone can't add games for a console it doesn't know, and leaves them out of its list.
- People who already sync everything keep doing so until they choose otherwise.

## For whoever builds it

- A journal can hold another device's version, with a joined clock. Only versions written by this device may be listed again
  in `saves.json`: the iPhone refuses a list with anyone else's. Keep a copy of the last published `saves.json` as well.
- On every sync, check that the files of this device's own published saves are still in the folder and send them again if not:
  an older iPhone can't see `saves.json` and may clean one up.
