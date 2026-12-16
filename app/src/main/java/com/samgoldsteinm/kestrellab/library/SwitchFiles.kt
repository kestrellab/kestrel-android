package com.samgoldsteinm.kestrellab.library

import android.net.Uri
import android.provider.DocumentsContract
import android.system.Os
import android.system.OsConstants
import com.samgoldsteinm.kestrellab.KestrelApp
import java.io.File

/**
 * The Switch's and Switch 2's files from the player's own console, kept in System files as their emulators read them
 * (Eden's and Eglantine's libretro cores, cores/patches/eden-0001 and eglantine-0001 in the extra cores): `<folder>/keys`
 * with prod.keys and title.keys, and `<folder>/firmware` with the console's system update as .nca files, where `<folder>`
 * is Eden or Eglantine. Only what the player adds: nothing is looked for elsewhere or fetched.
 *
 * The emulators keep their NAND, shader cache and log in a private folder (EngineFiles), where a link can be made; before
 * a game, its keys and firmware folders there are links to these ([prepare]).
 */
object SwitchFiles {
    val systems = setOf(GameSystem.Switch, GameSystem.Switch2)

    /** The emulator's own folder name, under System files and under its private folder. */
    fun folder(system: GameSystem) = if (system == GameSystem.Switch2) "Eglantine" else "Eden"
    fun keys(system: GameSystem) = "${folder(system)}/keys/prod.keys"
    fun titleKeys(system: GameSystem) = "${folder(system)}/keys/title.keys"
    fun firmware(system: GameSystem) = "${folder(system)}/firmware"

    /** The iPhone's place for the Switch's firmware, which syncing brings (sync/Consoles.FIRMWARE): Eden's when it has none. */
    private const val IPHONE_FIRMWARE = "Switch/bis/system/Contents/registered"

    /** The rows of Settings › System files, and the Adding games guide's. */
    fun files(): List<SystemFile> = systems.sortedBy { it.ordinal }.flatMap { system ->
        val own = if (system == GameSystem.Switch2) "Switch 2" else "Switch"
        listOf(
            SystemFile(keys(system), system, true, "Your console's keys, from your own $own. Add it with this row's Add, so it is kept for this console", "prod.keys"),
            SystemFile(titleKeys(system), system, false, "The keys of games bought as downloads, from your own $own", "title.keys"),
            SystemFile(firmware(system), system, true, "Your console's firmware: every .nca file of the system update on your own $own. Add the folder they are in"),
        )
    }

    /** A row of these, which has an Add of its own: the two consoles' files have the same names. */
    fun ours(file: SystemFile) = file.system in systems
    fun isFirmware(file: SystemFile) = ours(file) && file.name.endsWith("/firmware")

    /** Whether one of these is there: a firmware folder with something in it. Null for any other file. */
    fun has(name: String): Boolean? {
        val system = systems.firstOrNull { name == keys(it) || name == titleKeys(it) || name == firmware(it) } ?: return null
        if (name != firmware(system)) return File(SystemFiles.folder, name).isFile
        return firmwareFolder(system) != null
    }

    private fun filled(dir: File) = dir.isDirectory && dir.list().orEmpty().isNotEmpty()

    /** The folder with this console's firmware, or null when there is none. */
    private fun firmwareFolder(system: GameSystem): File? {
        val own = File(SystemFiles.folder, firmware(system))
        if (filled(own)) return own
        return File(SystemFiles.folder, IPHONE_FIRMWARE).takeIf { system == GameSystem.Switch && filled(it) }
    }

    /** What a game of this console waits for, in words for the player, or null when its keys and firmware are there. */
    fun missing(system: GameSystem): String? {
        val keys = has(keys(system)) == true
        val firmware = has(firmware(system)) == true
        if (keys && firmware) return null
        return missingSentence(system.label, keys, firmware)
    }

    /** Kept apart from the files, so the tests can read it. */
    fun missingSentence(console: String, keys: Boolean, firmware: Boolean): String {
        val what = when {
            !keys && !firmware -> "your own console's keys (prod.keys) and its firmware"
            !keys -> "your own console's keys (prod.keys)"
            else -> "your own console's firmware"
        }
        return "$console games need $what. If you have them, add them in Settings, under System files, in the $console section."
    }

    /**
     * Before a game: the emulator's keys and firmware folders in its private folder (`engine`) become links to the player's
     * in System files. Off the main thread.
     */
    fun prepare(system: GameSystem, engine: File) {
        val base = File(engine, folder(system)).apply { mkdirs() }
        link(File(base, "keys"), File(SystemFiles.folder, "${folder(system)}/keys").apply { mkdirs() })
        link(File(base, "firmware"), firmwareFolder(system) ?: File(SystemFiles.folder, firmware(system)).apply { mkdirs() })
    }

    private fun link(at: File, to: File) {
        val stat = runCatching { Os.lstat(at.path) }.getOrNull()
        if (stat != null && OsConstants.S_ISLNK(stat.st_mode)) {
            if (runCatching { Os.readlink(at.path) }.getOrNull() == to.path) return
            Os.remove(at.path)
        } else if (stat != null) {
            // An empty folder the emulator made before there was a link: it is in the app's private folder, never the player's.
            at.deleteRecursively()
        }
        Os.symlink(to.path, at.path)
    }

    /** Keeps the player's keys file for this row's console. Off the main thread. What happened, in words. */
    fun addKeys(file: SystemFile, uri: Uri): String {
        val resolver = KestrelApp.context.contentResolver
        val data = resolver.openInputStream(uri)?.use { input ->
            val out = java.io.ByteArrayOutputStream()
            val block = ByteArray(16384)
            while (out.size() <= 1 shl 20) { val count = input.read(block); if (count < 0) break; out.write(block, 0, count) }
            out.toByteArray()
        } ?: return "That file can't be opened."
        if (data.size > 1 shl 20) return "That isn't a keys file: it is far too big."
        val text = String(data, Charsets.UTF_8)
        if (!looksLikeKeys(text)) return "That isn't a keys file: it should be a short text file of lines such as header_key = 0123…"
        val there = File(SystemFiles.folder, file.name).apply { parentFile?.mkdirs() }
        val part = File(there.path + ".part")
        part.writeBytes(data)
        if (!part.renameTo(there)) return "That file couldn't be kept. Check the free space."
        SystemFiles.arrived()
        return "Added ${there.name} for the ${file.system.label}."
    }

    /** A keys file: text, of name = hexadecimal lines. */
    fun looksLikeKeys(text: String): Boolean {
        val lines = text.lineSequence().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith(";") && !it.startsWith("#") }.toList()
        return lines.isNotEmpty() && lines.all { line ->
            val parts = line.split('=')
            parts.size == 2 && parts[0].trim().isNotEmpty() && parts[1].trim().let { value -> value.isNotEmpty() && value.all { it.isLetterOrDigit() } }
        }
    }

    /**
     * Copies every .nca in a folder the player picked (and in the folders inside it) into this console's firmware folder,
     * one by one, without holding any in memory. Off the main thread. What happened, in words.
     */
    fun addFirmware(file: SystemFile, tree: Uri): String {
        val resolver = KestrelApp.context.contentResolver
        val target = File(SystemFiles.folder, file.name).apply { mkdirs() }
        var copied = 0
        fun walk(document: String, depth: Int) {
            if (depth > 6) return
            val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, document)
            val found = mutableListOf<Triple<String, String, String>>()
            resolver.query(children, arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE), null, null, null)?.use { rows ->
                while (rows.moveToNext()) found += Triple(rows.getString(0), rows.getString(1).orEmpty(), rows.getString(2).orEmpty())
            }
            for ((id, name, type) in found) {
                if (type == DocumentsContract.Document.MIME_TYPE_DIR) { walk(id, depth + 1); continue }
                if (!name.endsWith(".nca", ignoreCase = true)) continue
                val there = File(target, name)
                val part = File(target, "$name.part")
                val ok = runCatching {
                    resolver.openInputStream(DocumentsContract.buildDocumentUriUsingTree(tree, id))?.use { input -> part.outputStream().use { input.copyTo(it, 1 shl 20) } } != null
                }.getOrDefault(false)
                if (ok && part.renameTo(there)) copied++ else part.delete()
            }
        }
        runCatching { walk(DocumentsContract.getTreeDocumentId(tree), 0) }
        SystemFiles.arrived()
        return if (copied == 0) "No .nca files are in that folder. Pick the folder with your console's firmware files in it."
            else "Added $copied firmware files for the ${file.system.label}."
    }
}
