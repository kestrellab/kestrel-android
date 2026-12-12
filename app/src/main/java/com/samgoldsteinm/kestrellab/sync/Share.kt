package com.samgoldsteinm.kestrellab.sync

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

/** A paired iPhone, and the key its requests are signed with. */
@Serializable
data class Phone(val id: String, val name: String, val key: String)

/** A save changed on two devices without either knowing of the other: the player says which to keep. */
class Conflict(val game: String, val title: String, val versions: List<Revision>)

/** A game another device has put in the folder, or one of the player's system files from it. */
class Offer(val key: String, val system: String, val title: String, val files: Map<String, Blob>, val game: SharedGame?, val here: Boolean) {
    val size = files.values.sumOf { it.size }
    val console = GameSystem.of(system)
    /** One file, for a console this version plays. Any other game is kept until a version can. */
    val playable get() = game != null && console != null && files.size == 1
}

/** A game brought here before this version can play it. */
@Serializable
data class Kept(val key: String, val system: String, val title: String, val launch: String, val folder: String, val files: Int)

/** One of the player's system files on this device, or a set of them that only works whole. */
class Held(val id: String, val paths: List<String>, val size: Long) {
    val system = Consoles.of(id)
    val title = Consoles.title(id)
}

/**
 * Games and in-game saves, shared with the player's iPhone over their own Wi-Fi. This device keeps the folder and the phone
 * comes to it, as it does to Kestrel Lab on a PC. Games are sent only when chosen here; saves follow by themselves for every
 * game both devices have. Save states stay where they are: they belong to one build of one emulator.
 */
object Share {
    @Serializable
    private data class Print(val size: Long, val hash: String)

    /** What this device remembers. Kept out of backups: the keys are secret, and two devices must not share one identity. */
    @Serializable
    private data class Memory(
        val on: Boolean = false,
        val id: String = UUID.randomUUID().toString().uppercase(),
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
    )

    private val json = Json { ignoreUnknownKeys = true }
    private val file get() = File(KestrelApp.context.noBackupFilesDir, "share.json")
    private val storage get() = KestrelApp.context.getExternalFilesDir(null) ?: KestrelApp.context.filesDir
    private val root get() = File(storage, "Wi-Fi Sync/Kestrel Lab Sync")
    /** Games received from another device. They are the app's own copies, unlike every other game in the library. */
    val received get() = File(storage, "Games")

    private var memory by mutableStateOf(read())
    private var server: WifiServer? = null
    private var foreground = false
    private val one = Mutex()
    private var again = false

    val on get() = memory.on
    val phones get() = memory.phones
    val sending get() = memory.sending
    val sendingFiles get() = memory.sendingFiles
    val kept get() = memory.kept
    /** What the player has marked to bring here. It stays marked from one console's page to the next. */
    var picked by mutableStateOf<Set<String>>(emptySet())
        private set
    /** What this device has room for. */
    fun room(): Long = storage.usableSpace

    fun pick(offers: Collection<Offer>, on: Boolean) {
        val keys = offers.filter { !it.here }.map { it.key }.toSet()
        picked = if (on) picked + keys else picked - keys
    }

    /** The player's system files on this device. */
    fun held(): List<Held> = (SystemFiles.all.map { it.name }.filter(SystemFiles::has) + memory.files.filter { File(SystemFiles.folder, it).isFile }).distinct()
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
                    memory.kept.firstOrNull { it.key == key }?.let { Layout.inside(received, it.folder)?.deleteRecursively() }
                    memory.files.filter { FILE + Consoles.group(it) == key }.forEach { Layout.inside(SystemFiles.folder, it)?.delete() }
                    // The firmware's empty folders would pass for firmware.
                    if (key == FILE + Consoles.FIRMWARE) File(SystemFiles.folder, Consoles.FIRMWARE).deleteRecursively()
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
    var status by mutableStateOf<String?>(null)
        private set
    private var statusAt = 0L
    var problem by mutableStateOf<String?>(null)
        private set
    var offers by mutableStateOf<List<Offer>>(emptyList())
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

    fun foreground() { foreground = true; if (on) { start(); sync() } }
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
    }

    /** The phone can't connect any more. Games and saves already here stay. */
    fun forget(phone: Phone) {
        remember { memory -> memory.copy(phones = memory.phones.filter { it.id != phone.id }, lists = memory.lists - phone.id) }
        KestrelApp.scope.launch {
            // Another iPhone stops syncing when a list it has seen disappears, so then the list stays.
            if (phones.isEmpty()) one.withLock { withContext(Dispatchers.IO) { File(root, "Devices").listFiles { it -> it.name.endsWith("[${phone.id}]") }?.forEach { it.deleteRecursively() } } }
            sync()
        }
    }

    /** Frees the space the shared copies take. Phones have to be paired again: theirs would look for files that are gone. */
    fun empty() {
        KestrelApp.scope.launch {
            one.withLock {
                withContext(Dispatchers.IO) { root.deleteRecursively(); root.mkdirs() }
                remember { Memory(on = it.on, prints = it.prints, files = it.files, kept = it.kept) }
                offers = emptyList()
                picked = emptySet()
                conflicts = emptyList()
            }
            App.notice = "The shared copies are gone. Your games and saves are still here."
        }
    }

    fun space(): Long = root.walkTopDown().filter { it.isFile }.sumOf { it.length() }

    fun heard(phone: Phone, text: String) = say(if (text.isBlank()) null else "${phone.name}: $text")

    /** A phone took a device's list out on purpose. */
    fun listRemoved(writer: String) = remember { it.copy(lists = it.lists - writer) }

    fun phoneSynced(phone: Phone) {
        say(null)
        App.notice = "${phone.name} synced."
        sync()
    }

    private fun say(text: String?) {
        status = text
        val at = System.nanoTime()
        statusAt = at
        // A phone that goes away says nothing: its last words are taken down.
        if (text != null) KestrelApp.scope.launch {
            kotlinx.coroutines.delay(30_000)
            if (statusAt == at) status = null
        }
    }

    // ---- One pass over the folder ---------------------------------------------------------------------------------

    fun send(games: Collection<Game>, on: Boolean) {
        val ids = games.map { it.id }.toSet()
        remember { it.copy(sending = if (on) it.sending + ids else it.sending - ids) }
        sync()
    }

    fun choose(conflict: Conflict, version: Revision) = sync(conflict to version)

    fun sync(choice: Pair<Conflict, Revision>? = null) {
        if (!on) return
        KestrelApp.scope.launch {
            // Asked for while one is running: that one goes round again, once.
            if (choice == null && one.isLocked) { again = true; return@launch }
            one.withLock {
                var picked = choice
                adopt()
                do {
                    again = false
                    problem = try {
                        pass(picked)
                        null
                    } catch (error: SyncProblem) {
                        error.message
                    } catch (error: Exception) {
                        Log.w(TAG, "sync", error)
                        "Sharing stopped part of the way. It carries on the next time either device syncs."
                    }
                    picked = null
                } while (again)
                say(null)
            }
        }
    }

    private class Folder(val root: File) {
        val files = root.walkTopDown().onEnter { it == root || !it.name.startsWith(".") }.filter { it.isFile && !it.name.startsWith(".") }
            .map { it.relativeTo(root).path }.toMutableSet()

        private val byHash = HashMap<String, MutableSet<String>>()
        init { files.forEach(::note) }

        private fun note(path: String) {
            val whole = base(path)
            Layout.hashIn(whole.substringAfterLast('/'))?.let { byHash.getOrPut(it) { sortedSetOf() } += whole }
        }

        private fun base(path: String) = path.replace(Regex("""\.part-\d+$"""), "")

        /** A file by what is in it, once all its pieces are there. */
        fun find(blob: Blob): List<File>? = byHash[blob.hash]?.map { path -> pieces(path, blob) }
            ?.firstOrNull { pieces -> pieces.all { it in files } }?.map { File(root, it) }

        fun pieces(path: String, blob: Blob) = if (blob.parts == 1) listOf(path) else List(blob.parts) { "$path.part-$it" }

        /** Copies something in, checked on the way, under a hidden name until it is whole. */
        fun put(path: String, blob: Blob, open: () -> InputStream) {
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

        /** Copies something out, checked against its name before it takes its place. */
        fun fetch(blob: Blob, target: File) {
            val pieces = find(blob) ?: throw SyncProblem("Some files haven't arrived yet. Sync again from the iPhone.")
            if (blob.size > root.usableSpace - (200L shl 20)) throw SyncProblem("There isn't enough space on this device for that game.")
            target.parentFile?.mkdirs()
            val part = File(target.path + ".part")
            try {
                part.outputStream().use { out -> pieces.forEach { piece -> piece.inputStream().use { it.copyTo(out, 1 shl 18) } } }
                if (fingerprint(part.inputStream()) != blob) throw SyncProblem("A file arrived damaged. The copy here was kept. Sync again from the iPhone.")
                if (!part.renameTo(target)) throw IOException("can't write $target")
            } finally {
                part.delete()
            }
        }
    }

    private fun print(game: Game): Blob {
        memory.prints[game.id]?.let { if (it.size == game.size) return Blob(it.hash, it.size) }
        say("Checking ${game.title}")
        val blob = fingerprint(Library.stream(game))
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

    private fun save(game: Game) = File(KestrelApp.context.filesDir, "Saves/${game.id}.sav")
    private fun keyOf(system: String, hash: String) = SharedGame("", system, "game", mapOf("game" to Blob(hash, 0)), null).key

    private suspend fun pass(choice: Pair<Conflict, Revision>?) = withContext(Dispatchers.IO) {
        val me = memory.id
        val name = deviceName
        root.mkdirs()
        val folder = Folder(root)
        val others = mutableListOf<Catalog>()
        var own = Catalog(me)
        var note: String? = null
        folder.files.filter { it.startsWith("Devices/") && it.endsWith("/catalog.json") }.sorted().forEach { path ->
            val id = path.substringAfterLast(" [", "").substringBefore(']')
            try {
                val catalog = Catalog.read(File(root, path).readText())
                if (catalog.writer != id) throw SyncProblem("A list from one of your devices is damaged. Sync again from that device.")
                if (id == me) { if (catalog.generation >= own.generation) own = catalog } else others += catalog
            } catch (problem: SyncProblem) {
                throw problem
            } catch (error: Exception) {
                // Without every list an old save looks like the newest, and a file another device needs looks unused.
                Log.w(TAG, path, error)
                throw SyncProblem("The list from one of your devices couldn't be read. Sync again from that device.")
            }
        }
        for (phone in phones) {
            val last = memory.lists[phone.id] ?: continue
            val now = others.filter { it.writer == phone.id }.maxOfOrNull { it.generation }
            if (now == null || now < last) throw SyncProblem("The latest list from ${phone.name} isn't here. Sync again from it, or forget it here and pair it again.")
        }
        val lists = others.groupBy { it.writer }.mapValues { (_, all) -> all.maxOf { it.generation } }
        if (lists != memory.lists) remember { it.copy(lists = lists) }
        val before = own.json()
        val library = sortedMapOf<String, SharedGame>()
        (others + own).forEach { catalog -> catalog.games.forEach { (key, game) -> library.putIfAbsent(key, game) } }
        val games = Library.games

        // The games chosen to be sent.
        val sent = mutableSetOf<String>()
        for (game in games.filter { it.id in memory.sending }) {
            val blob = runCatching { print(game) }.getOrElse { note = "${game.title} couldn't be opened to be sent."; null } ?: continue
            val key = keyOf(game.system.id, blob.hash)
            val file = game.fileName.map { if (it in "/\\" || it.isISOControl()) ' ' else it }.joinToString("").trimStart('.', ' ').takeIf { it.isNotEmpty() && it.toByteArray().size <= 255 } ?: "game.${game.extension}"
            val entry = library[key] ?: SharedGame(game.title.ifBlank { "Untitled" }, game.system.id, file, mapOf(file to blob), null)
            if (entry.files.size != 1) continue
            if (folder.find(blob) == null) {
                say("Getting ${game.title} ready to send")
                try {
                    folder.put(Layout.game(entry, entry.files.keys.first(), blob.hash), blob) { Library.stream(game) }
                } catch (error: SyncProblem) {
                    // The file may have changed since it was checked: it is looked at afresh next time.
                    remember { it.copy(prints = it.prints - game.id) }
                    note = error.message
                    continue
                }
            }
            sent += key
            if (key !in library) { own.games[key] = entry; library[key] = entry }
        }
        // And the ones no longer chosen, unless another device has them too.
        for ((key, game) in own.games.toMap()) if (key !in sent && others.none { key in it.games }) {
            own.games -= key
            own.saves -= key
            library -= key
            game.files.values.forEach { blob -> folder.find(blob)?.forEach { it.delete() } }
        }

        // The player's own system files, the ones chosen to be sent.
        val listed = own.system.toMap()
        own.system.clear()
        if (memory.sendingFiles.isNotEmpty()) for (path in held().filter { it.id in memory.sendingFiles }.flatMap { it.paths }) {
            val local = File(SystemFiles.folder, path)
            try {
                val blob = systemPrint(local)
                if (folder.find(blob) == null) folder.put(Layout.system(path, blob.hash), blob) { local.inputStream() }
                own.system[path] = blob
            } catch (error: SyncProblem) {
                note = error.message
                systemPrints.remove(local.path)
                listed[path]?.let { own.system[path] = it }
            }
        }

        // Which of the games here the folder knows, by what is in them. Only a size that matches is worth reading through.
        val sizes = library.values.filter { it.files.size == 1 && it.copy == null }.map { it.system to it.files.values.first().size }.toSet()
        val here = linkedMapOf<String, Game>()
        for (game in games) {
            if ((game.system.id to game.size) !in sizes) continue
            val blob = runCatching { print(game) }.getOrNull() ?: continue
            val key = keyOf(game.system.id, blob.hash)
            if (key in library) here.putIfAbsent(key, game)
        }

        fun heads(key: String): List<Revision> {
            val all = (others + own).mapNotNull { it.saves[key]?.get(BATTERY) }
            return all.filter { one -> all.none { it.id != one.id && it.includes(one) && !one.includes(it) } }.sortedBy { it.id }
        }
        fun joined(versions: List<Revision>) = versions.flatMap { it.clock.entries }.groupBy({ it.key }, { it.value }).mapValues { it.value.max() }
        fun record(key: String, files: Map<String, Blob>, date: Double, parents: List<Revision>) {
            val clock = joined(parents).toMutableMap()
            clock[me] = maxOf(clock[me] ?: 0, own.saves[key]?.get(BATTERY)?.clock?.get(me) ?: 0) + 1
            own.games[key] = library.getValue(key)
            own.saves.getOrPut(key) { sortedMapOf() }[BATTERY] = Revision(UUID.randomUUID().toString().uppercase(), me, name, clock, date, files)
        }

        // What changed here since the last time. A save that is missing here is never taken for one the player deleted.
        for ((key, game) in here) {
            if (App.playing?.id == game.id) continue
            val local = save(game).takeIf { it.isFile && it.length() > 0 }
            if (local != null) {
                val data = local.readBytes()
                val files = mapOf("sav" to fingerprint(data.inputStream()))
                val blob = files.getValue("sav")
                val basis = memory.seen[key]?.let(Catalog::revision)
                val published = own.saves[key]?.get(BATTERY)
                val told = published?.files == files && !(basis != null && basis.includes(published))
                // The version last put in place here is in nobody's list any more: it is listed again, or an older one would win.
                val lost = basis != null && heads(key).none { it.includes(basis) }
                if ((basis?.files != files || lost) && !told && heads(key).none { it.files == files }) {
                    if (folder.find(blob) == null) folder.put(Layout.save(library.getValue(key), name, local.lastModified(), blob.hash), blob) { data.inputStream() }
                    record(key, files, Revision.dateOf(local.lastModified()), listOfNotNull(basis))
                }
            }
            if (choice != null && choice.first.game == key) {
                val now = heads(key)
                if (now.map { it.id } == choice.first.versions.map { it.id }) now.firstOrNull { it.id == choice.second.id }?.let { record(key, it.files, it.date, now) }
            }
        }

        val path = Layout.catalog(name, me)
        if (own.json() != before || path !in folder.files) {
            own.generation++
            val staged = File(root, ".upload-" + UUID.randomUUID())
            staged.writeText(own.json())
            val target = File(root, path).also { it.parentFile?.mkdirs() }
            if (!staged.renameTo(target)) throw IOException("can't write the list")
            // This device was renamed: the list under its old name goes.
            File(root, "Devices").listFiles { it -> it.name.endsWith("[$me]") && it.name != target.parentFile?.name }?.forEach { it.deleteRecursively() }
        }

        // What changed on the other devices.
        val open = mutableListOf<Conflict>()
        for ((key, game) in here) {
            val versions = heads(key)
            val first = versions.firstOrNull() ?: continue
            if (versions.any { it.files != first.files }) {
                open += Conflict(key, library.getValue(key).title, versions)
                // Playing on from here builds on the version that is here, and isn't one more to choose from.
                val local = save(game).takeIf { it.isFile }?.let { mapOf("sav" to fingerprint(it.inputStream())) }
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

        // Saves of this device's that nothing names any more.
        val named = (others + own).flatMap { it.saves.values }.flatMap { it.values }.flatMap { it.files.values }.map { it.hash }.toSet()
        Catalog.read(before).saves.values.flatMap { it.values }.filter { it.writer == me }.flatMap { it.files.values }.filter { it.hash !in named }
            .forEach { blob -> folder.files.filter { it.startsWith("Saves/") && blob.hash in it }.forEach { File(root, it).delete() } }

        // And its system files, the same way.
        val used = named + (others + own).flatMap { it.system.values + it.games.values.flatMap { game -> game.files.values } }.map { it.hash }
        listed.values.filter { it.hash !in used }
            .forEach { blob -> folder.files.filter { it.startsWith("BIOS/") && blob.hash in it }.forEach { File(root, it).delete() } }

        val kept = memory.kept.map { it.key }.toSet()
        val theirs = others.flatMap { it.games.entries }.distinctBy { it.key }
            .map { (key, game) -> Offer(key, game.system, game.title, game.files, game, key in here || key in kept) }
        // A set of files is taken from one device whole: two versions of it would not work together.
        val files = others.sortedBy { it.writer }.flatMap { it.system.entries.groupBy { entry -> Consoles.group(entry.key) }.entries }.distinctBy { it.key }
            .map { (id, all) -> Offer(FILE + id, Consoles.of(id), Consoles.title(id), all.associate { it.key to it.value }, null, placed(id)) }
        offers = (files + theirs).filter { it.files.isNotEmpty() && (it.here || it.files.values.all { blob -> folder.find(blob) != null }) }.sortedBy { it.title.lowercase() }
        picked = picked.intersect(offers.filter { !it.here }.map { it.key }.toSet())
        conflicts = open
        note?.let { throw SyncProblem(it) }
    }

    /** Where a system file from another device goes here: under the name this device knows it by. */
    private fun place(path: String): File? {
        val name = if ('/' in path) path else SystemFiles.named(path)?.name ?: path
        return Layout.inside(SystemFiles.folder, name)
    }

    private fun placed(id: String) = if (id == Consoles.FIRMWARE) File(SystemFiles.folder, id).list()?.isNotEmpty() == true else place(id)?.exists() == true

    /** Brings what the player chose to this device. Nothing already here is replaced. */
    fun receive(wanted: List<Offer>) {
        KestrelApp.scope.launch {
            val failed = mutableListOf<String>()
            val done = mutableListOf<String>()
            one.withLock {
                val folder = withContext(Dispatchers.IO) { Folder(root) }
                wanted.filter { !it.here }.forEachIndexed { index, offer ->
                    say("Adding ${offer.title}" + if (wanted.size > 1) " (${index + 1} of ${wanted.size})" else "")
                    try {
                        if (offer.game == null) withContext(Dispatchers.IO) { install(folder, offer) }
                        else if (offer.playable) addGame(folder, offer, offer.game)
                        else withContext(Dispatchers.IO) { keep(folder, offer, offer.game) }
                        picked = picked - offer.key
                        done += offer.title
                    } catch (error: SyncProblem) {
                        failed += "${offer.title}: ${error.message}"
                    } catch (error: Exception) {
                        Log.w(TAG, "receive", error)
                        failed += "${offer.title} couldn't be added. Sync again from the iPhone, then try once more."
                    }
                }
                say(null)
                SystemFiles.arrived()
            }
            // What failed stays marked.
            when {
                failed.size == 1 -> App.notice = failed.first()
                failed.isNotEmpty() -> App.notice = "${failed.size} couldn't be added and are still marked. ${failed.first()}"
                done.size == 1 -> App.notice = "${done.first()} added."
                done.isNotEmpty() -> App.notice = "${done.size} added."
            }
            // Their saves come with them.
            sync()
        }
    }

    private suspend fun addGame(folder: Folder, offer: Offer, game: SharedGame) {
        val blob = offer.files.values.first()
        val target = withContext(Dispatchers.IO) {
            val plain = File(received, Layout.received(game))
            // Two different games can have the same file name.
            val file = if (plain.exists() && fingerprint(plain.inputStream()) != blob) File(plain.parentFile, "${blob.hash.take(8)} ${plain.name}") else plain
            if (!file.exists()) folder.fetch(blob, file)
            file
        }
        Library.addReceived(target, game.launch.substringAfterLast('/'), game.title, offer.console!!)
    }

    private fun damaged() = SyncProblem("The list from the iPhone has a file name that can't be used here.")

    /** All of a set, or none of it: it is put together beside its place and then moved there. */
    private fun whole(folder: Folder, files: Map<String, Blob>, target: File) {
        if (files.values.sumOf { it.size } > room() - (200L shl 20)) throw SyncProblem("There isn't enough space on this device.")
        val staging = File(target.path + ".part")
        staging.deleteRecursively()
        try {
            files.forEach { (path, blob) -> folder.fetch(blob, Layout.inside(staging, path) ?: throw damaged()) }
            target.parentFile?.mkdirs()
            target.deleteRecursively()
            if (!staging.renameTo(target)) throw IOException("can't write $target")
        } finally {
            staging.deleteRecursively()
        }
    }

    private fun install(folder: Folder, offer: Offer) {
        val id = offer.key.removePrefix(FILE)
        if (placed(id)) return
        if (id == Consoles.FIRMWARE) whole(folder, offer.files.mapKeys { it.key.removePrefix("$id/") }, File(SystemFiles.folder, id))
        else folder.fetch(offer.files.values.first(), place(id) ?: throw damaged())
        val new = offer.files.keys.filter { '/' in it || SystemFiles.named(it) == null }
        if (new.isNotEmpty()) remember { it.copy(files = it.files + new) }
    }

    private fun keep(folder: Folder, offer: Offer, game: SharedGame) {
        val place = Layout.kept(game, offer.key)
        whole(folder, offer.files, Layout.inside(received, place) ?: throw damaged())
        remember { it.copy(kept = it.kept.filter { old -> old.key != offer.key } + Kept(offer.key, game.system, game.title, game.launch, place, offer.files.size)) }
    }

    /** Games kept for a later version join the library once this one plays their console. */
    private fun adopt() {
        val ready = memory.kept.filter { GameSystem.of(it.system) != null && it.files == 1 }
        if (ready.isEmpty()) return
        ready.forEach { game ->
            val file = Layout.inside(received, "${game.folder}/${game.launch}")?.takeIf { it.isFile } ?: return@forEach
            Library.addReceived(file, game.launch.substringAfterLast('/'), game.title, GameSystem.of(game.system)!!)
        }
        remember { it.copy(kept = it.kept - ready.toSet()) }
    }

    const val FILE = "file:"
    private const val TAG = "kestrel-wifi"
    private const val BATTERY = "battery"
    private const val ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
}
