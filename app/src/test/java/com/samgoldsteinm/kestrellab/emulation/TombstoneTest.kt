package com.samgoldsteinm.kestrellab.emulation

import java.io.ByteArrayOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TombstoneTest {
    /** Writes protocol buffers the way Android does, for the decoder to read back. */
    private class Writer {
        val out = ByteArrayOutputStream()
        private fun varint(value: Long) {
            var v = value
            while (v and 0x7fL.inv() != 0L) { out.write(((v and 0x7f) or 0x80).toInt()); v = v ushr 7 }
            out.write(v.toInt())
        }
        fun number(field: Int, value: Long) = apply { varint((field shl 3).toLong()); varint(value) }
        fun fixed64(field: Int, value: Long) = apply { varint(((field shl 3) or 1).toLong()); for (i in 0 until 8) out.write((value ushr (8 * i)).toInt() and 0xff) }
        fun bytes(field: Int, value: ByteArray) = apply { varint(((field shl 3) or 2).toLong()); varint(value.size.toLong()); out.write(value) }
        fun text(field: Int, value: String) = bytes(field, value.toByteArray())
        fun message(field: Int, inner: Writer) = bytes(field, inner.out.toByteArray())
        fun done(): ByteArray = out.toByteArray()
    }

    private fun frame(relPc: Long, file: String, function: String = "", offset: Long = 0) =
        Writer().number(1, relPc).number(2, relPc + 0x7000_0000_0000L).number(3, 0x7fff_0000L).text(4, function).number(5, offset).text(6, file).text(8, "abcdef")

    private fun tombstone(): ByteArray {
        val crashed = Writer().number(1, 4321).text(2, "Emuthread")
            .message(3, Writer().text(1, "x0").number(2, 0))
            .message(4, frame(0x1a2b3c, "/data/app/~~abc==/com.samgoldsteinm.kestrellab-xyz==/lib/arm64/libdolphin_libretro.so", "Core::CPU::Run()", 28))
            .message(4, frame(0x55, "/apex/com.android.runtime/lib64/bionic/libc.so", "__start_thread", 64))
        val other = Writer().number(1, 1000).text(2, "main").message(4, frame(0x10, "/system/lib64/libc.so"))
        return Writer()
            .number(1, 3) // arm64
            .text(2, "google/device/build:15/fingerprint")
            .number(5, 1000).number(6, 4321).number(7, 10123)
            .text(9, "com.samgoldsteinm.kestrellab")
            .message(10, Writer().number(1, 11).text(2, "SIGSEGV").number(3, 1).text(4, "SEGV_MAPERR").number(8, 1).number(9, 0x10))
            .text(14, "")
            .message(15, Writer().text(1, "null pointer dereference"))
            .message(16, Writer().number(1, 1000).message(2, other))
            .message(16, Writer().number(1, 4321).message(2, crashed))
            .message(17, Writer().number(1, 0x1000).number(2, 0x2000).text(7, "/system/lib64/libc.so"))
            .number(22, 4096)
            .done()
    }

    @Test fun readsTheCrash() {
        val t = Tombstone.decode(tombstone())
        assertEquals(11, t.signal)
        assertEquals("SIGSEGV", t.signalName)
        assertEquals(1, t.code)
        assertEquals("SEGV_MAPERR", t.codeName)
        assertEquals(0x10L, t.faultAddress)
        assertEquals(listOf("null pointer dereference"), t.causes)
        assertEquals(4321, t.tid)
        assertEquals("Emuthread", t.threadName)
        assertEquals(2, t.frames.size)
        assertEquals(0x1a2b3cL, t.frames[0].relPc)
        assertEquals("libdolphin_libretro.so", t.frames[0].library)
        assertEquals("Core::CPU::Run()", t.frames[0].function)
        assertEquals(28L, t.frames[0].offset)
        assertEquals("SIGSEGV in libdolphin_libretro.so", t.short)
    }

    @Test fun readableLooksLikeAndroidsReport() {
        val text = Tombstone.decode(tombstone()).readable()
        assertTrue(text, text.startsWith("signal 11 (SIGSEGV), code 1 (SEGV_MAPERR), fault address 0x0000000000000010\n"))
        assertTrue(text, text.contains("cause: null pointer dereference"))
        assertTrue(text, text.contains("crashed thread 4321 'Emuthread':"))
        assertTrue(text, text.contains("  #00 pc 00000000001a2b3c  libdolphin_libretro.so (Core::CPU::Run()+28)"))
        assertTrue(text, text.contains("  #01 pc 0000000000000055  libc.so (__start_thread+64)"))
    }

    @Test fun anAbortNamesTheEmulatorNotLibc() {
        val crashed = Writer().number(1, 7).text(2, "CPU thread")
            .message(4, frame(0x1, "/apex/com.android.runtime/lib64/bionic/libc.so", "abort", 4))
            .message(4, frame(0x2, "/data/app/x/lib/arm64/libpcsx2_libretro.so", "Fail", 8))
        val bytes = Writer().number(6, 7)
            .message(10, Writer().number(1, 6).text(2, "SIGABRT").number(3, -6).text(4, "SI_TKILL"))
            .text(14, "assertion failed: x")
            .message(16, Writer().number(1, 7).message(2, crashed)).done()
        val t = Tombstone.decode(bytes)
        assertEquals("SIGABRT in libpcsx2_libretro.so", t.short)
        assertEquals(null, t.faultAddress)
        assertEquals(-6, t.code)
        assertTrue(t.readable().contains("abort message: assertion failed: x"))
    }

    @Test fun skipsWhatItDoesntKnowAndStopsAtBrokenBytes() {
        val good = Writer().fixed64(30, 99).number(6, 1).message(10, Writer().number(1, 11).text(2, "SIGSEGV")).done()
        assertEquals("SIGSEGV", Tombstone.decode(good).signalName)
        // Cut short in the middle of a field: what came before is kept, and nothing throws.
        val cut = good.copyOf(good.size - 3)
        Tombstone.decode(cut)
        assertEquals(Tombstone(), Tombstone.decode(byteArrayOf(0x7f, 0x7f)))
        Tombstone.decode(ByteArray(0))
    }
}
