package com.samgoldsteinm.kestrellab.netplay

import java.nio.ByteBuffer
import java.util.Random
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Whole rooms on this machine: real sockets, a lobby and a relay of our own, and a game that shows at once when it is out of step. */
class SessionTest {
    private val closing = mutableListOf<() -> Unit>()
    private val random = Random(1)
    private val later = ScheduledThreadPoolExecutor(2) { Thread(it).apply { isDaemon = true } }

    @After fun close() { closing.asReversed().forEach { it() }; later.shutdownNow() }

    private val game = GameDescription("Test", "gba", "ab", "crc:00000001:4", 4, "mgba_libretro")
    private val options = mapOf("mgba_idle_optimization" to "Remove Known")

    /**
     * A console whose whole state depends on every button ever pressed. As real cores do, it keeps something outside its state
     * (`hidden`) that the next frames depend on.
     */
    private inner class Device(val session: NetplaySession, seed: Int, val rate: Int = 240, val clock: Byte? = null) : NetplayGame {
        private val buttons = Random(seed.toLong())
        var memory = LongArray(4096) { it * 31L + seed }
        private var hidden = seed.toLong()
        @Volatile var frames = 0
        @Volatile var loads = 0
        @Volatile var doubles = 0
        @Volatile var slow = 0L
        @Volatile var broken = false
        @Volatile var paused = false
        @Volatile private var running = true
        /** Each frame's game since the last load, by frame: what two devices compare. */
        val history = CopyOnWriteArrayList<Long>()
        @Volatile var error: Throwable? = null
        @Volatile var longest = 0L

        private val thread = thread(isDaemon = true) { try { loop() } catch (failed: Throwable) { error = failed } }

        private fun loop() {
            var due = System.nanoTime()
            while (running) {
                if (paused) { Thread.sleep(2); continue }
                var again = true
                var runs = 0
                while (again && runs < 2) {
                    val began = System.nanoTime()
                    val answer = session.before(this)
                    longest = maxOf(longest, System.nanoTime() - began)
                    again = answer == 2
                    if (answer == 0) { Thread.sleep(2); break }
                    frame(session.pads())
                    session.after()
                    runs++
                }
                if (runs == 0) continue
                if (runs == 2) doubles++
                due += 1_000_000_000L / rate + slow
                val wait = due - System.nanoTime()
                if (wait > 0) Thread.sleep(wait / 1_000_000, (wait % 1_000_000).toInt()) else due = System.nanoTime()
            }
        }

        private fun frame(pads: Array<NetPad?>) {
            var all = 17L
            for (pad in pads) all = all * 1_000_003 + if (pad == null) 0 else pad.buttons * 65_537L + pad.lx * 257L + pad.ly * 17L + pad.rx * 3L + pad.ry
            val at = frames and 4095
            memory[at] = memory[at] * 6_364_136_223_846_793_005L + all + hidden
            hidden = hidden * 31 + memory[(at * 7) and 4095]
            frames++
            history += memory[at]
        }

        // A last byte a real core might keep apart from the game (a clock); 0 when there's none. Windows' player keeps it too:
        // states of the same core are the same size, and Windows won't load one that isn't.
        override fun state(): ByteArray? = if (broken) null else ByteBuffer.allocate(4096 * 8 + 4 + 1)
            .apply { putInt(frames); memory.forEach(::putLong); put(clock ?: 0) }.array()

        override fun load(state: ByteArray): Boolean {
            val buffer = ByteBuffer.wrap(state)
            frames = buffer.getInt()
            memory = LongArray(4096) { buffer.getLong() }
            // A core's leftovers settle from what it loads.
            hidden = memory[0]
            history.clear()
            loads++
            return true
        }

        override fun runQuietly() = frame(arrayOfNulls(4))

        // Its memory, for consoles checked by memory: the 4096 words, little-endian.
        override fun memoryPiece(index: Int, count: Int): ByteArray {
            val all = ByteBuffer.allocate(4096 * 8).order(java.nio.ByteOrder.LITTLE_ENDIAN).apply { memory.forEach(::putLong) }.array()
            return all.copyOfRange(all.size * index / count, all.size * (index + 1) / count)
        }

        override fun pad() = NetPad(buttons.nextInt(65536), buttons.nextInt(65536).toShort(), buttons.nextInt(65536).toShort(), buttons.nextInt(65536).toShort(), buttons.nextInt(65536).toShort())

        /** A large console's match: what it started from, and how often. */
        @Volatile var restarts = 0
        @Volatile var startedWith: Pair<Map<String, String>, Long>? = null
        var saves = mapOf("battery" to "the host's save".toByteArray())

        override fun savePackage() = saves

        // From cold: the memory depends only on the saves and the clock, never on this device.
        override fun restart(files: Map<String, ByteArray>, clock: Long, done: () -> Unit): Boolean {
            val seed = files.entries.fold(clock) { all, (name, data) -> all * 31 + name.hashCode() + data.contentHashCode() }
            memory = LongArray(4096) { it * 31L + seed }
            hidden = seed
            frames = 0
            history.clear()
            restarts++
            startedWith = files.mapValues { it.value.decodeToString() } to clock
            thread(isDaemon = true) { Thread.sleep(50); done() }
            return true
        }

        /** Makes this game differ from the others', as a core that isn't exact would. */
        fun drift() { memory[4095] = memory[4095] + 1 }

        fun stop() { running = false; thread.join(5000) }
    }

    private fun device(session: NetplaySession, seed: Int, rate: Int = 240, clock: Byte? = null) = Device(session, seed, rate, clock).also { closing += it::stop }

    private fun wait(what: String, seconds: Int = 30, done: () -> Boolean) {
        val until = System.nanoTime() + seconds * 1_000_000_000L
        while (!done()) {
            if (System.nanoTime() > until) throw AssertionError("not in $seconds s: $what")
            Thread.sleep(5)
        }
    }

    private fun lobby(relay: TestRelay? = null) = (if (relay == null) TestLobby() else TestLobby(relay.servers)).also { closing += it::close }

    /** Every host here: each presses Start once everyone in its lobby is ready (see [playing]). */
    private val hosts = CopyOnWriteArrayList<NetplaySession>()

    /** `version` 2: a host from before the lobby, as the PC's online play still is, which a joiner from before it can join. */
    private fun host(lobby: TestLobby, name: String = "Host", attach: Boolean = true, game: GameDescription = this.game, version: Int = 3) =
        NetplaySession.host(game, name, lobby.address, version).also {
        closing += it::leave
        hosts += it
        if (attach) it.attach(options, 240.0)
        // Whoever is first in a room is its host.
        if (attach) wait("the room is open") { it.status.value.phase == NetplayPhase.WAITING }
    }

    private fun join(lobby: TestLobby, name: String) = NetplaySession.join(" abc234 ", name, lobby.address).also { closing += it::leave }

    private fun found(session: NetplaySession) = wait("the host's game is known") { session.status.value.phase == NetplayPhase.FOUND }
    private fun playing(vararg sessions: NetplaySession, players: Int = sessions.size) = wait("everyone plays: ${sessions.map { it.status.value }}") {
        startWhenReady()
        sessions.all { it.status.value.phase == NetplayPhase.PLAYING && it.status.value.players.size == players }
    }

    /** A host whose lobby still waits presses Start once everyone seated in it is ready (docs/online-cores.md, section 7). */
    private fun startWhenReady() {
        for (host in hosts) {
            val lobby = host.status.value.lobby ?: continue
            if (lobby.waiting && lobby.seats.size > 1 && lobby.seats.all { it.status == "ready" }) assertNull(host.begin())
        }
    }

    private fun ready(host: NetplaySession, seated: Int) = wait("everyone is ready in the lobby: ${host.status.value.lobby}") {
        host.status.value.lobby?.seats?.let { seats -> seats.size == seated && seats.all { it.status == "ready" } } == true
    }

    /** Lets `frames` more go by, then compares every frame that all have run since the last state. */
    private fun inStep(vararg devices: Device, frames: Int = 700) {
        val from = devices.map { it.history.size }
        val loads = devices.map { it.loads }
        wait("$frames frames: ${devices.map { it.session.status.value }}", 60) { devices.indices.all { devices[it].history.size >= from[it] + frames || devices[it].error != null } }
        devices.forEach { device -> device.error?.let { throw AssertionError("a device failed", it) } }
        assertEquals("a game was sent again", loads, devices.map { it.loads })
        val histories = devices.map { it.history.toList() }
        val common = histories.minOf { it.size }
        assertTrue(common >= frames)
        for (other in histories.drop(1)) assertEquals(histories[0].take(common), other.take(common))
    }

    private fun badNetwork(session: NetplaySession, lost: Double, late: Int, twice: Double = 0.05) {
        session.socket.tamper = { _, send ->
            val (gone, again, wait) = synchronized(random) { Triple(random.nextDouble() < lost, random.nextDouble() < twice, random.nextInt(late + 1)) }
            if (!gone) runCatching { later.schedule(send, wait.toLong(), TimeUnit.MILLISECONDS) }
            if (again) runCatching { later.schedule(send, wait + 15L, TimeUnit.MILLISECONDS) }
        }
    }

    @Test fun aSavePackage() {
        val files = mapOf("battery" to byteArrayOf(1, 2, 3), "MemoryCardA.USA.raw" to ByteArray(0), "é.gci" to ByteArray(70000) { it.toByte() })
        val back = unpack(pack(files))!!
        assertEquals(files.keys.toList(), back.keys.toList())
        files.forEach { (name, data) -> assertTrue(name, data.contentEquals(back[name])) }
        assertEquals(emptyMap<String, ByteArray>(), unpack(ByteArray(0)))
        for (bad in listOf("../x", "a/b", "a\\b")) assertNull(bad, unpack(pack(mapOf(bad to ByteArray(1)))))
        assertNull("cut short", unpack(pack(files).copyOf(20)))
    }

    /** A large console (docs/online-cores.md, section 4): no state is sent; everyone starts from cold with the host's saves. */
    @Test fun aLargeConsolesMatch() {
        val lobby = lobby()
        val cube = GameDescription("Test", "gamecube", "ab", "crc:00000001:4", 4, "dolphin_libretro")
        val host = host(lobby, game = cube)
        val hostGame = device(host, 1)
        val friend = join(lobby, "Friend")
        found(friend)
        friend.accept()
        val friendGame = device(friend, 2).apply { saves = mapOf("battery" to "a guest's own".toByteArray()) }
        playing(host, friend)
        inStep(hostGame, friendGame)
        assertEquals("no state is sent", listOf(0, 0), listOf(hostGame.loads, friendGame.loads))
        assertEquals(listOf(1, 1), listOf(hostGame.restarts, friendGame.restarts))
        assertEquals(mapOf("battery" to "the host's save"), friendGame.startedWith!!.first)
        assertEquals("the host's clock", hostGame.startedWith!!.second, friendGame.startedWith!!.second)

        // No one joins a match that has begun: a late friend waits in the lobby for the host's Restart with everyone.
        val late = join(lobby, "Late")
        found(late)
        late.accept()
        val lateGame = device(late, 3)
        wait("the late friend is seated: ${host.status.value.lobby}") { host.status.value.lobby?.seats?.any { it.name == "Late" && it.status == "ready" && !it.playing } == true }
        inStep(hostGame, friendGame, frames = 200)
        assertEquals("the late friend waits", listOf(0, 0), listOf(lateGame.frames, lateGame.restarts))
        assertEquals(true, late.status.value.lobby?.waiting)

        // A drift ends the match: nothing is sent again.
        friendGame.drift()
        wait("the match ends") { friend.status.value.phase == NetplayPhase.ENDED && host.status.value.phase == NetplayPhase.ENDED }
        assertEquals(listOf(0, 0), listOf(hostGame.loads, friendGame.loads))
    }

    @Test fun twoPlayers() {
        val lobby = lobby()
        val host = host(lobby, attach = false)
        val hostGame = device(host, 1)
        wait("the room is open") { host.status.value.phase == NetplayPhase.WAITING }
        assertEquals("ABC234", host.status.value.code)
        assertTrue(host.status.value.open)
        // The host's game runs a moment, then waits in the lobby until Start.
        wait("the host's game runs a moment") { hostGame.frames >= 60 }
        Thread.sleep(300)
        assertEquals("the host's game waits in the lobby", 60, hostGame.frames)
        assertEquals(true, host.status.value.lobby?.waiting)

        val friend = join(lobby, "Friend")
        Thread.sleep(300)
        assertEquals("a friend waits for the host's options", NetplayPhase.FINDING, friend.status.value.phase)
        host.attach(options, 240.0)
        found(friend)
        assertEquals(game.copy(options = options), friend.status.value.game)
        assertEquals(1, friend.status.value.slot)

        friend.accept()
        val friendGame = device(friend, 2)
        playing(host, friend)
        inStep(hostGame, friendGame)
        assertEquals(mapOf(0 to "Host", 1 to "Friend"), host.status.value.players)
        assertEquals(mapOf(0 to "Host", 1 to "Friend"), friend.status.value.players)
        assertTrue(friend.status.value.delay in 2..8)
        wait("the round trip is measured") { friend.status.value.roundTrip != null && host.status.value.roundTrip != null }
        assertEquals("the first state is loaded twice", 2, friendGame.loads)

        friend.leave()
        wait("the host hears of it") { host.status.value.phase == NetplayPhase.WAITING }
        assertEquals("Friend left", host.status.value.notice)
        assertEquals(NetplayPhase.ENDED, friend.status.value.phase)
        assertNull(friend.status.value.problem)
        val (a, b) = hostGame.frames to friendGame.frames
        wait("both play on alone") { hostGame.frames > a + 50 && friendGame.frames > b + 50 }
    }

    /** Kestrel Lab for Windows' own code as the other player (tools/netplay-windows), where the job has built it. */
    private inner class Windows(lobby: TestLobby, vararg arguments: String) {
        private val process = ProcessBuilder("dotnet", System.getenv("KESTREL_WINDOWS_PLAYER"), *arguments)
            .apply { environment()["KESTREL_LOBBY"] = lobby.address }.redirectErrorStream(true).start()
        val lines = CopyOnWriteArrayList<String>()

        init {
            closing += { process.destroyForcibly() }
            thread(isDaemon = true) { runCatching { process.inputStream.bufferedReader().forEachLine(lines::add) } }
        }

        fun said(start: String) = lines.lastOrNull { it.startsWith(start) }
        fun leave() = say("leave")
        fun say(line: String) { process.outputStream.run { write("$line\n".toByteArray()); flush() } }

        /** 700 more frames, the same here and there. */
        fun inStep(device: Device) {
            fun count() = said("frame ")?.split(' ')?.get(1)?.toInt() ?: 0
            val to = count() + 700
            wait("700 frames: ${lines.takeLast(5)}") { count() >= to && device.history.size >= to }
            val here = device.history.toList()
            var compared = 0
            for (line in lines.takeLastWhile { !it.startsWith("frame 100 ") }) {
                val (_, number, value) = line.takeIf { it.startsWith("frame ") }?.split(' ') ?: continue
                if (number.toInt() <= here.size) { assertEquals("frame $number", value.toLong(), here[number.toInt() - 1]); compared++ }
            }
            assertTrue(compared >= 5)
            assertTrue(lines.none { "drifted" in it })
        }
    }

    private fun windows(lobby: TestLobby, vararg arguments: String): Windows {
        org.junit.Assume.assumeTrue("the Windows player isn't built here", System.getenv("KESTREL_WINDOWS_PLAYER") != null)
        return Windows(lobby, *arguments)
    }

    @Test fun joiningWindows() {
        val lobby = lobby()
        val pc = windows(lobby, "host")
        wait("the PC's room: ${pc.lines}") { pc.said("code ") != null }
        val here = join(lobby, "Android")
        found(here)
        assertEquals(game.copy(options = options), here.status.value.game)
        here.accept()
        val device = device(here, 2)
        playing(here, players = 2)
        assertEquals(mapOf(0 to "Windows", 1 to "Android"), here.status.value.players)
        pc.inStep(device)
        pc.leave()
        wait("the PC's goodbye arrives", 5) { here.status.value.phase == NetplayPhase.ENDED }
        assertEquals("The host left", here.status.value.problem)
    }

    /** The PC's online play has no lobby yet: an Android host as before the lobby plays with it as before. */
    @Test fun hostingWindows() {
        val lobby = lobby()
        val here = host(lobby, "Android", version = 2)
        val device = device(here, 1)
        val pc = windows(lobby, "join", "ABC234")
        playing(here, players = 2)
        assertEquals("game Test gba ab crc:00000001:4 4 mgba_libretro [mgba_idle_optimization, Remove Known]", pc.said("game "))
        assertEquals(mapOf(0 to "Android", 1 to "Windows"), here.status.value.players)
        pc.inStep(device)
        // A third player, whose state the PC has to load too.
        val friend = join(lobby, "Friend")
        found(friend)
        friend.accept()
        val third = device(friend, 3)
        playing(here, friend, players = 3)
        inStep(device, third, frames = 300)
        pc.inStep(device)
        here.leave()
        wait("the goodbye arrives at the PC", 5) { pc.said("ended ") != null }
        assertEquals("ended Android left", pc.said("ended "))
    }

    /** The real lobby and its relay, once, only when a commit asks for it ([live]). */
    @Test fun theRealLobby() {
        org.junit.Assume.assumeTrue("only when asked", System.getenv("KESTREL_LIVE") == "true")
        for (relayed in listOf(false, true)) {
            val host = NetplaySession.host(game, "Test host").also { closing += it::leave; hosts += it }
            if (relayed) host.socket.tamper = { relay, send -> if (relay) send() }
            host.attach(options, 60.0)
            wait("a room") { host.status.value.phase != NetplayPhase.OPENING }
            assertEquals(NetplayPhase.WAITING, host.status.value.phase)
            val hostGame = device(host, 1, 60)
            val friend = NetplaySession.join(host.status.value.code!!, "Test friend").also { closing += it::leave }
            if (relayed) friend.socket.tamper = { relay, send -> if (relay) send() }
            found(friend)
            friend.accept()
            val friendGame = device(friend, 2, 60)
            playing(host, friend)
            assertEquals(relayed, host.status.value.relayed)
            assertTrue("an internet address", host.socket.mapped?.isPublic == true)
            inStep(hostGame, friendGame, frames = 400)
            println("live, relayed $relayed: ${friend.status.value.roundTrip} ms, ${friend.status.value.delay} frames")
            friend.leave()
            host.leave()
        }
    }

    @Test fun theHostLeaves() {
        val lobby = lobby()
        val host = host(lobby)
        device(host, 1)
        val friend = join(lobby, "Friend")
        found(friend)
        friend.accept()
        device(friend, 2)
        playing(host, friend)
        host.leave()
        wait("the friend hears of it", 5) { friend.status.value.phase == NetplayPhase.ENDED }
        assertEquals("The host left", friend.status.value.problem)
    }

    @Test fun aBadNetwork() {
        val lobby = lobby()
        val host = host(lobby)
        badNetwork(host, lost = 0.2, late = 60)
        val hostGame = device(host, 1)
        val friend = join(lobby, "Friend")
        badNetwork(friend, lost = 0.2, late = 60)
        found(friend)
        friend.accept()
        val friendGame = device(friend, 2)
        playing(host, friend)
        inStep(hostGame, friendGame)
        assertTrue("nothing waits for the network: ${hostGame.longest / 1_000_000} ms", hostGame.longest < 500_000_000)
    }

    @Test fun fourPlayersComingAndGoing() {
        val lobby = lobby()
        val host = host(lobby)
        badNetwork(host, lost = 0.05, late = 10)
        val games = mutableListOf(device(host, 1))
        for (number in 2..4) {
            val friend = join(lobby, "Player $number")
            found(friend)
            friend.accept()
            games += device(friend, number)
            playing(*games.map { it.session }.toTypedArray())
            inStep(*games.toTypedArray(), frames = 350)
        }
        assertEquals(setOf(0, 1, 2, 3), games[2].session.status.value.players.keys)
        val fifth = join(lobby, "One too many")
        wait("there is no room for a fifth") { fifth.status.value.phase == NetplayPhase.ENDED }
        assertEquals("That room is full", fifth.status.value.problem)

        games[2].session.leave()
        val left = listOf(games[0], games[1], games[3])
        playing(*left.map { it.session }.toTypedArray())
        assertEquals(setOf(0, 1, 3), left[2].session.status.value.players.keys)
        inStep(*left.toTypedArray(), frames = 350)

        val back = join(lobby, "Back again")
        found(back)
        assertEquals("the free place", 2, back.status.value.slot)
        back.accept()
        val all = left + device(back, 9)
        playing(*all.map { it.session }.toTypedArray())
        inStep(*all.toTypedArray(), frames = 350)
    }

    @Test fun throughTheRelay() {
        val relay = TestRelay().also { closing += it::close }
        val lobby = lobby(relay)
        val host = host(lobby)
        // Two routers that let nothing direct through.
        host.socket.tamper = { relayed, send -> if (relayed) send() }
        val hostGame = device(host, 1)
        val friend = join(lobby, "Friend")
        friend.socket.tamper = { relayed, send -> if (relayed) send() }
        found(friend)
        friend.accept()
        val friendGame = device(friend, 2)
        playing(host, friend)
        assertTrue(host.status.value.relayed && friend.status.value.relayed)
        inStep(hostGame, friendGame)
        assertTrue(relay.carried > 1000)
        assertTrue("the internet address is offered", lobby.signals.any { signal -> signal["candidates"].toString().contains("198.51.100.7:") })

        // The way clears: the game goes on, directly or not.
        host.socket.tamper = null
        friend.socket.tamper = null
        inStep(hostGame, friendGame, frames = 300)
        friend.leave()
        host.leave()
        wait("both relays are given back") { relay.given == 0 }
    }

    @Test fun aGameThatDrifts() {
        val lobby = lobby()
        val host = host(lobby)
        val hostGame = device(host, 1)
        val friend = join(lobby, "Friend")
        found(friend)
        friend.accept()
        val friendGame = device(friend, 2)
        playing(host, friend)
        wait("a while in step") { friendGame.history.size > 100 }
        val loads = friendGame.loads
        // The host ignores a request within 3 seconds of the last.
        Thread.sleep(3200)
        friendGame.drift()
        wait("the game is sent again") { friendGame.loads > loads }
        playing(host, friend)
        inStep(hostGame, friendGame)
    }

    /** A PlayStation room is checked by memory, a piece every frame: a drift in memory is found and the game sent again. */
    @Test fun aDriftFoundByMemory() {
        val lobby = lobby()
        val host = host(lobby, game = game.copy(system = "ps1", core = "pcsx_rearmed_libretro"))
        val hostGame = device(host, 1)
        val friend = join(lobby, "Friend")
        found(friend)
        friend.accept()
        val friendGame = device(friend, 2)
        playing(host, friend)
        wait("a while in step") { friendGame.history.size > 100 }
        val loads = friendGame.loads
        Thread.sleep(3200)
        friendGame.drift()
        // The last piece is checked at the end of the window it falls in: within two windows of 120 frames.
        wait("the game is sent again") { friendGame.loads > loads }
        playing(host, friend)
        inStep(hostGame, friendGame)
    }

    /** The same with Windows' own online play hosting: its memory checks are the same as ours, until this game drifts. */
    @Test fun aDriftFoundByMemoryWithWindowsHosting() {
        val lobby = lobby()
        val pc = windows(lobby, "host", "ps1")
        wait("the PC's room: ${pc.lines}") { pc.said("code ") != null }
        val here = join(lobby, "Android")
        found(here)
        here.accept()
        val device = device(here, 2)
        playing(here, players = 2)
        // Four windows of 120 frames in step with no resend: the PC's checks equal ours.
        wait("a while in step") { device.history.size > 600 }
        fun sent() = pc.lines.count { "sending the game" in it }
        assertEquals("no resend while in step: ${pc.lines.filter { it.startsWith("log") }}", 1, sent())
        val loads = device.loads
        Thread.sleep(3200)
        device.drift()
        wait("the game is sent again: ${pc.lines.takeLast(5)}") { device.loads > loads && sent() == 2 }
        // In step again: four more windows, and nothing sent a third time.
        val from = device.history.size
        wait("in step again") { device.history.size > from + 600 }
        assertEquals("sent twice in all: ${pc.lines.filter { it.startsWith("log") }}", 2, sent())
    }

    /** And with Windows joining: its checks find its drift, and it asks again. */
    @Test fun aDriftFoundByMemoryWithWindowsJoining() {
        val lobby = lobby()
        val here = host(lobby, "Android", game = game.copy(system = "ps1", core = "pcsx_rearmed_libretro"), version = 2)
        device(here, 1)
        val pc = windows(lobby, "join", "ABC234")
        playing(here, players = 2)
        Thread.sleep(4000)
        assertTrue("no drift while in step: ${pc.lines}", pc.lines.none { "drifted" in it })
        pc.say("drift")
        wait("the PC finds its drift: ${pc.lines.takeLast(5)}") { pc.lines.any { "drifted" in it } }
    }

    /** A core with a counter that loading doesn't put back: every check differs, and sending the game again can't help. */
    @Test fun aCounterInTheStates() {
        val lobby = lobby()
        val host = host(lobby)
        val hostGame = device(host, 1, 60, clock = 1)
        val friend = join(lobby, "Friend")
        found(friend)
        friend.accept()
        val friendGame = device(friend, 2, 60, clock = 2)
        playing(host, friend)
        val loads = friendGame.loads
        // Checks at 5, 10 and 15 seconds: sent again at the first only.
        Thread.sleep(18_000)
        playing(host, friend)
        assertEquals(loads + 1, friendGame.loads)
        inStep(hostGame, friendGame, frames = 100)
    }

    /** The same with a friend on Windows: whichever of the two waits, the game is sent again once only. */
    @Test fun aCounterInTheStatesWithWindows() {
        val lobby = lobby()
        val here = host(lobby, "Android", version = 2)
        device(here, 1, 60, clock = 1)
        val pc = windows(lobby, "join", "ABC234")
        playing(here, players = 2)
        Thread.sleep(18_000)
        assertTrue("the PC saw that the games differ: ${pc.lines}", pc.lines.any { "drifted" in it })
        assertEquals("sent at the start and once more", 2, pc.lines.count { it.startsWith("frame 100 ") })
    }

    @Test fun aSlowHostAndAFastFriend() {
        val lobby = lobby()
        val host = host(lobby)
        val hostGame = device(host, 1)
        val friend = join(lobby, "Friend")
        found(friend)
        friend.accept()
        val friendGame = device(friend, 2)
        playing(host, friend)
        // The friend stops for a moment, then has frames to make up.
        friendGame.paused = true
        Thread.sleep(400)
        friendGame.paused = false
        inStep(hostGame, friendGame, frames = 300)
        hostGame.slow = 4_000_000
        inStep(hostGame, friendGame, frames = 300)
    }

    @Test fun declining() {
        val lobby = lobby()
        val host = host(lobby)
        device(host, 1)
        val friend = join(lobby, "Friend")
        found(friend)
        friend.decline("they don't have the game", "Add your own copy to play")
        assertEquals("Add your own copy to play", friend.status.value.problem)
        wait("the host hears why") { host.status.value.notice == "Friend can't join: they don't have the game" }
        wait("and the place is free again") { host.status.value.open && host.status.value.phase == NetplayPhase.WAITING }
    }

    @Test fun leavingBeforeAnswering() {
        val lobby = lobby()
        val host = host(lobby)
        device(host, 1)
        for (turn in 1..5) {
            val friend = join(lobby, "Friend $turn")
            found(friend)
            assertEquals("no place is lost", 1, friend.status.value.slot)
            friend.leave()
            wait("the place is free again") { host.status.value.notice == "Friend $turn left" }
        }
    }

    @Test fun noOneThere() {
        val lobby = lobby()
        val friend = join(lobby, "Friend")
        wait("an empty room ends at once", 5) { friend.status.value.phase == NetplayPhase.ENDED }
        assertEquals("No one is in that room. Check the code with your friend.", friend.status.value.problem)
        val wrong = NetplaySession.join("nope", "Friend", lobby.address)
        wait("a code that can't be one", 5) { wrong.status.value.phase == NetplayPhase.ENDED }
        val dead = NetplaySession.host(game, "Host", "http://127.0.0.1:1")
        wait("no lobby", 15) { dead.status.value.phase == NetplayPhase.ENDED }
        assertNotEquals(null, dead.status.value.problem)
    }

    @Test fun aGameWithoutStates() {
        val lobby = lobby()
        val host = host(lobby)
        val hostGame = device(host, 1).also { it.broken = true }
        val friend = join(lobby, "Friend")
        found(friend)
        friend.accept()
        device(friend, 2)
        ready(host, 2)
        assertNull(host.begin())
        wait("the friend is let go", 15) { friend.status.value.phase == NetplayPhase.ENDED }
        val frames = hostGame.frames
        wait("the host plays on") { hostGame.frames > frames + 50 }
        assertEquals(NetplayPhase.WAITING, host.status.value.phase)
    }

    /** The lobby (docs/online-cores.md, section 7): seats and statuses, a seat moved, Start, and an app from before it refused. */
    @Test fun aLobby() {
        val lobby = lobby()
        val host = host(lobby)
        val hostGame = device(host, 1)
        val friend = join(lobby, "Friend")
        found(friend)
        assertTrue(friend.lobbied)
        wait("the friend is seated, checking") { host.status.value.lobby?.seats?.any { it.name == "Friend" && it.status == "checking" } == true }
        friend.report("missing", listOf("mgba_libretro@x+k1:interp"), "Add your own copy")
        wait("the host sees why") { host.status.value.lobby?.seats?.any { it.name == "Friend" && it.status == "missing" && it.device == "android" } == true }
        assertEquals("Add your own copy", friend.status.value.notice)
        assertNotEquals("Start waits for everyone", null, host.begin())
        wait("the friend sees the lobby") { friend.status.value.lobby?.seats?.map { it.seat to it.status } == listOf(1 to "ready", 2 to "missing") }

        // Ready before its game is open: the game opens at the host's first 12 begin, then accept.
        friend.ready(listOf("mgba_libretro@x+k1:interp"))
        ready(host, 2)
        wait("the friend sees itself ready in seat 2") { friend.status.value.lobby?.seats?.any { it.you && it.seat == 2 && it.status == "ready" } == true }
        wait("the host's game runs a moment") { hostGame.frames >= 60 }
        Thread.sleep(300)
        assertEquals("the host's game waits in the lobby", 60, hostGame.frames)
        assertNull(host.begin())
        wait("the host's begin opens the friend's game") { friend.status.value.lobby?.waiting == false }
        assertEquals("the host waits for the friend's game", NetplayPhase.SYNCING, host.status.value.phase)
        friend.accept()
        val friendGame = device(friend, 2)
        playing(host, friend)
        assertEquals(mapOf(0 to "Host", 1 to "Friend"), host.status.value.players)
        assertEquals(mapOf(0 to "Host", 1 to "Friend"), friend.status.value.players)
        assertEquals(1, friend.status.value.slot)
        assertEquals(false, friend.status.value.lobby?.waiting)
        inStep(hostGame, friendGame)

        // Someone who joins and leaves the lobby of a room under way changes nothing for those playing.
        val passing = join(lobby, "Passing")
        found(passing)
        wait("seated") { host.status.value.lobby?.seats?.any { it.name == "Passing" } == true }
        passing.leave()
        wait("gone again") { host.status.value.lobby?.seats?.none { it.name == "Passing" } == true }
        inStep(hostGame, friendGame, frames = 300)
    }

    /** For now an app from before the lobby (no "v": 3 in its hello signal) plays the old way: its hello starts the game. */
    @Test fun anOlderJoiner() {
        val lobby = lobby()
        val host = host(lobby)
        val hostGame = device(host, 1)
        val old = NetplaySession.join("ABC234", "Old", lobby.address, 2).also { closing += it::leave }
        found(old)
        assertTrue(!old.lobbied)
        old.accept()
        val oldGame = device(old, 2)
        playing(host, old)
        assertEquals(false, host.status.value.lobby?.waiting)
        inStep(hostGame, oldGame)
    }

    /** A host can send a friend away before Start; the friend is told why. */
    @Test fun removedFromTheLobby() {
        val lobby = lobby()
        val host = host(lobby)
        device(host, 1)
        val friend = join(lobby, "Friend")
        found(friend)
        wait("seated") { host.status.value.lobby?.seats?.any { it.name == "Friend" } == true }
        host.remove(host.status.value.lobby!!.seats.first { it.name == "Friend" }.slot)
        wait("the friend is told", 10) { friend.status.value.phase == NetplayPhase.ENDED }
        assertEquals("The host removed you from the room.", friend.status.value.problem)
        wait("the seat is free") { host.status.value.lobby?.seats?.size == 1 && host.status.value.open }
    }
}
