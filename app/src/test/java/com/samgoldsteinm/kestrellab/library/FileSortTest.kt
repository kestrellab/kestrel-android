package com.samgoldsteinm.kestrellab.library

import com.samgoldsteinm.kestrellab.emulation.StateImport
import com.samgoldsteinm.kestrellab.library.FileSort.Kind
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FileSortTest {
    private fun kind(name: String, head: ByteArray = ByteArray(0), size: Long = head.size.toLong(), entries: List<String>? = null,
                     systemFile: Boolean = false, manual: Boolean = false) = FileSort.kind(name, size, head, entries, systemFile, manual)

    /** A GameCube save as Dolphin exports it: the 64-byte entry, then its blocks. */
    private fun gci(blocks: Int = 2): ByteArray {
        val entry = ByteArray(0x40)
        "GKLE01".toByteArray().copyInto(entry)
        entry[6] = 0xFF.toByte()
        "Kestrel test".toByteArray().copyInto(entry, 8)
        entry[0x39] = blocks.toByte()
        return entry + ByteArray(blocks * 0x2000)
    }

    @Test fun eachKindOfFileIsKnown() {
        assertEquals(Kind.Game, kind("Copper Wings.gba", ByteArray(64)))
        assertEquals(Kind.Game, kind("Copper Wings.iso", ByteArray(64)))
        assertEquals(Kind.SystemFile, kind("scph5501.bin", systemFile = true))
        assertEquals(Kind.Manual, kind("Copper Wings manual.pdf", manual = true))
        assertEquals(Kind.State, kind("Copper Wings.state1", ByteArray(64)))
        assertEquals(Kind.State, kind("Copper Wings - Saved.state", ByteArray(64)))
        assertEquals(Kind.State, kind("anything", "RASTATE\u0001".toByteArray()))
        assertEquals(Kind.Save, kind("Copper Wings.srm", ByteArray(64)))
        assertEquals(Kind.Save, kind("01-GKLE-Kestrel test.gci", gci().copyOf(0x1000), gci().size.toLong()))
        // A .gci with no ending, known by its directory entry.
        assertEquals(Kind.Save, kind("download", gci().copyOf(0x1000), gci().size.toLong()))
        assertEquals(Kind.Save, kind("card.ps2", "Sony PS2 Memory Card Format 1.2.0.0".toByteArray()))
    }

    @Test fun zipsAreLookedInto() {
        assertEquals(Kind.TexturePack, kind("pack.zip", entries = listOf("pack/GKLE01/tex1_1.png", "pack/GKLE01/tex1_2.dds", "pack/readme.txt")))
        assertEquals(Kind.Save, kind("saves.zip", entries = listOf("Copper Wings.srm", "01-GKLE-Kestrel test.gci")))
        assertEquals(Kind.Save, kind("psp.zip", entries = listOf("SAVEDATA/ULUS99999/PARAM.SFO", "SAVEDATA/ULUS99999/ICON0.PNG", "SAVEDATA/ULUS99999/DATA.BIN")))
        assertEquals(Kind.Game, kind("game.zip", entries = listOf("Copper Wings.gba")))
        assertEquals(Kind.Game, kind("game and save.zip", entries = listOf("Copper Wings.gba", "Copper Wings.srm")))
    }

    @Test fun aStateIsNeverTakenForASave() {
        assertFalse(StateImport.looksLikeSave("game.state", ByteArray(64), 64))
        assertFalse(StateImport.looksLikeSave("x.sav", "RASTATE\u0001".toByteArray(), 8))
        assertTrue(StateImport.looksLikeSave("x.gcs", ByteArray(0), 0))
        // The size has to agree with the blocks the entry says.
        assertFalse(StateImport.looksLikeSave("download", gci(2).copyOf(0x1000), gci(3).size.toLong()))
    }

    @Test fun aSaveForAnotherGameOrRegionIsLeftOut() {
        val game = Game("a", "Kestrel Kart", GameSystem.GameCube, "file:/a", fileName = "Kestrel Kart.iso")
        fun found(code: String, file: String) = SaveImport.Found(file, File(file), SaveImport.GcSave(code, file), setOf(GameSystem.GameCube), listOf(file))
        val own = found("GKLE", "01-GKLE-one.gci")
        val pal = found("GKLP", "01-GKLP-one.gci")
        val other = found("GZZE", "01-GZZE-one.gci")
        val cartridge = SaveImport.Found("x.srm", File("x.srm"), SaveImport.Battery, setOf(GameSystem.GameBoy), listOf("x.srm"))
        val (kept, left) = SaveImport.forGame(listOf(own, pal, other, cartridge), game, "GKLE01")
        assertEquals(listOf(own), kept)
        assertEquals(3, left.size)
        assertTrue(left[0].second.contains("another region"))
        assertTrue(left[1].second.contains("another game"))
        assertTrue(left[2].second.contains("not a save for GameCube"))
        // With no code read from the disc, any GameCube save goes in; two for the same place, the last.
        val again = found("GKLE", "01-GKLE-one.gci")
        assertEquals(listOf(pal, again), SaveImport.forGame(listOf(own, pal, again), game, null).first)
    }
}
