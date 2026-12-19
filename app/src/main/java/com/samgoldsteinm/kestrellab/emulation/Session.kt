package com.samgoldsteinm.kestrellab.emulation

import android.graphics.Rect
import android.net.Uri
import android.provider.DocumentsContract
import android.system.Os
import android.view.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.samgoldsteinm.kestrellab.App
import com.samgoldsteinm.kestrellab.KestrelApp
import com.samgoldsteinm.kestrellab.Prefs
import com.samgoldsteinm.kestrellab.library.ArcadeSets
import com.samgoldsteinm.kestrellab.library.Discs
import com.samgoldsteinm.kestrellab.library.GameSystem
import com.samgoldsteinm.kestrellab.sync.Share
import com.samgoldsteinm.kestrellab.library.Game
import com.samgoldsteinm.kestrellab.library.Library
import com.samgoldsteinm.kestrellab.library.NeoGeoSets
import com.samgoldsteinm.kestrellab.library.SystemFiles
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** The game being played. Everything here runs on the main thread; the slow parts go elsewhere, one at a time. */
object Session {
    enum class Stage { Loading, Playing, Failed }

    /**
     * What a game played online needs from its room. A joiner plays with the host's options and its own saves stay as
     * they are. Everything but `room` is called on the main thread.
     */
    class Online(val room: Room, val host: Boolean, val options: Map<String, String>, val started: (options: Map<String, String>, rate: Float) -> Unit,
                 val failed: (String) -> Unit, val left: () -> Unit,
                 /** No friend is there yet: the room can wait while the player sends its code from another app. */ val waits: () -> Boolean = { false })

    /** How the game being played was started, to start it again with another save folder, save file and options. */
    private var startAgain: ((String, String, Array<String>) -> String?)? = null
    /** The player's own save file of the game being played; null for a guest's. */
    private var ownSave: File? = null
    /** A large console's match: its save file, kept apart from the player's own. */
    private var matchSave: File? = null
    /** The player's own save folder of the game being played; null for a guest's. */
    private var ownFolder: File? = null
    /** The game's save folder, a guest's too: where its Dolphin shader caches are kept between games (MatchShaders). */
    private var shaderHome: File? = null
    /** A GameCube or Wii match that was lent the game's shader caches: they go back to [shaderHome] when it ends. */
    private var shadersLent = false

    /** The GameCube's memory card folders (slot A) in a game's save folder: Dolphin's User/GC/<region>/Card A. */
    private fun cardFolders(own: File) = File(own, "User/GC").listFiles()?.map { File(it, "Card A") }?.filter { it.isDirectory }.orEmpty()

    /** The host's saves a large console's match starts from (docs/online-cores.md, section 4). */
    fun matchPackage(): Map<String, ByteArray> {
        val files = LinkedHashMap<String, ByteArray>()
        Native.saveRam()?.takeIf { it.isNotEmpty() }?.let { files["battery"] = it }
        // The GameCube: slot A's .gci files. A game's save folder is its own, so they are all this game's.
        if (App.playing?.system == GameSystem.GameCube) ownFolder?.let(::cardFolders)?.forEach { card ->
            card.listFiles { file -> file.isFile && file.name.endsWith(".gci", ignoreCase = true) }?.forEach { files.putIfAbsent(it.name, it.readBytes()) }
        }
        // An arcade game: MAME's NVRAM files for the set (its settings, scores and coin counts), as it last wrote them.
        App.playing?.let(ArcadeSets::nvramName)?.let { set ->
            ownFolder?.let { File(it, "mame/nvram/$set") }?.listFiles { file -> file.isFile }?.forEach { files.putIfAbsent(it.name, it.readBytes()) }
        }
        return files
    }

    /**
     * A large console's match (docs/online-cores.md, section 4): the game starts again from cold, with only the host's saves
     * in a folder of its own and the room's clock. The player's own saves are not touched; a host's is brought back from the
     * match when the game ends. From any thread; `done` once the new game is ready.
     */
    fun restartForMatch(files: Map<String, ByteArray>, clock: Long, done: () -> Unit): Boolean {
        val game = App.playing ?: return false
        KestrelApp.scope.launch {
            lock.withLock {
                val room = online ?: return@withLock AppLog.write("online", "the match didn't start the game again: the room had ended")
                if (App.playing?.id != game.id || stage != Stage.Playing) return@withLock AppLog.write("online", "the match didn't start the game again: the game was no longer playing")
                val again = startAgain ?: return@withLock AppLog.write("online", "the match didn't start the game again: it can't be started again")
                halt()
                val wrong = withContext(Dispatchers.IO) {
                    Native.stop()
                    val home = shaderHome
                    val dolphin = game.system == GameSystem.GameCube || game.system == GameSystem.Wii
                    val before = File(KestrelApp.context.filesDir, "Match")
                    // A match started again: what the last one compiled is kept before its folder goes.
                    if (shadersLent && home != null) AppLog.write("online", MatchShaders.bringBack(File(before, "saves"), home))
                    val folder = before.apply { deleteRecursively(); mkdirs() }
                    val saves = File(folder, "saves").apply { mkdirs() }
                    // Dolphin's shader caches (graphics only), so the match doesn't compile every shader again while it plays.
                    if (dolphin && home != null) AppLog.write("online", MatchShaders.lend(home, saves))
                    withContext(Dispatchers.Main) { shadersLent = dolphin && home != null }
                    // An arcade game's files are MAME's NVRAM, which it reads from its own folder for the set.
                    val into = ArcadeSets.nvramName(game)?.let { File(saves, "mame/nvram/$it").apply { mkdirs() } } ?: saves
                    for ((name, bytes) in files) if (name != "battery") File(into, name).writeBytes(bytes)
                    val battery = File(folder, "battery.sav")
                    files["battery"]?.let(battery::writeBytes)
                    withContext(Dispatchers.Main) { matchSave = battery }
                    // Dolphin's determinism patch (dolphin-0010) reads the room's clock and slot A's folder from these.
                    // So does MAME's (mame-0003): the machine's clock, in universal time on every device.
                    if (game.system == GameSystem.Arcade) Native.env("KESTREL_NETPLAY_RTC", clock.coerceAtLeast(1).toString())
                    if (game.system == GameSystem.GameCube) {
                        Native.env("KESTREL_NETPLAY_RTC", clock.coerceAtLeast(1).toString())
                        Native.env("KESTREL_NETPLAY_GCI_A", saves.path)
                    }
                    val more = roomLater.flatMap { listOf(it.key, it.value) }.toTypedArray() + matchOptions(game.system, clock)
                    // The options the match runs with: those of the first start, then these on top.
                    AppLog.write("online", "the match starts the game again with ${files.size} saves (${files.keys.sorted().joinToString().ifEmpty { "none" }}), " +
                        "clock $clock, and on top of the first start's options " + more.toList().chunked(2).joinToString(", ") { it.joinToString("=") })
                    again(saves.path, battery.path, more)
                }
                if (wrong != null) {
                    AppLog.write("online", "the match's game didn't start: $wrong")
                    problem = wrong
                    stage = Stage.Failed
                    room.failed(wrong)
                    online = null
                    return@withLock
                }
                surface?.let(Native::surface)
                applySettings()
                Native.speed(1f)
                Native.room(room.room)
                go()
                AppLog.write("online", "the match's game is running: ${Native.coreName()}")
                done()
            }
        }
        return true
    }

    /** What every device of a large console's match sets: a start that doesn't depend on this device's clock or chance. */
    /** The room's settings a waiting host leaves until the match starts (see [waits]). */
    private var roomLater = emptyMap<String, String>()

    /** A GameCube room's host: the match starts the game again anyway, so the room's slow, exact settings can wait for it. */
    private fun waits(game: Game, guest: Boolean) = !guest && game.system == GameSystem.GameCube

    private fun matchOptions(system: GameSystem, clock: Long): Array<String> = arrayOf("kestrel_seed", "1") + when (system) {
        // The console's clock from the room's (mednafen_saturn-0001, mupen64plus_next-0003), moved on by the frames run.
        GameSystem.Saturn, GameSystem.N64 -> arrayOf("kestrel_rtc", clock.toString())
        // Shaders compiled while the game runs: drawn a moment later instead of pausing both devices. Each device's own
        // choice, never announced: it changes only the picture (rooms keep the game from reading what is drawn).
        GameSystem.GameCube -> arrayOf("dolphin_netplay_rtc", clock.toString(), "dolphin_shader_compilation_mode", "3")
        GameSystem.Wii -> arrayOf("dolphin_shader_compilation_mode", "3")
        else -> emptyArray()
    }

    /** The room this game is played in. */
    var online by mutableStateOf<Online?>(null)
        private set
    /** The game plays online through a community server (CommunityOnline): fast-forward, rewind, cheats and loading saves are off. */
    var community by mutableStateOf(false)
        private set
    /** The game runs on its console's usual emulator, so the place it is left at can be kept (not on melonDS DS, online). */
    private var keepsPlace = true
    private var guest = false // joined a friend's room: nothing of it is written to this player's saves
    /** The emulator the game being played runs on (CoreChoice): the console's own unless the player chose another. */
    var core = ""
        private set

    var stage by mutableStateOf(Stage.Loading)
        private set
    var problem by mutableStateOf("")
        private set
    var paused by mutableStateOf(false)
        private set
    var speed by mutableFloatStateOf(1f)
        private set
    /** The moments to go back to are on screen. */
    var rewinding by mutableStateOf(false)
        private set
    /** The rewind timeline (ui/RewindTimeline.kt) is open over the paused game. */
    var timeline by mutableStateOf(false)
        private set
    /** Seconds played since the last save for the timeline; it carries over pauses, as on the iPhone. */
    private var autoSeconds = 0
    /** Goes up when a state is written or removed, so lists of them look again. */
    var savesChanged by mutableStateOf(0)
        private set

    private val lock = Mutex()
    private var surface: Surface? = null
    private var area = Rect()
    private var touching = false
    /** Frames the game made in the last second, for the player who wants to see it. */
    var rate by mutableFloatStateOf(0f)
        private set
    private var watch: Job? = null
    private var since = 0L
    private var foreground = true
    private var away = false // out of sight, with the room still open

    /** Straight into the game: where it was left, or the given state, or from the start. */
    /** An Xbox game started in this process: the emulator holds it until the app starts again. */
    private var xboxStarted = false

    /** Emulators that start one game in each run of the app: another game on them restarts the app first. */
    val oncePerRun get() = setOf(GameSystem.Dos, GameSystem.Pc98)
    private val startedOnce = mutableSetOf<GameSystem>()

    /** The 3DS or Vita game whose need for decrypting was just looked at, so the start that follows goes ahead. */
    private var checked3ds: String? = null

    fun play(game: Game, from: SaveState? = null, fresh: Boolean = false, online: Online? = null) {
        if (App.playing != null) return
        if (game.system == GameSystem.Xbox && xboxStarted || game.system in startedOnce) {
            App.restartFor = game
            online?.failed?.invoke("Kestrel Lab has to restart before another ${game.system.label} game")
            return
        }
        // A game the app keeps itself on an SD card that was taken out says so, rather than that it can't be opened.
        com.samgoldsteinm.kestrellab.library.Storage.missing(game)?.let { words ->
            if (online != null) online.failed(words) else App.notice = words
            return
        }
        // An encrypted 3DS game is decrypted first, once, with the player's own keys (N3dsDecryption).
        // A protected Vita game without its license can't be installed: say how to add it (VitaLicense).
        if ((game.system == GameSystem.N3ds || game.system == GameSystem.Vita) && checked3ds != game.id) {
            KestrelApp.scope.launch {
                val vita = game.system == GameSystem.Vita
                val needs = withContext(Dispatchers.IO) {
                    runCatching { if (vita) com.samgoldsteinm.kestrellab.library.VitaLicense.blocks(game) else N3dsDecryption.needs(game) }.getOrDefault(false)
                }
                when {
                    !needs -> { checked3ds = game.id; play(game, from, fresh, online); checked3ds = null }
                    vita -> { online?.failed("This Vita game is encrypted"); com.samgoldsteinm.kestrellab.library.VitaLicense.locked = game }
                    online != null -> online.failed("This 3DS game is encrypted. Play it once by itself first, so Kestrel Lab decrypts it with your keys")
                    else -> N3dsDecryption.begin(game, from, fresh)
                }
            }
            return
        }
        if (game.system == GameSystem.IphoneOs) {
            if (online != null) return online.failed("Old iPhone games can't be played online")
            KestrelApp.scope.launch {
                val file = withContext(Dispatchers.IO) { runCatching { OldIphone.prepare(game) } }
                file.onSuccess { Library.markPlayed(game.id); OldIphone.start(KestrelApp.context, it) }
                    .onFailure { App.notice = (it as? com.samgoldsteinm.kestrellab.library.Storage.CardMissing)?.message
                        ?: "This game couldn't be copied to where its emulator reads it. Check the free space." }
            }
            return
        }
        this.online = online
        guest = online != null && !online.host
        val guest = guest
        ArcadeSets.playing(game)
        App.playing = game
        stage = Stage.Loading
        slowEffect = false
        AppLog.write("game", "starting a ${game.system.label} game: emulator lib${game.system.core}_libretro.so, file '${game.fileName}' (.${game.extension}" +
            (if (game.system in Discs.systems) ", a disc)" else ")") + ", " + when { from != null -> "from a save state"; fresh -> "from the start"; else -> "where it was left" } +
            (if (online != null) ", online" + if (guest) " as a guest" else " as the host" else ""))
        paused = false
        rewinding = false
        speed = 1f
        speedBeforeHold = null
        KestrelApp.scope.launch {
            lock.withLock {
                var note: String? = null
                val wrong = withContext(Dispatchers.IO) {
                    // Online through community servers, unless in a room: a room gets no option of these and every variable cleared.
                    val community = CommunityOnline.launch(game, online != null)
                    // Online through a community server on another emulator (the DS's melonDS DS, which has Wi-Fi), whatever the player
                    // chose; in a room always the console's own emulator, whatever the player chose: every device of a room plays alike.
                    val elsewhere = community.core != game.system.core
                    val core = if (elsewhere) community.core else CoreChoice.forGame(game, online != null)
                    withContext(Dispatchers.Main) { this@Session.core = core }
                    if (core != game.system.core) AppLog.write("game", "on the emulator chosen for it: lib${core}_libretro.so")
                    if (game.system == GameSystem.NeoGeo) NeoGeoSets.shareBios()
                    // An experimental console whose emulator this build or this device doesn't have: said plainly, before anything else.
                    Experimental.unavailable(game.system)?.let { return@withContext it }
                    if (CoreChoice.needsSystemFiles(core)) SystemFiles.missing(game)?.let { return@withContext it }
                    val disc = game.system in Discs.systems
                    GameFiles.offer(if (disc) game else null)
                    // These emulators call a file they can't open one they don't know, after a long start: said first, and rightly.
                    if (game.system in com.samgoldsteinm.kestrellab.library.SwitchFiles.systems && !GameFiles.readable(game))
                        return@withContext "This game's file can't be opened. It may have been moved, its card may have come loose, or its folder is no longer shared with Kestrel Lab. Copying it to this device and adding it again may help."
                    if (disc && game.extension == "cue" && !DocumentsContract.isTreeUri(Uri.parse(game.uri)))
                        return@withContext "This disc is made of several files. Add the folder it is in, instead of the file, so all of them can be opened."
                    // An arcade game is its ROM set and the sets beside it, laid out under MAME's names; never read into memory.
                    val arcade = game.system in ArcadeSets.systems
                    val staged = if (arcade) ArcadeSets.prepare(game)
                        ?: return@withContext "This game's file can't be opened. It may have been moved, or its folder is no longer shared with Kestrel Lab." else null
                    // A MAME Neo Geo set filed under Neo Geo: Geolith opens the .neo made from it.
                    val neo = if (NeoGeoSets.needsConversion(game)) try {
                        NeoGeoSets.converted(game)
                    } catch (problem: NeoGeoSets.Problem) {
                        return@withContext problem.message
                    } else null
                    val data = try {
                        if (disc || arcade) ByteArray(0) else neo?.readBytes() ?: Library.read(game)
                    } catch (_: Exception) {
                        return@withContext "This game's file can't be opened. It may have been moved, or its folder is no longer shared with Kestrel Lab."
                    } catch (_: OutOfMemoryError) {
                        return@withContext "This game is too big to open."
                    }
                    val context = KestrelApp.context
                    val system = try {
                        EngineFiles.folder(game.system) ?: SystemFiles.folder
                    } catch (_: java.io.IOException) {
                        return@withContext "There isn't enough free space to open this game."
                    }
                    val saves = File(context.filesDir, "Saves").apply { mkdirs() }
                    val own = if (CoreChoice.ownFolder(core)) File(saves, game.id).apply { mkdirs() } else saves
                    // A computer writes to its disks as it is played: each game plays from a copy of its own in its folder, kept
                    // from one play to the next, as on the iPhone. The player's own file is never written to.
                    val working = if (game.system !in com.samgoldsteinm.kestrellab.library.Computers.workingCopies) null
                        else File(own, game.fileName.substringAfterLast('/')).also { if (!it.isFile) it.writeBytes(data) }
                    // For the few emulators that only open files: a copy that lasts as long as the game is being played.
                    val content = File(context.cacheDir, "Playing").apply { deleteRecursively(); mkdirs() }
                    // The emulator tells a CreatiVision game from a ColecoVision one by this, whatever the player's file is called.
                    val ending = if (game.system == GameSystem.CreatiVision) "crv" else if (NeoGeoSets.needsConversion(game)) "neo" else game.extension
                    val wii = if (game.system != GameSystem.Wii) null
                        else GameSettings[game].wii ?: WiiController.suggested(Discs.wiiCode(Uri.parse(game.uri)))
                    // The Wii: with a MotionPlus or not, and whose Remotes move by sensors from the start (WiiMotion).
                    val wiiDevice = withContext(Dispatchers.Main) { this@Session.wii = wii; wii?.let { WiiMotion.prepare(game, it, online != null) } ?: 0 }
                    CommunityOnline.apply(community)
                    withContext(Dispatchers.Main) { this@Session.community = community.on; keepsPlace = !elsewhere }
                    if (community.on) AppLog.write("online", "${game.system.label} online through community servers, on lib${community.core}_libretro.so")
                    val sharpness = Resolution.options(game.system, GameSettings[game].resolution, GameSettings[game].performance())
                    // Battery saver: the console's own resolution, when it is on as the game starts. Never in a room.
                    val saving = if (guest) null else BatterySaver.resolution(game, online != null, sharpness)
                    withContext(Dispatchers.Main) { lowered = saving != null }
                    val chosen = if (guest) online!!.options else game.system.options() + GameLanguage.options(game.system, GameSettings[game].language) +
                        (saving ?: sharpness) + GameSettings[game].patches(game.system) + GameSettings[game].view(game.system) +
                        CoreChoice.options(core) +
                        // The console's start-up screen, from the player's own file, unless its switch is off; never in a room.
                        StartupScreens.options(game.system, core, online != null) + listOfNotNull(CoreChoice.controller(core, game.system)?.let { "kestrel_device" to it.toString() }) +
                        // The Wii's pointer: the right stick of a controller, or a finger on the picture or an iPhone that is turned.
                        (if (wii == null) emptyMap() else mapOf("kestrel_device" to wiiDevice.toString()) + WiiMotion.options(game, online != null, Pads.connected && !PhonePads.aims)) +
                        // A room's host: what every device of a room has to play with (joiners take the host's options). A
                        // GameCube host plays on at full speed while it waits: every device starts again when the match
                        // begins (restartForMatch), and only then with the room's slower, exact settings.
                        (if (online != null && !waits(game, guest)) OnlinePlay.roomOptions(game.system) else emptyMap())
                    withContext(Dispatchers.Main) {
                        roomLater = if (online != null && waits(game, guest)) OnlinePlay.roomOptions(game.system) else emptyMap()
                    }
                    // HD texture packs change only what is drawn, so each device of a room keeps its own choice.
                    val packs = TexturePacks.supports(game.system) && GameSettings[game].hdTextures
                    if (packs) TexturePacks.link(game.system, own, system)
                    val options = (chosen + community.options + TexturePacks.options(game.system, packs)).flatMap { listOf(it.key, it.value) }.toTypedArray()
                    Pads.stick = game.system.hasStick && wii != WiiController.Sideways
                    // The Miis, and the saves it doesn't have yet, from the player's imported Wii system backup (WiiNand).
                    if (game.system == GameSystem.Wii && game.id != com.samgoldsteinm.kestrellab.library.WiiNand.MII_ID && online == null)
                        com.samgoldsteinm.kestrellab.library.WiiNand.seed(File(own, "User/Wii"))
                    // The player's keys, where the Wii U emulator reads them.
                    if (game.system == GameSystem.WiiU) File(SystemFiles.folder, "Cemu/keys.txt").takeIf { it.isFile }
                        ?.copyTo(File(system, "Cemu/keys.txt"), overwrite = true)
                    // The player's own keys and firmware, where the Switch and Switch 2 emulators look for them.
                    if (game.system in com.samgoldsteinm.kestrellab.library.SwitchFiles.systems) com.samgoldsteinm.kestrellab.library.SwitchFiles.prepare(game.system, system)
                    // The player's own MSX2+ ROMs, where blueMSX's machine looks for them.
                    if (game.system == GameSystem.Msx) for (name in SystemFiles.MSX) {
                        val mine = File(SystemFiles.folder, name)
                        val there = File(system, "bluemsx/Machines/Shared Roms/$name")
                        if (mine.isFile) mine.copyTo(there, overwrite = true) else there.delete()
                    }
                    // Neko Project II kai keeps its settings and its states' scratch files in its own folder, which it can't make.
                    if (game.system == GameSystem.Pc98) File(SystemFiles.folder, "np2kai").mkdirs()
                    // The C128 starts as a C64 too, on the C64's own KERNAL and BASIC, which VICE looks for beside the C128's.
                    if (game.system == GameSystem.C128) for (name in listOf("kernal-901227-03.bin", "basic-901226-01.bin")) {
                        val mine = File(SystemFiles.folder, "vice/C64/$name")
                        if (mine.isFile) mine.copyTo(File(SystemFiles.folder, "vice/C128/$name"), overwrite = true)
                    }
                    // The GameCube's IPL where Dolphin looks for it, while its start-up screen is to be shown.
                    StartupScreens.prepare(game.system, core, online != null, system)
                    if (game.system == GameSystem.Ps2) Native.env("KESTREL_PS2_BIOS_DIR", File(SystemFiles.folder, SystemFiles.PS2).path)
                    // This emulator opens the disc's own file, not the .cue that names it.
                    val file = if (core == "armsx2" && game.extension == "cue") Discs.firstTrack(Uri.parse(game.uri)) ?: game.fileName
                        // A 3DS game decrypted with the player's keys starts from its decrypted copy.
                        else if (game.system == GameSystem.N3ds) N3dsDecryption.ready(game)?.let(GameFiles::use) ?: game.fileName
                        else game.fileName
                    // A game on several discs starts with all of them in the emulator's list; in a room, with the first only.
                    val discList = if (disc && online == null) GameFiles.discList(game) else null
                    // Only a large console's match sets these (restartForMatch).
                    Native.env("KESTREL_NETPLAY_RTC", null)
                    Native.env("KESTREL_NETPLAY_GCI_A", null)
                    Achievements.prepare(game.system, online != null)
                    // The same start, with another save folder and save file and more options: a large console's match.
                    val begin = { folder: String, battery: String, more: Array<String> ->
                        Native.start("lib${core}_libretro.so", if (working != null) ByteArray(0) else data,
                            if (disc) GameFiles.FOLDER + (discList ?: file) else staged?.path ?: working?.path ?: "${saves.path}/${game.id}.$ending",
                            // blueMSX reads its machines straight from the folder it is given; the others add their own name.
                            if (game.system == GameSystem.Msx) File(system, "bluemsx").path else system.path,
                            folder, battery, content.path, options + more, online != null)
                    }
                    AppLog.openCore()
                    SwitchMemory.prepare(game)
                    SwitchMemory.watch(game)
                    AppLog.write("game", "loading, with options " + options.toList().chunked(2).joinToString(", ") { it.joinToString("=") }.ifEmpty { "none" })
                    // The emulator can close the whole app while it loads: the next start says what was loading.
                    Reports.playing(game, loading = true)
                    withContext(Dispatchers.Main) { startAgain = begin; ownSave = if (guest) null else File(saves, "${game.id}.sav"); ownFolder = if (guest) null else own; shaderHome = own; shadersLent = false }
                    // melonDS DS hands the DS's save over as battery memory: the file the usual DS core keeps it in, so either continues it.
                    val battery = if (elsewhere && game.system == GameSystem.Ds) File(own, "${game.id}.sav").path else "${saves.path}/${game.id}.sav"
                    // A guest of a room that sends its state plays from an empty folder of its own (as on the iPhone): a Saturn's or
                    // Sega CD's backup memory starts as nothing on every device, and nothing of the room is written over this
                    // player's saves. GameCube and Wii keep the game's folder for its shader caches; their match starts again
                    // from a folder of the host's saves anyway.
                    val startIn = if (guest && game.system != GameSystem.GameCube && game.system != GameSystem.Wii)
                        File(context.cacheDir, "Room saves").apply { deleteRecursively(); mkdirs() } else own
                    begin(startIn.path, if (guest) "" else battery, emptyArray())?.let { return@withContext if (arcade) ArcadeSets.loadProblem(game) else it }
                    // A place kept by the usual emulator can't be opened by another.
                    // Nor is the place where a game was left on another core (Emulator cores, Game settings): it starts afresh.
                    val state = from ?: if (fresh || guest || !Prefs.resumeGames || elsewhere) null else SaveStates.automatic(game.id)
                        ?.takeIf { it.core == null || SaveStates.sameCore(it.core, Native.coreName()) }
                    if (state != null) {
                        val automatic = from == null
                        if (automatic) SaveStates.opening(game.id)
                        note = open(state)
                        if (automatic) SaveStates.opening(null)
                    }
                    // The player's cheats, before the first frame; none in a room.
                    Cheats.started(game, online != null || community.on)
                    null
                }
                if (App.playing?.id != game.id) return@withLock // left while it was loading; `leave` is waiting to stop it
                if (wrong != null) {
                    AppLog.write("game", "failed: $wrong")
                    Reports.playing(null)
                    problem = wrong
                    stage = Stage.Failed
                    online?.failed?.invoke(wrong)
                    this@Session.online = null
                    return@withLock
                }
                note?.let { App.notice = it }
                Library.markPlayed(game.id)
                since = System.currentTimeMillis()
                stage = Stage.Playing
                if (game.system == GameSystem.Xbox) xboxStarted = true
                if (game.system in oncePerRun) startedOnce += game.system
                Reports.playing(game)
                AppLog.write("game", "running: ${Native.coreName()} at ${"%.2f".format(java.util.Locale.US, Native.rate())} frames a second" + (note?.let { ", $it" } ?: ""))
                Motion.start(game.system)
                if (game.system == GameSystem.Wii) WiiMotion.resume()
                DiscSwitch.look()
                Native.volume(Prefs.volume)
                surface?.let(Native::surface)
                applySettings()
                BatterySaver.started(game, online != null, lowered)
                if (Prefs.keepReplay && online == null) startReplay(game)
                if (online != null && this@Session.online === online) {
                    Native.speed(1f)
                    Native.room(online.room)
                    // A waiting GameCube host names the room's settings it will play the match with.
                    online.started(Native.options().toList().chunked(2).associate { it[0] to it[1] } + roomLater, Native.rate())
                    paused = false
                    if (foreground) go() else background()
                } else if (foreground && !paused) go() else paused = true
            }
        }
    }

    /** Null when the state was loaded, else why not. */
    private fun open(state: SaveState): String? {
        val core = state.core
        if (core != null && !SaveStates.sameCore(core, Native.coreName())) {
            // Another core chosen in Emulator cores or Game settings, or another version of the same one.
            return "That save state was made with $core, and this game is now on ${Native.coreName()}, so it can't be opened. " +
                "Your in-game saves are fine."
        }
        return if (Native.load(unpacked(state.file).path)) null else "That save state couldn't be opened. Your in-game saves are fine."
    }

    /** A big state from the iPhone is kept compressed, as it came (sync/AppleLz4.kt): the emulator gets it unpacked. */
    private fun unpacked(file: java.io.File): java.io.File {
        val head = runCatching { file.inputStream().use { input -> ByteArray(4).also { if (input.read(it) != 4) return file } } }.getOrNull() ?: return file
        if (!com.samgoldsteinm.kestrellab.sync.AppleLz4.isPacked(head)) return file
        val plain = java.io.File(KestrelApp.context.cacheDir, "state-unpacked.state")
        return runCatching {
            file.inputStream().buffered(1 shl 20).use { input ->
                input.skip(4)
                plain.outputStream().buffered(1 shl 20).use { com.samgoldsteinm.kestrellab.sync.AppleLz4.unpack(input, it) }
            }
            plain
        }.getOrElse { AppLog.write("game", "a compressed state couldn't be unpacked: ${it.message}"); file }
    }

    /** Does `work` on a game's saves while nothing is playing it; false when it is being played. */
    suspend fun withSaves(game: String, work: () -> Unit): Boolean = lock.withLock {
        if (App.playing?.id == game) return@withLock false
        withContext(Dispatchers.IO) { work() }
        savesChanged++
        true
    }

    fun pause() {
        if (paused || App.playing == null) return
        paused = true
        Motion.stop()
        WiiMotion.pause()
        Pads.release()
        // In a room the menu opens over the game: the others are still playing.
        if (online != null) return
        if (stage == Stage.Playing) halt()
        countTime()
    }

    /** The room is over: the game goes on alone, on this device's controls. */
    fun endOnline() {
        val was = online ?: return
        online = null
        was.left()
        if (stage != Stage.Playing) return
        Native.room(null)
        if (paused) {
            halt()
            countTime()
        }
    }

    /** The game slowed down with its screen effect on for a while: the offer to turn the effect off shows (ui/InGameNotes.kt). */
    var slowEffect by mutableStateOf(false)

    private fun go() {
        Native.run(true)
        val game = App.playing ?: return
        if (Prefs.rumble && GameSettings[game].rumble) Rumble.start()
        watch?.cancel()
        val effects = EffectWatch()
        watch = KestrelApp.scope.launch {
            var frames = Native.frames()
            var time = System.nanoTime()
            var unsaved = 0
            while (isActive) {
                delay(1000)
                // Should Android end the app without a word, at most half a minute is lost.
                if (++unsaved >= 30 && online == null && keepsPlace && game.system.states && !game.system.bigStates) {
                    unsaved = 0
                    keepPlace(game)
                }
                // A save for the rewind timeline every so often, on the consoles whose states are small. Not in a room.
                val interval = Prefs.autoSave
                if (interval > 0 && online == null && !guest && keepsPlace && autoSaves(game.system) && ++autoSeconds >= interval) {
                    autoSeconds = 0
                    KestrelApp.scope.launch {
                        lock.withLock { if (App.playing?.id == game.id && !paused) withContext(Dispatchers.IO) { SaveStates.writeSeries(game.id) } }
                        savesChanged++
                    }
                }
                BatterySaver.tick(game, online != null)
                val now = Native.frames()
                val at = System.nanoTime()
                rate = (now - frames) * 1e9f / (at - time)
                val own = GameSettings[game]
                if (effects.record(rate, Native.rate(), online == null && speed == 1f && !own.keepEffect && own.effect(game.system) != ScreenEffect.None))
                    slowEffect = true
                frames = now
                time = at
                when (Native.aheadNews()) {
                    1 -> App.notice = "Run-ahead set to 1 frame: 2 frames slowed the game down."
                    2 -> App.notice = "Run-ahead is off for now: it slowed the game down."
                    3, 4 -> App.notice = "Run-ahead is off: this game can't use it."
                    5 -> {
                        App.notice = "This game stopped. Its file may be damaged, or this emulator can't play it."
                        CrashReports.record(CrashReport.Kind.Stopped, game, "This game stopped. Its file may be damaged, or this emulator can't play it.", Native.coreName())
                    }
                }
            }
        }
    }

    private fun keepPlace(game: Game) {
        KestrelApp.scope.launch {
            lock.withLock { if (App.playing?.id == game.id && !guest) withContext(Dispatchers.IO) { SaveStates.write(game.id, automatic = true) } }
        }
    }

    private fun halt() {
        Native.run(false)
        Rumble.stop()
        watch?.cancel()
        rate = 0f
    }

    /** Puts Settings and the game's own choices into effect, also while it runs. The language needs a new start. */
    fun applySettings() {
        val game = App.playing ?: return
        if (stage != Stage.Playing) return
        val own = GameSettings[game]
        Native.latency(own.latency().milliseconds)
        // Run-ahead only on the console's own emulator, whose states the self-test checks play on exactly.
        Native.ahead(if (core == game.system.core) own.ahead(game.system).ordinal else 0)
        // Three minutes where states are small, with a picture a second; half a minute elsewhere. Where they are large, only
        // with Kestrel Labs' switch, at a slower pace that slows further, then stops, if keeping them slows the game.
        val long = game.system in LONG_REWIND
        val pace = if (com.samgoldsteinm.kestrellab.ui.Labs.rewinds(game.system)) com.samgoldsteinm.kestrellab.ui.Labs.rewindPace(game.system) else null
        Native.rewindPace(pace?.every ?: 15, pace?.most ?: 15, pace?.budget ?: 0.6f, pace?.largest ?: 20)
        Native.remember(if (community || !Prefs.rewind || !rewinds(game.system)) 0 else if (long) 720 else 120, if (long) 4 else 1)
        if (game.system == GameSystem.Wii) (own.pointer ?: WII_POINTER).let { Native.pointerReach(it[0], it[1], it[2], it[3]) }
        if (game.system == GameSystem.Wii && online == null) WiiMotion.apply(Pads.connected && !PhonePads.aims)
        Pads.use(game.system, Mappings.active(game), own.hold)
        Pads.touchFirst(online == null && TouchPlayerOne.on(game))
        // The Wii U's screen, which the swap key changes while playing.
        own.view(game.system).forEach { (key, value) -> Native.option(key, value) }
        applyArea()
    }

    /** The Wii U: shows the GamePad's screen in place of the TV's, or back; the DS and 3DS: swaps their two screens. Kept for this game. */
    fun swapScreens() {
        val game = App.playing ?: return
        if (stage != Stage.Playing) return
        if (game.system == GameSystem.WiiU) GameSettings.change(game) { copy(padScreen = !padScreen) }
        else if (game.system.twoScreens) GameSettings.change(game) { copy(swapScreens = !swapScreens) }
    }

    /** Lining up the Wii's pointer: which of the two places is shown, or null. */
    var liningUp by mutableStateOf<Int?>(null)
        private set
    private val lined = FloatArray(4)

    /** The emulator's pointer goes to the first of two places, and the game runs so that the player sees where it is. */
    fun lineUpPointer() {
        if (App.playing?.system != GameSystem.Wii || stage != Stage.Playing) return
        liningUp = 0
        Native.aimRaw(LINE_UP[0], LINE_UP[1])
        resume()
    }

    /** The player tapped where the pointer is (screen pixels), or gave up (null). */
    fun linedUp(x: Float, y: Float) {
        val step = liningUp ?: return
        val game = App.playing ?: return
        val at = Native.onPicture(x, y) ?: return
        lined[step * 2] = at[0]
        lined[step * 2 + 1] = at[1]
        if (step == 0) {
            liningUp = 1
            Native.aimRaw(LINE_UP[2], LINE_UP[3])
            return
        }
        liningUp = null
        // The pointer lands at centre + reach × the emulator's pointer, on each axis: two places give both.
        val rx = (lined[2] - lined[0]) / (LINE_UP[2] - LINE_UP[0])
        val ry = (lined[3] - lined[1]) / (LINE_UP[3] - LINE_UP[1])
        if (rx !in 0.15f..4f || ry !in 0.15f..4f) {
            App.notice = "That didn't line up. Try again, tapping where the pointer shows."
            applySettings()
            return
        }
        val line = listOf(lined[0] - rx * LINE_UP[0], lined[1] - ry * LINE_UP[1], rx, ry)
        GameSettings.change(game) { copy(pointer = line) }
        App.notice = "The pointer is lined up for this game."
    }

    fun stopLiningUp(usual: Boolean = false) {
        val game = App.playing
        liningUp = null
        if (usual && game != null) GameSettings.change(game) { copy(pointer = null) } else applySettings()
    }

    fun resume() {
        if (!paused || stage != Stage.Playing) return
        paused = false
        App.playing?.let { Motion.start(it.system); if (it.system == GameSystem.Wii) WiiMotion.resume() }
        rewinding = false
        timeline = false
        if (online != null) return
        since = System.currentTimeMillis()
        go()
    }

    /** Ends the game, keeping where it was. */
    fun leave() {
        val game = App.playing ?: return
        val running = stage == Stage.Playing
        val keep = running && !guest && keepsPlace
        away = false
        rewinding = false
        timeline = false
        autoSeconds = 0
        online?.left?.invoke()
        online = null
        if (running) halt()
        Motion.stop()
        WiiMotion.stop()
        Pads.touchFirst(false)
        FreezeWatch.ended(game)
        Reports.playing(null)
        AppLog.write("game", "leaving the ${game.system.label} game" + if (!running) " before it started" else if (since != 0L) " after ${(System.currentTimeMillis() - since) / 1000} s" else "")
        countTime()
        BatterySaver.ended()
        App.playing = null
        DiscSwitch.forget()
        PictureAdjust.finish(save = false)
        Pads.release()
        KestrelApp.scope.launch {
            lock.withLock {
                val match = matchSave
                val own = ownSave
                val folder = ownFolder
                val shaders = if (shadersLent) shaderHome else null
                matchSave = null
                shadersLent = false
                withContext(Dispatchers.IO) {
                    if (keep && match == null) SaveStates.write(game.id, automatic = true)
                    Replay.stop()
                    Native.stop()
                    ArcadeSets.release()
                    // A host's match ran on its own emulator, so what the match saved is its save now. A guest keeps nothing.
                    if (match != null && own != null && match.isFile) match.copyTo(own, overwrite = true)
                    // The GameCube's: what the match wrote to slot A goes back to the host's card.
                    if (match != null && folder != null && game.system == GameSystem.GameCube) {
                        val card = cardFolders(folder).firstOrNull()
                        File(match.parentFile, "saves").listFiles { file -> file.isFile && file.name.endsWith(".gci", ignoreCase = true) }
                            ?.forEach { if (card != null) it.copyTo(File(card, it.name), overwrite = true) }
                    }
                    // An arcade game's: MAME's NVRAM from the match is the host's now.
                    val set = ArcadeSets.nvramName(game)
                    if (match != null && folder != null && set != null) File(match.parentFile, "saves/mame/nvram/$set").listFiles { file -> file.isFile }
                        ?.forEach { it.copyTo(File(folder, "mame/nvram/$set/${it.name}"), overwrite = true) }
                    // The shaders the match compiled stay with the game, a guest's too: they only say how to draw.
                    if (shaders != null) AppLog.write("online", MatchShaders.bringBack(File(KestrelApp.context.filesDir, "Match/saves"), shaders))
                    File(KestrelApp.context.filesDir, "Match").deleteRecursively()
                }
                savesChanged++
            }
            Share.sync()
        }
    }

    /** The app went out of sight: Android may end it at any time, so the game is saved now. */
    fun background() {
        foreground = false
        FreezeWatch.away(true)
        val game = App.playing ?: return
        if (stage != Stage.Playing) return
        if (online?.waits?.invoke() == true) {
            if (away) return
            away = true
            halt()
            KestrelApp.scope.launch { lock.withLock { withContext(Dispatchers.IO) { SaveStates.write(game.id, automatic = true) } } }
            return
        }
        if (online != null) {
            endOnline()
            App.notice = "You left the room: Android ends connections of apps that are out of sight."
        }
        pause()
        if (guest || !keepsPlace) return
        KestrelApp.scope.launch { lock.withLock { withContext(Dispatchers.IO) { SaveStates.write(game.id, automatic = true) } } }
    }

    fun foreground() {
        foreground = true
        FreezeWatch.away(false)
        if (!away) return
        away = false
        if (App.playing != null && stage == Stage.Playing) if (online != null || !paused) go()
    }

    private fun countTime() {
        val game = App.playing ?: return
        if (since == 0L) return
        Library.addPlayTime(game.id, (System.currentTimeMillis() - since) / 1000)
        since = 0
    }

    fun changeSpeed(value: Float) {
        if (online != null || community) return
        speed = value
        Native.speed(value)
    }

    /** The speed before a fast-forward button was held, to go back to when it is let go; null while none is held. */
    private var speedBeforeHold: Float? = null

    /** A controller button mapped to fast forward: at least twice the speed while it is held, then as it was. */
    fun holdFast(on: Boolean) {
        if (on) {
            if (speedBeforeHold != null || online != null || community || stage != Stage.Playing || paused) return
            speedBeforeHold = speed
            changeSpeed(maxOf(2f, speed))
        } else {
            val before = speedBeforeHold ?: return
            speedBeforeHold = null
            changeSpeed(before)
        }
    }

    /** What the game shows now, saved to the device's pictures (Pictures/Kestrel Lab), with a word for the player. */
    fun screenshot() {
        val game = App.playing ?: return
        if (stage != Stage.Playing) return
        KestrelApp.scope.launch {
            App.notice = withContext(Dispatchers.IO) {
                val picture = Screenshots.take() ?: return@withContext "There's no picture to save yet."
                Screenshots.save(picture, game.title)
            }
        }
    }

    /** Battery saver started this game at the console's own resolution. */
    private var lowered = false

    /** The replay starts keeping this game's play, off the main thread, while it is still the one playing. */
    private fun startReplay(game: Game) {
        KestrelApp.scope.launch {
            lock.withLock { if (App.playing?.id == game.id && stage == Stage.Playing && online == null) withContext(Dispatchers.IO) { Replay.start(game) } }
        }
    }

    /** Keep a 30-second replay turned on or off in Settings: it starts or stops for the game being played. */
    fun replaySetting(on: Boolean) {
        Prefs.keepReplay = on
        val game = App.playing
        if (on && game != null && stage == Stage.Playing && online == null) startReplay(game)
        if (!on) KestrelApp.scope.launch(Dispatchers.IO) { Replay.drop() }
    }

    /** Battery saver changed in Settings or the game's settings while it plays. */
    fun batterySetting() {
        val game = App.playing ?: return
        if (stage == Stage.Playing) BatterySaver.changed(game, online != null)
    }

    /** Save the last 30 seconds: the replay as a video in Movies/Kestrel Lab, with a word for the player. */
    fun saveReplay() {
        KestrelApp.scope.launch {
            App.notice = "Saving the replay…"
            App.notice = withContext(Dispatchers.IO) { Replay.save() }
        }
    }

    fun changeVolume(value: Float) {
        Prefs.volume = value
        Native.volume(value)
    }

    // ---- Rewind ----------------------------------------------------------------------------------------------------

    /** The Wii's pointer unless a game was lined up: measured on one game's menu (the host starts with the same). */
    private val WII_POINTER = listOf(0.5f, 0.76f, 0.66f, 0.87f)
    /** Where the pointer is put to line it up, from -1 to 1: across and down for the first place, then the second. */
    private val LINE_UP = floatArrayOf(-0.4f, -0.6f, 0.4f, 0f)
    private val LONG_REWIND = setOf(GameSystem.Nes, GameSystem.Snes, GameSystem.GameBoy, GameSystem.GameBoyColor, GameSystem.GameBoyAdvance, GameSystem.Genesis)

    /** The moments this game can go back to, the oldest first and now last, in seconds before now. */
    class Moments(val back: FloatArray, /** Why there are none, in words for the player. */ val none: String)

    val canRewind: Boolean get() = online == null && !community && stage == Stage.Playing && Prefs.rewind && App.playing?.system?.let(::rewinds) == true

    /** Consoles whose states are small, and through Kestrel Labs some whose states are large. */
    fun rewinds(system: GameSystem) = system.states && (!system.bigStates || com.samgoldsteinm.kestrellab.ui.Labs.rewinds(system))

    /** The Wii controller this game was started with. */
    var wii by mutableStateOf<WiiController?>(null)
        private set

    fun openRewind() {
        if (!canRewind || rewinding) return
        pause()
        rewinding = true
    }

    /** Back to the pause menu. */
    fun closeRewind() { rewinding = false }

    /** Consoles that get the saves made every so often: those whose states are small, as for rewind. */
    fun autoSaves(system: GameSystem) = system.states && !system.bigStates

    /** The timeline of this game's saves, made by hand and every so often. Not in a room. */
    val canOpenTimeline: Boolean get() = online == null && !community && stage == Stage.Playing && App.playing?.system?.states == true

    fun openTimeline() {
        if (!canOpenTimeline) return
        pause()
        rewinding = false
        timeline = true
    }

    /** Back to the pause menu. */
    fun closeTimeline() { timeline = false }

    /**
     * Plays on from a save on the timeline. To test it, where the game is now is saved first (in the timeline), so the
     * player can come back to it.
     */
    fun playFrom(state: SaveState, test: Boolean) {
        val game = App.playing ?: return
        if (online != null || community) return
        KestrelApp.scope.launch {
            val note = lock.withLock {
                withContext(Dispatchers.IO) {
                    if (test && !(if (autoSaves(game.system)) SaveStates.writeSeries(game.id) else SaveStates.write(game.id, automatic = false)))
                        "Your place couldn't be saved, so that moment wasn't opened."
                    else open(state)
                }
            }
            savesChanged++
            DiscSwitch.look()
            if (note != null) {
                App.notice = note
                return@launch
            }
            resume()
            App.notice = if (test) "Testing this moment. Your place is saved in the timeline."
                else "Back to " + java.text.DateFormat.getTimeInstance(java.text.DateFormat.MEDIUM).format(java.util.Date(state.time))
        }
    }

    suspend fun moments(): Moments = withContext(Dispatchers.IO) {
        val all = Native.moments() ?: intArrayOf(3, 0)
        val rate = Native.rate().coerceAtLeast(1f)
        Moments(FloatArray(all.size - 2) { (all[1] - all[it + 2]) / rate }, when (all[0]) {
            1 -> "Rewind is off for this game: keeping its place slowed the game down."
            2 -> "This game's emulator can't rewind."
            3 -> "Rewind is turned off."
            else -> "Play a little longer to have something to go back to."
        })
    }

    /** Plays on from that moment. */
    fun goBack(index: Int) {
        KestrelApp.scope.launch {
            val ok = lock.withLock { withContext(Dispatchers.IO) { Native.goBack(index) } }
            if (ok) return@launch resume()
            closeRewind()
            App.notice = "That moment couldn't be brought back. The game is where it was."
        }
    }

    fun restart() {
        if (online != null) return
        Native.reset()
        resume()
    }

    fun save() {
        val game = App.playing ?: return
        // Never in a room: saving plays a hidden frame on some emulators (Nintendo 64's), so one device's game would move on.
        if (online != null) return
        KestrelApp.scope.launch {
            val ok = lock.withLock { withContext(Dispatchers.IO) { SaveStates.write(game.id, automatic = false) } }
            savesChanged++
            App.notice = if (ok) "Saved." else "This game couldn't be saved here. Try again in a moment."
        }
    }

    fun load(state: SaveState) {
        if (online != null || community) return
        KestrelApp.scope.launch {
            val note = lock.withLock { withContext(Dispatchers.IO) { open(state) } }
            DiscSwitch.look()
            if (note == null) resume() else App.notice = note
        }
    }

    fun delete(state: SaveState) {
        state.delete()
        savesChanged++
    }

    // ---- The picture's place on screen ----------------------------------------------------------------------------

    fun surface(next: Surface?) {
        surface = next
        if (stage == Stage.Playing) Native.surface(next)
    }

    /** A screen going away: only if it is the one being drawn on, since the next may have come first (a TV connected). */
    fun drop(gone: Surface) { if (surface === gone) surface(null) }

    /** Where the picture may be, in pixels. */
    fun area(next: Rect, touch: Boolean) {
        if (next == area && touch == touching) return
        area = Rect(next)
        touching = touch
        applyArea()
    }

    fun applyArea() {
        val game = App.playing ?: return
        if (stage != Stage.Playing) return
        val own = GameSettings[game]
        val touch = if (touching) own.touchPicture(game.system) else TouchPicture.Fit
        val unlit = game.system in setOf(GameSystem.GameBoy, GameSystem.GameBoyColor, GameSystem.GameBoyAdvance)
        // The DS's and 3DS's two screens as the player chose; by itself, upright one 3DS screen is above the other and
        // sideways the touch screen is beside the top one.
        DualScreens.options(game.system, own.screens, own.swapScreens, area.width() > area.height()).forEach { (key, value) -> Native.option(key, value) }
        // An imported skin that places the DS's two screens itself: melonDS stacks them, and the host draws each where it says.
        SkinScreens.apply(game.system)
        val sideways = KestrelApp.context.resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
        val placed = PictureAdjust.placement(game, sideways)
        PictureAdjust.space(area.width(), area.height())
        Native.viewport(area.left, area.top, area.right, area.bottom, own.smooth(), if (touch == TouchPicture.Stretch) -1f else own.shape.ratio,
            touch == TouchPicture.Fill, own.effect(game.system).ordinal, unlit, game.system.twoScreens, placed.zoom, placed.x, placed.y, AmbientGlow.on(game.system))
    }
}
