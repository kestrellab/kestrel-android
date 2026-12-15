package com.samgoldsteinm.kestrellab.library

import android.content.Context
import android.net.Uri
import android.os.Environment
import android.os.storage.StorageManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.samgoldsteinm.kestrellab.KestrelApp
import com.samgoldsteinm.kestrellab.sync.Drive
import com.samgoldsteinm.kestrellab.sync.Share
import java.io.File
import java.io.IOException
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Kestrel Lab's folder, which the player can see: `Android/media/<package>` on this device and on each SD card or other
 * volume Android offers the app. It needs no permission, the Files app and a computer over USB show it, emulators read it
 * with plain paths, and Android deletes it when the app is uninstalled, as it does the private folders.
 *
 * In it: the games Kestrel Lab keeps itself (`Games/`, `Drive/`), on the volume chosen for them, and on this device the
 * player's system files, HD texture packs, manuals and save backups ([folder]). Saves, save states and the emulators' own
 * folders stay private: emulators write to them all the time and link into them, which a shared folder can't hold.
 * Games in the player's own folders are read where they are and never come here. See Places for the layout.
 *
 * Before, the games were in `Android/data/<package>/files`, which Android 11 and later hide, and the rest in the app's
 * private folder; [begin] brings them across once (FolderMove).
 *
 * A card that is taken out takes its games with it until it is back.
 */
object Storage {
    private val context get() = KestrelApp.context
    private val prefs by lazy { context.getSharedPreferences("settings", Context.MODE_PRIVATE) }
    private val pkg get() = context.packageName

    /** The chosen volume's folder, "" for this device; and what Android called it then ("SD card"). A card chosen before the folder moved is its new folder. */
    var saved by mutableStateOf(runCatching { prefs.getString(KEY, null) }.getOrNull().orEmpty().let { old ->
        Places.visible(old, KestrelApp.context.packageName).also { if (it != old) prefs.edit().putString(KEY, it).apply() }
    })
        private set
    var savedName by mutableStateOf(runCatching { prefs.getString(KEY_NAME, null) }.getOrNull().orEmpty())
        private set

    class Volume(val path: String, val dir: File, val name: String, val free: Long, val total: Long) {
        val device get() = path.isEmpty()
    }

    /** Kestrel Lab's folder on this device, which the player can see. */
    val primary: File get() = runCatching { context.externalMediaDirs.firstOrNull() }.getOrNull()
        ?: File(Environment.getExternalStorageDirectory(), "Android/media/$pkg")

    /** Where the games were before: the app's hidden folder on this device. */
    private val hidden: File get() = context.getExternalFilesDir(null) ?: context.filesDir

    private fun mounted(dir: File) = runCatching { Environment.getExternalStorageState(dir) == Environment.MEDIA_MOUNTED }.getOrDefault(false)

    /** Kestrel Lab's folders on the other volumes that are there now. */
    private fun others(): List<File> = runCatching { context.externalMediaDirs.drop(1) }.getOrDefault(emptyList()).filterNotNull().filter(::mounted)

    /** The hidden folders the games were in, on every volume that is there now, this device's first. */
    private fun hiddenRoots(): List<File> = listOf(hidden) +
        runCatching { context.getExternalFilesDirs(null).drop(1) }.getOrDefault(emptyList()).filterNotNull().filter(::mounted)

    /** Every folder of the app's own that is there now, this device's first. */
    fun roots(): List<File> = listOf(primary) + others()

    /** The same, and the hidden ones a game may still be in until it is brought across. */
    fun allRoots(): List<File> = roots() + hiddenRoots()

    // ---- What the player can see ------------------------------------------------------------------------------------

    /** The folders on this device the player may want to look in or fill by hand, by their name in Kestrel Lab's folder. */
    enum class Kind(val folder: String, val about: String) {
        System("System", "BIOS, firmware and keys from your own consoles. A file put here by hand is used if its name is the one in Settings, System files"),
        TexturePacks("Texture Packs", "HD texture packs, in a folder for each console and in it one for each game"),
        Manuals("Manuals", "Manuals you added, and those found online in Downloaded"),
        SaveBackups("Save Backups", "Your save backups, as zips: copy them to keep them safe"),
    }

    /** Folders already brought into the visible folder. Read once; changed only by the move. */
    @Volatile private var visible: Set<String>? = null

    private fun visibleNow(): Set<String> = visible ?: (prefs.getStringSet(KEY_VISIBLE, null)?.toSet() ?: emptySet()).also { visible = it }

    /**
     * Where one of the player's folders is: in Kestrel Lab's folder once it has been brought there, and until then in the
     * private one it was always in, which the app goes on using meanwhile. One that was never made moves at once.
     */
    fun folder(kind: Kind): File {
        val old = File(context.filesDir, kind.folder)
        if (kind.folder !in visibleNow()) {
            if (old.exists()) return old
            markVisible(kind)
        }
        return File(primary, kind.folder)
    }

    @Synchronized private fun markVisible(kind: Kind) {
        val next = visibleNow() + kind.folder
        visible = next
        prefs.edit().putStringSet(KEY_VISIBLE, next).apply()
    }

    /** Kestrel Lab's folder on a volume as a file manager shows it: "SD card › Android › media › <package>". */
    fun shown(volume: Volume): String = Places.shown(if (volume.device) "Internal storage" else volume.name, pkg)

    /** The places to choose from, with their free space. Off the main thread. */
    fun volumes(): List<Volume> {
        val manager = context.getSystemService(StorageManager::class.java)
        return listOf(Volume("", primary, "This device", primary.usableSpace, primary.totalSpace)) + others().map { dir ->
            val name = runCatching { manager?.getStorageVolume(dir)?.getDescription(context) }.getOrNull()?.takeIf { it.isNotBlank() } ?: "Removable storage"
            Volume(dir.path, dir, name, dir.usableSpace, dir.totalSpace)
        }
    }

    fun choose(volume: Volume) {
        saved = volume.path
        savedName = if (volume.device) "" else volume.name
        prefs.edit().putString(KEY, saved).putString(KEY_NAME, savedName).apply()
    }

    fun chosen(): Places.Chosen = Places.chosen(saved, others().map { it.path })

    /** Where new game files go, or null when the card chosen for them isn't there. Nothing falls back to this device by itself. */
    fun gamesRoot(): File? = when (val chosen = chosen()) {
        Places.Chosen.Device -> primary
        is Places.Chosen.Volume -> File(chosen.path)
        is Places.Chosen.Missing -> null
    }

    val cardName: String get() = savedName.ifEmpty { "SD card" }
    val missingWords: String get() = "The $cardName chosen for games isn't in this device. Put it back, or choose This device in Settings, Data, Storage."

    class CardMissing(message: String) : IOException(message)

    fun gamesRootOrThrow(): File = gamesRoot() ?: throw CardMissing(missingWords)

    /** A file of the app's own, by its path below the app's folder, on whichever volume it is now. */
    fun find(relative: String): File? = allRoots().map { File(it, relative) }.firstOrNull { it.exists() }

    /** The same, on every volume that has it. */
    fun everywhere(relative: String): List<File> = allRoots().map { File(it, relative) }.filter { it.exists() }

    /**
     * Files in the Games folders that may be games put there by hand: not being written, not hidden, and not the copies
     * old iPhone games are played from (straight in `Games/`, named as the game's own file). Off the main thread.
     */
    fun ownGames(copies: Set<String>): List<File> = allRoots().flatMap { root ->
        val games = File(root, Places.GAMES)
        filesUnder(games).filter { file ->
            val relative = file.relativeTo(root).invariantSeparatorsPath
            Places.moves(relative) && !(file.parentFile == games && file.name in copies)
        }
    }

    /**
     * Before a game starts: null, or why it can't. A game the app keeps itself whose card isn't there says so. One whose
     * record a stopped move left behind is pointed to where its file is now.
     */
    fun missing(game: Game): String? {
        bringing?.let { return "Kestrel Lab is moving its files into the folder you can see ($it). Games can start once that's done." }
        if (!game.isCopy) return null
        val path = Uri.parse(game.uri).path ?: return null
        if (File(path).exists()) return null
        val relative = Places.relative(path, pkg) ?: return null
        find(relative)?.let { Library.relocate(game.id, it); return null }
        if (!Places.onMissingVolume(path, pkg, roots().map { it.path })) return null
        val name = if (saved.isNotEmpty() && path.startsWith("$saved/")) cardName else "SD card or other storage"
        return "${game.title} is on the $name, which isn't in this device now. Put it back to play it."
    }

    // ---- Bringing the old folders across ---------------------------------------------------------------------------

    /** What is being brought into the visible folder, in words for the player; null when nothing is. Games wait for it. */
    var bringing by mutableStateOf<String?>(null)
        private set
    var brought by mutableStateOf(0f)
        private set
    /** What couldn't be brought across yet, and why (no room). It stays where it was and is used there. */
    var stuck by mutableStateOf<String?>(null)
        private set
    private var bringJob: Job? = null
    /** From the start until the move has looked at everything: the library doesn't look for games put in by hand meanwhile. */
    @Volatile var settling = false
        private set

    /** The hidden folder a volume's visible one replaces, paired with it. */
    private fun pairs(): List<Pair<File, File>> = hiddenRoots().mapNotNull { old ->
        val new = File(Places.visible(old.path, pkg))
        if (new.path == old.path) null else old to new
    }

    private fun gamesLeft(): List<Triple<File, String, File>> = pairs().flatMap { (old, new) ->
        listOf(Places.GAMES, Places.DRIVE).flatMap { filesUnder(File(old, it)) }
            .map { Triple(it, it.relativeTo(old).invariantSeparatorsPath, new) }.filter { Places.moves(it.second) }
    }

    /**
     * At the start of the main process: makes Kestrel Lab's folders (each with a .nomedia, so texture packs and manuals
     * stay out of the gallery) and brings across, off the main thread, whatever is still in the old places. Called again,
     * it carries on; a move that was stopped carries on by itself at the next start.
     */
    fun begin() {
        if (bringJob?.isActive == true) return
        settling = true
        bringJob = KestrelApp.scope.launch {
          try {
            val left = withContext(Dispatchers.IO) {
                runCatching { roots().forEach { root -> root.mkdirs(); File(root, ".nomedia").let { if (!it.exists()) it.createNewFile() } } }
                Kind.entries.any { File(context.filesDir, it.folder).exists() } || gamesLeft().isNotEmpty()
            }
            if (!left) { stuck = null; return@launch }
            while (!Library.loaded) delay(100)
            // Not while files come from the iPhone or Google Drive, or games are being moved: they write into these folders.
            while (Drive.status != null || Share.moving || Share.status != null || job?.isActive == true) delay(1000)
            bringing = "Getting ready"
            brought = 0f
            stuck = try {
                bringAll()
            } catch (stopped: CancellationException) {
                throw stopped
            } catch (error: Exception) {
                "Kestrel Lab couldn't finish moving its files into the folder you can see (${error.message ?: error.javaClass.simpleName}). " +
                    "Nothing was lost: what wasn't moved is used where it was. It tries again next time it starts."
            } finally {
                bringing = null
            }
          } finally {
            settling = false
            // Then games put into the Games folders by hand are looked for.
            KestrelApp.scope.launch { while (!Library.loaded) delay(100); Library.scanOwn() }
          }
        }
    }

    /** Brings everything across that can be; what couldn't, in words, or null. */
    private suspend fun bringAll(): String? {
        val active = currentCoroutineContext()
        val check = { active.ensureActive() }
        val problems = mutableListOf<String>()
        for (kind in Kind.entries) {
            val old = File(context.filesDir, kind.folder)
            val new = File(primary, kind.folder)
            if (kind.folder !in visibleNow()) {
                if (kind == Kind.System) withContext(Dispatchers.IO) { keepN64(old) }
                val copied = withContext(Dispatchers.IO) {
                    FolderMove.copyAll(old, new, { primary.usableSpace }, { done, total ->
                        bringing = "${kind.folder}: ${Places.size(done)} of ${Places.size(total)}"
                        brought = done.toFloat() / total.coerceAtLeast(1)
                    }, check)
                }
                when (copied) {
                    FolderMove.Copied.Done -> markVisible(kind)
                    is FolderMove.Copied.NoRoom -> { problems += "${kind.folder} needs ${Places.size(copied.needed)} free on this device to move, and ${Places.size(copied.free)} is"; continue }
                    FolderMove.Copied.Busy -> { problems += "${kind.folder} kept changing while it was copied"; continue }
                }
                if (kind == Kind.Manuals) Manuals.folderMoved(old, new)
                if (kind == Kind.System) SystemFiles.arrived()
            }
            if (old.exists()) {
                bringing = "Tidying the old ${kind.folder} folder"
                val left = withContext(Dispatchers.IO) { FolderMove.finish(old, new, { from, to -> Share.fileMoved(from, to) }, check) }
                if (left > 0) problems += "$left ${if (left == 1) "file" else "files"} of the old ${kind.folder} folder couldn't be deleted"
            }
        }
        // The games, each on the volume it is on: renamed, or copied and checked, the library pointed to the copy, and only
        // then the original deleted (as a move between volumes does).
        val games = withContext(Dispatchers.IO) { gamesLeft() }
        val needed = games.sumOf { it.first.length() }.coerceAtLeast(1)
        var done = 0L
        var skipped = 0
        games.forEachIndexed { index, (from, relative, root) ->
            check()
            val game = Library.games.firstOrNull { it.isCopy && Uri.parse(it.uri).path == from.path }
            bringing = "Games: ${index + 1} of ${games.size}, ${game?.title ?: from.name}"
            val length = from.length()
            try {
                withContext(Dispatchers.IO) {
                    if (!Places.enoughRoom(length, root.apply { mkdirs() }.usableSpace) && !sameDisk(from, root)) throw IOException("no room")
                    one(from, relative, root, game) { done += it; brought = done.toFloat() / needed }
                }
            } catch (stopped: CancellationException) {
                throw stopped
            } catch (error: IOException) {
                skipped++
                done += length
            }
        }
        withContext(Dispatchers.IO) { pairs().forEach { (old, _) -> listOf(Places.GAMES, Places.DRIVE).forEach { emptyFolders(File(old, it)) } } }
        if (games.isNotEmpty()) Drive.recount()
        if (skipped > 0) problems += "$skipped ${if (skipped == 1) "game file" else "game files"} couldn't be moved yet (no room, or a file that couldn't be written)"
        return if (problems.isEmpty()) null else problems.joinToString("; ") + ". They stay where they were and are used there; Kestrel Lab tries again each time it starts."
    }

    /** Both on this device's own storage, where a rename may do on Android 10. */
    private fun sameDisk(from: File, root: File) = android.os.Build.VERSION.SDK_INT < 30 && from.path.startsWith("/storage/emulated/") && root.path.startsWith("/storage/emulated/")

    /**
     * Nintendo 64's emulator kept its caches and the link to its texture packs in the system folder. A shared folder can't
     * hold a link, so it has a private one of its own (EngineFiles); what it kept is moved there, not to the visible folder.
     */
    private fun keepN64(system: File) {
        val old = File(system, "Mupen64plus")
        if (!old.exists() && !java.nio.file.Files.isSymbolicLink(old.toPath())) return
        val new = File(context.filesDir, "Engines/N64/Mupen64plus")
        if (!new.exists()) { new.parentFile?.mkdirs(); if (old.renameTo(new)) return }
        // Already there: only its caches and the link were left, which it makes again. The link itself goes, never what it points to.
        FolderMove.deleteTree(old)
    }

    // ---- What uses the space ---------------------------------------------------------------------------------------

    class Use(val title: String, val detail: String, val bytes: Long)

    class Usage(val rows: List<Use>, val total: Long,
                /** Games and downloads that aren't where new ones go: what Move would take there. */
                val elsewhere: Long, val elsewhereFiles: Int)

    /** Bytes under a folder, without following links (texture packs are linked into the emulators' folders). */
    fun sizeOf(dir: File): Long {
        if (!dir.exists()) return 0
        var total = 0L
        runCatching {
            Files.walkFileTree(dir.toPath(), object : SimpleFileVisitor<Path>() {
                override fun visitFile(file: Path, attributes: BasicFileAttributes): FileVisitResult {
                    if (attributes.isRegularFile) total += attributes.size()
                    return FileVisitResult.CONTINUE
                }
                override fun visitFileFailed(file: Path, error: IOException) = FileVisitResult.CONTINUE
            })
        }
        return total
    }

    /** Every file under a folder, without following links. */
    private fun filesUnder(dir: File): List<File> {
        if (!dir.isDirectory) return emptyList()
        val found = mutableListOf<File>()
        runCatching {
            Files.walkFileTree(dir.toPath(), object : SimpleFileVisitor<Path>() {
                override fun visitFile(file: Path, attributes: BasicFileAttributes): FileVisitResult {
                    if (attributes.isRegularFile) found += file.toFile()
                    return FileVisitResult.CONTINUE
                }
                override fun visitFileFailed(file: Path, error: IOException) = FileVisitResult.CONTINUE
            })
        }
        return found
    }

    /** What Kestrel Lab keeps, by kind. Off the main thread: it reads through every folder. */
    fun usage(): Usage {
        val files = context.filesDir
        val volumes = volumes()
        val hidden = hiddenRoots().map { Volume("", it, if (it == this.hidden) "This device" else "Removable storage", 0, 0) }
        val target = gamesRoot()?.canonicalPath
        val byKind = HashMap<Places.Kind, Long>()
        val whereKind = HashMap<Places.Kind, MutableMap<String, Long>>()
        var elsewhere = 0L
        var elsewhereFiles = 0
        var games = 0L
        for (volume in volumes + hidden) for (folder in listOf(Places.GAMES, Places.DRIVE)) for (file in filesUnder(File(volume.dir, folder))) {
            val relative = file.relativeTo(volume.dir).invariantSeparatorsPath
            val kind = Places.kind(relative)
            val length = file.length()
            games += length
            byKind[kind] = (byKind[kind] ?: 0) + length
            whereKind.getOrPut(kind) { linkedMapOf() }.merge(volume.name, length) { a, b -> a + b }
            if (Places.moves(relative) && volume.dir.canonicalPath != target) { elsewhere += length; elsewhereFiles++ }
        }
        fun where(kind: Places.Kind): String {
            val places = whereKind[kind].orEmpty().filterValues { it > 0 }
            return if (places.size < 2 && (places.keys.firstOrNull() ?: "This device") == "This device") ""
                else places.entries.joinToString(", ") { "${Places.size(it.value)} on ${if (it.key == "This device") "this device" else "the " + it.key}" }
        }
        fun detail(words: String, kind: Places.Kind) = listOf(words, where(kind)).filter { it.isNotEmpty() }.joinToString(". ")

        val rows = mutableListOf<Use>()
        rows += Use("Games from your iPhone", detail("Sent over Wi-Fi or downloaded from Google Drive", Places.Kind.Received), byKind[Places.Kind.Received] ?: 0)
        (byKind[Places.Kind.Downloading] ?: 0).takeIf { it > 0 }?.let {
            rows += Use("Google Drive downloads under way", detail("They carry on where they stopped", Places.Kind.Downloading), it)
        }
        rows += Use("Old iPhone games' copies", detail("Copied where their emulator reads them, the first time each is played", Places.Kind.OldIphone), byKind[Places.Kind.OldIphone] ?: 0)
        val iphone = com.samgoldsteinm.kestrellab.emulation.OldIphone.folder
        val iphoneSaves = sizeOf(File(iphone, "Saves")) + listOf("Options.txt", "Log.txt").sumOf { File(iphone, it).length() }
        rows += Use("Old iPhone games' saves", "Kept on this device, where their emulator looks", iphoneSaves)
        val wifi = sizeOf(File(this.hidden, "Wi-Fi Sync"))
        rows += Use("Wi-Fi sync folder", "Files on their way between this device and your iPhone", wifi)
        rows += Use("Save states", "", sizeOf(File(files, "States")))
        rows += Use("Saves", "In-game saves, and the data some consoles keep for each game", sizeOf(File(files, "Saves")))
        val engines = File(files, "Engines")
        val known = listOf("Vita3K" to ("PlayStation Vita emulator" to "Installed games, firmware and fonts"), "Cemu" to ("Wii U emulator" to "Its keys, system files and saves"),
            "dolphin-emu" to ("GameCube and Wii emulator" to "Its settings and shaders"), "PPSSPP" to ("PSP emulator" to "Its fonts, settings and shaders"),
            "bluemsx" to ("MSX emulator" to "Its machines"))
        val emulators = known.map { (folder, words) -> Use(words.first, words.second, sizeOf(File(engines, folder))) }
        val restOfEngines = (sizeOf(engines) - emulators.sumOf { it.bytes }).coerceAtLeast(0)
        rows += (emulators + Use("Other emulators' data", "PlayStation 2 and others", restOfEngines)).sortedByDescending { it.bytes }
        rows += Use("System files", "BIOS, firmware and keys from your own consoles", sizeOf(folder(Kind.System)))
        rows += Use("HD texture packs", "", sizeOf(folder(Kind.TexturePacks)))
        rows += Use("Save backups", "", sizeOf(folder(Kind.SaveBackups)))
        rows += Use("Manuals", "", sizeOf(folder(Kind.Manuals)))
        rows += Use("Covers", "", sizeOf(File(files, "covers")))
        rows += Use("Menu music", "", sizeOf(File(files, "Menu Music")))
        val counted = rows.sumOf { it.bytes }
        // Settings, the library's list, the cache and what isn't named above. Android counts all of it as the app's data.
        val everything = sizeOf(context.dataDir) + (volumes + hidden).sumOf { sizeOf(it.dir) } + runCatching { sizeOf(context.externalCacheDir!!) }.getOrDefault(0)
        rows += Use("The rest", "The library's list, settings, the cache and smaller files", (everything - counted).coerceAtLeast(0))
        return Usage(rows, maxOf(everything, counted), elsewhere, elsewhereFiles)
    }

    // ---- Moving them ------------------------------------------------------------------------------------------------

    /** What a move is doing, for the player: null when none is running. */
    var moving by mutableStateOf<String?>(null)
        private set
    var moved by mutableStateOf(0f)
        private set
    /** How the last move ended. */
    var report by mutableStateOf<String?>(null)
        private set
    private var job: Job? = null

    fun stop() { job?.cancel() }

    /**
     * Moves the games Kestrel Lab keeps itself to where new ones go, one file at a time: copied beside its place, checked,
     * put in place, the library's record and the iPhone sharing's records pointed there, and only then the original
     * deleted. Stopped at any moment, every game is in one place or the other and the library points to one that is whole;
     * moving again carries on (Places.place finds a copy that was already made).
     */
    /** `only`: the chosen games' groups, from [movable]; null moves them all. */
    fun move(only: Set<String>? = null) {
        if (job?.isActive == true || bringing != null || only?.isEmpty() == true) return
        report = null
        job = KestrelApp.scope.launch {
            moving = "Getting ready"
            moved = 0f
            report = try {
                moveAll(only)
            } catch (stopped: CancellationException) {
                "Stopped. What was moved is there, and the rest is where it was. Move again to carry on."
            } catch (missing: CardMissing) {
                missing.message
            } catch (error: IOException) {
                "That stopped part of the way: ${error.message ?: "a file couldn't be written"}. Nothing was lost; move again to carry on."
            } finally {
                moving = null
            }
        }
    }

    /** A game, or file, that can be moved: its files, which go together. */
    class Movable(val group: String, val title: String, val bytes: Long, val files: Int)

    /** Every game the app keeps itself that isn't where new ones go, largest first. Off the main thread; empty when the place is missing. */
    fun movable(): List<Movable> {
        val target = gamesRoot() ?: return emptyList()
        val items = pending(target)
        return items.groupBy { Places.group(it.second) }.map { (group, files) ->
            val title = files.firstNotNullOfOrNull { (file, _) -> Library.games.firstOrNull { it.isCopy && Uri.parse(it.uri).path == file.path }?.title }
                ?: Places.groupTitle(group)
            Movable(group, title, files.sumOf { it.first.length() }, files.size)
        }.sortedByDescending { it.bytes }
    }

    /** The files a move takes, each with its path below the app's folder. */
    private fun pending(target: File): List<Pair<File, String>> {
        val there = target.canonicalPath
        return allRoots().filter { it.canonicalPath != there }.flatMap { root ->
            listOf(Places.GAMES, Places.DRIVE).flatMap { folder -> filesUnder(File(root, folder)) }
                .map { it to it.relativeTo(root).invariantSeparatorsPath }.filter { Places.moves(it.second) }
        }
    }

    private suspend fun moveAll(only: Set<String>? = null): String {
        while (!Library.loaded) delay(50)
        if (Drive.status != null || Share.moving || Share.status != null) return "Wait until Google Drive or the iPhone has finished, then move them."
        val target = gamesRootOrThrow()
        val name = if (saved.isEmpty()) "this device" else "the $cardName"
        val (items, needed) = withContext(Dispatchers.IO) {
            val items = pending(target).filter { only == null || Places.group(it.second) in only }
            items to items.sumOf { it.first.length() }
        }
        if (items.isEmpty()) return "Everything is on $name already."
        if (!Places.enoughRoom(needed, withContext(Dispatchers.IO) { target.usableSpace }))
            return "That needs ${Places.size(needed)}, and $name has ${Places.size(target.usableSpace)} free. Make room there first."
        var done = 0L
        items.forEachIndexed { index, (from, relative) ->
            currentCoroutineContext().ensureActive()
            val game = Library.games.firstOrNull { it.isCopy && Uri.parse(it.uri).path == from.path }
            val label = game?.title ?: from.name
            moving = "Moving ${index + 1} of ${items.size}: $label"
            withContext(Dispatchers.IO) { one(from, relative, target, game) { done += it; moved = done.toFloat() / needed.coerceAtLeast(1) } }
        }
        withContext(Dispatchers.IO) {
            allRoots().filter { it.canonicalPath != target.canonicalPath }.forEach { root -> listOf(Places.GAMES, Places.DRIVE).forEach { emptyFolders(File(root, it)) } }
        }
        Drive.recount()
        return "Moved ${items.size} ${if (items.size == 1) "file" else "files"} (${Places.size(needed)}) to $name."
    }

    private suspend fun one(from: File, relative: String, target: File, game: Game?, progress: (Long) -> Unit) {
        val (name, step) = Places.place(relative, { File(target, it).exists() }, { same(from, File(target, it)) })
        val to = File(target, name)
        // On the same disk (a game's old hidden folder and Kestrel Lab's folder, on Android 10) a rename is enough.
        if (step == Places.Step.Copy && to.parentFile?.let { it.isDirectory || it.mkdirs() } == true && from.renameTo(to)) {
            progress(to.length())
            if (game != null) Library.moved(game.id, to)
            Share.fileMoved(from, to)
            return
        }
        if (step == Places.Step.Copy) {
            to.parentFile?.mkdirs()
            val part = File(to.path + ".part")
            try {
                from.inputStream().use { input ->
                    part.outputStream().use { output ->
                        val buffer = ByteArray(1 shl 18)
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val read = input.read(buffer)
                            if (read < 0) break
                            output.write(buffer, 0, read)
                            progress(read.toLong())
                        }
                        output.fd.sync()
                    }
                }
                if (part.length() != from.length()) throw IOException("${from.name} didn't copy whole")
                if (!part.renameTo(to)) throw IOException("${to.name} couldn't be put in its place")
            } finally {
                part.delete()
            }
            to.setLastModified(from.lastModified())
        } else progress(from.length())
        // The records point to the new copy before the old one goes. Games keep their ids, so saves, states, covers and play time stay theirs.
        if (game != null) Library.moved(game.id, to)
        Share.fileMoved(from, to)
        if (!from.delete()) throw IOException("${from.name} couldn't be deleted from where it was")
    }

    /** Whether two files hold the same bytes: a copy a stopped move made, or another file that only has the same name. */
    private fun same(one: File, other: File): Boolean {
        if (!one.isFile || !other.isFile || one.length() != other.length()) return false
        fun fill(input: java.io.InputStream, buffer: ByteArray): Int {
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

    private fun emptyFolders(dir: File) {
        dir.listFiles()?.filter { it.isDirectory }?.forEach(::emptyFolders)
        if (dir.isDirectory && dir.list().isNullOrEmpty()) dir.delete()
    }

    private const val KEY = "storage.games"
    private const val KEY_VISIBLE = "storage.visible"
    private const val KEY_NAME = "storage.gamesName"
}
