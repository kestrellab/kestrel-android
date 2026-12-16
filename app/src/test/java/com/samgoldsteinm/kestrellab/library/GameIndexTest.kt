package com.samgoldsteinm.kestrellab.library

import java.util.zip.CRC32
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Every list and every disc here is made by the test itself. */
class GameIndexTest {
    private fun crc(bytes: ByteArray, from: Int = 0) = "c" + "%08X".format(CRC32().apply { update(bytes, from, bytes.size - from) }.value)
    private fun bytes(size: Int, seed: Int = 7) = ByteArray(size) { ((it * 31 + seed) % 251).toByte() }
    private fun keys(system: GameSystem, data: ByteArray) =
        GameIndex.cartridgeKeys(system, data.copyOf(minOf(512, data.size)), data.size.toLong()) { data.inputStream() }.map { it.key }
    private fun part(data: ByteArray) = GameIndex.Part { at, count ->
        if (at >= data.size) ByteArray(0) else data.copyOfRange(at.toInt(), minOf(data.size, at.toInt() + count))
    }

    @After fun forget() {
        GameIndex.forget()
    }

    @Test fun aListIsReadLineByLine() {
        val list = GameIndex.parse("Kestrel Quest (USA)\t1991\tPlatform\t2\tc0000ABCD sSLUS00001\nBroken line\nKestrel Quest (Europe)\t\t\t\tc0000ABCD\n".reader())
        assertEquals(Known("Kestrel Quest (USA)", 1991, "Platform", 2), list["c0000ABCD"])
        assertEquals(list["c0000ABCD"], list["sSLUS00001"])
        assertEquals(2, list.size)
    }

    @Test fun theFirstKeyFoundWinsAndAGuessMustNameItsRegion() {
        GameIndex.source = { system -> if (system == GameSystem.Saturn) "Hawk (Japan)\t1996\t\t\tsT12345\nHawk (Europe)\t\t\t\tsT1234550\n".reader() else null }
        GameIndex.forget()
        assertEquals("Hawk (Japan)", GameIndex.find(GameSystem.Saturn, listOf(GameIndex.Probe("sNOPE"), GameIndex.Probe("sT12345")))?.name)
        assertNull(GameIndex.find(GameSystem.Saturn, listOf(GameIndex.Probe("sT1234550", "(USA"))))
        assertEquals("Hawk (Europe)", GameIndex.find(GameSystem.Saturn, listOf(GameIndex.Probe("sT1234550", "(Europe")))?.name)
        assertTrue(GameIndex.list(GameSystem.Nes).isEmpty())
    }

    @Test fun namesReadAsTheyAreSaid() {
        assertEquals("The Legend of Kestrel", GameIndex.displayTitle("Legend of Kestrel, The (USA) (Rev 1)"))
        assertEquals("A Kestrel - Second Flight", GameIndex.displayTitle("Kestrel, A - Second Flight (Europe) [b]"))
        assertEquals("Kestrel Quest", GameIndex.displayTitle("Kestrel Quest (Japan)"))
        assertEquals("USA, Europe", GameIndex.region("Kestrel Quest (USA, Europe) (Rev 1)"))
        assertEquals("Japan", Known("Kestrel (Japan)").region)
        assertNull(GameIndex.region("Kestrel Quest (Proto)"))
        assertEquals("Kestrel Quest", Known("Kestrel Quest (USA)").title)
    }

    @Test fun aCartridgeIsSummedWithoutTheHeadersCopiersAdd() {
        val game = bytes(32768)
        assertEquals(listOf(crc(game)), keys(GameSystem.GameBoy, game))
        // An iNES header of 16 bytes.
        val nes = "NES\u001A".toByteArray(Charsets.ISO_8859_1) + ByteArray(12) + game
        assertEquals(listOf(crc(game)), keys(GameSystem.Nes, nes))
        // A Super NES copier's 512 bytes.
        assertEquals(listOf(crc(game)), keys(GameSystem.Snes, ByteArray(512) + game))
        // A PC Engine's 512 bytes.
        assertEquals(listOf(crc(game)), keys(GameSystem.PcEngine, ByteArray(512) + game))
        // A Lynx card is listed both ways.
        val lynx = "LYNX".toByteArray() + ByteArray(60) + game
        assertEquals(listOf(crc(lynx), crc(game)), keys(GameSystem.Lynx, lynx))
    }

    @Test fun aNintendo64DumpIsSummedInItsOwnByteOrder() {
        val big = byteArrayOf(0x80.toByte(), 0x37, 0x12, 0x40) + bytes(4092)
        val little = ByteArray(big.size) { big[it - it % 4 + 3 - it % 4] }
        val swapped = ByteArray(big.size) { big[it xor 1] }
        assertEquals(listOf(crc(big)), keys(GameSystem.N64, big))
        assertEquals(listOf(crc(big)), keys(GameSystem.N64, little))
        assertEquals(listOf(crc(big)), keys(GameSystem.N64, swapped))
    }

    @Test fun aTrimmedDsCardIsSummedAsIfFilledToItsSize() {
        // Capacity 128 KB << 0 = 128 KB; 96 KB used.
        val used = 96 * 1024
        val card = bytes(used)
        card[0x14] = 0
        card[0x80] = (used and 255).toByte(); card[0x81] = (used shr 8 and 255).toByte(); card[0x82] = (used shr 16).toByte(); card[0x83] = 0
        val full = card + ByteArray(128 * 1024 - used) { 0xFF.toByte() }
        val zeros = card + ByteArray(128 * 1024 - used)
        val found = keys(GameSystem.Ds, card)
        assertEquals(listOf(crc(card), crc(full), crc(zeros)), found)
    }

    @Test fun sumsPutTogetherMatchOneSum() {
        val a = bytes(1000, 3)
        val b = bytes(777, 9)
        val first = CRC32().apply { update(a) }.value
        val second = CRC32().apply { update(b) }.value
        assertEquals(CRC32().apply { update(a + b) }.value, Crc.combine(first, second, b.size.toLong()))
        assertEquals(CRC32().apply { update(a + ByteArray(5000) { 0xFF.toByte() }) }.value, Crc.appending(first, 5000, 0xFF))
    }

    /** A disc of plain 2048-byte sectors with one file in its top folder. */
    private fun iso(name: String, content: ByteArray, sector: Int = 2048, offset: Int = 0): ByteArray {
        val disc = ByteArray(sector * 24)
        fun put(number: Int, data: ByteArray) = data.copyInto(disc, number * sector + offset)
        fun le(value: Int) = byteArrayOf(value.toByte(), (value shr 8).toByte(), (value shr 16).toByte(), (value shr 24).toByte())
        fun record(extent: Int, size: Int, id: String): ByteArray {
            val ident = id.toByteArray(Charsets.ISO_8859_1)
            val length = 33 + ident.size + (if (ident.size % 2 == 0) 1 else 0)
            val r = ByteArray(length)
            r[0] = length.toByte()
            le(extent).copyInto(r, 2)
            le(size).copyInto(r, 10)
            r[32] = ident.size.toByte()
            ident.copyInto(r, 33)
            return r
        }
        val volume = ByteArray(2048)
        volume[0] = 1
        "CD001".toByteArray().copyInto(volume, 1)
        record(20, 2048, "\u0000").copyInto(volume, 156)
        put(16, volume)
        put(20, record(20, 2048, "\u0000") + record(20, 2048, "\u0001") + record(22, content.size, "$name;1"))
        put(22, content)
        return disc
    }

    @Test fun aPlayStationDiscIsKnownByTheSerialInItsSystemCnf() {
        val config = "BOOT = cdrom:\\SLUS_012.34;1\r\nTCB = 4\r\n".toByteArray()
        assertEquals(listOf("sSLUS01234"), GameIndex.discKeys(GameSystem.Ps1, part(iso("SYSTEM.CNF", config))).map { it.key })
        // Raw sectors, as a .bin keeps them.
        assertEquals(listOf("sSLUS01234"), GameIndex.discKeys(GameSystem.Ps1, part(iso("SYSTEM.CNF", config, 2352, 24))).map { it.key })
        val ps2 = "BOOT2 = cdrom0:\\SLES_501.23;1\r\n".toByteArray()
        assertEquals(listOf("sSLES50123"), GameIndex.discKeys(GameSystem.Ps2, part(iso("SYSTEM.CNF", ps2))).map { it.key })
        assertEquals(listOf("sULUS10041"), GameIndex.discKeys(GameSystem.Psp, part(iso("UMD_DATA.BIN", "ULUS-10041|0001|G".toByteArray()))).map { it.key })
        assertTrue(GameIndex.discKeys(GameSystem.Ps1, part(ByteArray(40000))).isEmpty())
    }

    @Test fun segaDiscsAreKnownByTheirHeaders() {
        val saturn = ByteArray(0x100)
        "SEGA SEGASATURN ".toByteArray().copyInto(saturn, 16)
        "MK-81009  ".toByteArray().copyInto(saturn, 16 + 0x20)
        "JTUBKAEL        ".toByteArray().copyInto(saturn, 16 + 0x40)
        assertEquals(listOf("sMK81009", "sMK8100950", "sMK810090"), GameIndex.discKeys(GameSystem.Saturn, part(saturn)).map { it.key })

        val dreamcast = ByteArray(0x100)
        "SEGA SEGAKATANA ".toByteArray().copyInto(dreamcast, 0)
        "JUE     ".toByteArray().copyInto(dreamcast, 48)
        "MK-51000  ".toByteArray().copyInto(dreamcast, 64)
        val dc = GameIndex.discKeys(GameSystem.Dreamcast, part(dreamcast))
        assertEquals(listOf("sMK51000", "s51000"), dc.map { it.key })
        assertEquals("(USA", dc[1].mustSay)

        val segaCd = ByteArray(0x300)
        "SEGADISCSYSTEM  ".toByteArray().copyInto(segaCd, 0)
        "GM MK-4401 -00".toByteArray().copyInto(segaCd, 0x180)
        assertEquals(listOf("sMK4401", "sMK440100"), GameIndex.discKeys(GameSystem.SegaCd, part(segaCd)).map { it.key })
    }

    @Test fun gameCubeAndWiiDiscsAreKnownByTheirCode() {
        val plain = "GKQE01".toByteArray() + ByteArray(100)
        assertEquals("GKQE01", GameIndex.nintendoCode(part(plain)))
        val rvz = "RVZ\u0001".toByteArray(Charsets.ISO_8859_1) + ByteArray(0x54) + "RKQP01".toByteArray() + ByteArray(10)
        assertEquals("RKQP01", GameIndex.nintendoCode(part(rvz)))
        assertNull(GameIndex.nintendoCode(part(ByteArray(64))))
    }

    @Test fun aTrackIsSummedWhole() {
        val track = bytes(10000)
        assertEquals(crc(track), GameIndex.trackKey(track.size.toLong()) { track.inputStream() }?.key)
        assertNull(GameIndex.trackKey(0) { track.inputStream() })
    }
}
