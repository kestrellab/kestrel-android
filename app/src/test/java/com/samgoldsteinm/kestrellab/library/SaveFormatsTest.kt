package com.samgoldsteinm.kestrellab.library

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Every save here is made up by the test: no real game's save is used. */
class SaveFormatsTest {
    private fun bytes(text: String) = text.toByteArray(Charsets.ISO_8859_1)
    private fun be16(to: ByteArray, at: Int, value: Int) { to[at] = (value shr 8).toByte(); to[at + 1] = value.toByte() }

    /** A GameCube directory entry for a made-up game. */
    private fun entry(name: String = "Kestrel test", blocks: Int = 2, first: Int = 5): ByteArray {
        val entry = ByteArray(0x40) { 0xFF.toByte() }
        bytes("GKLE01").copyInto(entry)
        entry.fill(0, 8, 0x28)
        bytes(name).copyInto(entry, 8)
        be16(entry, 0x2C, 0x1234)
        be16(entry, 0x36, first)
        be16(entry, 0x38, blocks)
        return entry
    }
    private fun blocks(count: Int, seed: Int) = ByteArray(count * 0x2000) { (it * 7 + seed).toByte() }

    @Test fun aGciIsTakenAsItIs() {
        val gci = entry() + blocks(2, 1)
        val read = SaveFormats.gci(gci)!!
        assertArrayEquals(gci, read.bytes)
        assertEquals("GKLE", read.code)
        assertEquals("01-GKLE-Kestrel test.gci", read.fileName)
        // A block count that doesn't fit the size: not a save.
        assertNull(SaveFormats.gci(entry(blocks = 3) + blocks(2, 1)))
    }

    @Test fun gameSharkAndActionReplaySavesBecomeGci() {
        val gci = entry() + blocks(2, 3)
        val gcs = ByteArray(0x150).also { bytes("GCSAVE").copyInto(it); entry(blocks = 1).copyInto(it, 0x110) } + blocks(2, 3)
        assertArrayEquals(gci, SaveFormats.gci(gcs)!!.bytes)
        val swapped = entry()
        for (p in intArrayOf(0x06, 0x2C, 0x2E, 0x30, 0x32, 0x34, 0x36, 0x38, 0x3A, 0x3C, 0x3E)) swapped[p] = swapped[p + 1].also { swapped[p + 1] = swapped[p] }
        val sav = ByteArray(0xC0).also { bytes("DATELGC_SAVE").copyInto(it); swapped.copyInto(it, 0x80) } + blocks(2, 3)
        assertArrayEquals(gci, SaveFormats.gci(sav)!!.bytes)
        assertNull(SaveFormats.gci(ByteArray(0x150) + blocks(2, 3)))
    }

    @Test fun aGciNameIsEscapedAsDolphinDoes() {
        val read = SaveFormats.gci(entry("a/b__c") + blocks(2, 1))!!
        assertEquals("01-GKLE-a__2f__b__5f____5f__c.gci", read.fileName)
    }

    @Test fun everySaveOnACardImageComesOut() {
        val card = ByteArray(0x80000)
        // An older directory in block 2, and the newer in block 1 with one save on blocks 5 and 7.
        card.fill(0xFF.toByte(), 0x2000, 0x6000)
        be16(card, 0x2000 + 0x1FFA, 5)
        be16(card, 0x4000 + 0x1FFA, 3)
        entry(blocks = 2, first = 5).copyInto(card, 0x2000)
        entry("Stale one", blocks = 1, first = 9).copyInto(card, 0x4000)
        be16(card, 0x6000 + 4, 2)
        be16(card, 0x6000 + 0x0A + (5 - 5) * 2, 7)
        be16(card, 0x6000 + 0x0A + (7 - 5) * 2, 0xFFFF)
        val data = blocks(2, 9)
        data.copyInto(card, 5 * 0x2000, 0, 0x2000)
        data.copyInto(card, 7 * 0x2000, 0x2000, 0x4000)
        val saves = SaveFormats.cardSaves(card)!!
        assertEquals(1, saves.size)
        assertArrayEquals(entry(blocks = 2, first = 5) + data, saves[0].bytes)
        assertNull(SaveFormats.cardSaves(ByteArray(0x80000)))
    }

    @Test fun regionsFollowTheGameCode() {
        assertEquals("USA", SaveFormats.gcRegion("GKLE"))
        assertEquals("EUR", SaveFormats.gcRegion("GKLP"))
        assertEquals("JAP", SaveFormats.gcRegion("GKLJ"))
    }

    @Test fun aPlayStationCardLosesItsHeader() {
        val card = SaveFormats.ps1Format()
        assertArrayEquals(card, SaveFormats.ps1Card(card))
        assertArrayEquals(card, SaveFormats.ps1Card(ByteArray(128) + card))
        assertArrayEquals(card, SaveFormats.ps1Card(ByteArray(3904) + card))
        assertNull(SaveFormats.ps1Card(ByteArray(0x20000)))
    }

    @Test fun aFormattedCardIsAsTheConsoleMakesIt() {
        val card = SaveFormats.ps1Format()
        assertEquals(0x0E, card[0x7F].toInt())
        assertEquals(0xA0, card[0x80].toInt() and 255)
        assertEquals(0xA0, card[0xFF].toInt() and 255) // checksum of a free entry
        assertArrayEquals(card.copyOf(0x80), card.copyOfRange(63 * 0x80, 64 * 0x80))
        assertTrue(SaveFormats.ps1Names(card).isEmpty())
    }

    @Test fun singleSavesGoOnACard() {
        val blocks = bytes("SC") + ByteArray(0x4000 - 2) { it.toByte() }
        val save = SaveFormats.Ps1Save("BASLUS-99999KESTREL", blocks)
        val card = SaveFormats.ps1Put(SaveFormats.ps1Format(), save)!!
        assertEquals(listOf("BASLUS-99999KESTREL"), SaveFormats.ps1Names(card))
        assertEquals(0x4000, SaveFormats.ps1Size(card, "BASLUS-99999KESTREL"))
        assertEquals(0x51, card[0x80].toInt()); assertEquals(0x53, card[0x100].toInt())
        assertEquals(1, card[0x88].toInt()) // the next block, less one
        assertArrayEquals(blocks, card.copyOfRange(0x2000, 0x6000))
        for (frame in 1..2) { val sum: Int = (0 until 0x80).fold(0) { acc, i -> acc xor (card[frame * 0x80 + i].toInt() and 255) }; assertEquals(0, sum) }
        // The same save again replaces it; a card can't hold more than 15 blocks.
        val again = SaveFormats.ps1Put(card, SaveFormats.Ps1Save("BASLUS-99999KESTREL", bytes("SC") + ByteArray(0x2000 - 2)))!!
        assertEquals(listOf("BASLUS-99999KESTREL"), SaveFormats.ps1Names(again))
        assertEquals(0x2000, SaveFormats.ps1Size(again, "BASLUS-99999KESTREL"))
        assertNull(SaveFormats.ps1Put(again, SaveFormats.Ps1Save("BASLUS-88888OTHER", bytes("SC") + ByteArray(15 * 0x2000 - 2))))
    }

    @Test fun singleSaveFilesAreRead() {
        val blocks = bytes("SC") + ByteArray(0x2000 - 2)
        val name = bytes("BASLUS-99999KESTREL")
        val mcs = ByteArray(0x80).also { it[0] = 0x51; name.copyInto(it, 0x0A) } + blocks
        val psx = ByteArray(54).also { name.copyInto(it) } + blocks
        val psv = ByteArray(0x84).also { bytes("\u0000VSP").copyInto(it); name.copyInto(it, 0x64) } + blocks
        for ((ending, file) in listOf("mcs" to mcs, "psx" to psx, "psv" to psv)) {
            val save = SaveFormats.ps1Single(ending, file)
            assertNotNull(ending, save)
            assertEquals("BASLUS-99999KESTREL", save!!.name)
            assertArrayEquals(blocks, save.blocks)
        }
        assertNull(SaveFormats.ps1Single("mcs", ByteArray(0x80) + ByteArray(0x2000)))
    }

    @Test fun nintendo64PartsGoInTheirPlaces() {
        val base = ByteArray(SaveFormats.N64_SIZE) { 0x11 }
        val eeprom = ByteArray(512) { 0x22 }
        val sram = ByteArray(0x8000) { 0x33 }
        val whole = SaveFormats.n64Merge(base, listOf(SaveFormats.N64Part.Eeprom to eeprom, SaveFormats.N64Part.Sram to sram))
        assertTrue(whole.left.isEmpty())
        assertEquals(SaveFormats.N64_SIZE, whole.save.size)
        assertEquals(0x22, whole.save[511].toInt()); assertEquals(0x11, whole.save[512].toInt())
        assertEquals(0x33, whole.save[0x20800].toInt()); assertEquals(0x11, whole.save[0x28800].toInt())
        // Without a whole save, the EEPROM and paks only.
        val pak = ByteArray(0x8000) { 0x44 }
        val part = SaveFormats.n64Merge(null, listOf(SaveFormats.N64Part.Eeprom to eeprom, SaveFormats.N64Part.Mempak to pak, SaveFormats.N64Part.Sram to sram))
        assertEquals(listOf(SaveFormats.N64Part.Sram), part.left)
        assertEquals(0x8800, part.save.size)
        assertEquals(0xFF, part.save[600].toInt() and 255)
        assertEquals(0x44, part.save[0x800].toInt())
        assertEquals(SaveFormats.N64Part.Eeprom, SaveFormats.n64Part("eep", 2048))
        assertNull(SaveFormats.n64Part("fla", 100))
    }

    @Test fun saturnMemoryLosesItsFiller() {
        val memory = ByteArray(SaveFormats.SATURN_INTERNAL) { (it % 97).toByte() }.also { bytes("BackUpRam Format").copyInto(it) }
        assertArrayEquals(memory, SaveFormats.saturn(memory, SaveFormats.SATURN_INTERNAL))
        val spread = ByteArray(memory.size * 2) { if (it % 2 == 0) 0xFF.toByte() else memory[it / 2] }
        assertArrayEquals(memory, SaveFormats.saturn(spread, SaveFormats.SATURN_INTERNAL))
        assertNull(SaveFormats.saturn(ByteArray(SaveFormats.SATURN_INTERNAL), SaveFormats.SATURN_INTERNAL))
    }

    @Test fun aVmuIsKnownByItsRootBlock() {
        val vmu = ByteArray(SaveFormats.VMU_SIZE).also { it.fill(0x55, 255 * 512, 255 * 512 + 16) }
        assertTrue(SaveFormats.vmu(vmu))
        assertTrue(!SaveFormats.vmu(ByteArray(SaveFormats.VMU_SIZE)))
    }

    @Test fun aParamSfoSaysItsTitle() {
        val keys = bytes("CATEGORY\u0000TITLE\u0000")
        val title = "Kestrel Test".toByteArray() + 0
        val sfo = ByteArray(20 + 32).also {
            bytes("\u0000PSF").copyInto(it)
            it[8] = 52; it[12] = (52 + keys.size).toByte(); it[16] = 2
            // CATEGORY: 2 bytes at 0; TITLE: at 4
            it[20 + 4] = 2; it[20 + 12] = 0
            it[36] = 9; it[36 + 4] = title.size.toByte(); it[36 + 12] = 4
        } + keys + bytes("MS\u0000\u0000") + title
        assertEquals("Kestrel Test", SaveFormats.sfoTitle(sfo))
        assertNull(SaveFormats.sfoTitle(ByteArray(40)))
    }

    @Test fun aWiiTitleIsItsGameCode() {
        assertEquals("RKLE", SaveFormats.wiiCode("524b4c45"))
        assertNull(SaveFormats.wiiCode("00000001"))
    }
}
