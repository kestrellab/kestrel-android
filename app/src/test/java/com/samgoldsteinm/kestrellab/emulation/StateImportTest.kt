package com.samgoldsteinm.kestrellab.emulation

import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.zip.Deflater
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class StateImportTest {
    private val folder: File = Files.createTempDirectory("states").toFile()
    private val from = File(folder, "in.state")
    private val to = File(folder, "out.state")
    private val scratch = File(folder, "scratch.tmp")

    @After fun clean() { folder.deleteRecursively() }

    private fun le32(out: ByteArrayOutputStream, value: Long) { for (i in 0 until 4) out.write(((value ushr (8 * i)) and 0xFF).toInt()) }
    private fun le64(out: ByteArrayOutputStream, value: Long) { for (i in 0 until 8) out.write(((value ushr (8 * i)) and 0xFF).toInt()) }

    /** A state as RetroArch writes it: the header, then each block padded to 8 bytes. */
    private fun rastate(vararg blocks: Pair<String, ByteArray>, version: Int = 1): ByteArray {
        val out = ByteArrayOutputStream()
        out.write("RASTATE".toByteArray())
        out.write(version)
        for ((name, data) in blocks) {
            out.write(name.toByteArray())
            le32(out, data.size.toLong())
            out.write(data)
            repeat((8 - data.size % 8) % 8) { out.write(0) }
        }
        return out.toByteArray()
    }

    /** RetroArch's compressed file: the 20-byte header, then each chunk as its own zlib stream. */
    private fun rzip(data: ByteArray, chunk: Int, version: Int = 1): ByteArray {
        val out = ByteArrayOutputStream()
        out.write("#RZIPv".toByteArray())
        out.write(version)
        out.write('#'.code)
        le32(out, chunk.toLong())
        le64(out, data.size.toLong())
        var at = 0
        while (at < data.size) {
            val piece = data.copyOfRange(at, minOf(data.size, at + chunk))
            val deflater = Deflater(6)
            deflater.setInput(piece)
            deflater.finish()
            val packed = ByteArrayOutputStream()
            val buffer = ByteArray(4096)
            while (!deflater.finished()) packed.write(buffer, 0, deflater.deflate(buffer))
            deflater.end()
            le32(out, packed.size().toLong())
            out.write(packed.toByteArray())
            at += chunk
        }
        return out.toByteArray()
    }

    private fun core(size: Int) = ByteArray(size) { (it * 31 + 7).toByte() }

    private fun unwrap(bytes: ByteArray): ByteArray {
        from.writeBytes(bytes)
        StateImport.unwrap(from, to, scratch)
        assertFalse(scratch.exists())
        return to.readBytes()
    }

    private fun refused(bytes: ByteArray) {
        from.writeBytes(bytes)
        try {
            StateImport.unwrap(from, to, scratch)
            fail("should have been refused")
        } catch (problem: StateImport.Problem) {
            assertTrue(problem.message!!.isNotEmpty())
        }
        assertFalse(to.exists())
        assertFalse(scratch.exists())
    }

    @Test fun plainStateIsKeptAsItIs() {
        val plain = core(1000)
        assertArrayEquals(plain, unwrap(plain))
    }

    @Test fun memBlockIsTakenOut() {
        val state = core(1001)
        assertArrayEquals(state, unwrap(rastate("MEM " to state, "ACHV" to core(13), "END " to ByteArray(0))))
    }

    @Test fun memBlockAfterOthersIsFound() {
        val state = core(4099)
        assertArrayEquals(state, unwrap(rastate("ACHV" to core(5), "RPLY" to core(17), "MEM " to state, "END " to ByteArray(0))))
    }

    @Test fun noMemBlockIsRefused() = refused(rastate("ACHV" to core(5), "END " to ByteArray(0)))

    @Test fun memBlockAfterEndIsNotRead() = refused(rastate("END " to ByteArray(0), "MEM " to core(64)))

    @Test fun cutShortMemBlockIsRefused() = refused(rastate("MEM " to core(4000)).copyOf(2000))

    @Test fun newerVersionIsRefused() = refused(rastate("MEM " to core(64), version = 2))

    @Test fun emptyFileIsRefused() = refused(ByteArray(0))

    @Test fun compressedStateIsUnpackedAndUnwrapped() {
        val state = core(300_000)
        assertArrayEquals(state, unwrap(rzip(rastate("MEM " to state, "END " to ByteArray(0)), chunk = 65536)))
    }

    @Test fun compressedPlainStateIsUnpacked() {
        val plain = core(70_000)
        assertArrayEquals(plain, unwrap(rzip(plain, chunk = 32768)))
    }

    @Test fun zstandardIsRefused() = refused(rzip(core(100), chunk = 4096, version = 2))

    @Test fun damagedCompressionIsRefused() {
        val bytes = rzip(core(10_000), chunk = 4096)
        for (i in 24 until 40) bytes[i] = 0x55
        refused(bytes)
    }

    @Test fun receiveCopies() {
        val data = core(200_000)
        StateImport.receive(data.inputStream(), to)
        assertArrayEquals(data, to.readBytes())
    }
}
