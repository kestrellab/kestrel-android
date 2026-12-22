package com.samgoldsteinm.kestrellab.library

import android.net.Uri
import android.os.StatFs
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import com.samgoldsteinm.kestrellab.KestrelApp
import com.samgoldsteinm.kestrellab.emulation.Native
import java.io.File
import java.io.FileInputStream
import java.util.Locale

/**
 * A game's update and DLC, as the iPhone's game page has them (GameAddOnsView): 3DS games' installed with the 3DS
 * emulator's own installer into the game's own SD card, Wii U games' kept where the Wii U emulator adds them to the
 * game (cores/patches/cemu-0002). Only files the player already has are read; nothing is ever downloaded.
 */
enum class AddOnSlot { Update, Dlc }

/** Why an update or DLC can't be added, in words for the player. */
class AddOnProblem(message: String) : Exception(message) {
    companion object {
        val unreadable get() = AddOnProblem("Kestrel Lab couldn’t read which game this file belongs to.")
        fun isGame(slot: AddOnSlot) = AddOnProblem(if (slot == AddOnSlot.Update) "This is a game, not an update. Add it with Add games." else "This is a game, not DLC. Add it with Add games.")
        fun otherGame(slot: AddOnSlot) = AddOnProblem(if (slot == AddOnSlot.Update) "This update is for a different game." else "This DLC is for a different game.")
        fun wrongKind(slot: AddOnSlot) = AddOnProblem(if (slot == AddOnSlot.Update) "This is DLC, not an update. Use Add DLC instead." else "This is an update, not DLC. Use Add update instead.")
        fun damaged(name: String) = AddOnProblem("$name is incomplete or damaged: it's shorter than its own header says. Copy it again.")
    }
}

/** What is installed for a game. `base`: its title ID, null when it can't be read (then nothing can be added). */
data class AddOns(val base: Long? = null, val update: Item? = null, val dlc: List<Item> = emptyList()) {
    data class Item(val name: String, val detail: String? = null)

    /** The line under the game page's Updates and DLC tile. */
    val summary: String get() = listOfNotNull(if (update != null) "Update" else null, if (dlc.isNotEmpty()) "${dlc.size} DLC" else null)
        .joinToString(" · ").ifEmpty { "None" }

    companion object {
        fun supports(system: GameSystem) = system == GameSystem.N3ds || system == GameSystem.WiiU

        private fun version(number: Int) = "Version v$number"

        /** Reads the game's file and the install folders. Off the main thread. */
        fun read(game: Game): AddOns = when (game.system) {
            GameSystem.N3ds -> {
                val base = N3dsAddOns.titleId(game)
                if (base == null) AddOns() else AddOns(base,
                    N3dsAddOns.installed("0004000e", game, base)?.let { Item("Update installed") },
                    listOfNotNull(N3dsAddOns.installed("0004008c", game, base)?.let { Item("DLC") }))
            }
            GameSystem.WiiU -> {
                val base = WiiUContent.gameTitleId(game)
                if (base == null) AddOns() else {
                    val items = WiiUContent.installed(base)
                    AddOns(base, items.firstOrNull { it.slot == AddOnSlot.Update }?.let { Item("Update installed", it.version?.let(::version)) },
                        items.filter { it.slot == AddOnSlot.Dlc }.map { Item("DLC", it.version?.let(::version)) })
                }
            }
            else -> AddOns()
        }

        // MARK: Shared plumbing

        private val resolver get() = KestrelApp.context.contentResolver

        /** A picked document's name. */
        fun name(uri: Uri): String = runCatching {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
        }.getOrNull() ?: uri.lastPathSegment?.substringAfterLast('/')?.substringAfterLast(':') ?: "file"

        /** Room for `size` bytes and a margin where `folder` is, or a message saying how much is needed. */
        fun checkSpace(size: Long, folder: File) {
            folder.mkdirs()
            val free = runCatching { StatFs(folder.path).availableBytes }.getOrNull() ?: return
            val needed = size + (64L shl 20)
            if (free < needed) throw AddOnProblem("Not enough free space to install this. It needs about ${megabytes(needed)} free.")
        }

        fun megabytes(bytes: Long): String = if (bytes >= 1L shl 30) String.format(Locale.US, "%.1f GB", bytes / 1073741824.0) else "${(bytes + (1 shl 20) - 1) shr 20} MB"

        /** Copies a picked file to `target`, reporting bytes copied. */
        fun copy(uri: Uri, target: File, size: Long, progress: (Float) -> Unit) {
            target.parentFile?.mkdirs()
            (resolver.openInputStream(uri) ?: throw AddOnProblem("The file couldn’t be read.")).use { input ->
                target.outputStream().use { output ->
                    val buffer = ByteArray(1 shl 20)
                    var done = 0L
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        output.write(buffer, 0, read)
                        done += read
                        if (size > 0) progress(minOf(1f, done.toFloat() / size))
                    }
                }
            }
        }

        /** The files of a picked folder (a document tree): path inside it, address, size. */
        fun walk(tree: Uri): List<Triple<String, Uri, Long>> {
            val columns = arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE, DocumentsContract.Document.COLUMN_SIZE)
            val files = mutableListOf<Triple<String, Uri, Long>>()
            val waiting = ArrayDeque(listOf(DocumentsContract.getTreeDocumentId(tree) to ""))
            while (waiting.isNotEmpty() && files.size < 200_000) {
                val (folder, path) = waiting.removeFirst()
                resolver.query(DocumentsContract.buildChildDocumentsUriUsingTree(tree, folder), columns, null, null, null)?.use {
                    while (it.moveToNext()) {
                        val name = it.getString(1) ?: continue
                        val inside = if (path.isEmpty()) name else "$path/$name"
                        if (it.getString(2) == DocumentsContract.Document.MIME_TYPE_DIR) waiting.add(it.getString(0) to inside)
                        else files += Triple(inside, DocumentsContract.buildDocumentUriUsingTree(tree, it.getString(0)), if (it.isNull(3)) 0L else it.getLong(3))
                    }
                }
            }
            return files
        }
    }
}

/**
 * A 3DS game's update and DLC: .cia packages, checked against the game's title ID, decrypted first with the player's
 * own keys when they need it, then installed by the 3DS emulator's own installer (cores/patches/azahar-0007) into the
 * game's own Azahar folder, where it finds them when it starts the game, as a real 3DS does. The iPhone's N3DSPackage.
 */
object N3dsAddOns {
    private val context get() = KestrelApp.context

    /** The game's own Azahar folder (each 3DS game has its own: CoreChoice.ownFolder). */
    fun userDir(game: Game) = File(context.filesDir, "Saves/${game.id}/Azahar")

    /** The game's title ID, read from its file (or its decrypted copy). Off the main thread. */
    fun titleId(game: Game): Long? {
        val descriptor = runCatching { context.contentResolver.openFileDescriptor(Uri.parse(game.uri), "r") }.getOrNull() ?: return null
        return descriptor.use { N3dsCrypto.info("/proc/self/fd/${it.fd}")?.titleId }?.takeIf { it != 0L }
    }

    /** The extra data the game uses (N3ds.extdataId), from its decrypted copy when it has one. Null when that can't be told. Off the main thread. */
    fun extdataId(game: Game): Long? = runCatching {
        val copy = com.samgoldsteinm.kestrellab.emulation.N3dsDecryption.ready(game)
        val descriptor = if (copy != null) android.os.ParcelFileDescriptor.open(copy, android.os.ParcelFileDescriptor.MODE_READ_ONLY)
            else context.contentResolver.openFileDescriptor(Uri.parse(game.uri), "r")
        descriptor?.use { open -> FileInputStream(open.fileDescriptor).let { stream -> N3ds.extdataId { at, count -> readAt(stream, at, count) } } }
    }.getOrNull()

    /** `sdmc/Nintendo 3DS/<id0>/<id1>/title` for each pair there is (Azahar uses zeros). */
    private fun titleRoots(user: File): List<File> {
        val base = File(user, "sdmc/Nintendo 3DS")
        val roots = base.listFiles { f -> f.name.length == 32 }.orEmpty().flatMap { id0 -> id0.listFiles { f -> f.name.length == 32 }.orEmpty().map { File(it, "title") } }
        return roots.ifEmpty { listOf(File(base, "0".repeat(32) + "/" + "0".repeat(32) + "/title")) }
    }

    /** The installed title folder `<category>/<low half of the game's ID>`, when it has content. */
    fun installed(category: String, game: Game, base: Long): File? =
        titleRoots(userDir(game)).map { File(it, "$category/${N3ds.hex8(base)}") }.firstOrNull { File(it, "content").isDirectory }

    /** Takes the game's update, or its DLC, away. Its save stays. */
    fun remove(slot: AddOnSlot, game: Game, base: Long) {
        installed(if (slot == AddOnSlot.Update) "0004000e" else "0004008c", game, base)?.deleteRecursively()
    }

    /** Checks that a .cia is `slot` content for the game `base` (the low halves of the IDs match, as a 3DS matches them). */
    fun check(name: String, titleId: Long?, slot: AddOnSlot, base: Long) {
        if (!name.lowercase().endsWith(".cia")) throw AddOnProblem("Pick a .cia file: 3DS updates and DLC come as .cia packages.")
        when (val kind = titleId?.let { N3ds.kind(true, it) } ?: throw AddOnProblem.unreadable) {
            N3ds.Kind.Game -> throw AddOnProblem.isGame(slot)
            is N3ds.Kind.Unusable -> throw AddOnProblem("This file isn't a 3DS update or DLC Kestrel Lab can install.")
            is N3ds.Kind.Update -> if (slot != AddOnSlot.Update) throw AddOnProblem.wrongKind(slot)
                else if (kind.base and 0xFFFFFFFFL != base and 0xFFFFFFFFL) throw AddOnProblem.otherGame(slot)
            is N3ds.Kind.AddOn -> if (slot != AddOnSlot.Dlc) throw AddOnProblem.wrongKind(slot)
                else if (kind.base and 0xFFFFFFFFL != base and 0xFFFFFFFFL) throw AddOnProblem.otherGame(slot)
        }
    }

    /** Adds a picked .cia as the game's update or DLC. Blocks; off the main thread. The picked file stays where it was. */
    fun add(uri: Uri, slot: AddOnSlot, game: Game, base: Long, progress: (Float) -> Unit) {
        val name = AddOns.name(uri)
        val descriptor = runCatching { context.contentResolver.openFileDescriptor(uri, "r") }.getOrNull() ?: throw AddOnProblem("The file couldn’t be read.")
        descriptor.use {
            val path = "/proc/self/fd/${it.fd}"
            val size = it.statSize
            val info = N3dsCrypto.info(path)
            check(name, info?.takeIf { i -> i.cia }?.titleId, slot, base)
            val stream = FileInputStream(it.fileDescriptor)
            if (N3ds.isComplete(size) { at, count -> readAt(stream, at, count) } == false) throw AddOnProblem.damaged(name)
            val user = userDir(game)
            val encrypted = info!!.encrypted || info.partly
            AddOns.checkSpace(if (encrypted) 2 * size else size, user)
            val work = File(context.getExternalFilesDir(null) ?: context.cacheDir, "3DS/install").apply { deleteRecursively(); mkdirs() }
            try {
                val source = File(work, "package.cia")
                if (encrypted) {
                    if (!N3ds.keysFile.isFile) throw AddOnProblem("This 3DS update or DLC is encrypted. Add your aes_keys.txt in Settings › System files › Nintendo 3DS, then add it again.")
                    try {
                        N3dsCrypto.run(path, source.path, false, N3ds.keysFile.path, N3ds.seedsFile.takeIf { f -> f.isFile }?.path) { done, total ->
                            progress(if (total > 0) 0.5f * done / total else 0f); false
                        }
                    } catch (failure: N3dsCrypto.Failure) { throw AddOnProblem(N3ds.explain(failure)) }
                } else {
                    AddOns.copy(uri, source, size) { f -> progress(0.5f * f) }
                }
                user.mkdirs()
                val status = Native.installAzaharCia(user.path, source.path) { done, total -> progress(0.5f + if (total > 0) 0.5f * done / total else 0f); false }
                when (status) {
                    0 -> progress(1f)
                    5 -> throw AddOnProblem("This 3DS update or DLC is still encrypted. Check that your aes_keys.txt is complete.")
                    4 -> throw AddOnProblem("This file isn't a 3DS update or DLC Kestrel Lab can install.")
                    -1 -> throw AddOnProblem("The 3DS emulator couldn’t be loaded.")
                    else -> throw AddOnProblem("The 3DS update couldn’t be installed (error $status).")
                }
            } finally {
                work.deleteRecursively()
            }
        }
    }

    private fun readAt(stream: FileInputStream, at: Long, count: Int): ByteArray? {
        val channel = stream.channel
        val buffer = java.nio.ByteBuffer.allocate(count)
        var position = at
        while (buffer.hasRemaining()) { val read = channel.read(buffer, position); if (read <= 0) break; position += read }
        return if (buffer.hasRemaining()) null else buffer.array()
    }
}

/**
 * What a Wii U file or folder holds, from its own metadata: a game, or a game's update or DLC (the iPhone's WiiUContent).
 * Updates and DLC are kept in `<Cemu's mlc01>/kestrel-addons/<base title ID>/`, one entry each as it was added (a .wua or
 * a title folder), where the Wii U emulator adds them to the game (cores/patches/cemu-0002).
 */
object WiiUContent {
    sealed interface Kind {
        data object Game : Kind
        data class Update(val base: Long) : Kind
        data class Dlc(val base: Long) : Kind
    }

    val root get() = File(KestrelApp.context.filesDir, "Engines/Cemu/mlc01/kestrel-addons")

    fun hex(id: Long) = "%016x".format(id)

    /** The game a title belongs to: an update (0005000E) or DLC (0005000C) title ID with its type cleared. */
    fun baseTitleId(id: Long): Long {
        val high = id ushr 32
        return if (high == 0x0005000EL || high == 0x0005000CL) 0x0005000000000000L or (id and 0xFFFFFFFFL) else id
    }

    fun kind(id: Long): Kind = when (id ushr 32) {
        0x0005000EL -> Kind.Update(baseTitleId(id))
        0x0005000CL -> Kind.Dlc(baseTitleId(id))
        else -> Kind.Game
    }

    fun xmlTitleId(xml: String): Long? = Regex("<title_id[^>]*>\\s*([0-9A-Fa-f]{16})\\s*</title_id>").find(xml)?.groupValues?.get(1)?.toULong(16)?.toLong()

    fun xmlVersion(xml: String): Int? = Regex("<title_version[^>]*>\\s*([0-9A-Fa-f]{1,4})\\s*</title_version>").find(xml)?.groupValues?.get(1)?.toInt(16)

    /** A TMD's title ID: big-endian at 0x18C, after the RSA-2048 signature. Null unless it's a Wii U title. */
    fun tmdTitleId(head: ByteArray): Long? {
        if (head.size < 0x194) return null
        val id = (0 until 8).fold(0L) { value, i -> value shl 8 or (head[0x18C + i].toLong() and 255) }
        return id.takeIf { it ushr 48 == 0x0005L }
    }

    /** ZArchive's footer: six (offset, size) sections, a 32-byte hash, the total size, the version and the magic, big-endian. */
    private const val FOOTER = 16 * 6 + 32 + 8 + 4 + 4
    private const val MAGIC = 0x169F52D6

    /**
     * The titles in a .wua, its root folders named "<title ID>_v<version>", read with `read(offset, count)`. Null when
     * it isn't a complete archive (cut short by an interrupted copy).
     */
    fun wuaTitles(size: Long, read: (Long, Int) -> ByteArray?): List<Pair<Long, Int>>? {
        if (size < FOOTER) return null
        val footer = read(size - FOOTER, FOOTER) ?: return null
        fun u64(b: ByteArray, at: Int) = (0 until 8).fold(0L) { v, i -> v shl 8 or (b[at + i].toLong() and 255) }
        fun u32(b: ByteArray, at: Int) = (0 until 4).fold(0L) { v, i -> v shl 8 or (b[at + i].toLong() and 255) }
        if (u32(footer, FOOTER - 4) != MAGIC.toLong() || u64(footer, 16 * 6 + 32) != size) return null
        val namesAt = u64(footer, 32); val namesSize = u64(footer, 40)
        val treeAt = u64(footer, 48); val treeSize = u64(footer, 56)
        if (namesAt < 0 || treeAt < 0 || namesAt + namesSize > size || treeAt + treeSize > size || treeSize < 16 ||
            namesSize >= 64L shl 20 || treeSize >= 256L shl 20) return null
        val names = read(namesAt, namesSize.toInt()) ?: return null
        val tree = read(treeAt, treeSize.toInt()) ?: return null
        fun name(offset: Int): String? {
            if (offset !in names.indices) return null
            var length = names[offset].toInt() and 0x7F
            var start = offset + 1
            if (names[offset].toInt() and 0x80 != 0) {
                if (start >= names.size) return null
                length = length or ((names[offset].toInt() and 255) shl 7)
                start++
            }
            if (start + length > names.size) return null
            return String(names, start, length, Charsets.UTF_8)
        }
        if (u32(tree, 0) and 0x80000000L != 0L) return null
        val first = u32(tree, 4); val count = u32(tree, 8)
        if ((first + count) * 16 > tree.size) return null
        val titles = mutableListOf<Pair<Long, Int>>()
        for (index in first.toInt() until (first + count).toInt()) {
            val flags = u32(tree, index * 16)
            if (flags and 0x80000000L != 0L) continue
            val parts = (name((flags and 0x7FFFFFFFL).toInt()) ?: continue).lowercase().split("_")
            if (parts.size != 2 || parts[0].length != 16 || !parts[1].startsWith("v")) continue
            val id = parts[0].toULongOrNull(16)?.toLong() ?: continue
            val version = parts[1].drop(1).toIntOrNull()?.takeIf { it in 0..0xFFFF } ?: continue
            titles += id to version
        }
        return titles
    }

    private fun wuaTitles(file: File) = java.io.RandomAccessFile(file, "r").use { f ->
        wuaTitles(f.length()) { at, count -> ByteArray(count).takeIf { runCatching { f.seek(at); f.readFully(it) }.isSuccess } }
    }

    private fun wuaTitles(uri: Uri): List<Pair<Long, Int>>? = runCatching {
        KestrelApp.context.contentResolver.openFileDescriptor(uri, "r")?.use { d ->
            FileInputStream(d.fileDescriptor).channel.use { channel ->
                wuaTitles(d.statSize) { at, count ->
                    val buffer = java.nio.ByteBuffer.allocate(count)
                    var position = at
                    while (buffer.hasRemaining()) { val n = channel.read(buffer, position); if (n <= 0) break; position += n }
                    if (buffer.hasRemaining()) null else buffer.array()
                }
            }
        }
    }.getOrNull()

    /** The game a library file is: the game title ID in its .wua, or in the code/app.xml beside its .rpx. Off the main thread. */
    fun gameTitleId(game: Game): Long? {
        val uri = Uri.parse(game.uri)
        val ids = when (game.extension) {
            "wua" -> wuaTitles(uri)?.map { it.first }.orEmpty()
            "rpx" -> listOfNotNull(appXmlBeside(uri)?.let(::xmlTitleId))
            else -> emptyList()
        }
        return ids.firstOrNull { kind(it) == Kind.Game && it != 0L }
    }

    /** code/app.xml beside a game's .rpx, when the game's folder is one the player picked (a document tree). */
    private fun appXmlBeside(rpx: Uri): String? = runCatching {
        if (rpx.scheme == "file") return@runCatching File(File(rpx.path!!).parentFile, "app.xml").takeIf { it.isFile }?.readText()
        val tree = DocumentsContract.buildTreeDocumentUri(rpx.authority, DocumentsContract.getTreeDocumentId(rpx))
        val id = DocumentsContract.getDocumentId(rpx)
        val xml = DocumentsContract.buildDocumentUriUsingTree(tree, id.substringBeforeLast('/') + "/app.xml")
        KestrelApp.context.contentResolver.openInputStream(xml)?.use { it.readBytes().toString(Charsets.UTF_8) }
    }.getOrNull()

    /** An update or DLC installed for a game. */
    data class Installed(val file: File, val titleId: Long, val version: Int?) {
        val slot get() = if (titleId ushr 32 == 0x0005000EL) AddOnSlot.Update else AddOnSlot.Dlc
    }

    /** What is installed for the game `base`, updates first. */
    fun installed(base: Long, root: File = this.root): List<Installed> =
        File(root, hex(base)).listFiles().orEmpty().filter { !it.name.startsWith(".") }.mapNotNull { item ->
            val name = item.name.lowercase()
            val archive = name.endsWith(".wua")
            val stem = if (archive) name.dropLast(4) else name
            val id = stem.takeIf { it.length == 16 }?.toULongOrNull(16)?.toLong() ?: return@mapNotNull null
            if (kind(id) == Kind.Game || baseTitleId(id) != base) return@mapNotNull null
            val version = if (archive) runCatching { wuaTitles(item) }.getOrNull()?.firstOrNull { it.first == id }?.second
                else File(item, "code/app.xml").takeIf { it.isFile }?.readText()?.let(::xmlVersion)
            Installed(item, id, version)
        }.sortedWith(compareBy({ if (it.slot == AddOnSlot.Update) 0 else 1 }, { it.titleId }))

    /** Deletes the game's update, or its DLC, in every form it was added in. */
    fun remove(slot: AddOnSlot, base: Long, root: File = this.root) {
        installed(base, root).filter { it.slot == slot }.forEach { it.file.deleteRecursively() }
    }

    /** Checks the title IDs a picked item holds are `slot` content for the game `base`; returns its title ID. */
    fun check(ids: List<Long>, slot: AddOnSlot, base: Long): Long {
        if (ids.isEmpty()) throw AddOnProblem.unreadable
        if (ids.any { kind(it) == Kind.Game }) throw AddOnProblem.isGame(slot)
        val wanted = if (slot == AddOnSlot.Update) 0x0005000EL else 0x0005000CL
        val id = ids.firstOrNull { it ushr 32 == wanted } ?: throw AddOnProblem.wrongKind(slot)
        if (baseTitleId(id) != base) throw AddOnProblem.otherGame(slot)
        return id
    }

    private const val PICK = "Pick a .wua file or a Wii U title folder (with code, content and meta, or title.tmd)."

    /** Adds a picked .wua as the game's update or DLC: checked, copied in with progress. Off the main thread. */
    fun addFile(uri: Uri, slot: AddOnSlot, base: Long, progress: (Float) -> Unit) {
        val name = AddOns.name(uri)
        if (!name.lowercase().endsWith(".wua")) throw AddOnProblem(PICK)
        val size = runCatching { KestrelApp.context.contentResolver.openFileDescriptor(uri, "r")?.use { it.statSize } }.getOrNull() ?: 0L
        val titles = wuaTitles(uri) ?: throw AddOnProblem.damaged(name)
        val id = check(titles.map { it.first }, slot, base)
        place(id, base, size, ".wua") { staged -> AddOns.copy(uri, staged, size, progress) }
    }

    /** Adds a picked title folder (code, content and meta; or title.tmd with its contents). Off the main thread. */
    fun addFolder(tree: Uri, slot: AddOnSlot, base: Long, progress: (Float) -> Unit) {
        val files = AddOns.walk(tree)
        val resolver = KestrelApp.context.contentResolver
        fun text(path: String) = files.firstOrNull { it.first.equals(path, true) }?.let { resolver.openInputStream(it.second)?.use { s -> s.readBytes() } }
        val ids = listOfNotNull(text("title.tmd")?.let(::tmdTitleId) ?: text("code/app.xml")?.toString(Charsets.UTF_8)?.let(::xmlTitleId))
        if (files.isEmpty()) throw AddOnProblem(PICK)
        val id = check(ids, slot, base)
        val total = files.sumOf { it.third }
        place(id, base, total, "") { staged ->
            var done = 0L
            for ((path, uri, size) in files) {
                AddOns.copy(uri, File(staged, path), size) { f -> progress(if (total > 0) (done + f * size) / total else 1f) }
                done += size
            }
        }
    }

    /** Copies into a hidden folder first, then swaps it in for what the same title held, so a stopped copy leaves nothing. */
    private fun place(id: Long, base: Long, size: Long, suffix: String, copy: (File) -> Unit) {
        val folder = File(root, hex(base))
        AddOns.checkSpace(size, folder)
        val staging = File(folder, ".adding").apply { deleteRecursively(); mkdirs() }
        try {
            val staged = File(staging, hex(id) + suffix)
            copy(staged)
            installed(base).filter { it.titleId == id }.forEach { it.file.deleteRecursively() }
            if (!staged.renameTo(File(folder, staged.name))) throw AddOnProblem("The files couldn’t be saved.")
        } finally {
            staging.deleteRecursively()
        }
    }
}
