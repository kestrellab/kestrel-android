package com.samgoldsteinm.kestrellab.library

import org.apache.commons.compress.archivers.sevenz.SevenZArchiveEntry
import org.apache.commons.compress.archivers.sevenz.SevenZMethod
import org.apache.commons.compress.archivers.sevenz.SevenZMethodConfiguration
import org.apache.commons.compress.archivers.sevenz.SevenZOutputFile
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorOutputStream
import org.apache.commons.compress.compressors.gzip.GzipCompressorOutputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.tukaani.xz.LZMA2Options
import org.tukaani.xz.XZOutputStream
import java.io.File
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Archives made here, or by tools/make_test_archives.py (those with a password, and PPMd), unpacked as the app does it.
 * What is in each is plain text this test and that script make; nothing from any game.
 */
class ArchivesTest {
    @get:Rule val temp = TemporaryFolder()

    /** Kept the same as make_test_archives.py's content(). */
    private fun content(number: Int) = (0 until 2000).joinToString("") { "Kestrel Lab test file $number, line $it\n" }.toByteArray()

    /** Bytes that don't pack well, so that a big one is really big. */
    private fun noise(size: Int, seed: Int): ByteArray {
        var x = seed.toLong() * 6364136223846793005L + 1442695040888963407L
        return ByteArray(size) { x = x * 6364136223846793005L + 1442695040888963407L; (x ushr 33).toByte() }
    }

    private val files = mapOf("Copper Wings/Copper Wings.gba" to content(1), "notes.txt" to content(2))

    private fun unpack(archive: File, password: String? = null, watch: Archives.Watch = Archives.Watch()): Pair<File, Archives.Unpacked> {
        val head = archive.inputStream().use { it.readNBytes(512) }
        val kind = Archives.kind(archive.name, head) ?: error("not an archive: ${archive.name}")
        val into = temp.newFolder()
        return into to Archives.unpack(Archives.Source.of(archive), kind, archive.name, into, password, watch)
    }

    private fun assertHolds(into: File, expected: Map<String, ByteArray>) {
        for ((path, bytes) in expected) assertArrayEquals(path, bytes, File(into, path).readBytes())
    }

    private fun fixture(name: String): File {
        val url = javaClass.classLoader!!.getResource("archives/$name") ?: error("missing fixture $name: run tools/make_test_archives.py")
        return File(temp.root, name).also { target -> url.openStream().use { input -> target.outputStream().use { input.copyTo(it) } } }
    }

    private fun sevenZip(methods: List<SevenZMethodConfiguration>, contents: Map<String, ByteArray> = files): File {
        val file = File(temp.root, "made-${methods.joinToString("-") { it.method.name }}.7z")
        SevenZOutputFile(file).use { out ->
            out.setContentMethods(methods)
            for ((path, bytes) in contents) {
                out.putArchiveEntry(SevenZArchiveEntry().apply { name = path; size = bytes.size.toLong() })
                out.write(bytes)
                out.closeArchiveEntry()
            }
        }
        return file
    }

    private fun tar(out: OutputStream, contents: Map<String, ByteArray> = files) = TarArchiveOutputStream(out).use { tar ->
        tar.setLongFileMode(TarArchiveOutputStream.LONGFILE_POSIX)
        tar.setBigNumberMode(TarArchiveOutputStream.BIGNUMBER_POSIX)
        for ((path, bytes) in contents) {
            tar.putArchiveEntry(TarArchiveEntry(path).apply { size = bytes.size.toLong() })
            tar.write(bytes)
            tar.closeArchiveEntry()
        }
    }

    @Test fun eachKindIsKnownByItsStartOrName() {
        val zip = File(temp.root, "a.zip").also { f -> ZipOutputStream(f.outputStream()).use { it.putNextEntry(ZipEntry("x")); it.write(1) } }
        assertEquals(Archives.Kind.Zip, Archives.kind("whatever.bin", zip.readBytes()))
        assertEquals(Archives.Kind.SevenZip, Archives.kind("game.bin", byteArrayOf(0x37, 0x7A, 0xBC.toByte(), 0xAF.toByte(), 0x27, 0x1C, 0, 4)))
        assertEquals(Archives.Kind.Rar, Archives.kind("game.rar", "Rar!\u001a\u0007\u0001\u0000".toByteArray(Charsets.ISO_8859_1)))
        assertEquals(Archives.Kind.Gzip, Archives.kind("game.iso.gz", byteArrayOf(0x1F, 0x8B.toByte(), 8)))
        assertEquals(Archives.Kind.Xz, Archives.kind("game.tar.xz", byteArrayOf(0xFD.toByte(), 0x37, 0x7A, 0x58, 0x5A, 0)))
        assertEquals(Archives.Kind.Bzip2, Archives.kind("game.iso.bz2", "BZh91AY".toByteArray()))
        // A game whose first bytes happen to be "BZh" isn't a bzip2 file.
        assertNull(Archives.kind("Copper Wings.gba", "BZh91AY".toByteArray()))
        assertNull(Archives.kind("Copper Wings.gba", ByteArray(512)))
        val ustar = ByteArray(512).also { "ustar".toByteArray().copyInto(it, 257) }
        assertEquals(Archives.Kind.Tar, Archives.kind("games.tar", ustar))
        // Not yet read: the name says.
        assertEquals(Archives.Kind.SevenZip, Archives.kind("Copper Wings.7z", ByteArray(0)))
        assertEquals(Archives.Kind.Gzip, Archives.kind("games.tgz", ByteArray(0)))
        assertNull(Archives.kind("Copper Wings.gba", ByteArray(0)))
    }

    @Test fun sevenZipInEveryWayCommonsCompressWrites() {
        val ways = listOf(
            listOf(SevenZMethodConfiguration(SevenZMethod.COPY)),
            listOf(SevenZMethodConfiguration(SevenZMethod.LZMA)),
            listOf(SevenZMethodConfiguration(SevenZMethod.LZMA2)),
            listOf(SevenZMethodConfiguration(SevenZMethod.DEFLATE)),
            listOf(SevenZMethodConfiguration(SevenZMethod.BZIP2)),
            listOf(SevenZMethodConfiguration(SevenZMethod.BCJ_X86_FILTER), SevenZMethodConfiguration(SevenZMethod.LZMA2)),
            listOf(SevenZMethodConfiguration(SevenZMethod.BCJ_ARM_FILTER), SevenZMethodConfiguration(SevenZMethod.LZMA2)),
            listOf(SevenZMethodConfiguration(SevenZMethod.DELTA_FILTER), SevenZMethodConfiguration(SevenZMethod.LZMA2)),
        )
        for (way in ways) {
            val archive = sevenZip(way)
            assertEquals(files.values.sumOf { it.size.toLong() }, Archives.size(Archives.Source.of(archive), Archives.Kind.SevenZip, null))
            val (into, unpacked) = unpack(archive)
            assertHolds(into, files)
            assertEquals(files.keys.sorted(), unpacked.files.sorted())
        }
    }

    @Test fun tarAndEachPacker() {
        val plain = File(temp.root, "games.tar").also { tar(it.outputStream()) }
        val gz = File(temp.root, "games.tar.gz").also { tar(GzipCompressorOutputStream(it.outputStream())) }
        val tgz = File(temp.root, "games.tgz").also { tar(GzipCompressorOutputStream(it.outputStream())) }
        val xz = File(temp.root, "games.tar.xz").also { tar(XZOutputStream(it.outputStream(), LZMA2Options())) }
        val bz2 = File(temp.root, "games.tar.bz2").also { tar(BZip2CompressorOutputStream(it.outputStream())) }
        for (archive in listOf(plain, gz, tgz, xz, bz2)) assertHolds(unpack(archive).first, files)
    }

    @Test fun aSinglePackedFileIsNamedForTheArchive() {
        val gz = File(temp.root, "Copper Wings.iso.gz").also { f -> GzipCompressorOutputStream(f.outputStream()).use { it.write(content(3)) } }
        val (into, unpacked) = unpack(gz)
        assertEquals(listOf("Copper Wings.iso"), unpacked.files)
        assertArrayEquals(content(3), File(into, "Copper Wings.iso").readBytes())
        val xz = File(temp.root, "Copper Wings.gba.xz").also { f -> XZOutputStream(f.outputStream(), LZMA2Options()).use { it.write(content(4)) } }
        assertArrayEquals(content(4), File(unpack(xz).first, "Copper Wings.gba").readBytes())
    }

    @Test fun aBigFileGoesStraightToDiskWithProgress() {
        // Larger than the copy buffer many times over and than the space check's step; the progress only grows.
        val big = noise(80 shl 20, 7)
        val archive = sevenZip(listOf(SevenZMethodConfiguration(SevenZMethod.LZMA2)), mapOf("Big Disc/big.iso" to big))
        var last = -1L
        var total = 0L
        val (into, unpacked) = unpack(archive, watch = Archives.Watch(progress = { done, all -> assertTrue(done >= last); last = done; total = all }))
        assertEquals(big.size.toLong(), unpacked.bytes)
        assertEquals(big.size.toLong(), total)
        assertEquals(big.size.toLong(), last)
        assertArrayEquals(big, File(into, "Big Disc/big.iso").readBytes())
    }

    @Test fun stopsWhenTheSpaceRunsOut() {
        val big = noise(70 shl 20, 9)
        val archive = sevenZip(listOf(SevenZMethodConfiguration(SevenZMethod.COPY)), mapOf("big.iso" to big))
        // Too little space for the whole file: turned down before writing.
        try { unpack(archive, watch = Archives.Watch(room = { 10L shl 20 })); fail("unpacked without room") } catch (full: Archives.Full) { assertEquals(big.size.toLong(), full.needed) }
        // A stream whose size isn't known: stopped as the space falls below the margin.
        val gz = File(temp.root, "big.iso.gz").also { f -> GzipCompressorOutputStream(f.outputStream()).use { it.write(big) } }
        var written = 0L
        try {
            unpack(gz, watch = Archives.Watch(room = { (100L shl 20) - written }, margin = 50L shl 20, progress = { done, _ -> written = done * 2 }))
            fail("unpacked past the margin")
        } catch (_: Archives.Full) {}
    }

    @Test fun stopsWhenAskedTo() {
        val archive = sevenZip(listOf(SevenZMethodConfiguration(SevenZMethod.COPY)), mapOf("big.iso" to noise(4 shl 20, 3)))
        var reads = 0
        try { unpack(archive, watch = Archives.Watch(going = { ++reads < 5 })); fail("didn't stop") } catch (_: java.util.concurrent.CancellationException) {}
    }

    @Test fun namesStayInsideTheFolder() {
        assertEquals("evil.txt", Archives.safePath("../../evil.txt"))
        assertEquals("a/b.txt", Archives.safePath("/a/./b.txt"))
        assertEquals("Games/Sonic- The Game.md", Archives.safePath("Games\\Sonic: The Game.md"))
        assertNull(Archives.safePath("../.."))
        val zip = File(temp.root, "escape.zip").also { f ->
            ZipOutputStream(f.outputStream()).use { z -> z.putNextEntry(ZipEntry("../../outside.txt")); z.write(content(5)) }
        }
        val (into, unpacked) = unpack(zip)
        assertEquals(listOf("outside.txt"), unpacked.files)
        assertTrue(File(into, "outside.txt").isFile)
        assertFalse(File(into.parentFile!!.parentFile, "outside.txt").exists())
    }

    @Test fun zipsWithAPassword() {
        for (name in listOf("locked-zipcrypto.zip", "locked-aes.zip")) {
            val archive = fixture(name)
            assertTrue(name, Archives.zipLocked(Archives.Source.of(archive)))
            try { unpack(archive); fail("$name opened without its password") } catch (locked: Archives.Locked) { assertFalse(locked.wrong) }
            try { unpack(archive, "wrong password"); fail("$name opened with a wrong password") } catch (locked: Archives.Locked) { assertTrue(locked.wrong) }
            assertHolds(unpack(archive, "kestrel").first, files)
        }
        val open = File(temp.root, "open.zip").also { f -> ZipOutputStream(f.outputStream()).use { z -> z.putNextEntry(ZipEntry("a")); z.write(1) } }
        assertFalse(Archives.zipLocked(Archives.Source.of(open)))
    }

    @Test fun sevenZipsWithAPassword() {
        for (name in listOf("locked.7z", "locked-names.7z")) {
            val archive = fixture(name)
            try { unpack(archive); fail("$name opened without its password") } catch (locked: Archives.Locked) { assertFalse(locked.wrong) }
            try { unpack(archive, "wrong password"); fail("$name opened with a wrong password") } catch (locked: Archives.Locked) { assertTrue(locked.wrong) }
            assertHolds(unpack(archive, "kestrel").first, files)
        }
    }

    @Test fun whatCantBeOpenedSaysWhy() {
        try { unpack(fixture("ppmd.7z")); fail("PPMd opened") } catch (problem: Archives.Problem) { assertTrue(problem.message!!, problem.message!!.contains("PPMd")) }
        val rar = File(temp.root, "game.rar").also { it.writeBytes("Rar!\u001a\u0007\u0001\u0000".toByteArray(Charsets.ISO_8859_1) + ByteArray(64)) }
        try { unpack(rar); fail("RAR opened") } catch (problem: Archives.Problem) { assertEquals(Archives.RAR_WORDS, problem.message) }
        val broken = File(temp.root, "broken.7z").also { it.writeBytes(sevenZip(listOf(SevenZMethodConfiguration(SevenZMethod.LZMA2))).readBytes().copyOf(40)) }
        try { unpack(broken); fail("a broken 7z opened") } catch (_: Archives.Problem) {}
    }

    @Test fun winZipKeysAreMadeAsTheStandardSays() {
        // RFC 6070's first PBKDF2-HMAC-SHA1 vector.
        val key = Archives.ZipLock.pbkdf2("password".toByteArray(), "salt".toByteArray(), 1, 20)
        assertEquals("0c60c80f961f0e71f3a9b524af6012062fe037a6", key.joinToString("") { "%02x".format(it) })
        val twice = Archives.ZipLock.pbkdf2("password".toByteArray(), "salt".toByteArray(), 2, 20)
        assertEquals("ea6c014dc72d6f8ccd1ed92ace1d41f0d8de8957", twice.joinToString("") { "%02x".format(it) })
    }
}
