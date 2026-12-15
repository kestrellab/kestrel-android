package com.samgoldsteinm.kestrellab.library

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DiskSystemTest {
    @Test fun aDiskSystemGameIsAnNesGame() {
        assertEquals(GameSystem.Nes, GameSystem.forName("Zelda no Densetsu.fds"))
        assertEquals(GameSystem.Nes, GameSystem.forName("METROID.FDS"))
        assertFalse("fds" in GameSystem.comingLater)
    }

    @Test fun onlyDiskSystemGamesNeedItsProgram() {
        assertTrue(SystemFiles.needsDiskSystem(GameSystem.Nes, "fds"))
        assertFalse(SystemFiles.needsDiskSystem(GameSystem.Nes, "nes"))
        assertFalse(SystemFiles.needsDiskSystem(GameSystem.Snes, "fds"))
        // The player's own file, never one the app brings: it is listed for them to add, and not needed by cartridges.
        val file = SystemFiles.named("DISKSYS.ROM")!!
        assertEquals(GameSystem.Nes, file.system)
        assertFalse(file.needed)
    }
}
