package com.samgoldsteinm.kestrellab.library

import android.content.Context
import android.net.ConnectivityManager
import android.net.Uri
import android.provider.OpenableColumns
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import com.samgoldsteinm.kestrellab.App
import com.samgoldsteinm.kestrellab.KestrelApp
import com.samgoldsteinm.kestrellab.Prefs
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** A manual: a PDF, a CBZ of scanned pages, or one picture. Where it is, and what its file is called. */
@Serializable
data class Manual(val uri: String, val name: String, val size: Long = 0) {
    val extension: String get() = name.substringAfterLast('.', "").lowercase()
    /** Fetched from ScreenScraper, so it can be fetched again. */
    val downloaded: Boolean get() = uri.startsWith("file:") && "/Manuals/Downloaded/" in uri
}

@Serializable
private data class ManualData(
    /** The manual each game was given, by the player or by a search. Others are matched by name. */
    val chosen: Map<String, String> = emptyMap(),
    /** Manuals in the player's own games folders. They stay there. */
    val found: List<Manual> = emptyList(),
    /** When ScreenScraper last said it has none for a game. */
    val none: Map<String, Long> = emptyMap(),
)

/**
 * The games' manuals. Those in the games folders are read where they are; those added one by one are copied into the
 * app's own folder, and those fetched from ScreenScraper go in `Downloaded` inside it. One belongs to the game its name
 * matches, as covers do ("Star Kestrel (USA) - Manual.pdf" goes with Star Kestrel), unless the player chose another.
 */
object Manuals {
    private val json = Json { ignoreUnknownKeys = true }
    private val folder get() = Storage.folder(Storage.Kind.Manuals).apply { mkdirs() }
    private val fetched get() = File(folder, "Downloaded").apply { mkdirs() }
    private val file get() = File(KestrelApp.context.filesDir, "manuals.json")
    private val pages by lazy { KestrelApp.context.getSharedPreferences("manualPages", Context.MODE_PRIVATE) }
    private val writing = Mutex()

    private var data by mutableStateOf(ManualData())
    private var own by mutableStateOf<List<Manual>>(emptyList())
    private var byKey by mutableStateOf<Map<String, Manual>>(emptyMap())
    /** Games whose manual is being looked for online. */
    private val working = mutableStateMapOf<String, Boolean>()
    fun searching(id: String) = id in working

    var files by mutableStateOf<List<Manual>>(emptyList())
        private set
    val downloadedBytes: Long get() = own.filter { it.downloaded }.sumOf { it.size }

    suspend fun load() {
        data = withContext(Dispatchers.IO) { runCatching { json.decodeFromString<ManualData>(file.readText()) }.getOrDefault(ManualData()) }
        refresh()
    }

    /** The app's own manuals were brought to another folder (Storage): the choices made for games follow them. */
    suspend fun folderMoved(from: File, to: File) = withContext(Dispatchers.Main) {
        val old = Uri.fromFile(from).toString() + "/"
        val new = Uri.fromFile(to).toString() + "/"
        val chosen = data.chosen.mapValues { (_, uri) -> if (uri.startsWith(old)) new + uri.removePrefix(old) else uri }
        if (chosen != data.chosen) change(data.copy(chosen = chosen))
        refresh()
    }

    private suspend fun refresh() {
        own = withContext(Dispatchers.IO) {
            (folder.listFiles().orEmpty().toList() + fetched.listFiles().orEmpty())
                .filter { it.isFile && it.extension.lowercase() in ENDINGS }.sortedBy { it.name }
                .map { Manual(Uri.fromFile(it).toString(), it.name, it.length()) }
        }
        sort()
    }

    private suspend fun sort() {
        val all = own + data.found
        val keyed = withContext(Dispatchers.Default) {
            // A PDF is taken before a picture of the same name.
            all.sortedBy { it.extension != "pdf" }.map { keyOf(it.name) to it }.filter { it.first.length >= 3 }.reversed().toMap()
        }
        files = all
        byKey = keyed
    }

    private fun change(next: ManualData) {
        data = next
        KestrelApp.scope.launch {
            writing.withLock {
                val latest = data
                withContext(Dispatchers.IO) {
                    val part = File(file.path + ".part")
                    part.writeText(json.encodeToString(ManualData.serializer(), latest))
                    if (!part.renameTo(file)) part.copyTo(file, overwrite = true)
                }
            }
        }
    }

    // ---- Which manual is whose ------------------------------------------------------------------------------------

    fun of(game: Game): Manual? = data.chosen[game.id]?.let { uri -> files.firstOrNull { it.uri == uri } }
        ?: Art.key(game.originalName).let { byKey[it] } ?: Art.key(game.title).let { byKey[it] }

    /** Whether it was chosen rather than found by its name. */
    fun chosen(game: Game) = data.chosen[game.id]?.let { uri -> files.any { it.uri == uri } } == true

    fun choose(game: Game, manual: Manual) = change(data.copy(chosen = data.chosen + (game.id to manual.uri), none = data.none - game.id))
    fun forget(game: Game) = change(data.copy(chosen = data.chosen - game.id))

    private val PDF = setOf("pdf")
    private val BOOKS = setOf("cbz")
    val PICTURES = setOf("png", "jpg", "jpeg", "webp", "heic")
    private val ENDINGS = PDF + BOOKS + PICTURES
    private val WORDS = listOf("manual", "manuel", "booklet", "instructions", "handbuch", "manuale")
    private val ASIDE = listOf(
        Regex("""\b(?:instruction\s+booklet|instruction\s+manual|manual|manuel|manuale|booklet|instructions?|handbuch)\b""", RegexOption.IGNORE_CASE),
        Regex("""\b(?:usa|us|europe|eur|eu|japan|jpn|jp|uk|pal|ntsc(?:-[uj])?|world|en|eng|english)\b""", RegexOption.IGNORE_CASE),
        Regex("""\b(?:rev|v)\s*\d+(?:\.\d+)*\b""", RegexOption.IGNORE_CASE))

    /** Whether a file beside the games is a manual. A picture only is one when its name says so: covers and screenshots aren't. */
    fun isManual(name: String): Boolean {
        val plain = name.lowercase()
        val ending = plain.substringAfterLast('.', "")
        return ending in PDF || ending in BOOKS || (ending in PICTURES && !plain.endsWith(".p8.png") && WORDS.any { it in plain })
    }

    /** A manual's name as covers' are compared, without "manual", regions and versions. */
    internal fun keyOf(name: String): String {
        val stem = name.substringBeforeLast('.').replace('_', ' ')
        return Art.key(ASIDE.fold(stem) { text, aside -> text.replace(aside, " ") }).takeIf { it.length >= 3 } ?: Art.key(stem)
    }

    /** 1 for the same name, near 1 when one holds the other, else how few letters differ. */
    internal fun likeness(a: String, b: String): Float {
        if (a == b) return 1f
        val (short, long) = if (a.length <= b.length) a to b else b to a
        if (short.isEmpty()) return 0f
        val ratio = short.length.toFloat() / long.length
        if (short.length >= 4 && short in long) return 0.7f + 0.25f * ratio
        if (ratio < 0.6f) return 0f
        var last = IntArray(long.length + 1) { it }
        for (i in 1..short.length) {
            val line = IntArray(long.length + 1)
            line[0] = i
            for (j in 1..long.length) line[j] = minOf(last[j - 1] + (if (short[i - 1] == long[j - 1]) 0 else 1), line[j - 1] + 1, last[j] + 1)
            last = line
        }
        return 1 - last[long.length].toFloat() / long.length
    }

    /** The game a file's name clearly means; null when none does, or two do. */
    private fun gameFor(name: String): Game? {
        val wanted = keyOf(name)
        if (wanted.length < 3) return null
        val likely = Library.games.map { it to maxOf(likeness(wanted, Art.key(it.title)), likeness(wanted, Art.key(it.originalName))) }.sortedByDescending { it.second }
        val (game, best) = likely.firstOrNull() ?: return null
        val next = likely.getOrNull(1)?.second ?: 0f
        return game.takeIf { best >= 0.98f && next < 0.98f || best >= 0.85f && best - next >= 0.1f }
    }

    /** The manuals there are, the likeliest for this game first. */
    fun suggestions(game: Game): List<Manual> {
        val keys = listOf(Art.key(game.title), Art.key(game.originalName))
        return files.map { manual -> manual to keyOf(manual.name).let { key -> keys.maxOf { likeness(key, it) } } }
            .sortedWith(compareByDescending<Pair<Manual, Float>> { it.second }.thenBy { it.first.name }).map { it.first }
    }

    // ---- Adding ---------------------------------------------------------------------------------------------------

    /** What a look through these games folders found. They replace what was found in the same folders before. */
    fun found(folders: List<String>, manuals: List<Manual>) {
        val next = data.found.filter { old -> folders.none { old.uri.startsWith(it) } } + manuals
        if (next == data.found) return
        change(data.copy(found = next))
        KestrelApp.scope.launch { sort() }
    }

    // ---- Sync -----------------------------------------------------------------------------------------------------

    /** The manuals kept in the app's own folder, each with the game it belongs to, for the sync list. Off the main thread. */
    fun ownFiles(): List<Pair<Game, File>> = Library.games.mapNotNull { game ->
        val manual = of(game) ?: return@mapNotNull null
        val file = Uri.parse(manual.uri).takeIf { it.scheme == "file" }?.path?.let(::File)?.takeIf { it.isFile } ?: return@mapNotNull null
        game to file
    }

    /** The game without a manual that a synced manual's name clearly means, or null. */
    fun wants(name: String): Game? = gameFor(name)?.takeIf { of(it) == null }

    /** A manual from another device, put in the app's folder under its own name, where it is found by that name. */
    suspend fun arrive(name: String, file: File): Boolean {
        if (name.substringAfterLast('.', "").lowercase() !in ENDINGS) return false
        val placed = withContext(Dispatchers.IO) { runCatching { place(folder, name.substringAfterLast('/')) { into -> file.copyTo(into, overwrite = true) } }.getOrNull() }
        if (placed != null) refresh()
        return placed != null
    }

    /** Files the player picked: copied, and given to `game`, or each to the game its name means. */
    fun add(uris: List<Uri>, game: Game? = null) {
        KestrelApp.scope.launch {
            val resolver = KestrelApp.context.contentResolver
            var wrong = 0
            val added = withContext(Dispatchers.IO) {
                uris.mapNotNull { uri ->
                    runCatching {
                        val name = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
                            ?: uri.lastPathSegment!!.substringAfterLast('/')
                        check(name.substringAfterLast('.', "").lowercase() in ENDINGS)
                        place(folder, name) { into -> resolver.openInputStream(uri)!!.use { from -> into.outputStream().use(from::copyTo) } }
                    }.onFailure { wrong++ }.getOrNull()
                }
            }
            refresh()
            if (game != null) {
                added.firstOrNull()?.let { choose(game, it); App.notice = "That's its manual now." }
            } else {
                val matched = added.count { manual -> gameFor(manual.name)?.let { choose(it, manual) } != null || Library.games.any { of(it)?.uri == manual.uri } }
                App.notice = when {
                    added.isEmpty() -> null
                    matched == added.size -> if (matched == 1) "Added, and its game was found." else "Added $matched manuals, and their games were found."
                    else -> "Added ${added.size}. For ${added.size - matched} the game isn't clear: choose the manual on the game's page."
                }
            }
            if (wrong > 0) App.notice = "A manual has to be a PDF, a CBZ or a picture."
        }
    }

    /** Puts a file in a folder under this name, or the name and a number when it's taken. */
    private fun place(into: File, name: String, write: (File) -> Unit): Manual {
        val clean = name.map { if (it in "/:\\*?\"<>|") '-' else it }.joinToString("").trim().ifEmpty { "Manual.pdf" }
        val ending = clean.substringAfterLast('.', "")
        val stem = clean.substringBeforeLast('.')
        val at = generateSequence(1) { it + 1 }.map { File(into, if (it == 1) clean else "$stem $it.$ending") }.first { !it.exists() }
        val part = File(into, at.name + ".part")
        try {
            write(part)
            check(part.renameTo(at))
        } finally {
            part.delete()
        }
        return Manual(Uri.fromFile(at).toString(), at.name, at.length())
    }

    /** Deletes the app's own copy. A manual in a games folder is the player's, and stays. */
    fun remove(manual: Manual) {
        if (!manual.uri.startsWith("file:")) return
        KestrelApp.scope.launch {
            withContext(Dispatchers.IO) { Uri.parse(manual.uri).path?.let { File(it).delete() } }
            change(data.copy(chosen = data.chosen.filterValues { it != manual.uri }))
            refresh()
        }
    }

    /** Deletes those fetched from ScreenScraper, never the player's own. */
    fun removeDownloaded() {
        KestrelApp.scope.launch {
            val gone = own.filter { it.downloaded }.mapTo(mutableSetOf()) { it.uri }
            withContext(Dispatchers.IO) { fetched.listFiles().orEmpty().forEach { it.delete() } }
            change(data.copy(chosen = data.chosen.filterValues { it !in gone }))
            refresh()
        }
    }

    // ---- Reading --------------------------------------------------------------------------------------------------

    /** The page each game's manual was left at. */
    fun page(game: Game) = pages.getInt(game.id, 0)
    fun left(game: Game, page: Int) = pages.edit { putInt(game.id, page) }

    // ---- Finding online -------------------------------------------------------------------------------------------

    private const val DAY = 86_400_000L
    private const val ASK_AGAIN = 30 * DAY

    /** Games to look up: no manual, on a console ScreenScraper has, and not known to have none. */
    fun missing(): List<Game> = Library.games.filter { game ->
        ScreenScraper.console(game.system, game.extension) != null && System.currentTimeMillis() - (data.none[game.id] ?: 0) > ASK_AGAIN && of(game) == null
    }

    private fun none(game: Game) {
        val old = System.currentTimeMillis() - ASK_AGAIN
        change(data.copy(none = data.none.filterValues { it > old } + (game.id to System.currentTimeMillis())))
    }

    private suspend fun fetch(game: Game, manual: ScreenScraper.Manual): Manual {
        val part = File(KestrelApp.context.cacheDir, "manual-${game.id}")
        try {
            ScreenScraper.fetch(manual, part)
            val kept = withContext(Dispatchers.IO) { place(fetched, "${game.title}.pdf") { part.copyTo(it, overwrite = true) } }
            refresh()
            if (Library.game(game.id) != null) choose(game, kept)
            return kept
        } finally {
            withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) { part.delete() }
        }
    }

    /** Looks for one game's manual, however recently there was none. Null when it has one now, else what went wrong. */
    suspend fun find(game: Game): String? {
        if (searching(game.id)) return null
        working[game.id] = true
        try {
            val found = ScreenScraper.look(game)
            found.failure?.let { throw it }
            // The best region first; another when that file turns out to be no manual.
            for (manual in found.manuals.take(2)) try {
                fetch(game, manual)
                return null
            } catch (failure: ScreenScraper.Failure) {
                if (failure.trouble != ScreenScraper.Trouble.NoManual) throw failure
            }
            throw ScreenScraper.Failure(ScreenScraper.Trouble.NoManual)
        } catch (failure: ScreenScraper.Failure) {
            if (failure.trouble == ScreenScraper.Trouble.NoManual || failure.trouble == ScreenScraper.Trouble.UnknownGame) none(game)
            return failure.message
        } catch (_: java.io.IOException) {
            return "The manual couldn't be kept. Check this device's free space."
        } finally {
            working.remove(game.id)
        }
    }

    /**
     * Every missing manual, within what ScreenScraper allows the account: one request until the first answer says how many
     * may run at once, never more than four, and a stop before the day's allowance is used up or as soon as it asks for
     * one. Only while the app is on screen and no game is being played.
     */
    object Batch {
        var running by mutableStateOf(false)
            private set
        var total by mutableIntStateOf(0)
            private set
        var done by mutableIntStateOf(0)
            private set
        var found by mutableIntStateOf(0)
            private set
        /** What the last run has to say; null before the first. */
        var report by mutableStateOf<String?>(null)
            private set

        private var job: Job? = null
        private var stopped: String? = null
        private var limits: ScreenScraper.Limits? = null
        private var turn = 0L
        private var flying = 0
        private var errors = 0

        val metered: Boolean get() = KestrelApp.context.getSystemService(ConnectivityManager::class.java)?.isActiveNetworkMetered != false

        fun start(games: List<Game>) {
            if (running || games.isEmpty() || !ScreenScraper.ready) return
            if (metered && !Prefs.manualsOnMobile) {
                report = "Connect to Wi-Fi, or allow mobile data."
                return
            }
            running = true
            total = games.size
            done = 0
            found = 0
            report = null
            stopped = null
            flying = 0
            errors = 0
            turn = 0
            val queue = ArrayDeque(games)
            job = KestrelApp.scope.launch {
                try {
                    queue.removeFirstOrNull()?.let { one(it, queue) }
                    val many = (limits?.threads ?: 1).coerceIn(1, 4)
                    List(many) { launch { while (stopped == null) one(next(queue) ?: break, queue) } }.joinAll()
                } finally {
                    running = false
                    report = listOfNotNull("$done of $total looked up, $found found.", stopped).joinToString(" ")
                }
            }
        }

        fun stop(why: String = "Stopped. Start again to carry on.") {
            if (!running) return
            if (stopped == null) stopped = why
            job?.cancel()
        }

        private fun next(queue: ArrayDeque<Game>): Game? {
            limits?.let { now ->
                // A search and its download: two requests each, those on their way included.
                val coming = flying * 2 + 2
                if (now.today != null && now.perDay != null && now.perDay > 0 && now.today + coming > now.perDay)
                    stopped = "Today's ScreenScraper requests are used up (${now.today} of ${now.perDay}). Start again tomorrow to carry on."
                else if (now.missesToday != null && now.missesPerDay != null && now.missesPerDay > 0 && now.missesToday + flying + 1 > now.missesPerDay)
                    stopped = "Today's allowance of games ScreenScraper doesn't know is used up. Start again tomorrow to carry on."
            }
            if (metered && !Prefs.manualsOnMobile) stopped = "Stopped: this device left Wi-Fi."
            if (folder.usableSpace < 500L shl 20) stopped = "Stopped: less than 500 MB is free on this device."
            return if (stopped == null) queue.removeFirstOrNull() else null
        }

        /** Requests start a second apart, or further when the account asks for it. */
        private suspend fun wait() {
            val apart = maxOf(1000L, limits?.perMinute?.takeIf { it > 0 }?.let { 60_000L / it } ?: 0)
            val now = System.currentTimeMillis()
            val mine = maxOf(now, turn)
            turn = mine + apart
            delay(mine - now)
        }

        private suspend fun one(game: Game, queue: ArrayDeque<Game>) {
            while (App.playing != null) delay(2000)
            if (Library.game(game.id) == null || of(game) != null) { done++; return }
            wait()
            flying++
            try {
                val answer = ScreenScraper.look(game)
                answer.limits?.let { limits = it }
                answer.failure?.let { throw it }
                errors = 0
                for (manual in answer.manuals.take(2)) try {
                    wait()
                    fetch(game, manual)
                    found++
                    done++
                    return
                } catch (failure: ScreenScraper.Failure) {
                    if (failure.trouble != ScreenScraper.Trouble.NoManual) throw failure
                }
                throw ScreenScraper.Failure(ScreenScraper.Trouble.NoManual)
            } catch (failure: ScreenScraper.Failure) {
                when (failure.trouble) {
                    ScreenScraper.Trouble.NoManual, ScreenScraper.Trouble.UnknownGame -> { errors = 0; none(game); done++ }
                    ScreenScraper.Trouble.UnknownConsole -> done++
                    ScreenScraper.Trouble.Unreachable -> {
                        // 5, 15, then 45 seconds, and the game once more; then the connection is taken to be gone.
                        if (++errors > 3) stopped = failure.message
                        else {
                            queue.addLast(game)
                            turn = maxOf(turn, System.currentTimeMillis() + longArrayOf(5_000, 15_000, 45_000)[errors - 1])
                        }
                    }
                    else -> stopped = failure.message + " Start again later to carry on."
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: java.io.IOException) {
                stopped = "A manual couldn't be kept. Check this device's free space."
            } catch (_: IllegalStateException) {
                stopped = stopped ?: "A manual couldn't be kept. Check this device's free space."
            } finally {
                flying--
            }
        }
    }

    private val arriving = ArrayDeque<String>()
    private var fetching: Job? = null

    /** New games' manuals, when the player wants them found by themselves. */
    fun gamesAdded(games: List<Game>) {
        if (!Prefs.autoManuals || !ScreenScraper.ready) return
        arriving += games.map { it.id }
        if (fetching?.isActive == true) return
        fetching = KestrelApp.scope.launch {
            while (true) {
                val game = Library.game(arriving.removeFirstOrNull() ?: break) ?: continue
                while (App.playing != null || Batch.running) delay(5000)
                if (Batch.metered && !Prefs.manualsOnMobile) break
                if (of(game) != null || ScreenScraper.console(game.system, game.extension) == null) continue
                val answer = find(game)
                // Busy, refused or unreachable: not the moment for the rest either.
                if (answer != null && game.id !in data.none) break
                delay(1500)
            }
            arriving.clear()
        }
    }
}
