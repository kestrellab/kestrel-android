package com.samgoldsteinm.kestrellab.library

import com.samgoldsteinm.kestrellab.emulation.Experimental
import com.samgoldsteinm.kestrellab.emulation.GameChoices
import com.samgoldsteinm.kestrellab.emulation.OnlinePlay
import com.samgoldsteinm.kestrellab.emulation.OnlineConsole
import com.samgoldsteinm.kestrellab.emulation.PerformanceProfile
import com.samgoldsteinm.kestrellab.emulation.Resolution
import com.samgoldsteinm.kestrellab.emulation.SwitchMode
import com.samgoldsteinm.kestrellab.sync.Consoles
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The two experimental consoles (Eden and Eglantine): what can be checked without their cores, which run on 64-bit ARM only. */
class SwitchConsolesTest {
    @Test fun gamesAreKnownByTheirEndings() {
        for (ending in listOf("nsp", "xci", "nca", "nro", "nso")) assertEquals(GameSystem.Switch, GameSystem.forName("Kestrel Test.$ending"))
        assertEquals(GameSystem.Switch, GameSystem.forName("SELFTEST.NRO"))
        // Not counted as a console still to come any more.
        assertFalse("xci" in GameSystem.comingLater || "nsp" in GameSystem.comingLater)
    }

    @Test fun aFolderNamedForTheSwitch2SaysWhichConsole() {
        for (folder in listOf("Switch 2", "switch2", "Nintendo Switch 2", "NS2", "ns2 games")) assertEquals(folder, GameSystem.Switch2, GameSystem.inFolder(GameSystem.Switch, folder))
        for (folder in listOf("Switch", "Nintendo Switch", "", "Games", "NSW")) assertEquals(folder, GameSystem.Switch, GameSystem.inFolder(GameSystem.Switch, folder))
        // Only the Switch's games move: a Wii U game in a folder named Switch 2 stays the Wii U's.
        assertEquals(GameSystem.WiiU, GameSystem.inFolder(GameSystem.WiiU, "Switch 2"))
        assertEquals(listOf(GameSystem.Switch2), GameSystem.alsoFor("XCI"))
        assertTrue(GameSystem.alsoFor("iso").isEmpty())
    }

    @Test fun aNupIsAlwaysTheSwitch2s() {
        assertEquals(GameSystem.Switch2, GameSystem.forName("Kestrel Test.nup"))
        assertEquals(GameSystem.Switch2, GameSystem.forName("KESTREL TEST.NUP"))
        for (folder in listOf("Switch", "", "Switch 2")) assertEquals(folder, GameSystem.Switch2, GameSystem.inFolder(GameSystem.Switch2, folder))
        assertTrue(GameSystem.alsoFor("nup").isEmpty())
    }

    @Test fun theirCoresAndPlacesAreTheExtraCoresOwn() {
        // cores/patches/eden-0001 and eglantine-0001: libeden_libretro.so and libeglantine_libretro.so, and the iPhone's ids.
        assertEquals("eden", GameSystem.Switch.core)
        assertEquals("eglantine", GameSystem.Switch2.core)
        assertEquals(GameSystem.Switch, GameSystem.of("nintendoSwitch"))
        assertEquals(GameSystem.Switch2, GameSystem.of("nintendoSwitch2"))
        assertTrue(GameSystem.Switch.experimental && GameSystem.Switch2.experimental)
        assertFalse(GameSystem.WiiU.experimental || GameSystem.Xbox.experimental)
        assertFalse(GameSystem.Switch.states || GameSystem.Switch2.states)
        assertTrue(GameSystem.Switch in Discs.systems && GameSystem.Switch2 in Discs.systems)
    }

    @Test fun noOnlineRooms() {
        assertFalse(GameSystem.Switch in OnlinePlay.systems || GameSystem.Switch2 in OnlinePlay.systems)
        assertNull(OnlineConsole.of(GameSystem.Switch))
        assertNull(OnlineConsole.of(GameSystem.Switch2))
    }

    @Test fun withoutItsCoreTheConsoleSaysSoPlainly() {
        val missing = Experimental.sentence("Nintendo Switch", inBuild = false, arm = true)
        assertNotNull(missing)
        assertTrue(missing!!.contains("isn't included in this build"))
        assertTrue(missing.contains("stay in your library"))
        assertTrue(Experimental.sentence("Nintendo Switch 2", inBuild = true, arm = false)!!.contains("64-bit ARM"))
        assertNull(Experimental.sentence("Nintendo Switch", inBuild = true, arm = true))
    }

    @Test fun systemFilesAreWhereTheCoresReadThem() {
        // <system>/Eden/keys (prod.keys, title.keys), <system>/Eden/firmware; the same under Eglantine.
        val rows = SwitchFiles.files().map { it.system to it.name }
        assertEquals(listOf(GameSystem.Switch to "Eden/keys/prod.keys", GameSystem.Switch to "Eden/keys/title.keys", GameSystem.Switch to "Eden/firmware",
            GameSystem.Switch2 to "Eglantine/keys/prod.keys", GameSystem.Switch2 to "Eglantine/keys/title.keys", GameSystem.Switch2 to "Eglantine/firmware"), rows)
        val needed = SwitchFiles.files().filter { it.needed }.map { it.name.substringAfterLast('/') }
        assertEquals(listOf("prod.keys", "firmware", "prod.keys", "firmware"), needed)
        assertTrue(SwitchFiles.files().filter(SwitchFiles::isFirmware).all { it.name.endsWith("/firmware") })
        // Synced from another device, each goes with its console, and the firmware as one thing.
        assertEquals("nintendoSwitch", Consoles.of("Eden/keys/prod.keys"))
        assertEquals("nintendoSwitch2", Consoles.of("Eglantine/firmware/0a.nca"))
        assertEquals("Eglantine/firmware", Consoles.group("Eglantine/firmware/0a.nca"))
        assertEquals("Firmware", Consoles.title("Eden/firmware"))
    }

    @Test fun whatIsMissingIsSaid() {
        assertTrue(SwitchFiles.missingSentence("Nintendo Switch", keys = false, firmware = false).contains("keys (prod.keys) and its firmware"))
        assertTrue(SwitchFiles.missingSentence("Nintendo Switch 2", keys = true, firmware = false).startsWith("Nintendo Switch 2 games need your own console's firmware"))
        assertTrue(SwitchFiles.missingSentence("Nintendo Switch", keys = false, firmware = true).contains("System files"))
    }

    @Test fun firmwareFilesAreFoundWhereverTheyAre() {
        assertEquals("0a.nca", SwitchFiles.firmwareName("0a.nca"))
        assertEquals("0a.cnmt.nca", SwitchFiles.firmwareName("Firmware 1.0/0a.cnmt.nca"))
        assertEquals("0A.NCA", SwitchFiles.firmwareName("registered\\0A.NCA"))
        // As the console's own storage has them: a folder named for the file, with 00 in it.
        assertEquals("0a.nca", SwitchFiles.firmwareName("registered/0a.nca/00"))
        for (other in listOf("", "00", "registered/00", "readme.txt", "0a.nca/01", "0a.nca.txt")) assertNull(other, SwitchFiles.firmwareName(other))
    }

    @Test fun keysFilesAreToldFromOthers() {
        assertTrue(SwitchFiles.looksLikeKeys("header_key = 00112233445566778899aabbccddeeff\nmaster_key_00 = 0011\n"))
        assertTrue(SwitchFiles.looksLikeKeys("; a comment\r\n0100000000010000 = 00112233\r\n"))
        assertFalse(SwitchFiles.looksLikeKeys(""))
        assertFalse(SwitchFiles.looksLikeKeys("This is not a keys file."))
        assertFalse(SwitchFiles.looksLikeKeys("a = b = c"))
    }

    @Test fun dockedOrHandheldAndTheResolutionAreTheCoresOptions() {
        // cores/patches/eden-0001: "Console mode (when the game starts); Docked|Handheld" and "Resolution; 1x|0.5x|0.75x|1.5x|2x".
        assertEquals(mapOf("eden_mode" to "Docked"), GameChoices().view(GameSystem.Switch))
        assertEquals(mapOf("eglantine_mode" to "Handheld"), GameChoices(switchMode = SwitchMode.Handheld).view(GameSystem.Switch2))
        assertEquals(listOf("Docked", "Handheld"), SwitchMode.entries.map { it.option })
        assertEquals(mapOf("eden_mode" to "Docked", "eden_resolution" to "1x"), GameSystem.Switch.options())
        assertEquals(mapOf("eglantine_mode" to "Docked", "eglantine_resolution" to "1x"), GameSystem.Switch2.options())
        assertEquals(listOf("0.5x", "0.75x", "1x", "1.5x", "2x"), Resolution.choices(GameSystem.Switch))
        assertEquals("1x", Resolution.own(GameSystem.Switch))
        assertEquals("1x", Resolution.usual(GameSystem.Switch2))
        assertEquals("1x (1080p docked, 720p handheld)", Resolution.label(GameSystem.Switch, "1x"))
        assertEquals("0.5x (540p docked, 360p handheld)", Resolution.label(GameSystem.Switch2, "0.5x"))
        assertEquals(mapOf("eglantine_resolution" to "2x"), Resolution.options(GameSystem.Switch2, "2x"))
        // Performance is the console's own picture; Quality one step above it.
        assertEquals(mapOf("eden_resolution" to "1x"), Resolution.options(GameSystem.Switch, null, PerformanceProfile.Performance))
        assertEquals(mapOf("eden_resolution" to "1.5x"), Resolution.options(GameSystem.Switch, null, PerformanceProfile.Quality))
        // Other consoles still start from their first choice.
        assertEquals(mapOf("vita3k_resolution" to "1x (960x544)"), Resolution.options(GameSystem.Vita, null, PerformanceProfile.Performance))
    }
}
