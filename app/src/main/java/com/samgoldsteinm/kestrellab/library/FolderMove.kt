package com.samgoldsteinm.kestrellab.library

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes

/**
 * Bringing one of the app's folders to a new place without losing a file, decided without Android so it can be tested
 * (FolderMoveTest). Storage uses it to move System, Texture Packs, Manuals and Save Backups from the app's private
 * folder into the folder the player can see.
 *
 * It goes in two halves. [copyAll] copies every file beside where it goes, checks it, and puts it in place, while the app
 * goes on using the old folder: stopped at any moment, the old folder is whole and still the one in use, and copying again
 * carries on. Only once every file is there does the app switch to the new folder (Storage keeps that choice), and then
 * [finish] deletes each old file that has an identical copy there. Nothing is ever deleted that has no copy.
 */
object FolderMove {
    /** Lists, in the new folder, the files this copied there, so a stopped copy knows its own from the player's. */
    const val JOURNAL = ".kestrel-moving"

    /** Every regular file under a folder, with its path below it; not links, and not files still being written (.part). */
    fun files(dir: File): List<Pair<File, String>> {
        if (!dir.isDirectory) return emptyList()
        val found = mutableListOf<Pair<File, String>>()
        Files.walkFileTree(dir.toPath(), object : SimpleFileVisitor<Path>() {
            override fun preVisitDirectory(folder: Path, attributes: BasicFileAttributes): FileVisitResult =
                if (attributes.isSymbolicLink) FileVisitResult.SKIP_SUBTREE else FileVisitResult.CONTINUE
            override fun visitFile(file: Path, attributes: BasicFileAttributes): FileVisitResult {
                val name = file.fileName.toString()
                if (attributes.isRegularFile && !name.endsWith(".part") && name != JOURNAL)
                    found += file.toFile() to dir.toPath().relativize(file).joinToString("/")
                return FileVisitResult.CONTINUE
            }
            override fun visitFileFailed(file: Path, error: IOException) = FileVisitResult.CONTINUE
        })
        return found.sortedBy { it.second }
    }

    /** Whether two files hold the same: the same length, and the same date (a copy this made keeps it) or else the same bytes. */
    fun same(one: File, other: File): Boolean {
        if (!one.isFile || !other.isFile || one.length() != other.length()) return false
        // Two seconds: a FAT card keeps dates to the even second.
        if (Math.abs(one.lastModified() - other.lastModified()) < 2000 && one.lastModified() > 0) return true
        return sameBytes(one, other)
    }

    fun sameBytes(one: File, other: File): Boolean {
        if (one.length() != other.length()) return false
        fun fill(input: InputStream, buffer: ByteArray): Int {
            var count = 0
            while (count < buffer.size) {
                val read = input.read(buffer, count, buffer.size - count)
                if (read < 0) break
                count += read
            }
            return count
        }
        one.inputStream().buffered(1 shl 18).use { a ->
            other.inputStream().buffered(1 shl 18).use { b ->
                val x = ByteArray(1 shl 16)
                val y = ByteArray(1 shl 16)
                while (true) {
                    val read = fill(a, x)
                    if (read != fill(b, y)) return false
                    if (read == 0) return true
                    if (!x.contentEquals(y)) return false
                }
            }
        }
    }

    /**
     * Copies one file: beside its place as "<name>.part", written out to the disk, checked for its length, and only then
     * renamed into place (replacing what is there) with the original's date. `check` is called between blocks and may throw
     * to stop; the .part is removed then.
     */
    fun copy(from: File, to: File, progress: (Long) -> Unit = {}, check: () -> Unit = {}) {
        to.parentFile?.mkdirs()
        val part = File(to.path + ".part")
        try {
            from.inputStream().use { input ->
                part.outputStream().use { output ->
                    val buffer = ByteArray(1 shl 18)
                    while (true) {
                        check()
                        val read = input.read(buffer)
                        if (read < 0) break
                        output.write(buffer, 0, read)
                        progress(read.toLong())
                    }
                    output.fd.sync()
                }
            }
            if (part.length() != from.length()) throw IOException("${from.name} didn't copy whole")
            if (to.exists() && !to.delete()) throw IOException("${to.name} couldn't be replaced")
            if (!part.renameTo(to)) throw IOException("${to.name} couldn't be put in its place")
        } finally {
            part.delete()
        }
        to.setLastModified(from.lastModified())
    }

    /** Moves one file: renamed when the two places are on the same disk, else copied and the original deleted. */
    fun moveFile(from: File, to: File, progress: (Long) -> Unit = {}, check: () -> Unit = {}) {
        to.parentFile?.mkdirs()
        if (!to.exists() && from.renameTo(to)) { progress(from.length()); return }
        copy(from, to, progress, check)
        if (!from.delete()) throw IOException("${from.name} couldn't be deleted from where it was")
    }

    sealed interface Copied {
        /** Every file is in the new folder: the app can switch to it. */
        data object Done : Copied
        /** The new folder's disk hasn't room for what is left: nothing more was copied. */
        data class NoRoom(val needed: Long, val free: Long) : Copied
        /** Files kept changing while they were copied: try again later. */
        data object Busy : Copied
    }

    /** What still has to be copied: each file, and the path it goes to below the new folder. */
    fun pending(from: File, to: File): List<Triple<File, String, String>> {
        val ours = journal(to)
        return files(from).mapNotNull { (file, relative) ->
            val there = File(to, relative)
            when {
                !there.exists() -> Triple(file, relative, relative)
                same(file, there) -> null
                // A copy this made earlier, and the original has changed since: copied again over it.
                relative in ours -> Triple(file, relative, relative)
                // Something else of that name: the player's own, never replaced. This goes beside it.
                else -> {
                    val (name, step) = Places.place(relative, { File(to, it).exists() }, { same(file, File(to, it)) })
                    if (step == Places.Step.Copy) Triple(file, relative, name) else null
                }
            }
        }
    }

    /**
     * The first half: copies what isn't in the new folder yet, until a look finds nothing left (files written meanwhile are
     * copied on the next look). `free` is the new place's free space; `progress` is given the bytes copied so far and the
     * total.
     */
    fun copyAll(from: File, to: File, free: () -> Long, progress: (Long, Long) -> Unit = { _, _ -> }, check: () -> Unit = {}): Copied {
        repeat(5) {
            val todo = pending(from, to)
            if (todo.isEmpty()) return Copied.Done
            val needed = todo.sumOf { it.first.length() }
            val room = free()
            if (!Places.enoughRoom(needed, room)) return Copied.NoRoom(needed, room)
            to.mkdirs()
            var done = 0L
            progress(0, needed)
            for ((file, _, name) in todo) {
                check()
                if (!file.isFile) continue
                copy(file, File(to, name), { done += it; progress(done, needed) }, check)
                File(to, JOURNAL).appendText(name + "\n")
            }
        }
        return if (pending(from, to).isEmpty()) Copied.Done else Copied.Busy
    }

    /**
     * The second half, once the app uses the new folder: each old file with an identical copy there (byte for byte: this
     * is where files are deleted) is deleted. One that
     * has none (written to the old folder after the switch) is moved in, beside anything of that name. `moved` is told of
     * each, before the old one goes, so records that name it can follow. Links and empty folders go; the files left in
     * the old folder are counted.
     */
    fun finish(from: File, to: File, moved: (File, File) -> Unit = { _, _ -> }, check: () -> Unit = {}): Int {
        var left = 0
        for ((file, relative) in files(from)) {
            check()
            val there = File(to, relative)
            try {
                val target = if (there.exists() && sameBytes(file, there)) there else {
                    val (name, step) = Places.place(relative, { File(to, it).exists() }, { sameBytes(file, File(to, it)) })
                    File(to, name).also { if (step == Places.Step.Copy) copy(file, it, check = check) }
                }
                moved(file, target)
                if (!file.delete()) left++
            } catch (error: IOException) {
                left++
            }
        }
        File(to, JOURNAL).delete()
        removeEmpty(from)
        return left
    }

    /** Deletes links and empty folders under a folder, and the folder itself when nothing is left in it. */
    fun removeEmpty(dir: File) {
        if (Files.isSymbolicLink(dir.toPath())) { dir.delete(); return }
        if (!dir.isDirectory) return
        dir.listFiles()?.forEach { if (Files.isSymbolicLink(it.toPath())) it.delete() else if (it.isDirectory) removeEmpty(it) }
        if (dir.list().isNullOrEmpty()) dir.delete()
    }

    /** Deletes a folder and what is in it, without following links: a link is deleted, never what it points to. */
    fun deleteTree(dir: File) {
        val path = dir.toPath()
        if (Files.isSymbolicLink(path) || dir.isFile) { dir.delete(); return }
        if (!dir.isDirectory) return
        Files.walkFileTree(path, object : SimpleFileVisitor<Path>() {
            override fun visitFile(file: Path, attributes: BasicFileAttributes): FileVisitResult { Files.deleteIfExists(file); return FileVisitResult.CONTINUE }
            override fun visitFileFailed(file: Path, error: IOException) = FileVisitResult.CONTINUE
            override fun postVisitDirectory(folder: Path, error: IOException?): FileVisitResult { runCatching { Files.deleteIfExists(folder) }; return FileVisitResult.CONTINUE }
        })
    }

    private fun journal(to: File): Set<String> = runCatching { File(to, JOURNAL).readLines().filter { it.isNotEmpty() }.toSet() }.getOrDefault(emptySet())
}
