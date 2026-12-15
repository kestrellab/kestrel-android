package com.samgoldsteinm.kestrellab.emulation

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.io.RandomAccessFile
import java.util.zip.DataFormatException
import java.util.zip.Inflater

/**
 * A save state brought in from a file: a plain libretro state is kept as it is; RetroArch's own files are unwrapped to the
 * core's state inside them. RetroArch (tasks/task_save.c) writes "RASTATE" and a version byte, then blocks, each a 4-letter
 * name and a little-endian 32-bit length, padded to 8 bytes; the core's state is the "MEM " block. It may also compress the
 * whole file (libretro-common/streams/rzip_stream.c): "#RZIPv", a version byte, "#", the chunk size (32 bits) and the whole
 * size (64 bits), then chunks, each a 32-bit length and its own zlib stream. Version 2 is Zstandard, which Android can't
 * read without a library, so it is refused with a way round it.
 *
 * Plain files only, no Android: the unit tests run it as it is.
 */
object StateImport {
    /** Larger than any console's state; anything bigger isn't one. */
    const val MOST = 512L shl 20

    class Problem(message: String) : Exception(message)

    private val rastate = "RASTATE".toByteArray(Charsets.US_ASCII)
    private val rzip = byteArrayOf('#'.code.toByte(), 'R'.code.toByte(), 'Z'.code.toByte(), 'I'.code.toByte(), 'P'.code.toByte(), 'v'.code.toByte())
    private const val RZIP_HEADER = 20
    private const val RZIP_MOST_CHUNK = 64L shl 20

    /** Copies `input` to `to`, giving up past [MOST]. */
    fun receive(input: InputStream, to: File) {
        var total = 0L
        to.outputStream().use { out ->
            val buffer = ByteArray(1 shl 16)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                total += n
                if (total > MOST) throw Problem("That file is too large to be a save state.")
                out.write(buffer, 0, n)
            }
        }
    }

    /**
     * Writes the core's state from `from` into `to`. `scratch` is used for a compressed file's contents and removed after.
     * Throws [Problem] with words for the player.
     */
    fun unwrap(from: File, to: File, scratch: File) {
        try {
            val length = from.length()
            if (length == 0L) throw Problem("That file is empty.")
            if (length > MOST) throw Problem("That file is too large to be a save state.")
            var source = from
            val head = start(from, RZIP_HEADER)
            if (head.size >= RZIP_HEADER && starts(head, rzip) && head[7] == '#'.code.toByte()) {
                when (head[6].toInt()) {
                    1 -> { inflate(from, scratch); source = scratch }
                    2 -> throw Problem("RetroArch compressed this state in a way Kestrel Lab can't read. In RetroArch, turn off Settings › Saving › Save State Compression, save the state again and import that one.")
                    else -> throw Problem("That file is compressed in a way Kestrel Lab doesn't know.")
                }
            }
            val inner = start(source, 8)
            if (inner.size >= 8 && starts(inner, rastate)) memBlock(source, to)
            else if (source === from) from.copyTo(to, overwrite = true)
            else if (!scratch.renameTo(to)) scratch.copyTo(to, overwrite = true)
            if (to.length() == 0L) throw Problem("There is no game state in that file.")
        } catch (problem: Problem) {
            to.delete()
            throw problem
        } catch (e: IOException) {
            to.delete()
            throw Problem("That file couldn't be read.")
        } finally {
            scratch.delete()
        }
    }

    private fun start(file: File, count: Int): ByteArray = file.inputStream().use { input ->
        val bytes = ByteArray(count)
        var got = 0
        while (got < count) {
            val n = input.read(bytes, got, count - got)
            if (n < 0) break
            got += n
        }
        bytes.copyOf(got)
    }

    private fun starts(bytes: ByteArray, prefix: ByteArray) = bytes.size >= prefix.size && prefix.indices.all { bytes[it] == prefix[it] }

    private fun le32(bytes: ByteArray, at: Int): Long =
        (bytes[at].toLong() and 0xFF) or ((bytes[at + 1].toLong() and 0xFF) shl 8) or ((bytes[at + 2].toLong() and 0xFF) shl 16) or ((bytes[at + 3].toLong() and 0xFF) shl 24)

    /** The "MEM " block of a RetroArch state, alone. */
    private fun memBlock(source: File, to: File) {
        RandomAccessFile(source, "r").use { file ->
            val length = file.length()
            val version = ByteArray(8).also { file.readFully(it) }[7].toInt()
            if (version != 1) throw Problem("That state comes from a newer RetroArch than Kestrel Lab knows.")
            var at = 8L
            val header = ByteArray(8)
            while (at + 8 <= length) {
                file.seek(at)
                file.readFully(header)
                val name = String(header, 0, 4, Charsets.US_ASCII)
                val size = le32(header, 4)
                if (name == "END ") break
                if (name == "MEM ") {
                    if (size == 0L || at + 8 + size > length) throw Problem("That RetroArch state is cut short.")
                    to.outputStream().use { out -> copyRange(file, at + 8, size, out) }
                    return
                }
                at += 8 + ((size + 7) and 7L.inv())
            }
        }
        throw Problem("There is no game state in that RetroArch file.")
    }

    private fun copyRange(file: RandomAccessFile, from: Long, count: Long, out: OutputStream) {
        file.seek(from)
        val buffer = ByteArray(1 shl 16)
        var left = count
        while (left > 0) {
            val n = file.read(buffer, 0, minOf(left, buffer.size.toLong()).toInt())
            if (n < 0) throw Problem("That RetroArch state is cut short.")
            out.write(buffer, 0, n)
            left -= n
        }
    }

    /** RetroArch's deflate-compressed file, unpacked into `to`. */
    private fun inflate(from: File, to: File) {
        RandomAccessFile(from, "r").use { file ->
            val header = ByteArray(RZIP_HEADER).also { file.readFully(it) }
            val chunk = le32(header, 8)
            val whole = le32(header, 12) or (le32(header, 16) shl 32)
            if (chunk == 0L || chunk > RZIP_MOST_CHUNK) throw Problem("That compressed file is damaged.")
            if (whole <= 0L || whole > MOST) throw Problem("That file is too large to be a save state.")
            val length = file.length()
            var at = RZIP_HEADER.toLong()
            var written = 0L
            val sizeBytes = ByteArray(4)
            val output = ByteArray(chunk.toInt())
            to.outputStream().use { out ->
                while (written < whole) {
                    if (at + 4 > length) throw Problem("That compressed file is cut short.")
                    file.seek(at)
                    file.readFully(sizeBytes)
                    val packed = le32(sizeBytes, 0)
                    if (packed == 0L || packed > chunk * 2 || at + 4 + packed > length) throw Problem("That compressed file is damaged.")
                    val input = ByteArray(packed.toInt()).also { file.readFully(it) }
                    val want = minOf(chunk, whole - written).toInt()
                    val got = inflateChunk(input, output, want)
                    out.write(output, 0, got)
                    written += got
                    at += 4 + packed
                }
            }
        }
    }

    /** One chunk: a zlib stream (raw deflate tried too, should a writer leave the header off). */
    private fun inflateChunk(input: ByteArray, output: ByteArray, want: Int): Int {
        for (raw in listOf(false, true)) {
            val inflater = Inflater(raw)
            try {
                inflater.setInput(input)
                var got = 0
                while (got < want && !inflater.finished()) {
                    val n = inflater.inflate(output, got, want - got)
                    if (n == 0 && (inflater.needsInput() || inflater.needsDictionary())) break
                    got += n
                }
                if (got == want) return got
            } catch (_: DataFormatException) {
            } finally {
                inflater.end()
            }
        }
        throw Problem("That compressed file is damaged.")
    }
}
