package com.samgoldsteinm.kestrellab.emulation

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import com.samgoldsteinm.kestrellab.App
import com.samgoldsteinm.kestrellab.KestrelApp
import com.samgoldsteinm.kestrellab.library.Game
import com.samgoldsteinm.kestrellab.library.GameSystem
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * A game's cheats: kept for each game in Kestrel Lab's own folder, put in when the game starts and whenever one is turned on
 * or off while it plays. Never in an online room: the others' games would go another way. The codes are checked by
 * [CheatCodes]; the host gives them to the emulator on the game's own thread (cpp/host.cpp, Host::cheats).
 */
object Cheats {
    private val json = Json { ignoreUnknownKeys = true }
    private fun file(id: String) = File(KestrelApp.context.filesDir, "Cheats/$id.json")
    private val sending = Mutex()
    private val LIST = ListSerializer(Cheat.serializer())

    /** Goes up when any game's list changes, so screens look again. */
    var changed by mutableIntStateOf(0)
        private set
    /** The game being played has memory cheats, and its emulator doesn't share the console's memory. */
    var memoryMissing by mutableStateOf(false)
        private set

    fun saved(id: String): List<Cheat> =
        runCatching { json.decodeFromString(LIST, file(id).readText()) }.getOrDefault(emptyList())

    /** Keeps `cheats` as the game's list and, while it plays alone, puts in the ones turned on. Main thread. */
    fun save(game: Game, cheats: List<Cheat>) {
        val target = file(game.id)
        runCatching {
            target.parentFile?.mkdirs()
            val part = File(target.path + ".part")
            part.writeText(json.encodeToString(LIST, cheats))
            if (!part.renameTo(target)) { target.delete(); part.renameTo(target) }
        }.onFailure { App.notice = "The cheats couldn't be kept. Check the free space." }
        changed++
        if (App.playing?.id == game.id && Session.stage == Session.Stage.Playing && Session.online == null) {
            val on = cheats.filter { it.enabled }
            FreezeWatch.changed(game, on)
            KestrelApp.scope.launch(Dispatchers.IO) { sending.withLock { put(game.system, cheats) } }
        }
    }

    /** What the emulator took, or -1 when it takes none. Off the main thread. */
    private fun put(system: GameSystem, cheats: List<Cheat>): Int {
        val way = CheatCodes.way(system) ?: return -1
        val payload = CheatCodes.payload(system, cheats)
        val taken = Native.cheats(way.ordinal, payload.codes, payload.words)
        val missing = way == CheatWay.Memory && taken < 0
        KestrelApp.scope.launch { memoryMissing = missing }
        return taken
    }

    /**
     * The game just started, before its first frame (Session.play, off the main thread). Alone: its cheats go in. In a room:
     * none, and whatever an earlier game of the same emulator left in is taken out.
     */
    fun started(game: Game, online: Boolean) {
        if (CheatCodes.way(game.system) == null) return
        val cheats = if (online) emptyList() else saved(game.id)
        val on = cheats.filter { it.enabled }
        val taken = runCatching { put(game.system, cheats) }.getOrDefault(-1)
        if (on.isNotEmpty()) AppLog.write("game", "cheats on: ${on.size}" + if (taken < 0) ", which this emulator can't take" else "")
        if (!online) KestrelApp.scope.launch { FreezeWatch.started(game, on) }
    }

    /** What the online lists call the game being played: a 3DS title ID, or a GameCube or Wii disc ID and revision. */
    suspend fun playingId(game: Game): String? = withContext(Dispatchers.IO) {
        if (App.playing?.id != game.id || Session.stage != Session.Stage.Playing) null else Native.cheatId().ifEmpty { null }
    }
}

/**
 * Remembers when a game froze while cheats were on, so its page can suggest turning them off the next time it opens. Codes
 * from community lists can change a game's program and hang it minutes later, with nothing on screen to say the cheat did.
 * As the iPhone's CheatFreezeWatch: a game that stops making frames for a while, or that was still running when the app
 * next started (it never closed: frozen, then ended), unless it had gone out of sight, where Android may end any app.
 * Written only when a game starts, its cheats change, it stalls or it ends; games without cheats on cost nothing.
 */
object FreezeWatch {
    @Serializable
    private class Running(val names: List<String>, val ids: List<String>, val away: Boolean = false, val stalled: Boolean = false)

    @Serializable
    class Incident(val closed: Boolean, val names: List<String>, val ids: List<String>) {
        val title get() = if (closed) "The game didn't close normally" else "The game stopped responding"
        val message get() = (if (closed) "Last time, the game didn't close normally while these cheats were on: "
            else "Last time, the game stopped responding while these cheats were on: ") + list(names) +
            ". Cheats from the online lists can freeze a game. Try turning them off."
    }

    private val json = Json { ignoreUnknownKeys = true }
    private val RUNNING = MapSerializer(String.serializer(), Running.serializer())
    private val INCIDENTS = MapSerializer(String.serializer(), Incident.serializer())
    private val store by lazy { KestrelApp.context.getSharedPreferences("cheats", Context.MODE_PRIVATE) }
    private var watching: Job? = null
    /** Goes up when an incident is noted or shown. */
    var noted by mutableIntStateOf(0)
        private set

    private fun running(): MutableMap<String, Running> =
        runCatching { json.decodeFromString(RUNNING, store.getString("running", "{}")!!).toMutableMap() }.getOrDefault(mutableMapOf())
    private fun incidents(): MutableMap<String, Incident> =
        runCatching { json.decodeFromString(INCIDENTS, store.getString("incidents", "{}")!!).toMutableMap() }.getOrDefault(mutableMapOf())
    private fun keep(running: Map<String, Running>? = null, incidents: Map<String, Incident>? = null) = store.edit {
        running?.let { putString("running", json.encodeToString(RUNNING, it)) }
        incidents?.let { putString("incidents", json.encodeToString(INCIDENTS, it)) }
    }

    // A game still marked as running from before this start of the app never closed. Read once, before anything is marked.
    private val checked by lazy {
        val left = running()
        if (left.isNotEmpty()) {
            val incidents = incidents()
            for ((id, run) in left) {
                if (run.away && !run.stalled) continue
                if (!run.stalled) incidents[id] = Incident(true, run.names, run.ids)
                AppLog.write("game", "cheat freeze hint: a game didn't close normally with cheats on (${list(run.names)})")
            }
            keep(emptyMap(), incidents)
        }
        true
    }

    /** A game started with `on` turned on. Main thread. */
    fun started(game: Game, on: List<Cheat>) {
        checked
        val running = running()
        if (on.isEmpty() && game.id !in running) return
        if (on.isEmpty()) running.remove(game.id) else running[game.id] = Running(on.map { it.shownName }, on.map { it.id })
        keep(running = running)
        watching?.cancel()
        if (on.isNotEmpty()) watch(game)
    }

    fun changed(game: Game, on: List<Cheat>) = started(game, on)

    /** The game ended normally. */
    fun ended(game: Game) {
        watching?.cancel()
        val running = running()
        if (running.remove(game.id) != null) keep(running = running)
    }

    /** The app went out of sight, or came back. */
    fun away(gone: Boolean) {
        checked // what an earlier run left is read first, as it was left
        val running = running()
        if (running.isEmpty()) return
        keep(running = running.mapValues { Running(it.value.names, it.value.ids, gone, it.value.stalled) })
    }

    /** Frames that stop for 16 seconds while the game should be running: a stall. */
    private fun watch(game: Game) {
        watching = KestrelApp.scope.launch {
            var last = -1L
            var still = 0
            while (isActive && App.playing?.id == game.id) {
                delay(2000)
                if (Session.stage != Session.Stage.Playing || Session.paused || Session.online != null) { still = 0; last = -1; continue }
                val frames = Native.frames()
                still = if (frames == last) still + 1 else 0
                last = frames
                if (still == 8) stalled(game)
            }
        }
    }

    private fun stalled(game: Game) {
        val running = running()
        val run = running[game.id] ?: return
        running[game.id] = Running(run.names, run.ids, run.away, stalled = true)
        val incidents = incidents()
        incidents[game.id] = Incident(false, run.names, run.ids)
        keep(running, incidents)
        noted++
        AppLog.write("game", "cheat freeze hint: the game stopped making frames with cheats on (${list(run.names)})")
    }

    /** The incident not shown yet for this game. */
    fun pending(id: String): Incident? { checked; return incidents()[id] }

    /** Shown, and answered: not shown again for this incident. With `turnOff`, its cheats are turned off. */
    fun answered(game: Game, turnOff: Boolean) {
        val all = incidents()
        val gone = all.remove(game.id) ?: return
        keep(incidents = all)
        noted++
        if (!turnOff) return
        Cheats.save(game, Cheats.saved(game.id).map { if (it.enabled && (it.id in gone.ids || it.shownName in gone.names)) it.copy(enabled = false) else it })
    }

    /** Names for a sentence: the first five, then how many more. */
    fun list(names: List<String>): String = names.take(5).joinToString(", ") + if (names.size > 5) " and ${names.size - 5} more" else ""
}

/**
 * Community lists of codes, fetched only when the player asks: libretro-database's .cht files (CC BY-SA 4.0), Dolphin's
 * own game settings for GameCube and Wii discs, and Sharkive's Gateway codes for 3DS titles. Codes, never games.
 */
object CheatCatalog {
    private const val API = "https://api.github.com/repos/libretro/libretro-database"
    private const val RAW = "https://raw.githubusercontent.com/libretro/libretro-database/master/cht"
    /** The Dolphin this app builds (cores/build-more.sh), so the codes are for the same emulator. */
    const val DOLPHIN = "https://raw.githubusercontent.com/libretro/dolphin/0863ee3700978e826b0d95b72d4742e537a7325b/Data/Sys/GameSettings"
    const val SHARKIVE = "https://raw.githubusercontent.com/FlagBrew/Sharkive/master/3ds"
    const val CREDIT = "https://github.com/libretro/libretro-database"

    class Problem(message: String) : IOException(message)

    private val json = Json { ignoreUnknownKeys = true }
    private val lock = Mutex()

    /** Every .cht file of one console's folder. A day's copy is kept, and an older one serves when GitHub can't answer. */
    suspend fun names(directory: String): List<String> = lock.withLock {
        withContext(Dispatchers.IO) {
            val kept = File(KestrelApp.context.cacheDir, "CheatCatalog/" + directory.replace(Regex("[^A-Za-z0-9]+"), "_") + ".txt")
            if (kept.isFile && System.currentTimeMillis() - kept.lastModified() < 86_400_000) return@withContext kept.readLines().filter { it.isNotEmpty() }
            try {
                val root = json.parseToJsonElement(String(get("$API/contents/cht")!!)).jsonArray
                val sha = root.firstOrNull { it.jsonObject["path"]?.jsonPrimitive?.content == "cht/$directory" }
                    ?.jsonObject?.get("sha")?.jsonPrimitive?.content ?: return@withContext emptyList()
                val tree = json.parseToJsonElement(String(get("$API/git/trees/$sha?recursive=1")!!)).jsonObject["tree"]!!.jsonArray
                val names = tree.mapNotNull { it.jsonObject["path"]?.jsonPrimitive?.content }.filter { it.endsWith(".cht") }
                kept.parentFile?.mkdirs()
                kept.writeText(names.joinToString("\n"))
                names
            } catch (problem: Exception) {
                if (kept.isFile) kept.readLines().filter { it.isNotEmpty() } else throw problem
            }
        }
    }

    /** The cheats in one file of a console's folder that its emulator can take. */
    suspend fun cheats(directory: String, name: String, system: GameSystem): List<Cheat> = withContext(Dispatchers.IO) {
        val bytes = get("$RAW/${path(directory)}/${path(name)}") ?: throw Problem("That file is no longer in the list.")
        CheatCodes.parse(String(bytes), system)
    }

    /** Dolphin's codes for a disc: the settings for its maker, its game, its region and its revision, the most precise last. */
    suspend fun dolphin(disc: String, revision: String): List<Cheat> = withContext(Dispatchers.IO) {
        val found = listOf(disc.take(1), disc.take(3), disc, "${disc}r$revision").flatMap { name ->
            get("$DOLPHIN/$name.ini")?.let { CheatCodes.parse(String(it), GameSystem.GameCube) } ?: emptyList()
        }
        // A more precise file can refine a code of the same name in a shared one.
        val seen = HashSet<String>()
        found.asReversed().filter { seen.add(it.name) }.asReversed()
    }

    suspend fun sharkive(titleId: String): List<Cheat> = withContext(Dispatchers.IO) {
        get("$SHARKIVE/$titleId.txt")?.let { CheatCodes.parse(String(it), GameSystem.N3ds) } ?: emptyList()
    }

    private fun path(name: String) = URLEncoder.encode(name, "UTF-8").replace("+", "%20")

    /** Null when it isn't there. */
    private fun get(address: String): ByteArray? {
        val connection = URL(address).openConnection() as HttpURLConnection
        connection.connectTimeout = 15_000
        connection.readTimeout = 20_000
        connection.setRequestProperty("User-Agent", "KestrelLab")
        try {
            return when (val status = connection.responseCode) {
                200 -> connection.inputStream.use { input ->
                    val bytes = input.readBytes()
                    if (bytes.size > 12_000_000) throw Problem("The cheat list sent more than expected.")
                    bytes
                }
                404 -> null
                403, 429 -> throw Problem("The cheat list has had too many requests for now. Try again later.")
                else -> throw Problem("The cheat list answered with HTTP $status.")
            }
        } catch (problem: Problem) {
            throw problem
        } catch (_: IOException) {
            throw Problem("The cheat list couldn't be reached. Check the connection.")
        } finally {
            connection.disconnect()
        }
    }
}
