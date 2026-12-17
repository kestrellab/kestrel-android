package com.samgoldsteinm.kestrellab.netplay

import java.nio.ByteBuffer
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.math.ceil
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

/**
 * A room: up to four devices running the same game from the same state, each frame only once everyone's buttons for it are here
 * (docs/netplay.md). The host is the hub. It speaks what Kestrel Lab on the iPhone (PCNetplaySession) and Windows
 * (NetplaySession) speak, byte for byte.
 *
 * [host] and [join] return at once and everything after shows in [status]. The emulation thread calls, for each frame:
 * [before], [pads], the frame, [after]. The socket's thread, the lobby's, a 15 ms ticker and the emulation thread share one lock,
 * and nothing that can wait for the network happens while it is held.
 */
class NetplaySession private constructor(private val hosting: Boolean, name: String, private val wanted: String?, game: GameDescription?, address: String,
                                         /** The lobby's version this device speaks: below 3 only for the self-test's stand-in for an older app. */
                                         private val version: Int = LOBBY_VERSION) {
    /** A room with a lobby: everyone joins first, then the host presses Start. */
    private val lobbyRoom = version >= LOBBY_VERSION
    private val name = name.trim().take(40).ifEmpty { "Android" }
    private val lock = Any()
    private val work = Executors.newCachedThreadPool { task -> Thread(task, "netplay-work").apply { isDaemon = true } }
    private val lobby = LobbyClient(address)
    internal val socket = NetSocket(::received)

    private val shown = MutableStateFlow(NetplayStatus(if (hosting) NetplayPhase.OPENING else NetplayPhase.FINDING, hosting, wanted, game = game))
    val status: StateFlow<NetplayStatus> = shown.asStateFlow()

    // ---- The room (everything below is under the lock) -------------------------------------------------------------

    private class Player(val slot: Int, val lobbyId: String, var name: String) {
        var candidates = emptyList<Endpoint>()
        var path: Endpoint? = null
        var relayed = false
        /** When to stop trying to connect; 0 until its addresses are known. */
        var until = 0L
        var heard = now()
        /** Milliseconds; below 0 until measured. */
        var roundTrip = -1.0
        var pinged = 0L
        var welcomed = false
        var hello = false
        /** A joiner's 10 hello waits for its lobby hello signal to be ahead of it (sayHelloSoon). */
        var helloLater = false
        var ready = false
        var inGame = false

        // The lobby (docs/online-cores.md, section 7), the host's.
        /** The controller this player has: their place in the game, which is their slot (seats aren't moved). */
        val seat get() = slot
        /** Message 23's, as last sent. */
        var lobbyStatus = "checking"
        var builds = emptyList<String>()
        var device = ""
        var need: String? = null
        /** A lobby app: said so in its lobby hello or by sending 23. */
        var lobbyApp = false
        /** When it said 10 hello without a word of the lobby yet; 0 otherwise. */
        var helloAt = 0L
        /** In the game under way: seated at Start, or let in after it. */
        var admitted = false
        /** On the way out (removed, or an older app): not listed. */
        var leaving = false

        // Messages that must arrive, in order.
        var sent = 0
        var next = 0
        val waiting = ArrayDeque<ByteArray>()
        val unanswered = LinkedHashMap<Int, Sent>()
        val early = HashMap<Int, ByteArray>()
        /** When it last took one. */
        var progress = now()

        /** The newest frame of this player's buttons that the host holds, on both sides. */
        var theirs = -1
        /** The host: the newest complete frame that this player holds. */
        var ours = -1

        /** The host: the frame this player last said its game differs at, and how often it may ask for ours. */
        var differed = 0
        val patience = Patience()
    }

    /**
     * How often a game that differs is sent again. Some cores keep a counter in their states that loading doesn't put
     * back, so every check differs though the games are the same. Each sending stops the game for a moment: when the last
     * one didn't help, the next waits twice as long. One that did help starts this over.
     */
    private class Patience {
        private var wait = 0L
        private var asked = 0L

        fun allows(helped: Boolean): Boolean {
            val now = now()
            if (helped) wait = 0
            if (now - asked < wait) return false
            asked = now
            wait = if (wait == 0L) 20 * SECOND else wait * 2
            return true
        }
    }

    private class Sent(val packet: ByteArray, var at: Long)

    private val players = arrayOfNulls<Player>(PLAYERS)
    private val names = arrayOfNulls<String>(PLAYERS)
    private var code = wanted
    private var game = game
    private var slot = 0
    private var token = if (hosting) SecureRandom().nextInt(Int.MAX_VALUE) else 0
    private var hostId: String? = null
    private var closed = false
    private var lobbyOpen = false
    /** The lobby has let this device in, even if it has gone since. */
    private var entered = false
    private var notice: String? = null
    /** Addresses known, or given up on. */
    private var gathered = false
    private var attached = false
    private var accepted = false
    private var greeted = false
    /** When this joiner's lobby hello signal went out (now()); 0 before. */
    private var greetedAt = 0L
    private var frameRate = 60.0
    private var joinBy = now() + 30 * SECOND
    /** The joiner: the host can change emulator (its welcome said v 2), and this device is waiting for its second welcome. */
    private var twoWay = false
    private var waitingForBuild = false

    // ---- The lobby (docs/online-cores.md, section 7) --------------------------------------------------------------

    /** The joiner: the host's welcome said v 3, so everyone waits in its lobby until its Start. */
    private var lobbyHost = false
    /** The host has pressed Start (a joiner: the host's 22 said so). An older app's room is under way from the start. */
    private var begun = hosting && !lobbyRoom
    /** The build the room plays on, chosen at Start. */
    private var roomBuild: String? = null
    /** The joiner: its own 23, and the room as the host's last 22 listed it. */
    private var myStatus = "checking"
    private var myBuilds = emptyList<String>()
    private var myNeed: String? = null
    private var seats = emptyList<LobbySeat>()
    /** The joiner: the host has started the game with this device (its 12 or 20 came). */
    private var admittedHere = false
    /** The host: the last 22 sent, so it goes again only when something changed. */
    private var lobbySent: String? = null

    // ---- Frames ----------------------------------------------------------------------------------------------------

    private var generation = 0
    private var delay = 0
    private var frame = 0
    private var nextLocal = 0
    /** The newest frame with everyone's buttons. */
    private var confirmed = -1
    private var mask = 1
    private val buttons = Array(PLAYERS) { IntArray(RING) }
    private val axes = Array(PLAYERS) { ShortArray(RING * 4) }
    private val frameOf = Array(PLAYERS) { IntArray(RING) { -1 } }
    private val maskOf = IntArray(RING)
    /** Only the emulation thread's. */
    private var current = arrayOfNulls<NetPad>(PLAYERS)

    private var syncing = false
    /** The host's state is to be taken before its next frame (a large console's: its save package). */
    private var take = false
    /** A large console: the start to make here before the next frame (generation, saves, clock), and whether it is made. */
    private var restartFor: Triple<Int, Map<String, ByteArray>, Long>? = null
    private var selfReady = false
    /** The joiner: the console's clock of the start whose pieces are arriving; null for a state's. */
    private var startClock: Long? = null
    /** A state to load, and the generation it is for. */
    private var arrived: Pair<Int, ByteArray>? = null
    private var chunks: Array<ByteArray?>? = null
    private var chunksLeft = 0
    private var stateSize = 0
    private var loadedOnce = false
    private val ourChecks = HashMap<Int, ByteArray>()
    private val hostChecks = HashMap<Int, ByteArray>()
    private var checked = 0
    /** The memory check: the last frame whose piece was taken, and the fingerprints of this window's pieces so far. */
    private var pieced = -1
    private val pieces = MessageDigest.getInstance("SHA-1")
    /** The joiner: a check has matched since the game was last asked for. */
    private var matched = false
    private val patience = Patience()
    private var resynced = 0L
    private var stalled = 0L
    private var stallShown = false
    /** Message types already said not to be understood: each is logged once. */
    private val unknown = HashSet<Int>()

    // The ticker's.
    private var probed = 0L
    private var inputsSent = 0L
    private var showed = 0L

    init {
        log(if (hosting) "opening a room for ${describe(game)}" else "joining room $wanted")
        names[0] = if (hosting) this.name else null
        if (hosting) start(0, 1)
        thread(name = "netplay-lobby", isDaemon = true) { enter() }
        thread(name = "netplay-tick", isDaemon = true) { while (tick()) Thread.sleep(15) }
    }

    // ---- What the app calls ----------------------------------------------------------------------------------------

    /** The host's core is running: its options go to whoever joins. Friends who came earlier have been waiting for this. */
    fun attach(options: Map<String, String>, frameRate: Double) {
        synchronized(lock) {
            game = game?.copy(options = options)
            if (frameRate > 1) this.frameRate = frameRate
            attached = true
            log("the game is running here: ${options.size} options go to whoever joins, at ${"%.2f".format(java.util.Locale.US, frameRate)} frames a second")
            show()
        }
        welcome()
    }

    /**
     * The joiner's game is open, with the host's options: connect. `builds` are the emulator builds this device has for the
     * console, its own first: in a lobby they go to the host as this device's 23 "ready".
     */
    fun accept(builds: List<String> = emptyList()) {
        synchronized(lock) {
            if (closed || hosting || accepted || players[0] == null) return
            accepted = true
            syncing = true
            log(if (lobbyHost) "the host's game is open here" else "the host's game is open here: connecting")
            if (lobbyHost && myStatus != "ready") setStatus("ready", builds, null)
            show()
        }
        answer()
    }

    /**
     * The joiner, in a lobby: this device has the game and can play it. Its game opens only when the host's first 12 begin
     * or 20 start arrives ([Lobby.waiting] turns false), and then [accept] (docs/online-cores.md, section 7).
     */
    fun ready(builds: List<String>) {
        log("in the lobby: ready, with ${builds.joinToString().ifEmpty { "no build named" }}")
        synchronized(lock) {
            if (closed || hosting) return
            setStatus("ready", builds, null)
            show()
        }
    }

    /** The joiner, in a lobby: welcomed by a host with a lobby (its welcome said v 3). */
    val lobbied: Boolean get() = synchronized(lock) { lobbyHost }

    /**
     * The joiner, in a lobby: this device can't play yet, and stays in the room so the host sees why. `status` is message
     * 23's (missing, file, bios, old), `need` the system file missing, `problem` what this player reads.
     */
    fun report(status: String, builds: List<String>, problem: String, need: String? = null) {
        log("in the lobby, not ready: $status${need?.let { " ($it)" }.orEmpty()}")
        synchronized(lock) {
            if (closed || hosting) return
            setStatus(status, builds, need)
            tell(problem)
        }
    }

    private fun setStatus(status: String, builds: List<String>, need: String?) {
        myStatus = status
        myBuilds = builds
        myNeed = need
        val host = players[0]
        if (host != null && host.hello) host.waiting.addLast(statusMessage())
    }

    /** Message 23, this device's status in the lobby. */
    private fun statusMessage(): ByteArray {
        val json = buildJsonObject {
            put("status", myStatus)
            put("builds", buildJsonArray { myBuilds.forEach { add(it) } })
            put("device", DEVICE)
            myNeed?.let { put("need", it) }
        }.toString().toByteArray()
        return message(STATUS, json.size) { put(json) }
    }

    /**
     * The host's Start (and a large console's Restart with everyone): everyone seated and ready plays, on the build they all
     * have. Null once started; otherwise why not, for the player.
     */
    fun begin(): String? {
        synchronized(lock) {
            if (closed || !hosting) return null
            val seated = players.filterNotNull().filter { !it.leaving }
            if (seated.none { it.hello }) return "No one has joined yet. Give your friends the room code."
            seated.firstOrNull { !it.hello || it.lobbyStatus != "ready" }?.let { return "${it.name} isn't ready yet." }
            // Our own default if everyone has it, else the first of ours that everyone has: this device has only one.
            val ours = listOfNotNull(game?.build)
            val build = ours.firstOrNull { mine -> seated.all { player -> player.builds.any { it.equals(mine, ignoreCase = true) } } }
            if (ours.isNotEmpty() && build == null) {
                val apart = seated.filter { player -> ours.none { mine -> player.builds.any { it.equals(mine, ignoreCase = true) } } }
                return "${apart.joinToString { it.name }} and you have no emulator in common for ${consoleName(game?.system)}."
            }
            if (begun && large() && seated.all { it.admitted }) return null
            log("Start: ${seated.size + 1} players, on ${build ?: "the console's emulator"}${if (begun) " (again, with everyone)" else ""}")
            begun = true
            roomBuild = build
            for (player in seated) player.admitted = true
            tell(if (large()) "Starting the match…" else "Sending the game…")
            again()
            return null
        }
    }

    /** The host, before Start: a player leaves the room (18 leave), told why by the lobby. */
    fun remove(slot: Int) {
        val player = synchronized(lock) { players.getOrNull(slot)?.takeIf { hosting && !it.inGame && !it.leaving } ?: return }
        log("player ${slot + 1} is removed from the lobby")
        refuse(player, "The host removed you from the room.")
    }

    /**
     * An app from before the lobby (no "v": 3 in its hello signal), or a room that is the self-test's stand-in for one: for
     * now it plays the old way, its hello starting the game at once (docs/online-cores.md, section 7).
     */
    private fun oldWay(from: Player) {
        if (large() && begun && lobbyRoom) {
            log("player ${from.slot + 1}'s app has no lobby, and the match has begun")
            return refuse(from, "The match has begun. Ask the host to start again to join.")
        }
        if (lobbyRoom) log("player ${from.slot + 1}'s app has no lobby: it plays at once, the old way")
        from.admitted = true
        if (lobbyRoom && !begun) {
            // That starts the room: whoever is ready in the lobby plays too.
            begun = true
            roomBuild = game?.build
            for (player in players) if (player != null && player.hello && !player.leaving && player.lobbyStatus == "ready") player.admitted = true
        }
        tell(if (large()) "${from.name} joined. Starting the match…" else "${from.name} joined. Sending the game…")
        again()
    }

    /** Off the lock: the lobby tells them why, then the room lets them go. */
    private fun refuse(player: Player, why: String) {
        synchronized(lock) { if (player.leaving) return; player.leaving = true; show() }
        run {
            lobby.signal(player.lobbyId, buildJsonObject { put("kind", "full"); put("why", why) })
            // The lobby's word first: the room's goodbye says nothing of why.
            Thread.sleep(400)
            synchronized(lock) {
                if (closed || players[player.slot] !== player) return@synchronized
                goodbye(player)
                players[player.slot] = null
                show()
            }
        }
    }

    /** The joiner can't play the host's game. `why` is for the host to read ("they don't have the game"), `problem` for here. */
    fun decline(why: String, problem: String? = null, code: String? = null) {
        val (to, connected) = synchronized(lock) { hostId to (players[0]?.path != null) }
        log("can't join: $why${code?.let { " (code $it)" }.orEmpty()}")
        end(problem) {
            if (to != null) lobby.signal(to, buildJsonObject { put("kind", "no"); put("why", why); code?.let { put("code", it) } })
            // Connected already (a lobby's joiner): the host reads why before the goodbye, which says nothing of it.
            if (connected) Thread.sleep(300)
        }
    }

    /**
     * The joiner has the game but not the host's emulator build: `can` is every build it has for this console, best first. A
     * host that can change waits for the answer, and this device stays for a minute for its second welcome.
     */
    fun declineBuild(can: List<String>, problem: String) {
        log("another emulator build than the host's; this device has ${can.joinToString()}")
        val (to, stay) = synchronized(lock) {
            val stay = twoWay && !closed
            if (stay) {
                waitingForBuild = true
                joinBy = now() + 60 * SECOND
                players[0] = null
                tell("Asking the host to change to an emulator this device has…")
            }
            hostId to stay
        }
        val message = buildJsonObject {
            put("kind", "no"); put("why", "their device has another emulator for this console"); put("code", "core")
            put("can", buildJsonArray { can.forEach { add(it) } })
        }
        if (stay) run { if (to != null) lobby.signal(to, message) } else end(problem) { if (to != null) lobby.signal(to, message) }
    }

    /** Leaves the room. From any thread. */
    fun leave() {
        if (synchronized(lock) { !closed }) log("this player left the room")
        end(null)
    }

    /**
     * Before each frame. 0: not yet, ask again in a moment. 1: run one. 2: run one, then ask again at once, because this game is
     * behind. Never waits for the network. Once the room has ended the answer is 1, with this device as player 1.
     */
    fun before(game: NetplayGame): Int {
        val taking: Int
        val loading: Pair<Int, ByteArray>?
        synchronized(lock) {
            if (closed) return alone(game)
            // The host's game waits in the lobby until Start, after a moment's running so that it has a state to give.
            if (hosting && !begun && frame >= LOBBY_FRAMES) return 0
            taking = if (take) generation else -1
            take = false
            loading = arrived
            arrived = null
        }
        if (taking >= 0) { if (large()) startMatch(game, taking) else give(game, taking) }
        if (loading != null) load(game, loading.first, loading.second)
        val starting = synchronized(lock) { restartFor.also { restartFor = null } }
        if (starting != null) log("starting the game again for the match (generation ${starting.first}): ${starting.second.size} saves, ${starting.second.values.sumOf { it.size } / 1024} KB, clock ${starting.third}")
        if (starting != null && !game.restart(starting.second, starting.third) { restarted(starting.first) }) {
            end("This game can't be started again for a match")
            return alone(game)
        }

        // A fingerprint of the game every 300 frames, to find one that has drifted; for consoles checked by memory, a piece of
        // the memory every frame and a fingerprint of the pieces every 120 (docs/online-cores.md, section 4, "21 memory").
        val memory = synchronized(lock) { this.game?.let(::checkedByMemory) ?: false }
        val every = synchronized(lock) { if (this.game?.let(::stateEvery600) == true) STATE_EVERY else CHECK_EVERY }
        val check = synchronized(lock) { if (!closed && !syncing && mask != 1 && frame > checked && frame % every == 0 && !memory) frame else -1 }
        val print = if (check >= 0) game.state()?.let { MessageDigest.getInstance("SHA-1").digest(it).copyOf(8) } else null
        val piece = synchronized(lock) { if (memory && !closed && !syncing && mask != 1 && frame > pieced) frame else -1 }
        val window = if (piece >= 0) {
            val bytes = game.memoryPiece(piece % MEMORY_PIECES, MEMORY_PIECES)
            pieces.update(MessageDigest.getInstance("SHA-1").digest(bytes ?: ByteArray(0)))
            if (piece % MEMORY_PIECES == MEMORY_PIECES - 1) pieces.digest().copyOf(8) else null
        } else null

        synchronized(lock) {
            if (closed) return alone(game)
            if (syncing || (!hosting && !accepted)) return stall()
            if (check == frame) {
                checked = frame
                if (print != null && hosting) sendCheck(print) else if (print != null) { ourChecks[frame] = print; compare(frame) }
            }
            if (piece == frame) {
                pieced = frame
                if (window != null && hosting) sendMemory(frame + 1, window) else if (window != null) { ourChecks[frame + 1] = window; compare(frame + 1) }
            }
            if (nextLocal <= frame + delay) {
                val pad = game.pad()
                while (nextLocal <= frame + delay) hold(slot, nextLocal++, pad.buttons and (if (this.game?.system == "gamecube") -1 else 0x0FFFFFFF), pad.lx, pad.ly, pad.rx, pad.ry)
                if (hosting) confirm()
                sendInputs()
            }
            if (frame > confirmed) return stall()
            val at = frame % RING
            current = Array(PLAYERS) { p ->
                if (maskOf[at] and (1 shl p) == 0 || frameOf[p][at] != frame) null
                else NetPad(buttons[p][at], axes[p][at * 4], axes[p][at * 4 + 1], axes[p][at * 4 + 2], axes[p][at * 4 + 3])
            }
            stalled = 0
            stallShown = false
            return if (confirmed >= frame + delay + 2) 2 else 1
        }
    }

    /** Everyone's controllers for the frame [before] allowed, by player. Null where no one plays. */
    fun pads(): Array<NetPad?> = current

    /** After that frame. */
    fun after() { synchronized(lock) { if (!closed && !syncing) frame++ } }

    private fun alone(game: NetplayGame): Int {
        current = arrayOf(game.pad(), null, null, null)
        return 1
    }

    /** The host's state, for everyone. It loads the same one: cores keep a little outside their states. */
    private fun give(game: NetplayGame, taken: Int) {
        val state = game.state()?.takeIf(game::load)
        val packed = state?.let(::zip)
        synchronized(lock) {
            if (closed) return
            if (state == null || packed == null || state.size > MAX_STATE) {
                for (player in players) if (player != null) { goodbye(player); players[player.slot] = null }
                take = false
                start(0, 1)
                tell("This game can't be played online: its state can't be shared")
            } else if (taken == generation) {
                // Otherwise someone came or went meanwhile, and it is taken again.
                send(packed, state.size)
                go()
            }
        }
    }

    /** A large console's room: no state is sent, only the host's saves, and every device starts the game again from cold. */
    private fun large() = game?.let(::isLarge) ?: false

    /** The host: the save package and the clock, for everyone; this device starts again too. */
    private fun startMatch(game: NetplayGame, taken: Int) {
        val files = game.savePackage()
        val whole = runCatching { pack(files) }.getOrNull()
        val clock = System.currentTimeMillis() / 1000
        synchronized(lock) {
            if (closed || taken != generation) return
            if (whole == null || whole.size > MAX_PACKAGE) {
                for (player in players) if (player != null) { goodbye(player); players[player.slot] = null }
                start(0, 1)
                return tell("This game's saves are too large to start a match with")
            }
            val packed = zip(whole)
            val count = if (whole.isEmpty()) 0 else (packed.size + CHUNK - 1) / CHUNK
            send(packed, whole.size, message(START, 20) { putInt(generation); putInt(whole.size); putInt(count); putLong(clock) })
            restartFor = Triple(taken, files, clock)
        }
    }

    /** The game has started again for that start: the host counts itself ready, a joiner tells the host. */
    private fun restarted(at: Int) {
        synchronized(lock) {
            if (closed) return
            if (at != generation) return log("started again for generation $at, which is out of date")
            log("started again for the match, ready (generation $at)")
            if (hosting) { selfReady = true; go() } else players[0]?.waiting?.addLast(message(READY, 4) { putInt(at) })
        }
    }

    private fun load(game: NetplayGame, loaded: Int, state: ByteArray) {
        var fine = game.load(state)
        if (fine && !loadedOnce) {
            // What a core keeps outside its state comes from the frame before. Now that is the host's too.
            game.runQuietly()
            fine = game.load(state)
            loadedOnce = true
        }
        if (!fine) return end("The host's game didn't load on this device. Its emulator may keep its games differently on the host's kind of device")
        synchronized(lock) {
            // For the one that was loaded: a newer one may be on its way already.
            if (!closed) players[0]?.waiting?.addLast(message(READY, 4) { putInt(loaded) })
        }
    }

    private fun stall(): Int {
        val now = now()
        if (stalled == 0L) stalled = now
        if (!stallShown && now - stalled > 3 * SECOND / 2 && (hosting || accepted) && (hosting || !lobbyHost || admittedHere)) {
            stallShown = true
            tell(
                when {
                    !syncing -> "Waiting for ${missing().joinToString { it.name }}…"
                    hosting -> "Sending the game…"
                    players[0]?.path != null -> "Receiving the game…"
                    else -> "Connecting…"
                },
            )
        }
        return 0
    }

    private fun missing(): List<Player> {
        if (!hosting) return listOfNotNull(players[0])
        val next = confirmed + 1
        return players.filterNotNull().filter { it.inGame && frameOf[it.seat][next % RING] != next }
    }

    // ---- The lobby -------------------------------------------------------------------------------------------------

    private fun enter() {
        try {
            val room = wanted ?: lobby.newRoom()
            if (!room.matches(CODE)) return end("A room code has six letters and numbers")
            synchronized(lock) { code = room }
            lobby.connect(room, name)
        } catch (error: java.io.IOException) {
            log("the lobby: $error")
            return end("The lobby didn't answer. Check the internet connection and try again.")
        }
        synchronized(lock) { lobbyOpen = !closed; entered = true; show() }
        log("in the lobby: room ${synchronized(lock) { code }}")
        lobby.listen(::heard)
        log("the lobby's connection closed")
        val lost = synchronized(lock) {
            lobbyOpen = false
            if (hosting && !closed) tell("The lobby has gone, so no one else can join")
            show()
            !hosting && players[0]?.path == null
        }
        if (lost) end("The connection to the lobby was lost")
    }

    private fun heard(message: JsonObject) {
        val type = message.text("t")
        if (type != "signal") log("the lobby: ${type ?: "a message without a type"}")
        when (type) {
            "joined" -> {
                val me = message.text("you")
                synchronized(lock) { if (!hosting) hostId = message.text("host") }
                if (!hosting && message.text("host") == me) return end("No one is in that room. Check the code with your friend.")
                run { gather((message["iceServers"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>()) }
            }
            "peer" -> if (hosting) arrive(message.text("id") ?: return, message.text("name") ?: "Player")
            "left" -> {
                val id = message.text("id")
                val gone = synchronized(lock) {
                    // Someone who left before connecting. After that the connection itself tells.
                    if (hosting) players.firstOrNull { it != null && it.lobbyId == id && it.path == null }?.let { players[it.slot] = null; tell("${it.name} left") }
                    show()
                    !hosting && id == hostId && players[0]?.path == null
                }
                if (gone) end("The host left")
            }
            "full" -> end("That room is full")
            "signal" -> signalled(message.text("from") ?: return, message["data"] as? JsonObject ?: return)
        }
    }

    /** The host: someone is at the door. */
    private fun arrive(id: String, theirName: String) {
        val (full, why) = synchronized(lock) {
            if (closed) return
            // Late friends too: a large console's wait in the lobby for the host's Restart with everyone.
            val free = (1 until PLAYERS).firstOrNull { players[it] == null }
            if (free != null) {
                players[free] = Player(free, id, theirName)
                tell("$theirName is joining…")
            }
            (free == null) to null
        }
        if (full) run { lobby.signal(id, buildJsonObject { put("kind", "full"); why?.let { put("why", it) } }) } else welcome()
    }

    /** The host: what to play and where to find this device, to everyone who hasn't had it, once both are known. */
    private fun welcome() {
        val messages = synchronized(lock) {
            val game = game
            if (closed || !hosting || !gathered || !attached || game == null) return
            players.filterNotNull().filter { !it.welcomed }.map { player ->
                player.welcomed = true
                log("welcoming player ${player.slot + 1} to ${describe(game)}")
                player.lobbyId to buildJsonObject {
                    put("kind", "welcome")
                    put("v", minOf(version, LOBBY_VERSION))
                    put("slot", player.slot)
                    put("token", token)
                    put("game", game.json())
                    put("candidates", addresses())
                    put("host", name)
                }
            }
        }
        for ((id, message) in messages) run { lobby.signal(id, message) }
    }

    /**
     * The joiner's 10 hello, once its path to the host is open. In a lobby room it goes 300 ms after the lobby's hello
     * signal (which says "v": 3), so the host never meets this device's 10 first and takes it for an older app.
     */
    private fun sayHelloSoon(player: Player) {
        fun ripe() = !lobbyRoom || (greetedAt != 0L && now() - greetedAt >= 300 * SECOND / 1000)
        if (ripe()) return sayHello(player)
        if (player.helloLater) return
        player.helloLater = true
        run {
            val until = now() + 10 * SECOND
            while (true) {
                Thread.sleep(50)
                synchronized(lock) {
                    if (closed || players[player.slot] !== player || player.hello) return@run
                    if (ripe() || now() > until) return@run sayHello(player)
                }
            }
        }
    }

    private fun sayHello(player: Player) {
        if (player.hello) return
        player.hello = true
        player.waiting.addLast(message(HELLO, 0) + name.toByteArray())
        if (lobbyHost) player.waiting.addLast(statusMessage())
        // Why this device can't play, once said, stays what the player reads.
        if (!lobbyHost || myStatus == "checking" || myStatus == "ready") tell(if (lobbyHost) "In ${player.name}'s room${if (player.relayed) " through the relay" else ""}" else
            "Connected to ${player.name}${if (player.relayed) " through the relay" else ""}. Receiving the game…")
    }

    /** The joiner: ready to connect, and where to find this device. */
    private fun answer() {
        val to = synchronized(lock) {
            // In a lobby this device connects first, game or not, so the host sees how it is getting on.
            if (closed || !(accepted || lobbyHost) || !gathered || greeted) return
            greeted = true
            greetedAt = now()
            players[0]?.until = now() + 25 * SECOND
            hostId ?: return
        }
        run { lobby.signal(to, buildJsonObject { put("kind", "hello"); if (lobbyRoom) put("v", LOBBY_VERSION); put("candidates", addresses()) }) }
    }

    private fun signalled(from: String, data: JsonObject) {
        val reach: List<Endpoint>
        when (data.text("kind")) {
            "welcome" -> {
                if (hosting) return
                val theirs = data["game"] as? JsonObject ?: return end("The host's game couldn't be read")
                synchronized(lock) {
                    if (closed || players[0] != null) return
                    // A second welcome only from the same host, for the same place.
                    if (waitingForBuild && (from != hostId || data.text("slot")?.toIntOrNull() != slot)) return
                    waitingForBuild = false
                    twoWay = data.text("v") == "2"
                    lobbyHost = lobbyRoom && (data.text("v")?.toIntOrNull() ?: 1) >= LOBBY_VERSION
                    val host = Player(0, from, data.text("host") ?: "Host")
                    host.candidates = candidates(data)
                    reach = host.candidates
                    hostId = from
                    slot = data.text("slot")?.toIntOrNull()?.takeIf { it in 1 until PLAYERS } ?: 1
                    token = data.text("token")?.toIntOrNull() ?: 0
                    players[0] = host
                    names[0] = host.name
                    names[slot] = name
                    game = GameDescription.from(theirs)
                    log("the host's welcome (v ${data.text("v") ?: "1"}): ${describe(game)}, player ${slot + 1}, ${reach.size} addresses")
                    game?.options?.takeIf { it.isNotEmpty() }?.let { all -> log("the host's options: " + all.entries.sortedBy { it.key }.joinToString(", ") { "${it.key}=${it.value}" }) }
                    show()
                }
                if (synchronized(lock) { lobbyHost }) answer()
            }
            "full" -> return if (hosting) Unit else end(data.text("why")?.take(200) ?: "That room is full")
            "hello" -> synchronized(lock) {
                val player = players.firstOrNull { hosting && it?.lobbyId == from } ?: return
                log("player ${player.slot + 1} is connecting${if ((data.text("v")?.toIntOrNull() ?: 1) >= LOBBY_VERSION) " (a lobby app)" else ""}")
                if ((data.text("v")?.toIntOrNull() ?: 1) >= LOBBY_VERSION) player.lobbyApp = true
                player.candidates = candidates(data)
                reach = player.candidates
                player.until = now() + 25 * SECOND
            }
            "no" -> {
                val (player, console) = synchronized(lock) {
                    val player = players.firstOrNull { hosting && it?.lobbyId == from } ?: return
                    players[player.slot] = null
                    log("player ${player.slot + 1} can't join: ${data.text("why").orEmpty()}${data.text("code")?.let { " (code $it)" }.orEmpty()}")
                    tell("${player.name} can't join: ${data.text("why").orEmpty()}")
                    player to game?.system
                }
                // This device has one build for each console, so there is nothing to change to.
                if (data.text("code") == "core") run {
                    lobby.signal(from, buildJsonObject { put("kind", "full"); put("why", "Your device and ${name}'s have no emulator in common for ${consoleName(console)}.") })
                }
                return
            }
            else -> return log("a lobby signal not understood: ${data.text("kind") ?: "no kind"}")
        }
        run { socket.permit(reach.filter { it.isPublic }) }
    }

    private fun candidates(data: JsonObject): List<Endpoint> =
        (data["candidates"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.let(Endpoint::parse) }.distinct().take(32)

    private fun addresses(): JsonArray = buildJsonArray { (socket.local() + listOfNotNull(socket.mapped, socket.relayed)).forEach { add(it.toString()) } }

    /** This device's internet address and its relay, for at most six seconds. */
    private fun gather(servers: List<JsonObject>) {
        val urls = servers.flatMap { server ->
            val all = (server["urls"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull } ?: listOfNotNull(server.text("urls"))
            all.map { it to server }
        }
        val tasks = urls.filter { it.first.startsWith("stun:", ignoreCase = true) }.take(2).map { (url, _) -> Runnable { NetSocket.resolve(url)?.let(socket::map) } } +
            Runnable {
                for ((url, server) in urls) {
                    if (!url.startsWith("turn:", ignoreCase = true)) continue
                    val place = NetSocket.resolve(url) ?: continue
                    val open = socket.allocate(place, server.text("username").orEmpty(), server.text("credential").orEmpty())
                    log(if (open) "the relay is ready" else "the relay didn't answer")
                    // It may have come after the other side's addresses did.
                    if (open) synchronized(lock) { players.filterNotNull().flatMap { it.candidates } }.filter { it.isPublic }.let { if (it.isNotEmpty()) socket.permit(it) }
                    break
                }
            }
        val done = java.util.concurrent.CountDownLatch(tasks.size)
        for (task in tasks) run { try { task.run() } finally { done.countDown() } }
        done.await(6, TimeUnit.SECONDS)
        synchronized(lock) { gathered = true }
        if (hosting) welcome() else answer()
    }

    // ---- Packets ---------------------------------------------------------------------------------------------------

    private inline fun packet(kind: Int, size: Int, fill: ByteBuffer.() -> Unit = {}): ByteArray {
        val packet = ByteArray(7 + size)
        packet.little().put(MARK).put(kind.toByte()).put(slot.toByte()).putInt(token).fill()
        return packet
    }

    private inline fun message(type: Int, size: Int, fill: ByteBuffer.() -> Unit = {}): ByteArray {
        val message = ByteArray(1 + size)
        message.little().put(type.toByte()).fill()
        return message
    }

    private fun send(to: Player, packet: ByteArray) { to.path?.let { socket.send(it, to.relayed, packet) } }

    private fun received(from: Endpoint, relayed: Boolean, data: ByteArray) {
        if (data.size < 7 || data[0] != MARK) return
        val body = data.little()
        synchronized(lock) {
            if (closed) return
            if (body.getInt(3) != token) {
                if (unknown.add(-1)) log("packets for another room (a different token): left unread")
                return
            }
            val sender = data[2].toInt()
            if (sender !in 0 until PLAYERS || (sender == 0) == hosting) return
            val player = players[sender] ?: return
            player.heard = now()
            val kind = data[1].toInt()
            // The first path that answers, until a direct one does.
            if ((kind == PROBE || kind == ANSWER) && (player.path == null || (player.relayed && !relayed))) {
                log("${if (player.path == null) "connected to" else "a direct path to"} player ${sender + 1}${if (relayed) " through the relay" else ""}")
                player.path = from
                player.relayed = relayed
                show()
            }
            body.position(7)
            when (kind) {
                PROBE, ANSWER -> {
                    if (kind == PROBE) socket.send(from, relayed, packet(ANSWER, 0))
                    if (!hosting && !player.hello) sayHelloSoon(player)
                }
                PING_PACKET -> if (body.remaining() >= 8) { val stamp = body.getLong(); send(player, packet(PONG_PACKET, 8) { putLong(stamp) }) }
                PONG_PACKET -> if (body.remaining() >= 8) {
                    val trip = (System.nanoTime() - body.getLong()) / 1e6
                    if (trip in 0.0..5000.0) player.roundTrip = if (player.roundTrip < 0) trip else player.roundTrip * 0.8 + trip * 0.2
                }
                TAKEN -> if (body.remaining() >= 4) { if (player.unanswered.remove(body.getInt()) != null) player.progress = now() }
                RELIABLE -> if (body.remaining() >= 4) {
                    val number = body.getInt()
                    send(player, packet(TAKEN, 4) { putInt(number) })
                    if (number < player.next || number > player.next + 4096) return
                    player.early.putIfAbsent(number, data.copyOfRange(11, data.size))
                    while (!closed && players[player.slot] === player) {
                        val message = player.early.remove(player.next) ?: break
                        player.next++
                        if (message.isNotEmpty()) understand(player, message)
                    }
                }
                INPUTS -> inputs(player, body)
                else -> if (unknown.add(1000 + kind)) log("a packet not understood: kind ${kind and 0xFF}, ${data.size} bytes")
            }
        }
    }

    private fun understand(from: Player, message: ByteArray) {
        val body = message.little()
        body.position(1)
        val left = body.remaining()
        when (message[0].toInt()) {
            HELLO -> if (hosting) {
                log("player ${from.slot + 1} is connected and said hello")
                from.hello = true
                from.name = message.decodeToString(1).take(40).ifEmpty { "Player" }
                if (!lobbyRoom) return oldWay(from)
                // The hello signal that says "v": 3 comes through the lobby, and may come after this: an app is taken as
                // older only when neither it nor a 23 has come a moment later (see tick).
                if (!from.lobbyApp) { from.helloAt = now(); return show() }
                // A seat in the lobby, nothing more: the game starts at the host's Start (docs/online-cores.md, section 7).
                tell("${from.name} is in the room")
                show()
            }
            STATUS -> if (hosting) {
                val json = runCatching { Json.parseToJsonElement(message.decodeToString(1)) as? JsonObject }.getOrNull() ?: return
                from.lobbyApp = true
                from.lobbyStatus = json.text("status")?.takeIf { it in STATUSES } ?: "checking"
                from.builds = (json["builds"] as? JsonArray).orEmpty().take(16).mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.take(120) }
                from.device = json.text("device")?.take(16).orEmpty()
                from.need = json.text("need")?.take(64)
                log("player ${from.slot + 1} in the lobby: ${from.lobbyStatus}, ${from.device.ifEmpty { "a device" }}, builds ${from.builds.joinToString().ifEmpty { "none" }}")
                // A small console's room takes a late friend into the game under way, once they can play it.
                if (begun && !large() && !from.admitted && !from.leaving && from.lobbyStatus == "ready" &&
                    (roomBuild == null || from.builds.any { it.equals(roomBuild, ignoreCase = true) })) {
                    from.admitted = true
                    tell("${from.name} joined. Sending the game…")
                    again()
                }
                show()
            }
            LOBBY -> if (!hosting) {
                val json = runCatching { Json.parseToJsonElement(message.decodeToString(1)) as? JsonObject }.getOrNull() ?: return
                roomBuild = json.text("build")
                begun = roomBuild != null || begun
                seats = (json["players"] as? JsonArray).orEmpty().take(PLAYERS).mapNotNull { item ->
                    val one = item as? JsonObject ?: return@mapNotNull null
                    val seat = one.text("seat")?.toIntOrNull()?.takeIf { it in 1..PLAYERS } ?: return@mapNotNull null
                    LobbySeat(seat, one.text("name")?.take(40) ?: "Player", one.text("device")?.take(16).orEmpty(), one.text("status")?.takeIf { it in STATUSES } ?: "checking",
                        you = seat - 1 == slot)
                }.sortedBy { it.seat }
                show()
            }
            BEGIN, START -> if (!hosting && left >= (if (message[0].toInt() == START) 20 else 12)) {
                admittedHere = true
                generation = body.getInt()
                stateSize = body.getInt()
                val count = body.getInt()
                startClock = if (message[0].toInt() == START) body.getLong() else null
                val most = if (startClock != null) MAX_PACKAGE else MAX_STATE
                log("the host is ${if (startClock != null) "starting the match" else "sending its game"}: generation $generation, ${stateSize / 1024} KB in $count pieces${startClock?.let { ", clock $it" }.orEmpty()}")
                if (stateSize !in (if (startClock != null) 0 else 1)..most || count !in 0..most / CHUNK + 1024) return end("The host's game can't be read")
                if (count == 0) {
                    // An empty package: no saves to start from.
                    if (stateSize != 0) return end("The host's game can't be read")
                    restartFor = Triple(generation, emptyMap(), startClock!!)
                    syncing = true
                    show()
                    return
                }
                chunks = arrayOfNulls(count)
                chunksLeft = count
                // One that came before and wasn't loaded yet is out of date.
                arrived = null
                syncing = true
                show()
            }
            PIECE -> if (!hosting && left >= 8 && body.getInt() == generation) {
                val all = chunks ?: return
                val index = body.getInt()
                if (index !in all.indices || all[index] != null) return
                all[index] = message.copyOfRange(9, message.size)
                if (--chunksLeft > 0) return
                chunks = null
                val packed = ByteArray(all.sumOf { it!!.size })
                all.fold(0) { at, piece -> piece!!.copyInto(packed, at); at + piece.size }
                val whole = unzip(packed, stateSize) ?: return end("The host's game didn't arrive whole")
                log("the host's ${if (startClock != null) "saves" else "game"} arrived whole (generation $generation)")
                val clock = startClock
                if (clock == null) arrived = generation to whole
                else restartFor = Triple(generation, unpack(whole) ?: return end("The host's saves can't be read"), clock)
            }
            READY -> if (hosting && left >= 4 && body.getInt() == generation) { log("player ${from.slot + 1} is ready (generation $generation)"); from.ready = true; go() }
            GO -> if (!hosting && left >= 6 && body.getInt() == generation) {
                val newDelay = body.get().toInt() and 0xFF
                val newMask = body.get().toInt()
                for (s in 0 until PLAYERS) {
                    if (newMask and (1 shl s) == 0 || !body.hasRemaining()) continue
                    val name = ByteArray(minOf(body.get().toInt() and 0xFF, body.remaining())).also(body::get)
                    names[s] = name.decodeToString()
                }
                if (newDelay >= RING / 2) return end("The host's game can't be read")
                log("go: generation $generation, $newDelay frames of delay, players ${(0 until PLAYERS).filter { newMask and (1 shl it) != 0 }.joinToString { "${it + 1}" }}")
                start(newDelay, newMask)
                tell("Playing with ${others()} · you're player ${seatHere() + 1}")
            }
            CHECK, MEMORY -> if (!hosting && left >= 16 && body.getInt() == generation) {
                val at = body.getInt()
                // Each console has one kind: a stray of the other kind (an older app's) is left unread.
                if ((message[0].toInt() == MEMORY) == (game?.let(::checkedByMemory) ?: false)) {
                    hostChecks[at] = message.copyOfRange(9, 17)
                    compare(at)
                }
            }
            RESYNC -> if (hosting && !syncing) {
                // Differing at one check after the other, from the first: sending it didn't help.
                val helped = frame - from.differed > CHECK_EVERY * 3 / 2
                from.differed = frame
                if (now() - resynced > 3 * SECOND && from.patience.allows(helped)) {
                    log("player ${from.slot + 1}'s game drifted; sending it again")
                    again()
                }
            }
            LEAVE -> { log(if (hosting) "player ${from.slot + 1} said goodbye" else "the host said goodbye"); drop(from, if (hosting) "${from.name} left" else "The host left") }
            else -> if (unknown.add(message[0].toInt())) log("a message not understood: type ${message[0].toInt() and 0xFF}, ${message.size} bytes")
        }
    }

    private fun others() = (0 until PLAYERS).filter { mask and (1 shl it) != 0 && it != seatHere() }.joinToString { nameAt(it) }

    /** This device's controller: its seat, which is its slot. */
    private fun seatHere() = if (hosting) 0 else slot

    /** Who has that controller. The host knows its players' seats; a joiner has the names the host's go gave. */
    private fun nameAt(port: Int): String = when {
        port == seatHere() -> name
        hosting -> players.firstOrNull { it != null && it.seat == port }?.name ?: names[port] ?: "Player"
        else -> names[port] ?: "Player"
    }

    // ---- Lockstep --------------------------------------------------------------------------------------------------

    private fun hold(player: Int, at: Int, pressed: Int, lx: Short, ly: Short, rx: Short, ry: Short) {
        val i = at % RING
        frameOf[player][i] = at
        buttons[player][i] = pressed
        val sticks = axes[player]
        sticks[i * 4] = lx
        sticks[i * 4 + 1] = ly
        sticks[i * 4 + 2] = rx
        sticks[i * 4 + 3] = ry
    }

    /** Frame 0 again, with everyone's first `delay` frames empty. */
    private fun start(newDelay: Int, newMask: Int) {
        delay = newDelay
        mask = newMask
        frame = 0
        checked = 0
        frameOf.forEach { it.fill(-1) }
        for (f in 0 until newDelay) {
            maskOf[f] = newMask
            for (p in 0 until PLAYERS) if (newMask and (1 shl p) != 0) hold(p, f, 0, 0, 0, 0, 0)
        }
        confirmed = newDelay - 1
        nextLocal = newDelay
        for (player in players) if (player != null) { player.theirs = newDelay - 1; player.ours = newDelay - 1; player.differed = 0 }
        ourChecks.clear()
        hostChecks.clear()
        pieced = -1
        pieces.reset()
        // How long the state took doesn't count against whoever is a frame late now.
        stalled = 0
        stallShown = false
        syncing = false
        show()
    }

    /** The host: everyone gets its game again, and no one's runs until all have it. */
    private fun again() {
        log("everyone gets the game again (generation ${generation + 1})")
        resynced = now()
        generation++
        syncing = true
        take = true
        selfReady = false
        // Those in the game: seated at Start, or let in since. The others wait in the lobby.
        for (player in players) if (player != null && player.hello && player.admitted) { player.ready = false; player.inGame = true; player.progress = now() }
        show()
    }

    private fun send(packed: ByteArray, size: Int, first: ByteArray? = null) {
        val count = if (first != null && size == 0) 0 else (packed.size + CHUNK - 1) / CHUNK
        val messages = listOf(first ?: message(BEGIN, 12) { putInt(generation); putInt(size); putInt(count) }) + List(count) { index ->
            val from = index * CHUNK
            val length = minOf(CHUNK, packed.size - from)
            message(PIECE, 8 + length) { putInt(generation); putInt(index); put(packed, from, length) }
        }
        for (player in players) if (player != null && player.inGame) player.waiting.addAll(messages)
        log("sending the game: ${size / 1024} KB, ${packed.size / 1024} KB packed")
    }

    /** The host: everyone has the state, so everyone starts. */
    private fun go() {
        val playing = players.filterNotNull().filter { it.inGame }
        if (!syncing || take || playing.any { !it.ready } || (large() && !selfReady)) return
        log("go: generation $generation, players ${(listOf(0) + playing.map { it.slot }).joinToString { "${it + 1}" }}, round trip ${playing.joinToString { if (it.roundTrip < 0) "unknown" else "${it.roundTrip.toInt()} ms" }}")
        val newMask = playing.fold(1) { all, player -> all or (1 shl player.seat) }
        val worst = playing.maxOfOrNull { if (it.roundTrip < 0) 60.0 else it.roundTrip } ?: 0.0
        val newDelay = if (playing.isEmpty()) 0 else (ceil(worst / 2 * frameRate / 1000).toInt() + 2).coerceIn(2, 8)
        val labels = (0 until PLAYERS).filter { newMask and (1 shl it) != 0 }.map { short(nameAt(it)) }
        val message = message(GO, 6 + labels.sumOf { it.size + 1 }) {
            putInt(generation).put(newDelay.toByte()).put(newMask.toByte())
            for (label in labels) put(label.size.toByte()).put(label)
        }
        for (player in playing) player.waiting.addLast(message)
        start(newDelay, newMask)
        if (playing.isNotEmpty()) tell("Playing with ${others()}${if (newDelay > 3) " · $newDelay frames of input delay" else ""}")
    }

    /** At most 60 bytes, and no half a letter at the end. */
    private fun short(text: String): ByteArray {
        var cut = text
        while (cut.toByteArray().size > 60) cut = cut.dropLast(if (cut.last().isLowSurrogate()) 2 else 1)
        return cut.toByteArray()
    }

    /** The host: frames with everyone's buttons are final. */
    private fun confirm() {
        while (true) {
            val next = confirmed + 1
            for (p in 0 until PLAYERS) if (mask and (1 shl p) != 0 && frameOf[p][next % RING] != next) return
            maskOf[next % RING] = mask
            confirmed = next
        }
    }

    /** From the first frame the other side hasn't said it has, so a lost packet costs nothing. */
    private fun sendInputs() {
        val to = if (hosting) confirmed else nextLocal - 1
        if (to < 0) return
        for (player in players) {
            if (player?.path == null || (hosting && !player.inGame)) continue
            // With nothing new, the newest again: the other side still learns what this one has.
            val from = maxOf((if (hosting) player.ours else player.theirs) + 1, to - 23, 0).coerceAtMost(to)
            var size = 9
            for (f in from..to) size += 1 + 12 * Integer.bitCount(if (hosting) maskOf[f % RING] else 1)
            send(
                player,
                packet(INPUTS, size) {
                    put(generation.toByte()).putInt(if (hosting) player.theirs else confirmed).putInt(from)
                    for (f in from..to) {
                        val i = f % RING
                        val who = if (hosting) maskOf[i] else 1 shl slot
                        put(who.toByte())
                        for (p in 0 until PLAYERS) {
                            if (who and (1 shl p) == 0) continue
                            putInt(buttons[p][i])
                            for (a in 0 until 4) putShort(axes[p][i * 4 + a])
                        }
                    }
                },
            )
        }
    }

    private fun inputs(from: Player, body: ByteBuffer) {
        if (syncing || body.remaining() < 9 || body.get() != generation.toByte()) return
        val has = body.getInt()
        if (hosting) from.ours = maxOf(from.ours, minOf(has, confirmed)) else from.theirs = maxOf(from.theirs, minOf(has, nextLocal - 1))
        var at = body.getInt()
        while (body.hasRemaining()) {
            val who = body.get().toInt() and (1 shl PLAYERS) - 1
            if (body.remaining() < 12 * Integer.bitCount(who)) return
            // The host takes only a player's own buttons; a joiner takes the host's whole frames.
            val fresh = if (hosting) at == from.theirs + 1 && at <= confirmed + RING / 2 && who and (1 shl from.slot) != 0 else at == confirmed + 1
            for (p in 0 until PLAYERS) {
                if (who and (1 shl p) == 0) continue
                val pressed = body.getInt()
                val lx = body.getShort()
                val ly = body.getShort()
                val rx = body.getShort()
                val ry = body.getShort()
                if (fresh && (!hosting || p == from.slot)) hold(p, at, pressed, lx, ly, rx, ry)
            }
            if (fresh && hosting) from.theirs = at else if (fresh) { maskOf[at % RING] = who; confirmed = at }
            at++
        }
        if (hosting) confirm()
    }

    private fun sendMemory(at: Int, print: ByteArray) {
        val message = message(MEMORY, 16) { putInt(generation).putInt(at).put(print) }
        for (player in players) if (player != null && player.inGame) player.waiting.addLast(message)
    }

    private fun sendCheck(print: ByteArray) {
        val message = message(CHECK, 16) { putInt(generation).putInt(frame).put(print) }
        for (player in players) if (player != null && player.inGame) player.waiting.addLast(message)
    }

    private fun compare(at: Int) {
        val ours = ourChecks[at] ?: return
        val theirs = hostChecks[at] ?: return
        ourChecks.remove(at)
        hostChecks.remove(at)
        if (ours.contentEquals(theirs)) {
            // The first check and then one every half minute or so: enough to see that a room stayed in step.
            if (!matched || at % (CHECK_EVERY * 6) == 0) log("in step at frame $at (${hex(ours)})")
            matched = true
            return
        }
        log("the games differ at frame $at (generation $generation): here ${hex(ours)}, the host's ${hex(theirs)}")
        // A large console's game is never sent again: the match is over.
        if (large()) return end("The two games no longer match. You're playing on alone.")
        if (!patience.allows(matched)) return
        matched = false
        log("this game drifted by frame $at; asking for the host's")
        players[0]?.waiting?.addLast(message(RESYNC, 0))
    }

    // ---- The ticker: connecting, sending again, giving up ------------------------------------------------------------

    /** False once the room is over. */
    private fun tick(): Boolean {
        synchronized(lock) {
            if (closed) return false
            val now = now()
            if (!hosting && players[0] == null && now > joinBy) {
                end(if (waitingForBuild) "The host's device didn't change to an emulator this one has." else "No one answered in that room. Check the code with your friend.")
                return false
            }
            val probe = now - probed > SECOND / 10
            if (probe) probed = now
            for (s in 0 until PLAYERS) {
                val player = players[s] ?: continue
                tend(player, now, probe)
                if (closed) return false
            }
            if (now - inputsSent > SECOND * 3 / 100 && !syncing && mask != 1) { inputsSent = now; sendInputs() }
            if (hosting && !syncing && stalled != 0L && now - stalled > 20 * SECOND) {
                stalled = now
                for (player in missing()) drop(player, "${player.name} stopped answering")
            }
            // Said hello without a word of the lobby, for 3 seconds: an older app, which plays the old way.
            if (hosting && lobbyRoom) for (player in players) if (player != null && player.hello && !player.lobbyApp && !player.admitted && !player.leaving &&
                player.helloAt != 0L && now - player.helloAt > 3 * SECOND) oldWay(player)
            if (now - showed > SECOND / 2) { showed = now; show() }
            return true
        }
    }

    private fun tend(player: Player, now: Long, probe: Boolean) {
        if (probe && now < player.until && (player.path == null || player.relayed)) {
            val knock = packet(PROBE, 0)
            for (candidate in player.candidates) {
                socket.send(candidate, false, knock)
                if (socket.relayed != null && candidate.isPublic) socket.send(candidate, true, knock)
            }
        }
        if (player.path == null) {
            if (player.until == 0L || now < player.until) return
            if (!hosting) return end("Couldn't connect to the host")
            log("couldn't connect to player ${player.slot + 1}")
            players[player.slot] = null
            return tell("Couldn't connect to ${player.name}")
        }
        if (now - player.heard > 10 * SECOND) return drop(player, "Lost the connection to ${player.name}")
        // Connected, but its game never becomes ready: the others shouldn't wait for ever.
        if (hosting && syncing && !take && player.inGame && !player.ready && now - player.progress > 45 * SECOND) return drop(player, "${player.name} stopped answering")
        if (now - player.pinged > SECOND / 2) {
            player.pinged = now
            send(player, packet(PING_PACKET, 8) { putLong(System.nanoTime()) })
        }
        val patience = ((if (player.roundTrip < 0) 200.0 else player.roundTrip * 2).coerceIn(80.0, 1000.0) * 1e6).toLong()
        for (sent in player.unanswered.values) if (now - sent.at > patience) { send(player, sent.packet); sent.at = now }
        while (player.unanswered.size < 128) {
            val message = player.waiting.removeFirstOrNull() ?: break
            val packet = packet(RELIABLE, 4 + message.size) { putInt(player.sent).put(message) }
            player.unanswered[player.sent++] = Sent(packet, now)
            send(player, packet)
        }
    }

    private fun goodbye(player: Player) {
        // Three times, as no one waits for the answer.
        val packet = packet(RELIABLE, 5) { putInt(player.sent).put(LEAVE.toByte()) }
        repeat(3) { send(player, packet) }
    }

    private fun drop(player: Player, why: String) {
        log("player ${player.slot + 1} is gone: $why")
        if (!hosting) return end(why)
        if (players[player.slot] !== player) return
        goodbye(player)
        players[player.slot] = null
        tell(why)
        // A large console's match can't be sent to anyone again: it is over, and the host plays on alone. Someone who leaves
        // the lobby leaves the room as it was.
        if (large() && player.inGame) return end("$why, so the match is over. You're playing on alone.")
        // The others go on from the host's game as it is now.
        if (player.inGame) again()
    }

    private fun end(why: String?, last: () -> Unit = {}) {
        synchronized(lock) {
            if (closed) return
            closed = true
            log(if (why != null) "the room ended: $why" else "the room closed")
            shown.value = shown.value.copy(phase = NetplayPhase.ENDED, problem = why, open = false)
        }
        // The app may have called from its main thread, which may not touch the network.
        run {
            last()
            synchronized(lock) { players.forEach { if (it != null) goodbye(it) } }
            lobby.close()
            socket.close()
        }
        work.shutdown()
    }

    private fun run(task: () -> Unit) {
        try {
            work.execute { try { task() } catch (error: Exception) { log("$error") } }
        } catch (_: RejectedExecutionException) {}
    }

    // ---- What the player sees --------------------------------------------------------------------------------------

    private fun tell(text: String) {
        if (text != notice) log("shown: $text")
        notice = text
        show()
    }

    private fun consoleName(id: String?) = id?.let { com.samgoldsteinm.kestrellab.library.GameSystem.of(it)?.label } ?: "this console"

    private fun show() {
        if (closed) return
        val here = players.filterNotNull().filter { if (hosting) it.inGame else it.path != null }
        val phase = when {
            hosting && !entered -> NetplayPhase.OPENING
            hosting && here.isEmpty() -> NetplayPhase.WAITING
            !hosting && players[0] == null -> NetplayPhase.FINDING
            !hosting && !accepted -> NetplayPhase.FOUND
            !hosting && here.isEmpty() -> NetplayPhase.CONNECTING
            syncing || mask == 1 -> NetplayPhase.SYNCING
            else -> NetplayPhase.PLAYING
        }
        val me = seatHere()
        shown.value = NetplayStatus(
            phase = phase,
            host = hosting,
            code = code.takeIf { !hosting || entered },
            slot = me,
            game = game,
            players = (if (hosting) listOf(0) + (if (phase == NetplayPhase.PLAYING) (1 until PLAYERS).filter { mask and (1 shl it) != 0 } else here.map { it.seat })
                else (0 until PLAYERS).filter { it == me || (if (phase == NetplayPhase.PLAYING) mask and (1 shl it) != 0 else players[it] in here) })
                .sorted().associateWith { nameAt(it) },
            roundTrip = here.map { it.roundTrip }.filter { it >= 0 }.maxOrNull()?.toInt(),
            delay = delay,
            relayed = here.any { it.relayed },
            open = lobbyOpen && (1 until PLAYERS).any { players[it] == null },
            notice = notice,
            lobby = lobbyView(),
        )
        if (hosting && lobbyRoom) sendLobby()
    }

    /** The lobby as this device shows it; null for a joiner whose host has none. */
    private fun lobbyView(): Lobby? {
        if (if (hosting) !lobbyRoom else !lobbyHost) return null
        val list = if (hosting) listOf(LobbySeat(1, name, DEVICE, "ready", you = true, slot = 0, playing = begun)) +
            players.filterNotNull().filter { !it.leaving }.map { player ->
                LobbySeat(player.seat + 1, player.name, player.device, if (player.hello) player.lobbyStatus else "checking", slot = player.slot, playing = player.inGame,
                    need = player.need, common = roomBuild == null || !player.hello || player.builds.any { it.equals(roomBuild, ignoreCase = true) })
            }.sortedBy { it.seat }
            else seats.ifEmpty { listOfNotNull(players[0]?.let { LobbySeat(1, it.name, "", "ready") }, LobbySeat(seatHere() + 1, name, DEVICE, myStatus, you = true)) }
        return Lobby(list, begun, if (hosting) !begun else !admittedHere, roomBuild, if (hosting) name else players[0]?.name ?: "the host", large())
    }

    /** The host: message 22 to everyone connected, when the lobby has changed (docs/online-cores.md, section 7). */
    private fun sendLobby() {
        val seated = players.filterNotNull().filter { !it.leaving }
        val list = buildJsonArray {
            add(buildJsonObject { put("seat", 1); put("name", name); put("device", DEVICE); put("status", "ready") })
            for (player in seated.sortedBy { it.seat }) add(buildJsonObject {
                put("seat", player.seat + 1); put("name", player.name); put("device", player.device)
                put("status", if (player.hello) player.lobbyStatus else "checking")
            })
        }
        // Someone newly connected needs it too, though the list reads the same.
        val all = list.toString() + roomBuild + seated.filter { it.hello }.joinToString { "${it.slot}" }
        if (all == lobbySent) return
        lobbySent = all
        val json = buildJsonObject { put("players", list); put("build", roomBuild) }.toString().toByteArray()
        for (player in seated) if (player.hello) player.waiting.addLast(message(LOBBY, json.size) { put(json) })
    }

    companion object {
        const val PLAYERS = 4

        /** Where the session writes what happens (AppLog's "online"): room codes, player numbers and what is shown, never an address. */
        @Volatile var log: (String) -> Unit = {}

        private fun hex(bytes: ByteArray) = bytes.joinToString("") { "%02x".format(it) }

        /** A game in a line: the console, the emulator's build and how many options, without its title. */
        private fun describe(game: GameDescription?) = game?.let { "${it.system} on ${it.build ?: it.core}, ${it.options.size} options" } ?: "no game"

        /** Opens a room for a game that this device runs. Its options may follow with [attach]. */
        fun host(game: GameDescription, name: String): NetplaySession = host(game, name, LobbyClient.ADDRESS)

        /** Enters a friend's room. */
        fun join(code: String, name: String): NetplaySession = join(code, name, LobbyClient.ADDRESS)

        internal fun host(game: GameDescription, name: String, lobby: String, version: Int = LOBBY_VERSION) = NetplaySession(true, name, null, game, lobby, version)
        internal fun join(code: String, name: String, lobby: String, version: Int = LOBBY_VERSION) =
            NetplaySession(false, name, code.trim().uppercase(java.util.Locale.ROOT), null, lobby, version)

        /** The self-test's stand-ins for an app from before the lobby (welcome v 2). */
        internal fun hostAsOlder(game: GameDescription, name: String) = host(game, name, LobbyClient.ADDRESS, 2)
        internal fun joinAsOlder(code: String, name: String) = join(code, name, LobbyClient.ADDRESS, 2)

        private val CODE = Regex("[A-Z2-9]{6}")
        private const val SECOND = 1_000_000_000L
        private const val RING = 512
        private const val CHUNK = 1000
        private const val CHECK_EVERY = 300
        private const val MAX_STATE = 64 shl 20

        private const val MARK = 0xC5.toByte()
        private const val PROBE = 1
        private const val ANSWER = 2
        private const val INPUTS = 3
        private const val RELIABLE = 4
        private const val TAKEN = 5
        private const val PING_PACKET = 6
        private const val PONG_PACKET = 7

        private const val HELLO = 10
        private const val BEGIN = 12
        private const val PIECE = 13
        private const val READY = 14
        private const val GO = 15
        private const val CHECK = 16
        private const val RESYNC = 17
        private const val LEAVE = 18
        private const val START = 20
        private const val MEMORY = 21
        /** A large console's save package, unpacked. */
        private const val MAX_PACKAGE = 16 shl 20
        private const val MEMORY_PIECES = 120

        // The lobby (docs/online-cores.md, section 7).
        private const val LOBBY = 22
        private const val STATUS = 23
        /** The welcome's "v" of an app with a lobby. */
        private const val LOBBY_VERSION = 3
        /** Frames the host's game runs before it waits in the lobby, so that it has a state to give at Start. */
        private const val LOBBY_FRAMES = 60
        private const val DEVICE = "android"
        private val STATUSES = setOf("checking", "ready", "missing", "file", "bios", "old")

        /**
         * Consoles checked by memory rather than by state (docs/online-cores.md, section 4): PlayStation, whose states keep
         * values loading doesn't put back, and Intellivision, whose state holds pointers that differ on every run.
         */
        private val MEMORY_SYSTEMS = setOf("ps1", "intellivision", "saturn", "n64")
        fun byMemory(game: GameDescription) = game.system in MEMORY_SYSTEMS
        /**
         * Consoles whose rooms start every device from cold with the host's saves rather than sending a state (docs/online-cores.md,
         * section 4, "large"): GameCube, whose states are too large to send.
         */
        private val LARGE_SYSTEMS = setOf("gamecube", "arcade")
        fun isLarge(game: GameDescription) = game.system in LARGE_SYSTEMS
        /**
         * Large consoles checked by their state instead (docs/online-cores.md, section 4): MAME, whose memory for libretro
         * pairs one memory bank's start with another's size, so it isn't safe to read. The SHA-1 of the state every 600
         * frames, sent as 16 check.
         */
        private val STATE_SYSTEMS = setOf("arcade")
        fun stateEvery600(game: GameDescription) = game.system in STATE_SYSTEMS
        fun checkedByMemory(game: GameDescription) = (byMemory(game) || isLarge(game)) && !stateEvery600(game)
        private const val STATE_EVERY = 600

        private fun now() = System.nanoTime()
    }
}
