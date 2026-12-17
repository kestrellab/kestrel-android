package com.samgoldsteinm.kestrellab.emulation

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.samgoldsteinm.kestrellab.App
import com.samgoldsteinm.kestrellab.BuildConfig
import com.samgoldsteinm.kestrellab.KestrelApp
import com.samgoldsteinm.kestrellab.library.GameSystem
import android.graphics.BitmapFactory
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * RetroAchievements (retroachievements.org, a community server), through rcheevos in the host (cpp/ra). The player signs
 * in once with their name and password; only the token the server gives back is kept, never the password. Softcore:
 * save states, rewind and speed stay on. Not in an online room. Discs are read where they are and hashed by rcheevos' own
 * rules for their console (cpp/ra/kestrel_ra_discs.c).
 */
object Achievements {
    private val store by lazy { KestrelApp.context.getSharedPreferences("achievements", Context.MODE_PRIVATE) }
    var user by mutableStateOf<String?>(null)
        private set
    var points by mutableStateOf(0)
        private set
    var signingIn by mutableStateOf(false)
        private set
    var problem by mutableStateOf<String?>(null)
        private set
    /** Whether the player wants them while playing (on once signed in). */
    var on: Boolean
        get() = store.getBoolean("on", true)
        set(value) { store.edit().putBoolean("on", value).apply(); onState = value }
    var onState by mutableStateOf(true)
        private set
    /** Badges for achievements the game is tracking now, until each unlocks or fails (Settings › Playing can hide them). */
    var showChallenges: Boolean
        get() = store.getBoolean("challengeBadges", true)
        set(value) { store.edit().putBoolean("challengeBadges", value).apply(); showChallengesState = value }
    var showChallengesState by mutableStateOf(true)
        private set

    /** An achievement the game is tracking now: its id and its badge's picture, once it has come. */
    class Challenge(val id: Int, val title: String, val badge: String)
    val challenges = mutableStateListOf<Challenge>()
    /** Badge pictures by their address on media.retroachievements.org; asked for once each. */
    val badges = mutableStateMapOf<String, ImageBitmap>()
    private val askedBadges = mutableSetOf<String>()

    private fun loadBadge(url: String) {
        if (url.isEmpty() || !askedBadges.add(url)) return
        KestrelApp.scope.launch(Dispatchers.IO) {
            // The same rule as rcheevos' own requests: RetroAchievements' servers, https. A failure is left quietly: the
            // badge shows as a plain square. Addresses aren't logged.
            val picture = runCatching {
                val address = URL(url)
                if (!allowed(address)) return@runCatching null
                val link = address.openConnection() as HttpURLConnection
                link.connectTimeout = 15_000
                link.readTimeout = 15_000
                link.setRequestProperty("User-Agent", userAgent)
                val bytes = link.inputStream.use { it.readBytes() }
                link.disconnect()
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
            }.getOrNull()
            if (picture != null) withContext(Dispatchers.Main) { badges[url] = picture } else askedBadges.remove(url)
        }
    }

    /** The consoles whose games can have achievements here, by name. */
    fun consoles(): List<String> = GameSystem.entries.filter { console(it) != 0 }.map { it.label }.distinct().sorted()

    /** The game's own title on the server and the last load's outcome, for the pause menu. */
    var game by mutableStateOf<String?>(null)
        private set

    private var started = false

    fun start() {
        if (started) return
        started = true
        onState = on
        showChallengesState = showChallenges
        Native.raInit()
        signInWithSavedToken()
    }

    /** A sign-in with the token kept from last time, at launch and again before a game if that one failed (offline). */
    @Volatile private var tokenSignIn = false

    private fun signInWithSavedToken() {
        if (tokenSignIn) return
        val name = store.getString("user", null)
        val token = store.getString("token", null)
        if (name != null && token != null) {
            tokenSignIn = true
            signingIn = true
            Native.raLogin(name, token, true)
        }
    }

    fun signIn(name: String, password: String) {
        start()
        problem = null
        signingIn = true
        Native.raLogin(name.trim(), password, false)
    }

    fun signOut() {
        Native.raLogout()
        store.edit().remove("user").remove("token").apply()
        user = null
        points = 0
    }

    /** The console rcheevos knows a system as; 0 for those it doesn't, or that aren't read here yet. */
    fun console(system: GameSystem) = when (system) {
        GameSystem.Genesis -> 1; GameSystem.N64 -> 2; GameSystem.Snes -> 3; GameSystem.GameBoy -> 4; GameSystem.GameBoyAdvance -> 5
        GameSystem.GameBoyColor -> 6; GameSystem.Nes -> 7; GameSystem.PcEngine, GameSystem.SuperGrafx -> 8; GameSystem.MasterSystem -> 11
        GameSystem.Lynx -> 13; GameSystem.NeoGeoPocket -> 14; GameSystem.GameGear -> 15; GameSystem.Jaguar -> 17; GameSystem.Ds -> 18
        GameSystem.Odyssey2 -> 23; GameSystem.PokemonMini -> 24; GameSystem.Atari2600 -> 25; GameSystem.VirtualBoy -> 28; GameSystem.Msx -> 29
        GameSystem.Sg1000 -> 33; GameSystem.ColecoVision -> 44; GameSystem.Intellivision -> 45; GameSystem.Vectrex -> 46
        GameSystem.Atari5200 -> 50; GameSystem.Atari7800 -> 51; GameSystem.WonderSwan -> 53; GameSystem.SuperCassetteVision -> 55
        GameSystem.ChannelF -> 57; GameSystem.GameAndWatch -> 60; GameSystem.Supervision -> 63; GameSystem.Tic80 -> 65
        GameSystem.MegaDuck -> 69; GameSystem.Arduboy -> 71; GameSystem.Wasm4 -> 72; GameSystem.Uzebox -> 80
        // Disc consoles: a game is found by its disc, read where it is.
        GameSystem.SegaCd -> 9; GameSystem.Ps1 -> 12; GameSystem.GameCube -> 16; GameSystem.Wii -> 19; GameSystem.Ps2 -> 21
        GameSystem.Saturn -> 39; GameSystem.Dreamcast -> 40; GameSystem.Psp -> 41; GameSystem.NeoGeoCd -> 56
        else -> 0
    }

    /** Before a game starts: which console to watch for, if any. */
    fun prepare(system: GameSystem, online: Boolean) {
        game = null
        challenges.clear()
        // Not signed in, though a sign-in was kept: it failed at launch (no network then), so try it again. rcheevos
        // waits for the sign-in before it loads the game.
        if (started && user == null && onState && !online) signInWithSavedToken()
        Native.raGame(if ((user != null || tokenSignIn) && onState && !online) console(system) else 0)
    }

    // ---- Called by the host ------------------------------------------------------------------------------------------

    /** rcheevos asks the server something; the answer goes back on any thread. */
    @JvmStatic
    fun http(url: String, post: String?, type: String?, request: Long) {
        KestrelApp.scope.launch(Dispatchers.IO) {
            var body: ByteArray? = null
            // -2 (RC_API_SERVER_RESPONSE_RETRYABLE_CLIENT_ERROR): the request never reached the server, so rcheevos tries
            // again later, as on the PC. (0 isn't retried: an unlock earned offline would be lost.)
            var status = -2
            try {
                // Only RetroAchievements' own server, over https; anything else is refused unsent.
                val address = URL(url)
                if (!allowed(address)) {
                    Native.raDone(request, ByteArray(0), 403)
                    return@launch
                }
                val link = address.openConnection() as HttpURLConnection
                link.connectTimeout = 15_000
                link.readTimeout = 30_000
                link.setRequestProperty("User-Agent", userAgent)
                if (post != null) {
                    link.requestMethod = "POST"
                    link.doOutput = true
                    link.setRequestProperty("Content-Type", type ?: "application/x-www-form-urlencoded")
                    link.outputStream.use { it.write(post.toByteArray()) }
                }
                status = link.responseCode
                body = (if (status < 400) link.inputStream else link.errorStream)?.use { it.readBytes() } ?: ByteArray(0)
                link.disconnect()
            } catch (_: Exception) {
                // No network: rcheevos tries again later. Nothing is logged, since addresses can carry the token.
                status = -2
                body = null
            }
            Native.raDone(request, body, status)
        }
    }

    /** As the PC: retroachievements.org and its subdomains (media.retroachievements.org for badges), https only. */
    private fun allowed(url: URL): Boolean {
        if (!url.protocol.equals("https", ignoreCase = true)) return false
        val host = url.host.lowercase()
        return host == "retroachievements.org" || host.endsWith(".retroachievements.org")
    }

    /** Ours, then rcheevos' own clause ("rcheevos/12.5"), which RetroAchievements asks clients to send. */
    private val userAgent by lazy { "KestrelLab/${BuildConfig.VERSION_NAME} (Android) ${Native.raUserAgentClause()}".trimEnd() }

    private const val INVALID_CREDENTIALS = -34
    private const val EXPIRED_TOKEN = -35

    @JvmStatic
    fun event(kind: Int, id: Int, title: String, detail: String, badge: String, points: Int) {
        KestrelApp.scope.launch(Dispatchers.Main) {
            when (kind) {
                1 -> {
                    challenges.removeAll { it.id == id }
                    App.notice = "Achievement unlocked: $title" + if (points > 0) " ($points points)" else ""
                    AchievementRecords.keep(App.playing?.id)
                }
                5 -> if (challenges.none { it.id == id }) { challenges += Challenge(id, title, badge); loadBadge(badge) }
                6 -> challenges.removeAll { it.id == id }
                14 -> challenges.clear()
                4 -> App.notice = "Leaderboard: $title, $detail"
                15 -> App.notice = "Every achievement in $title"
                17 -> App.notice = "RetroAchievements can't be reached. Achievements are kept and sent later."
                18 -> App.notice = "RetroAchievements is back"
            }
        }
    }

    @JvmStatic
    fun result(kind: String, code: Int, message: String) {
        KestrelApp.scope.launch(Dispatchers.Main) {
            when (kind) {
                "login" -> {
                    signingIn = false
                    tokenSignIn = false
                    if (code == 0) {
                        val lines = Native.raUser().split('\n')
                        if (lines.size >= 4) {
                            user = lines[1].ifEmpty { lines[0] }
                            points = lines[3].toIntOrNull() ?: 0
                            store.edit().putString("user", lines[0]).putString("token", lines[2]).apply()
                        }
                        problem = null
                    } else {
                        problem = message.ifEmpty { "The sign-in didn't work." }
                        // Only a token the server no longer takes is forgotten (sign in again); with no network it is
                        // kept, and tried again before the next game.
                        if ((code == INVALID_CREDENTIALS || code == EXPIRED_TOKEN) && store.contains("token")) store.edit().remove("token").apply()
                    }
                }
                "game" -> {
                    val list = Native.raList()
                    game = if (code == 0) list.lineSequence().firstOrNull()?.ifEmpty { null } else null
                    if (code == 0 && game != null) App.notice = "RetroAchievements: ${list.lines().count { it.contains('\t') }} achievements in $game"
                    // Kept for the game's page, which shows them between games.
                    if (code == 0 && game != null) AchievementRecords.keep(App.playing?.id)
                }
            }
        }
    }

    class Leaderboard(val id: Int, val lowerIsBetter: Boolean, val title: String, val description: String)

    /** The game's leaderboards, as rcheevos lists them. */
    fun leaderboards(): List<Leaderboard> = AchievementLines.leaderboards(Native.raLeaderboards())

    /** One row of a leaderboard: its rank, whether it is the player's own, the name and the score as the game shows it. */
    class Entry(val rank: Int, val mine: Boolean, val name: String, val score: String)

    /** A leaderboard's rows as last fetched: which board, Top 50 or around the player, and the rows or why there are none. */
    class Entries(val board: Int, val around: Boolean, val rows: List<Entry>?, val problem: String?, val total: Int)
    var entries by mutableStateOf<Entries?>(null)
        private set
    private var asked: Pair<Int, Boolean>? = null

    /** Asks the server for a leaderboard's top 50, or the 50 around the player; the answer comes to [entries]. */
    fun fetch(board: Int, around: Boolean) {
        asked = board to around
        entries = Entries(board, around, null, null, 0)
        Native.raFetch(board, around, 50)
    }

    @JvmStatic
    fun entries(board: Int, result: Int, message: String, rows: String, total: Int) {
        KestrelApp.scope.launch(Dispatchers.Main) {
            val wanted = asked ?: return@launch
            if (wanted.first != board) return@launch
            entries = if (result == 0) Entries(board, wanted.second, AchievementLines.entries(rows), null, total)
                else Entries(board, wanted.second, null, message.ifEmpty { "The leaderboard couldn't be loaded. Try again in a moment." }, 0)
        }
    }

    class Achievement(val id: Int, val points: Int, val unlocked: Boolean, val title: String, val description: String, val badge: String, val progress: String)

    /** The game's achievements, unlocked first, as rcheevos lists them. */
    fun list(): List<Achievement> = AchievementLines.achievements(Native.raList())
}

/** The host's lists, a line each with tabs between (cpp/host.cpp, raLeaderboards and raFetch). */
object AchievementLines {
    /** raList's text: the game's title, then an achievement a line. */
    fun achievements(text: String): List<Achievements.Achievement> = text.lines().drop(1).mapNotNull { line ->
        val f = line.split('\t')
        if (f.size < 7) null else Achievements.Achievement(f[0].toIntOrNull() ?: 0, f[1].toIntOrNull() ?: 0, f[2] == "1", f[3], f[4], f[5], f[6])
    }

    fun leaderboards(text: String): List<Achievements.Leaderboard> = text.lines().mapNotNull { line ->
        val f = line.split('\t')
        val id = f.getOrNull(0)?.toIntOrNull()
        if (f.size < 4 || id == null) null else Achievements.Leaderboard(id, f[1] == "1", f[2], f[3])
    }

    fun entries(text: String): List<Achievements.Entry> = text.lines().mapNotNull { line ->
        val f = line.split('\t')
        val rank = f.getOrNull(0)?.toIntOrNull()
        if (f.size < 4 || rank == null) null else Achievements.Entry(rank, f[1] == "1", f[2], f[3])
    }
}
