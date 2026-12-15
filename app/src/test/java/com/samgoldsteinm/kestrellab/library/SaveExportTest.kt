package com.samgoldsteinm.kestrellab.library

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Exporting saves for other emulators. Every save here is made up by the test: no real game's save is used. */
class SaveExportTest {
    private fun bytes(text: String) = text.toByteArray(Charsets.ISO_8859_1)
    private fun be16(of: ByteArray, at: Int) = (of[at].toInt() and 255) shl 8 or (of[at + 1].toInt() and 255)
    private fun put16(to: ByteArray, at: Int, value: Int) { to[at] = (value shr 8).toByte(); to[at + 1] = value.toByte() }

    /** A .gci of a made-up game: its directory entry, then `blocks` blocks of made-up data. */
    private fun gci(code: String, name: String, blocks: Int, seed: Int): SaveFormats.Gci {
        val entry = ByteArray(0x40) { 0xFF.toByte() }
        bytes(code + "01").copyInto(entry)
        entry.fill(0, 8, 0x28)
        bytes(name).copyInto(entry, 8)
        put16(entry, 0x36, 1234) // where it was on its own card: the new card puts its own
        put16(entry, 0x38, blocks)
        return SaveFormats.Gci(entry + ByteArray(blocks * 0x2000) { (it * 13 + seed).toByte() })
    }

    /** The checksums Dolphin checks, worked out here on their own. */
    private fun checks(card: ByteArray, at: Int, from: Int, count: Int) {
        var sum = 0
        var inv = 0
        for (i in from until from + count step 2) { val w = be16(card, i); sum += w; inv += w xor 0xFFFF }
        sum = sum and 0xFFFF; inv = inv and 0xFFFF
        if (sum == 0xFFFF) sum = 0
        if (inv == 0xFFFF) inv = 0
        assertEquals(sum, be16(card, at))
        assertEquals(inv, be16(card, at + 2))
    }

    @Test fun gameCubeSavesMakeAWholeCardThatReadsBack() {
        val saves = listOf(gci("GKLE", "Kestrel one", 2, 1), gci("GKLE", "Kestrel two", 3, 2), gci("GKLP", "Kestrel three", 1, 3))
        val card = SaveFormats.gcCard(saves, japanese = false)!!
        // Memory Card 251: 16 megabits, 256 blocks.
        assertEquals(256 * 0x2000, card.size)
        assertEquals(16, be16(card, 0x22))
        assertEquals(0, be16(card, 0x24))
        checks(card, 0x1FC, 0, 0x1FC)
        for (block in 1..2) checks(card, block * 0x2000 + 0x1FFC, block * 0x2000, 0x1FFC)
        for (block in 3..4) checks(card, block * 0x2000, block * 0x2000 + 4, 0x1FFC)
        // Free blocks: 251 less the six used.
        assertEquals(245, be16(card, 3 * 0x2000 + 6))
        val back = SaveFormats.cardSaves(card)!!
        assertEquals(3, back.size)
        for ((made, read) in saves.zip(back)) {
            assertEquals(made.code, read.code)
            assertEquals(made.name, read.name)
            assertEquals(made.blocks, read.blocks)
            assertArrayEquals(made.bytes.copyOfRange(0x40, made.bytes.size), read.bytes.copyOfRange(0x40, read.bytes.size))
            assertTrue(read.same(made.bytes))
        }
        // Each save's file name is what Dolphin's GCI folder would call it, so a .gci from the card goes back as it was.
        assertEquals(saves[0].fileName, back[0].fileName)
    }

    @Test fun aJapaneseCardSaysSoAndABiggerCardIsUsedWhenNeeded() {
        val japanese = SaveFormats.gcCard(listOf(gci("GKLJ", "Kestrel", 1, 4)), japanese = true)!!
        assertEquals(1, be16(japanese, 0x24))
        // 300 blocks don't fit on a 251: the next size up, 507.
        val big = SaveFormats.gcCard(listOf(gci("GKLE", "Big", 150, 5), gci("GKLE", "Bigger", 150, 6)), japanese = false)!!
        assertEquals(32, be16(big, 0x22))
        assertEquals(2, SaveFormats.cardSaves(big)!!.size)
        // More than the largest card holds.
        assertNull(SaveFormats.gcCard(List(3) { gci("GKLE", "Huge $it", 700, it) }, japanese = false))
    }

    @Test fun anEmptyCardIsStillACard() {
        val card = SaveFormats.gcCard(emptyList(), japanese = false)!!
        checks(card, 0x1FC, 0, 0x1FC)
        assertEquals(251, be16(card, 3 * 0x2000 + 6))
        assertNull(SaveFormats.cardSaves(card)) // no saves on it
    }

    private fun ps1Blocks(count: Int, seed: Int) = ByteArray(count * 0x2000) { (it * 5 + seed).toByte() }.also { bytes("SC").copyInto(it) }

    @Test fun playStationSavesComeOffTheCardAsMcs() {
        var card = SaveFormats.ps1Format()
        val one = SaveFormats.Ps1Save("BASLUS-99901KESTREL", ps1Blocks(1, 1))
        val two = SaveFormats.Ps1Save("BESLES-99902KESTREL", ps1Blocks(3, 2))
        card = SaveFormats.ps1Put(card, one)!!
        card = SaveFormats.ps1Put(card, two)!!
        val saves = SaveFormats.ps1Saves(card)
        assertEquals(listOf(one.name, two.name), saves.map { it.name })
        assertArrayEquals(two.blocks, saves[1].blocks)
        // A .mcs reads back as the same save, and goes onto another card.
        val mcs = SaveFormats.ps1Mcs(saves[1])
        assertEquals(0x80 + 3 * 0x2000, mcs.size)
        var sum = 0
        for (i in 0 until 0x7F) sum = sum xor (mcs[i].toInt() and 255)
        assertEquals(sum, mcs[0x7F].toInt() and 255)
        val read = SaveFormats.ps1Single("mcs", mcs)!!
        assertEquals(two.name, read.name)
        assertArrayEquals(two.blocks, read.blocks)
        val other = SaveFormats.ps1Put(SaveFormats.ps1Format(), read)!!
        assertEquals(listOf(two.name), SaveFormats.ps1Names(other))
        // A card that isn't one has none.
        assertTrue(SaveFormats.ps1Saves(ByteArray(100)).isEmpty())
    }

    @Test fun aBrokenChainOfBlocksIsLeftOut() {
        val card = SaveFormats.ps1Put(SaveFormats.ps1Format(), SaveFormats.Ps1Save("BASLUS-99903KESTREL", ps1Blocks(2, 3)))!!
        // The first block points at itself.
        card[0x80 + 8] = 0
        card[0x80 + 9] = 0
        assertTrue(SaveFormats.ps1Saves(card).isEmpty())
    }

    @Test fun aNintendo64SaveSplitsIntoItsPartsAndBack() {
        val parts = listOf(
            SaveFormats.N64Part.Eeprom to ByteArray(0x800) { (it * 3).toByte() },
            SaveFormats.N64Part.Mempak to ByteArray(0x20000) { (it * 7 + 1).toByte() },
            SaveFormats.N64Part.Sram to ByteArray(0x8000) { (it * 11 + 2).toByte() },
        )
        val whole = SaveFormats.n64Merge(ByteArray(SaveFormats.N64_SIZE) { 0xFF.toByte() }, parts).save
        val split = SaveFormats.n64Parts(whole)
        // The FlashRAM was never written: it is left out.
        assertEquals(parts.map { it.first }, split.map { it.first })
        for ((made, got) in parts.zip(split)) assertArrayEquals(made.second, got.second)
        // Each part is the size Mupen64Plus reads.
        for ((part, data) in split) assertNotNull(SaveFormats.n64Part(when (part) {
            SaveFormats.N64Part.Eeprom -> "eep"; SaveFormats.N64Part.Mempak -> "mpk"; SaveFormats.N64Part.Sram -> "sra"; SaveFormats.N64Part.Flash -> "fla"
        }, data.size))
        assertTrue(SaveFormats.n64Parts(ByteArray(100)).isEmpty())
    }
}
