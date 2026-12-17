package com.samgoldsteinm.kestrellab.emulation

import java.nio.ByteBuffer
import java.nio.ByteOrder
import android.os.Build
import android.net.Uri
import com.samgoldsteinm.kestrellab.library.ArcadeSets
import com.samgoldsteinm.kestrellab.library.Discs
import java.io.File
import java.security.MessageDigest
import com.samgoldsteinm.kestrellab.library.SystemFiles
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
    init {
        // Every room's events go to the log the player can share (Help), under "online".
        NetplaySession.log = { AppLog.write("online", it) }
    }

    /**
     * The consoles whose emulator is built from the same source with the same patches here, on the iPhone and on
     * Windows, so that all of them run the same frames. Their names on the wire are the core's library.
     */
    /**
     * Consoles added with builds (docs/online-cores.md, section 1): measured the same on all three apps. Played only with a
     * device that names its build and has this one, because an older app may have another revision or patches.
     */
    private val newer = setOf(GameSystem.Atari2600, GameSystem.ColecoVision, GameSystem.Intellivision, GameSystem.Atari5200,
        GameSystem.NeoGeo, GameSystem.SegaCd, GameSystem.Msx, GameSystem.Ps1, GameSystem.Saturn, GameSystem.N64,
        // Each device starts the match from the host's saves (message 20), as its states are too large to send.
        GameSystem.GameCube,
        // The Neo Geo's emulator, as the CDZ, with the player's own neocdz.zip.
        GameSystem.NeoGeoCd,
        // MAME, the large way: every device starts cold with the host's NVRAM, and is checked by its state every 600 frames.
        GameSystem.Arcade)

    val systems = setOf(GameSystem.Nes, GameSystem.Snes, GameSystem.Genesis, GameSystem.GameBoy, GameSystem.GameBoyColor, GameSystem.GameBoyAdvance,
        GameSystem.Sg1000, GameSystem.MasterSystem, GameSystem.GameGear, GameSystem.PcEngine, GameSystem.NeoGeoPocket, GameSystem.WonderSwan,
        GameSystem.Lynx, GameSystem.VirtualBoy, GameSystem.Atari7800) + newer


    /**
     * This device's build of a console's emulator (docs/online-cores.md, section 1): the core, its revision from the scripts in cores,
     * the patch set every app has the same (`k1`, or `k2` where it changed: MAME, whose rooms run its interpreted CPU cores with
     * -nodrc since mame-0003 took that line, and `k3` since mame-0004 numbers its disabled timers; Nintendo 64, Saturn and GameCube, built with nothing fused since 2026-12-17, and
     * Nintendo 64's room clock and seed, mupen64plus_next-0003) and the processor mode. Only interpreters here so far.
     */
    fun build(system: GameSystem): String? = BuildConfig.CORE_REVISIONS.split(',').firstOrNull { it.startsWith("${system.core}=") }
        ?.substringAfter('=')?.let { "${system.core}_libretro@$it+${if (system == GameSystem.Arcade) "k3" else if (system in patchSetK2) "k2" else "k1"}:interp" }
    private val patchSetK2 = setOf(GameSystem.Arcade, GameSystem.N64, GameSystem.Saturn, GameSystem.GameCube)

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
    private class Seat(private val session: NetplaySession, private val card: Boolean) : Room, NetplayGame {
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
        override fun state(): ByteArray? {
            val state = Native.state() ?: return null
            if (!card) return state
            // docs/online-cores.md, section 5: the state, the memory card, then the card's length (uint32, little-endian).
            val saved = Native.saveRam() ?: return null
            return ByteBuffer.allocate(state.size + saved.size + 4).order(ByteOrder.LITTLE_ENDIAN).put(state).put(saved).putInt(saved.size).array()
        }
        // ClownMDEmu writes its structures as they lie in memory, laid out differently on each kind of device: a state of
        // another size is from one of those, and is refused rather than read wrongly. Other emulators' sizes may vary.
        override fun load(state: ByteArray): Boolean {
            if (card) {
                if (state.size < 4) return false
                val length = ByteBuffer.wrap(state, state.size - 4, 4).order(ByteOrder.LITTLE_ENDIAN).int.toLong() and 0xFFFFFFFFL
                if (length > state.size - 4 || length != (Native.saveRam()?.size ?: -1).toLong()) return false
                val rest = state.size - 4 - length.toInt()
                return Native.takeSaveRam(state.copyOfRange(rest, state.size - 4)) && Native.takeState(state.copyOf(rest))
            }
            return (!Native.coreName().startsWith("ClownMDEmu") || state.size == Native.state()?.size) && Native.takeState(state)
        }
        override fun memoryPiece(index: Int, count: Int) = Native.memoryPiece(index, count)
        override fun runQuietly() = Native.runQuietly()
        override fun savePackage(): Map<String, ByteArray> = Session.matchPackage()
        override fun restart(files: Map<String, ByteArray>, clock: Long, done: () -> Unit) = Session.restartForMatch(files, clock, done)
        override fun pad(): NetPad = Pads.first.let { NetPad(it[0], it[1].toShort(), it[2].toShort(), it[3].toShort(), it[4].toShort()) }
    }

    /** Consoles whose save memory their states leave out: it goes with the state (docs/online-cores.md, section 5). */
    private val cardOutside = setOf(GameSystem.Ps1)

    /**
     * Options every device of a room plays with, whatever the host's own settings (docs/online-cores.md, section 6):
     * PlayStation on the interpreter, which every kind of device has and runs alike, and on the emulator's own replacement
     * BIOS, so no player needs the same file as another's.
     */
    fun roomOptions(system: GameSystem): Map<String, String> = when (system) {
        GameSystem.Ps1 -> mapOf("pcsx_rearmed_drc" to "disabled", "pcsx_rearmed_bios" to "HLE")
        // Nintendo 64 (docs/online-cores.md, section 6): the cached interpreter, the sound and graphics programs read
        // rather than run, one thread, and nothing the graphics chip draws copied back into the console's memory.
        GameSystem.N64 -> mapOf("mupen64plus-cpucore" to "cached_interpreter", "mupen64plus-rsp-plugin" to "hle",
            "mupen64plus-rdp-plugin" to "gliden64", "mupen64plus-ThreadedRenderer" to "False",
            "mupen64plus-EnableCopyColorToRDRAM" to "Off", "mupen64plus-EnableCopyDepthToRDRAM" to "Off",
            "mupen64plus-EnableCopyAuxToRDRAM" to "False")
        // GameCube (docs/online-cores.md, section 6, and the iPhone's Netplay): the cached interpreter (on two threads here, which
        // dolphin-0015 keeps in step: the self-test's memory checks match one thread's exactly, so an iPhone on one joins), the
        // sound chip's program read rather than run, nothing the graphics chip draws read back by the game, and nothing that
        // lets one device run ahead of another.
        GameSystem.GameCube -> mapOf("dolphin_cpu_core" to "5", "dolphin_main_cpu_thread" to "enabled", "dolphin_dsp_hle" to "enabled",
            "dolphin_dsp_jit" to "disabled", "dolphin_fast_disc_speed" to "disabled", "dolphin_vi_skip" to "disabled",
            "dolphin_cheats_enabled" to "disabled", "dolphin_gc_sp1" to "255", "dolphin_skip_gc_bios" to "enabled",
            "dolphin_emulation_speed" to "1.0", "dolphin_efb_access_enable" to "disabled", "dolphin_bbox_enabled" to "disabled",
            "dolphin_per_queries_enable" to "disabled", "dolphin_efb_to_texture" to "enabled", "dolphin_xfb_to_texture_enable" to "enabled")
        // Game Boy, Color and Advance: mGBA uses a BIOS file whenever one is present, so every device of a room runs its
        // built-in replacement instead (agreed with the iPhone and the PC, 2026-12-16).
        GameSystem.GameBoy, GameSystem.GameBoyColor, GameSystem.GameBoyAdvance -> mapOf("mgba_use_bios" to "OFF", "mgba_skip_bios" to "ON")
        // Arcade: no software lists, mouse or cheats, and MAME turning upright games itself (docs/online-cores.md, section 6).
        GameSystem.Arcade -> ArcadeSets.mameOptions
        else -> emptyMap()
    }

    /**
     * The system files each console's emulator reads with these options (docs/online-cores.md, section 2): one list of names
     * for each file it needs, in the order it tries them; the first one present counts.
     */
    private fun biosNames(system: GameSystem, options: Map<String, String>): List<List<String>> = when (system) {
        GameSystem.ColecoVision -> listOf(listOf("colecovision.rom", "coleco.rom"))
        GameSystem.Intellivision -> listOf(listOf("exec.bin"), listOf("grom.bin"))
        GameSystem.NeoGeo -> listOf(listOf(if (options["geolith_system_type"] == "aes") "aes.zip" else "neogeo.zip"))
        GameSystem.Atari5200 -> if (options["a5200_bios"] == "official") listOf(listOf("5200.rom")) else emptyList()
        GameSystem.MasterSystem -> if (options["gearsystem_bios_sms"] == "Enabled") listOf(listOf("bios.sms")) else emptyList()
        GameSystem.GameGear -> if (options["gearsystem_bios_gg"] == "Enabled") listOf(listOf("bios.gg")) else emptyList()
        // Which of the two the emulator reads depends on the disc's region, so each one the host has must be the same.
        GameSystem.Saturn -> listOf(listOf("sega_101.bin"), listOf("mpr-17933.bin"))
        GameSystem.NeoGeoCd -> listOf(listOf("neocdz.zip"))
        // dolphin_skip_gc_bios is forced on in a room: no system file is read.
        else -> emptyList()
    }

    private fun sha256(file: File): String = file.inputStream().use { input ->
        val sha = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(1 shl 16)
        while (true) { val read = input.read(buffer); if (read < 0) break; sha.update(buffer, 0, read) }
        sha.digest().joinToString("") { "%02x".format(it) }
    }

    /** The host's: the files its emulator will read, by name and fingerprint. */
    private fun bios(system: GameSystem): List<GameDescription.Bios> = biosNames(system, system.options()).mapNotNull { names ->
        names.firstNotNullOfOrNull { name -> File(SystemFiles.folder, name).takeIf { it.isFile }?.let { GameDescription.Bios(name, sha256(it)) } }
    }

    /**
     * The joiner's: null when, with the host's options, its emulator reads the same files as the host's; otherwise what to
     * tell the player. Only a file under the name the emulator reads first counts: the player's own files are never renamed.
     */
    private fun biosProblem(system: GameSystem, wanted: GameDescription): String? {
        val hosts = wanted.bios.associateBy { it.name }
        for (names in biosNames(system, wanted.options)) {
            val theirs = names.firstNotNullOfOrNull { hosts[it] } ?: continue
            val mine = names.firstNotNullOfOrNull { name -> File(SystemFiles.folder, name).takeIf { it.isFile } }
            if (mine == null) return "Your friend's ${system.label} uses the system file ${theirs.name}. Add your own copy in Settings, under System files, then join again."
            if (mine.name != theirs.name || sha256(mine) != theirs.sha256)
                return "Your ${mine.name} isn't the same as your friend's ${theirs.name}, so your games would drift apart. Both of you need the same system file."
        }
        return null
    }

    /** The size of a file that isn't in a zip, without reading it. */
    private fun sizeOf(uri: Uri): Long = KestrelApp.context.contentResolver.openFileDescriptor(uri, "r")?.use { it.statSize } ?: -1

    /**
     * A disc of several files (docs/online-cores.md): `disc:<SHA-256>:<total size>`, the SHA-256 over each track file's own key
     * in the order of its .cue, each followed by a line feed. Names don't count. Null when a track can't be read.
     */
    private fun discKey(game: Game): Pair<String, Long>? {
        val sheet = Uri.parse(game.uri)
        val text = KestrelApp.context.contentResolver.openInputStream(sheet)?.use { String(it.readNBytes(65536), Charsets.UTF_8) } ?: return null
        val files = Regex("""FILE\s+(?:"([^"]+)"|(\S+))""", RegexOption.IGNORE_CASE).findAll(text).map { it.groupValues[1].ifEmpty { it.groupValues[2] } }.distinct().toList()
        if (files.isEmpty()) return null
        val tracks = files.map { name ->
            val track = Discs.beside(sheet, name) ?: return null
            val size = sizeOf(track).takeIf { it >= 0 } ?: return null
            size to { KestrelApp.context.contentResolver.openInputStream(track)?.buffered() ?: throw java.io.IOException("a track can't be opened") }
        }
        return GameDescription.discKey(tracks) to tracks.sumOf { it.first }
    }

    private fun describe(game: Game): GameDescription {
        val build = build(game.system)
        // An arcade game: its set's name and the ROMs MAME reads for it, its parent's and BIOS's too (ArcadeSets.onlineKey).
        if (game.system == GameSystem.Arcade) {
            val key = ArcadeSets.onlineKey(game) ?: throw java.io.IOException("this arcade game's zip can't be read")
            return GameDescription(game.title, game.system.id, null, key, game.size, "${game.system.core}_libretro", build = build, bios = emptyList())
        }
        val bios = bios(game.system)
        if (game.entry == null && game.fileName.endsWith(".cue", ignoreCase = true)) {
            val (key, total) = discKey(game) ?: throw java.io.IOException("a track of this disc can't be read")
            return GameDescription(game.title, game.system.id, null, key, total, "${game.system.core}_libretro", build = build, bios = bios)
        }
        // Read as it streams, not into memory: a disc is large. A zipped game as it is inside its zip, so a friend's unpacked
        // copy is the same game.
        val size = if (game.entry == null) sizeOf(Uri.parse(game.uri)) else -1
        val data = if (size < 0) Library.read(game) else null
        val length = data?.size?.toLong() ?: size
        val identity = GameDescription.identify(length) { data?.inputStream() ?: Library.stream(game) }
        return GameDescription(game.title, game.system.id, identity.sha256, identity.contentKey, length, "${game.system.core}_libretro", build = build,
            bios = bios)
    }

    /** Opens a room and starts the game in it; the code is shown over the game. */
    fun host(game: Game) {
        if (App.playing != null || busy != null) return
        leave()
        problem = null
        // Rooms match games file by file, and a .m3u is only a list of names.
        if (game.extension == "m3u") {
            problem = "A game made of a disc list (.m3u) can't be played online yet. Add its first disc on its own, and play that online."
            return
        }
        // A large console's games are checked by their states when the emulator shows no memory to check (MAME).
        if (game.system == GameSystem.Arcade && ArcadeSets.sets[ArcadeSets.stem(game.fileName)]?.states == false) {
            problem = "MAME can't keep this game's place, so it can't be played online."
            return
        }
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
            Session.play(game, online = Session.Online(Seat(room, card = game.system in cardOutside), true, emptyMap(),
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
            // The host's first 12 begin or 20 start: a lobby's joiner opens its game now (docs/online-cores.md, section 7).
            if (next.lobby?.waiting == false && !next.host) opening?.let { opening = null; it() }
            if (next.phase == NetplayPhase.ENDED) {
                val why = next.problem
                session = null
                status = null
                busy = null
                problem = why
                if (App.playing != null && Session.online != null) {
                    Session.endOnline()
                    App.notice = (why ?: "The room was closed.").let { if (it.contains("playing on alone")) it else it.trimEnd('.') + ". You're playing on alone." }
                    AppLog.write("online", "shown over the game: ${App.notice}")
                }
            }
        }
    }

    /** The host's game, if the player has it: the same file, whatever it is called. */
    private suspend fun open(room: NetplaySession, wanted: GameDescription) {
        val system = GameSystem.of(wanted.system)
        // A link cable room (LinkCable.kt): joined from the joiner's own Game Boy game.
        if (wanted.system == com.samgoldsteinm.kestrellab.netplay.LinkSession.SYSTEM) return room.decline("they joined a link cable room as a game room",
            "That is a link cable room. Open your own Game Boy game's Play online page and type the code under Link cable.")
        // A host with a lobby (docs/online-cores.md, section 7) sees why this device can't play yet, and this player stays in its room.
        val lobby = room.lobbied
        if (system == null || system !in systems || !wanted.core.equals("${system.core}_libretro", ignoreCase = true)) {
            if (lobby) return room.report("old", emptyList(), "${wanted.title} can't be played online on this device yet. Leave the room, or ask your friend to pick another game.")
            return room.decline("their device can't play this console online yet", "${wanted.title} can't be played online on this device yet.")
        }
        busy = "Looking for ${wanted.title} in your library…"
        val found = try {
            withContext(Dispatchers.IO) {
                // The same size first: usually the right one, found without reading the others.
                // A disc of several files only matches another one: each is read whole.
                val sheet = wanted.contentKey?.startsWith("disc:") == true
                Library.games.filter { it.system == system && (it.entry == null && it.fileName.endsWith(".cue", ignoreCase = true)) == sheet }.sortedBy { it.size != wanted.size }.firstOrNull { game ->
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
        val builds = listOfNotNull(mine)
        val biosProblem = withContext(Dispatchers.IO) { runCatching { biosProblem(system, wanted) }.getOrElse { "Your system files for ${system.label} can't be read." } }
        if (lobby) when {
            // A game of the same name that is another file: another version or region of it.
            found == null -> {
                val near = Library.games.any { it.system == system && it.title.equals(wanted.title, ignoreCase = true) }
                return if (near) room.report("file", builds, "Your copy of ${wanted.title} isn't the same file as your friend's. To join, add exactly the same version of the game.")
                else room.report("missing", builds, "To join, add your own copy of ${wanted.title} to your library. It has to be exactly the same game file.")
            }
            system in newer && wanted.build == null -> return room.report("old", builds, "Your friend needs to update Kestrel Lab to play ${system.label} online with you.")
            biosProblem != null -> return room.report("bios", builds, biosProblem, need = wanted.bios.firstOrNull()?.name ?: "a system file")
            // Another build than the host's default is no reason to stay out: the host chooses one everyone has at Start.
        }
        when {
            found == null -> room.decline("they don't have the game", "To join, add your own copy of ${wanted.title} to your library. It has to be exactly the same game file.")
            // The game first, then the emulator: a host with several can change to this one.
            system in newer && wanted.build == null ->
                room.decline("their device needs a newer Kestrel Lab on yours for this console", "Your friend needs to update Kestrel Lab to play ${system.label} online with you.")
            !lobby && wanted.build != null && mine != null && !wanted.build.equals(mine, ignoreCase = true) ->
                room.declineBuild(listOf(mine), "Your friend's device uses another version of the ${system.label} emulator, so you can't play together yet.")
            biosProblem != null -> room.decline("their system file isn't the same as yours", biosProblem, code = "bios")
            App.playing != null -> room.decline("they're playing another game", "Close the game you're playing, then join again.")
            // In a lobby the game opens only when the host starts it with this device (its first 12 or 20, see follow).
            lobby -> { opening = { play(room, found, wanted, system, builds) }; room.ready(builds) }
            else -> play(room, found, wanted, system, builds)
        }
    }

    /** A lobby's joiner: its game, to open when the host starts it with this device. */
    private var opening: (() -> Unit)? = null

    private fun play(room: NetplaySession, found: Game, wanted: GameDescription, system: GameSystem, builds: List<String>) {
        if (App.playing != null) return room.decline("they're playing another game", "Close the game you're playing, then join again.")
        Session.play(found, fresh = true, online = Session.Online(Seat(room, card = system in cardOutside), false, wanted.options, started = { _, _ -> room.accept(builds) },
            failed = { why -> room.decline("the game didn't start on their device", why) }, left = { leave() }))
    }

    /** Leaves the room, or stops looking for one. The game, if it runs, is Session's business. */
    fun leave() {
        val room = session
        session = null
        opening = null
        status = null
        busy = null
        job?.cancel()
        job = null
        room?.leave()
    }

    fun forget() { problem = null }

    /** The game is open and waits in the room's lobby (docs/online-cores.md, section 7). */
    val inLobby: Boolean get() = Session.online != null && status?.lobby?.waiting == true

    /** The host's Start in the lobby (and a large console's Restart with everyone): null once started, else why not. */
    fun start(): String? = session?.begin()

    /** The host, in the lobby: a player is sent away. By the session's handle for them. */
    fun remove(slot: Int) { session?.remove(slot) }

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
