package com.samgoldsteinm.kestrellab.emulation

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.system.Os
import android.util.Log
import com.samgoldsteinm.kestrellab.KestrelApp
import com.samgoldsteinm.kestrellab.library.Discs
import com.samgoldsteinm.kestrellab.library.Game
import com.samgoldsteinm.kestrellab.library.GameSystem
import java.io.File
import java.io.IOException
import java.util.zip.ZipInputStream

/**
 * HD texture packs: one folder for each console, laid out as the iPhone's Texture Packs folder (and the catalog's
 * `extras.textures`), so a pack synced from another device lands where it is used, and a pack here is listed under the
 * same path there:
 *
 * | Folder           | Inside              | The emulator reads it at                         |
 * |------------------|---------------------|--------------------------------------------------|
 * | GameCube and Wii | `<disc ID>/…`       | Dolphin: `<saves>/User/Load/Textures`            |
 * | PSP              | `<game ID>/…`       | PPSSPP: `<saves>/PSP/TEXTURES`                   |
 * | 3DS              | `<title ID>/…`      | Azahar: `<saves>/Azahar/load/textures`           |
 * | Nintendo 64      | `<header name>/…`   | GLideN64: `<system>/Mupen64plus/hires_texture`   |
 * | PlayStation 2    | `<serial>/replacements/…` | ARMSX2: `<system>/pcsx2/textures`          |
 *
 * The emulator's place is a link to the console's folder, made before a game starts, so a pack is kept once.
 * Kestrel Lab comes with no packs.
 */
object TexturePacks {
    private const val TAG = "kestrel-textures"

    /** In Kestrel Lab's folder the player can see (Storage.folder): a pack copied there by hand is used. */
    val root: File get() = com.samgoldsteinm.kestrellab.library.Storage.folder(com.samgoldsteinm.kestrellab.library.Storage.Kind.TexturePacks)

    private val folders = linkedMapOf(
        "GameCube and Wii" to setOf(GameSystem.GameCube, GameSystem.Wii),
        "PSP" to setOf(GameSystem.Psp),
        "3DS" to setOf(GameSystem.N3ds),
        "Nintendo 64" to setOf(GameSystem.N64),
        "PlayStation 2" to setOf(GameSystem.Ps2),
    )

    fun supports(system: GameSystem) = folders.values.any { system in it }

    fun folder(system: GameSystem): File? = folders.entries.firstOrNull { system in it.value }?.let { File(root, it.key) }

    /** What the console's emulator is told, with packs on or off for this game. */
    fun options(system: GameSystem, on: Boolean): Map<String, String> {
        val value = if (on) "enabled" else "disabled"
        return when (system) {
            GameSystem.GameCube, GameSystem.Wii -> mapOf("dolphin_load_custom_textures" to value)
            GameSystem.Psp -> mapOf("ppsspp_texture_replacement" to value)
            GameSystem.N3ds -> mapOf("citra_custom_textures" to value)
            // Full alpha is what packs made for GLideN64 expect.
            GameSystem.N64 -> mapOf("mupen64plus-txHiresEnable" to if (on) "True" else "False", "mupen64plus-txHiresFullAlphaChannel" to if (on) "True" else "False")
            // cores/patches/armsx2-0005: PCSX2's LoadTextureReplacements.
            GameSystem.Ps2 -> mapOf("armsx2_texture_replacements" to value)
            else -> emptyMap()
        }
    }

    /** Before a game with packs on starts: its emulator's place for packs becomes a link to the console's folder. Off the main thread. */
    fun link(system: GameSystem, saves: File, systemFolder: File) {
        val shown = folder(system)?.apply { mkdirs() } ?: return
        val place = when (system) {
            GameSystem.GameCube, GameSystem.Wii -> File(saves, "User/Load/Textures")
            GameSystem.Psp -> File(saves, "PSP/TEXTURES")
            GameSystem.N3ds -> File(saves, "Azahar/load/textures")
            GameSystem.N64 -> File(systemFolder, "Mupen64plus/hires_texture")
            GameSystem.Ps2 -> File(systemFolder, "pcsx2/textures")
            else -> return
        }
        try {
            place.parentFile?.mkdirs()
            val there = runCatching { Os.readlink(place.path) }.getOrNull()
            if (there == shown.path) return
            if (there != null) place.delete()
            // A real folder the player or the emulator made is left alone: nothing in it is ever moved or removed. ARMSX2
            // makes its own with only a .nomedia in it, which keeps pictures out of the gallery.
            else if (place.exists()) { if (place.isDirectory && place.list().orEmpty().all { it == ".nomedia" }) place.deleteRecursively() else return }
            Os.symlink(shown.path, place.path)
        } catch (error: Exception) {
            Log.w(TAG, "no link for ${system.label}: ${error.javaClass.simpleName}")
        }
    }

    /** Every pack file here, by its path in the catalog ("GameCube and Wii/GALE01/…"). Off the main thread. */
    fun local(): Map<String, File> {
        val files = sortedMapOf<String, File>()
        for (name in folders.keys) {
            val console = File(root, name)
            for (pack in console.listFiles().orEmpty()) if (pack.isDirectory && !pack.name.startsWith(".")) walk(pack, "$name/${pack.name}", files, 0)
        }
        return files
    }

    private fun walk(directory: File, prefix: String, files: MutableMap<String, File>, depth: Int) {
        if (depth >= 8) return
        for (item in directory.listFiles().orEmpty()) {
            if (item.name.startsWith(".") || item.name.endsWith(".part")) continue
            val path = "$prefix/${item.name}"
            if (item.isDirectory) walk(item, path, files, depth + 1) else if (item.isFile && safe(path)) files[path] = item
        }
    }

    /** Where a pack file another device lists goes here: under a console folder and a pack folder, or null. */
    fun place(path: String): File? {
        if (!safe(path)) return null
        val parts = path.split('/')
        if (parts.size < 3 || parts[0] !in folders) return null
        return File(root, path)
    }

    // A game's own pack: what is there, adding one the player picked, and taking it away.

    /** The pack name each game's last added pack went under, for a game whose file doesn't say its ID. */
    private val names by lazy { KestrelApp.context.getSharedPreferences("texture-packs", Context.MODE_PRIVATE) }

    /** The game's ID as its console's packs name it, read from the game file, else the one its last pack went under. Off the main thread. */
    fun gameId(game: Game): String? = readId(game) ?: names.getString(game.id, null)

    /** The ID in the game file: a GameCube or Wii disc's, a 3DS card's title ID, the name in an N64 ROM, a PS2 disc's serial. Null when the file doesn't say. */
    fun readId(game: Game): String? = runCatching {
        val uri = Uri.parse(game.uri)
        fun head(count: Int): ByteArray? = if (game.entry != null) null else KestrelApp.context.contentResolver.openInputStream(uri)?.use { input ->
            val bytes = ByteArray(count)
            var got = 0
            while (got < count) { val n = input.read(bytes, got, count - got); if (n < 0) break; got += n }
            bytes.copyOf(got)
        }
        when (game.system) {
            GameSystem.GameCube, GameSystem.Wii -> if (game.entry == null) Discs.wiiCode(uri) else null
            GameSystem.N3ds -> head(0x200)?.let(PackPlan::n3dsTitle)
            GameSystem.N64 -> head(0x40)?.let(PackPlan::n64Name)
            // SLUS_209.46 in SYSTEM.CNF is SLUS-20946, as PCSX2 names a game's texture folder.
            GameSystem.Ps2 -> com.samgoldsteinm.kestrellab.library.Identify.discSerial(game)?.let(PackPlan::ps2Serial)
            else -> null
        }
    }.getOrNull()

    /** A game's pack: the folders it is in, how many files, how big. */
    class Installed(val folders: List<String>, val files: Int, val bytes: Long)

    /**
     * The game's pack, or null: the folder named with its ID, or Dolphin's three-character folder, or a folder Dolphin
     * matches by a gameids/<ID>.txt inside it. Off the main thread.
     */
    fun installed(game: Game, id: String?): Installed? {
        val console = folder(game.system) ?: return null
        val dolphin = game.system == GameSystem.GameCube || game.system == GameSystem.Wii
        val wanted = listOfNotNull(id, id?.take(3)?.takeIf { dolphin }, names.getString(game.id, null)).distinct()
        val folders = console.listFiles().orEmpty().filter { dir ->
            dir.isDirectory && !dir.name.startsWith(".") &&
                (dir.name in wanted || dolphin && id != null && listOf(id, id.take(3)).any { File(dir, "gameids/$it.txt").isFile })
        }
        var files = 0
        var bytes = 0L
        for (dir in folders) dir.walkTopDown().maxDepth(12).filter { it.isFile }.forEach { files++; bytes += it.length() }
        return if (files == 0) null else Installed(folders.map { it.name }.sorted(), files, bytes)
    }

    /** Where a pack comes from: a zip, a folder picked with Android's folder picker, or a folder an archive was unpacked into. */
    sealed interface Source
    class Zip(val uri: Uri) : Source
    class Tree(val uri: Uri) : Source
    class Folder(val dir: File) : Source
    /** A 7z, tar or other archive ([Archives]), unpacked beside the console's packs while it is copied. */
    class Archive(val uri: Uri, val name: String) : Source

    /** Unpacks an [Archive] into a hidden folder in the console's folder. Throws [PackPlan.Problem] with words for the player. */
    private fun unpackArchive(source: Archive, console: File): File {
        val resolver = KestrelApp.context.contentResolver
        val head = runCatching { resolver.openInputStream(source.uri)!!.use { it.readNBytes(512) } }.getOrDefault(ByteArray(0))
        val kind = com.samgoldsteinm.kestrellab.library.Archives.kind(source.name, head) ?: throw PackPlan.Problem("That isn't an archive Kestrel Lab can open.")
        val size = runCatching { resolver.openFileDescriptor(source.uri, "r")?.use { it.statSize } }.getOrNull() ?: 0L
        val dir = File(console, ".unpacking").apply { deleteRecursively(); mkdirs() }
        try {
            com.samgoldsteinm.kestrellab.library.Archives.unpack(com.samgoldsteinm.kestrellab.library.AddFiles.sourceOf(source.uri, size), kind, source.name, dir, null,
                com.samgoldsteinm.kestrellab.library.Archives.Watch(room = { console.usableSpace }, margin = 64L shl 20))
        } catch (e: com.samgoldsteinm.kestrellab.library.Archives.Locked) {
            dir.deleteRecursively(); throw PackPlan.Problem("It has a password. Add it in Settings, Add files, which asks for the password.")
        } catch (e: com.samgoldsteinm.kestrellab.library.Archives.Full) {
            dir.deleteRecursively(); throw PackPlan.Problem("There isn't enough space to unpack it.")
        } catch (e: com.samgoldsteinm.kestrellab.library.Archives.Problem) {
            dir.deleteRecursively(); throw PackPlan.Problem(e.message!!)
        } catch (e: IOException) {
            dir.deleteRecursively(); throw PackPlan.Problem("It couldn't be unpacked: it may be damaged or incomplete.")
        }
        return dir
    }

    /** Every file below an unpacked folder: its path in it, as a zip's would be, the file, and its size. */
    private fun files(dir: File): List<Triple<String, Uri, Long>> = dir.walkTopDown().maxDepth(16).filter { it.isFile }.take(500_000)
        .map { Triple(it.relativeTo(dir).invariantSeparatorsPath, Uri.fromFile(it), it.length()) }.toList()

    class Added(val id: String, val files: Int, val bytes: Long, val left: Int)

    /** Every file of a picked folder: its path (the folder's own name first), its document and its size. */
    private fun walk(tree: Uri): List<Triple<String, Uri, Long>> {
        val resolver = KestrelApp.context.contentResolver
        val columns = arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE, DocumentsContract.Document.COLUMN_SIZE)
        val top = DocumentsContract.getTreeDocumentId(tree)
        val topName = runCatching {
            resolver.query(DocumentsContract.buildDocumentUriUsingTree(tree, top), arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)
                ?.use { if (it.moveToFirst()) it.getString(0) else null }
        }.getOrNull() ?: top.substringAfterLast('/').substringAfterLast(':')
        val files = mutableListOf<Triple<String, Uri, Long>>()
        val waiting = ArrayDeque(listOf(top to topName))
        while (waiting.isNotEmpty() && files.size < 500_000) {
            val (folder, path) = waiting.removeFirst()
            resolver.query(DocumentsContract.buildChildDocumentsUriUsingTree(tree, folder), columns, null, null, null)?.use {
                while (it.moveToNext()) {
                    val name = it.getString(1) ?: continue
                    if (it.getString(2) == DocumentsContract.Document.MIME_TYPE_DIR) waiting.add(it.getString(0) to "$path/$name")
                    else files += Triple("$path/$name", DocumentsContract.buildDocumentUriUsingTree(tree, it.getString(0)), if (it.isNull(3)) 0L else it.getLong(3))
                }
            }
        }
        return files
    }

    /** The paths in a pick, without copying anything. Throws [PackPlan.Problem] for a zip that can't be read. */
    fun paths(source: Source): List<String> = when (source) {
        is Tree -> walk(source.uri).map { it.first }
        is Folder -> files(source.dir).map { it.first }
        is Archive -> throw PackPlan.Problem("That archive has to be unpacked first.")
        is Zip -> try {
            KestrelApp.context.contentResolver.openInputStream(source.uri)!!.use { input ->
                ZipInputStream(input.buffered()).use { zip -> generateSequence { zip.nextEntry }.filter { !it.isDirectory }.map { it.name }.take(500_000).toList() }
            }
        } catch (e: IOException) { throw PackPlan.Problem("That zip can't be opened.") } catch (e: IllegalArgumentException) { throw PackPlan.Problem("That zip can't be opened.") }
    }

    /**
     * Copies a pack into this console's folder under the game's ID, replacing the pack that was there. `id`: the game's,
     * when known (see [gameId]). `counted` hears how many files are in so far. Off the main thread. Throws
     * [PackPlan.Problem] with words for the player, or IOException (no space, a file that can't be read).
     */
    fun install(game: Game, source: Source, id: String?, counted: (Int) -> Unit = {}): Added {
        val console = folder(game.system)?.apply { mkdirs() } ?: throw PackPlan.Problem("${game.system.label} games can't use texture packs.")
        val unpacked = if (source is Archive) unpackArchive(source, console) else null
        val listed = when (source) { is Tree -> walk(source.uri); is Folder -> files(source.dir); is Archive -> files(unpacked!!); is Zip -> null }
        val plan = PackPlan.plan(listed?.map { it.first } ?: paths(source), game.system, id)
        if (!safe(plan.id) || '/' in plan.id) throw PackPlan.Problem("That pack's name can't be used as a folder name.")
        val wanted = plan.files.toMap()
        listed?.let { all -> all.filter { PackPlan.clean(it.first) in wanted }.sumOf { it.third } }?.let { need ->
            if (need > console.usableSpace - (64L shl 20)) throw PackPlan.Problem("There isn't enough space: the pack needs ${need shr 20} MB.")
        }
        val staging = File(console, ".adding-${plan.id}").apply { deleteRecursively(); mkdirs() }
        var count = 0
        var bytes = 0L
        fun put(path: String, input: java.io.InputStream) {
            val target = File(staging, wanted[path] ?: return)
            target.parentFile!!.mkdirs()
            target.outputStream().use { bytes += input.copyTo(it) }
            if (++count % 50 == 0) counted(count)
        }
        try {
            if (listed != null) {
                val resolver = KestrelApp.context.contentResolver
                for ((path, uri, _) in listed) PackPlan.clean(path)?.takeIf { it in wanted }?.let { clean -> resolver.openInputStream(uri)!!.use { put(clean, it) } }
            } else {
                KestrelApp.context.contentResolver.openInputStream((source as Zip).uri)!!.use { input ->
                    ZipInputStream(input.buffered()).use { zip ->
                        generateSequence { zip.nextEntry }.forEach { entry -> PackPlan.clean(entry.name)?.let { if (!entry.isDirectory) put(it, zip) } }
                    }
                }
            }
            if (count == 0) throw PackPlan.Problem("There are no textures in it.")
            val target = File(console, plan.id)
            val old = File(console, ".old-${plan.id}")
            old.deleteRecursively()
            if (target.exists() && !target.renameTo(old)) throw IOException("can't move the old pack")
            if (!staging.renameTo(target)) { old.renameTo(target); throw IOException("can't put the pack in place") }
            old.deleteRecursively()
        } catch (e: IllegalArgumentException) {
            throw PackPlan.Problem("That zip can't be opened.")
        } finally {
            staging.deleteRecursively()
            unpacked?.deleteRecursively()
        }
        if (readId(game) != plan.id) names.edit().putString(game.id, plan.id).apply()
        counted(count)
        return Added(plan.id, count, bytes, plan.files.size.let { plan.left + it - count })
    }

    /** Takes the game's pack away: the folders [installed] lists. Off the main thread. */
    fun remove(game: Game, id: String?) {
        val console = folder(game.system) ?: return
        installed(game, id)?.folders?.forEach { File(console, it).deleteRecursively() }
        names.edit().remove(game.id).apply()
    }

    private fun safe(path: String) = path.isNotEmpty() && !path.startsWith("/") && '\\' !in path && path.length < 1024 &&
        path.split('/').none { it.isEmpty() || it == "." || it == ".." }
}
