package com.samgoldsteinm.kestrellab.sync

import com.samgoldsteinm.kestrellab.emulation.AppLog
import com.samgoldsteinm.kestrellab.Prefs
import com.samgoldsteinm.kestrellab.library.Manuals
import com.samgoldsteinm.kestrellab.library.N3dsAddOns
import com.samgoldsteinm.kestrellab.emulation.TexturePacks
import android.os.Build
import android.provider.Settings
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.samgoldsteinm.kestrellab.App
import com.samgoldsteinm.kestrellab.KestrelApp
import com.samgoldsteinm.kestrellab.emulation.SaveStates
import com.samgoldsteinm.kestrellab.emulation.Session
import com.samgoldsteinm.kestrellab.library.Game
import com.samgoldsteinm.kestrellab.library.GameSystem
import com.samgoldsteinm.kestrellab.library.Library
import com.samgoldsteinm.kestrellab.library.Places
import com.samgoldsteinm.kestrellab.library.SameGame
import com.samgoldsteinm.kestrellab.library.Storage
import com.samgoldsteinm.kestrellab.library.SystemFiles
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.Inet4Address
import java.net.NetworkInterface
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

/** A transfer that is over. `waiting` is the part of the time spent on the network and not on this device; null when nothing was received. */
class Moved(val bytes: Long, val seconds: Double, val waiting: Double?, val wifi: String?)

/** A paired iPhone, and the key its requests are signed with. */
@Serializable
data class Phone(val id: String, val name: String, val key: String)

/** A save changed on two devices without either knowing of the other: the player says which to keep. */
class Conflict(val game: String, val title: String, val versions: List<Revision>, val slot: String = Slots.BATTERY)

/** A game another device has put in the folder, or one of the player's system files from it. */
class Offer(val key: String, val system: String, val title: String, val files: Map<String, Blob>, val game: SharedGame?, val here: Boolean,
            /** The device that has it, and whether its files are in the folder already or have to be asked for. */
            val from: String, val ready: Boolean,
            /** Its player chose to send it, so it is added by itself. */
            val sent: Boolean) {
    val size = files.values.sumOf { it.size }
    val console = GameSystem.of(system)
    /** What it is remembered by once it has been here: a system file by what is in it too. */
    val mark get() = if (game != null) key else key + "#" + files.toSortedMap().values.joinToString("") { it.hash }.let { fingerprint(it.byteInputStream()).hash }
    /** One file, for a console this version plays. Any other game is kept until a version can. */
    val playable get() = game != null && console != null && files.size == 1
}

/** A game brought here before this version can play it. */
@Serializable
data class Kept(val key: String, val system: String, val title: String, val launch: String, val folder: String, val files: Int)

/** Part of a file, as the folder holds big ones. */
class Piece(private val from: Long, val size: Long, private val source: () -> InputStream) {
    fun open(): InputStream {
        val input = source()
        // A file jumps there; a game inside a zip is read past.
        // Not named like the stream's own count below: there, this one would be taken for it.
        var before = from
        while (before > 0) {
            val skipped = input.skip(before)
            if (skipped > 0) before -= skipped else if (input.read() >= 0) before-- else { input.close(); throw IOException("the file is shorter than it was") }
        }
        return object : InputStream() {
            private var left = size
            override fun read(): Int = ByteArray(1).let { if (read(it, 0, 1) < 0) -1 else it[0].toInt() and 255 }
            override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                if (length == 0) return 0
                if (left <= 0) return -1
                val read = input.read(buffer, offset, minOf(length.toLong(), left).toInt())
                if (read > 0) left -= read
                return read
            }
            override fun close() = input.close()
        }
    }
}

/** One of the player's system files on this device, or a set of them that only works whole. */
class Held(val id: String, val paths: List<String>, val size: Long) {
    val system = Consoles.of(id)
    val title = Consoles.title(id)
}

/**
 * One sync folder and what this device does with it: games, in-game saves, save states, play time and system files moving
 * between the player's own devices. `Share` is the folder this device keeps for the iPhone over Wi-Fi; `Cloud` is one kept
 * elsewhere (Google Drive, a folder the player chose, or their PC). The rules are the same for both; only the way to the
 * files (Store) and what may be sent differ.
 */
abstract class Syncer(private val memoryName: String) : Source {
    /** Another device's list, with the small files beside it. Without them it is from a version that sends everything at once. */
    private class Device(val name: String, val catalog: Catalog, val offers: Catalog?, val held: Catalog?, val wants: Wants?, val settled: Boolean,
                         /** Its Nintendo 3DS extra data, which has a list of its own. */
                         val extdata: Map<String, Revision> = emptyMap()) {
        val knows = catalog.request != null
        val games: Map<String, SharedGame> = offers?.games.orEmpty() + catalog.games
        val system: Map<String, Blob> = offers?.system.orEmpty() + catalog.system
    }

    @Serializable
    private data class Print(val size: Long, val hash: String)

    /** What this device remembers. Kept out of backups: the keys are secret, and two devices must not share one identity. */
    @Serializable
    private data class Memory(
        val on: Boolean = false,
        val id: String = UUID.randomUUID().toString().uppercase(),
        /** What its play time goes by. Kept when everything else is forgotten, or the same time would count twice. */
        val play: String = UUID.randomUUID().toString().uppercase(),
        val phones: List<Phone> = emptyList(),
        val sending: Set<String> = emptySet(),
        /** System files chosen to be sent. */
        val sendingFiles: Set<String> = emptySet(),
        /** System files from another device that this version doesn't know. */
        val files: Set<String> = emptySet(),
        val kept: List<Kept> = emptyList(),
        val prints: Map<String, Print> = emptyMap(),
        /** The version of each game's save this device last had in place. */
        val seen: Map<String, JsonObject> = emptyMap(),
        /** How far each device's list had got: one that goes missing or goes back isn't to be trusted. */
        val lists: Map<String, Long> = emptyMap(),
        /** What was asked of the other devices and hasn't come yet. */
        val wants: Set<String> = emptySet(),
        /** Games another device sends go into the library by themselves. */
        val automatic: Boolean = true,
        /** What has been here once (`Offer.mark`): one the player removed isn't added again by itself. */
        val met: Set<String> = emptySet(),
        /** Files the folder only has by name: this device's own copy, wherever that is, stands in for them. */
        val links: Map<String, Link> = emptyMap(),
        /** The last `saves.json` written here, in case it is lost from the folder. */
        val held: String? = null,
        /** How far this device's list of 3DS extra data had got. The others refuse one that goes back. */
        val extdata: Long = 0,
        /** What `Syncer.changed` says. Kept, so that it is the same after a restart. */
        val changed: String? = null,
    )

    @Serializable
    private data class Link(val size: Long, val hash: String, /** A file of the app's own, as it was then. */ val path: String? = null, val date: Long = 0,
                            /** Or a game in the player's folders, by its id. */ val game: String? = null)

    private val json = Json { ignoreUnknownKeys = true }
    private val file get() = File(KestrelApp.context.noBackupFilesDir, memoryName)
    private val storage get() = KestrelApp.context.getExternalFilesDir(null) ?: KestrelApp.context.filesDir
    private val root get() = File(storage, "Wi-Fi Sync/Kestrel Lab Sync")
    /**
     * Where games received from another device go now: the place chosen in Settings, Storage (this device or an SD card).
     * They are the app's own copies, unlike every other game in the library. When the chosen card is missing nothing is
     * put on this device instead: the player is told, and chooses.
     */
    private fun receiving(): File = File(Storage.gamesRoot() ?: throw SyncProblem(Storage.missingWords), Places.GAMES)
    /** The same, for reading: this device's when the chosen card is missing. */
    val received: File get() = File(Storage.gamesRoot() ?: Storage.primary, Places.GAMES)
    /** A received file or folder, wherever it is kept now; a move can have left a game's files on two volumes. */
    private fun receivedFile(path: String): File? = receivedEverywhere(path).firstOrNull()
    private fun receivedEverywhere(path: String): List<File> = Storage.allRoots().mapNotNull { Layout.inside(File(it, Places.GAMES), path)?.takeIf(File::exists) }

    private var memory by mutableStateOf(read())
    private var server: WifiServer? = null
    private var foreground = false
    private val one = Mutex()
    private var again = false

    // Reading games through to see which the folder knows can take many minutes, and saves shouldn't wait for it: a sync goes
    // round with what is known already and a little more, then with some more of the games each time.
    @Volatile internal var firstRead = 256L shl 20
    private val laterRead = 4L shl 30
    private var round = 0
    /** Games that couldn't be read in this sync: not tried again in the next round. */
    private val unread = HashSet<String>()
    private var toCheck = 0
    private var checked = 0
    /** For the self-test: a game is being read through. */
    @Volatile internal var reading: (() -> Unit)? = null
    private val tried = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    open val on get() = memory.on

    // ---- What differs from one kind of folder to another --------------------------------------------------------------

    /** Where the folder's files are. */
    protected open fun store(): Store = LocalStore(root)
    /** Whether games the player chose are put in the folder. */
    protected open val sendsGames get() = true
    /** The player's system files that go to the other devices, by `Held.id`. */
    protected open fun systemToSend(): Set<String> = memory.sendingFiles
    /** Whether system files from the other devices come by themselves, without being chosen. */
    protected open val systemComes get() = false
    /** Stops a sync when a list seen before is missing or older: the folder hasn't caught up yet. */
    protected open fun checkLists(lists: Map<String, Long>, found: List<Catalog>) {
        for (phone in phones) {
            val last = lists[phone.id] ?: continue
            val now = found.filter { it.writer == phone.id }.maxOfOrNull { it.generation }
            if (now == null || now < last) throw SyncProblem("The latest list from ${phone.name} isn't here. Sync again from it, or forget it here and pair it again.")
        }
    }
    /** Another folder: what was remembered about this one goes. The library, saves and what came here stay. */
    protected fun forgetFolder() {
        remember { Memory(id = it.id, extdata = it.extdata, play = it.play, prints = it.prints, files = it.files, kept = it.kept, automatic = it.automatic, met = it.met) }
        offers = emptyList()
        picked = emptySet()
        conflicts = emptyList()
        problem = null
        older = emptyList()
    }

    /** The device's own words go to the sync log too. */
    protected open fun log(text: String) {}
    /** A sync is over: `problem` is null when it went through. */
    protected open fun finished(problem: String?) {}
    /** A round went through, and games are still to be checked. */
    protected open fun goingOn(games: Int) {}
    /** Google wants the player to say yes first. */
    protected open fun asked(ask: Consent): String = "Sign-in is needed again."
    protected open fun stopped(error: Exception): String = "Sharing stopped part of the way. It carries on the next time either device syncs."
    val phones get() = memory.phones
    val automatic get() = memory.automatic
    /**
     * Says to an iPhone whether this device's own lists are other than when it last asked: it changes only once a sync has
     * written them all, and one that writes nothing leaves it alone. Never blank: an iPhone stops asking a device without one.
     */
    val changed: String get() = memory.changed ?: "none"
    /** Where this device's lists are in the folder, once the sync going on has written them. */
    private var written: String? = null

    private fun noteLists() {
        val local = (written?.let { store() } as? LocalStore)?.root ?: return
        val hash = MessageDigest.getInstance("SHA-256")
        File(local, written!!).listFiles { it -> it.isFile && it.extension == "json" }.orEmpty().sortedBy { it.name }.forEach {
            hash.update("${it.name}\n${it.length()}\n".toByteArray())
            hash.update(it.readBytes())
        }
        val now = hash.digest().hex().take(32)
        if (now != memory.changed) remember { it.copy(changed = now) }
    }
    fun addByItself(on: Boolean) { remember { it.copy(automatic = on) }; if (on) sync() }
    val sending get() = memory.sending
    val sendingFiles get() = memory.sendingFiles
    val kept get() = memory.kept
    /** What the player has marked to bring here. It stays marked from one console's page to the next. */
    override var picked by mutableStateOf<Set<String>>(emptySet())
        private set
    /** Asked of the other device: it comes by itself once that one has sent it. */
    override val wants get() = memory.wants
    override fun waiting(offer: Offer) = "Waiting for ${offer.from}"
    override val nothing get() = if (moving || status != null) "The iPhone is still syncing. Its list comes last, so its games show up here once the whole sync is done."
        else "Nothing yet. Sync on the iPhone, and what it has shows up here once the sync is done."
    /** Another device is sending or fetching. */
    var moving by mutableStateOf(false)
    /** The sharing page is open, waiting for one. */
    var watching by mutableStateOf(false)
    /** The screen stays on: once it goes off, Android stops the app and with it the transfer. */
    val awake get() = on && (moving || watching || status != null)
    var lastMoved by mutableStateOf<Moved?>(null)
        private set
    fun moved(transfer: Moved) { lastMoved = transfer }

    /** Devices whose version sends everything at once. While there is one, nothing can wait to be asked for. */
    var older by mutableStateOf<List<String>>(emptyList())
        private set

    override fun unwant(key: String) {
        remember { it.copy(wants = it.wants - key) }
        sync()
    }

    /** What this device has room for. */
    fun room(): Long = (Storage.gamesRoot() ?: Storage.primary).usableSpace

    override fun pick(offers: Collection<Offer>, on: Boolean) {
        val keys = offers.filter { !it.here && it.key !in wants }.map { it.key }.toSet()
        picked = if (on) picked + keys else picked - keys
    }

    /** The files a listed name stands for: itself, or what is in it when it is a folder (a console's firmware), or none. */
    private fun filesOf(name: String): List<String> {
        val file = File(SystemFiles.folder, name)
        return when {
            file.isFile -> listOf(name)
            file.isDirectory -> file.walkTopDown().filter { it.isFile && !it.name.startsWith(".") }.map { it.relativeTo(SystemFiles.folder).invariantSeparatorsPath }.sorted().toList()
            else -> emptyList()
        }
    }

    /** The player's system files on this device. */
    fun held(): List<Held> = (SystemFiles.listed().map { it.name }.filter(SystemFiles::has).flatMap(::filesOf) + memory.files.filter { File(SystemFiles.folder, it).isFile }).distinct()
        .groupBy(Consoles::group).map { (id, paths) -> Held(id, paths, paths.sumOf { File(SystemFiles.folder, it).length() }) }.sortedBy { it.title.lowercase() }

    fun sendFiles(ids: Collection<String>, on: Boolean) {
        remember { it.copy(sendingFiles = if (on) it.sendingFiles + ids else it.sendingFiles - ids.toSet()) }
        sync()
    }

    /** Whether something brought here is deleted here: the rest is in the library or under System files. */
    fun extra(key: String) = memory.kept.any { it.key == key } || memory.files.any { FILE + Consoles.group(it) == key }

    fun discard(key: String) {
        KestrelApp.scope.launch {
            one.withLock {
                withContext(Dispatchers.IO) {
                    val gone = (memory.kept.firstOrNull { it.key == key }?.let { receivedEverywhere(it.folder) } ?: emptyList()) +
                        memory.files.filter { FILE + Consoles.group(it) == key }.mapNotNull { Layout.inside(SystemFiles.folder, it) }
                    // Another device may still need them.
                    memory.links.filter { (_, link) -> gone.any { link.path == it.path || link.path?.startsWith(it.path + "/") == true } }
                        .forEach { (name, link) -> File(link.path!!).let { file -> giveBack(name, link, file) { file.inputStream() } } }
                    memory.kept.firstOrNull { it.key == key }?.let { kept -> receivedEverywhere(kept.folder).forEach { it.deleteRecursively() } }
                    memory.files.filter { FILE + Consoles.group(it) == key }.forEach { Layout.inside(SystemFiles.folder, it)?.delete() }
                    // The firmware's empty folders would pass for firmware.
                    key.removePrefix(FILE).takeIf(Consoles::isFirmware)?.let { File(SystemFiles.folder, it).deleteRecursively() }
                }
                remember { memory -> memory.copy(kept = memory.kept.filter { it.key != key }, files = memory.files.filter { FILE + Consoles.group(it) != key }.toSet(),
                    sendingFiles = memory.sendingFiles.filter { FILE + it != key }.toSet()) }
            }
            sync()
        }
    }

    var code by mutableStateOf<String?>(null)
        private set
    private var codeUntil = 0L
    private var wrong = 0
    /** What is going on, for the player: their phone's words while it sends, or this device's. */
    override var status by mutableStateOf<String?>(null)
        private set
    private var statusAt = 0L
    var problem by mutableStateOf<String?>(null)
        private set
    override var offers by mutableStateOf<List<Offer>>(emptyList())
        private set
    var conflicts by mutableStateOf<List<Conflict>>(emptyList())
        private set

    private fun read(): Memory = runCatching { json.decodeFromString<Memory>(file.readText()) }.getOrElse { Memory() }

    @Synchronized
    private fun remember(edit: (Memory) -> Memory) {
        memory = edit(memory)
        val part = File(file.path + ".part")
        part.writeText(json.encodeToString(Memory.serializer(), memory))
        part.renameTo(file)
    }

    val deviceName: String get() = runCatching { Settings.Global.getString(KestrelApp.context.contentResolver, Settings.Global.DEVICE_NAME) }.getOrNull()
        ?.takeIf { it.isNotBlank() } ?: Build.MODEL

    /** Whether this app's connections go through a VPN. One that leaves the app out doesn't count. */
    fun vpn(): Boolean = runCatching {
        val networks = KestrelApp.context.getSystemService(android.net.ConnectivityManager::class.java)
        networks.getNetworkCapabilities(networks.activeNetwork)?.hasTransport(android.net.NetworkCapabilities.TRANSPORT_VPN) == true
    }.getOrDefault(false)

    /** This device's address on the Wi-Fi, for typing in where finding it by itself fails. */
    fun address(): String? = runCatching {
        NetworkInterface.getNetworkInterfaces().toList().filter { it.isUp && !it.isLoopback && !it.isPointToPoint }
            .sortedByDescending { it.name.startsWith("wlan") }
            .flatMap { it.inetAddresses.toList() }.firstOrNull { it is Inet4Address && it.isSiteLocalAddress }?.hostAddress
    }.getOrNull()

    // ---- On and off -----------------------------------------------------------------------------------------------

    fun turn(on: Boolean) {
        remember { it.copy(on = on) }
        code = null
        problem = null
        if (on) { start(); sync() } else halt()
    }

    open fun foreground() { foreground = true; if (on) { start(); sync() } }
    /** Android stops an app's connections once it is out of sight, so the door is closed properly instead. */
    fun background() { foreground = false; halt() }

    private fun start() {
        val name = deviceName
        KestrelApp.scope.launch { withContext(Dispatchers.IO) { listen(name) } }
    }

    private fun halt() {
        KestrelApp.scope.launch {
            withContext(Dispatchers.IO) { close() }
            status = null
        }
    }

    @Synchronized
    private fun listen(name: String) {
        if (server != null || !on || !foreground) return
        try {
            server = WifiServer(KestrelApp.context, root, name)
        } catch (error: IOException) {
            Log.w(TAG, "can't listen", error)
            problem = "Another app is using the connection this needs. Close other apps, then turn this off and on again."
        }
    }

    @Synchronized
    private fun close() {
        if (on && foreground) return
        server?.stop()
        server = null
    }

    // ---- Pairing --------------------------------------------------------------------------------------------------

    fun newCode() {
        val random = SecureRandom()
        wrong = 0
        codeUntil = System.currentTimeMillis() + 5 * 60_000
        code = String(CharArray(8) { ALPHABET[random.nextInt(ALPHABET.length)] })
    }

    fun liveCode(): String? = code?.takeIf { System.currentTimeMillis() < codeUntil && wrong < 5 }
    fun wrongCode() { if (++wrong >= 5) code = null }
    fun endCode() { code = null }

    fun paired(phone: Phone) {
        remember { memory -> memory.copy(phones = memory.phones.filter { it.id != phone.id } + phone) }
        code = null
        App.notice = "${phone.name} is paired."
        sync()
    }

    /** The phone can't connect any more. Games and saves already here stay. */
    fun forget(phone: Phone) {
        remember { memory -> memory.copy(phones = memory.phones.filter { it.id != phone.id }, lists = memory.lists - phone.id) }
        KestrelApp.scope.launch {
            // An iPhone stops syncing when a list it has seen disappears, so with one paired every list stays. Looked at only once
            // the sync that was running is over: an iPhone paired again in the meantime has read the old list by then.
            one.withLock {
                if (phones.isEmpty()) withContext(Dispatchers.IO) { File(root, "Devices").listFiles { it -> !it.name.endsWith("[${memory.id}]") }?.forEach { it.deleteRecursively() } }
            }
            sync()
        }
    }

    /** Frees the space the shared copies take. Phones have to be paired again: theirs would look for files that are gone. */
    fun empty() {
        KestrelApp.scope.launch {
            one.withLock {
                withContext(Dispatchers.IO) { root.deleteRecursively(); root.mkdirs() }
                remember { Memory(on = it.on, play = it.play, prints = it.prints, files = it.files, kept = it.kept, automatic = it.automatic, met = it.met) }
                offers = emptyList()
                picked = emptySet()
                conflicts = emptyList()
            }
            App.notice = "The waiting files are cleared. Your library and saves are still here."
        }
    }

    fun space(): Long = root.walkTopDown().filter { it.isFile }.sumOf { it.length() }

    fun heard(phone: Phone, text: String) = say(if (text.isBlank()) null else "${phone.name}: $text")

    /** A phone took a device's list out on purpose. */
    fun listRemoved(writer: String) = remember { it.copy(lists = it.lists - writer) }

    fun phoneSynced(phone: Phone) {
        say(null)
        App.notice = "${phone.name} synced."
        tried.clear()
        sync()
    }

    // ---- Stopping, and how far a big file has got ----------------------------------------------------------------

    @Volatile private var stopping = false
    /** Whether a sync is going on now, for a Stop button. */
    val busy get() = one.isLocked

    /** Stops the sync going on now, at the next piece of work. What was sent stays: the next sync carries on from there. */
    fun stop() {
        if (one.isLocked) {
            stopping = true
            say("Stopping")
        }
    }

    private fun stopHere() { if (stopping) throw SyncStopped() }
    /** A file being read through, which can take minutes: Stop is heard meanwhile. */
    private fun stoppable(input: InputStream): InputStream = object : java.io.FilterInputStream(input) {
        override fun read(buffer: ByteArray, offset: Int, length: Int): Int { stopHere(); return super.read(buffer, offset, length) }
    }
    /** As runCatching, but Stop goes on up. */
    private inline fun <T> attempt(block: () -> T): Result<T> = runCatching(block).onFailure { if (it is SyncStopped) throw it }

    private var shownAt = 0L
    /** "Sending Game · 120 MB of 1.4 GB", at most a few times a second. */
    private fun progress(what: String, done: Long, size: Long) {
        val now = System.nanoTime()
        if (now - shownAt < 400_000_000L && done < size) return
        shownAt = now
        val context = KestrelApp.context
        say(Progress.words(what, android.text.format.Formatter.formatShortFileSize(context, done), android.text.format.Formatter.formatShortFileSize(context, size)))
    }

    protected fun say(text: String?) {
        status = text
        text?.let(::log)
        val at = System.nanoTime()
        statusAt = at
        // A phone that goes away says nothing: its last words are taken down.
        if (text != null) KestrelApp.scope.launch {
            kotlinx.coroutines.delay(30_000)
            if (statusAt == at) status = null
        }
    }

    // ---- One copy of everything, not two ---------------------------------------------------------------------------

    private val part = Regex("""\.part-(\d+)$""")
    private fun whole(name: String) = name.replace(part, "")
    private fun parts(size: Long) = Blob("", size).parts
    private fun link(file: File, blob: Blob) = Link(blob.size, blob.hash, file.path, file.lastModified())
    /** Null once the copy has changed or gone: then the folder doesn't have it any more. */
    private fun Link.source(): (() -> InputStream)? = if (path != null) File(path).takeIf { it.isFile && it.length() == size && it.lastModified() == date }?.let { file -> { file.inputStream() } }
        else Library.games.firstOrNull { it.id == game && it.size == size && memory.prints[it.id]?.hash == hash }?.let { game -> { Library.stream(game) } }

    /** The names in the folder that this device's own copies stand in for. */
    fun linked(): List<String> = memory.links.filter { it.value.source() != null }
        .flatMap { (name, link) -> if (parts(link.size) == 1) listOf(name) else List(parts(link.size)) { "$name.part-$it" } }

    /** What is behind a name in the folder, wherever it is kept. */
    fun piece(name: String): Piece? {
        File(root, name).takeIf { name.isNotEmpty() && it.isFile }?.let { file -> return Piece(0, file.length()) { file.inputStream() } }
        val link = memory.links[whole(name)] ?: return null
        val source = link.source() ?: return null
        val index = part.find(name)?.groupValues?.get(1)?.toIntOrNull()
        if ((index == null) != (parts(link.size) == 1) || (index ?: 0) >= parts(link.size)) return null
        val from = (index ?: 0) * Blob.PART
        return Piece(from, minOf(Blob.PART, link.size - from), source)
    }

    /** A file of the app's own was moved to another volume (Storage.move): the names it stood in for follow it. */
    fun fileMoved(from: File, to: File) {
        if (memory.links.values.none { it.path == from.path }) return
        remember { it.copy(links = it.links.mapValues { (_, link) -> if (link.path == from.path) link.copy(path = to.path, date = to.lastModified()) else link }) }
    }

    /** Only the name goes: this device's copy stays. */
    fun unlink(name: String) { if (whole(name) in memory.links) remember { it.copy(links = it.links - whole(name)) } }
    fun relink(name: String, to: String) {
        val link = memory.links[whole(name)] ?: return
        remember { it.copy(links = it.links - whole(name) + (whole(to) to link)) }
    }

    /**
     * A game leaves the library. Another device may still need the file, so what the folder had only by name is put there
     * again: the app's own copy of a received game is moved, and a file of the player's is copied.
     */
    fun removed(game: Game) {
        // Another game in the library may play from this very file (found again through a folder the player added): it stays.
        if (game.isCopy && SameGame.fileInUse(game, Library.games)) {
            AppLog.write("library", "removed '${game.fileName}'; its file stays, as another game here uses it")
            return
        }
        KestrelApp.scope.launch {
            one.withLock {
                withContext(Dispatchers.IO) {
                    val copy = if (game.isCopy) File(android.net.Uri.parse(game.uri).path.orEmpty()) else null
                    memory.links.entries.firstOrNull { (_, link) -> if (copy != null) link.path == copy.path else link.game == game.id }
                        ?.let { (name, link) ->
                            // Only this device had it: nobody is waiting for it.
                            if (offers.none { offer -> offer.files.values.any { it.hash == link.hash } }) unlink(name)
                            else giveBack(name, link, copy) { Library.stream(game) }
                        }
                    if (copy != null) AppLog.write("library", "removed '${game.fileName}'; its file was ${if (copy.delete()) "deleted" else "gone already"}")
                }
            }
            sync()
        }
    }

    private fun giveBack(name: String, link: Link, move: File?, open: () -> InputStream) {
        try {
            val target = File(root, name)
            target.parentFile?.mkdirs()
            val count = parts(link.size)
            if (move == null && link.size > root.usableSpace - (200L shl 20)) throw IOException("no room for $name")
            // From the end, cutting off what has been copied: a file that is moved never takes the space of two.
            for (index in count - 1 downTo 0) {
                val there = if (count == 1) target else File("$target.part-$index")
                if (index == 0 && move != null && move.renameTo(there)) break
                val staged = File(root, ".upload-" + UUID.randomUUID())
                val from = index * Blob.PART
                Piece(from, minOf(Blob.PART, link.size - from), open).open().use { input -> staged.outputStream().use { input.copyTo(it, 1 shl 18) } }
                if (!staged.renameTo(there)) throw IOException("can't write $name")
                if (move != null && index > 0) java.io.RandomAccessFile(move, "rw").use { it.setLength(from) }
            }
        } catch (error: Exception) {
            Log.w(TAG, "giving back", error)
        }
        unlink(name)
    }

    // ---- One pass over the folder ---------------------------------------------------------------------------------

    fun send(games: Collection<Game>, on: Boolean) {
        val ids = games.map { it.id }.toSet()
        remember { it.copy(sending = if (on) it.sending + ids else it.sending - ids) }
        sync()
    }

    /** For the self-test: something that happens in the middle of a sync. */
    @Volatile var beforePlacing: (() -> Unit)? = null

    fun choose(conflict: Conflict, version: Revision) = sync(conflict to version)

    open fun sync(choice: Pair<Conflict, Revision>? = null) {
        if (!on) return
        KestrelApp.scope.launch {
            // Before the library is read, every game would look removed.
            while (!Library.loaded) kotlinx.coroutines.delay(50)
            // Asked for while one is running: that one goes round again, once.
            // One that was stopped doesn't: this one follows it.
            if (choice == null && one.isLocked && !stopping) { again = true; return@launch }
            one.withLock {
                stopping = false
                var picked = choice
                adopt()
                round = 0
                checked = 0
                unread.clear()
                do {
                    again = false
                    toCheck = 0
                    round++
                    written = null
                    problem = try {
                        pass(picked)
                        null
                    } catch (error: SyncProblem) {
                        error.message
                    } catch (ask: Consent) {
                        asked(ask)
                    } catch (error: Exception) {
                        Log.w(TAG, "sync", error)
                        stopped(error)
                    }
                    // Also when what came after the lists went wrong: they are whole, and say what is here.
                    withContext(Dispatchers.IO) { runCatching { noteLists() }.onFailure { Log.w(TAG, "the lists weren't noted", it) } }
                    picked = null
                    // What went wrong is said now, not after another round.
                    if (problem != null && toCheck > 0) break
                    if (toCheck > 0) goingOn(toCheck)
                } while (again && !stopping)
                stopping = false
                say(null)
                finished(problem)
                // What was asked for and has been sent.
                val come = offers.filter { it.ready && !it.here && (it.key in memory.wants || (it.sent && memory.automatic && !alreadyHere(it) || systemComes && it.game == null) && it.key !in tried && it.mark !in memory.met) }
                if (come.isNotEmpty() && problem == null) {
                    // What fails, or doesn't fit, is marked for the player, and tried again after the next sync.
                    tried += come.map { it.key }
                    receive(come)
                }
            }
        }
    }

    private inner class Folder(val store: Store) {
        /** A folder on this device, where this device's own copies can stand in for files. Null for one kept elsewhere. */
        val local: File? = (store as? LocalStore)?.root
        val files = mutableSetOf<String>()
        /** The title of what is being sent, for its progress. */
        var what: String? = null
        private val byHash = HashMap<String, MutableSet<String>>()
        init { look() }

        /** Takes in what has arrived since the last look. */
        fun look() {
            if (local == null) { store.names().forEach { if (files.add(it)) note(it) }; return }
            local.walkTopDown().onEnter { it == local || !it.name.startsWith(".") }.filter { it.isFile && !it.name.startsWith(".") }
                .map { it.relativeTo(local).path }.forEach { if (files.add(it)) note(it) }
            linked().forEach { if (files.add(it)) note(it) }
        }

        /** A small file's text, if the folder has it. */
        fun text(name: String): String? = if (name in files) store.text(name) else null

        private fun note(path: String) {
            val whole = base(path)
            Layout.hashIn(whole.substringAfterLast('/'))?.let { byHash.getOrPut(it) { sortedSetOf() } += whole }
        }

        /** Has a file by name only: this device's own copy stands in for it. */
        fun name(path: String, blob: Blob, link: Link) {
            // Elsewhere the folder needs a copy of its own: that is how files get from one device to the other.
            if (local == null) {
                val source = link.source() ?: throw SyncProblem("A file changed while it was being shared. Sync again.")
                return put(path, blob, source)
            }
            remember { it.copy(links = it.links + (path to link)) }
            pieces(path, blob).forEach { files += it; note(it) }
        }

        private fun base(path: String) = path.replace(Regex("""\.part-\d+$"""), "")

        /** A file by what is in it, once all its pieces are there. */
        fun find(blob: Blob): List<String>? = byHash[blob.hash]?.map { path -> pieces(path, blob) }?.firstOrNull { pieces -> pieces.all { it in files } }

        /** Takes a file out of the folder. Where it is the library's copy, that stays. */
        fun drop(blob: Blob) {
            find(blob)?.forEach { remove(it) }
        }

        /** Takes one name out. Where this device's copy stood in for it, only the name goes. */
        fun remove(name: String) {
            if (local == null) store.delete(name) else if (!File(local, name).delete()) unlink(name)
            files -= name
        }

        fun open(name: String): InputStream = if (local == null) store.open(name) else (piece(name) ?: throw IOException("$name is gone")).open()

        fun pieces(path: String, blob: Blob) = if (blob.parts == 1) listOf(path) else List(blob.parts) { "$path.part-$it" }

        /** Copies something in, checked on the way, under a hidden name until it is whole. */
        fun put(path: String, blob: Blob, open: () -> InputStream) {
            val root = local ?: return send(path, blob, open)
            if (blob.size > root.usableSpace - (200L shl 20)) throw SyncProblem("There isn't enough space on this device to share that game.")
            val staged = mutableListOf<File>()
            try {
                val hash = MessageDigest.getInstance("SHA-256")
                var total = 0L
                open().use { input ->
                    val buffer = ByteArray(1 shl 18)
                    repeat(blob.parts) {
                        val part = File(root, ".upload-" + UUID.randomUUID()).also { staged += it }
                        part.outputStream().use { out ->
                            var left = minOf(Blob.PART, blob.size - total)
                            while (left > 0) {
                                val read = input.read(buffer, 0, minOf(buffer.size.toLong(), left).toInt())
                                if (read < 0) break
                                hash.update(buffer, 0, read)
                                out.write(buffer, 0, read)
                                left -= read
                                total += read
                            }
                        }
                    }
                }
                if (total != blob.size || hash.digest().hex() != blob.hash) throw SyncProblem("A file changed while it was being shared. Sync again.")
                pieces(path, blob).forEachIndexed { index, name ->
                    val target = File(root, name).also { it.parentFile?.mkdirs() }
                    if (!staged[index].renameTo(target)) throw IOException("can't write $name")
                    files += name
                    note(name)
                }
            } finally {
                staged.forEach { it.delete() }
            }
        }

        /**
         * Sends something to a folder kept elsewhere, a piece at a time through a copy here, so a piece can be sent again. The
         * last piece goes only once the whole has been checked: until all are there, the others don't count it as there.
         */
        private fun send(path: String, blob: Blob, open: () -> InputStream) {
            val names = pieces(path, blob)
            val sent = mutableListOf<String>()
            val staged = File(KestrelApp.context.cacheDir, "sync-upload-" + UUID.randomUUID())
            val shown = what?.takeIf { blob.size > SHOWN }
            var changed = false
            try {
                val hash = MessageDigest.getInstance("SHA-256")
                var total = 0L
                open().use { input ->
                    names.forEachIndexed { index, name ->
                        stopHere()
                        val length = minOf(Blob.PART, blob.size - index * Blob.PART)
                        val from = index * Blob.PART
                        // A piece that went before a sync was stopped or cut off is there already: only read past, for the hash.
                        if (index < names.lastIndex && name in files) {
                            Slice(input, length) { bytes, at, count -> hash.update(bytes, at, count); total += count }.copyTo(Nowhere, 1 shl 18)
                            return@forEachIndexed
                        }
                        staged.outputStream().use { out -> Slice(input, length) { bytes, at, count -> hash.update(bytes, at, count); total += count }.copyTo(out, 1 shl 18) }
                        if (index == names.lastIndex && (total != blob.size || hash.digest().hex() != blob.hash)) {
                            changed = true
                            throw SyncProblem("A file changed while it was being shared. Sync again.")
                        }
                        store.upload(name, staged) { done ->
                            stopHere()
                            shown?.let { progress(it, from + done, blob.size) }
                        }
                        sent += name
                        files += name
                    }
                }
                names.forEach { files += it; note(it) }
            } catch (error: Exception) {
                // Pieces of what is still the same file stay, named by its hash, so the next sync goes on from them, as the
                // iPhone's uploads do. Those of a file that changed would never be whole.
                if (changed) names.dropLast(1).forEach { if (it in files) { runCatching { store.delete(it) }; files -= it } }
                throw error
            } finally {
                staged.delete()
            }
        }

        /** Copies something out, checked against its name before it takes its place. */
        fun fetch(blob: Blob, target: File) {
            val pieces = find(blob) ?: throw SyncProblem("Some files haven't arrived yet. Sync again from the iPhone.")
            target.parentFile?.mkdirs()
            // Where it goes, which can be an SD card, not where the folder is.
            if (blob.size > (target.parentFile ?: KestrelApp.context.cacheDir).usableSpace - (200L shl 20)) throw SyncProblem("There isn't enough space on this device for that game.")
            val part = File(target.path + ".part")
            try {
                part.outputStream().use { out -> pieces.forEach { name -> open(name).use { it.copyTo(out, 1 shl 18) } } }
                if (fingerprint(part.inputStream()) != blob) throw SyncProblem("A file arrived damaged. The copy here was kept. Sync again from the iPhone.")
                if (!part.renameTo(target)) throw IOException("can't write $target")
            } finally {
                part.delete()
            }
        }
    }

    private fun checking(game: Game) {
        say("Checking ${game.title}" + if (toCheck > 1) " (${minOf(checked + 1, toCheck)} of $toCheck)" else "")
        reading?.invoke()
    }

    private fun print(game: Game): Blob {
        memory.prints[game.id]?.let { if (it.size == game.size) return Blob(it.hash, it.size) }
        checking(game)
        val blob = fingerprint(stoppable(Library.stream(game)))
        remember { it.copy(prints = it.prints + (game.id to Print(game.size, blob.hash))) }
        return blob
    }

    /** System files are only read through again when they change. */
    private val systemPrints = java.util.concurrent.ConcurrentHashMap<String, Pair<Long, Blob>>()
    private fun systemPrint(file: File): Blob {
        val date = file.lastModified()
        systemPrints[file.path]?.let { (then, blob) -> if (then == date && blob.size == file.length()) return blob }
        return fingerprint(file.inputStream()).also { systemPrints[file.path] = date to it }
    }

    internal fun save(game: Game) = File(KestrelApp.context.filesDir, "Saves/${game.id}.sav")
    /** Where a game's save states are (SaveStates), without making the folder. */
    private fun stateFolder(game: Game) = File(KestrelApp.context.filesDir, "States/${game.id}")

    /** A state slot's files as they are now; empty when the slot has no state. A file is only read through again when it changes. */
    private fun stateFiles(game: Game, slot: String): Map<String, Blob> {
        val state = File(stateFolder(game), "$slot.state")
        if (!state.isFile || state.length() == 0L) return emptyMap()
        val files = sortedMapOf("state" to systemPrint(state))
        File(stateFolder(game), "$slot.png").takeIf { it.isFile }?.let { files["png"] = systemPrint(it) }
        return files
    }

    /**
     * Puts another device's version of a state slot in place: its state and picture, or nothing when it was deleted there.
     * It was made by another device's emulator, so the note of which one made the old state here goes.
     */
    private fun placeState(game: Game, slot: String, staged: Map<String, File>, time: Long) {
        val folder = stateFolder(game).apply { mkdirs() }
        listOf("core", "imported").forEach { File(folder, "$slot.$it").delete() }
        if (staged.isEmpty()) { listOf("state", "png").forEach { File(folder, "$slot.$it").delete() }; return }
        for (kind in listOf("png", "state")) {
            val target = File(folder, "$slot.$kind")
            val from = staged[kind]
            if (from == null) { target.delete(); continue }
            val part = File(folder, "$slot.$kind.part")
            from.copyTo(part, overwrite = true)
            if (!part.renameTo(target)) { part.delete(); throw IOException("can't write $slot") }
            target.setLastModified(time)
        }
    }
    private fun keyOf(system: String, hash: String) = SharedGame("", system, "game", mapOf("game" to Blob(hash, 0)), null).key

    private suspend fun pass(choice: Pair<Conflict, Revision>?) = withContext(Dispatchers.IO) {
        val me = memory.id
        val name = deviceName
        val store = store()
        val folder = Folder(store)
        fun beside(list: String, file: String) = folder.text(list.removeSuffix("catalog.json") + file)
        /** A device's list of 3DS extra data. One that can't be read counts as none: what is here is listed again, never replaced by it. */
        fun extdata(list: String, writer: String): Catalog? = runCatching {
            beside(list, Layout.EXTDATA)?.let { text -> runCatching { Catalog.read(text) }.getOrElse { Catalog.read(text, 1) } }
        }.onFailure { Log.w(TAG, "$list ${Layout.EXTDATA}", it) }.getOrNull()?.takeIf { it.writer == writer }
        fun extdataSlots(catalog: Catalog?): Map<String, Revision> = catalog?.saves?.get(ConsoleSlots.KEY).orEmpty().filter { (slot, revision) ->
            ConsoleSlots.isExtdata(slot) && ConsoleSlots.isSlot(slot, ConsoleSlots.KEY) && (revision.files.isEmpty() || ConsoleSlots.valid(slot, ConsoleSlots.KEY, revision.files))
        }
        val found = mutableListOf<Pair<String, Catalog>>()
        var own = Catalog(me)
        var ownList: String? = null
        var note: String? = null
        folder.files.filter { it.startsWith("Devices/") && it.endsWith("/catalog.json") }.sorted().forEach { path ->
            val id = path.substringAfterLast(" [", "").substringBefore(']')
            try {
                val catalog = Catalog.read(folder.text(path) ?: throw IOException("$path is gone"))
                if (catalog.writer != id) throw SyncProblem("A list from one of your devices is damaged. Sync again from that device.")
                if (id == me) { if (catalog.generation >= own.generation) { own = catalog; ownList = path } } else found += path to catalog
            } catch (problem: SyncProblem) {
                throw problem
            } catch (error: Exception) {
                // Without every list an old save looks like the newest, and a file another device needs looks unused.
                Log.w(TAG, path, error)
                throw SyncProblem("The list from one of your devices couldn't be read. Sync again from that device.")
            }
        }
        checkLists(memory.lists, found.map { it.second })
        // A device that was renamed can have left its old list behind.
        val others = found.groupBy { it.second.writer }.values.map { all -> all.maxBy { it.second.generation } }.map { (path, catalog) ->
            val title = phones.firstOrNull { it.id == catalog.writer }?.name ?: path.substringAfter("Devices/").substringBeforeLast(" [")
            fun small(file: String) = runCatching { beside(path, file)?.let { Catalog.read(it, 1) } }.onFailure { Log.w(TAG, "$path $file", it) }
                .getOrNull()?.takeIf { it.writer == catalog.writer }
            // A file that is missing, or older than the list says, is still on its way. Offers show as last seen until then.
            val numbers = catalog.request
            val offers = if (numbers?.offers == null) null else small(Layout.OFFERS)
            val held = if (numbers?.saves == null) null else small(Layout.SAVES)?.takeIf { it.generation >= numbers.saves }
            val wants = if (numbers?.wants == null) null else runCatching { beside(path, Layout.WANTS)?.let { Wants.read(it) } }.getOrNull()
                ?.takeIf { it.writer == catalog.writer && it.generation >= numbers.wants }
            // Comparing saves without all of them could bring an old one back.
            if (numbers?.saves != null && held == null) throw SyncProblem("The latest saves from $title haven't arrived yet. Sync again from it.")
            Device(title, catalog, offers, held, wants, numbers?.offers == null || (offers?.generation ?: -1L) >= numbers.offers,
                extdataSlots(extdata(path, catalog.writer)))
        }
        val lists = others.associate { it.catalog.writer to it.catalog.generation }
        if (lists != memory.lists) remember { it.copy(lists = lists) }
        val before = own.json()
        val plays = folder.files.filter(PlayTimes::isOne).sorted().mapNotNull { path -> runCatching { PlayTimes.read(path, folder.text(path)!!) }.getOrNull() }

        // What wasn't chosen to be sent waits here until another device asks for it, unless one of the devices can't ask. A phone that is paired
        // and hasn't synced yet may be one of those.
        older = others.filter { !it.knows }.map { it.name }
        val waits = others.all { it.knows } && phones.all { phone -> others.any { it.catalog.writer == phone.id } }
        val askedGames = others.flatMap { it.wants?.games.orEmpty() }.toSet()
        // With a list still on its way, something can look as if nobody had it any more.
        val settled = others.all { it.settled }
        fun listed(key: String) = others.any { key in it.catalog.games }
        fun theirs(key: String) = others.any { key in it.games }

        // This device's own small files, as they were.
        fun mine(file: String) = ownList?.let { path -> runCatching { beside(path, file)?.let { Catalog.read(it, 1) } }.getOrNull() }
        val extdataThere = ownList?.let { extdata(it, me) }
        val extdataBefore = extdataSlots(extdataThere)
        val ownExtdata = extdataBefore.toSortedMap()
        val offersBefore = mine(Layout.OFFERS)
        val wantsBefore = ownList?.let { path -> runCatching { beside(path, Layout.WANTS)?.let { Wants.read(it) } }.getOrNull() }
        val savesThere = mine(Layout.SAVES)
        val savesBefore = listOfNotNull(savesThere, memory.held?.let { text -> runCatching { Catalog.read(text, 1) }.getOrNull() })
            .filter { it.writer == me }.maxByOrNull { it.generation }
        val heldBefore: Map<String, Map<String, Revision>> = savesBefore?.saves.orEmpty().mapValues { it.value.toMap() }
        // Saves of games that are only offered: they can't be in the list, which names only games whose files are in the folder.
        val held = sortedMapOf<String, MutableMap<String, Revision>>()
        heldBefore.forEach { (key, slots) -> held[key] = slots.toSortedMap() }
        val offered = Catalog(me)

        val library = sortedMapOf<String, SharedGame>()
        fun know(all: Map<String, SharedGame>) = all.forEach { (key, game) -> library.putIfAbsent(key, game) }
        others.forEach { know(it.catalog.games) }
        know(own.games)
        others.forEach { know(it.games) }
        know(offersBefore?.games.orEmpty().filterKeys { it in held })
        val games = Library.games

        /** Where the folder holds a second copy of a file this device has, it goes. Read through first: it must be the same. */
        fun once(blob: Blob, link: Link, read: () -> Blob) {
            val root = folder.local ?: return
            val there = folder.find(blob) ?: return
            val second = there.filter { File(root, it).isFile }
            if (second.isEmpty() || runCatching(read).getOrNull() != blob) return
            folder.name(whole(there.first()), blob, link)
            second.forEach { File(root, it).delete() }
        }

        /** Puts a game's file in the folder, unless it has come from another device in the meantime. */
        // What is left in a folder kept elsewhere, where that can be told (Google Drive). Games that don't fit wait, smallest first.
        var space: Long? = if (folder.local == null && sendsGames && (games.any { it.id in memory.sending } || askedGames.isNotEmpty())) store.room() else null
        val tooFull = mutableListOf<Game>()
        fun lay(game: Game, entry: SharedGame, blob: Blob): Boolean {
            stopHere()
            // Elsewhere, looking again means listing the whole folder: what this sync sent is known already.
            if (folder.find(blob) == null && folder.local != null) folder.look()
            if (folder.find(blob) != null) return true
            val path = Layout.game(entry, entry.files.keys.first(), blob.hash)
            if (folder.local == null) {
                val pieces = folder.pieces(path, blob)
                val need = Room.need(blob) { pieces[it] in folder.files }
                if (!Room.fits(need, space)) { tooFull += game; return false }
                space = space?.minus(need)
            }
            folder.what = game.title
            try {
                // Sent from where it is. A big game inside a zip is the exception: each piece would unpack everything before it.
                if (game.isCopy) File(android.net.Uri.parse(game.uri).path.orEmpty()).let { if (it.isFile) { folder.name(path, blob, link(it, blob)); return true } }
                else if (game.size == blob.size && (game.entry == null || blob.parts == 1)) { folder.name(path, blob, Link(blob.size, blob.hash, game = game.id)); return true }
                say("Getting ${game.title} ready to send")
                folder.put(path, blob) { Library.stream(game) }
                return true
            } catch (error: SyncStopped) {
                throw error
            } catch (error: SyncProblem) {
                // The file may have changed since it was checked: it is looked at afresh next time.
                remember { it.copy(prints = it.prints - game.id) }
                note = error.message
                return false
            } finally {
                folder.what = null
            }
        }

        // The games chosen to be sent.
        val sent = mutableSetOf<String>()
        // Smallest first, as on the iPhone: on a slow connection most of them are there before a big disc holds the rest up.
        for (game in games.filter { sendsGames && it.id in memory.sending && !it.inParts }.sortedBy { it.size }) {
            // A big one waits until the saves are done.
            val there = memory.prints[game.id]?.takeIf { it.size == game.size }?.let { folder.find(Blob(it.hash, it.size)) != null } == true
            if (round == 1 && !there && game.size > firstRead) { again = true; continue }
            val blob = attempt { print(game) }.getOrElse { note = "${game.title} couldn't be opened to be sent."; null } ?: continue
            val key = keyOf(game.system.id, blob.hash)
            val file = game.fileName.map { if (it in "/\\" || it.isISOControl()) ' ' else it }.joinToString("").trimStart('.', ' ').takeIf { it.isNotEmpty() && it.toByteArray().size <= 255 } ?: "game.${game.extension}"
            val entry = library[key] ?: SharedGame(game.title.ifBlank { "Untitled" }, game.system.id, file, mapOf(file to blob), null)
            if (entry.files.size != 1) continue
            if (!lay(game, entry, blob)) continue
            if (!listed(key)) own.games[key] = entry
            sent += key
            offered.sends += key
            library.putIfAbsent(key, entry)
        }
        // A file that stood in for one in the folder has changed or gone: the list can't promise it any more.
        for ((key, game) in own.games.toMap()) if (game.files.values.any { folder.find(it) == null }) {
            own.games -= key
            own.saves.remove(key)?.let { held[key] = it }
        }
        // And the ones no longer chosen, unless another device has them too.
        if (settled) {
            for ((key, game) in own.games.toMap()) if (key !in sent && !theirs(key)) {
                own.games -= key
                own.saves -= key
                library -= key
                game.files.values.forEach { folder.drop(it) }
            }
            held.keys.filter { it !in sent && it !in own.games && !theirs(it) }.forEach { held -= it }
        }
        /** Once a game's files are in the folder, its saves belong in the list, as they are. */
        fun settle(key: String) {
            own.games.getOrPut(key) { library.getValue(key) }
            val slots = held.remove(key) ?: return
            own.saves[key] = Slots.settle(own.saves[key], slots).toSortedMap()
        }
        fun inFolder(key: String) = key in own.games || (listed(key) && library.getValue(key).files.values.all { folder.find(it) != null })
        held.keys.filter { inFolder(it) }.forEach { settle(it) }

        // The player's own system files, the ones chosen to be sent.
        val systemBefore = own.system.toMap()
        own.system.clear()
        if (systemToSend().isNotEmpty()) for (path in held().filter { it.id in systemToSend() }.flatMap { it.paths }) {
            val local = File(SystemFiles.folder, path)
            try {
                val blob = systemPrint(local)
                if (folder.find(blob) == null) folder.name(Layout.system(path, blob.hash), blob, link(local, blob))
                own.system[path] = blob
                offered.sendsSystem[path] = blob.hash
            } catch (error: SyncProblem) {
                note = error.message
                systemPrints.remove(local.path)
                systemBefore[path]?.let { own.system[path] = it }
            }
        }

        // HD texture packs and manuals, listed by what is in them so no file goes across twice: one the folder has already
        // is named, not copied, and this device's own copy stands in for it.
        val extrasBefore = own.textures.values + own.manuals.values
        own.textures.clear()
        own.manuals.clear()
        if (Prefs.syncTextures) for ((path, file) in TexturePacks.local()) runCatching {
            val blob = systemPrint(file)
            if (folder.find(blob) == null) folder.name(Layout.extra(Layout.TEXTURES, path, blob.hash), blob, link(file, blob))
            own.textures[path] = blob
        }
        if (Prefs.syncManuals) {
            // Under the name another device already lists the same file by, so the lists agree.
            val theirs = others.flatMap { it.catalog.manuals.entries }.associate { it.value.hash to it.key }
            for ((game, file) in Manuals.ownFiles()) runCatching {
                val blob = systemPrint(file)
                val path = theirs[blob.hash] ?: (Layout.title(game.title) + "." + file.extension.lowercase())
                if (path in own.manuals) return@runCatching
                if (folder.find(blob) == null) folder.name(Layout.extra(Layout.MANUALS, path, blob.hash), blob, link(file, blob))
                own.manuals[path] = blob
            }
        }

        // Other devices' packs and manuals, put where they are used. Nothing here is replaced, and a file whose bytes are
        // already here (under any name) is copied from here, not from the folder.
        val mineByHash = HashMap<String, File>()
        if (Prefs.syncTextures) TexturePacks.local().forEach { (path, file) -> own.textures[path]?.let { mineByHash.putIfAbsent(it.hash, file) } }
        if (Prefs.syncManuals) Manuals.ownFiles().forEach { (_, file) -> runCatching { mineByHash.putIfAbsent(systemPrint(file).hash, file) } }
        fun bring(blob: Blob, target: File): Boolean = runCatching {
            val local = mineByHash[blob.hash]?.takeIf { it.isFile && it.length() == blob.size }
            if (local != null) {
                target.parentFile?.mkdirs()
                val part = File(target.path + ".part")
                local.copyTo(part, overwrite = true)
                check(part.renameTo(target))
            } else folder.fetch(blob, target)
            mineByHash.putIfAbsent(blob.hash, target)
            true
        }.getOrDefault(false)
        if (Prefs.syncTextures) for ((path, blob) in others.flatMap { it.catalog.textures.entries }) {
            val target = TexturePacks.place(path) ?: continue
            if (!target.exists() && (mineByHash.containsKey(blob.hash) || folder.find(blob) != null)) bring(blob, target)
        }
        if (Prefs.syncManuals) {
            val taken = HashSet<String>()
            for ((path, blob) in others.flatMap { it.catalog.manuals.entries }) {
                if (blob.hash in mineByHash) continue
                val game = Manuals.wants(path.substringAfterLast('/')) ?: continue
                if (!taken.add(game.id) || folder.find(blob) == null) continue
                val staged = File(storage, "manual-" + blob.hash)
                if (bring(blob, staged)) Manuals.arrive(path.substringAfterLast('/'), staged)
                staged.delete()
            }
        }

        // Which of the games here the folder knows, by what is in them. Only a size that matches is worth reading through.
        val sizes = library.values.filter { it.files.size == 1 && it.copy == null }.map { it.system to it.files.values.first().size }.toSet()
        val here = linkedMapOf<String, Game>()
        // The iPhone decrypts a 3DS game in place, and this app into a copy of its own: the same game is two files, and its save
        // states never met. Where another device has the decrypted one and nobody the encrypted one, the game here is that one.
        val decrypted = mutableSetOf<String>()
        fun decryptedKey(game: Game): String? {
            if (game.system != GameSystem.N3ds || sizes.none { it.first == game.system.id }) return null
            val copy = com.samgoldsteinm.kestrellab.emulation.N3dsDecryption.ready(game) ?: return null
            if ((game.system.id to copy.length()) !in sizes) return null
            val kept = memory.prints["${game.id}/decrypted"]?.takeIf { it.size == copy.length() }
            val hash = kept?.hash ?: run {
                checking(game)
                fingerprint(stoppable(copy.inputStream())).hash.also { hash -> remember { it.copy(prints = it.prints + ("${game.id}/decrypted" to Print(copy.length(), hash))) } }
            }
            return keyOf(game.system.id, hash).takeIf(::theirs)
        }
        /** How much of a game has to be read through before it is known here. */
        fun unknown(game: Game): Long {
            if (sizes.none { it.first == game.system.id }) return 0
            var bytes = 0L
            if ((game.system.id to game.size) in sizes && memory.prints[game.id]?.size != game.size) bytes += game.size
            if (game.system == GameSystem.N3ds) runCatching { com.samgoldsteinm.kestrellab.emulation.N3dsDecryption.ready(game) }.getOrNull()?.length()?.let { size ->
                if ((game.system.id to size) in sizes && memory.prints["${game.id}/decrypted"]?.size != size) bytes += size
            }
            return bytes
        }
        val pending = games.filter { it.id !in unread }.associateWith(::unknown).filterValues { it > 0 }
        // Games with a save, here or there, come first. Those of one size go together: two could be the same game, and which of
        // them the folder's saves belong to mustn't change from one round to the next.
        val saved = (others.flatMap { it.catalog.saves.keys + it.held?.saves?.keys.orEmpty() } + own.saves.keys + held.keys).toSet()
            .mapNotNull { library[it] }.map { it.system to it.files.values.first().size }.toSet()
        fun played(game: Game) = (game.system.id to game.size) in saved || save(game).isFile || !stateFolder(game).list().isNullOrEmpty()
        val groups = pending.keys.groupBy { it.system.id to it.size }.values.sortedWith(compareBy({ all -> all.none(::played) }, { all -> all.sumOf { pending.getValue(it) } }))
        var left = if (round <= 1) firstRead else laterRead
        val now = HashSet<String>()
        for (group in groups) {
            val bytes = group.sumOf { pending.getValue(it) }
            if (bytes > left && (round <= 1 || now.isNotEmpty())) break
            left -= bytes
            group.forEach { now += it.id }
        }
        val behind = pending.keys.filter { it.id !in now }.map { it.id }.toSet()
        toCheck = checked + pending.size
        for (game in games) {
            if (game.id in behind) continue
            val reads = game.id in now
            // Whatever comes of it, once a sync is enough.
            if (reads) unread += game.id
            val asDecrypted = attempt { decryptedKey(game) }.getOrNull()
            if (asDecrypted != null) {
                val original = if ((game.system.id to game.size) in sizes) attempt { keyOf(game.system.id, print(game).hash) }.getOrNull() else null
                if (original == null || !theirs(original)) {
                    if (reads) checked++
                    here.putIfAbsent(asDecrypted, game)
                    decrypted += asDecrypted
                    continue
                }
            }
            if ((game.system.id to game.size) !in sizes) { if (reads) checked++; continue }
            val read = attempt { print(game) }.getOrNull()
            if (reads) checked++
            val blob = read ?: continue
            val key = keyOf(game.system.id, blob.hash)
            if (key !in library) continue
            here.putIfAbsent(key, game)
            // One copy: the folder's goes, and this one stands in for it.
            val copy = if (game.isCopy) File(android.net.Uri.parse(game.uri).path.orEmpty()) else null
            if (copy != null) { if (copy.isFile) once(blob, link(copy, blob)) { fingerprint(copy.inputStream()) } }
            else if (game.size == blob.size && (game.entry == null || blob.parts == 1)) once(blob, Link(blob.size, blob.hash, game = game.id)) { fingerprint(Library.stream(game)) }
        }
        toCheck = behind.size
        if (behind.isNotEmpty()) again = true
        for (game in memory.kept) library[game.key]?.files?.forEach { (path, blob) ->
            receivedFile("${game.folder}/$path")?.takeIf { it.isFile }?.let { file -> once(blob, link(file, blob)) { fingerprint(file.inputStream()) } }
        }
        for ((path, blob) in (others.map { it.catalog } + own).flatMap { it.system.entries })
            place(path)?.takeIf { it.isFile && it.length() == blob.size }?.let { file -> once(blob, link(file, blob)) { systemPrint(file) } }
        val known = here.keys.filter { theirs(it) && it !in memory.met }
        if (known.isNotEmpty()) remember { it.copy(met = it.met + known) }

        fun heads(key: String, slot: String = BATTERY): List<Revision> =
            if (key == ConsoleSlots.KEY && ConsoleSlots.isExtdata(slot)) Slots.heads(others.mapNotNull { it.extdata[slot] } + listOfNotNull(ownExtdata[slot]))
            else Slots.heads((others.flatMap { listOf(it.catalog.saves[key], it.held?.saves?.get(key)) } + listOf(own.saves[key], held[key])).mapNotNull { it?.get(slot) })
        fun published(key: String, slot: String = BATTERY) =
            if (key == ConsoleSlots.KEY && ConsoleSlots.isExtdata(slot)) ownExtdata[slot] else (own.saves[key] ?: held[key])?.get(slot)
        fun joined(versions: List<Revision>) = Slots.joined(versions)
        fun record(key: String, files: Map<String, Blob>, date: Double, parents: List<Revision>, slot: String = BATTERY) {
            val clock = Slots.next(me, parents, published(key, slot))
            if (inFolder(key)) settle(key)
            (if (key in own.games) own.saves else held).getOrPut(key) { sortedMapOf() }[slot] = Revision(UUID.randomUUID().toString().uppercase(), me, name, clock, date, files)
        }

        // What each save was when it was looked at: one written after that is newer than anything this sync knows of.
        val looked = HashMap<String, Map<String, Blob>>()
        // What changed here since the last time. A save that is missing here is never taken for one the player deleted.
        for ((key, game) in here) {
            if (App.playing?.id == game.id) continue
            val local = save(game).takeIf { it.isFile && it.length() > 0 }
            // Read once each: a game being played or a save being put in place can replace the file in between.
            if (local == null) looked[key] = runCatching { mapOf("sav" to fingerprint(save(game).inputStream())) }.getOrDefault(emptyMap())
            val data = local?.let { runCatching { it.readBytes() }.getOrNull() }
            if (local != null && data == null) looked[key] = emptyMap()
            if (local != null && data != null) {
                val files = mapOf("sav" to fingerprint(data.inputStream()))
                looked[key] = files
                val blob = files.getValue("sav")
                val basis = memory.seen[key]?.let(Catalog::revision)
                val listed = published(key)
                val told = listed?.files == files && !(basis != null && basis.includes(listed))
                // The version last put in place here is in nobody's list any more: it is listed again, or an older one would win.
                val lost = basis != null && heads(key).none { it.includes(basis) }
                if ((basis?.files != files || lost) && !told && heads(key).none { it.files == files }) {
                    if (folder.find(blob) == null) folder.put(Layout.save(library.getValue(key), name, local.lastModified(), blob.hash), blob) { data.inputStream() }
                    record(key, files, Revision.dateOf(local.lastModified()), listOfNotNull(basis))
                }
                // An older iPhone can't see what `saves.json` names, and may have cleaned it up.
                if (published(key)?.files == files && folder.find(blob) == null)
                    folder.put(Layout.save(library.getValue(key), name, local.lastModified(), blob.hash), blob) { data.inputStream() }
            }
            if (choice != null && choice.first.game == key && choice.first.slot == BATTERY) {
                val now = heads(key)
                if (now.map { it.id } == choice.first.versions.map { it.id }) now.firstOrNull { it.id == choice.second.id }?.let { record(key, it.files, it.date, now) }
            }
        }

        // Save states, slot by slot, as the iPhone and the PC sync them. Unlike an in-game save, a state that was here and is gone
        // was deleted by the player (or was among the oldest auto saves), and that goes to the other devices too.
        val stateSlots = HashMap<String, Set<String>>()
        for ((key, game) in here) {
            if (App.playing?.id == game.id) continue
            val folderHere = stateFolder(game)
            val local = folderHere.list().orEmpty().filter { it.endsWith(".state") }.map { it.removeSuffix(".state") }.filter(Slots::isState)
            val listed = (others.flatMap { listOf(it.catalog.saves[key], it.held?.saves?.get(key)) } + listOf(own.saves[key], held[key])).flatMap { it?.keys.orEmpty() }
            val remembered = memory.seen.keys.filter { it.startsWith("$key/") }.map { it.removePrefix("$key/") }
            val slots = (local + listed + remembered).filter(Slots::isState).toSortedSet()
            stateSlots[key] = slots
            for (slot in slots) {
                val files = runCatching { stateFiles(game, slot) }.getOrNull() ?: continue
                looked["$key/$slot"] = files
                val basis = memory.seen[Slots.seen(key, slot)]?.let(Catalog::revision)
                if (files.isEmpty() && basis == null) continue
                val versions = heads(key, slot)
                val listedHere = published(key, slot)
                val told = listedHere?.files == files && !(basis != null && basis.includes(listedHere))
                val lost = basis != null && versions.none { it.includes(basis) } && !(versions.isEmpty() && files.isEmpty())
                val time = File(folderHere, "$slot.state").lastModified()
                fun upload() = files.forEach { (kind, blob) ->
                    if (folder.find(blob) == null) folder.put(Layout.save(library.getValue(key), name, time, blob.hash, slot, kind), blob) { File(folderHere, "$slot.$kind").inputStream() }
                }
                if ((basis?.files != files || lost) && !told && versions.none { it.files == files } && Slots.valid(slot, files)) {
                    try {
                        upload()
                        record(key, files, if (files.isEmpty()) Revision.dateOf(System.currentTimeMillis()) else Revision.dateOf(time), listOfNotNull(basis), slot)
                    } catch (error: SyncProblem) {
                        // Saved again while it was being sent, or no room: the next sync takes it.
                        Log.w(TAG, "a state wasn't sent: ${error.message}")
                        continue
                    }
                }
                // An older iPhone can't see what `saves.json` names, and may have cleaned it up.
                if (published(key, slot)?.files == files) runCatching { upload() }
                if (choice != null && choice.first.game == key && choice.first.slot == slot) {
                    val now = heads(key, slot)
                    if (now.map { it.id } == choice.first.versions.map { it.id }) now.firstOrNull { it.id == choice.second.id }?.let { record(key, it.files, it.date, now, slot) }
                }
            }
        }

        // Console save folders and memory cards (ConsoleSlots), slot by slot as the iPhone syncs them. One missing here is
        // never taken for one the player deleted: a game taken out of the library takes its folder with it.
        val filesRoot = KestrelApp.context.filesDir
        val keyOfGame = here.entries.associate { (key, game) -> game.id to key }
        val spots = runCatching { ConsoleSlots.spots(filesRoot, games) { keyOfGame[it.id] } }.getOrElse { Log.w(TAG, "console saves", it); emptyList() }
            .associateBy { it.key to it.slot }
        val consoleLooked = HashMap<Pair<String, String>, Map<String, Blob>>()
        fun consoleFiles(spot: ConsoleSlots.Spot) = ConsoleSlots.newest(spot)?.let { ConsoleSlots.files(it, spot.rule, ::systemPrint) }.orEmpty()
        fun recordSlot(key: String, slot: String, files: Map<String, Blob>, date: Double, parents: List<Revision>) {
            if (key != ConsoleSlots.KEY) return record(key, files, date, parents, slot)
            val clock = Slots.next(me, parents, published(key, slot))
            val list = if (ConsoleSlots.isExtdata(slot)) ownExtdata else own.saves.getOrPut(key) { sortedMapOf() }
            list[slot] = Revision(UUID.randomUUID().toString().uppercase(), me, name, clock, date, files)
        }
        for ((at, spot) in spots) {
            val (key, slot) = at
            if (spot.places.any { App.playing?.id == it.game.id }) continue
            val newest = ConsoleSlots.newest(spot) ?: continue
            val files = runCatching { consoleFiles(spot) }.getOrNull() ?: continue
            consoleLooked[at] = files
            if (files.isEmpty()) continue
            val basis = memory.seen[Slots.seen(key, slot)]?.let(Catalog::revision)
            val versions = heads(key, slot)
            val listedHere = published(key, slot)
            val told = listedHere?.files == files && !(basis != null && basis.includes(listedHere))
            val lost = basis != null && versions.none { it.includes(basis) }
            val time = ConsoleSlots.changed(newest)
            val owner = if (key == ConsoleSlots.KEY) null else library[key]
            fun upload() = files.forEach { (file, blob) ->
                if (folder.find(blob) == null) {
                    val source = if (spot.rule.single) newest.file else File(newest.file, file)
                    folder.put(Layout.slotFile(owner, name, time, blob.hash, slot, file), blob) { source.inputStream() }
                }
            }
            if ((basis?.files != files || lost) && !told && versions.none { it.files == files } && ConsoleSlots.valid(slot, key, files)) {
                try {
                    upload()
                    recordSlot(key, slot, files, Revision.dateOf(time), listOfNotNull(basis))
                } catch (error: SyncProblem) {
                    if (error is SyncStopped) throw error
                    Log.w(TAG, "a console save wasn't sent: ${error.message}")
                    continue
                }
            }
            if (published(key, slot)?.files == files) runCatching { upload() }
        }
        // The one the player chose, where two devices changed a console save apart.
        if (choice != null && ConsoleSlots.isSlot(choice.first.slot, choice.first.game)) {
            val (conflict, version) = choice
            val now = heads(conflict.game, conflict.slot)
            if (now.map { it.id } == conflict.versions.map { it.id }) now.firstOrNull { it.id == version.id }?.let { recordSlot(conflict.game, conflict.slot, it.files, it.date, now) }
        }

        // A game both devices have was only offered, for its saves. Asked for, or with a device that can't ask, it is sent.
        for (key in held.keys.toList()) {
            if (!sendsGames || waits && key !in askedGames) continue
            // Known by its decrypted copy: the file in the library is another one.
            if (key in decrypted) continue
            val game = here[key] ?: continue
            if (lay(game, library.getValue(key), library.getValue(key).files.values.first())) settle(key)
        }
        held.keys.forEach { key -> library[key]?.let { offered.games.putIfAbsent(key, it) } }
        if (tooFull.isNotEmpty()) note = Room.tooFull(tooFull.map { it.title }, android.text.format.Formatter.formatShortFileSize(KestrelApp.context, tooFull.sumOf { it.size }))

        // What the other devices have, to choose from.
        val kept = memory.kept.map { it.key }.toSet()
        fun ready(files: Map<String, Blob>) = files.values.all { folder.find(it) != null }
        val choices = mutableListOf<Offer>()
        for (device in others.sortedBy { it.catalog.writer }) {
            for ((key, game) in device.games) {
                val offer = Offer(key, game.system, game.title, game.files, game, key in here || key in kept, device.name, ready(game.files),
                    // An older version can't say what was chosen: everything it sends is taken as chosen, where it can be played.
                    if (device.knows) device.offers?.sends?.contains(key) == true else GameSystem.of(game.system) != null && game.files.size == 1 && key in device.catalog.games)
                if (offer.here || offer.ready || device.offers?.games?.containsKey(key) == true) choices += offer
            }
            // A set of files is taken from one device whole: two versions of it would not work together.
            for ((id, all) in device.system.entries.groupBy { Consoles.group(it.key) }) {
                val files = all.associate { it.key to it.value }
                val offer = Offer(FILE + id, Consoles.of(id), Consoles.title(id), files, null, placed(id), device.name, ready(files),
                    device.knows && files.all { (path, blob) -> device.offers?.sendsSystem?.get(path) == blob.hash })
                if (offer.here || files.all { (path, blob) -> device.offers?.system?.get(path) == blob || folder.find(blob) != null }) choices += offer
            }
        }
        val choose = choices.filter { it.files.isNotEmpty() }.sortedWith(compareBy({ !it.ready }, { !it.sent })).distinctBy { it.key }.sortedBy { it.title.lowercase() }

        // What is here now, or with nobody any more, isn't asked for any longer.
        val waiting = memory.wants.filter { key -> choose.firstOrNull { it.key == key }.let { if (it == null) !settled else !it.here } }.toSet()
        if (waiting != memory.wants) remember { it.copy(wants = it.wants intersect waiting) }
        val asked = choose.filter { it.key in waiting }

        // The small files first and the list last: its arrival tells the others that everything is there.
        val path = Layout.catalog(name, me)
        val moved = path !in folder.files
        fun write(file: String, text: String) = store.write(path.removeSuffix("catalog.json") + file, text)
        fun next(last: Long?): Long = maxOf(last ?: 0L, own.generation) + 1
        val numbers = own.request ?: Request()
        fun stale(there: Long?, number: Long?) = moved || there == null || number == null || there < number

        // A save that moved to the list stays in the small file until the list is written.
        val staging: Map<String, Map<String, Revision>> = held.mapValues { it.value.toMap() } + heldBefore.filterKeys { it !in held && it in own.saves }
        fun writeSaves(saves: Map<String, Map<String, Revision>>, generation: Long) {
            val small = Catalog(me, generation)
            saves.forEach { (key, slots) -> small.saves[key] = slots.toSortedMap() }
            val text = small.savesJson()
            remember { it.copy(held = text) }
            write(Layout.SAVES, text)
        }
        var savesAt = savesBefore?.generation
        var savesNumber = numbers.saves
        if (staging.isNotEmpty() && (staging != heldBefore || stale(savesThere?.generation, numbers.saves))) {
            val number = next(savesAt)
            writeSaves(staging, number)
            savesAt = number
            savesNumber = number
        }
        var offersNumber = numbers.offers
        if (offersBefore == null || offersBefore.games != offered.games || offersBefore.system != offered.system || offersBefore.sends != offered.sends || offersBefore.sendsSystem != offered.sendsSystem || stale(offersBefore.generation, numbers.offers)) {
            offered.generation = next(offersBefore?.generation)
            offersNumber = offered.generation
            write(Layout.OFFERS, offered.offersJson())
        }
        var wantsNumber = numbers.wants
        val asks = Wants(me, next(wantsBefore?.generation), asked.filter { it.game != null }.map { it.key }.toSet(),
            asked.filter { it.game == null }.flatMap { it.files.entries }.associate { it.key to it.value.hash })
        if (wantsBefore == null || wantsBefore.games != asks.games || wantsBefore.system != asks.system || stale(wantsBefore.generation, numbers.wants)) {
            wantsNumber = asks.generation
            write(Layout.WANTS, asks.json())
        }
        // Only when there is some: the iPhone takes an empty one for a damaged one.
        if (ownExtdata.isNotEmpty() && (ownExtdata != extdataBefore || moved || extdataThere == null)) {
            val number = next(maxOf(memory.extdata, extdataThere?.generation ?: 0L))
            remember { it.copy(extdata = number) }
            write(Layout.EXTDATA, Catalog(me, number).also { it.saves[ConsoleSlots.KEY] = ownExtdata.toSortedMap() }.json())
        }
        own.request = Request(wantsNumber, offersNumber, if (held.isEmpty()) null else savesNumber)
        if (own.json() != before || moved) {
            own.generation++
            write("catalog.json", own.json())
            // This device was renamed: the lists under its old name go.
            val mine = path.substringBeforeLast('/').substringAfterLast('/')
            val root = folder.local
            if (root != null) File(root, "Devices").listFiles { it -> it.name.endsWith("[$me]") && it.name != mine }?.forEach { it.deleteRecursively() }
            else folder.files.filter { it.startsWith("Devices/") && it.removePrefix("Devices/").substringBefore('/').let { name -> name.endsWith("[$me]") && name != mine } }
                .forEach { runCatching { store.delete(it) } }
        }
        if (held.isEmpty()) {
            store.delete(path.removeSuffix("catalog.json") + Layout.SAVES)
            if (memory.held != null) remember { it.copy(held = null) }
        } else if (staging.keys != held.keys) writeSaves(held, next(savesAt))
        written = path.substringBeforeLast('/')

        // What changed on the other devices.
        beforePlacing?.invoke()
        val open = mutableListOf<Conflict>()
        for ((key, game) in here) {
            val versions = heads(key)
            val first = versions.firstOrNull() ?: continue
            if (versions.any { it.files != first.files }) {
                open += Conflict(key, library.getValue(key).title, versions)
                // Playing on from here builds on the version that is here, and isn't one more to choose from.
                val local = runCatching { mapOf("sav" to fingerprint(save(game).inputStream())) }.getOrNull()
                versions.firstOrNull { it.files == local }?.let(Catalog::revision)?.let { mine ->
                    if (memory.seen[key] != mine) remember { it.copy(seen = it.seen + (key to mine)) }
                }
                continue
            }
            val winner = first.copy(clock = joined(versions))
            val staged = File(KestrelApp.context.cacheDir, "received.sav")
            val target = save(game)
            val now = if (target.isFile) mapOf("sav" to fingerprint(target.inputStream())) else emptyMap()
            if (now != winner.files) {
                // Saved here since this sync looked, or being played then: putting the other one in place would lose it.
                // It is told to the others first, in another round.
                if (now != looked[key]) {
                    if (App.playing?.id != game.id) again = true
                    continue
                }
                winner.files["sav"]?.let { folder.fetch(it, staged) }
                var done = false
                val idle = Session.withSaves(game.id) {
                    // Played in the meantime: what is here now is newer, and is dealt with next time.
                    val latest = if (target.isFile) mapOf("sav" to fingerprint(target.inputStream())) else emptyMap()
                    if (latest != now) return@withSaves
                    if (target.isFile) target.copyTo(File(target.path + ".previous"), overwrite = true)
                    if (winner.files.isEmpty()) target.delete()
                    else {
                        target.parentFile?.mkdirs()
                        staged.copyTo(target, overwrite = true)
                        target.setLastModified(winner.time)
                    }
                    // Where the game was left holds the old save, and continuing there would bring it back.
                    SaveStates.setAside(game.id)
                    done = true
                }
                staged.delete()
                if (!idle || !done) continue
                say("${game.title}: save from ${winner.device}")
            }
            if (memory.seen[key] != Catalog.revision(winner)) remember { it.copy(seen = it.seen + (key to Catalog.revision(winner))) }
        }

        // The other devices' save states, put in place slot by slot.
        for ((key, game) in here) for (slot in stateSlots[key].orEmpty()) {
            val seenAs = Slots.seen(key, slot)
            val versions = heads(key, slot)
            val first = versions.firstOrNull() ?: continue
            val now = runCatching { stateFiles(game, slot) }.getOrNull() ?: continue
            if (versions.any { it.files != first.files }) {
                open += Conflict(key, library.getValue(key).title, versions, slot)
                versions.firstOrNull { it.files == now }?.let(Catalog::revision)?.let { mine ->
                    if (memory.seen[seenAs] != mine) remember { it.copy(seen = it.seen + (seenAs to mine)) }
                }
                continue
            }
            val winner = first.copy(clock = joined(versions))
            if (now != winner.files) {
                if (now != looked["$key/$slot"]) {
                    if (App.playing?.id != game.id) again = true
                    continue
                }
                if (!Slots.valid(slot, winner.files)) continue
                val staged = winner.files.mapValues { (kind, blob) -> File(KestrelApp.context.cacheDir, "received-$slot.$kind").also { folder.fetch(blob, it) } }
                var done = false
                val idle = Session.withSaves(game.id) {
                    if (runCatching { stateFiles(game, slot) }.getOrNull() != now) return@withSaves
                    placeState(game, slot, staged, winner.time)
                    done = true
                }
                staged.values.forEach { it.delete() }
                if (!idle || !done) continue
                say("${game.title}: ${Slots.title(slot).lowercase()} from ${winner.device}")
            }
            if (memory.seen[seenAs] != Catalog.revision(winner)) remember { it.copy(seen = it.seen + (seenAs to Catalog.revision(winner))) }
        }

        // The other devices' console saves, put in every game folder here that keeps them.
        val consoleSlots = LinkedHashSet<Pair<String, String>>(spots.keys)
        for (slots in others.flatMap { listOf(it.catalog.saves, it.held?.saves) } + listOf(own.saves, held)) slots.orEmpty().forEach { (key, all) ->
            if (key == ConsoleSlots.KEY || key in here) all.keys.filter { ConsoleSlots.isSlot(it, key) }.forEach { consoleSlots += key to it }
        }
        (others.flatMap { it.extdata.keys } + ownExtdata.keys).forEach { consoleSlots += ConsoleSlots.KEY to it }
        for (at in consoleSlots) {
            val (key, slot) = at
            val versions = heads(key, slot)
            val first = versions.firstOrNull() ?: continue
            val spot = spots[at]
            val title = if (key == ConsoleSlots.KEY) "Console storage" else library[key]?.title ?: continue
            if (versions.any { it.files != first.files }) {
                open += Conflict(key, title, versions, slot)
                continue
            }
            val winner = first.copy(clock = joined(versions))
            // A save deleted on another device stays here.
            if (winner.files.isEmpty() || !ConsoleSlots.valid(slot, key, winner.files)) continue
            val seenAs = Slots.seen(key, slot)
            val now = if (spot == null) emptyMap() else runCatching { consoleFiles(spot) }.getOrNull() ?: continue
            if (now != winner.files) {
                if (spot != null && now != consoleLooked[at]) {
                    if (spot.places.none { App.playing?.id == it.game.id }) again = true
                    continue
                }
                val rule = ConsoleSlots.rule(slot, key)?.first ?: continue
                val targets = ConsoleSlots.targets(filesRoot, key, slot, spot, games, here[key], N3dsAddOns::titleId, N3dsAddOns::extdataId)
                if (targets.isEmpty()) continue
                val staging = File(KestrelApp.context.cacheDir, "received-console").apply { deleteRecursively(); mkdirs() }
                try {
                    val staged = winner.files.entries.mapIndexed { i, (file, blob) -> file to File(staging, "$i").also { folder.fetch(blob, it) } }.toMap()
                    var all = true
                    for (place in targets) {
                        var done = false
                        val idle = Session.withSaves(place.game.id) {
                            // Played in the meantime: what is there now is newer, and is dealt with next time.
                            val latest = if (place.file.exists()) ConsoleSlots.files(place, rule, ::systemPrint) else emptyMap()
                            if (spot != null && latest != now && latest != winner.files) return@withSaves
                            ConsoleSlots.install(place, rule, staged, winner.time)
                            // As for a battery save: a 3DS game left before this save was made would go on from the old one.
                            if (rule.system == GameSystem.N3ds && File(stateFolder(place.game), "auto-00.state").let { it.isFile && it.lastModified() < winner.time })
                                SaveStates.setAside(place.game.id)
                            done = true
                        }
                        if (!idle || !done) all = false
                    }
                    if (!all) continue
                } catch (error: IOException) {
                    Log.w(TAG, "a console save wasn't put in place: ${error.message}")
                    continue
                } finally {
                    staging.deleteRecursively()
                }
                say("${Slots.title(slot)} from ${winner.device}")
            } else if (spot != null && spot.places.size > 1) {
                // Played on in one game here: the other games' copies of the same save catch up with it.
                val newest = ConsoleSlots.newest(spot)
                val source = if (newest == null) emptyMap() else winner.files.keys.associateWith { if (spot.rule.single) newest.file else File(newest.file, it) }
                for (place in spot.places) {
                    if (place === newest || source.isEmpty()) continue
                    val there = runCatching { ConsoleSlots.files(place, spot.rule, ::systemPrint) }.getOrNull() ?: continue
                    if (there == winner.files) continue
                    runCatching { Session.withSaves(place.game.id) { ConsoleSlots.install(place, spot.rule, source, winner.time) } }
                        .onFailure { Log.w(TAG, "a console save's copy wasn't brought up to date: ${it.message}") }
                }
            }
            if (memory.seen[seenAs] != Catalog.revision(winner)) remember { it.copy(seen = it.seen + (seenAs to Catalog.revision(winner))) }
        }

        // Saves of this device's that nothing names any more.
        fun hashes(saves: Map<String, Map<String, Revision>>?) = saves.orEmpty().values.flatMap { it.values }.flatMap { it.files.values }.map { it.hash }
        fun side(slots: Map<String, Revision>) = hashes(mapOf(ConsoleSlots.KEY to slots))
        val named = (others.flatMap { hashes(it.catalog.saves) + hashes(it.held?.saves) + side(it.extdata) } + hashes(own.saves) + hashes(held) + side(ownExtdata)).toSet()
        (hashes(Catalog.read(before).saves) + hashes(heldBefore) + side(extdataBefore)).filter { it !in named }
            .forEach { hash -> folder.files.filter { it.startsWith("Saves/") && hash in it }.forEach { folder.remove(it) } }

        // And its system files, the same way.
        val used = named + (others.map { it.catalog } + own).flatMap { it.system.values + it.textures.values + it.manuals.values + it.games.values.flatMap { game -> game.files.values } }.map { it.hash }
        extrasBefore.filter { it.hash !in used }
            .forEach { blob -> folder.files.filter { (it.startsWith(Layout.TEXTURES + "/") || it.startsWith(Layout.MANUALS + "/")) && blob.hash in it }.forEach { folder.remove(it) } }
        systemBefore.values.filter { it.hash !in used }
            .forEach { blob -> folder.files.filter { it.startsWith("BIOS/") && blob.hash in it }.forEach { folder.remove(it) } }

        // Play time. Games that aren't here any more keep theirs, for when they come back.
        runCatching {
            val mine = plays.filter { it.device == memory.play }
            val counted = mutableMapOf<String, Played>()
            fun add(key: String, seconds: Double, last: Double?) {
                val so = counted[key]
                val latest = listOfNotNull(so?.last, last).maxOrNull()
                if (seconds > 0 || latest != null) counted[key] = Played(maxOf(so?.seconds ?: 0.0, seconds), latest)
            }
            mine.forEach { file -> file.games.forEach { (key, played) -> add(key, played.seconds, played.last) } }
            val now = here.mapNotNull { (key, game) -> Library.game(game.id)?.let { key to it } }
            for ((key, game) in now) add(key, game.playSeconds.toDouble(), game.lastPlayedAt?.let(Revision::dateOf))
            val file = PlayTimes(memory.play, counted)
            if (counted.isNotEmpty() && (moved || mine.singleOrNull()?.games != file.games)) {
                // The id has to outlast the app before anything goes by it.
                remember { it }
                write(file.name, file.json())
            }
            val rest = plays.filter { it.device != memory.play }.distinctBy { it.device }
            if (rest.isNotEmpty()) {
                val all = now.associate { (key, game) ->
                    val there = rest.mapNotNull { it.games[key] }
                    game.id to Triple(counted[key]?.seconds?.toLong() ?: 0L, there.sumOf { it.seconds }.toLong(),
                        (there.mapNotNull { it.last } + listOfNotNull(counted[key]?.last)).maxOrNull()?.let(PlayTimes::time))
                }
                withContext(Dispatchers.Main) { Library.played(all) }
            }
        }.onFailure { if (it is kotlinx.coroutines.CancellationException) throw it else Log.w(TAG, "play time", it) }

        offers = choose
        picked = picked.intersect(choose.filter { !it.here && it.key !in memory.wants }.map { it.key }.toSet())
        conflicts = open
        note?.let { throw SyncProblem(it) }
    }

    /** Where a system file from another device goes here: under the name this device knows it by. */
    private fun place(path: String): File? {
        val name = if ('/' in path) path else SystemFiles.named(path)?.name ?: path
        return Layout.inside(SystemFiles.folder, name)
    }

    internal fun placed(id: String) = if (Consoles.isFirmware(id)) File(SystemFiles.folder, id).list()?.isNotEmpty() == true else place(id)?.exists() == true

    /** The games that were here once and were removed from the library: a sync doesn't bring them back by itself. */
    fun removedHere(): List<Offer> = offers.filter { it.game != null && !it.here && it.mark in memory.met }

    /** Cloud Sync's "Restore games removed from this device": brings them back, or asks for them. How many. */
    fun restoreRemoved(): Int {
        val gone = removedHere()
        if (gone.isNotEmpty()) receive(gone)
        return gone.size
    }

    /** Brings what the player chose to this device, or asks for what hasn't been sent yet. Nothing already here is replaced. */
    override fun receive(chosen: List<Offer>) {
        val (wanted, later) = chosen.filter { !it.here }.partition { it.ready }
        if (later.isNotEmpty()) {
            val keys = later.map { it.key }.toSet()
            remember { it.copy(wants = it.wants + keys) }
            picked = picked - keys
        }
        KestrelApp.scope.launch {
            val failed = mutableListOf<String>()
            val left = mutableSetOf<String>()
            val done = mutableListOf<String>()
            one.withLock {
                val folder = withContext(Dispatchers.IO) { Folder(store()) }
                wanted.forEachIndexed { index, offer ->
                    say("Adding ${offer.title}" + if (wanted.size > 1) " (${index + 1} of ${wanted.size})" else "")
                    try {
                        put(folder::fetch, offer)
                        picked = picked - offer.key
                        done += offer.title
                    } catch (error: SyncProblem) {
                        Log.w(TAG, "${offer.title}: ${error.message}")
                        failed += "${offer.title}: ${error.message}"
                        left += offer.key
                    } catch (error: Exception) {
                        Log.w(TAG, "receive", error)
                        failed += "${offer.title} couldn't be added. Sync again from the iPhone, then try once more."
                        left += offer.key
                    }
                }
                // What failed stays marked, and isn't tried again by itself.
                if (left.isNotEmpty()) { remember { it.copy(wants = it.wants - left) }; picked = picked + left }
                say(null)
                SystemFiles.arrived()
            }
            when {
                failed.size == 1 -> App.notice = failed.first()
                failed.isNotEmpty() -> App.notice = "${failed.size} couldn't be added and are still marked. ${failed.first()}"
                later.isNotEmpty() -> App.notice = (if (done.isEmpty()) "" else "${done.size} added. ") +
                    "${if (later.size == 1) later.first().title else "${later.size} more"} will be added after ${later.map { it.from }.distinct().joinToString(" and ")} syncs."
                done.size == 1 -> App.notice = "${done.first()} added."
                done.isNotEmpty() -> App.notice = "${done.size} added."
            }
            // Their saves come with them.
            sync()
        }
    }

    /** Puts something that came another way in its place here. `fetch` gives a file, whole and read through. */
    internal suspend fun add(offer: Offer, fetch: (Blob, File) -> Unit) = one.withLock { put(fetch, offer) }

    private suspend fun put(fetch: (Blob, File) -> Unit, offer: Offer) {
        if (offer.game == null) withContext(Dispatchers.IO) { install(fetch, offer) }
        else if (offer.playable) addGame(fetch, offer, offer.game)
        else withContext(Dispatchers.IO) { keep(fetch, offer, offer.game) }
        remember { it.copy(wants = it.wants - offer.key, met = it.met + offer.mark) }
    }

    /** Which of these games are in the library here. One that would have to be downloaded to be looked at isn't. */
    internal fun mine(all: Map<String, SharedGame>): Map<String, Game> {
        val sizes = all.values.filter { it.files.size == 1 && it.copy == null }.map { it.system to it.files.values.first().size }.toSet()
        val here = linkedMapOf<String, Game>()
        for (game in Library.games) {
            if ((game.system.id to game.size) !in sizes || (!game.isCopy && Library.isCloud(android.net.Uri.parse(game.uri)))) continue
            val blob = runCatching { print(game) }.getOrNull() ?: continue
            keyOf(game.system.id, blob.hash).let { if (it in all) here.putIfAbsent(it, game) }
        }
        return here
    }

    /** A game here under another file has this one's name: it isn't added by itself, only when the player asks for it. */
    private fun alreadyHere(offer: Offer): Boolean {
        val game = offer.game ?: return false
        val name = game.launch.substringAfterLast('/')
        return SameGame.Index(Library.games).find(Game(offer.key, game.title, offer.console ?: return false, "", fileName = name)) != null
    }

    private suspend fun addGame(fetch: (Blob, File) -> Unit, offer: Offer, game: SharedGame) {
        val blob = offer.files.values.first()
        val target = withContext(Dispatchers.IO) {
            val plain = File(receiving(), Layout.received(game))
            // Two different games can have the same file name.
            val file = if (plain.exists() && fingerprint(plain.inputStream()) != blob) File(plain.parentFile, "${blob.hash.take(8)} ${plain.name}") else plain
            if (!file.exists()) fetch(blob, file)
            file
        }
        val added = Library.addReceived(target, game.launch.substringAfterLast('/'), game.title, offer.console!!)
        // Read through on its way here, so it needn't be again.
        remember { it.copy(prints = it.prints + (added to Print(blob.size, blob.hash))) }
    }

    private fun damaged() = SyncProblem("The list from the iPhone has a file name that can't be used here.")

    /** All of a set, or none of it: it is put together beside its place and then moved there. */
    private fun together(fetch: (Blob, File) -> Unit, files: Map<String, Blob>, target: File) {
        target.parentFile?.mkdirs()
        if (files.values.sumOf { it.size } > (target.parentFile ?: storage).usableSpace - (200L shl 20)) throw SyncProblem("There isn't enough space on this device.")
        val staging = File(target.path + ".part")
        staging.deleteRecursively()
        try {
            files.forEach { (path, blob) -> fetch(blob, Layout.inside(staging, path) ?: throw damaged()) }
            target.parentFile?.mkdirs()
            target.deleteRecursively()
            if (!staging.renameTo(target)) throw IOException("can't write $target")
        } finally {
            staging.deleteRecursively()
        }
    }

    private fun install(fetch: (Blob, File) -> Unit, offer: Offer) {
        val id = offer.key.removePrefix(FILE)
        if (placed(id)) return
        if (Consoles.isFirmware(id)) together(fetch, offer.files.mapKeys { it.key.removePrefix("$id/") }, File(SystemFiles.folder, id))
        else fetch(offer.files.values.first(), place(id) ?: throw damaged())
        val new = offer.files.keys.filter { '/' in it || SystemFiles.named(it) == null }
        if (new.isNotEmpty()) remember { it.copy(files = it.files + new) }
    }

    private fun keep(fetch: (Blob, File) -> Unit, offer: Offer, game: SharedGame) {
        val place = Layout.kept(game, offer.key)
        together(fetch, offer.files, Layout.inside(receiving(), place) ?: throw damaged())
        remember { it.copy(kept = it.kept.filter { old -> old.key != offer.key } + Kept(offer.key, game.system, game.title, game.launch, place, offer.files.size)) }
    }

    /** Games kept for a later version join the library once this one plays their console. */
    private fun adopt() {
        val ready = memory.kept.filter { GameSystem.of(it.system) != null && it.files == 1 }
        if (ready.isEmpty()) return
        ready.forEach { game ->
            val file = receivedFile("${game.folder}/${game.launch}")?.takeIf { it.isFile } ?: return@forEach
            Library.addReceived(file, game.launch.substringAfterLast('/'), game.title, GameSystem.of(game.system)!!)
        }
        remember { it.copy(kept = it.kept - ready.toSet()) }
    }

    companion object {
        const val FILE = "file:"
        private const val TAG = "kestrel-wifi"
        private const val BATTERY = "battery"
        private const val ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
        /** Files bigger than this show how far they have got. */
        private const val SHOWN = 4L shl 20
    }
}

/**
 * Games and in-game saves, shared with the player's iPhone over their own Wi-Fi. This device keeps the folder and the phone
 * comes to it, as it does to Kestrel Lab on a PC. Games are sent only when chosen here; saves follow by themselves for every
 * game both devices have.
 */
object Share : Syncer("share.json") {
    const val FILE = Syncer.FILE

    /** Whatever starts a sync here starts one with the other folder too. */
    override fun sync(choice: Pair<Conflict, Revision>?) {
        super.sync(choice)
        if (choice == null) Cloud.sync()
    }

    override fun foreground() {
        super.foreground()
        Cloud.foreground()
    }
}
