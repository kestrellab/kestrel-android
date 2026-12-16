package com.samgoldsteinm.kestrellab.emulation

import com.samgoldsteinm.kestrellab.library.GameSystem
import com.samgoldsteinm.kestrellab.library.SystemFiles
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StartupScreensTest {
    private fun shown(system: GameSystem, core: String) = StartupScreens.options(system, core, ready = true, on = true, room = false)
    private fun hidden(system: GameSystem, core: String) = StartupScreens.options(system, core, ready = true, on = false, room = false)

    /** Each console's own core, and the second cores that can, are told to show it with the file there and the switch on. */
    @Test fun withTheFileAndTheSwitchOn() {
        assertEquals(mapOf("mgba_use_bios" to "ON", "mgba_skip_bios" to "OFF"), shown(GameSystem.GameBoyAdvance, "mgba"))
        assertEquals(mapOf("mgba_use_bios" to "ON", "mgba_skip_bios" to "OFF"), shown(GameSystem.GameBoy, "mgba"))
        assertEquals(mapOf("gpsp_bios" to "official", "gpsp_boot_mode" to "bios"), shown(GameSystem.GameBoyAdvance, "gpsp"))
        assertEquals(mapOf("melonds_boot_directly" to "disabled"), shown(GameSystem.Ds, "melonds"))
        assertEquals(mapOf("desmume_use_external_bios" to "enabled", "desmume_boot_into_bios" to "enabled"), shown(GameSystem.Ds, "desmume"))
        assertEquals(mapOf("pcsx_rearmed_show_bios_bootlogo" to "enabled_no_pcsx"), shown(GameSystem.Ps1, "pcsx_rearmed"))
        assertEquals(mapOf("swanstation_BIOS_PatchFastBoot" to "false"), shown(GameSystem.Ps1, "swanstation"))
        assertEquals(emptyMap<String, String>(), shown(GameSystem.Dreamcast, "flycast"))
        assertEquals(mapOf("dolphin_skip_gc_bios" to "disabled"), shown(GameSystem.GameCube, "dolphin"))
        assertEquals(mapOf("armsx2_fast_boot" to "disabled"), shown(GameSystem.Ps2, "armsx2"))
        // Gearsystem's BIOS is already on when the file is there (GameSystem.options).
        assertEquals(emptyMap<String, String>(), shown(GameSystem.MasterSystem, "gearsystem"))
    }

    @Test fun withTheSwitchOff() {
        assertEquals(mapOf("mgba_skip_bios" to "ON"), hidden(GameSystem.GameBoyColor, "mgba"))
        assertEquals(mapOf("reicast_hle_bios" to "enabled"), hidden(GameSystem.Dreamcast, "flycast"))
        assertEquals(mapOf("gearsystem_bios_sms" to "Disabled"), hidden(GameSystem.MasterSystem, "gearsystem"))
        assertEquals(mapOf("gearsystem_bios_gg" to "Disabled"), hidden(GameSystem.GameGear, "gearsystem"))
        // The rest start the game directly by default: nothing to change.
        for ((system, core) in listOf(GameSystem.Ds to "melonds", GameSystem.Ps1 to "pcsx_rearmed", GameSystem.GameCube to "dolphin",
                GameSystem.Ps2 to "armsx2", GameSystem.GameBoyAdvance to "gpsp", GameSystem.Ds to "desmume"))
            assertEquals("$core off", emptyMap<String, String>(), hidden(system, core))
    }

    /** Without the file every emulator keeps its usual options, so no console's default changes, online or not. */
    @Test fun withoutTheFileNothingChanges() {
        for (system in StartupScreens.switchable) for (core in listOf(system.core, "gpsp", "desmume", "swanstation")) for (on in listOf(true, false))
            assertEquals(emptyMap<String, String>(), StartupScreens.options(system, core, ready = false, on = on, room = false))
    }

    /** A room keeps its own options exactly (OnlinePlay.roomOptions): the switch never reaches it. */
    @Test fun neverInARoom() {
        for (system in StartupScreens.switchable) for (on in listOf(true, false))
            assertEquals(emptyMap<String, String>(), StartupScreens.options(system, system.core, ready = true, on = on, room = true))
        // GameCube rooms skip the IPL and PlayStation rooms use the HLE BIOS, as before.
        assertEquals("enabled", OnlinePlay.roomOptions(GameSystem.GameCube)["dolphin_skip_gc_bios"])
        assertEquals("HLE", OnlinePlay.roomOptions(GameSystem.Ps1)["pcsx_rearmed_bios"])
        // Game Boy, Color and Advance rooms run mGBA's built-in BIOS replacement, whatever files a device has.
        for (system in listOf(GameSystem.GameBoy, GameSystem.GameBoyColor, GameSystem.GameBoyAdvance))
            assertEquals(mapOf("mgba_use_bios" to "OFF", "mgba_skip_bios" to "ON"), OnlinePlay.roomOptions(system))
    }

    @Test fun onlyTheConsolesWithAWay() {
        // Wii (no BIOS), Saturn (always shown), Xbox (hakuX has its own kernel), and the cores that can't.
        assertEquals(emptyMap<String, String>(), shown(GameSystem.Wii, "dolphin"))
        assertEquals(emptyMap<String, String>(), shown(GameSystem.Saturn, "mednafen_saturn"))
        assertEquals(emptyMap<String, String>(), shown(GameSystem.Xbox, "hakux"))
        assertEquals(emptyMap<String, String>(), shown(GameSystem.GameBoy, "sameboy"))
        assertEquals(emptyMap<String, String>(), hidden(GameSystem.Ps1, "mednafen_psx_hw"))
    }

    @Test fun whichFilesMakeItReady() {
        fun has(vararg names: String): (String) -> Boolean = { it in names }
        assertTrue(StartupScreens.ready(GameSystem.Ds, has("bios7.bin", "bios9.bin", "firmware.bin")))
        assertFalse(StartupScreens.ready(GameSystem.Ds, has("bios7.bin", "bios9.bin")))
        assertTrue(StartupScreens.ready(GameSystem.GameBoy, has("gb_bios.bin")))
        assertFalse(StartupScreens.ready(GameSystem.GameBoyColor, has("gb_bios.bin")))
        assertTrue(StartupScreens.ready(GameSystem.GameCube, has("GC/EUR/IPL.bin")))
        assertTrue(StartupScreens.ready(GameSystem.Dreamcast, has("dc/dc_boot.bin")))
        assertFalse(StartupScreens.ready(GameSystem.Dreamcast, has("dc_boot.bin")))
        assertTrue(StartupScreens.ready(GameSystem.Ps1, has("scph5502.bin")))
    }

    /** Other names are taken and kept under the one the emulator reads. */
    @Test fun otherNames() {
        assertEquals("gb_bios.bin", SystemFiles.named("dmg_boot.bin")?.name)
        assertEquals("gbc_bios.bin", SystemFiles.named("CGB_BOOT.BIN")?.name)
        assertEquals("sgb_bios.bin", SystemFiles.named("sgb_boot.bin")?.name)
        assertEquals("gba_bios.bin", SystemFiles.named("gba_bios.bin")?.name)
        assertEquals("dc/dc_boot.bin", SystemFiles.named("dc_boot.bin")?.name)
        assertEquals("dc/dc_nvmem.bin", SystemFiles.named("dc_flash.bin")?.name)
        assertEquals("bios7.bin", SystemFiles.named("biosnds7.rom")?.name)
        assertEquals("16 KB", SystemFiles.named("gba_bios.bin")?.size)
        assertFalse(SystemFiles.named("gba_bios.bin")!!.needed)
    }

    /** An IPL is known by Dolphin's list of good dumps: the American and Japanese consoles share NTSC's. */
    @Test fun gameCubeIpl() {
        assertEquals("GC/USA/IPL.bin", StartupScreens.iplPlace(0x6DAC1F2AL))
        assertEquals("GC/USA/IPL.bin", StartupScreens.iplPlace(0x86573808L))
        assertEquals("GC/EUR/IPL.bin", StartupScreens.iplPlace(0xAD1B7F16L))
        assertNull(StartupScreens.iplPlace(0x12345678L))
        assertNull(StartupScreens.ipl(ByteArray(StartupScreens.IPL_SIZE)))
        assertNull(StartupScreens.ipl(ByteArray(16)))
        assertEquals(listOf("USA", "JAP"), StartupScreens.IPLS["GC/USA/IPL.bin"])
    }
}
