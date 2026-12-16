package com.samgoldsteinm.kestrellab.sync

import java.io.DataInputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/**
 * Large save states from the iPhone (over 8 MB, such as GameCube, Wii and PS2 ones) are kept compressed there: the bytes
 * `TXL4`, then Apple's LZ4 stream (Texel/Emulation/SaveStateStore.swift). That stream is blocks, each `bv41`, its size
 * unpacked and packed (four bytes each, low byte first) and an LZ4 block; or `bv4-`, a size and the bytes as they are; and
 * `bv4$` at the end. A block may copy from the 64 KB before it. Synced states keep their bytes, so the emulator gets them
 * unpacked only when one is opened.
 */
object AppleLz4 {
    const val MAGIC = "TXL4"
    private const val WINDOW = 65_536

    fun isPacked(head: ByteArray) = head.size >= 4 && String(head, 0, 4, Charsets.ISO_8859_1) == MAGIC

    /** Unpacks a `TXL4` file's stream, the magic already read, into `output`. */
    fun unpack(input: InputStream, output: OutputStream) {
        val data = DataInputStream(input)
        var history = ByteArray(0)
        while (true) {
            val tag = ByteArray(4).also { data.readFully(it) }.toString(Charsets.ISO_8859_1)
            when (tag) {
                "bv4$" -> return
                "bv4-" -> {
                    val size = data.int()
                    val bytes = ByteArray(size).also { data.readFully(it) }
                    output.write(bytes)
                    history = keep(history, bytes, 0, size)
                }
                "bv41" -> {
                    val size = data.int()
                    val packed = ByteArray(data.int()).also { data.readFully(it) }
                    val out = ByteArray(history.size + size)
                    history.copyInto(out)
                    val end = block(packed, out, history.size)
                    if (end != out.size) throw IOException("a block unpacked to the wrong size")
                    output.write(out, history.size, size)
                    history = keep(ByteArray(0), out, 0, out.size)
                }
                else -> throw IOException("not an LZ4 stream")
            }
        }
    }

    private fun keep(old: ByteArray, bytes: ByteArray, from: Int, length: Int): ByteArray {
        val all = if (old.isEmpty()) bytes.copyOfRange(from, from + length) else old + bytes.copyOfRange(from, from + length)
        return if (all.size <= WINDOW) all else all.copyOfRange(all.size - WINDOW, all.size)
    }

    private fun DataInputStream.int(): Int {
        val bytes = ByteArray(4).also { readFully(it) }
        val value = (bytes[0].toInt() and 255) or ((bytes[1].toInt() and 255) shl 8) or ((bytes[2].toInt() and 255) shl 16) or ((bytes[3].toInt() and 255) shl 24)
        if (value < 0) throw IOException("a block is too large")
        return value
    }

    /** One LZ4 block into `out` from `at`; returns where it ended. */
    fun block(packed: ByteArray, out: ByteArray, at: Int): Int {
        var read = 0
        var write = at
        fun byte(): Int = if (read < packed.size) packed[read++].toInt() and 255 else throw EOFException("the block ends early")
        fun length(start: Int): Int {
            var length = start
            if (start == 15) while (true) { val more = byte(); length += more; if (more != 255) break }
            return length
        }
        while (read < packed.size) {
            val token = byte()
            val literals = length(token ushr 4)
            if (read + literals > packed.size || write + literals > out.size) throw IOException("damaged block")
            packed.copyInto(out, write, read, read + literals)
            read += literals
            write += literals
            if (read >= packed.size) break
            val offset = byte() or (byte() shl 8)
            val match = length(token and 15) + 4
            if (offset == 0 || offset > write || write + match > out.size) throw IOException("damaged block")
            // The copy may overlap what it writes: byte by byte.
            for (i in 0 until match) out[write + i] = out[write - offset + i]
            write += match
        }
        return write
    }
}
