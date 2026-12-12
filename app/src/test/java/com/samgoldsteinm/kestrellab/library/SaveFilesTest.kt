package com.samgoldsteinm.kestrellab.library

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SaveFilesTest {
    private fun game(file: String) = Game("a", "Copper Wings", GameSystem.GameBoy, "file:/a", fileName = file)

    @Test fun anIdIsTheIPhonesUuid() =
        assertEquals("00112233-4455-6677-8899-AABBCCDDEEFF", SaveBackup.uuid("00112233445566778899aabbccddeeff"))

    @Test fun aSaveIsMatchedByName() {
        val game = game("Copper Wings (USA) (Rev 1).gb")
        assertEquals(1f, SaveImport.score("copper wings (usa) (rev 1).srm", game))
        assertEquals(1f, SaveImport.score("Copper Wings.sav", game))
        assertEquals(0.95f, SaveImport.score("Copper Wings [!].sav", game))
        assertTrue(SaveImport.score("Copper Wings 2.sav", game) in 0.5f..0.94f)
        assertEquals(0f, SaveImport.score("Iron Meadow.sav", game))
    }

    @Test fun aDsSaveGetsARoundSize() {
        val save = ByteArray(8192) { it.toByte() }
        val footer = "|<--Snip above here to create a raw sav by excluding this DeSmuME savedata footer:".toByteArray() + ByteArray(24) + "|-DESMUME SAVE-|".toByteArray()
        assertArrayEquals(save, SaveImport.round(save))
        assertArrayEquals(save, SaveImport.round(save + footer))
        assertArrayEquals(save, SaveImport.round(save + ByteArray(44)))
        val short = SaveImport.round(save.copyOf(6000))
        assertEquals(8192, short.size)
        assertEquals(0xFF.toByte(), short.last())
        assertEquals(save[5999], short[5999])
    }
}
