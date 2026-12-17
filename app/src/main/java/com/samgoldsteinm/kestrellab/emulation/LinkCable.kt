package com.samgoldsteinm.kestrellab.emulation

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import com.samgoldsteinm.kestrellab.App
import com.samgoldsteinm.kestrellab.KestrelApp
import com.samgoldsteinm.kestrellab.library.Game
import com.samgoldsteinm.kestrellab.library.GameSystem
import com.samgoldsteinm.kestrellab.netplay.GameDescription
import com.samgoldsteinm.kestrellab.netplay.LinkSession
import com.samgoldsteinm.kestrellab.netplay.NetplayPhase
import com.samgoldsteinm.kestrellab.netplay.NetplayStatus
import kotlin.concurrent.thread
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * A Game Boy link cable to a friend's device, through a room (netplay/LinkSession.kt, cores/patches/mgba-0002), for trading
 * and battling as two consoles joined by a cable would. Each player plays their own game with their own save: it may be
 * another game, as Red with Blue. The cable is in only while the friend is connected; until then the game plays as a
 * console with nothing plugged in. Main thread.
 */
object LinkCable {
    init {
        LinkSession.log = { AppLog.write("online", "cable: $it") }
    }

    /** The consoles with a cable: the Game Boy and Color, on mGBA or PokeDaisy. The Advance's four-player cable isn't in yet. */
    val systems = setOf(GameSystem.GameBoy, GameSystem.GameBoyColor)

    var status by mutableStateOf<NetplayStatus?>(null)
        private set
    var problem by mutableStateOf<String?>(null)
        private set

    private var session: LinkSession? = null
    private var job: Job? = null
    /** The cable is in the running game, and the thread that carries its bytes is going. */
    @Volatile private var plugged = false
    private var carrier: Thread? = null
    /** The friend's bytes that came before the cable was in here: theirs went in first, and the first may be a clock. */
    private val early = java.io.ByteArrayOutputStream()

    fun host(game: Game) = open(game) { mine, arrived -> LinkSession.host(mine, OnlinePlay.name, arrived) }

    fun join(game: Game, code: String) = open(game) { mine, arrived -> LinkSession.join(code, mine, OnlinePlay.name, arrived) }

    private fun open(game: Game, start: (GameDescription, (ByteArray) -> Unit) -> LinkSession) {
        if (game.system !in systems || OnlinePlay.status != null) return
        leave()
        problem = null
        // This game, already playing, keeps going; otherwise it starts, where the player left it.
        if (App.playing?.id != game.id) {
            if (App.playing != null) Session.leave()
            Session.play(game)
        }
        val mine = GameDescription(game.title, game.system.id, null, null, game.size, "${game.system.core}_libretro")
        synchronized(early) { early.reset() }
        val room = start(mine) { bytes -> synchronized(early) { if (plugged) Native.linkGive(bytes) else if (early.size() < 4096) early.write(bytes) } }
        session = room
        job = KestrelApp.scope.launch {
            // The game ending pulls the cable out and leaves the room.
            launch {
                snapshotFlow { App.playing?.id }.first { it == game.id }
                snapshotFlow { App.playing?.id }.first { it != game.id }
                if (session === room) leave()
            }
            room.status.collect { next ->
                if (session !== room) return@collect
                status = next
                if (next.phase == NetplayPhase.PLAYING && !plugged) {
                    // The game has to be running for its cable to go in.
                    while (Session.stage != Session.Stage.Playing && session === room) delay(100)
                    if (session !== room) return@collect
                    if (!plug(room)) {
                        room.leave()
                        finish(room, "This game's emulator has no link cable. Choose mGBA or PokeDaisy in its Game settings.")
                    }
                } else if (next.phase != NetplayPhase.PLAYING && plugged) unplug()
                if (next.phase == NetplayPhase.ENDED) finish(room, next.problem)
            }
        }
    }

    private fun plug(room: LinkSession): Boolean {
        synchronized(early) {
            if (!Native.link(true)) return false
            plugged = true
            if (early.size() > 0) Native.linkGive(early.toByteArray())
            early.reset()
        }
        AppLog.write("online", "cable: in")
        carrier = thread(name = "link-cable", isDaemon = true) {
            while (plugged && session === room) Native.linkTake(20)?.let(room::send)
        }
        return true
    }

    private fun unplug() {
        if (!plugged) return
        synchronized(early) { plugged = false; early.reset() }
        carrier = null
        Native.link(false)
        AppLog.write("online", "cable: out")
    }

    private fun finish(room: LinkSession, why: String?) {
        if (session !== room) return
        unplug()
        session = null
        status = null
        problem = why
        job?.cancel()
        job = null
        if (why != null && App.playing != null) App.notice = why.trimEnd('.') + ". The cable is out; you're playing on alone."
    }

    /** Pulls the cable out and leaves the room. The game plays on. */
    fun leave() {
        val room = session
        unplug()
        session = null
        status = null
        job?.cancel()
        job = null
        room?.leave()
    }

    fun forget() { problem = null }

    /** What is going on, in a line. */
    fun line(now: NetplayStatus): String = when (now.phase) {
        NetplayPhase.OPENING -> "Opening a room for the cable…"
        NetplayPhase.WAITING -> "Cable room ${now.code} · waiting for a friend"
        NetplayPhase.FINDING -> "Looking for the room…"
        NetplayPhase.FOUND, NetplayPhase.CONNECTING, NetplayPhase.SYNCING -> "Plugging in…"
        NetplayPhase.PLAYING -> "Linked with ${now.players.filterKeys { it != now.slot }.values.joinToString()}" +
            (now.game?.title?.let { " · $it" } ?: "")
        NetplayPhase.ENDED -> now.problem ?: "The cable is out."
    }
}
