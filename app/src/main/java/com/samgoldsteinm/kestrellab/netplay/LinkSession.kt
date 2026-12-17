package com.samgoldsteinm.kestrellab.netplay

import java.security.SecureRandom
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

/**
 * A link cable between two devices' Game Boys (docs/netplay.md, "Link cable rooms"): a room's lobby, connection and relay,
 * as [NetplaySession] has them, and then only the cable's bytes, in order, both ways. Each device plays its own game at its
 * own pace; nothing is in step but the bytes.
 *
 * [host] and [join] return at once and everything after shows in [status]. [send] takes this game's bytes from any
 * thread; the other side's come to `arrived`, on the socket's thread, in order and each once.
 */
class LinkSession private constructor(
    private val hosting: Boolean, name: String, private val wanted: String?, private val mine: GameDescription, address: String,
    private val arrived: (ByteArray) -> Unit,
) {
    private val name = name.trim().take(40).ifEmpty { "Android" }
    private val lock = Any()
    private val work = Executors.newCachedThreadPool { task -> Thread(task, "link-work").apply { isDaemon = true } }
    private val lobby = LobbyClient(address)
    private val socket = NetSocket(::received)

    private val shown = MutableStateFlow(NetplayStatus(if (hosting) NetplayPhase.OPENING else NetplayPhase.FINDING, hosting, wanted))
    val status: StateFlow<NetplayStatus> = shown.asStateFlow()

    // ---- Under the lock ----

    private var code = wanted
    private var token = if (hosting) SecureRandom().nextInt(Int.MAX_VALUE) else 0
    private val slot = if (hosting) 0 else 1
    private var closed = false
    private var entered = false
    private var gathered = false
    private var greeted = false
    private var notice: String? = null
    private val joinBy = now() + 30 * SECOND

    /** The other device: its lobby id, name, game and where it is. */
    private var otherId: String? = null
    private var otherName = "Friend"
    private var otherGame: GameDescription? = null
    private var welcomed = false
    private var candidates = emptyList<Endpoint>()
    private var path: Endpoint? = null
    private var relayed = false
    private var until = 0L
    private var heard = 0L
    private var pinged = 0L
    private var roundTrip = -1.0
    private var probed = 0L
    private var showed = 0L

    // The cable's bytes: those sent and not yet taken, from stream offset `taken`, and how many of the other side's came.
    private var outgoing = ByteArray(1024)
    private var waiting = 0
    private var taken = 0
    private var resent = 0L
    private var received = 0

    init {
        log(if (hosting) "opening a link cable room" else "joining link cable room $wanted")
        thread(name = "link-lobby", isDaemon = true) { enter() }
        thread(name = "link-tick", isDaemon = true) { while (tick()) Thread.sleep(15) }
    }

    /** This game's bytes for the other side, from any thread but Android's main one. Dropped while no one is connected. */
    fun send(bytes: ByteArray) {
        synchronized(lock) {
            if (closed || path == null || bytes.isEmpty()) return
            if (waiting + bytes.size > MOST) return end("The link cable fell behind")
            if (waiting + bytes.size > outgoing.size) outgoing = outgoing.copyOf(maxOf(outgoing.size * 2, waiting + bytes.size))
            bytes.copyInto(outgoing, waiting)
            waiting += bytes.size
            push(now())
        }
    }

    /** Leaves the room. From any thread. */
    fun leave() {
        if (synchronized(lock) { !closed }) log("this player pulled the cable out")
        end(null)
    }

    // ---- The lobby ----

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
        synchronized(lock) { entered = true; show() }
        lobby.listen(::heard)
        val lost = synchronized(lock) {
            if (hosting && !closed && path == null) tell("The lobby has gone, so no one else can join")
            !hosting && path == null
        }
        if (lost) end("The connection to the lobby was lost")
    }

    private fun heard(message: JsonObject) {
        when (message.text("t")) {
            "joined" -> {
                val me = message.text("you")
                if (!hosting && message.text("host") == me) return end("No one is in that room. Check the code with your friend.")
                if (!hosting) synchronized(lock) { otherId = message.text("host") }
                run { gather((message["iceServers"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>()) }
            }
            "peer" -> if (hosting) arrive(message.text("id") ?: return, message.text("name") ?: "Friend")
            "left" -> {
                val id = message.text("id")
                val gone = synchronized(lock) {
                    if (id != otherId || path != null) return
                    if (hosting) { otherId = null; welcomed = false; until = 0; tell("Your friend left"); false } else true
                }
                if (gone) end("The host left")
            }
            "full" -> end("That room is full")
            "signal" -> signalled(message.text("from") ?: return, message["data"] as? JsonObject ?: return)
        }
    }

    /** The host: a friend at the door. One at a time: a cable has two ends. */
    private fun arrive(id: String, theirName: String) {
        val full = synchronized(lock) {
            if (closed) return
            if (otherId != null) true else {
                otherId = id
                otherName = theirName
                // One who never answers frees the cable for someone else.
                until = now() + 45 * SECOND
                tell("$theirName is plugging in…")
                false
            }
        }
        if (full) run { lobby.signal(id, buildJsonObject { put("kind", "full"); put("why", "Someone is already on the other end of this cable.") }) } else welcome()
    }

    /** The host: what it plays and where to find it. `game.system` is the cable's own, so an app without cables says no. */
    private fun welcome() {
        val (to, message) = synchronized(lock) {
            val to = otherId
            if (closed || !hosting || !gathered || welcomed || to == null) return
            welcomed = true
            to to buildJsonObject {
                put("kind", "welcome")
                put("v", 2)
                put("slot", 1)
                put("token", token)
                put("link", LINK_VERSION)
                put("game", mine.copy(system = SYSTEM).json())
                put("candidates", addresses())
                put("host", name)
            }
        }
        run { lobby.signal(to, message) }
    }

    /** The joiner: its game and where to find it. */
    private fun answer() {
        val to = synchronized(lock) {
            if (closed || hosting || !gathered || greeted || otherGame == null) return
            greeted = true
            until = now() + 25 * SECOND
            otherId ?: return
        }
        run { lobby.signal(to, buildJsonObject { put("kind", "hello"); put("link", LINK_VERSION); put("game", mine.json()); put("candidates", addresses()) }) }
    }

    private fun signalled(from: String, data: JsonObject) {
        val reach: List<Endpoint>
        when (data.text("kind")) {
            "welcome" -> {
                if (hosting) return
                val theirs = (data["game"] as? JsonObject)?.let(GameDescription::from)
                if (data.text("link") == null || theirs?.system != SYSTEM) {
                    log("not a link cable room: ${theirs?.system}")
                    return decline("they wanted a link cable", "That room is for playing one game together, not a link cable. Join it under Join a friend.")
                }
                synchronized(lock) {
                    if (closed || otherGame != null) return
                    otherId = from
                    otherName = data.text("host") ?: "Host"
                    otherGame = theirs
                    token = data.text("token")?.toIntOrNull() ?: 0
                    candidates = candidates(data)
                    reach = candidates
                    log("the host's welcome: ${reach.size} addresses")
                    show()
                }
                answer()
            }
            "hello" -> synchronized(lock) {
                if (!hosting || from != otherId) return
                if (data.text("link") == null) {
                    // An app without cables that joined: it will have said no already.
                    return
                }
                otherGame = (data["game"] as? JsonObject)?.let(GameDescription::from)
                candidates = candidates(data)
                reach = candidates
                until = now() + 25 * SECOND
                log("the friend has a game and is connecting")
                show()
            }
            "no" -> {
                synchronized(lock) {
                    if (!hosting || from != otherId) return
                    log("the friend can't plug in: ${data.text("why").orEmpty()}")
                    tell("$otherName can't plug in: ${data.text("why").orEmpty()}")
                    otherId = null; welcomed = false; otherGame = null
                }
                return
            }
            "full" -> return if (hosting) Unit else end(data.text("why")?.take(200) ?: "That room is full")
            else -> return
        }
        run { socket.permit(reach.filter { it.isPublic }) }
    }

    private fun decline(why: String, problem: String) {
        val to = synchronized(lock) { otherId }
        end(problem) { if (to != null) lobby.signal(to, buildJsonObject { put("kind", "no"); put("why", why) }) }
    }

    private fun candidates(data: JsonObject): List<Endpoint> =
        (data["candidates"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.let(Endpoint::parse) }.distinct().take(32)

    private fun addresses(): JsonArray = buildJsonArray { (socket.local() + listOfNotNull(socket.mapped, socket.relayed)).forEach { add(it.toString()) } }

    /** This device's internet address and its relay, for at most six seconds, as a room finds them. */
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
                    if (open) synchronized(lock) { candidates }.filter { it.isPublic }.let { if (it.isNotEmpty()) socket.permit(it) }
                    break
                }
            }
        val done = java.util.concurrent.CountDownLatch(tasks.size)
        for (task in tasks) run { try { task.run() } finally { done.countDown() } }
        done.await(6, TimeUnit.SECONDS)
        synchronized(lock) { gathered = true }
        if (hosting) welcome() else answer()
    }

    // ---- Packets ----

    private fun packet(kind: Int, body: ByteArray = ByteArray(0)): ByteArray {
        val packet = ByteArray(7 + body.size)
        packet.little().put(MARK).put(kind.toByte()).put(slot.toByte()).putInt(token).put(body)
        return packet
    }

    private fun int(value: Int) = ByteArray(4).also { it.little().putInt(value) }

    private fun out(packet: ByteArray) { path?.let { socket.send(it, relayed, packet) } }

    /** Every byte not yet taken, from the first. The cable carries few, so they all go each time. */
    private fun push(now: Long) {
        if (waiting == 0 || path == null) return
        resent = now
        var at = 0
        while (at < waiting) {
            val count = minOf(CHUNK, waiting - at)
            out(packet(BYTES, int(taken + at) + outgoing.copyOfRange(at, at + count)))
            at += count
        }
    }

    private fun received(from: Endpoint, viaRelay: Boolean, data: ByteArray) {
        if (data.size < 7 || data[0] != MARK) return
        val body = data.little()
        var deliver: ByteArray? = null
        synchronized(lock) {
            if (closed || body.getInt(3) != token || data[2].toInt() != 1 - slot) return
            heard = now()
            val kind = data[1].toInt()
            if ((kind == PROBE || kind == ANSWER) && (path == null || (relayed && !viaRelay))) {
                log("${if (path == null) "connected" else "a direct path"}${if (viaRelay) " through the relay" else ""}")
                val first = path == null
                path = from
                relayed = viaRelay
                if (first) tell("Linked with $otherName${if (viaRelay) " through the relay" else ""}")
                show()
            }
            body.position(7)
            when (kind) {
                PROBE -> socket.send(from, viaRelay, packet(ANSWER))
                PING_PACKET -> if (body.remaining() >= 8) out(packet(PONG_PACKET, data.copyOfRange(7, 15)))
                PONG_PACKET -> if (body.remaining() >= 8) {
                    val trip = (System.nanoTime() - body.getLong()) / 1e6
                    if (trip in 0.0..5000.0) roundTrip = if (roundTrip < 0) trip else roundTrip * 0.8 + trip * 0.2
                }
                BYTES -> if (body.remaining() >= 4) {
                    val at = body.getInt()
                    val count = body.remaining()
                    if (at <= received && at + count > received) {
                        deliver = data.copyOfRange(7 + 4 + (received - at), data.size)
                        received = at + count
                    }
                    out(packet(TAKEN, int(received)))
                }
                TAKEN -> if (body.remaining() >= 4) {
                    val upTo = body.getInt()
                    val more = upTo - taken
                    if (more in 1..waiting) {
                        outgoing.copyInto(outgoing, 0, more, waiting)
                        waiting -= more
                        taken = upTo
                    }
                }
                LEAVE -> { log("the friend pulled the cable out"); gone("$otherName pulled the cable out") }
            }
        }
        deliver?.let(arrived)
    }

    /** The other end is gone: a host waits for another friend, a joiner's room is over. Under the lock. */
    private fun gone(why: String) {
        if (!hosting) return run { end(why) }
        path = null; otherId = null; otherGame = null; welcomed = false; until = 0; roundTrip = -1.0
        waiting = 0; taken = 0; received = 0
        tell(why)
    }

    private fun tick(): Boolean {
        synchronized(lock) {
            if (closed) return false
            val now = now()
            if (!hosting && otherGame == null && now > joinBy) {
                end("No one answered in that room. Check the code with your friend.")
                return false
            }
            if (now - probed > SECOND / 10 && now < until && (path == null || relayed)) {
                probed = now
                val knock = packet(PROBE)
                for (candidate in candidates) {
                    socket.send(candidate, false, knock)
                    if (socket.relayed != null && candidate.isPublic) socket.send(candidate, true, knock)
                }
            }
            if (path == null && until != 0L && now > until) {
                if (!hosting) { end("Couldn't connect to the host"); return false }
                log("couldn't connect to the friend")
                gone("Couldn't connect to $otherName")
            }
            if (path != null) {
                if (now - heard > 10 * SECOND) gone("Lost the connection to $otherName")
                else {
                    if (now - pinged > SECOND / 2) { pinged = now; out(packet(PING_PACKET, ByteArray(8).also { it.little().putLong(System.nanoTime()) })) }
                    val patience = ((if (roundTrip < 0) 200.0 else roundTrip * 1.5).coerceIn(40.0, 1000.0) * 1e6).toLong()
                    if (waiting > 0 && now - resent > patience) push(now)
                }
            }
            if (closed) return false
            if (now - showed > SECOND / 2) { showed = now; show() }
            return true
        }
    }

    private fun end(why: String?, last: () -> Unit = {}) {
        val leaving = synchronized(lock) {
            if (closed) return
            closed = true
            log(if (why != null) "the link cable room ended: $why" else "the link cable room closed")
            shown.value = shown.value.copy(phase = NetplayPhase.ENDED, problem = why, open = false)
            path?.let { it to relayed }
        }
        run {
            last()
            leaving?.let { (to, viaRelay) -> repeat(3) { socket.send(to, viaRelay, packet(LEAVE)) } }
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

    private fun tell(text: String) {
        if (text != notice) log("shown: $text")
        notice = text
        show()
    }

    private fun show() {
        if (closed) return
        val phase = when {
            hosting && !entered -> NetplayPhase.OPENING
            path != null -> NetplayPhase.PLAYING
            hosting && otherId == null -> NetplayPhase.WAITING
            !hosting && otherGame == null -> NetplayPhase.FINDING
            else -> NetplayPhase.CONNECTING
        }
        shown.value = NetplayStatus(
            phase = phase,
            host = hosting,
            code = code.takeIf { !hosting || entered },
            slot = slot,
            game = otherGame,
            players = if (path != null) mapOf(slot to name, 1 - slot to otherName) else mapOf(slot to name),
            roundTrip = roundTrip.takeIf { it >= 0 && path != null }?.toInt(),
            relayed = relayed && path != null,
            open = hosting && entered && otherId == null,
            notice = notice,
        )
    }

    companion object {
        /** The system a link cable room's welcome names, so an app without cables declines it rather than looking for the game. */
        const val SYSTEM = "gbLink"
        private const val LINK_VERSION = 1

        /** Where the session writes what happens (AppLog's "online"), as [NetplaySession.log]: never an address. */
        @Volatile var log: (String) -> Unit = {}

        /** Opens a room for this game's end of the cable. */
        fun host(mine: GameDescription, name: String, arrived: (ByteArray) -> Unit) = LinkSession(true, name, null, mine, LobbyClient.ADDRESS, arrived)

        /** Plugs this game into a friend's room. */
        fun join(code: String, mine: GameDescription, name: String, arrived: (ByteArray) -> Unit) =
            LinkSession(false, name, code.trim().uppercase(java.util.Locale.ROOT), mine, LobbyClient.ADDRESS, arrived)

        private val CODE = Regex("[A-Z2-9]{6}")
        private const val SECOND = 1_000_000_000L
        private const val MARK = 0xC5.toByte()
        private const val PROBE = 1
        private const val ANSWER = 2
        private const val PING_PACKET = 6
        private const val PONG_PACKET = 7
        private const val BYTES = 40
        private const val TAKEN = 41
        private const val LEAVE = 42
        private const val CHUNK = 512
        private const val MOST = 1 shl 20

        private fun now() = System.nanoTime()
    }
}
