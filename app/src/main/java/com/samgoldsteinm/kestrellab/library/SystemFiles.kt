package com.samgoldsteinm.kestrellab.library

import android.net.Uri
import android.provider.OpenableColumns
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import com.samgoldsteinm.kestrellab.KestrelApp
import com.samgoldsteinm.kestrellab.emulation.StartupScreens
import java.io.ByteArrayOutputStream
import java.io.File

/** A file from a console itself, which only the player can supply. Kestrel Lab never includes, finds or fetches one. */
class SystemFile(val name: String, val system: GameSystem, val needed: Boolean, val about: String, vararg val alsoCalled: String) {
    /** How big the console's own file is, in words ("16 KB"); empty when it varies. */
    var size = ""
        private set
    fun size(words: String) = apply { size = words }
}

object SystemFiles {
    private const val MOST = 32 shl 20
    /** What the files that only show the console's start-up screen say (StartupScreens). */
    private const val START = "Optional: shows the console's start-up screen"

    val all = listOf(
        SystemFile("sl31253.bin", GameSystem.ChannelF, true, "The console's first chip").size("1 KB"),
        SystemFile("sl31254.bin", GameSystem.ChannelF, true, "The console's second chip").size("1 KB"),
        SystemFile("o2rom.bin", GameSystem.Odyssey2, true, "The console's startup program").size("1 KB"),
        SystemFile("exec.bin", GameSystem.Intellivision, true, "The Executive").size("8 KB"),
        SystemFile("grom.bin", GameSystem.Intellivision, true, "The graphics chip").size("2 KB"),
        SystemFile("bioscv.rom", GameSystem.CreatiVision, true, "The console's startup program").size("2 KB"),
        SystemFile("colecovision.rom", GameSystem.ColecoVision, true, "The console's startup program", "coleco.rom").size("8 KB"),
        // Famicom Disk System games (.fds) start on the Disk System's own program; cartridges don't need it.
        SystemFile("disksys.rom", GameSystem.Nes, false, "The Famicom Disk System's startup program, for its games (.fds)").size("8 KB"),
        SystemFile("5200.rom", GameSystem.Atari5200, false, "A few games need it").size("2 KB"),
        SystemFile("upd7801g.s01", GameSystem.SuperCassetteVision, true, "The console's startup program").size("4 KB"),
        SystemFile("bios.sms", GameSystem.MasterSystem, false, START).size("8 KB to 256 KB"),
        // The 7800's, Saturn's, Neo Geo's and Pokémon Mini's emulators show the start-up screen whenever the file is there.
        SystemFile("7800 BIOS (U).rom", GameSystem.Atari7800, false, "$START, for American games, whenever it is here").size("4 KB"),
        SystemFile("7800 BIOS (E).rom", GameSystem.Atari7800, false, "$START, for European games, whenever it is here").size("16 KB"),
        SystemFile("sega_101.bin", GameSystem.Saturn, false, "For Japanese games. Either this or mpr-17933.bin is needed. Shows the start-up screen").size("512 KB"),
        SystemFile("mpr-17933.bin", GameSystem.Saturn, false, "For American and European games. Either this or sega_101.bin is needed. Shows the start-up screen").size("512 KB"),
        SystemFile("scph5500.bin", GameSystem.Ps1, false, "For Japanese games. A few games need it, and it shows the console's start-up screen", "scph7000.bin").size("512 KB"),
        SystemFile("scph5501.bin", GameSystem.Ps1, false, "For American games. A few games need it, and it shows the console's start-up screen", "scph1001.bin", "scph7001.bin", "scph101.bin").size("512 KB"),
        SystemFile("scph5502.bin", GameSystem.Ps1, false, "For European games. A few games need it, and it shows the console's start-up screen", "scph7002.bin").size("512 KB"),
        // Where Flycast looks: the dc folder. Its flash (the console's settings) is dc_nvmem.bin, made by Flycast when there is none.
        SystemFile(StartupScreens.DC_BOOT, GameSystem.Dreamcast, false, "$START, and helps a few games", "dc_boot.bin", "dc_bios.bin").size("2 MB"),
        SystemFile("dc/dc_nvmem.bin", GameSystem.Dreamcast, false, "The console's settings memory, with dc_boot.bin. Optional: the emulator keeps its own here otherwise",
            "dc_flash.bin", "dc_nvmem.bin").size("128 KB"),
        // The arcade boards' BIOS sets, by MAME's names, where Flycast looks for them (the dc folder).
        SystemFile("dc/naomi.zip", GameSystem.Naomi, false, "The NAOMI board's BIOS. Most NAOMI games need it", "naomi.zip"),
        // GD-ROM games' discs are kept too (ArcadeSets.systemFiles), as MAME names them.
        SystemFile("dc/naomi2.zip", GameSystem.Naomi, false, "The NAOMI 2 board's BIOS, for its games", "naomi2.zip"),
        SystemFile("dc/naomigd.zip", GameSystem.Naomi, false, "The GD-ROM board's BIOS, for games on a disc", "naomigd.zip"),
        SystemFile("dc/hod2bios.zip", GameSystem.Naomi, false, "For The House of the Dead 2", "hod2bios.zip"),
        SystemFile("dc/f355bios.zip", GameSystem.Naomi, false, "For Ferrari F355 Challenge", "f355bios.zip"),
        SystemFile("dc/f355dlx.zip", GameSystem.Naomi, false, "For Ferrari F355 Challenge's deluxe cabinet", "f355dlx.zip"),
        SystemFile("dc/airlbios.zip", GameSystem.Naomi, false, "For Airline Pilots", "airlbios.zip"),
        SystemFile("dc/awbios.zip", GameSystem.Atomiswave, true, "The Atomiswave board's BIOS", "awbios.zip"),
        SystemFile("lynxboot.img", GameSystem.Lynx, false, "A few games need it").size("512 bytes"),
        SystemFile("bios.gg", GameSystem.GameGear, false, START).size("1 KB"),
        SystemFile("aes.zip", GameSystem.NeoGeo, false, "The home console. Either this or neogeo.zip is needed"),
        SystemFile("neogeo.zip", GameSystem.NeoGeo, false, "The arcade machine. Either this or aes.zip is needed"),
        // Played as the CDZ, which needs only this; the first models' neocd.zip would need it as well.
        SystemFile("neocdz.zip", GameSystem.NeoGeoCd, true, "The CDZ's startup program"),
        SystemFile("bios.min", GameSystem.PokemonMini, false, "$START whenever it is here").size("4 KB"),
        SystemFile("bios7.bin", GameSystem.Ds, false, "Optional, all three together: they show the DS's start-up screen and menu, and help the few games that need them", "biosnds7.rom").size("16 KB"),
        SystemFile("bios9.bin", GameSystem.Ds, false, "Optional, all three together: they show the DS's start-up screen and menu, and help the few games that need them", "biosnds9.rom").size("4 KB"),
        SystemFile("firmware.bin", GameSystem.Ds, false, "Optional, all three together: they show the DS's start-up screen and menu, and help the few games that need them").size("256 KB (128 KB to 512 KB)"),
        // mGBA's names; SameBoy's and others' are taken too, and kept under these.
        SystemFile("gb_bios.bin", GameSystem.GameBoy, false, "$START. The Game Boy's own", "dmg_boot.bin", "dmg_rom.bin", "gb_boot.bin").size("256 bytes"),
        SystemFile("sgb_bios.bin", GameSystem.GameBoy, false, "$START. The Super Game Boy's, for its games", "sgb_boot.bin", "sgb_rom.bin").size("256 bytes"),
        SystemFile("gbc_bios.bin", GameSystem.GameBoyColor, false, "$START. The Game Boy Color's, for its games and the Game Boy games made for it",
            "cgb_boot.bin", "cgb_bios.bin", "gbc_boot.bin").size("2.25 KB"),
        SystemFile("gba_bios.bin", GameSystem.GameBoyAdvance, false, "$START, and helps a few games", "gba_bios.rom", "gba.bin").size("16 KB"),
        // Any name: Kestrel Lab knows an IPL by its contents (StartupScreens.ipl), and which of the two it is.
        SystemFile("GC/USA/IPL.bin", GameSystem.GameCube, false, "NTSC, for American and Japanese games. $START. Any name").size("2 MB"),
        SystemFile("GC/EUR/IPL.bin", GameSystem.GameCube, false, "PAL, for European games. $START. Any name").size("2 MB"),
        SystemFile("MSX2P.rom", GameSystem.Msx, false, "Your MSX2+'s own startup program, for disks and tapes").size("32 KB"),
        SystemFile("MSX2PEXT.rom", GameSystem.Msx, false, "Its extension, with the one above").size("16 KB"),
        SystemFile("PANASONICDISK.rom", GameSystem.Msx, false, "Its disk drive's, with the two above").size("16 KB"),
        SystemFile("pcfx.rom", GameSystem.PcFx, true, "The console's startup program").size("1 MB"),
        // The home computers' own ROMs, where their emulators look: VICE in vice/<machine>, AppleWin in applewin.
        SystemFile("vice/C64/kernal-901227-03.bin", GameSystem.C64, true, "The C64's KERNAL", "kernal-901227-03.bin").size("8 KB"),
        SystemFile("vice/C64/basic-901226-01.bin", GameSystem.C64, true, "The C64's BASIC", "basic-901226-01.bin").size("8 KB"),
        SystemFile("vice/C64/chargen-901225-01.bin", GameSystem.C64, true, "The C64's characters", "chargen-901225-01.bin").size("4 KB"),
        SystemFile("vice/DRIVES/dos1541ii-251968-03.bin", GameSystem.C64, false, "The 1541-II disk drive's own program, for disks, on the C64, VIC-20 and Plus/4",
            "dos1541ii-251968-03.bin", "dos1541-325302-01+901229-05.bin").size("16 KB"),
        SystemFile("kick34005.A500", GameSystem.Amiga, false, "The Amiga 500's Kickstart 1.3, which most games were made for. Without one, AROS, which comes with the emulator").size("256 KB"),
        SystemFile("kick40068.A1200", GameSystem.Amiga, false, "The Amiga 1200's Kickstart 3.1, for its games (AGA)").size("512 KB"),
        SystemFile("vice/PET/kernal-4.901465-22.bin", GameSystem.Pet, true, "The PET's KERNAL", "kernal-4.901465-22.bin").size("4 KB"),
        SystemFile("vice/PET/basic-4.901465-23-20-21.bin", GameSystem.Pet, true, "The PET's BASIC 4", "basic-4.901465-23-20-21.bin").size("12 KB"),
        SystemFile("vice/PET/edit-4-80-b-50Hz.901474-04_.bin", GameSystem.Pet, true, "The 8032's screen editor", "edit-4-80-b-50Hz.901474-04_.bin").size("2 KB"),
        SystemFile("vice/PET/characters-2.901447-10.bin", GameSystem.Pet, true, "The PET's characters", "characters-2.901447-10.bin").size("2 KB"),
        SystemFile("vice/DRIVES/dos2031-901484-03+05.bin", GameSystem.Pet, false, "The 2031 disk drive's own program, for disks", "dos2031-901484-03+05.bin").size("16 KB"),
        SystemFile("applewin/Apple2e_Enhanced.rom", GameSystem.AppleII, true, "The enhanced Apple //e's own program", "Apple2e_Enhanced.rom").size("16 KB"),
        SystemFile("applewin/Apple2e_Enhanced_Video.rom", GameSystem.AppleII, true, "Its characters", "Apple2e_Enhanced_Video.rom").size("4 KB"),
        SystemFile("applewin/DISK2.rom", GameSystem.AppleII, true, "The Disk II card's own program, for disks", "DISK2.rom").size("256 bytes"),
        SystemFile("ATARIXL.ROM", GameSystem.Atari8bit, false, "The XL and XE's own system. Without it, Altirra's, which comes with the emulator").size("16 KB"),
        SystemFile("ATARIBAS.ROM", GameSystem.Atari8bit, false, "Atari BASIC. Without it, Altirra's").size("8 KB"),
        SystemFile("vice/VIC20/kernal.901486-07.bin", GameSystem.Vic20, true, "The VIC-20's KERNAL", "kernal.901486-07.bin").size("8 KB"),
        SystemFile("vice/VIC20/basic-901486-01.bin", GameSystem.Vic20, true, "The VIC-20's BASIC", "basic-901486-01.bin").size("8 KB"),
        SystemFile("vice/VIC20/chargen-901460-03.bin", GameSystem.Vic20, true, "The VIC-20's characters", "chargen-901460-03.bin").size("4 KB"),
        SystemFile("128p-0.rom", GameSystem.ZxSpectrum, false, "The Pentagon 128's own program, for TR-DOS disks (.trd, .scl), with the two below").size("16 KB"),
        SystemFile("128p-1.rom", GameSystem.ZxSpectrum, false, "Its second half").size("16 KB"),
        SystemFile("trdos.rom", GameSystem.ZxSpectrum, false, "The Beta Disk's TR-DOS").size("16 KB"),
        SystemFile("xmil/IPLROM.X1", GameSystem.X1, true, "The X1's own startup program", "IPLROM.X1").size("32 KB"),
        SystemFile("np2kai/font.rom", GameSystem.Pc98, false, "The PC-98's characters, for Japanese text", "font.rom", "FONT.ROM").size("288 KB"),
        SystemFile("np2kai/bios.rom", GameSystem.Pc98, false, "The PC-98's BIOS. Without it, the emulator's own", "bios.rom", "BIOS.ROM").size("96 KB"),
        SystemFile("np2kai/itf.rom", GameSystem.Pc98, false, "Its start-up check, with the BIOS", "itf.rom", "ITF.ROM").size("32 KB"),
        SystemFile("np2kai/sound.rom", GameSystem.Pc98, false, "Its sound board's", "sound.rom", "SOUND.ROM").size("16 KB"),
        SystemFile("vice/PLUS4/kernal-318004-05.bin", GameSystem.Plus4, true, "The Plus/4's KERNAL", "kernal-318004-05.bin").size("16 KB"),
        SystemFile("vice/PLUS4/basic-318006-01.bin", GameSystem.Plus4, true, "The Plus/4's BASIC", "basic-318006-01.bin").size("16 KB"),
        SystemFile("vice/PLUS4/3plus1-317053-01.bin", GameSystem.Plus4, true, "Its built-in programs, first half", "3plus1-317053-01.bin").size("16 KB"),
        SystemFile("vice/PLUS4/3plus1-317054-01.bin", GameSystem.Plus4, true, "Its built-in programs, second half", "3plus1-317054-01.bin").size("16 KB"),
        SystemFile("MacII.ROM", GameSystem.Mac, true, "The Macintosh II's own ROM").size("256 KB"),
        SystemFile("vice/C128/kernal-318020-05.bin", GameSystem.C128, true, "The C128's KERNAL", "kernal-318020-05.bin").size("16 KB"),
        SystemFile("vice/C128/basiclo-318018-04.bin", GameSystem.C128, true, "The C128's BASIC, first half", "basiclo-318018-04.bin").size("16 KB"),
        SystemFile("vice/C128/basichi-318019-04.bin", GameSystem.C128, true, "The C128's BASIC, second half", "basichi-318019-04.bin").size("16 KB"),
        SystemFile("vice/C128/chargen-390059-01.bin", GameSystem.C128, true, "The C128's characters", "chargen-390059-01.bin").size("8 KB"),
        SystemFile("vice/DRIVES/dos1571-310654-05.bin", GameSystem.C128, false, "The 1571 disk drive's own program, for disks", "dos1571-310654-05.bin").size("32 KB"),
        SystemFile("tos.img", GameSystem.AtariSt, true, "The ST's TOS, from your own ST", "tos-own.img").size("192 KB"),
        SystemFile("Cemu/keys.txt", GameSystem.WiiU, false, "Your console's disc keys, for disc images (.wud, .wux)", "keys.txt"),
        SystemFile(N3ds.KEYS, GameSystem.N3ds, false, "Only for encrypted games. Kestrel Lab decrypts them once on this device with these keys, " +
            "dumped from your own 3DS. Decrypted games run without it.", "aes_keys.txt"),
        SystemFile(N3ds.SEEDS, GameSystem.N3ds, false, "Only for encrypted games that use a seed (some downloaded games): a seeddb.bin, or a game's " +
            "own seed file named after its title ID (00040000001BEF00.dat). Seeds you add are kept together.", "seeddb.bin"),
    ) + SwitchFiles.files()

    /** A PlayStation 2 BIOS keeps the player's own name for it, as on the iPhone: any will do, from a console of any region. */
    const val PS2 = "pcsx2/bios"
    /** The MSX2+ machine's ROMs, for disks and tapes; cartridges start with C-BIOS, which comes with the app. */
    val MSX = listOf("MSX2P.rom", "MSX2PEXT.rom", "PANASONICDISK.rom")
    private const val PS2_SIZE = 4L shl 20
    private fun ps2File(path: String) = SystemFile(path, GameSystem.Ps2, true, "The console's startup program, which shows its start-up screen too. A 4 MB file from your own console, whatever its name").size("4 MB")
    private fun ps2() = File(folder, PS2).listFiles { file -> file.isFile && file.length() == PS2_SIZE }.orEmpty().map { "$PS2/${it.name}" }.sorted()

    /** Every file a console here can use, and each PlayStation 2 BIOS there is. Off the main thread where it matters. */
    fun listed(): List<SystemFile> {
        settle()
        return all + ps2().map(::ps2File).ifEmpty { listOf(ps2File("PS2 BIOS")) } + ArcadeSets.systemFiles()
    }

    /** The Dreamcast's files from before they went where its emulator looks (the dc folder). */
    fun settle() {
        for ((old, new) in listOf("dc_boot.bin" to StartupScreens.DC_BOOT, "dc_flash.bin" to "dc/dc_nvmem.bin")) {
            val was = File(folder, old)
            val now = File(folder, new)
            if (was.isFile && !now.exists()) { now.parentFile?.mkdirs(); was.renameTo(now) }
        }
    }

    /** Worth opening to see whether it is a PlayStation 2 BIOS. */
    fun mayBePs2(name: String, size: Long) = size == PS2_SIZE && name.substringAfterLast('.', "").lowercase() in setOf("bin", "rom0")

    /** The list of parts every PlayStation 2 BIOS has, with its version among them. The arcade boards' is not for games. */
    private fun isPs2(data: ByteArray): Boolean {
        if (data.size.toLong() != PS2_SIZE) return false
        fun name(at: Int) = String(data, at, 10, Charsets.ISO_8859_1).substringBefore('\u0000')
        fun int(at: Int) = (data[at].toInt() and 255) or (data[at + 1].toInt() and 255 shl 8) or (data[at + 2].toInt() and 255 shl 16) or (data[at + 3].toInt() and 255 shl 24)
        var at = (0 until data.size - 16 step 16).firstOrNull { data[it] == 'R'.code.toByte() && name(it) == "RESET" } ?: return false
        var place = 0L
        while (at < data.size - 16 && name(at).isNotEmpty()) {
            if (name(at) == "ROMVER") return place + 5 < data.size && data[place.toInt() + 4] != 'T'.code.toByte()
            place += (int(at + 12).toLong() and 0xFFFFFFFFL) + 15 and 15L.inv()
            at += 16
        }
        return false
    }

    /** In Kestrel Lab's folder the player can see (Storage.folder), where a file can be checked or put by hand. */
    val folder get() = Storage.folder(Storage.Kind.System).apply { mkdirs() }

    /** Goes up when a file is added or removed, so the settings page looks again. */
    var changed by mutableIntStateOf(0)
        private set

    fun has(name: String) = SwitchFiles.has(name) ?: File(folder, name).exists()
    fun named(name: String) = all.firstOrNull { file -> file.name.equals(name, true) || file.alsoCalled.any { it.equals(name, true) } }

    /** Null when this game can be played, else what it is waiting for: its console's files, and a Disk System game's own. */
    fun missing(game: Game): String? {
        if (needsDiskSystem(game.system, game.extension) && !has(DISK_SYSTEM))
            return "Famicom Disk System games need the Disk System's own startup program, $DISK_SYSTEM (8 KB), from a Disk System of your own. " +
                "If you have yours, add it in Settings, under System files."
        return missing(game.system)
    }

    const val DISK_SYSTEM = "disksys.rom"
    /** A Famicom Disk System game: Mesen plays it, with the player's own disksys.rom. */
    fun needsDiskSystem(system: GameSystem, extension: String) = system == GameSystem.Nes && extension.equals("fds", ignoreCase = true)

    /** Null when this console can play, else what it is waiting for, in words for the player. */
    fun missing(system: GameSystem): String? {
        if (system in SwitchFiles.systems) return SwitchFiles.missing(system)
        if (system == GameSystem.Ps2) return if (ps2().isNotEmpty()) null else
            "PlayStation 2 games need the BIOS from a PlayStation 2 of your own, a 4 MB file. If you have yours, add it in Settings, under System files."
        val names = if (system == GameSystem.NeoGeo) {
            if (has("aes.zip") || has("neogeo.zip")) return null
            "aes.zip or neogeo.zip"
        } else if (system == GameSystem.Naomi) {
            if (all.any { it.system == GameSystem.Naomi && has(it.name) }) return null
            return "NAOMI games need the board's BIOS set from MAME, naomi.zip (or naomi2.zip, naomigd.zip for the games that use those boards). " +
                "If you have yours, add it in Settings, under System files."
        } else if (system == GameSystem.Saturn) {
            if (has("sega_101.bin") || has("mpr-17933.bin")) return null
            "mpr-17933.bin (American and European games) or sega_101.bin (Japanese games)"
        } else {
            // By the name the player knows it by, not the folder its emulator keeps it in (vice/C64/...).
            all.filter { it.system == system && it.needed && !has(it.name) }.ifEmpty { return null }.joinToString(" and ") { it.name.substringAfterLast('/') }
        }
        val machine = if (system.computer) "computer" else "console"
        return "${system.label} games need a file from the $machine itself: $names. If you have yours, add it in Settings, under System files."
    }

    /** Keeps a copy of one of the player's files. Off the main thread. False when it isn't a file any console uses. */
    fun keep(uri: Uri, name: String): Boolean {
        n3ds(uri, name)?.let { return it.first }
        val file = named(name)
        val data = KestrelApp.context.contentResolver.openInputStream(uri)?.use { stream ->
            val out = ByteArrayOutputStream()
            val block = ByteArray(65536)
            while (out.size() <= MOST) {
                val count = stream.read(block)
                if (count < 0) break
                out.write(block, 0, count)
            }
            out.toByteArray().takeIf { it.isNotEmpty() && it.size <= MOST }
        } ?: return false
        val path = file?.name ?: StartupScreens.ipl(data) ?: if (isPs2(data)) "$PS2/${name.substringAfterLast('/')}" else return false
        val part = File(folder, "$path.part").apply { parentFile?.mkdirs() }
        part.writeBytes(data)
        return part.renameTo(File(folder, path)).also { changed++ }
    }

    /** Adds what it can of the files the player picked, and says what happened. */
    fun keep(uris: List<Uri>): String {
        val resolver = KestrelApp.context.contentResolver
        var problem: String? = null
        val added = uris.mapNotNull { uri ->
            val name = runCatching {
                resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
            }.getOrNull() ?: return@mapNotNull null
            // An arcade BIOS or device set, or an arcade game's disc: kept where its emulator looks.
            if (named(name) == null) runCatching { ArcadeSets.install(uri, name) }.getOrNull()?.let { return@mapNotNull name }
            // The PlayStation Vita's are installed, not kept.
            if (VitaSystem.isUpdate(name)) return@mapNotNull name.takeIf { VitaSystem.install(uri).also { if (it != null) problem = it } == null }
            // The 3DS keys are checked, and seeds are added to the ones already here.
            n3ds(uri, name)?.let { (added, note) -> if (note != null) problem = note; return@mapNotNull name.takeIf { added } }
            name.takeIf { runCatching { keep(uri, name) }.getOrDefault(false) }
        }
        problem?.let { why -> return if (added.isEmpty()) why else "Added ${added.joinToString(", ")}. $why" }
        return when {
            added.isEmpty() -> "None of those is a file a console here uses. The name has to match the one in the list."
            added.size == uris.size -> "Added ${added.joinToString(", ")}."
            else -> "Added ${added.joinToString(", ")}. The others aren't files a console here uses."
        }
    }

    /**
     * A 3DS keys file or seed file: whether it was added and what to say. Null when it is neither, so it is kept as any
     * other file would be. Off the main thread.
     */
    fun n3ds(uri: Uri, name: String): Pair<Boolean, String?>? {
        val keys = name.substringAfterLast('/').equals("aes_keys.txt", ignoreCase = true)
        if (!keys && !N3ds.isSeedFile(name, if (name.substringAfterLast('/').equals("seeddb.bin", true)) 0 else 16)) return null
        val bytes = KestrelApp.context.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: return false to "$name can't be opened."
        if (!keys && N3ds.singleSeedTitleId(name, bytes.size.toLong()) == null && !name.substringAfterLast('/').equals("seeddb.bin", true)) return null
        return try {
            val note = if (keys) N3ds.addKeys(bytes) else { N3ds.addSeeds(name.substringAfterLast('/'), bytes); null }
            changed++
            true to note
        } catch (problem: N3ds.Problem) {
            false to problem.message
        }
    }

    /** One of the player's files has come from their other device. */
    fun arrived() { changed++ }

    fun remove(file: SystemFile) {
        // The Switch's firmware is a folder of the player's files, kept here as a whole.
        File(folder, file.name).let { if (SwitchFiles.isFirmware(file)) it.deleteRecursively() else it.delete() }
        changed++
    }
}
