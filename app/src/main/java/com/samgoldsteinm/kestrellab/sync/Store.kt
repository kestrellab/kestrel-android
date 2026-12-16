package com.samgoldsteinm.kestrellab.sync

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.UUID

/**
 * Where a sync folder's files are kept: the folder this device serves over Wi-Fi, Google Drive, a folder the player chose, or
 * their PC. What is in the files, and how they are named, is the same everywhere (docs/sync-format.md of the Windows app);
 * only the way to them differs, as with the iPhone's SyncStorage. Every call blocks: the sync runs away from the main thread.
 */
interface Store {
    /** Every file's name in the folder, the pieces of big ones included. Nothing whose name or folder starts with a dot. */
    fun names(): Collection<String>
    /** A small file's text, or null when it isn't there. */
    fun text(name: String): String?
    fun open(name: String): InputStream
    /** Writes a small file, in place of one there already. */
    fun write(name: String, text: String)
    /**
     * One file, or one piece of a big one, from a copy on this device. Its name carries its hash, so it is never replaced.
     * `at` hears how far it has got, in bytes of this file; it may throw to stop the upload.
     */
    fun upload(name: String, file: File, at: (Long) -> Unit = {})
    /** Takes a file out, if it is there. */
    fun delete(name: String)
    /** The bytes there is room for, when that can be told. */
    fun room(): Long?
}

/** A folder on this device: the one served to the iPhone over Wi-Fi. */
class LocalStore(val root: File) : Store {
    init { root.mkdirs() }

    override fun names(): Collection<String> = root.walkTopDown().onEnter { it == root || !it.name.startsWith(".") }
        .filter { it.isFile && !it.name.startsWith(".") }.map { it.relativeTo(root).path }.toList()

    private fun file(name: String) = Layout.inside(root, name) ?: throw IOException("not a name in the folder")
    override fun text(name: String): String? = file(name).takeIf { it.isFile }?.readText()
    override fun open(name: String): InputStream = file(name).inputStream()

    override fun write(name: String, text: String) {
        val staged = File(root, ".upload-" + UUID.randomUUID())
        staged.writeText(text)
        val target = file(name).also { it.parentFile?.mkdirs() }
        if (!staged.renameTo(target)) { staged.delete(); throw IOException("can't write the list") }
    }

    override fun upload(name: String, file: File, at: (Long) -> Unit) {
        val target = file(name).also { it.parentFile?.mkdirs() }
        val staged = File(root, ".upload-" + UUID.randomUUID())
        try {
            file.inputStream().use { input -> staged.outputStream().use { input.copyCounting(it, at) } }
            if (!staged.renameTo(target)) throw IOException("can't write $name")
        } finally {
            staged.delete()
        }
    }

    override fun delete(name: String) { Layout.inside(root, name)?.delete() }
    override fun room(): Long = root.usableSpace
}

/** Copies a stream, telling `at` how many bytes have gone so far. */
internal fun InputStream.copyCounting(out: java.io.OutputStream, at: (Long) -> Unit): Long {
    val buffer = ByteArray(1 shl 18)
    var total = 0L
    while (true) {
        val read = read(buffer)
        if (read < 0) return total
        out.write(buffer, 0, read)
        total += read
        at(total)
    }
}

/** Reads at most `length` bytes of a stream, and counts what passed through. */
internal class Slice(private val input: InputStream, private var left: Long, private val seen: (ByteArray, Int, Int) -> Unit) : InputStream() {
    override fun read(): Int = ByteArray(1).let { if (read(it, 0, 1) < 0) -1 else it[0].toInt() and 255 }
    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (left <= 0) return -1
        val read = input.read(buffer, offset, minOf(length.toLong(), left).toInt())
        if (read > 0) {
            left -= read
            seen(buffer, offset, read)
        }
        return read
    }
}

/** Where the pieces already there are only read past. */
internal object Nowhere : java.io.OutputStream() {
    override fun write(b: Int) {}
    override fun write(b: ByteArray, off: Int, len: Int) {}
}

/** Room in a folder kept elsewhere, as the iPhone counts it (Texel/Sync/SyncEngine.swift, `fits`): a little is kept for saves and lists. */
object Room {
    const val KEEP = 200L shl 20
    /** The bytes a file still needs there: its pieces that aren't there yet. Those of an upload that was cut off are. */
    fun need(blob: Blob, there: (Int) -> Boolean): Long = (0 until blob.parts).filter { !there(it) }.sumOf { minOf(Blob.PART, blob.size - it * Blob.PART) }
    /** Null space: it can't be told, or has no limit. */
    fun fits(need: Long, space: Long?) = space == null || need <= maxOf(0L, space - KEEP)
    /** The iPhone's words, for games that waited. */
    fun tooFull(titles: List<String>, size: String): String {
        val names = titles.take(3).joinToString(", ") + if (titles.size > 3) " and ${titles.size - 3} more" else ""
        val count = if (titles.size == 1) "1 more game" else "${titles.size} more games"
        return "Your Google Drive is too full for $count ($size): $names. Their saves are synced. Free up space or add storage, then sync again."
    }
}

/** What the player sees while a big file goes. */
object Progress {
    fun words(what: String, done: String, size: String) = "Sending $what · $done of $size"
}
