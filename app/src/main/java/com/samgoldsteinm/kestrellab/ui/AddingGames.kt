package com.samgoldsteinm.kestrellab.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.samgoldsteinm.kestrellab.App
import com.samgoldsteinm.kestrellab.Page
import com.samgoldsteinm.kestrellab.emulation.PackPlan
import com.samgoldsteinm.kestrellab.library.ArcadeSets
import com.samgoldsteinm.kestrellab.library.Discs
import com.samgoldsteinm.kestrellab.library.GameSystem
import com.samgoldsteinm.kestrellab.library.Places
import com.samgoldsteinm.kestrellab.library.SystemFiles

/**
 * Help › Adding games: how games get in, what archives are opened, each console's files and which need a file from the
 * console itself, and HD texture packs. The console list is made from the app's own lists, so it never says more than
 * the app does.
 */
@Composable
fun AddingGamesScreen() {
    val context = LocalContext.current
    val games = rememberAddGames()
    var open by remember { mutableStateOf<GameSystem?>(null) }
    SettingsPage("Adding games") {
        Card("Your own games", "Kestrel Lab never includes, finds or downloads games, BIOS, firmware or keys.") {
            Txt("Add the games you own in one of three ways. Choose files: single games, zips, or 7z, tar, gzip, xz and bzip2 archives, with a password or not. " +
                "Add a folder: Kestrel Lab looks through it now and each time it starts, and plays the games where they are. Or copy them by hand into the Games folder " +
                "in ${Places.shown("Internal storage", context.packageName)}.\n\n" +
                "When you choose files, you see what was found first: each game with its console, which you can change or leave out, and what can't be used, with the reason. " +
                "Games in a plain zip are played from inside it. Other archives are unpacked into Games, Unpacked, and only what you keep stays. RAR files can't be opened: " +
                "unpack them with another app first.", 14f, weight = 500, colour = Wafer.copy(alpha = 0.82f), modifier = Modifier.padding(vertical = 8.dp))
            LinkRow("Choose files") { games.files() }
            LinkRow("Add a folder") { games.folder() }
            LinkRow("Add files", "Saves, save states, texture packs and system files too") { App.open(Page.AddFiles) }
            LinkRow("Games from Google Drive", "Any folder in your Drive") { App.open(Page.DriveGames) }
        }
        Card("System files", "Only from consoles of your own.") {
            Txt("Most consoles need nothing but the game. A few need a file from the console itself, such as its startup program (BIOS), firmware or keys, and some games " +
                "of a few others do. Add yours in Settings, System files, or with your games: they are recognised by name and kept for their console.",
                14f, weight = 500, colour = Wafer.copy(alpha = 0.82f), modifier = Modifier.padding(vertical = 8.dp))
            LinkRow("System files", "What each console can use, and what is there") { App.open(Page.SystemFiles) }
        }
        Card("Each console", "Tap one for its files.") {
            GameSystem.entries.forEach { system ->
                val files = SystemFiles.all.filter { it.system == system }
                val needs = files.filter { it.needed }
                val note = when {
                    system == GameSystem.Ps2 -> "Needs the BIOS of your own PlayStation 2"
                    system == GameSystem.Vita -> "Needs the firmware of your own Vita"
                    system.experimental -> "Experimental. Needs the keys and firmware of your own console"
                    system == GameSystem.NeoGeo -> "Needs aes.zip or neogeo.zip"
                    system == GameSystem.Saturn -> "Needs a Saturn BIOS"
                    system == GameSystem.Arcade -> "MAME ${ArcadeSets.mameVersion} ROM sets, as zips"
                    system == GameSystem.Naomi -> "Needs naomi.zip, from MAME"
                    needs.isNotEmpty() -> "Needs ${needs.joinToString(" and ") { it.name }}"
                    else -> "Plays without anything else"
                }
                LinkRow(system.label, note) { open = if (open == system) null else system }
                if (open == system) Column(Modifier.padding(start = 16.dp, bottom = 10.dp)) {
                    val endings = system.extensions.sorted().joinToString(", ") { ".$it" }
                    Txt(when {
                        system == GameSystem.Switch || system == GameSystem.Switch2 -> (if (system == GameSystem.Switch2) "Files: .nup, .nsp, .xci, .nca, .nro and .nso" else "Files: .nsp, .xci, .nca, .nro and .nso") +
                            ", read where they are. A .nup is always a Switch 2 game. The other files end the same for both consoles: " +
                            "keep Switch 2 games in a folder named Switch 2, or move a game to the other console on its page. Experimental: the emulator is only in some builds, " +
                            "for 64-bit ARM phones and tablets, and online rooms are not offered."
                        system == GameSystem.Arcade -> "Each game is a zip with MAME's name for it, such as sf2.zip or mslug.zip, from MAME ${ArcadeSets.mameVersion}: " +
                            "sets from another MAME version may not start, and the game then says which files are missing or wrong. A renamed zip is found by the ROMs inside. " +
                            "A clone needs its parent's zip beside it, and many games need a BIOS or device set too, such as neogeo.zip or qsound_hle.zip: add those like " +
                            "games, and they are kept in System files. A game on a disc (CPS3) needs its .chd, with MAME's name, in a folder named after the game beside it. " +
                            "Zips only: 7z sets have to be repacked as zips."
                        system == GameSystem.Naomi || system == GameSystem.Atomiswave -> "Each game is a zip with MAME's name for it, played on the Dreamcast's emulator " +
                            "with the board's BIOS set from MAME (${if (system == GameSystem.Naomi) "naomi.zip, or naomi2.zip and naomigd.zip for those boards" else "awbios.zip"}) in System files. " +
                            if (system == GameSystem.Naomi) "A GD-ROM game's disc (gdl-0010.chd and the like) goes in a folder named after the game beside its zip, or in System files." else ""
                        system in Discs.systems && endings.isNotEmpty() -> "Files: $endings, and disc images such as .cue, .chd and .iso."
                        system in Discs.systems -> "Disc images, such as .cue, .chd and .iso."
                        endings.isNotEmpty() -> "Files: $endings."
                        else -> "Its games are recognised by the folder they are in, named for the console."
                    }, 13f, weight = 500, colour = Wafer.copy(alpha = 0.75f))
                    files.forEach { file ->
                        Txt("${file.name}: ${file.about}" + if (file.needed) " (needed)" else " (optional)", 13f, weight = 500, colour = Wafer.copy(alpha = 0.75f),
                            modifier = Modifier.padding(top = 4.dp))
                    }
                    SystemFiles.missing(system)?.let { Txt(it, 13f, weight = 600, colour = colours.v, modifier = Modifier.padding(top = 4.dp)) }
                }
            }
        }
        Card("HD texture packs", "GameCube, Wii, PSP, 3DS, Nintendo 64 and PS2.") {
            Txt("Some emulators can swap a game's textures for sharper ones made by fans. Open the game's page and add its pack, as a zip, a 7z or a folder, " +
                "or add the pack in Add files, which works out which game it is for. Consoles that take packs: ${PackPlan.systems.joinToString(", ") { it.label }}. " +
                "Packs are kept in Kestrel Lab's Texture Packs folder, a folder for each console, each pack named with its game's ID: a PS2 game's serial, " +
                "such as SLUS-20946, with its pictures in replacements. Kestrel Lab never downloads packs: use packs you have.",
                14f, weight = 500, colour = Wafer.copy(alpha = 0.82f), modifier = Modifier.padding(vertical = 8.dp))
        }
    }
}
