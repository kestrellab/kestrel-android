package com.samgoldsteinm.kestrellab.library

import android.net.Uri
import android.provider.OpenableColumns
import com.samgoldsteinm.kestrellab.KestrelApp
import com.samgoldsteinm.kestrellab.emulation.GameSettings
import com.samgoldsteinm.kestrellab.emulation.PackPlan
import com.samgoldsteinm.kestrellab.emulation.SaveStates
import com.samgoldsteinm.kestrellab.emulation.Session
import com.samgoldsteinm.kestrellab.emulation.StateImport
import com.samgoldsteinm.kestrellab.emulation.TexturePacks
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.IOException

/**
 * Settings › Add files, and Add games' files: any mix of files, zips and other archives, or a folder, each sorted by
 * [FileSort] and handed to the part of the app that already takes it. Archives other than plain zips (7z, tar, gzip, xz,
 * bzip2, and zips with a password) are first unpacked ([Archives]) into a hidden folder beside the games, and what was
 * in them is sorted the same way.
 *
 * Nothing goes into the library before the player has seen the list: the games found, each with its console (which they
 * can change, or leave the game out), and the saves, states and texture packs with the game each seems to be for. What
 * can't be used is listed with the reason. A console's system files and manuals go in at once, as they always have.
 */
object AddFiles {
    /** A game found: the file, the game as it would be added (null until a console is chosen), and the consoles it could be for. */
    class GameItem(val name: String, game: Game?, val consoles: List<GameSystem>, /** The console is a guess from the file's ending. */ val guessed: Boolean) {
        var game: Game? = game
            internal set
        internal var uri: Uri? = null
        internal var fileName = name
        internal var size = 0L
        internal var staged: Staged? = null
    }

    /** A save, state or texture pack waiting for the player: what it is, and the games it may be for, the likeliest first. */
    class Item(val name: String, val kind: FileSort.Kind, val what: String, val likely: List<Game>, val sure: Game?) {
        internal var save: SaveImport.Found? = null
        internal var uri: Uri? = null
        internal var pack: TexturePacks.Source? = null
    }

    /** An archive that needs its password; `wrong` when the one given didn't open it. */
    class Locked(val name: String, val uri: Uri, val wrong: Boolean)

    /** Where an archive was unpacked: a hidden folder in Games, on the storage chosen for games. */
    class Staged(val dir: File, val name: String)

    /**
     * `done`: what already went in. `games`: the games found, for the player to check. `items`: saves, states and packs
     * waiting for the player. `left`: what can't be used, with the reason. `locked`: archives waiting for a password.
     */
    class Review(val done: List<String>, val games: List<GameItem>, val items: List<Item>, val left: List<Pair<String, String>>, val locked: List<Locked>) {
        /** This review with another's added: an archive opened with its password, say. */
        operator fun plus(other: Review) = Review(done + other.done, games + other.games, items + other.items, left + other.left, locked + other.locked)
        /** Without an archive that waited for its password: being tried again, or skipped (`skipped`, then said so). */
        fun without(locked: Locked, skipped: Boolean) =
            Review(done, games, items, if (skipped) left + (locked.name to "Left out: no password was given.") else left, this.locked - locked)
    }

    /** Files Add games picked on the home screen, for this screen to look at when it opens. */
    @Volatile var pending: List<Uri>? = null
    /** The welcome tour's Add games: the file picker opens as the page does. */
    @Volatile var pickOnOpen = false

    /** Folders unpacked into and not yet put in place or cleared away. */
    private val staging = mutableListOf<File>()

    private fun nameAndSize(uri: Uri): Pair<String, Long> = if (uri.scheme == "file") File(uri.path!!).let { it.name to it.length() } else runCatching {
        KestrelApp.context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use {
            if (it.moveToFirst()) (it.getString(0) ?: "") to (if (it.isNull(1)) 0L else it.getLong(1)) else null
        }
    }.getOrNull()?.takeIf { it.first.isNotEmpty() } ?: ((uri.lastPathSegment?.substringAfterLast('/') ?: "file") to 0L)

    private fun head(uri: Uri, count: Int): ByteArray = runCatching {
        KestrelApp.context.contentResolver.openInputStream(uri)!!.use { input ->
            val bytes = ByteArray(count)
            var got = 0
            while (got < count) { val n = input.read(bytes, got, count - got); if (n < 0) break; got += n }
            bytes.copyOf(got)
        }
    }.getOrDefault(ByteArray(0))

    /** An archive the player picked, read where it is: from the start, and moving about in it when Android allows. */
    fun sourceOf(uri: Uri, size: Long) = source(uri, size)

    private fun source(uri: Uri, size: Long): Archives.Source {
        val resolver = KestrelApp.context.contentResolver
        val seekable = runCatching { resolver.openFileDescriptor(uri, "r")?.use { FileInputStream(it.fileDescriptor).channel.use { ch -> ch.position(0); ch.size() > 0 } } }.getOrNull() == true
        return Archives.Source(size, if (seekable) ({
            val descriptor = resolver.openFileDescriptor(uri, "r") ?: throw IOException("The file can't be opened.")
            android.os.ParcelFileDescriptor.AutoCloseInputStream(descriptor).channel
        }) else null) { resolver.openInputStream(uri) ?: throw IOException("The file can't be opened.") }
    }

    /** The consoles a file with this name could be for. */
    fun consoles(name: String): List<GameSystem> {
        val ending = name.substringAfterLast('.', "").lowercase()
        val by = GameSystem.entries.filter { ending in it.extensions } + GameSystem.alsoFor(ending)
        val discs = if (ending in Discs.extensions) Discs.systems.toList() else emptyList()
        // A MAME Neo Geo set plays as an Arcade game or, made into a .neo, on the Neo Geo.
        if (ending == "zip" && NeoGeoSets.isNeoGeoSet(name)) return listOf(GameSystem.NeoGeo, GameSystem.Arcade)
        return (by + discs).distinct().sortedBy { it.ordinal }
    }

    /** What is being done now, for the screen: words, and how far (null when not known). */
    class Progress(val words: String, val part: Float?)

    /**
     * Sorts what was picked, puts system files and manuals in place, unpacks archives, and lists the rest. `passwords`:
     * for archives that asked for one. Off the main thread is done inside.
     */
    suspend fun scan(files: List<Uri>, folder: Uri?, passwords: Map<Uri, String> = emptyMap(), told: (Progress) -> Unit = {}): Review {
        val job = currentCoroutineContext()[Job]
        val done = mutableListOf<String>()
        val left = mutableListOf<Pair<String, String>>()
        val locked = mutableListOf<Locked>()
        val games = mutableListOf<Pair<String, Uri>>()
        val gameStaged = mutableMapOf<Uri, Staged>()
        val system = mutableListOf<Pair<String, Uri>>()
        val manuals = mutableListOf<Pair<String, Uri>>()
        val saves = mutableListOf<Uri>()
        val saveFolders = mutableListOf<Pair<String, File>>()
        val states = mutableListOf<Pair<String, Uri>>()
        val packs = mutableListOf<Triple<String, TexturePacks.Source, List<String>>>()
        val looked = mutableListOf<GameItem>()

        // Folders of earlier visits that were never put in place nor cleared (the app closed meanwhile).
        withContext(Dispatchers.IO) { if (staging.isEmpty()) clearOld() }

        /** Unpacks an archive into a hidden folder beside the games; null when it couldn't be, with the reason given. */
        fun unpack(name: String, uri: Uri, size: Long, kind: Archives.Kind, depth: Int): Staged? {
            if (kind == Archives.Kind.Rar) { left += name to Archives.RAR_WORDS; return null }
            val root = Storage.gamesRoot() ?: run { left += name to Storage.missingWords; return null }
            val games = File(root, Places.GAMES).apply { mkdirs() }
            val dir = File(games, ".unpacking-${System.currentTimeMillis()}-${staging.size}")
            synchronized(staging) { staging += dir }
            val source = source(uri, size)
            val password = passwords[uri]
            try {
                val needed = runCatching { Archives.size(source, kind, password) }.getOrNull()
                if (needed != null && !Places.enoughRoom(needed, games.usableSpace)) {
                    left += name to "There isn't enough space to unpack it: it needs ${Places.size(needed)}, and ${Places.size(games.usableSpace)} is free."
                    return null
                }
                told(Progress("Unpacking $name…", null))
                var last = 0L
                Archives.unpack(source, kind, name, dir, password, Archives.Watch(room = { games.usableSpace }, margin = Places.MARGIN, going = { job?.isActive != false }) { at, total ->
                    val now = System.nanoTime()
                    if (now - last > 200_000_000L) {
                        last = now
                        told(Progress("Unpacking $name: " + if (total > 0) "${Places.size(at)} of ${Places.size(total)}" else Places.size(at), if (total > 0) at.toFloat() / total else null))
                    }
                })
                return Staged(dir, name)
            } catch (e: Archives.Locked) {
                // Inside another archive, the same password is tried; a different one is beyond this list.
                if (depth == 0) locked += Locked(name, uri, e.wrong) else left += name to "It's an archive inside an archive, with a password of its own. Unpack it with another app first."
            } catch (e: Archives.Full) {
                left += name to "There isn't enough space to unpack it" + (if (e.needed > 0) ": it needs ${Places.size(e.needed)}." else ".")
            } catch (e: Archives.Problem) {
                left += name to e.message!!
            } catch (e: java.util.concurrent.CancellationException) {
                dir.deleteRecursively()
                throw e
            } catch (e: Exception) {
                left += name to "It couldn't be unpacked: it may be damaged or incomplete."
            }
            dir.deleteRecursively()
            synchronized(staging) { staging -= dir }
            return null
        }

        // What an archive held (below): take and it call each other.
        var takeFolder: (Staged, Int) -> Unit = { _, _ -> }

        /** One file: an archive is opened and its insides looked at the same way; anything else is sorted. */
        fun take(name: String, shown: String, uri: Uri, size: Long, staged: Staged?, depth: Int) {
            if (job?.isActive == false) return
            val head = head(uri, 512)
            // Only a file named as an archive is one here: a game that is a zip inside (.ipa, .vpk, .apk) is a game.
            val archive = Archives.kind(name, head)?.takeIf { name.substringAfterLast('.', "").lowercase() in Archives.endings }
            val zipLocked = archive == Archives.Kind.Zip && runCatching { Archives.zipLocked(source(uri, size)) }.getOrDefault(false)
            val zipEntries = if (archive == Archives.Kind.Zip && !zipLocked) runCatching { TexturePacks.paths(TexturePacks.Zip(uri)) }.getOrNull() else null
            if (archive == Archives.Kind.Zip && !zipLocked && zipEntries == null) { left += shown to "This zip can't be opened."; return }
            // A plain zip is used as it is: games are played from inside it, packs and saves read from it.
            if (archive != null && archive != Archives.Kind.Zip || zipLocked) {
                if (depth >= 3) { left += shown to "An archive this many archives deep isn't opened. Unpack the outer ones first."; return }
                val inner = unpack(shown, uri, size, archive!!, depth) ?: return
                takeFolder(inner, depth + 1)
                return
            }
            val kind = FileSort.kind(name, size, if (zipEntries != null) ByteArray(0) else head(uri, 0x1000), zipEntries,
                systemFile = SystemFiles.named(name) != null || VitaSystem.isUpdate(name) || ArcadeSets.isDisc(name, ""), manual = Manuals.isManual(name))
            when (kind) {
                FileSort.Kind.Game -> { games += shown to uri; staged?.let { gameStaged[uri] = it } }
                FileSort.Kind.SystemFile -> system += name to uri
                FileSort.Kind.Manual -> manuals += name to uri
                FileSort.Kind.Save -> saves += uri
                FileSort.Kind.State -> states += name to uri
                FileSort.Kind.TexturePack -> packs += Triple(shown, TexturePacks.Zip(uri), zipEntries!!)
            }
        }

        /** What an archive held: a texture pack or a set of saves as a whole, or else file by file. */
        takeFolder = fun(staged: Staged, depth: Int) {
            val all = staged.dir.walkTopDown().maxDepth(16).filter { it.isFile }.toList()
            val paths = all.map { it.relativeTo(staged.dir).invariantSeparatorsPath }
            if (paths.isEmpty()) { left += staged.name to "There's nothing in it."; return }
            when (FileSort.kind(staged.name, 0, ByteArray(0), paths, systemFile = false, manual = false)) {
                FileSort.Kind.TexturePack -> { packs += Triple(staged.name, TexturePacks.Folder(staged.dir), paths); return }
                FileSort.Kind.Save -> { saveFolders += staged.name to staged.dir; return }
                else -> {}
            }
            for ((file, path) in all.zip(paths)) take(file.name, "${staged.name} › $path", Uri.fromFile(file), file.length(), staged, depth)
        }

        withContext(Dispatchers.IO) {
            for (uri in files) {
                val (name, size) = nameAndSize(uri)
                take(name, name, uri, size, null, 0)
            }
            if (folder != null) {
                val paths = runCatching { TexturePacks.paths(TexturePacks.Tree(folder)) }.getOrDefault(emptyList())
                val name = paths.firstOrNull()?.substringBefore('/') ?: "The folder"
                if (PackPlan.guess(paths) != null) packs += Triple(name, TexturePacks.Tree(folder), paths)
            }
            // The games: what each file would add, and the console of each, for the player to check.
            told(Progress("Looking at the games…", null))
            for ((shown, uri) in games.toList()) {
                if (job?.isActive == false) break
                val (name, size) = nameAndSize(uri)
                val look = Library.look(uri, name, size)
                val staged = gameStaged[uri]
                // A zip of discs: unpacked, so that they can be played.
                if (look.zippedDiscs && staged == null) {
                    unpack(shown, uri, size, Archives.Kind.Zip, 0)?.let { inner ->
                        val before = games.size
                        takeFolder(inner, 1)
                        // The discs found inside are looked at below, after these.
                        for ((innerShown, innerUri) in games.drop(before)) {
                            val (innerName, innerSize) = nameAndSize(innerUri)
                            lookAt(innerShown, innerUri, innerName, innerSize, inner, looked, left)
                        }
                    }
                    continue
                }
                if (look.games.isEmpty()) {
                    val choices = consoles(name)
                    if (look.reason != null && choices.size > 1 && look.reason.endsWith("which console it is for."))
                        looked += GameItem(shown, null, choices, true).also { it.uri = uri; it.fileName = name; it.size = size; it.staged = staged }
                    else if (look.reason != null) left += shown to look.reason
                    continue
                }
                for (game in look.games) {
                    val choices = consoles(game.fileName).ifEmpty { listOf(game.system) }
                    val guessed = choices.size > 1 && game.fileName.substringAfterLast('.', "").lowercase() in GameSystem.sharedExtensions
                    looked += GameItem(if (game.entry != null) "$shown › ${game.entry}" else shown, game, (listOf(game.system) + choices).distinct(), guessed)
                        .also { it.uri = uri; it.fileName = game.fileName; it.size = size; it.staged = staged }
                }
            }
        }
        // What each game is, by what is in its file: its name in the list, and what a game already here is known by.
        withContext(Dispatchers.IO) {
            for (item in looked) {
                if (job?.isActive == false) break
                told(Progress("Recognising ${item.name}…", null))
                item.game = item.game?.let(Identify::named)
            }
        }
        // A folder that isn't a texture pack is a folder of games, kept in the library as Add a folder of games does.
        if (folder != null && packs.none { it.second is TexturePacks.Tree }) { Library.addFolder(folder); done += "The folder is added to your library: its games show as they are found." }
        withContext(Dispatchers.IO) {
            val (picked, unpackedSystem) = system.partition { it.second.scheme != "file" }
            if (picked.isNotEmpty()) done += SystemFiles.keep(picked.map { it.second })
            val kept = unpackedSystem.filter { (name, uri) -> runCatching { if (VitaSystem.isUpdate(name)) VitaSystem.install(uri) == null else if (ArcadeSets.isDisc(name, "")) ArcadeSets.install(uri, name) != null else SystemFiles.keep(uri, name) }.getOrDefault(false) }
            if (kept.isNotEmpty()) done += "Added ${kept.joinToString(", ") { it.first }} to System files."
            unpackedSystem.filter { it !in kept }.forEach { left += it.first to "It isn't a file any console here uses." }
        }
        if (manuals.isNotEmpty()) {
            val (picked, unpacked) = manuals.partition { it.second.scheme != "file" }
            if (picked.isNotEmpty()) Manuals.add(picked.map { it.second })
            val arrived = unpacked.count { (name, uri) -> Manuals.arrive(name, File(uri.path!!)) }
            done += "${manuals.size} ${if (manuals.size == 1) "manual" else "manuals"} added to Manuals." + if (arrived < unpacked.size) " Some couldn't be." else ""
        }

        val items = mutableListOf<Item>()
        withContext(Dispatchers.IO) {
            if (saves.isNotEmpty() || saveFolders.isNotEmpty()) {
                val scan = runCatching { SaveImport.scan(saves, saveFolders) }.getOrNull()
                if (scan == null) left += "Saves" to "Those files couldn't be read."
                scan?.found?.forEach { one -> items += Item(one.name, FileSort.Kind.Save, one.kind.what, one.likely, one.sure).also { it.save = one } }
                scan?.left?.let { left += it }
            }
            for ((name, uri) in states) {
                val scored = Library.games.filter { it.system.states }.map { it to SaveImport.score(name.substringBeforeLast(".state", name) + ".x", it) }.sortedByDescending { it.second }
                val best = scored.filter { it.second >= 0.95f }
                items += Item(name, FileSort.Kind.State, "Save state", scored.map { it.first }, best.singleOrNull()?.first).also { it.uri = uri }
            }
            if (packs.isNotEmpty()) {
                val ids = Library.games.filter { it.system in PackPlan.systems }.associateWith { TexturePacks.gameId(it) }
                for ((name, source, paths) in packs) {
                    val (console, id) = PackPlan.guess(paths) ?: (null to null)
                    val fits = (Library.games + looked.mapNotNull { it.game }).filter { game -> game.system in PackPlan.systems &&
                        (console == null || game.system == console || console == GameSystem.GameCube && game.system == GameSystem.Wii) }
                    val byId = if (id == null) emptyList() else fits.filter { game -> (ids[game] ?: TexturePacks.gameId(game))?.let { it == id || it.take(3) == id } == true }
                    val scored = fits.map { it to SaveImport.score(name, it) }.sortedByDescending { it.second }
                    val sure = byId.singleOrNull() ?: if (byId.isEmpty()) scored.filter { it.second >= 0.95f }.singleOrNull()?.first else null
                    val count = paths.count { path -> console?.let { PackPlan.keeps(path, it) } ?: true }
                    val what = "Texture pack${id?.let { " for $it" } ?: ""}, ${"%,d".format(count)} ${if (count == 1) "file" else "files"}"
                    if (fits.isEmpty()) left += name to "There's no ${console?.label ?: "game"} game in your library for this texture pack. Add the game, then add the pack again."
                    else items += Item(name, FileSort.Kind.TexturePack, what, byId + scored.map { it.first }.filter { it !in byId }, sure).also { it.pack = source }
                }
            }
        }
        return Review(done, looked, items, left, locked)
    }

    /**
     * The games in the list that are already in the library, or in the list before them, under another file: each with the
     * game it is the same as. `consoles` are the ones chosen so far; a later disc goes with its first.
     */
    fun copies(items: List<GameItem>, consoles: Map<GameItem, GameSystem>): Map<GameItem, Game> {
        val index = SameGame.Index(Library.games)
        val found = LinkedHashMap<GameItem, Game>()
        for (item in items) {
            val game = asked(item, consoles[item] ?: continue)
            val same = Library.game(game.id) ?: index.find(game)
            if (same != null) found[item] = same else index.add(game)
        }
        fun set(item: GameItem) = DiscSets.numbered(item.fileName)?.let { Triple(consoles[item], item.uri?.toString()?.substringBeforeLast('/').takeIf { item.staged != null }, it.key) }
        val sets = found.entries.mapNotNull { (item, same) -> set(item)?.let { it to same } }.toMap()
        for (item in items) if (item !in found && (DiscSets.numbered(item.fileName)?.number ?: 0) > 1) sets[set(item)]?.let { found[item] = it }
        return found
    }

    /** The game an item would be, for this console. */
    private fun asked(item: GameItem, console: GameSystem): Game =
        item.game?.let { if (it.system == console) it else Library.moved(it, console) } ?: Library.candidate(item.uri!!, item.fileName, item.size, console)

    /** One game file found inside an unpacked zip: as the main list does it. */
    private fun lookAt(shown: String, uri: Uri, name: String, size: Long, staged: Staged, looked: MutableList<GameItem>, left: MutableList<Pair<String, String>>) {
        val look = Library.look(uri, name, size)
        if (look.games.isEmpty()) {
            val choices = consoles(name)
            if (look.reason != null && choices.size > 1 && look.reason.endsWith("which console it is for."))
                looked += GameItem(shown, null, choices, true).also { it.uri = uri; it.fileName = name; it.size = size; it.staged = staged }
            else if (look.reason != null) left += shown to look.reason
            return
        }
        for (game in look.games) looked += GameItem(shown, game, (listOf(game.system) + consoles(game.fileName)).distinct(), false)
            .also { it.uri = uri; it.fileName = game.fileName; it.size = size; it.staged = staged }
    }

    /**
     * Adds the games the player kept, each for the console chosen for it, and puts each other item in place for the game
     * chosen for it. What was unpacked for kept games moves into Games › Unpacked, a folder for each archive; the rest of
     * what was unpacked is cleared away. Says what went in, and what didn't.
     */
    suspend fun commit(review: Review, consoles: Map<GameItem, GameSystem>, chosen: Map<Item, Game>, counted: (String) -> Unit = {},
                       /** Names the player gave games in the list, kept as a rename would keep them. */ titles: Map<GameItem, String> = emptyMap()): String {
        val lines = mutableListOf<String>()
        // Games: each unpacked folder with a kept game in it moves into Games › Unpacked, and the games point there.
        val kept = review.games.filter { consoles[it] != null }
        val places = mutableMapOf<Staged, File>()
        val moved = withContext(Dispatchers.IO) {
            for (staged in kept.mapNotNull { it.staged }.distinct()) {
                val under = File(staged.dir.parentFile, Places.UNPACKED).apply { mkdirs() }
                val base = Archives.safePath(staged.name.substringBefore(" › ").substringBeforeLast('.').substringAfterLast('/'))?.replace('/', '-') ?: "Archive"
                val target = generateSequence(1) { it + 1 }.map { File(under, if (it == 1) base else "$base $it") }.first { !it.exists() }
                if (staged.dir.renameTo(target)) { places[staged] = target; synchronized(staging) { staging -= staged.dir } }
            }
            kept.mapNotNull { item ->
                val console = consoles[item]!!
                val uri = item.uri ?: return@mapNotNull null
                // A file picked where it is stays there: the app keeps its permission to read it.
                if (uri.scheme != "file") runCatching { KestrelApp.context.contentResolver.takePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION) }
                val staged = item.staged
                val place = staged?.let { places[it] }
                if (staged != null && place == null) return@mapNotNull null
                val at = if (place != null) Uri.fromFile(File(place, File(uri.path!!).relativeTo(staged!!.dir).path)) else uri
                val game = item.game?.let { if (place != null) Library.movedTo(it, at) else it } ?: Library.candidate(at, item.fileName, item.size, console)
                (if (game.system == console) game else Library.moved(game, console)).let { added -> titles[item]?.let { Library.renamed(added, it) } ?: added }
            }
        }
        if (kept.isNotEmpty()) {
            val added = Library.addLooked(moved)
            lines += when {
                moved.size < kept.size -> "Some games couldn't be put in place. There may not be enough space."
                added == 0 -> "Those games are already in your library."
                added == 1 -> "Added 1 game."
                else -> "Added $added games."
            }
        }
        // Saves, states and packs, each for the game chosen for it.
        val saves = chosen.filterKeys { it.save != null }.mapKeys { it.key.save!! }
        if (saves.isNotEmpty()) lines += try {
            val done = SaveImport.commit(saves)
            "Imported ${done.count} ${if (done.count == 1) "save" else "saves"}; the game reads it when it starts." + done.problems.joinToString("") { " $it" }
        } catch (problem: SaveProblem) { problem.message!! }
        for ((item, game) in chosen) {
            val uri = item.uri ?: continue
            var problem: String? = null
            val done = Session.withSaves(game.id) {
                problem = try {
                    KestrelApp.context.contentResolver.openInputStream(uri)!!.use { SaveStates.import(game.id, it) }
                    null
                } catch (e: StateImport.Problem) { e.message } catch (e: Exception) { "That file couldn't be read." }
            }
            lines += if (!done) "${item.name}: close ${game.title} first." else problem?.let { "${item.name}: $it" } ?: "The state is under ${game.title}'s saves."
        }
        for ((item, game) in chosen) {
            val source = item.pack ?: continue
            // A pack for a game added a moment ago: the game as it is in the library now.
            val target = Library.game(game.id) ?: Library.games.firstOrNull { it.fileName == game.fileName && it.system == game.system } ?: game
            lines += try {
                val added = withContext(Dispatchers.IO) {
                    TexturePacks.install(target, source, TexturePacks.gameId(target)) { counted("${item.name}: ${"%,d".format(it)} files in") }
                }
                withContext(Dispatchers.Main) { if (!GameSettings[target].hdTextures) GameSettings.change(target) { copy(hdTextures = true) } }
                "Texture pack for ${target.title}: ${"%,d".format(added.files)} files, HD textures on."
            } catch (problem: PackPlan.Problem) { "${item.name}: ${problem.message}" }
            catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (e: Exception) { "${item.name} couldn't be copied. There may not be enough space." }
        }
        // Games left out of a folder that was kept: their files go, so that they don't come back by themselves.
        withContext(Dispatchers.IO) {
            for (item in review.games) {
                if (consoles[item] != null) continue
                val staged = item.staged ?: continue
                val place = places[staged] ?: continue
                File(place, File(item.uri!!.path!!).relativeTo(staged.dir).path).delete()
            }
            discardUnpacked()
        }
        return lines.joinToString(" ")
    }

    /** Clears away what was unpacked and not put in place. */
    private fun discardUnpacked() {
        val all = synchronized(staging) { staging.toList().also { staging.clear() } }
        all.forEach { it.deleteRecursively() }
    }

    /** Hidden folders left by an earlier visit the app didn't finish. */
    private fun clearOld() {
        Storage.allRoots().forEach { root -> File(root, Places.GAMES).listFiles { file -> file.isDirectory && file.name.startsWith(".unpacking-") }?.forEach { it.deleteRecursively() } }
    }

    fun discard() {
        SaveImport.discard()
        discardUnpacked()
    }
}
