package com.samgoldsteinm.kestrellab.sync

import com.samgoldsteinm.kestrellab.Prefs
import com.samgoldsteinm.kestrellab.library.Manuals
import com.samgoldsteinm.kestrellab.emulation.TexturePacks
import android.content.Intent
import android.text.format.Formatter
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.samgoldsteinm.kestrellab.App
import com.samgoldsteinm.kestrellab.KestrelApp
import com.samgoldsteinm.kestrellab.emulation.SaveStates
import com.samgoldsteinm.kestrellab.emulation.Session
import com.samgoldsteinm.kestrellab.library.Game
import com.samgoldsteinm.kestrellab.library.Library
import com.samgoldsteinm.kestrellab.library.Places
import com.samgoldsteinm.kestrellab.library.Storage
import com.samgoldsteinm.kestrellab.library.SystemFiles
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Where the pages for choosing get what there is to choose from: the iPhone on this Wi-Fi, or Google Drive. */
interface Source {
    val offers: List<Offer>
    val picked: Set<String>
    /** Chosen, and not here yet. */
    val wants: Set<String>
    val status: String?
    fun pick(offers: Collection<Offer>, on: Boolean)
    fun receive(chosen: List<Offer>)
    fun unwant(key: String)
    fun waiting(offer: Offer): String
    /** What the page says while there is nothing to choose. */
    val nothing: String
}

/**
 * The games, system files and in-game saves the player's iPhone has synced to Google Drive, brought to this device. It only
 * reads: nothing in Drive is changed, and nothing already here is replaced. A download goes on where it stopped.
 */
object Drive : Source {
    @Serializable
    private data class Memory(
        val account: String? = null,
        /** Chosen and still to come. */
        val queue: Set<String> = emptySet(),
        /** Saves that were put here once. One the player deletes doesn't come back by itself. */
        val saves: Set<String> = emptySet(),
        /** BIOS and firmware the player took back from the queue: the rest come by themselves. */
        val declined: Set<String> = emptySet(),
    )

    private class Device(val name: String, val catalog: Catalog, val held: Catalog?)

    private val json = Json { ignoreUnknownKeys = true }
    private val file get() = File(KestrelApp.context.noBackupFilesDir, "drive.json")
    /**
     * Where downloads are put together: beside where games go (Settings, Storage), so a finished game is only renamed into
     * place. A game waits for a chosen card that is missing; saves and system files, which stay on this device, don't.
     */
    private fun staging(game: Boolean): File = File(Storage.gamesRoot() ?: if (game) throw SyncProblem(Storage.missingWords) else Storage.primary, Places.DRIVE)
    /** Every volume's, for what is left over. */
    private fun stagings(): List<File> = Storage.allRoots().map { File(it, Places.DRIVE) }
    private var memory by mutableStateOf(runCatching { json.decodeFromString<Memory>(file.readText()) }.getOrElse { Memory() })

    @Synchronized
    private fun remember(edit: (Memory) -> Memory) {
        memory = edit(memory)
        val part = File(file.path + ".part")
        part.writeText(json.encodeToString(Memory.serializer(), memory))
        part.renameTo(file)
    }

    val account get() = memory.account
    override val wants get() = memory.queue
    override var offers by mutableStateOf<List<Offer>>(emptyList())
        private set
    override var picked by mutableStateOf<Set<String>>(emptySet())
        private set
    override var status by mutableStateOf<String?>(null)
        private set
    var problem by mutableStateOf<String?>(null)
        private set
    /** Google's own question, for the page to open. */
    var question by mutableStateOf<Intent?>(null)
        private set
    /** How many files there are while no list of them has come. */
    private var early by mutableStateOf(0)
    private var fetching by mutableStateOf<String?>(null)

    override val nothing get() = when {
        status != null -> "Looking in Google Drive."
        early > 0 -> "Your iPhone has sent $early files so far. Its games show up here once it has sent a list of them, at the latest when its sync is done. Look again in a while."
        else -> "Nothing yet. Sync to Google Drive on the iPhone, and what it has shows up here once that is done."
    }
    override fun waiting(offer: Offer) = if (offer.key == fetching) "Downloading" else "Waiting its turn"

    private var devices = emptyList<Device>()
    /** The files by what is in them: each place that has one, with its pieces by number, or -1 for a file in one piece. */
    private var files = emptyMap<String, List<Map<Int, Google.Item>>>()
    private var here = emptyMap<String, Game>()
    private val part = Regex("""\.part-(\d+)$""")
    private val list = Regex("""^Devices/(.+) \[([^\[\]]+)]/catalog\.json$""")

    // ---- For the player -------------------------------------------------------------------------------------------

    fun connect(name: String) {
        remember { Memory(account = name, saves = it.saves, declined = it.declined) }
        Google.forget()
        run()
    }

    fun disconnect() {
        job?.cancel()
        remember { Memory(saves = it.saves, declined = it.declined) }
        Google.forget()
        devices = emptyList()
        files = emptyMap()
        here = emptyMap()
        offers = emptyList()
        picked = emptySet()
        early = 0
        problem = null
        question = null
        KestrelApp.scope.launch(Dispatchers.IO) { stagings().forEach { it.deleteRecursively() } }
    }

    /** The question was answered, with yes or no. */
    fun answered(yes: Boolean) {
        question = null
        if (yes) run() else problem = "Google needs your permission before Kestrel Lab can see its sync folder. Look again to be asked once more."
    }

    override fun pick(offers: Collection<Offer>, on: Boolean) {
        val keys = offers.filter { !it.here && it.key !in wants }.map { it.key }.toSet()
        picked = if (on) picked + keys else picked - keys
    }

    override fun receive(chosen: List<Offer>) {
        val keys = chosen.filter { !it.here }.map { it.key }.toSet()
        remember { it.copy(queue = it.queue + keys, declined = it.declined - keys) }
        picked = picked - keys
        // One under way takes these in turn.
        if (fetching == null) run()
    }

    override fun unwant(key: String) = remember { it.copy(queue = it.queue - key, declined = if (key.startsWith(Share.FILE)) it.declined + key else it.declined) }

    /** Back on the screen: what was chosen goes on coming. */
    fun foreground() { if (account != null && memory.queue.isNotEmpty() && question == null && job?.isActive != true) run() }

    /** Something came to this device, or left it, in another way. */
    fun recount() {
        if (account == null || devices.isEmpty() || job?.isActive == true) return
        KestrelApp.scope.launch { count() }
    }

    // ---- The work -------------------------------------------------------------------------------------------------

    private var job: Job? = null
    private var again = false

    /** On the main thread, like everything here that doesn't say otherwise. */
    fun run() {
        val account = account ?: return
        if (job?.isActive == true) {
            again = true
            return
        }
        val mine = KestrelApp.scope.launch {
            problem = null
            try {
                do {
                    again = false
                    status = "Looking in Google Drive"
                    look(account)
                    count()
                    saves(account)
                    bring(account)
                    extras(account)
                } while (again)
            } catch (stopped: CancellationException) {
                throw stopped
            } catch (ask: Consent) {
                question = ask.question
            } catch (error: SyncProblem) {
                problem = error.message
            } catch (error: Exception) {
                Log.w(TAG, "stopped: ${error.javaClass.simpleName}")
                problem = if (error is IOException) "The connection to Google Drive was lost. What has arrived is kept: look again, and it carries on from there."
                    else "That stopped part of the way. Look again to carry on."
            } finally {
                status = null
                fetching = null
            }
        }
        job = mine
    }

    private suspend fun look(account: String) {
        val known = mutableListOf<Device>()
        val byHash = HashMap<String, MutableMap<String, MutableMap<Int, Google.Item>>>()
        val found = withContext(Dispatchers.IO) {
            val found = Google.list(account)
            for (item in found) {
                val whole = item.path.replace(part, "")
                val hash = Layout.hashIn(whole.substringAfterLast('/')) ?: continue
                byHash.getOrPut(hash) { sortedMapOf() }.getOrPut(whole) { sortedMapOf() }[part.find(item.path)?.groupValues?.get(1)?.toIntOrNull() ?: -1] = item
            }
            for (item in found) {
                val (name, id) = list.find(item.path)?.destructured ?: continue
                val text = Google.text(account, Google.content(item.id))
                val catalog = try {
                    Catalog.read(text)
                } catch (error: SyncProblem) {
                    throw error
                } catch (_: RuntimeException) {
                    throw SyncProblem("The list from $name couldn't be read. Sync again from it.")
                }
                if (catalog.writer != id) continue
                val beside = item.path.removeSuffix("catalog.json") + Layout.SAVES
                val small = if (catalog.request?.saves == null) null else found.firstOrNull { it.path == beside }
                val held = small?.let { Google.text(account, Google.content(it.id)) }?.let { runCatching { Catalog.read(it, 1) }.getOrNull() }
                known += Device(name, catalog, held)
            }
            found
        }
        files = byHash.mapValues { it.value.values.toList() }
        // A device that was renamed can have left its old list behind.
        devices = known.groupBy { it.catalog.writer }.values.map { all -> all.maxBy { it.catalog.generation } }.sortedBy { it.catalog.writer }
        early = if (known.isEmpty()) found.size else 0
    }

    /** The pieces of a file in order, once all of them are there. */
    private fun find(blob: Blob): List<Google.Item>? = files[blob.hash]?.firstNotNullOfOrNull { there ->
        val pieces = if (blob.parts == 1) listOf(there[-1]) else List(blob.parts) { there[it] }
        pieces.filterNotNull().takeIf { found -> found.size == blob.parts && found.sumOf { it.size } == blob.size }
    }

    /** What the devices' lists have, against what is here. */
    private suspend fun count() {
        while (!Library.loaded) delay(50)
        val (mine, choices) = withContext(Dispatchers.IO) {
            val mine = Share.mine(devices.flatMap { it.catalog.games.entries }.associate { it.key to it.value })
            val kept = Share.kept.map { it.key }.toSet()
            fun ready(files: Map<String, Blob>) = files.values.all { find(it) != null }
            val all = devices.flatMap { device ->
                val games = device.catalog.games.map { (key, game) ->
                    Offer(key, game.system, game.title, game.files, game, key in mine || key in kept, device.name, ready(game.files), false)
                }
                games + device.catalog.system.entries.groupBy { Consoles.group(it.key) }.map { (id, set) ->
                    val files = set.associate { it.key to it.value }
                    Offer(Share.FILE + id, Consoles.of(id), Consoles.title(id), files, null, Share.placed(id), device.name, ready(files), false)
                }
            }
            mine to all.filter { it.files.isNotEmpty() && (it.here || it.ready) }.sortedBy { !it.ready }.distinctBy { it.key }.sortedBy { it.title.lowercase() }
        }
        here = mine
        offers = choices
        val open = choices.filter { !it.here }.map { it.key }.toSet()
        picked = picked intersect open
        if (memory.queue.any { it !in open }) remember { it.copy(queue = it.queue intersect open) }
        // BIOS, system files and firmware come with every sync, as they do between the other devices: only what isn't
        // here yet, and nothing is replaced. One the player took back stays back until they pick it again.
        val firmware = choices.filter { it.game == null && !it.here && it.ready && it.key !in memory.declined && it.key !in memory.queue }.map { it.key }
        if (firmware.isNotEmpty()) remember { it.copy(queue = it.queue + firmware) }
    }

    /** A game without a save here gets the newest one there is. One that has a save keeps it. */
    private suspend fun saves(account: String) {
        // Cloud Sync with Drive keeps saves in step both ways, version by version.
        if (Cloud.place?.kind == CloudPlace.DRIVE) return
        for ((key, game) in here) {
            val target = Share.save(game)
            fun empty() = !target.isFile || target.length() == 0L
            if (!empty()) continue
            val all = devices.flatMap { listOf(it.catalog.saves[key], it.held?.saves?.get(key)) }.mapNotNull { it?.get("battery") }.distinctBy { it.id }
            val best = all.filter { one -> all.none { it.id != one.id && it.includes(one) && !one.includes(it) } }.maxByOrNull { it.date } ?: continue
            val blob = best.files["sav"] ?: continue
            if (best.id in memory.saves || find(blob) == null) continue
            val staged = fetch(account, blob) { true }
            val done = Session.withSaves(game.id) {
                if (empty()) {
                    target.parentFile?.mkdirs()
                    staged.copyTo(target, overwrite = true)
                    target.setLastModified(best.time)
                    SaveStates.setAside(game.id)
                }
            }
            withContext(Dispatchers.IO) { staged.delete() }
            if (done) remember { it.copy(saves = it.saves + best.id) }
        }
    }

    /**
     * Other devices' HD texture packs and manuals, put where they are used: packs in Texture Packs, which the emulators
     * read, and manuals in the manuals folder, each for a game here without one. Nothing here is replaced. A file whose
     * bytes are already on this device, under any name, is copied from here instead of downloaded.
     */
    private suspend fun extras(account: String) {
        if (!Prefs.syncTextures && !Prefs.syncManuals) return
        val wanted = mutableListOf<Pair<Blob, suspend (File) -> Boolean>>()
        val mine = HashMap<String, File>()
        withContext(Dispatchers.IO) {
            if (Prefs.syncTextures) {
                val local = TexturePacks.local()
                val have = local.mapValues { runCatching { fingerprint(it.value.inputStream()) }.getOrNull() }
                have.forEach { (path, blob) -> if (blob != null) mine.putIfAbsent(blob.hash, local.getValue(path)) }
                val seen = HashSet<String>()
                for (device in devices) for ((path, blob) in device.catalog.textures) {
                    val target = TexturePacks.place(path) ?: continue
                    if (target.exists() || !seen.add(target.path)) continue
                    wanted += blob to { staged: File ->
                        withContext(Dispatchers.IO) {
                            if (target.exists()) return@withContext true
                            target.parentFile?.mkdirs()
                            val part = File(target.path + ".part")
                            runCatching { staged.copyTo(part, overwrite = true); part.renameTo(target) }.getOrDefault(false).also { if (!it) part.delete() }
                        }
                    }
                }
            }
        }
        if (Prefs.syncManuals) {
            val have = withContext(Dispatchers.IO) { Manuals.ownFiles().mapNotNull { (_, file) -> runCatching { fingerprint(file.inputStream()) }.getOrNull()?.let { it.hash to file } } }
            have.forEach { (hash, file) -> mine.putIfAbsent(hash, file) }
            val owned = have.map { it.first }.toSet()
            val taken = HashSet<String>()
            for (device in devices) for ((path, blob) in device.catalog.manuals) {
                if (blob.hash in owned) continue
                val game = Manuals.wants(path.substringAfterLast('/')) ?: continue
                if (!taken.add(game.id)) continue
                wanted += blob to { staged: File -> Manuals.arrive(path.substringAfterLast('/'), staged) }
            }
        }
        for ((blob, put) in wanted) {
            val local = mine[blob.hash]?.takeIf { it.isFile && it.length() == blob.size }
            if (local != null) { put(local); continue }
            if (find(blob) == null) continue
            status = "Bringing texture packs and manuals"
            val staged = try { fetch(account, blob) { true } } catch (_: SyncProblem) { continue }
            if (put(staged)) mine[blob.hash] = staged
            // Kept for another path with the same bytes; the staging folder is emptied at the end.
        }
        withContext(Dispatchers.IO) { wanted.forEach { blob -> stagings().forEach { File(it, blob.first.hash).delete() } } }
    }

    /** The player took back what was being downloaded. */
    private class Dropped : Exception()

    /** What was chosen, one after the other. What can't be added is marked again and doesn't stop the rest; a lost connection does. */
    private suspend fun bring(account: String) {
        val done = mutableListOf<String>()
        val failed = mutableListOf<String>()
        try {
            while (true) {
                val offer = offers.firstOrNull { it.key in memory.queue && !it.here } ?: break
                fetching = offer.key
                val fetched = HashMap<String, File>()
                try {
                    val blobs = offer.files.values.distinct()
                    shown(offer) { for (blob in blobs) fetched[blob.hash] = fetch(account, blob, game = offer.game != null) { offer.key in memory.queue } }
                    Share.add(offer) { blob, target ->
                        val staged = fetched[blob.hash]?.takeIf { it.isFile } ?: throw SyncProblem("A file went missing on this device. Try again.")
                        target.parentFile?.mkdirs()
                        // System files are kept in another part of the device, where a file can only be copied to.
                        if (blobs.size < offer.files.size || !staged.renameTo(target)) {
                            val part = File(target.path + ".part")
                            try {
                                staged.copyTo(part, overwrite = true)
                                if (!part.renameTo(target)) throw IOException("can't write $target")
                            } catch (_: IOException) {
                                part.delete()
                                throw SyncProblem("It couldn't be put in its place on this device.")
                            }
                        }
                    }
                    withContext(Dispatchers.IO) { fetched.values.forEach { it.delete() } }
                    done += offer.title
                } catch (_: Dropped) {
                    continue
                } catch (error: SyncProblem) {
                    withContext(Dispatchers.IO) { fetched.values.forEach { it.delete() } }
                    failed += "${offer.title}: ${error.message}"
                    picked = picked + offer.key
                }
                remember { it.copy(queue = it.queue - offer.key) }
                if (offer.game == null) SystemFiles.arrived()
                count()
                saves(account)
            }
        } finally {
            fetching = null
            if (failed.isNotEmpty()) App.notice = if (failed.size == 1) failed.first() else "${failed.size} couldn't be added and are still marked. ${failed.first()}"
            else if (done.isNotEmpty()) App.notice = if (done.size == 1) "${done.first()} added." else "${done.size} added."
        }
    }

    private val arrived = AtomicLong()

    /** Says how far a download is, twice a second. */
    private suspend fun shown(offer: Offer, work: suspend () -> Unit) = coroutineScope {
        arrived.set(0)
        val words = launch {
            val context = KestrelApp.context
            var last = 0L
            var speed = 0.0
            while (true) {
                val now = arrived.get()
                speed = if (speed == 0.0) (now - last) * 2.0 else speed * 0.8 + (now - last) * 0.4
                last = now
                val more = memory.queue.size - 1
                status = "Getting ${offer.title} · ${Formatter.formatShortFileSize(context, now)} of ${Formatter.formatShortFileSize(context, offer.size)}" +
                    (if (speed > 1000) " · %.1f MB/s".format(speed / 1e6) else "") + (if (more > 0) " · $more more after it" else "")
                delay(500)
            }
        }
        try { work() } finally { words.cancel() }
    }

    /**
     * Downloads a file, three pieces at a time, and reads it through before anything uses it. Which pieces are whole is written
     * beside it, so after a lost connection or a closed app only the rest has to come.
     */
    private suspend fun fetch(account: String, blob: Blob, game: Boolean = false, wanted: () -> Boolean): File = withContext(Dispatchers.IO) {
        val pieces = find(blob) ?: throw SyncProblem("Some of its files aren't in Google Drive yet. Sync again from the iPhone.")
        val staging = staging(game).apply { mkdirs() }
        val target = File(staging, blob.hash)
        val notes = File(staging, blob.hash + ".have")
        fun length(index: Int) = minOf(Blob.PART, blob.size - index * Blob.PART)
        val have = (if (target.isFile && notes.isFile) notes.readLines().mapNotNull { it.toIntOrNull() } else emptyList()).filter { it in pieces.indices }.toSet()
        if (have.isEmpty()) {
            target.delete()
            notes.delete()
        }
        val missing = pieces.indices.filter { it !in have }
        if (missing.sumOf { length(it) } > staging.usableSpace - (200L shl 20)) throw SyncProblem("There isn't enough space on this device.")
        arrived.addAndGet(have.sumOf { length(it) })
        RandomAccessFile(target, "rw").use { out ->
            val lanes = Semaphore(LANES)
            coroutineScope {
                missing.map { index ->
                    async {
                        lanes.withPermit {
                            piece(account, pieces[index], out, index * Blob.PART, length(index), wanted)
                            synchronized(notes) {
                                out.fd.sync()
                                notes.appendText("$index\n")
                            }
                        }
                    }
                }.awaitAll()
            }
        }
        val whole = fingerprint(target.inputStream()) == blob
        notes.delete()
        if (!whole) {
            target.delete()
            throw SyncProblem("It arrived damaged. Try again, or sync again from the iPhone.")
        }
        target
    }

    private suspend fun piece(account: String, item: Google.Item, out: RandomAccessFile, start: Long, length: Long, wanted: () -> Boolean) {
        if (length == 0L) return
        val scope = currentCoroutineContext()
        var at = 0L
        Google.patiently {
            val before = at
            try {
                Google.open(account, Google.content(item.id), at) { input, kept ->
                    // It began at the beginning again.
                    if (!kept) {
                        arrived.addAndGet(-at)
                        at = 0
                    }
                    val buffer = ByteArray(1 shl 16)
                    while (at < length) {
                        scope.ensureActive()
                        if (!wanted()) throw Dropped()
                        val read = input.read(buffer, 0, minOf(buffer.size.toLong(), length - at).toInt())
                        if (read < 0) break
                        val bytes = ByteBuffer.wrap(buffer, 0, read)
                        while (bytes.hasRemaining()) out.channel.write(bytes, start + at + bytes.position())
                        at += read
                        arrived.addAndGet(read.toLong())
                    }
                }
                if (at <= before) throw IOException("nothing came")
            } catch (error: IOException) {
                // Stopped in the middle, but further than before: that isn't one of the tries.
                if (at <= before) throw error
            }
            at == length
        }
    }

    private const val LANES = 3
    private const val TAG = "kestrel-drive"
}
