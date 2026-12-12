package com.samgoldsteinm.kestrellab.library

import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.samgoldsteinm.kestrellab.App
import com.samgoldsteinm.kestrellab.KestrelApp
import com.samgoldsteinm.kestrellab.sync.Share
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import java.security.MessageDigest
import java.util.zip.ZipInputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.Json

object SystemById : KSerializer<GameSystem> {
    override val descriptor = PrimitiveSerialDescriptor("GameSystem", PrimitiveKind.STRING)
    override fun serialize(encoder: Encoder, value: GameSystem) = encoder.encodeString(value.id)
    override fun deserialize(decoder: Decoder) = decoder.decodeString().let { GameSystem.of(it) ?: GameSystem.Nes }
}

/** One game. The file stays where the player keeps it: `uri` is the permission they gave us to read it. */
@Serializable
data class Game(
    /** Made from where the file is, so taking a game out and adding it again finds its saves. */
    val id: String,
    val title: String,
    @Serializable(with = SystemById::class) val system: GameSystem,
    val uri: String,
    /** The game's name inside its zip, when it is in one. */
    val entry: String? = null,
    val fileName: String,
    val size: Long = 0,
    val addedAt: Long = 0,
    val lastPlayedAt: Long? = null,
    /** Counted on this device. */
    val playSeconds: Long = 0,
    /** Counted on the player's other devices, as they last said. */
    val otherSeconds: Long = 0,
    val favorite: Boolean = false,
) {
    /** The name the collections know it by: the file's, without its ending. */
    val originalName: String get() = fileName.substringBeforeLast('.')
    val totalSeconds: Long get() = playSeconds + otherSeconds
    /** Received from another device: the app's own copy, not the player's file. */
    val isCopy: Boolean get() = uri.startsWith("file:")
    /** A disc kept as several files, of which this one only lists the others: it can't be sent as one. */
    val inParts: Boolean get() = system in Discs.systems && fileName.substringAfterLast('.').lowercase() in setOf("cue", "gdi")
    val extension: String get() = fileName.substringAfterLast('.', "").lowercase()
}

@Serializable
data class LibraryData(
    val games: List<Game> = emptyList(),
    val folders: List<String> = emptyList(),
    /** Games the player took out, so a later look through the folder doesn't bring them back. */
    val removed: Set<String> = emptySet(),
)

enum class LibrarySort(val label: String) {
    Title("Title"), Recent("Recently played"), Added("Recently added"), Played("Most played"), Console("Console")
}

object Library {
    private val json = Json { ignoreUnknownKeys = true }
    private val file get() = File(KestrelApp.context.filesDir, "library.json")
    private val writing = Mutex()
    private val scanning = Mutex()

    var data by mutableStateOf(LibraryData())
        private set
    var loaded by mutableStateOf(false)
        private set
    /** What a scan is doing, for the player: null when none is running. */
    var progress by mutableStateOf<String?>(null)
        private set

    val games: List<Game> get() = data.games
    fun game(id: String) = data.games.firstOrNull { it.id == id }
    val systems: List<GameSystem> get() = data.games.mapTo(mutableSetOf()) { it.system }.sortedBy { it.ordinal }

    suspend fun load() {
        if (loaded) return
        val read = withContext(Dispatchers.IO) {
            runCatching { json.decodeFromString<LibraryData>(file.readText()) }.getOrElse {
                // Never write over a list that couldn't be read: keep it beside the new one.
                if (file.exists()) file.copyTo(File(file.path + ".unreadable"), overwrite = true)
                LibraryData()
            }
        }
        data = read
        Manuals.load()
        loaded = true
        // New games in the folders turn up by themselves.
        if (read.folders.isNotEmpty()) rescan(quiet = true)
    }

    private fun change(next: LibraryData) {
        data = next
        KestrelApp.scope.launch {
            writing.withLock {
                val latest = data
                withContext(Dispatchers.IO) {
                    val part = File(file.path + ".part")
                    part.writeText(json.encodeToString(LibraryData.serializer(), latest))
                    if (!part.renameTo(file)) part.copyTo(file, overwrite = true)
                }
            }
        }
    }

    fun update(id: String, edit: (Game) -> Game) = change(data.copy(games = data.games.map { if (it.id == id) edit(it) else it }))
    fun toggleFavorite(id: String) = update(id) { it.copy(favorite = !it.favorite) }
    fun rename(id: String, title: String) = update(id) { it.copy(title = title.trim().ifEmpty { it.title }) }
    fun markPlayed(id: String) = update(id) { it.copy(lastPlayedAt = System.currentTimeMillis()) }
    fun addPlayTime(id: String, seconds: Long) = update(id) { it.copy(playSeconds = it.playSeconds + seconds) }

    /** What every device's play time comes to, by game. A device's own count never goes down. */
    fun played(all: Map<String, Triple<Long, Long, Long?>>) {
        val next = data.games.map { game ->
            val (own, others, last) = all[game.id] ?: return@map game
            game.copy(playSeconds = maxOf(game.playSeconds, own), otherSeconds = others, lastPlayedAt = listOfNotNull(game.lastPlayedAt, last).maxOrNull())
        }
        if (next != data.games) change(data.copy(games = next))
    }

    /** Takes a game off the list. Its file, its saves and its save states are left alone. */
    fun remove(id: String) {
        // A game received from another device is the app's own copy, which nothing else would ever use or delete.
        val game = game(id)
        change(data.copy(games = data.games.filter { it.id != id }, removed = data.removed + id))
        game?.let(Share::removed)
    }

    /** A game another device sent, kept in the app's own folder. */
    fun addReceived(file: File, name: String, title: String, system: GameSystem) {
        val uri = Uri.fromFile(file)
        val game = make(Found(uri, name, file.length()), null, name, system, file.length()).copy(title = title)
        if (game(game.id) == null) change(data.copy(games = data.games + game, removed = data.removed - game.id))
    }

    fun removeFolder(folder: String) {
        Manuals.found(listOf(folder), emptyList())
        val inside = data.games.filter { it.uri.startsWith(folder) }.map { it.id }.toSet()
        change(data.copy(folders = data.folders - folder, games = data.games.filter { it.id !in inside }))
        runCatching {
            KestrelApp.context.contentResolver.releasePersistableUriPermission(Uri.parse(folder), Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    fun folderName(folder: String): String = runCatching {
        DocumentsContract.getTreeDocumentId(Uri.parse(folder)).substringAfter(':').ifEmpty { "Internal storage" }
    }.getOrDefault(folder)

    /** Where a game came from, in the player's words. */
    fun origin(game: Game): String = if (game.isCopy) "From another device"
        else data.folders.firstOrNull { game.uri.startsWith(it) }?.let { "From the folder " + folderName(it) } ?: "A file you added"

    /** Jump back in: last played first, then favourites, then what was added last. */
    fun quickPlay(system: GameSystem?, limit: Int = 10): List<Game> = games
        .filter { system == null || it.system == system }
        .sortedWith(compareByDescending<Game> { it.lastPlayedAt ?: 0L }.thenByDescending { it.favorite }
            .thenByDescending { it.addedAt }.thenBy(String.CASE_INSENSITIVE_ORDER) { it.title })
        .take(limit)

    fun games(system: GameSystem?, query: String, sort: LibrarySort, favoritesOnly: Boolean): List<Game> {
        val words = query.trim().lowercase()
        val byTitle = compareBy(String.CASE_INSENSITIVE_ORDER) { game: Game -> game.title }
        return games.filter {
            (system == null || it.system == system) && (!favoritesOnly || it.favorite) &&
                (words.isEmpty() || it.title.lowercase().contains(words))
        }.sortedWith(when (sort) {
            LibrarySort.Title -> byTitle
            LibrarySort.Recent -> compareByDescending<Game> { it.lastPlayedAt ?: 0L }.then(byTitle)
            LibrarySort.Added -> compareByDescending<Game> { it.addedAt }.then(byTitle)
            LibrarySort.Played -> compareByDescending<Game> { it.totalSeconds }.then(byTitle)
            LibrarySort.Console -> compareBy<Game> { it.system.ordinal }.then(byTitle)
        })
    }

    // ---- Adding games ---------------------------------------------------------------------------------------------

    private class Found(val uri: Uri, val name: String, val size: Long)
    private class Tally { var later = 0; var unreadable = 0; var unclear = 0; var zipped = 0 }

    fun addFolder(tree: Uri) {
        KestrelApp.scope.launch {
            runCatching {
                KestrelApp.context.contentResolver.takePersistableUriPermission(tree, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            val folder = tree.toString()
            change(data.copy(folders = (data.folders + folder).distinct()))
            // Adding a folder again is how a player brings back games they took out.
            scan(listOf(tree), quiet = false, restoring = true)
        }
    }

    fun addFiles(uris: List<Uri>) {
        KestrelApp.scope.launch {
            val picked = withContext(Dispatchers.IO) {
                uris.map { uri ->
                    val resolver = KestrelApp.context.contentResolver
                    runCatching { resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
                    var name = uri.lastPathSegment?.substringAfterLast('/') ?: "game"
                    var size = 0L
                    runCatching {
                        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use {
                            if (it.moveToFirst()) {
                                name = it.getString(0) ?: name
                                size = if (it.isNull(1)) 0 else it.getLong(1)
                            }
                        }
                    }
                    Found(uri, name, size)
                }
            }
            val (manuals, found) = picked.partition { Manuals.isManual(it.name) }
            if (manuals.isNotEmpty()) Manuals.add(manuals.map { it.uri })
            if (found.isNotEmpty()) take(found, Tally(), quiet = false, restoring = true)
        }
    }

    /** Looks through every folder again. `quiet` says nothing unless there is something new. */
    fun rescan(quiet: Boolean = false) {
        KestrelApp.scope.launch { scan(data.folders.map(Uri::parse), quiet, restoring = false) }
    }

    private suspend fun scan(trees: List<Uri>, quiet: Boolean, restoring: Boolean) {
        val found = scanning.withLock {
            if (!quiet) progress = "Looking for games"
            withContext(Dispatchers.IO) { trees.flatMap { tree -> runCatching { walk(tree) }.getOrDefault(emptyList()) } }
        }
        val (manuals, rest) = found.partition { Manuals.isManual(it.name) }
        Manuals.found(trees.map { it.toString() }, manuals.map { Manual(it.uri.toString(), it.name, it.size) })
        take(rest, Tally(), quiet, restoring)
    }

    /** Every file under a folder, with its name and size, without opening any. */
    private fun walk(tree: Uri): List<Found> {
        val resolver = KestrelApp.context.contentResolver
        val columns = arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE, DocumentsContract.Document.COLUMN_SIZE)
        val files = mutableListOf<Found>()
        val waiting = ArrayDeque(listOf(DocumentsContract.getTreeDocumentId(tree)))
        while (waiting.isNotEmpty()) {
            val folder = waiting.removeFirst()
            runCatching {
                resolver.query(DocumentsContract.buildChildDocumentsUriUsingTree(tree, folder), columns, null, null, null)?.use {
                    while (it.moveToNext()) {
                        val id = it.getString(0)
                        val name = it.getString(1) ?: continue
                        if (name.startsWith(".")) continue
                        if (it.getString(2) == DocumentsContract.Document.MIME_TYPE_DIR) waiting.add(id)
                        else files += Found(DocumentsContract.buildDocumentUriUsingTree(tree, id), name, if (it.isNull(3)) 0 else it.getLong(3))
                    }
                }
            }
        }
        return files
    }

    /** Adds the games among these files. One at a time is recognised, so a big folder shows how far it has got. */
    private suspend fun take(files: List<Found>, tally: Tally, quiet: Boolean, restoring: Boolean) {
        val known = data.games.mapTo(mutableSetOf()) { it.id }
        val skip = if (restoring) emptySet() else data.removed
        val added = withContext(Dispatchers.IO) {
            val fresh = mutableListOf<Game>()
            files.forEachIndexed { index, found ->
                if (!quiet && index % 25 == 0) {
                    val text = "Looking through ${files.size} files: ${fresh.size} new games"
                    withContext(Dispatchers.Main) { progress = text }
                }
                runCatching { recognise(found, tally) }.onFailure { tally.unreadable++ }.getOrDefault(emptyList())
                    .filterTo(fresh) { it.id !in known && it.id !in skip && known.add(it.id) }
            }
            fresh
        }
        if (added.isNotEmpty()) {
            val ids = added.mapTo(mutableSetOf()) { it.id }
            change(data.copy(games = data.games + added, removed = data.removed - ids))
            Manuals.gamesAdded(added)
        }
        progress = null
        if (quiet && added.isEmpty()) return
        val lines = mutableListOf(when (added.size) {
            0 -> "No new games found."
            1 -> "Added ${added[0].title}."
            else -> "Added ${added.size} games."
        })
        if (!quiet && tally.later > 0) lines += "${tally.later} ${if (tally.later == 1) "file is" else "files are"} for consoles this version doesn't play yet."
        if (!quiet && tally.unclear > 0) lines += "${tally.unclear} ${if (tally.unclear == 1) "disc doesn't" else "discs don't"} say which console " +
            "${if (tally.unclear == 1) "it is" else "they are"} for: keep them in a folder named for it, such as PlayStation or Saturn."
        if (!quiet && tally.zipped > 0) lines += "${tally.zipped} ${if (tally.zipped == 1) "disc is" else "discs are"} in a zip: take ${if (tally.zipped == 1) "it" else "them"} out to play."
        if (!quiet && tally.unreadable > 0) lines += "${tally.unreadable} couldn't be read."
        App.notice = lines.joinToString(" ")
    }

    private fun recognise(found: Found, tally: Tally): List<Game> {
        val extension = found.name.substringAfterLast('.', "").lowercase()
        // The player's own system files often sit beside the games: they are kept for the console, not listed as games.
        SystemFiles.named(found.name)?.let { file ->
            if (!SystemFiles.has(file.name)) SystemFiles.keep(found.uri, found.name)
            return emptyList()
        }
        // The folder it is in, from the path Android gives a document.
        val folder = found.uri.lastPathSegment.orEmpty().substringBeforeLast('/', "").substringAfterLast('/').substringAfterLast(':')
        if (extension == "zip") {
            val inside = zipEntries(found.uri)
            val games = inside.mapNotNull { (name, size) ->
                val short = name.substringAfterLast('/')
                val system = consoleOf(short, folder) { open(found.uri, name) } ?: return@mapNotNull null
                make(found, name, short, system, size)
            }
            if (games.isEmpty() && inside.any { it.first.substringAfterLast('.', "").lowercase() in Discs.extensions }) tally.zipped++
            else if (games.isEmpty() && inside.any { it.first.substringAfterLast('.', "").lowercase() in GameSystem.comingLater }) tally.later++
            return games
        }
        // A Dreamcast disc's tracks can be .iso files; the .gdi beside them is the game.
        if (extension == "iso" && Regex("""track\s*\d+\.iso""", RegexOption.IGNORE_CASE).matches(found.name)) return emptyList()
        if (extension in Discs.extensions) return when (val kind = Discs.identify(found.uri, found.name, folder)) {
            is Discs.Plays -> listOf(make(found, null, found.name, kind.system, found.size))
            Discs.Later -> { tally.later++; emptyList() }
            Discs.Unclear -> { tally.unclear++; emptyList() }
            Discs.NotAGame -> emptyList()
        }
        val system = consoleOf(found.name, folder) { open(found.uri, null) }
        if (system == null) {
            if (extension in GameSystem.comingLater) tally.later++
            return emptyList()
        }
        return listOf(make(found, null, found.name, system, found.size))
    }

    private fun make(found: Found, entry: String?, name: String, system: GameSystem, size: Long) = Game(
        id = idOf(found.uri.toString() + "|" + (entry ?: "")), title = titleOf(name), system = system, uri = found.uri.toString(),
        entry = entry, fileName = name, size = size, addedAt = System.currentTimeMillis())

    /**
     * .bin is also a disc track, and .md a text file: those are Genesis games only with Sega's name in the cartridge
     * header. Otherwise .bin and .rom belong to the console their folder is named for, if any.
     */
    private fun consoleOf(name: String, folder: String, open: () -> InputStream): GameSystem? {
        val extension = name.substringAfterLast('.', "").lowercase()
        if (extension == "md" || extension == "bin") if (looksLikeGenesis(open)) return GameSystem.Genesis
        if (extension in GameSystem.sharedExtensions) return GameSystem.forFolder(folder)
        return if (extension == "md") null else GameSystem.forName(name)
    }

    private fun looksLikeGenesis(open: () -> InputStream): Boolean = open().use { stream ->
        val head = ByteArray(0x110)
        var count = 0
        while (count < head.size) {
            val read = stream.read(head, count, head.size - count)
            if (read < 0) break
            count += read
        }
        count == head.size && String(head, 0x100, 0x10, Charsets.ISO_8859_1).contains("SEGA")
    }

    private fun idOf(text: String) = MessageDigest.getInstance("SHA-1").digest(text.toByteArray())
        .joinToString("") { "%02x".format(it) }.take(32)

    /** "Legend of Kestrel, The (USA) (Rev 1).sfc" becomes "The Legend of Kestrel". */
    fun titleOf(name: String): String {
        val plain = name.substringBeforeLast('.').replace(Regex("""\s*[(\[][^)\]]*[)\]]"""), "").replace('_', ' ').trim()
        val swapped = Regex("""^(.*?), (The|A|An)\b(.*)$""").find(plain)?.destructured?.let { (start, article, rest) -> "$article $start$rest" } ?: plain
        return swapped.ifEmpty { name }
    }

    // ---- Reading games --------------------------------------------------------------------------------------------

    /** The whole game, in memory. Nothing is copied to storage. */
    fun stream(game: Game): InputStream = open(Uri.parse(game.uri), game.entry)
    fun read(game: Game): ByteArray = open(Uri.parse(game.uri), game.entry).use { it.readBytes() }

    private fun open(uri: Uri, entry: String?): InputStream {
        val stream = KestrelApp.context.contentResolver.openInputStream(uri) ?: throw IOException("The file can't be opened.")
        if (entry == null) return stream.buffered()
        val zip = ZipInputStream(stream.buffered())
        while (true) {
            val next = zip.nextEntry ?: break
            if (next.name == entry) return zip
        }
        zip.close()
        throw IOException("The game is no longer in its zip.")
    }

    /** The names in a zip. Read from the list at its end, so even a big one takes a moment; from the start if that fails. */
    private fun zipEntries(uri: Uri): List<Pair<String, Long>> {
        val resolver = KestrelApp.context.contentResolver
        runCatching {
            resolver.openFileDescriptor(uri, "r")?.use { FileInputStream(it.fileDescriptor).channel.use(::directory) }
        }.getOrNull()?.let { return it }
        val names = mutableListOf<Pair<String, Long>>()
        ZipInputStream((resolver.openInputStream(uri) ?: throw IOException("The file can't be opened.")).buffered()).use { zip ->
            while (true) {
                val next = zip.nextEntry ?: break
                if (!next.isDirectory) names += next.name to next.size.coerceAtLeast(0)
            }
        }
        return names
    }

    private fun directory(channel: FileChannel): List<Pair<String, Long>>? {
        fun part(from: Long, size: Int): ByteBuffer {
            val buffer = ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN)
            while (buffer.hasRemaining() && channel.read(buffer, from + buffer.position()) > 0) Unit
            buffer.flip()
            return buffer
        }
        val length = channel.size()
        val tail = part(maxOf(0, length - 65_557), minOf(length, 65_557L).toInt())
        val end = (tail.limit() - 22 downTo 0).firstOrNull { tail.getInt(it) == 0x06054b50 } ?: return null
        val count = tail.getShort(end + 10).toInt() and 0xFFFF
        val size = tail.getInt(end + 12)
        val start = tail.getInt(end + 16).toLong() and 0xFFFFFFFFL
        if (size <= 0 || size > 16 shl 20 || start + size > length) return null
        val list = part(start, size)
        val names = mutableListOf<Pair<String, Long>>()
        var at = 0
        repeat(count) {
            if (at + 46 > list.limit() || list.getInt(at) != 0x02014b50) return null
            val nameSize = list.getShort(at + 28).toInt() and 0xFFFF
            val name = String(list.array(), at + 46, nameSize, Charsets.UTF_8)
            if (!name.endsWith("/")) names += name to (list.getInt(at + 24).toLong() and 0xFFFFFFFFL)
            at += 46 + nameSize + (list.getShort(at + 30).toInt() and 0xFFFF) + (list.getShort(at + 32).toInt() and 0xFFFF)
        }
        return names
    }
}
