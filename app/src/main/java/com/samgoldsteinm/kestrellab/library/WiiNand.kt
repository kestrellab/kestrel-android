package com.samgoldsteinm.kestrellab.library

import com.samgoldsteinm.kestrellab.KestrelApp
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * The player's own Wii system storage (NAND), imported as the iPhone does (WiiNAND): a BootMii backup (nand.bin with the
 * keys.bin from the same Wii) decrypted here, or a NAND folder already unpacked from their Wii. Nothing is downloaded: no
 * system software, no keys, no Nintendo servers.
 *
 * Every Wii game here has a NAND of its own (its Dolphin user folder). The import goes into the Mii Channel's (the
 * system's); each Wii game then gets the system's Miis, and the saves it doesn't have yet, when it starts ([seed]).
 */
object WiiNand {
    class Problem(message: String) : Exception(message)

    /** The Mii Channel as a game the library doesn't list: its NAND is the system's. */
    const val MII_ID = "wii-mii-channel"
    const val MII_TITLE = "0001000248414341"

    private val context get() = KestrelApp.context
    val root get() = File(context.filesDir, "Saves/$MII_ID/User/Wii")
    /** Kestrel Lab's copies of what an import replaced, one folder per import. */
    val backups get() = File(context.getExternalFilesDir(null) ?: context.filesDir, "Wii import backups")
    private val stamp get() = File(root, "kestrel-import.txt")

    fun miiChannelTmd(root: File = this.root) = File(root, "title/00010002/48414341/content/title.tmd")
    private fun miiChannelTicket(root: File = this.root) = File(root, "ticket/00010002/48414341.tik")
    const val MII_FILE = "shared2/menu/FaceLib/RFL_DB.dat"

    /** The Mii Channel with its ticket (the emulator refuses a title without one). Off the main thread. */
    fun miiChannelInstalled() = miiChannelTmd().isFile && miiChannelTicket().isFile

    /** The Mii Channel as a game to play: the emulator boots the installed title from its title.tmd (dolphin-0011). */
    fun miiChannel() = Game(MII_ID, "Mii Channel", GameSystem.Wii, android.net.Uri.fromFile(miiChannelTmd()).toString(), fileName = "title.tmd")

    /** Top-level NAND folders an import takes. Left out: tmp, import, wfs, boot2 and what Dolphin keeps beside them. */
    val importedFolders = setOf("title", "ticket", "shared1", "shared2", "sys", "meta")

    /** Dolphin's escaping of NAND file names for the host file system (Common::EscapeFileName). */
    fun escapedName(name: String): String {
        if (name.isNotEmpty() && name.all { it == '.' }) return name.replace(".", "__2e__")
        val doubled = name.replace("__", "__5f____5f__")
        val illegal = setOf(0x22, 0x2A, 0x2F, 0x3A, 0x3C, 0x3E, 0x3F, 0x5C, 0x7C, 0x7F)
        val bytes = java.io.ByteArrayOutputStream()
        for (byte in doubled.toByteArray(Charsets.UTF_8)) {
            val b = byte.toInt() and 255
            if (b <= 0x1F || b in illegal) bytes.write("__%02x__".format(b).toByteArray()) else bytes.write(b)
        }
        return bytes.toString("UTF-8")
    }

    /**
     * Gives a Wii game's own NAND the system's Miis (whenever they changed) and the system's saves it doesn't have yet
     * (once per import). Off the main thread, before the game starts.
     */
    fun seed(game: File) {
        val system = root
        if (!system.isDirectory) return
        val mark = File(game, "kestrel-seeded.txt")
        val seen = mark.takeIf { it.isFile }?.readLines().orEmpty()
        val miis = File(system, MII_FILE)
        val miiMark = if (miis.isFile) "miis ${miis.length()} ${miis.lastModified()}" else ""
        val importMark = stamp.takeIf { it.isFile }?.readText()?.trim()?.let { "import $it" } ?: ""
        if (seen.getOrNull(0) == miiMark && seen.getOrNull(1) == importMark) return
        runCatching {
            if (miiMark.isNotEmpty() && seen.getOrNull(0) != miiMark) miis.copyTo(File(game, MII_FILE), overwrite = true)
            if (importMark.isNotEmpty() && seen.getOrNull(1) != importMark) {
                File(system, "title").listFiles().orEmpty().filter { it.name.lowercase() in SAVE_TYPES }.forEach { type ->
                    type.listFiles().orEmpty().forEach { title ->
                        val data = File(title, "data")
                        val mine = File(game, "title/${type.name}/${title.name}/data")
                        if (data.isDirectory && mine.listFiles().isNullOrEmpty()) data.copyRecursively(mine, overwrite = false)
                    }
                }
            }
            game.mkdirs()
            mark.writeText("$miiMark\n$importMark\n")
        }
    }

    internal val SAVE_TYPES = setOf("00010000", "00010001", "00010004", "00010005")

    /** Finds the NAND inside a picked folder: the folder, or a Dolphin user folder's Wii or User/Wii. */
    fun nandRoot(folder: File): File = listOf(folder, File(folder, "Wii"), File(folder, "User/Wii")).firstOrNull { File(it, "title").isDirectory }
        ?: throw Problem("This folder isn't a Wii NAND. Choose the folder that holds title, shared2 and sys (in Dolphin, the Wii folder inside its user folder).")

    /** Where an import stages what it reads: a decrypted backup or a copied folder. */
    fun scratch() = File(context.getExternalFilesDir(null) ?: context.cacheDir, "Wii import").apply { deleteRecursively(); mkdirs() }

    fun markImported() {
        root.mkdirs()
        stamp.writeText(System.currentTimeMillis().toString())
    }
}

/**
 * Decrypts a BootMii NAND backup (nand.bin, with or without its ECC data) into a folder, as Dolphin's NANDImporter does:
 * the newest SFFS superblock gives the file table and cluster chains; each 16 KiB cluster is AES-128-CBC with the
 * console's NAND key (keys.bin offset 0x158, zero IV).
 */
object BootMiiNand {
    const val PLAIN_SIZE = 0x20000000L
    const val ECC_SIZE = 0x21000000L
    const val KEYS_SIZE = 0x400
    private const val PAGE = 0x800
    private const val PAGE_WITH_SPARE = 0x840
    private const val CLUSTER = 0x4000
    private const val CLUSTERS = 0x8000
    private const val SUPERBLOCK_START = 0x1FC00000L
    private const val SUPERBLOCK_SIZE = 0x40000
    private const val FAT = 0x0C
    private const val FST = 0x1000C
    private const val FST_ENTRIES = 0x17FF
    private const val NAND_KEY = 0x158

    fun isNandSize(size: Long) = size in setOf(PLAIN_SIZE, ECC_SIZE, PLAIN_SIZE + KEYS_SIZE, ECC_SIZE + KEYS_SIZE)

    /** Reads `count` bytes at `offset` of the backup file into `out` at `at`. */
    fun interface Source { fun read(offset: Long, out: ByteArray, at: Int, count: Int) }

    private class Entry(val name: String, val mode: Int, val sub: Int, val sib: Int, val size: Int)

    /**
     * Writes every file of the backup's NAND (only [WiiNand.importedFolders] at the top) into `destination`. `size`: the
     * nand.bin's length; `keys`: keys.bin, or null when it is appended to the nand.bin. Returns the number of files.
     */
    fun extract(size: Long, nand: Source, keys: ByteArray?, destination: File): Int {
        val ecc = when (size) {
            PLAIN_SIZE, PLAIN_SIZE + KEYS_SIZE -> false
            ECC_SIZE, ECC_SIZE + KEYS_SIZE -> true
            else -> throw WiiNand.Problem("This file isn't a BootMii nand.bin: its size doesn't match a Wii NAND backup.")
        }
        val keyFile = keys ?: if (size == PLAIN_SIZE + KEYS_SIZE || size == ECC_SIZE + KEYS_SIZE)
            ByteArray(KEYS_SIZE).also { nand.read(size - KEYS_SIZE, it, 0, KEYS_SIZE) }
        else throw WiiNand.Problem("This nand.bin has no keys inside it. Choose it together with the keys.bin BootMii saved from the same Wii.")
        if (keyFile.size != KEYS_SIZE) throw WiiNand.Problem("This keys.bin isn't a BootMii keys file (it should be 1 KB).")
        val key = SecretKeySpec(keyFile.copyOfRange(NAND_KEY, NAND_KEY + 16), "AES")

        fun read(offset: Long, out: ByteArray, count: Int) {
            if (!ecc) return nand.read(offset, out, 0, count)
            var done = 0
            while (done < count) {
                val position = offset + done
                val page = position / PAGE
                val within = (position % PAGE).toInt()
                val length = minOf(PAGE - within, count - done)
                nand.read(page * PAGE_WITH_SPARE + within, out, done, length)
                done += length
            }
        }

        var best: Pair<Long, Long>? = null
        val head = ByteArray(8)
        var at = SUPERBLOCK_START
        while (at < PLAIN_SIZE) {
            read(at, head, 8)
            if (head[0] == 'S'.code.toByte() && head[1] == 'F'.code.toByte() && head[2] == 'F'.code.toByte() && head[3] == 'S'.code.toByte()) {
                val version = (0 until 4).fold(0L) { v, i -> v shl 8 or (head[4 + i].toLong() and 255) }
                if (best == null || version > best.second) best = at to version
            }
            at += SUPERBLOCK_SIZE
        }
        val superblock = best ?: throw WiiNand.Problem("No Wii file system was found in this nand.bin. Make a new backup with BootMii and try again.")
        val block = ByteArray(SUPERBLOCK_SIZE).also { read(superblock.first, it, SUPERBLOCK_SIZE) }
        fun u16(i: Int) = ((block[i].toInt() and 255) shl 8) or (block[i + 1].toInt() and 255)
        fun u32(i: Int) = (u16(i) shl 16) or u16(i + 2)
        fun entry(index: Int): Entry {
            val e = FST + index * 0x20
            val end = (e until e + 12).firstOrNull { block[it] == 0.toByte() } ?: (e + 12)
            return Entry(String(block, e, end - e, Charsets.UTF_8), block[e + 12].toInt() and 255, u16(e + 14), u16(e + 16), u32(e + 18))
        }

        val cipher = Cipher.getInstance("AES/CBC/NoPadding")
        val iv = IvParameterSpec(ByteArray(16))
        val cluster = ByteArray(CLUSTER)
        var checkedKeys = false
        var written = 0

        fun writeFile(item: Entry, file: File) {
            val output = runCatching { file.outputStream() }.getOrNull()
                ?: throw WiiNand.Problem("Kestrel Lab couldn't write the unpacked files. Check that your device has free space.")
            output.use {
                var remaining = item.size
                var index = item.sub
                var steps = 0
                while (remaining > 0) {
                    if (index >= CLUSTERS || steps >= CLUSTERS) throw WiiNand.Problem("This nand.bin is damaged (a file runs past the end of the file system).")
                    read(index.toLong() * CLUSTER, cluster, CLUSTER)
                    cipher.init(Cipher.DECRYPT_MODE, key, iv)
                    val plain = cipher.doFinal(cluster)
                    // The keys belong to this Wii: every installed title's metadata starts with its signature type (RSA-2048).
                    if (!checkedKeys && item.name == "title.tmd") {
                        if (plain[0] != 0.toByte() || plain[1] != 1.toByte() || plain[2] != 0.toByte() || plain[3] != 1.toByte())
                            throw WiiNand.Problem("These keys don't belong to this nand.bin. Choose the keys.bin BootMii saved together with it, from the same Wii.")
                        checkedKeys = true
                    }
                    val length = minOf(remaining, CLUSTER)
                    it.write(plain, 0, length)
                    remaining -= length
                    index = u16(FAT + index * 2)
                    steps++
                }
            }
            written++
        }

        val rootEntry = entry(0)
        if (rootEntry.mode and 3 != 2) throw WiiNand.Problem("This nand.bin's file system is damaged.")
        val visited = hashSetOf(0)
        val pending = ArrayDeque(listOf(Triple(rootEntry.sub, destination, 1)))
        while (pending.isNotEmpty()) {
            val (first, folder, depth) = pending.removeLast()
            var index = first
            while (index != 0xFFFF) {
                if (index >= FST_ENTRIES || !visited.add(index)) throw WiiNand.Problem("This nand.bin's file system is damaged.")
                val item = entry(index)
                index = item.sib
                if (item.name.isEmpty() || (depth == 1 && item.name !in WiiNand.importedFolders)) continue
                val file = File(folder, WiiNand.escapedName(item.name))
                when (item.mode and 3) {
                    1 -> writeFile(item, file)
                    2 -> { file.mkdirs(); pending.add(Triple(item.sub, file, depth + 1)) }
                }
            }
        }
        if (!checkedKeys) throw WiiNand.Problem("This nand.bin holds no installed titles. Make a new backup with BootMii and try again.")
        return written
    }
}

/**
 * What an import would change: files Kestrel Lab doesn't have are added; anything it has that differs is a [Conflict]
 * the player decides about. Nothing is overwritten unless they say so, and Kestrel Lab's copy of anything replaced is
 * kept in [WiiNand.backups].
 */
class WiiImportPlan(val source: File, val newFiles: List<String>, val conflicts: List<Conflict>, val hasMiiChannel: Boolean) {
    enum class Kind { Save, Miis, System }

    class Conflict(val id: String, val kind: Kind, val title: String, val detail: String, val files: List<String>, var useBackup: Boolean)

    class Outcome(var added: Int = 0, var replaced: Int = 0, var kept: Int = 0, var failed: Int = 0)

    companion object {
        /** Every file below `folder`, relative to it. */
        private fun files(folder: File, top: Set<String>? = null): List<String> {
            val result = mutableListOf<String>()
            val pending = ArrayDeque(listOf(""))
            while (pending.isNotEmpty()) {
                val relative = pending.removeLast()
                val here = if (relative.isEmpty()) folder else File(folder, relative)
                for (child in here.listFiles().orEmpty()) {
                    if (relative.isEmpty() && top != null && child.name !in top) continue
                    val path = if (relative.isEmpty()) child.name else "$relative/${child.name}"
                    if (child.isDirectory) pending.add(path) else result.add(path)
                }
            }
            return result
        }

        private fun same(a: File, b: File) = a.length() == b.length() && a.readBytes().contentEquals(b.readBytes())

        /** The four-letter game code in a save's title ID (52535045 is RSPE), when it is one. */
        fun gameCode(hex: String): String? {
            val value = hex.takeIf { it.length == 8 }?.toLongOrNull(16) ?: return null
            val bytes = ByteArray(4) { (value shr (24 - 8 * it)).toByte() }
            if (!bytes.all { it in 0x30..0x39 || it in 0x41..0x5A }) return null
            return String(bytes, Charsets.US_ASCII)
        }

        /** Compares the source NAND with Kestrel Lab's. */
        fun make(source: File, destination: File = WiiNand.root): WiiImportPlan {
            val newFiles = mutableListOf<String>()
            val conflicts = mutableListOf<Conflict>()
            val systemFiles = mutableListOf<String>()
            val saves = sortedMapOf<String, MutableList<String>>()
            val others = mutableListOf<String>()
            for (file in files(source, WiiNand.importedFolders)) {
                val parts = file.split("/")
                if (parts.size >= 5 && parts[0] == "title" && parts[1].lowercase() in WiiNand.SAVE_TYPES && parts[3] == "data")
                    saves.getOrPut(parts.take(4).joinToString("/")) { mutableListOf() }.add(file)
                else others.add(file)
            }
            // A game's save is one unit: taken whole or left whole, never mixed.
            for ((folder, sourceFiles) in saves) {
                val existing = files(File(destination, folder))
                if (existing.isEmpty()) { newFiles += sourceFiles; continue }
                val base = "$folder/"
                val theirs = sourceFiles.map { it.removePrefix(base) }.toSet()
                if (theirs == existing.toSet() && theirs.all { same(File(source, base + it), File(destination, base + it)) }) continue
                val id = folder.split("/")[2]
                val name = gameCode(id)?.let { "Save for $it" } ?: "Save for title $id"
                conflicts += Conflict(folder, Kind.Save, name, "Kestrel Lab already has a save for this game, and the backup's is different.", sourceFiles, false)
            }
            for (file in others.sorted()) {
                val target = File(destination, file)
                if (!target.exists()) { newFiles += file; continue }
                // The emulator's record of which title owns which user ID: its saves' permissions depend on it. Kestrel Lab's stays.
                if (file == "sys/uid.sys") continue
                if (same(File(source, file), target)) continue
                if (file == WiiNand.MII_FILE) conflicts += Conflict(file, Kind.Miis, "Mii characters",
                    "Your Miis in Kestrel Lab differ from the backup's. Taking the backup's replaces Kestrel Lab's Mii file.", listOf(file), false)
                else systemFiles += file
            }
            if (systemFiles.isNotEmpty()) conflicts += Conflict("system", Kind.System, "Console system files (${systemFiles.size})",
                "Settings, installed channels and system data that differ from Kestrel Lab's copies. Taking the backup's keeps the imported channels working.",
                systemFiles, true)
            return WiiImportPlan(source, newFiles, conflicts, WiiNand.miiChannelTmd(source).isFile)
        }
    }

    /** Adds the new files and the conflicts the player chose to take. Kestrel Lab's copy of anything replaced moves aside first. */
    fun apply(destination: File = WiiNand.root, backups: File = WiiNand.backups): Outcome {
        val outcome = Outcome()
        val aside = File(backups, SimpleDateFormat("yyyy-MM-dd HHmmss", Locale.US).format(Date()))
        fun place(file: String): Boolean = runCatching {
            val from = File(source, file)
            val to = File(destination, file)
            to.parentFile?.mkdirs()
            to.delete()
            if (!from.renameTo(to)) from.copyTo(to, overwrite = true)
        }.isSuccess
        fun setAside(relative: String): Boolean {
            val from = File(destination, relative)
            if (!from.exists()) return true
            val to = File(aside, relative)
            to.parentFile?.mkdirs()
            to.deleteRecursively()
            return from.renameTo(to) || runCatching { from.copyRecursively(to, overwrite = true); from.deleteRecursively() }.getOrDefault(false)
        }
        destination.mkdirs()
        for (file in newFiles) if (place(file)) outcome.added++ else outcome.failed++
        for (conflict in conflicts) {
            if (!conflict.useBackup) { outcome.kept++; continue }
            val ok = if (conflict.kind == Kind.Save) setAside(conflict.id) else conflict.files.all(::setAside)
            if (!ok) { outcome.failed += conflict.files.size; continue }
            for (file in conflict.files) if (place(file)) outcome.replaced++ else outcome.failed++
        }
        return outcome
    }
}
