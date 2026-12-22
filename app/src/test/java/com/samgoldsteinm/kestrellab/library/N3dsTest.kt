package com.samgoldsteinm.kestrellab.library

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** 3DS seeds, file kinds and the words for a stopped decryption. Every seed here is made up in the test. */
class N3dsTest {
    @get:Rule val temp = TemporaryFolder()

    private fun seed(n: Int) = ByteArray(16) { (it * 7 + n).toByte() }

    @Test fun singleSeedFilesAreNamedForTheirTitle() {
        assertEquals(0x00040000001BEF00L, N3ds.singleSeedTitleId("00040000001BEF00.dat", 16))
        assertEquals(0x0004000000ABC100L, N3ds.singleSeedTitleId("0004000000abc100.bin", 16))
        assertNull(N3ds.singleSeedTitleId("00040000001BEF00.dat", 17))
        assertNull(N3ds.singleSeedTitleId("0004000001BEF00.dat", 16))
        assertNull(N3ds.singleSeedTitleId("00040000001BEF00.txt", 16))
        assertNull(N3ds.singleSeedTitleId("0004000000ZZZZ00.dat", 16))
        assertTrue(N3ds.isSeedFile("SeedDB.bin", 4096))
    }

    @Test fun seedDatabaseRoundTrip() {
        val seeds = mapOf(0x0004000000ABC100L to seed(1), 0x00040000001BEF00L to seed(2))
        val bytes = N3ds.serializeSeeds(seeds)
        assertEquals(16 + 2 * 32, bytes.size)
        assertEquals(2, bytes[0].toInt())
        // Sorted by title ID, little-endian, the seed after it.
        assertEquals(0x00, bytes[16].toInt())
        assertEquals(0xEF.toByte(), bytes[17])
        val back = N3ds.parseSeeds(bytes)
        assertEquals(seeds.keys, back.keys)
        for ((id, value) in seeds) assertArrayEquals(value, back[id])
    }

    @Test fun notASeedDatabase() {
        for (bytes in listOf(ByteArray(8), ByteArray(16), ByteArray(48).also { it[0] = 5 })) {
            try {
                N3ds.parseSeeds(bytes)
                fail("read as seeds")
            } catch (_: N3ds.Problem) {}
        }
        try {
            N3ds.addSeeds("notes.dat", ByteArray(40), temp.newFile("db.bin"))
            fail("added")
        } catch (problem: N3ds.Problem) {
            assertEquals("notes.dat isn't a seeddb.bin or a game's seed file (<title ID>.dat).", problem.message)
        }
    }

    @Test fun seedsAreAddedTogether() {
        val database = temp.root.resolve("Azahar/sysdata/seeddb.bin")
        assertEquals(listOf(0x00040000001BEF00L), N3ds.addSeeds("00040000001BEF00.dat", seed(3), database))
        val more = N3ds.serializeSeeds(mapOf(0x0004000000ABC100L to seed(4), 0x00040000001BEF00L to seed(5)))
        assertEquals(2, N3ds.addSeeds("seeddb.bin", more, database).size)
        val all = N3ds.parseSeeds(database.readBytes())
        assertEquals(2, all.size)
        assertArrayEquals(seed(5), all[0x00040000001BEF00L]) // the newer seed for the same title replaces the older
        assertArrayEquals(seed(4), all[0x0004000000ABC100L])
    }

    @Test fun kindsFromTheTitleId() {
        assertEquals(N3ds.Kind.Game, N3ds.kind(false, 0x0004000E00ABC100L))
        assertEquals(N3ds.Kind.Game, N3ds.kind(true, 0x0004000000ABC100L))
        assertEquals(N3ds.Kind.Game, N3ds.kind(true, 0x0004000200ABC100L))
        assertEquals(N3ds.Kind.Update(0x0004000000ABC100L), N3ds.kind(true, 0x0004000E00ABC100L))
        assertEquals(N3ds.Kind.AddOn(0x0004000000ABC100L), N3ds.kind(true, 0x0004008C00ABC100L))
        assertEquals(N3ds.Kind.Unusable(0x00040010L), N3ds.kind(true, 0x0004001020008000L))
    }

    /** A .cia's outline as its header describes it: no certificates, ticket or contents worth anything, only the sizes. */
    private fun cia(titleId: Long, content: Long, meta: Int = 0): ByteArray {
        val cert = 0xA00; val ticket = 0x350; val tmd = 0xB34
        val tmdAt = 0x2DC0 // each part 64-byte aligned: certificates at 0x2040, ticket at 0x2A40, metadata here
        val file = ByteArray(tmdAt + tmd)
        fun le(at: Int, value: Long, bytes: Int) { for (i in 0 until bytes) file[at + i] = (value ushr (8 * i)).toByte() }
        le(0, 0x2020, 4); le(8, cert.toLong(), 4); le(0xC, ticket.toLong(), 4); le(0x10, tmd.toLong(), 4); le(0x14, meta.toLong(), 4); le(0x18, content, 8)
        for (i in 0 until 8) file[tmdAt + 0x18C + i] = (titleId ushr (56 - 8 * i)).toByte()
        return file
    }

    private fun reader(bytes: ByteArray) = N3ds.Reader { offset, count ->
        if (offset + count > bytes.size) null else bytes.copyOfRange(offset.toInt(), offset.toInt() + count)
    }

    @Test fun ciaTitleIdAndCompleteness() {
        val file = cia(0x0004000E00ABC100L, content = 0x10000)
        assertEquals(0x0004000E00ABC100L, N3ds.ciaTitleId(reader(file)))
        assertEquals(N3ds.Kind.Update(0x0004000000ABC100L), N3ds.kind(true, N3ds.ciaTitleId(reader(file))!!))
        val whole = 0x2040L + 0xA00 + 0x380 + 0xB40 + 0x10000
        assertEquals(true, N3ds.isComplete(whole, reader(file)))
        assertEquals(false, N3ds.isComplete(whole - 1, reader(file)))
        assertNull(N3ds.ciaTitleId(reader(ByteArray(0x400))))
        val ncsd = ByteArray(0x200).also { "NCSD".toByteArray().copyInto(it, 0x100); it[0x120] = 1; it[0x124] = 4 }
        assertEquals(true, N3ds.isComplete(5L * 0x200, reader(ncsd)))
        assertEquals(false, N3ds.isComplete(4L * 0x200, reader(ncsd)))
    }

    @Test fun theExtraDataAGameUses() {
        fun le(bytes: ByteArray, at: Int, value: Long, count: Int) { for (i in 0 until count) bytes[at + i] = (value ushr (8 * i)).toByte() }
        fun program(at: Int, flags: Int = 4, other: Int = 0, inside: Long = 0x000400000011C400L) = ByteArray(at + 0x600).also {
            "NCCH".toByteArray().copyInto(it, at + 0x100)
            le(it, at + 0x118, 0x000400000011C400L, 8)
            le(it, at + 0x180, 0x400, 4)
            it[at + 0x18F] = flags.toByte()
            le(it, at + 0x400, inside, 8)
            le(it, at + 0x430, 0x11C5, 8)
            it[at + 0x44F] = other.toByte()
        }
        assertEquals(0x11C5L, N3ds.extdataId(reader(program(0))))
        val card = program(0x4000).also { "NCSD".toByteArray().copyInto(it, 0x100); le(it, 0x120, 0x20, 4) }
        assertEquals(0x11C5L, N3ds.extdataId(reader(card)))
        assertNull(N3ds.extdataId(reader(program(0, flags = 0))))
        assertNull(N3ds.extdataId(reader(program(0, other = 2))))
        assertNull(N3ds.extdataId(reader(program(0, inside = 5))))
        assertNull(N3ds.extdataId(reader(ByteArray(0x800))))
    }

    @Test fun wordsForAStoppedRun() {
        assertEquals("slot0x25KeyX, common1", N3ds.missingKeyNames("The keys file is missing: slot0x25KeyX, common1."))
        assertEquals(812L shl 20, N3ds.neededBytes("Not enough free space for the decrypted copy (needs 812 MB free)."))
        assertNull(N3ds.neededBytes("no number"))
        val words = N3ds.explain(N3dsCrypto.Failure(N3dsCrypto.MISSING_KEY, "The keys file is missing: slot0x18KeyX."))
        assertTrue(words, words.startsWith("Your aes_keys.txt is missing slot0x18KeyX. "))
        assertTrue(N3ds.explain(N3dsCrypto.Failure(N3dsCrypto.NO_SPACE, "(needs 2048 MB free)")).contains("2.0 GB"))
    }
}
