package com.samgoldsteinm.kestrellab.library

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/** The Wii system import, on a NAND these tests build: a made-up key, a tiny file system, nothing from a real Wii. */
class WiiNandTest {
    private val key = ByteArray(16) { (0x40 + it).toByte() }
    private val keys = ByteArray(0x400).also { key.copyInto(it, 0x158) }

    private fun encrypt(plain: ByteArray, with: ByteArray = key): ByteArray =
        Cipher.getInstance("AES/CBC/NoPadding").apply { init(Cipher.ENCRYPT_MODE, SecretKeySpec(with, "AES"), IvParameterSpec(ByteArray(16))) }.doFinal(plain)

    /** A plain (no ECC) 512 MB backup, kept sparse: the superblock and a few clusters; everything else reads as zeros. */
    private fun backup(with: ByteArray = key): Map<Long, ByteArray> {
        val block = ByteArray(0x40000)
        "SFFS".toByteArray().copyInto(block, 0)
        block[7] = 5 // version
        fun put16(at: Int, v: Int) { block[at] = (v shr 8).toByte(); block[at + 1] = v.toByte() }
        fun put32(at: Int, v: Int) { put16(at, v ushr 16); put16(at + 2, v and 0xFFFF) }
        fun entry(index: Int, name: String, mode: Int, sub: Int, sib: Int, size: Int) {
            val e = 0x1000C + index * 0x20
            name.toByteArray().copyInto(block, e)
            block[e + 12] = mode.toByte()
            put16(e + 14, sub); put16(e + 16, sib); put32(e + 18, size)
        }
        entry(0, "/", 2, 1, 0xFFFF, 0)
        entry(1, "title", 2, 2, 3, 0)
        entry(2, "title.tmd", 1, 5, 0xFFFF, 20)
        entry(3, "tmp", 2, 0xFFFF, 4, 0) // left out: not a folder an import takes
        entry(4, "shared2", 2, 5, 0xFFFF, 0)
        entry(5, "a:b", 1, 7, 0xFFFF, 0x4000 + 10)
        put16(0x0C + 7 * 2, 9) // cluster 7 continues in 9
        put16(0x0C + 9 * 2, 0xFFFB)
        put16(0x0C + 5 * 2, 0xFFFB)
        val tmd = ByteArray(0x4000).also { byteArrayOf(0, 1, 0, 1).copyInto(it); it[19] = 0x77 }
        val first = ByteArray(0x4000) { 1 }
        val second = ByteArray(0x4000) { 2 }
        return mapOf(0x1FC00000L + 0x40000L * 3 to block, 5L * 0x4000 to encrypt(tmd, with), 7L * 0x4000 to encrypt(first, with), 9L * 0x4000 to encrypt(second, with))
    }

    private fun source(parts: Map<Long, ByteArray>) = BootMiiNand.Source { offset, out, at, count ->
        out.fill(0, at, at + count)
        for ((start, bytes) in parts) {
            val from = maxOf(offset, start)
            val to = minOf(offset + count, start + bytes.size)
            if (from < to) bytes.copyInto(out, (at + from - offset).toInt(), (from - start).toInt(), (to - start).toInt())
        }
    }

    private fun temp() = kotlin.io.path.createTempDirectory("wii-nand").toFile()

    @Test fun decryptsABackup() {
        val out = temp()
        try {
            assertEquals(2, BootMiiNand.extract(BootMiiNand.PLAIN_SIZE, source(backup()), keys, out))
            val tmd = File(out, "title/title.tmd").readBytes()
            assertEquals(20, tmd.size)
            assertEquals(0x77, tmd[19].toInt())
            val file = File(out, "shared2/a__3a__b").readBytes()
            assertEquals(0x4000 + 10, file.size)
            assertTrue(file.copyOfRange(0, 0x4000).all { it == 1.toByte() } && file.copyOfRange(0x4000, file.size).all { it == 2.toByte() })
            assertFalse(File(out, "tmp").exists())
        } finally { out.deleteRecursively() }
    }

    private fun problem(block: () -> Unit): String = try { block(); fail("no problem"); "" } catch (e: WiiNand.Problem) { e.message!! }

    @Test fun saysWhatIsWrong() {
        val out = temp()
        try {
            val other = ByteArray(0x400).also { ByteArray(16) { 9 }.copyInto(it, 0x158) }
            assertEquals("These keys don't belong to this nand.bin. Choose the keys.bin BootMii saved together with it, from the same Wii.",
                problem { BootMiiNand.extract(BootMiiNand.PLAIN_SIZE, source(backup()), other, out) })
            assertEquals("This nand.bin has no keys inside it. Choose it together with the keys.bin BootMii saved from the same Wii.",
                problem { BootMiiNand.extract(BootMiiNand.ECC_SIZE, source(backup()), null, out) })
            assertEquals("This file isn't a BootMii nand.bin: its size doesn't match a Wii NAND backup.",
                problem { BootMiiNand.extract(1234, source(backup()), keys, out) })
            assertEquals("No Wii file system was found in this nand.bin. Make a new backup with BootMii and try again.",
                problem { BootMiiNand.extract(BootMiiNand.PLAIN_SIZE, source(emptyMap()), keys, out) })
        } finally { out.deleteRecursively() }
    }

    @Test fun namesAsDolphinEscapesThem() {
        assertEquals("a__3a__b", WiiNand.escapedName("a:b"))
        assertEquals("__2e____2e__", WiiNand.escapedName(".."))
        assertEquals("x__5f____5f__y", WiiNand.escapedName("x__y"))
        assertEquals("RSPE", WiiImportPlan.gameCode("52535045"))
        assertEquals(null, WiiImportPlan.gameCode("00000001"))
    }

    @Test fun importPlanAndApply() {
        val source = temp(); val destination = temp(); val backups = temp()
        try {
            fun write(root: File, path: String, text: String) = File(root, path).apply { parentFile?.mkdirs() }.writeText(text)
            write(source, "title/00010000/52535045/data/save.bin", "backup save")
            write(source, "title/00010000/52414141/data/save.bin", "new game save")
            write(source, WiiNand.MII_FILE, "backup miis")
            write(source, "sys/SYSCONF", "backup settings")
            write(source, "tmp/junk", "left out")
            write(destination, "title/00010000/52535045/data/save.bin", "my save")
            write(destination, WiiNand.MII_FILE, "my miis")
            val plan = WiiImportPlan.make(source, destination)
            assertEquals(listOf("sys/SYSCONF", "title/00010000/52414141/data/save.bin"), plan.newFiles.sorted())
            assertEquals(listOf("Save for RSPE", "Mii characters"), plan.conflicts.map { it.title })
            plan.conflicts.first { it.kind == WiiImportPlan.Kind.Save }.useBackup = true
            val outcome = plan.apply(destination, backups)
            assertEquals(2, outcome.added); assertEquals(1, outcome.replaced); assertEquals(1, outcome.kept)
            assertEquals("backup save", File(destination, "title/00010000/52535045/data/save.bin").readText())
            assertEquals("my miis", File(destination, WiiNand.MII_FILE).readText())
            val aside = backups.listFiles()!!.single()
            assertEquals("my save", File(aside, "title/00010000/52535045/data/save.bin").readText())
            assertFalse(File(destination, "tmp").exists())
        } finally { source.deleteRecursively(); destination.deleteRecursively(); backups.deleteRecursively() }
    }

    @Test fun sameKeyRoundTrip() {
        val plain = ByteArray(32) { it.toByte() }
        val back = Cipher.getInstance("AES/CBC/NoPadding").apply { init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(ByteArray(16))) }.doFinal(encrypt(plain))
        assertArrayEquals(plain, back)
    }
}
