package com.samgoldsteinm.kestrellab.emulation

import android.content.Context
import androidx.compose.runtime.mutableStateMapOf
import androidx.core.content.edit
import com.samgoldsteinm.kestrellab.KestrelApp
import com.samgoldsteinm.kestrellab.library.GameSystem
import com.samgoldsteinm.kestrellab.library.SystemFiles
import java.io.File

/**
 * The console's own start-up screen (its logo, its boot animation), shown before a game when the player's own system file
 * is in System files and the console's "Show the start-up screen" switch is on, as it is until the player turns it off
 * (the PC shows it whenever the file is there). Each emulator is told with its own options, read from its source:
 *
 * - mGBA (Game Boy, Color, Advance): gb_bios.bin, gbc_bios.bin, sgb_bios.bin, gba_bios.bin; mgba_skip_bios skips it.
 * - gpSP: gba_bios.bin with gpsp_bios official and gpsp_boot_mode bios.
 * - melonDS: bios7.bin, bios9.bin and firmware.bin together, with melonds_boot_directly off: the DS logo, then its menu.
 *   DeSmuME: desmume_use_external_bios and desmume_boot_into_bios.
 * - PCSX ReARMed: pcsx_rearmed_show_bios_bootlogo (enabled_no_pcsx: the console's own words, not the emulator's name).
 *   SwanStation: swanstation_BIOS_PatchFastBoot off. Beetle PSX shows it always (its skip breaks some games).
 * - Flycast: dc/dc_boot.bin, used whenever it is there; reicast_hle_bios skips it.
 * - Dolphin (GameCube): dolphin_skip_gc_bios off, with the player's IPL.bin copied where it looks for each region
 *   (User/GC/USA, JAP and EUR). Without the region's IPL it starts the game directly by itself.
 * - ARMSX2 (PS2): armsx2_fast_boot off (cores/patches/armsx2-0004 makes the core read it).
 * - Gearsystem (Master System, Game Gear): gearsystem_bios_sms / _gg, which GameSystem turns on when the file is there.
 *
 * The others with a start-up screen in their system file show it whenever the file is there and have no switch: the
 * Saturn, Neo Geo, Neo Geo CD, the Disk System, the Atari 7800 and the Pokémon Mini. A room (OnlinePlay) never takes any
 * of this: every device of a room plays with the room's own options, and with nothing changed when no file is there.
 */
object StartupScreens {
    /** The consoles with a switch: their emulator can start with or without the start-up screen. */
    val switchable = setOf(GameSystem.GameBoy, GameSystem.GameBoyColor, GameSystem.GameBoyAdvance, GameSystem.Ds, GameSystem.Ps1,
        GameSystem.Dreamcast, GameSystem.GameCube, GameSystem.Ps2, GameSystem.MasterSystem, GameSystem.GameGear)

    /** Whether the player's files are there for this console's start-up screen. */
    fun ready(system: GameSystem, has: (String) -> Boolean): Boolean = when (system) {
        GameSystem.GameBoy -> has("gb_bios.bin") || has("sgb_bios.bin") || has("gbc_bios.bin")
        GameSystem.GameBoyColor -> has("gbc_bios.bin")
        GameSystem.GameBoyAdvance -> has("gba_bios.bin")
        GameSystem.Ds -> has("bios7.bin") && has("bios9.bin") && has("firmware.bin")
        GameSystem.Ps1 -> has("scph5500.bin") || has("scph5501.bin") || has("scph5502.bin")
        GameSystem.Dreamcast -> has(DC_BOOT)
        GameSystem.GameCube -> IPLS.keys.any(has)
        GameSystem.MasterSystem -> has("bios.sms")
        GameSystem.GameGear -> has("bios.gg")
        else -> false
    }

    /** With the player's files and the switch as it is. The PS2's BIOS is any 4 MB file of its folder. */
    fun ready(system: GameSystem): Boolean =
        if (system == GameSystem.Ps2) SystemFiles.missing(GameSystem.Ps2) == null else ready(system, SystemFiles::has)

    /**
     * What the emulator `core` is told for `system`: nothing in a room, and nothing without the files, so its usual
     * options stand. They go after GameSystem's and CoreChoice's, which they replace.
     */
    fun options(system: GameSystem, core: String, ready: Boolean, on: Boolean, room: Boolean): Map<String, String> {
        if (room || !ready || system !in switchable) return emptyMap()
        return when (core) {
            // PokeDaisy's core is mGBA underneath, with its options.
            "mgba", PokeDaisy.CORE -> if (on) mapOf("mgba_use_bios" to "ON", "mgba_skip_bios" to "OFF") else mapOf("mgba_skip_bios" to "ON")
            "gpsp" -> if (on) mapOf("gpsp_bios" to "official", "gpsp_boot_mode" to "bios") else emptyMap()
            "melonds" -> if (on) mapOf("melonds_boot_directly" to "disabled") else emptyMap()
            "desmume" -> if (on) mapOf("desmume_use_external_bios" to "enabled", "desmume_boot_into_bios" to "enabled") else emptyMap()
            "pcsx_rearmed" -> if (on) mapOf("pcsx_rearmed_show_bios_bootlogo" to "enabled_no_pcsx") else emptyMap()
            "swanstation" -> if (on) mapOf("swanstation_BIOS_PatchFastBoot" to "false") else emptyMap()
            "flycast" -> if (on) emptyMap() else mapOf("reicast_hle_bios" to "enabled")
            "dolphin" -> if (on && system == GameSystem.GameCube) mapOf("dolphin_skip_gc_bios" to "disabled") else emptyMap()
            "armsx2" -> if (on) mapOf("armsx2_fast_boot" to "disabled") else emptyMap()
            "gearsystem" -> when {
                on -> emptyMap()
                system == GameSystem.MasterSystem -> mapOf("gearsystem_bios_sms" to "Disabled")
                system == GameSystem.GameGear -> mapOf("gearsystem_bios_gg" to "Disabled")
                else -> emptyMap()
            }
            else -> emptyMap()
        }
    }

    /** For a game about to start: in a room or not. */
    fun options(system: GameSystem, core: String, room: Boolean): Map<String, String> =
        if (room || system !in switchable) emptyMap() else options(system, core, ready(system), shown(system), room)

    /**
     * Puts the player's files where the emulator looks, just before a game starts: the GameCube's IPL for each region in
     * Dolphin's own folder (`engines`, EngineFiles'), and only while it is to be shown; otherwise none is left there. The
     * Dreamcast's files from before, moved to where Flycast looks.
     */
    fun prepare(system: GameSystem, core: String, room: Boolean, engines: File) {
        // The Dreamcast's, kept before at the top of the system files, where Flycast doesn't look.
        if (system == GameSystem.Dreamcast) SystemFiles.settle()
        if (system != GameSystem.GameCube || core != "dolphin") return
        val wanted = !room && shown(system)
        for ((mine, regions) in IPLS) for (region in regions) {
            val there = File(engines, "dolphin-emu/User/GC/$region/IPL.bin")
            val source = File(SystemFiles.folder, mine)
            if (wanted && source.isFile) {
                if (!there.isFile || there.length() != source.length() || there.lastModified() < source.lastModified())
                    source.copyTo(there.apply { parentFile?.mkdirs() }, overwrite = true)
            } else there.delete()
        }
    }

    /** The Dreamcast's BIOS, where Flycast looks: the dc folder of the system files. */
    const val DC_BOOT = "dc/dc_boot.bin"

    /** The GameCube's IPL as kept in System files, and the regions' folders Dolphin looks in for it (NTSC is one IPL). */
    val IPLS = mapOf("GC/USA/IPL.bin" to listOf("USA", "JAP"), "GC/EUR/IPL.bin" to listOf("EUR"))

    /**
     * Which of the two an IPL is, by its CRC-32 over the whole 2 MB, as Dolphin knows the good dumps (Boot.cpp, Load_BS2):
     * NTSC 1.0, 1.1, 1.2 (DOL-001 and DOL-101; the American and Japanese consoles share them) and the Brazilian MPAL 1.1;
     * PAL 1.0 and 1.2. Null when it is none of them.
     */
    fun iplPlace(crc: Long): String? = when (crc) {
        0x6DAC1F2AL, 0xD5E6FEEAL, 0xD235E3F9L, 0x86573808L, 0x667D0B64L -> "GC/USA/IPL.bin"
        0x4F319F43L, 0xAD1B7F16L -> "GC/EUR/IPL.bin"
        else -> null
    }

    const val IPL_SIZE = 2 shl 20

    /** Where a GameCube IPL goes, or null when these bytes aren't one. */
    fun ipl(data: ByteArray): String? =
        if (data.size != IPL_SIZE) null else iplPlace(java.util.zip.CRC32().apply { update(data) }.value)

    private val store by lazy { KestrelApp.context.getSharedPreferences("settings", Context.MODE_PRIVATE) }
    private val switches = mutableStateMapOf<GameSystem, Boolean>()

    /** The console's switch: on unless the player turned it off. */
    fun shown(system: GameSystem): Boolean = switches.getOrPut(system) { store.getBoolean("startup.${system.id}", true) }

    fun show(system: GameSystem, on: Boolean) {
        switches[system] = on
        store.edit { putBoolean("startup.${system.id}", on) }
    }
}
