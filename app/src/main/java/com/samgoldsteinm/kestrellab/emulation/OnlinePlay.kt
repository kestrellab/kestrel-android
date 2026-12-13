package com.samgoldsteinm.kestrellab.emulation

import android.os.Build
import android.provider.Settings
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.samgoldsteinm.kestrellab.App
import com.samgoldsteinm.kestrellab.KestrelApp
import com.samgoldsteinm.kestrellab.Prefs
import com.samgoldsteinm.kestrellab.BuildConfig
import com.samgoldsteinm.kestrellab.library.Game
import com.samgoldsteinm.kestrellab.library.GameSystem
import com.samgoldsteinm.kestrellab.library.Library
import com.samgoldsteinm.kestrellab.netplay.GameDescription
import com.samgoldsteinm.kestrellab.netplay.NetPad
import com.samgoldsteinm.kestrellab.netplay.NetplayGame
import com.samgoldsteinm.kestrellab.netplay.NetplayPhase
import com.samgoldsteinm.kestrellab.netplay.NetplaySession
import com.samgoldsteinm.kestrellab.netplay.NetplayStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Playing with friends by room code (docs/netplay.md): the part the screens and the game see. Main thread. */
object OnlinePlay {
    /**
     * The consoles whose emulator is built from the same source with the same patches here, on the iPhone and on
     * Windows, so that all of them run the same frames. Their names on the wire are the core's library.
     */
    /**
     * Consoles added with builds (docs/online-cores.md, section 1): measured the same on all three apps. Played only with a
     * device that names its build and has this one, because an older app may have another revision or patches.
     */
    private val newer = setOf(GameSystem.Atari2600, GameSystem.ColecoVision, GameSystem.Intellivision, GameSystem.Atari5200)

    val systems = setOf(GameSystem.Nes, GameSystem.Snes, GameSystem.Genesis, GameSystem.GameBoy, GameSystem.GameBoyColor, GameSystem.GameBoyAdvance,
        GameSystem.Sg1000, GameSystem.MasterSystem, GameSystem.GameGear, GameSystem.PcEngine, GameSystem.NeoGeoPocket, GameSystem.WonderSwan,
        GameSystem.Lynx, GameSystem.VirtualBoy, GameSystem.Atari7800) + newer


    /**
     * This device's build of a console's emulator (docs/online-cores.md, section 1): the core, its revision from the scripts in cores,
     * the patch set every app has the same (`k1`) and the processor mode. Only interpreters here so far.
     */
    fun build(system: GameSystem): String? = BuildConfig.CORE_REVISIONS.split(',').firstOrNull { it.startsWith("${system.core}=") }
        ?.substringAfter('=')?.let { "${system.core}_libretro@$it+k1:interp" }

    /** The room, while there is one. */
    var status by mutableStateOf<NetplayStatus?>(null)
        private set
    /** Reading the game, or looking for the friend's game here. */
    var busy by mutableStateOf<String?>(null)
        private set
    /** Why the last room ended or never began. */
    var problem by mutableStateOf<String?>(null)
        private set

    private var session: NetplaySession? = null
    private var job: Job? = null

    /** The player's name as friends see it: their own choice, or this device's. */
    val name: String get() = Prefs.playerName.trim().ifEmpty {
        runCatching { Settings.Global.getString(KestrelApp.context.contentResolver, Settings.Global.DEVICE_NAME) }.getOrNull()?.takeIf { it.isNotBlank() } ?: Build.MODEL
    }

    /** Between the network's session and the game. */
    private class Seat(private val session: NetplaySession) : Room, NetplayGame {
        override fun before() = session.before(this)
        override fun after() = session.after()
        override fun pads(into: IntArray) {
            into.fill(0)
            session.pads().forEachIndexed { port, pad ->
                if (pad == null || port > 3) return@forEachIndexed
                into[port * 5] = pad.buttons
                into[port * 5 + 1] = pad.lx.toInt()
                into[port * 5 + 2] = pad.ly.toInt()
                into[port * 5 + 3] = pad.rx.toInt()
                into[port * 5 + 4] = pad.ry.toInt()
            }
        }
        override fun state() = Native.state()
        // ClownMDEmu writes its structures as they lie in memory, laid out differently on each kind of device: a state of
        // another size is from one of those, and is refused rather than read wrongly. Other emulators' sizes may vary.
        override fun load(state: ByteArray) = (!Native.coreName().startsWith("ClownMDEmu") || state.size == Native.state()?.size) && Native.takeState(state)
        override fun runQuietly() = Native.runQuietly()
        override fun pad(): NetPad = Pads.first.let { NetPad(it[0], it[1].toShort(), it[2].toShort(), it[3].toShort(), it[4].toShort()) }
    }

    private fun describe(game: Game): GameDescription {
        // As it is inside its zip, so a friend's unpacked copy is the same game.
        val data = Library.read(game)
        val identity = GameDescription.identify(data.size.toLong()) { data.inputStream() }
        return GameDescription(game.title, game.system.id, identity.sha256, identity.contentKey, data.size.toLong(), "${game.system.core}_libretro", build = build(game.system))
    }

    /** Opens a room and starts the game in it; the code is shown over the game. */
    fun host(game: Game) {
        if (App.playing != null || busy != null) return
        leave()
        problem = null
        busy = "Getting the game ready…"
        job = KestrelApp.scope.launch {
            val description = try {
                withContext(Dispatchers.IO) { describe(game) }
            } catch (stopped: CancellationException) {
                throw stopped
            } catch (_: Exception) {
                busy = null
                problem = "This game's file can't be opened."
                return@launch
            }
            busy = null
            if (App.playing != null) return@launch
            val room = NetplaySession.host(description, name)
            session = room
            Session.play(game, online = Session.Online(Seat(room), true, emptyMap(),
                started = { options, rate -> room.attach(options, rate.toDouble()) }, failed = { leave() }, left = { leave() },
                waits = { status?.phase == NetplayPhase.WAITING }))
            follow(room)
        }
    }

    fun join(code: String) {
        if (App.playing != null || busy != null) return
        leave()
        problem = null
        val room = NetplaySession.join(code, name)
        session = room
        job = KestrelApp.scope.launch { follow(room) }
    }

    private suspend fun follow(room: NetplaySession) {
        var looked = false
        room.status.collect { next ->
            if (session !== room) return@collect
            status = next
            // Back to finding: the host is changing emulator, and its second welcome is to be looked at again.
            if (next.phase == NetplayPhase.FINDING) looked = false
            if (next.phase == NetplayPhase.FOUND && !looked) {
                looked = true
                open(room, next.game ?: return@collect)
            }
            if (next.phase == NetplayPhase.ENDED) {
                val why = next.problem
                session = null
                status = null
                busy = null
                problem = why
                if (App.playing != null && Session.online != null) {
                    Session.endOnline()
                    App.notice = (why ?: "The room was closed.").trimEnd('.') + ". You're playing on alone."
                }
            }
        }
    }

    /** The host's game, if the player has it: the same file, whatever it is called. */
    private suspend fun open(room: NetplaySession, wanted: GameDescription) {
        val system = GameSystem.of(wanted.system)
        if (system == null || system !in systems || !wanted.core.equals("${system.core}_libretro", ignoreCase = true)) {
            return room.decline("their device can't play this console online yet", "${wanted.title} can't be played online on this device yet.")
        }
        busy = "Looking for ${wanted.title} in your library…"
        val found = try {
            withContext(Dispatchers.IO) {
                // The same size first: usually the right one, found without reading the others.
                Library.games.filter { it.system == system }.sortedBy { it.size != wanted.size }.firstOrNull { game ->
                    isActive && try {
                        describe(game).sameGame(wanted)
                    } catch (error: Exception) {
                        Log.w("kestrel", "a game couldn't be compared", error)
                        false
                    }
                }
            }
        } finally {
            busy = null
        }
        if (session !== room) return
        val mine = build(system)
        when {
            found == null -> room.decline("they don't have the game", "To join, add your own copy of ${wanted.title} to your library. It has to be exactly the same game file.")
            // The game first, then the emulator: a host with several can change to this one.
            system in newer && wanted.build == null ->
                room.decline("their device needs a newer Kestrel Lab on yours for this console", "Your friend needs to update Kestrel Lab to play ${system.label} online with you.")
            wanted.build != null && mine != null && !wanted.build.equals(mine, ignoreCase = true) ->
                room.declineBuild(listOf(mine), "Your friend's device uses another version of the ${system.label} emulator, so you can't play together yet.")
            App.playing != null -> room.decline("they're playing another game", "Close the game you're playing, then join again.")
            else -> Session.play(found, fresh = true, online = Session.Online(Seat(room), false, wanted.options, started = { _, _ -> room.accept() },
                failed = { why -> room.decline("the game didn't start on their device", why) }, left = { leave() }))
        }
    }

    /** Leaves the room, or stops looking for one. The game, if it runs, is Session's business. */
    fun leave() {
        val room = session
        session = null
        status = null
        busy = null
        job?.cancel()
        job = null
        room?.leave()
    }

    fun forget() { problem = null }

    /** What is going on, in a line. */
    fun line(now: NetplayStatus): String {
        val others = now.players.filterKeys { it != now.slot }.values.joinToString()
        return when (now.phase) {
            NetplayPhase.OPENING -> "Opening a room…"
            NetplayPhase.WAITING -> "Room ${now.code} · waiting for a friend"
            NetplayPhase.FINDING -> "Joining the room…"
            NetplayPhase.FOUND -> "Getting ${now.game?.title ?: "the game"} ready…"
            NetplayPhase.CONNECTING -> "Connecting…"
            NetplayPhase.SYNCING -> if (now.host) "Sending the game…" else "Receiving the game…"
            NetplayPhase.PLAYING -> "Playing with $others · Player ${now.slot + 1}"
            NetplayPhase.ENDED -> now.problem ?: "The room is closed."
        }
    }
}
