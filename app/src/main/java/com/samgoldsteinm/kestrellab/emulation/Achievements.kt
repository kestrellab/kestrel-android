package com.samgoldsteinm.kestrellab.emulation

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.samgoldsteinm.kestrellab.App
import com.samgoldsteinm.kestrellab.BuildConfig
import com.samgoldsteinm.kestrellab.KestrelApp
import com.samgoldsteinm.kestrellab.library.GameSystem
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * RetroAchievements (retroachievements.org, a community server), through rcheevos in the host (cpp/ra). The player signs
 * in once with their name and password; only the token the server gives back is kept, never the password. Softcore:
 * save states, rewind and speed stay on. Not in an online room. Cartridge games for now; discs come later.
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
    /** The game's own title on the server and the last load's outcome, for the pause menu. */
    var game by mutableStateOf<String?>(null)
        private set

    private var started = false

    fun start() {
        if (started) return
        started = true
        onState = on
        Native.raInit()
        val name = store.getString("user", null)
        val token = store.getString("token", null)
        if (name != null && token != null) {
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
        else -> 0
    }

    /** Before a game starts: which console to watch for, if any. */
    fun prepare(system: GameSystem, online: Boolean) {
        game = null
        Native.raGame(if (user != null && onState && !online) console(system) else 0)
    }

    // ---- Called by the host ------------------------------------------------------------------------------------------

    /** rcheevos asks the server something; the answer goes back on any thread. */
    @JvmStatic
    fun http(url: String, post: String?, type: String?, request: Long) {
        KestrelApp.scope.launch(Dispatchers.IO) {
            var body: ByteArray? = null
            var status = 0
            try {
                val link = URL(url).openConnection() as HttpURLConnection
                link.connectTimeout = 15_000
                link.readTimeout = 30_000
                link.setRequestProperty("User-Agent", "KestrelLab/${BuildConfig.VERSION_NAME} (Android)")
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
                status = 0
                body = null
            }
            Native.raDone(request, body, status)
        }
    }

    @JvmStatic
    fun event(kind: Int, id: Int, title: String, detail: String, badge: String, points: Int) {
        KestrelApp.scope.launch(Dispatchers.Main) {
            when (kind) {
                1 -> App.notice = "Achievement unlocked: $title" + if (points > 0) " ($points points)" else ""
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
                        // A token the server no longer takes: sign in again.
                        if (store.contains("token")) store.edit().remove("token").apply()
                    }
                }
                "game" -> {
                    val list = Native.raList()
                    game = if (code == 0) list.lineSequence().firstOrNull()?.ifEmpty { null } else null
                    if (code == 0 && game != null) App.notice = "RetroAchievements: ${list.lines().count { it.contains('\t') }} achievements in $game"
                }
            }
        }
    }

    class Achievement(val id: Int, val points: Int, val unlocked: Boolean, val title: String, val description: String, val badge: String, val progress: String)

    /** The game's achievements, unlocked first, as rcheevos lists them. */
    fun list(): List<Achievement> = Native.raList().lines().drop(1).mapNotNull { line ->
        val f = line.split('\t')
        if (f.size < 7) null else Achievement(f[0].toIntOrNull() ?: 0, f[1].toIntOrNull() ?: 0, f[2] == "1", f[3], f[4], f[5], f[6])
    }
}
