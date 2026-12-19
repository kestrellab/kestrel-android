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
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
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
    /** The name it had before the player gave it their own, to go back to; null while it has the one it came with. */
    val originalTitle: String? = null,
    /** Its name in the libretro database, when its file was recognised there ("Legend of Kestrel, The (USA)"). */
    val known: String? = null,
    val year: Int? = null,
    val genre: String? = null,
    val players: Int? = null,
    /** The player filled in the year, genre and players: what is recognised later leaves them alone. */
    val factsByHand: Boolean = false,
    /** The GameIndex.VERSION it was last looked up in; 0 before it was. */
    val checked: Int = 0,
    /** Another console whose list has this file (its id): the game may have been put under the wrong one. */
    val looksLike: String? = null,
    /** The player chose its console: it is never said to look like another's. */
    val systemByHand: Boolean = false,
    /** Found in a folder and not looked up yet: should it turn out to be a game already here, it is left out again. */
    val fresh: Boolean = false,
) {
    /** The region its database name gives ("USA", "Europe"), when it was recognised. */
    val region: String? get() = known?.let(GameIndex::region)
    /** The name the collections know it by: the file's, without its ending. */
    val originalName: String get() = fileName.substringBeforeLast('.')
    val totalSeconds: Long get() = playSeconds + otherSeconds
    /** Received from another device: the app's own copy, not the player's file. */
    val isCopy: Boolean get() = uri.startsWith("file:")
    /** A disc kept as several files, of which this one only lists the others: it can't be sent as one. */
    val inParts: Boolean get() = system in Discs.systems && fileName.substringAfterLast('.').lowercase() in setOf("cue", "gdi", "m3u")
    val extension: String get() = fileName.substringAfterLast('.', "").lowercase()
}

@Serializable
data class LibraryData(
    val games: List<Game> = emptyList(),
    val folders: List<String> = emptyList(),
    /** Games the player took out, so a later look through the folder doesn't bring them back. */
    val removed: Set<String> = emptySet(),
    /** What cloud folders are called: their addresses are only codes. */
    val folderNames: Map<String, String> = emptyMap(),
    /** Cloud files already downloaded to see what they are, so it isn't done again each time the app opens. */
    val opened: Set<String> = emptySet(),
)

enum class LibrarySort(val label: String) {
    Title("Title"), Recent("Recently played"), Added("Recently added"), Played("Most played"), Console("Console"), Year("Release year")
}

object Library {
    private val json = Json { ignoreUnknownKeys = true }
    private val file get() = File(KestrelApp.context.filesDir, "library.json")
    private val writing = Mutex()
    private val scanning = Mutex()
    /** Cloud folders can take minutes to list: one on the device never waits for them. */
    private val scanningCloud = Mutex()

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
        // Titles made before a second ending was dropped ("Curious George.xiso" from Curious George (USA).xiso.iso).
        data = if (read.games.none { inner(it.title) != it.title }) read else read.copy(games = read.games.map { it.copy(title = inner(it.title)) })
        Manuals.load()
        Collections.load()
        loaded = true
        datedOnce()
        // Games not yet looked up in the database, one at a time in the background.
        Identify.pending()
        // New games in the folders turn up by themselves.
        if (read.folders.isNotEmpty()) rescan(quiet = true) else scanOwn(quiet = true)
    }

    /**
     * Games kept from before the library noted when each was added get the date of their file instead, once: from then
     * on it is theirs, and Recently added goes by it. A file that doesn't say gets today.
     */
    private fun datedOnce() {
        val undated = data.games.filter { it.addedAt <= 0 }
        if (undated.isEmpty()) return
        KestrelApp.scope.launch {
            val now = System.currentTimeMillis()
            val dates = withContext(Dispatchers.IO) { undated.associate { it.id to (fileTime(Uri.parse(it.uri)).takeIf { t -> t in 1..now } ?: now) } }
            change(data.copy(games = data.games.map { game -> dates[game.id]?.takeIf { game.addedAt <= 0 }?.let { game.copy(addedAt = it) } ?: game }))
        }
    }

    /** When a file was last changed, as its folder says; 0 when it doesn't. Off the main thread. */
    private fun fileTime(uri: Uri): Long = runCatching {
        if (uri.scheme == "file") return@runCatching File(uri.path!!).lastModified()
        KestrelApp.context.contentResolver.query(uri, arrayOf(android.provider.DocumentsContract.Document.COLUMN_LAST_MODIFIED), null, null, null)?.use {
            if (it.moveToFirst() && !it.isNull(0)) it.getLong(0) else 0L
        } ?: 0L
    }.getOrDefault(0L)

    /** Every game, the last one added first: the home screen's Recently added. */
    fun recentlyAdded(games: List<Game> = this.games): List<Game> =
        games.sortedWith(compareByDescending<Game> { it.addedAt }.thenBy(String.CASE_INSENSITIVE_ORDER) { it.title })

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
    /** The player's own name for a game. The one it had is kept, to go back to. */
    fun rename(id: String, title: String) = update(id) { game -> renamed(game, title) }

    /** Gives a game back the name it came with (or was recognised by). */
    fun useOriginalName(id: String) = update(id) { game -> game.originalTitle?.let { game.copy(title = it, originalTitle = null) } ?: game }

    /** The year, genre and players, as the player fills them in. Empty ones are cleared. */
    fun setFacts(id: String, year: Int?, genre: String?, players: Int?) = update(id) {
        it.copy(year = year, genre = genre?.trim()?.ifEmpty { null }, players = players, factsByHand = true)
    }

    /**
     * Moves a game to another console, as the player chose. It is looked up again in that console's list; a name taken
     * from the old one goes back to the file's.
     */
    fun changeSystem(id: String, system: GameSystem) {
        update(id) { game -> moved(game, system) }
        Identify.pending()
    }

    /** The player keeps the game where it is: it isn't said to look like another console's again. */
    fun keepSystem(id: String) = update(id) { it.copy(looksLike = null, systemByHand = true) }

    /** What identifying a game found, kept with it. Nothing changes if the game moved to another console meanwhile. */
    fun identified(id: String, system: GameSystem, found: Known?, looksLike: GameSystem?) {
        val before = game(id)
        update(id) { game -> if (game.system != system) game else recognised(game, found, looksLike) }
        // A file just found in a folder, whose name didn't say it is a game already here. One that has been used stays.
        val now = game(id) ?: return
        if (before?.fresh != true || found == null || now.lastPlayedAt != null || now.favorite || now.originalTitle != null) return
        val same = SameGame.Index(games).find(now) ?: return
        // Only off the list, and not looked at again: nothing of the player's is touched.
        change(data.copy(games = data.games.filter { it.id != id }, removed = data.removed + id))
        App.notice = "${now.fileName} is ${same.title}, which is already in your library, so it was left out."
    }

    /** Looks a game up again (the self-test, after giving the index a game of its own). */
    fun recheck(id: String) {
        update(id) { it.copy(checked = 0) }
        Identify.pending()
    }

    // The changes above, on their own, so they can be tried without a library.
    internal fun renamed(game: Game, title: String): Game {
        val name = title.trim()
        if (name.isEmpty() || name == game.title) return game
        val original = game.originalTitle ?: game.title
        return game.copy(title = name, originalTitle = original.takeIf { it != name })
    }

    internal fun moved(game: Game, system: GameSystem): Game {
        if (game.system == system) return game.copy(looksLike = null, systemByHand = true)
        val automatic = game.originalTitle == null && game.known != null && game.title == GameIndex.displayTitle(game.known)
        return game.copy(system = system, systemByHand = true, looksLike = null, checked = 0, known = null,
            title = if (automatic) titleOf(game.fileName) else game.title,
            year = if (game.factsByHand) game.year else null, genre = if (game.factsByHand) game.genre else null,
            players = if (game.factsByHand) game.players else null)
    }

    internal fun recognised(game: Game, found: Known?, looksLike: GameSystem?): Game {
        var next = game.copy(checked = GameIndex.VERSION, fresh = false, looksLike = if (game.systemByHand || looksLike == game.system) null else looksLike?.id)
        if (found == null) return next
        next = next.copy(known = found.name)
        if (!game.factsByHand) next = next.copy(year = found.year ?: game.year, genre = found.genre ?: game.genre, players = found.players ?: game.players)
        // The database's name replaces the one made from the file, unless the player gave it their own.
        if (game.originalTitle == null && (game.title == titleOf(game.fileName) || game.known != null && game.title == GameIndex.displayTitle(game.known)))
            next = next.copy(title = found.title)
        return next
    }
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
        // A 3DS game's decrypted copy is the app's own: it goes with the game.
        if (game?.system == GameSystem.N3ds) KestrelApp.scope.launch(Dispatchers.IO) { com.samgoldsteinm.kestrellab.emulation.N3dsDecryption.forget(game) }
    }

    /** A game another device sent, kept in the app's own folder, on this device or the SD card chosen in Storage. */
    /** Gives the game's id. */
    fun addReceived(file: File, name: String, title: String, system: GameSystem): String {
        val uri = Uri.fromFile(file)
        val game = make(Found(uri, name, file.length()), null, name, system, file.length()).copy(title = title)
        if (game(game.id) == null) change(data.copy(games = data.games + game, removed = data.removed - game.id))
        return game.id
    }

    /** A game the app keeps itself is found in another place (Storage.missing): the same game, under the same id. */
    fun relocate(id: String, file: File) {
        val uri = Uri.fromFile(file).toString()
        if (game(id)?.uri != uri) update(id) { it.copy(uri = uri) }
    }

    /** The same, during a move: on the main thread, and written out before it returns, as the old file is deleted next. */
    suspend fun moved(id: String, file: File) {
        withContext(Dispatchers.Main) { relocate(id, file) }
        writing.withLock {
            val latest = data
            withContext(Dispatchers.IO) {
                val part = File(this@Library.file.path + ".part")
                part.writeText(json.encodeToString(LibraryData.serializer(), latest))
                if (!part.renameTo(this@Library.file)) part.copyTo(this@Library.file, overwrite = true)
            }
        }
    }

    fun removeFolder(folder: String) {
        Manuals.found(listOf(folder), emptyList())
        val inside = data.games.filter { it.uri.startsWith(folder) }.map { it.id }.toSet()
        change(data.copy(folders = data.folders - folder, games = data.games.filter { it.id !in inside }))
        runCatching {
            KestrelApp.context.contentResolver.releasePersistableUriPermission(Uri.parse(folder), Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    fun folderName(folder: String): String = if (isCloud(Uri.parse(folder))) data.folderNames[folder] ?: "Cloud folder" else runCatching {
        DocumentsContract.getTreeDocumentId(Uri.parse(folder)).substringAfter(':').ifEmpty { "Internal storage" }
    }.getOrDefault(folder)

    /** Where a game came from, in the player's words. */
    fun origin(game: Game): String = if (game.isCopy && "/${Places.GAMES}/${Places.UNPACKED}/" in game.uri) "Unpacked from an archive you added"
        else if (game.isCopy) "From another device"
        else data.folders.firstOrNull { game.uri.startsWith(it) }?.let { "From the folder " + folderName(it) } ?: "A file you added"

    /** Jump back in: last played first, then favourites, then what was added last. */
    fun quickPlay(system: GameSystem?, limit: Int = 10): List<Game> = games
        .filter { system == null || it.system == system }
        .sortedWith(compareByDescending<Game> { it.lastPlayedAt ?: 0L }.thenByDescending { it.favorite }
            .thenByDescending { it.addedAt }.thenBy(String.CASE_INSENSITIVE_ORDER) { it.title })
        .take(limit)

    fun games(system: GameSystem?, query: String, sort: LibrarySort, favoritesOnly: Boolean, filter: LibraryFilter = LibraryFilter()): List<Game> =
        sorted(games, system, query, sort, favoritesOnly, filter)

    /** The games shown for a console (or all), a search, a sort and the filters. Games without a release year go last in that sort. */
    internal fun sorted(games: List<Game>, system: GameSystem?, query: String, sort: LibrarySort, favoritesOnly: Boolean, filter: LibraryFilter): List<Game> {
        val words = query.trim().lowercase()
        val byTitle = compareBy(String.CASE_INSENSITIVE_ORDER) { game: Game -> game.title }
        return games.filter {
            (system == null || it.system == system) && (!favoritesOnly || it.favorite) && filter.matches(it) &&
                (words.isEmpty() || it.title.lowercase().contains(words) || it.known?.lowercase()?.contains(words) == true)
        }.sortedWith(when (sort) {
            LibrarySort.Title -> byTitle
            LibrarySort.Recent -> compareByDescending<Game> { it.lastPlayedAt ?: 0L }.then(byTitle)
            LibrarySort.Added -> compareByDescending<Game> { it.addedAt }.then(byTitle)
            LibrarySort.Played -> compareByDescending<Game> { it.totalSeconds }.then(byTitle)
            LibrarySort.Console -> compareBy<Game> { it.system.ordinal }.then(byTitle)
            // Newest first, as on the iPhone.
            LibrarySort.Year -> compareByDescending<Game> { it.year ?: Int.MIN_VALUE }.then(byTitle)
        })
    }

    // ---- Adding games ---------------------------------------------------------------------------------------------

    /** `folders` are the ones it is in, from the one the player chose. A `cloud` file would have to be downloaded to look inside. */
    private class Found(val uri: Uri, val name: String, val size: Long, val folders: List<String> = emptyList(), val cloud: Boolean = false,
                        /** Beside a disc's .cue, .gdi or .m3u, where a .bin is a track. */ val disc: Boolean = false)

    private class Tally {
        var later = 0; var unreadable = 0; var unclear = 0; var zipped = 0
        /** Arcade BIOS and device sets and discs, kept for the games that need them. */
        var kept = 0
        /** Why an arcade set isn't one the app plays. */
        var arcade: String? = null
        /** In the cloud, and too big to download only to see what it is. */
        var big = 0
        /** In the cloud, where a disc's other files can't be found by name. */
        var parts = 0
        /** Cloud files that were downloaded to look inside. */
        val opened = mutableSetOf<String>()

        fun add(other: Tally) {
            later += other.later; unreadable += other.unreadable; unclear += other.unclear; zipped += other.zipped
            big += other.big; parts += other.parts; opened += other.opened; kept += other.kept; arcade = arcade ?: other.arcade
        }
    }

    /** Whether files here come over the internet. Android's own providers, and this app's, are on the device. */
    fun isCloud(uri: Uri): Boolean {
        val from = uri.authority.orEmpty()
        return from !in setOf("com.android.externalstorage.documents", "com.android.providers.downloads.documents", "com.android.providers.media.documents") &&
            from != KestrelApp.context.packageName + ".test"
    }

    private fun nameOf(tree: Uri): String? = runCatching {
        KestrelApp.context.contentResolver.query(DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree)),
            arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
    }.getOrNull()?.takeIf { it.isNotBlank() }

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
        KestrelApp.scope.launch { addNow(uris) }
    }

    /** [addFiles], done before it returns: games, system files and manuals among the files, each where it goes. */
    suspend fun addNow(uris: List<Uri>) {
        run {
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
        scanOwn(quiet = true)
        val (cloud, here) = data.folders.map(Uri::parse).partition(::isCloud)
        if (quiet) for (some in listOf(here, cloud)) { if (some.isNotEmpty()) KestrelApp.scope.launch { scan(some, true, restoring = false) } }
        else KestrelApp.scope.launch { scan(here + cloud, false, restoring = false) }
    }

    /**
     * Games put by hand into the Games folders of Kestrel Lab's own folder (Storage), which the player can see: added as
     * the app's own copies, like the games received there. Not while files are arriving or being moved there.
     */
    fun scanOwn(quiet: Boolean = true) {
        KestrelApp.scope.launch {
            if (Share.moving || Share.status != null || com.samgoldsteinm.kestrellab.sync.Drive.status != null || Storage.moving != null || Storage.settling) return@launch
            val known = data.games.mapTo(HashSet()) { it.uri }
            val copies = data.games.mapTo(HashSet()) { game -> game.fileName.map { if (it in "/\\:*?\"<>|") '-' else it }.joinToString("") }
            val found = withContext(Dispatchers.IO) {
                runCatching { Storage.ownGames(copies) }.getOrDefault(emptyList()).map { Found(Uri.fromFile(it), it.name, it.length()) }
            }.filter { it.uri.toString() !in known }
            if (found.isNotEmpty()) take(found, Tally(), quiet, restoring = false)
        }
    }

    private suspend fun scan(trees: List<Uri>, quiet: Boolean, restoring: Boolean) {
        val found = (if (trees.any(::isCloud)) scanningCloud else scanning).withLock {
            if (!quiet) progress = "Looking for games"
            withContext(Dispatchers.IO) { trees.flatMap { tree -> runCatching { walk(tree) }.getOrDefault(emptyList()) } }
        }
        val names = withContext(Dispatchers.IO) { trees.filter(::isCloud).mapNotNull { tree -> nameOf(tree)?.let { tree.toString() to it } } }.toMap()
        if (names.any { data.folderNames[it.key] != it.value }) change(data.copy(folderNames = data.folderNames + names))
        val (manuals, rest) = found.partition { Manuals.isManual(it.name) }
        Manuals.found(trees.map { it.toString() }, manuals.map { Manual(it.uri.toString(), it.name, it.size) })
        take(rest, Tally(), quiet, restoring, trees.map { it.toString() })
    }

    /** Every file under a folder, with its name and size, without opening any. */
    private fun walk(tree: Uri): List<Found> {
        val resolver = KestrelApp.context.contentResolver
        val columns = arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE, DocumentsContract.Document.COLUMN_SIZE)
        val files = mutableListOf<Found>()
        val cloud = isCloud(tree)
        val top = DocumentsContract.getTreeDocumentId(tree)
        val waiting = ArrayDeque(listOf(top to listOfNotNull(if (cloud) nameOf(tree) else top.substringAfterLast('/').substringAfterLast(':'))))
        while (waiting.isNotEmpty()) {
            val (folder, path) = waiting.removeFirst()
            runCatching {
                resolver.query(DocumentsContract.buildChildDocumentsUriUsingTree(tree, folder), columns, null, null, null)?.use {
                    while (it.moveToNext()) {
                        val id = it.getString(0)
                        val name = it.getString(1) ?: continue
                        if (name.startsWith(".")) continue
                        if (it.getString(2) == DocumentsContract.Document.MIME_TYPE_DIR) waiting.add(id to path + name)
                        else files += Found(DocumentsContract.buildDocumentUriUsingTree(tree, id), name, if (it.isNull(3)) 0 else it.getLong(3), path, cloud)
                    }
                }
            }
        }
        return files
    }

    /**
     * Adds the games among these files, a few files at a time, showing the games as they are found. Files already known
     * aren't opened again. `trees` are the folders being looked through: one the player removes meanwhile adds nothing more.
     */
    private suspend fun take(files: List<Found>, tally: Tally, quiet: Boolean, restoring: Boolean, trees: List<String> = emptyList()) {
        val here = data.games.mapTo(mutableSetOf()) { it.uri }
        // A zip that is a game as a whole (an arcade set) holds no other games: it isn't looked at again either.
        val whole = data.games.filter { it.entry == null }.mapTo(mutableSetOf()) { it.uri }
        val skip = if (restoring) emptySet() else data.removed
        val opened = if (restoring) emptySet() else data.opened
        // Opening a file on the device is quick, so a zip there is looked at again: it may have a new game in it.
        // Folders with a disc's sheet in them, where a .bin is a track, not a cartridge to be read whole for its checksum.
        val discFolders = files.filter { it.name.substringAfterLast('.', "").lowercase() in setOf("cue", "gdi", "m3u", "ccd") }.mapTo(HashSet()) { it.folders }
        val rest = files.filter { found ->
            val uri = found.uri.toString()
            !(uri in here && (found.cloud || !found.name.endsWith(".zip", true) || uri in whole)) && !(found.cloud && markOf(found) in opened) && idOf("$uri|") !in skip
        }.map { if (it.folders in discFolders) Found(it.uri, it.name, it.size, it.folders, it.cloud, disc = true) else it }
            // A disc's sheet before its tracks: of two files of one game, it is the one to keep.
            .sortedBy { !isSheet(it.name) }
        val added = mutableListOf<Game>()
        val ready = mutableListOf<Game>()
        // Games that are already here under another file: left out, and not looked at again.
        val copies = mutableListOf<Game>()
        // The names of the games here, worked out once, away from the main thread.
        withContext(Dispatchers.IO) { SameGame.Index(data.games) }
        val turn = Mutex()
        val next = AtomicInteger()
        var done = 0
        var told = 0L

        // On the main thread, like every other change to the library.
        suspend fun keep() = withContext(Dispatchers.Main) {
            val batch = turn.withLock { ready.toList().also { ready.clear() } }
            val known = data.games.mapTo(mutableSetOf()) { it.id }
            val found = batch.filter { game -> (trees.isEmpty() || data.folders.any { game.uri.startsWith(it) }) && game.id !in skip && known.add(game.id) }
            // A later disc of a game already here is part of it, not a game of its own.
            val shown = grouped(data.games + found).mapTo(mutableSetOf()) { it.id }
            val index = SameGame.Index(data.games)
            val (same, fresh) = found.filter { it.id in shown }.sortedBy { !isSheet(it.fileName) }
                .partition { game -> (index.find(game) != null).also { if (!it) index.add(game) } }
                .let { (same, new) -> same to new.map { it.copy(fresh = true) } }
            if (same.isNotEmpty()) {
                copies += same
                // With the later discs of a set left out, hidden behind its first: alone, they would come back as games.
                val sets = same.mapNotNullTo(HashSet(), ::discSet)
                val discs = found.filter { it.id !in shown && discSet(it) in sets }
                change(data.copy(removed = data.removed + (same + discs).map { it.id }))
            }
            if (fresh.isNotEmpty()) {
                added += fresh
                val ids = fresh.mapTo(mutableSetOf()) { it.id }
                change(data.copy(games = data.games + fresh, removed = data.removed - ids))
            }
        }

        withContext(Dispatchers.IO) {
            coroutineScope {
                repeat(minOf(4, rest.size)) {
                    launch {
                        while (true) {
                            val found = rest.getOrNull(next.getAndIncrement()) ?: break
                            if (trees.isNotEmpty() && trees.none { it in data.folders }) break
                            val own = Tally()
                            val games = runCatching { recognise(found, own) }.onFailure { own.unreadable++ }.getOrDefault(emptyList())
                            val due = turn.withLock {
                                tally.add(own)
                                ready += games.onEach(SameGame::name)
                                done++
                                val now = System.currentTimeMillis()
                                (now - told > 1000).also { if (it) told = now }
                            }
                            if (due) {
                                keep()
                                if (!quiet) withContext(Dispatchers.Main) { progress = "Looked at $done of ${rest.size} files: ${added.size} new ${if (added.size == 1) "game" else "games"}" }
                            }
                        }
                    }
                }
            }
        }
        keep()
        // The later discs of a set whose first disc is already here from somewhere else.
        val sets = copies.mapNotNullTo(HashSet(), ::discSet)
        val later = if (sets.isEmpty()) emptyList() else added.filter { (DiscSets.numbered(it.fileName)?.number ?: 0) > 1 && discSet(it) in sets }
        if (later.isNotEmpty()) {
            val ids = later.mapTo(HashSet()) { it.id }
            added.removeAll { it.id in ids }
            change(data.copy(games = data.games.filter { it.id !in ids }, removed = data.removed + ids))
        }
        settle(added)
        if (tally.opened.isNotEmpty()) change(data.copy(opened = data.opened + tally.opened))
        progress = null
        if (quiet && added.isEmpty()) return
        val lines = mutableListOf(when (added.size) {
            0 -> "No new games found."
            1 -> "Added ${added[0].title}."
            else -> "Added ${added.size} games."
        })
        if (copies.size == 1) lines += "${copies[0].title} is already in your library, so another copy of it was left out."
        else if (copies.isNotEmpty()) lines += "${copies.size} were left out, as those games are already in your library."
        if (!quiet && tally.later > 0) lines += "${tally.later} ${if (tally.later == 1) "file is" else "files are"} for consoles this version doesn't play yet."
        if (!quiet && tally.unclear > 0) lines += "${tally.unclear} ${if (tally.unclear == 1) "disc doesn't" else "discs don't"} say which console " +
            "${if (tally.unclear == 1) "it is" else "they are"} for: keep them in a folder named for it, such as PlayStation or Saturn."
        if (!quiet && tally.zipped > 0) lines += "${tally.zipped} ${if (tally.zipped == 1) "disc is" else "discs are"} in a zip: take ${if (tally.zipped == 1) "it" else "them"} out to play."
        if (!quiet && tally.parts > 0) lines += "${tally.parts} ${if (tally.parts == 1) "disc is" else "discs are"} made of several files, which only work from a folder on this device."
        if (!quiet && tally.big > 0) lines += "${tally.big} big ${if (tally.big == 1) "zip is" else "zips are"} in the cloud: copy ${if (tally.big == 1) "it" else "them"} to this device to add ${if (tally.big == 1) "it" else "them"}."
        if (!quiet && tally.unreadable > 0) lines += "${tally.unreadable} couldn't be read."
        App.notice = lines.joinToString(" ")
    }

    /** After games are added: each set of discs as one game, and manuals looked for. `added` keeps only those still shown. */
    private suspend fun settle(added: MutableList<Game>) {
        // The lists of the .m3u games not read yet (new ones, or since the app started), then the later discs left out. A list
        // read once isn't read on every scan: games already here aren't opened again.
        val lists = withContext(Dispatchers.IO) {
            data.games.filter { it.entry == null && it.extension == "m3u" && (!discLists.containsKey(it.id) || added.any { new -> new.id == it.id }) }.associate { it.id to DiscSets.listed(it) }
        }
        discLists.putAll(lists.filterValues { it != null }.mapValues { it.value!! })
        val tidy = grouped(data.games)
        if (tidy.size != data.games.size) {
            change(data.copy(games = tidy))
            val left = tidy.mapTo(mutableSetOf()) { it.id }
            added.retainAll { it.id in left }
        }
        if (added.isNotEmpty()) Manuals.gamesAdded(added)
        if (added.isNotEmpty()) Identify.pending()
    }

    // ---- Looking before adding (Add files' list) -------------------------------------------------------------------

    /** What a file would add: its games, not yet in the library; and when there are none, why, in words for the player. */
    class Look(val games: List<Game>, val reason: String?, /** A zip whose games are discs, which have to be taken out to be played. */ val zippedDiscs: Boolean = false)

    /** Looks at one file without adding anything; only a console's system file among them is kept, as always. Off the main thread. */
    fun look(uri: Uri, name: String, size: Long): Look {
        val tally = Tally()
        val games = try { recognise(Found(uri, name, size), tally) } catch (e: Exception) { return Look(emptyList(), "It couldn't be read.") }
        if (games.isNotEmpty()) return Look(games, null)
        val reason = when {
            SystemFiles.named(name) != null -> null
            tally.arcade != null -> tally.arcade
            tally.kept > 0 -> if (name.endsWith(".chd", true)) "It's an arcade game's disc: it is read from beside its game (or from System files) when the game starts."
                else "It's a BIOS or device set for arcade games: it was put in System files, where MAME reads it."
            tally.zipped > 0 -> "The discs in this zip have to be taken out to be played."
            tally.later > 0 -> "This version of Kestrel Lab doesn't play this console's games yet."
            tally.unclear > 0 -> "This disc doesn't say which console it is for."
            tally.parts > 0 -> "This disc is made of several files: choose its folder with Add a folder instead."
            name.substringAfterLast('.', "").lowercase() in setOf("bin", "rom") -> "A .${name.substringAfterLast('.').lowercase()} file doesn't say which console it is for."
            else -> "Kestrel Lab doesn't know what this file is."
        }
        return Look(emptyList(), reason, tally.zipped > 0)
    }

    /** A game made by hand from a file whose console the player chose. */
    fun candidate(uri: Uri, name: String, size: Long, system: GameSystem): Game = make(Found(uri, name, size), null, name, system, size)

    /** The same game, its file now at `uri` (moved out of the folder it was unpacked into). */
    fun movedTo(game: Game, uri: Uri): Game = game.copy(id = idOf(uri.toString() + "|" + (game.entry ?: "")), uri = uri.toString())

    /** Adds games looked at before (see [look]) and checked by the player. How many are new in the library. */
    suspend fun addLooked(games: List<Game>): Int = withContext(Dispatchers.Main) {
        val known = data.games.mapTo(mutableSetOf()) { it.id }
        val now = System.currentTimeMillis()
        val fresh = games.filter { known.add(it.id) }.map { it.copy(addedAt = now) }
        if (fresh.isEmpty()) return@withContext 0
        change(data.copy(games = data.games + fresh, removed = data.removed - fresh.mapTo(mutableSetOf()) { it.id }))
        val added = fresh.toMutableList()
        settle(added)
        added.size
    }

    /** The discs each .m3u game lists, as last read. */
    private val discLists = java.util.concurrent.ConcurrentHashMap<String, List<String>>()

    /** The games with each set of discs shown once (DiscSets). */
    private fun grouped(games: List<Game>) = DiscSets.group(games, DiscSets::folderOf) { discLists[it.id] }

    /** The set a numbered disc is of: its console, folder and name without the number. Null for any other game. */
    private fun discSet(game: Game): Triple<GameSystem, String, String>? =
        DiscSets.numbered(game.fileName)?.let { Triple(game.system, DiscSets.folderOf(game), it.key) }

    /** A file that lists a disc's own files. */
    private fun isSheet(name: String) = name.substringAfterLast('.', "").lowercase() in setOf("m3u", "cue", "gdi")

    private const val CLOUD_ZIP = 64L shl 20
    private const val CLOUD_CARTRIDGE = 16L shl 20

    /** A file as it is now: moved, renamed or changed, it is looked at again. */
    private fun markOf(found: Found) = idOf("${found.uri}|${found.size}|${found.name}|${found.folders}")

    private fun recognise(found: Found, tally: Tally): List<Game> {
        val extension = found.name.substringAfterLast('.', "").lowercase()
        // The player's own system files often sit beside the games: they are kept for the console, not listed as games.
        SystemFiles.named(found.name)?.let { file ->
            if (!SystemFiles.has(file.name)) SystemFiles.keep(found.uri, found.name)
            return emptyList()
        }
        if (SystemFiles.mayBePs2(found.name, found.size) && (!found.cloud || Regex("scph|ps2|bios", RegexOption.IGNORE_CASE).containsMatchIn(found.name)) &&
            (SystemFiles.has("${SystemFiles.PS2}/${found.name}") || runCatching { SystemFiles.keep(found.uri, found.name) }.getOrDefault(false))) return emptyList()
        // The folder it is in, from the path Android gives a document.
        // In the cloud that says nothing, and the folders' names have to do more: the nearest one that names a console.
        val folder = if (found.cloud) found.folders.lastOrNull { GameSystem.forFolder(it) != null || Discs.forFolder(it) != null || Computers.forFolder(it) != null }.orEmpty()
            // A file of the app's own (Kestrel Lab's Games folder): its folder is in its path.
            else if (found.uri.scheme == "file") File(found.uri.path.orEmpty()).parentFile?.name.orEmpty()
            else found.uri.lastPathSegment.orEmpty().substringBeforeLast('/', "").substringAfterLast('/').substringAfterLast(':')
        if (extension == "zip") {
            if (found.cloud && found.size > CLOUD_ZIP) { tally.big++; return emptyList() }
            val items = zipItems(found.uri)
            val inside = items.map { it.name to it.size }
            if (found.cloud) tally.opened += markOf(found)
            // An arcade ROM set is a game as a whole, played from the zip as it is; a BIOS or device set is kept for MAME.
            when (val arcade = ArcadeSets.kind(found.name, items)) {
                // A MAME Neo Geo set in a folder named for the Neo Geo is a Neo Geo game, made into a .neo for Geolith (NeoGeoSets).
                is ArcadeSets.Kind.Game -> return listOf(make(found, null, found.name,
                    if (arcade.system == GameSystem.Arcade && neoGeoFolder(folder) && NeoGeoSets.isNeoGeoSet(found.name)) GameSystem.NeoGeo
                    else arcade.system, found.size).let { game ->
                    // MAME's full title is the name its cover is filed under.
                    ArcadeSets.title(found.name, arcade.set, arcade.system)?.let { game.copy(title = it, known = ArcadeSets.fullTitle(found.name, arcade.set, arcade.system),
                        year = ArcadeSets.sets[arcade.set]?.year?.take(4)?.toIntOrNull(), players = ArcadeSets.sets[arcade.set]?.players) } ?: game
                })
                is ArcadeSets.Kind.Support, is ArcadeSets.Kind.BoardBios -> {
                    val set = if (arcade is ArcadeSets.Kind.Support) arcade.set else (arcade as ArcadeSets.Kind.BoardBios).set
                    if (!found.cloud && !File(if (arcade is ArcadeSets.Kind.Support) ArcadeSets.biosFolder else ArcadeSets.boardBiosFolder, "$set.zip").exists())
                        runCatching { ArcadeSets.install(found.uri, found.name) }
                    tally.kept++
                    return emptyList()
                }
                null -> if (ArcadeSets.notIncluded(found.name, items) != null) { tally.arcade = ArcadeSets.notIncluded(found.name, items); return emptyList() }
            }
            // A DOS game is its zip as a whole, played as it is (DOSBox Pure opens it).
            if (Computers.isDos(inside.map { it.first }, folder)) return listOf(make(found, null, found.name, GameSystem.Dos, found.size))
            val games = inside.mapNotNull { (name, size) ->
                val short = name.substringAfterLast('/')
                val system = consoleOf(short, folder, size, found.cloud || found.disc) { open(found.uri, name) } ?: return@mapNotNull null
                make(found, name, short, system, size)
            }
            if (games.isEmpty() && inside.any { it.first.substringAfterLast('.', "").lowercase() in Discs.extensions }) tally.zipped++
            else if (games.isEmpty() && inside.any { it.first.substringAfterLast('.', "").lowercase() in GameSystem.comingLater }) tally.later++
            return games
        }
        // An arcade game's disc image (cap-33s-2.chd, gdl-0010.chd): read beside its game when that starts, not a game itself.
        if (extension == "chd" && ArcadeSets.isDisc(found.name, folder)) { tally.kept++; return emptyList() }
        // A Dreamcast disc's tracks can be .iso files; the .gdi beside them is the game.
        if (extension == "iso" && Regex("""track\s*\d+\.iso""", RegexOption.IGNORE_CASE).matches(found.name)) return emptyList()
        if (found.cloud && (extension == "cue" || extension == "gdi" || extension == "m3u")) { tally.parts++; return emptyList() }
        // A list of a game's discs: the game is what its first disc is.
        if (extension == "m3u") {
            val list = runCatching { open(found.uri, null).use { DiscSets.playlist(String(it.readNBytes(65536), Charsets.UTF_8)) } }.getOrNull().orEmpty()
            val first = list.firstOrNull() ?: return emptyList()
            val disc = Discs.beside(found.uri, first) ?: return emptyList()
            val kind = Discs.identify(disc, first.substringAfterLast('/'), folder)
            if (kind !is Discs.Plays || kind.system !in DiscSets.systems) return emptyList()
            return listOf(make(found, null, found.name, kind.system, found.size).also { discLists[it.id] = list })
        }
        if (extension in Discs.extensions) return when (val kind = if (found.cloud) Discs.byName(extension, folder) else Discs.identify(found.uri, found.name, folder)) {
            is Discs.Plays -> listOf(make(found, null, found.name, kind.system, found.size))
            Discs.Later -> { tally.later++; emptyList() }
            Discs.Unclear -> { tally.unclear++; emptyList() }
            Discs.NotAGame -> emptyList()
        }
        // Far bigger than any Genesis cartridge, so a disc's track.
        if (found.cloud && (extension == "bin" || extension == "md") && found.size > CLOUD_CARTRIDGE) return emptyList()
        val system = consoleOf(found.name, folder, found.size, found.cloud || found.disc) { open(found.uri, null) }
        if (found.cloud && (extension == "bin" || extension == "md")) tally.opened += markOf(found)
        if (system == null) {
            if (extension in GameSystem.comingLater) tally.later++
            return emptyList()
        }
        return listOf(make(found, null, found.name, system, found.size))
    }

    /** A folder named for the Neo Geo itself ("Neo Geo", "neogeo"), not its handheld or CD. */
    private fun neoGeoFolder(folder: String) = folder.lowercase().filter { it.isLetterOrDigit() }.let { it.contains("neogeo") && "pocket" !in it && "cd" !in it }

    private fun make(found: Found, entry: String?, name: String, system: GameSystem, size: Long) = Game(
        id = idOf(found.uri.toString() + "|" + (entry ?: "")), title = titleOf(name), system = system, uri = found.uri.toString(),
        entry = entry, fileName = name, size = size, addedAt = System.currentTimeMillis())

    /**
     * .bin is also a disc track, and .md a text file: those are Genesis games only with Sega's name in the cartridge
     * header. Otherwise .bin and .rom belong to the console their folder is named for, if any.
     */
    private fun consoleOf(name: String, folder: String, size: Long, dear: Boolean, open: () -> InputStream): GameSystem? {
        val extension = name.substringAfterLast('.', "").lowercase()
        if (extension == "md" || extension == "bin") if (looksLikeGenesis(open)) return GameSystem.Genesis
        // With no folder named for a console, the lists of cartridges may know the file.
        // Only a small file on the device is read whole for that: never one in the cloud, nor a track beside a disc's sheet.
        // An ending several home computers share: by the folder, else by the file's first bytes, read only where that is cheap.
        if (extension in Computers.endings) return Computers.consoleOf(extension, folder, size) { if (dear) null else open().use { it.readNBytes(64) } }
        if (extension in GameSystem.sharedExtensions) return GameSystem.forFolder(folder)
            ?: if (dear || size !in 1..Identify.SHARED_LIMIT) null else runCatching { Identify.consoleByChecksum(open) }.getOrNull()
        return if (extension == "md") null else GameSystem.forName(name)?.let { GameSystem.inFolder(it, folder) }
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
        val plain = inner(name.substringBeforeLast('.')).replace(Regex("""\s*[(\[][^)\]]*[)\]]"""), "").replace('_', ' ').trim()
        val swapped = Regex("""^(.*?), (The|A|An)\b(.*)$""").find(plain)?.destructured?.let { (start, article, rest) -> "$article $start$rest" } ?: plain
        return swapped.ifEmpty { name }
    }

    /** Endings a disc image is often given twice ("game.xiso.iso"): the inner one isn't part of the name. */
    private val SECOND_ENDING = Regex("""\.(xiso|nkit|iso|cso|gcm|wbfs)$""", RegexOption.IGNORE_CASE)
    private fun inner(title: String) = title.replace(SECOND_ENDING, "").ifEmpty { title }
    private val VERSION = Regex("""[\s_-]+(v|ver\.?|version\s?|rev\s?)\d+(\.\d+)*[a-z]?$""", RegexOption.IGNORE_CASE)

    /**
     * The name to look a game up by elsewhere: without region tags, a version ("Flappy Bird v1.1") or a second ending,
     * as the PC app does (f5e6c6f).
     */
    fun searchName(title: String): String {
        val untagged = title.replace(Regex("""\s*[(\[][^)\]]*[)\]]"""), "").trim()
        val plain = inner(untagged).replace(VERSION, "").trim()
        return plain.ifEmpty { title }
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
    private fun zipEntries(uri: Uri): List<Pair<String, Long>> = zipItems(uri).map { it.name to it.size }

    /** A file in a zip: its name, unpacked size and CRC-32 (what an arcade ROM set is checked by). */
    class ZipItem(val name: String, val size: Long, val crc: Int)

    /** The files in a zip, from the list at its end; from the start if that fails. Off the main thread. */
    fun zipItems(uri: Uri): List<ZipItem> {
        val resolver = KestrelApp.context.contentResolver
        runCatching {
            resolver.openFileDescriptor(uri, "r")?.use { FileInputStream(it.fileDescriptor).channel.use(::directory) }
        }.getOrNull()?.let { return it }
        // Reading all of a big one takes minutes, and one without a list at its end is seldom whole.
        if ((resolver.openFileDescriptor(uri, "r")?.use { it.statSize } ?: 0) > 256L shl 20) throw IOException("The zip has no list of what is in it.")
        val names = mutableListOf<ZipItem>()
        ZipInputStream((resolver.openInputStream(uri) ?: throw IOException("The file can't be opened.")).buffered()).use { zip ->
            while (true) {
                val next = zip.nextEntry ?: break
                if (!next.isDirectory) names += ZipItem(next.name, next.size.coerceAtLeast(0), next.crc.toInt())
            }
        }
        return names
    }

    private fun directory(channel: FileChannel): List<ZipItem>? {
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
        val names = mutableListOf<ZipItem>()
        var at = 0
        repeat(count) {
            if (at + 46 > list.limit() || list.getInt(at) != 0x02014b50) return null
            val nameSize = list.getShort(at + 28).toInt() and 0xFFFF
            val name = String(list.array(), at + 46, nameSize, Charsets.UTF_8)
            if (!name.endsWith("/")) names += ZipItem(name, list.getInt(at + 24).toLong() and 0xFFFFFFFFL, list.getInt(at + 16))
            at += 46 + nameSize + (list.getShort(at + 30).toInt() and 0xFFFF) + (list.getShort(at + 32).toInt() and 0xFFFF)
        }
        return names
    }
}
