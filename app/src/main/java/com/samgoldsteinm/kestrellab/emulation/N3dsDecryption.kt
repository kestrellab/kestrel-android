package com.samgoldsteinm.kestrellab.emulation

import android.net.Uri
import android.os.StatFs
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.samgoldsteinm.kestrellab.KestrelApp
import com.samgoldsteinm.kestrellab.library.Game
import com.samgoldsteinm.kestrellab.library.N3ds
import com.samgoldsteinm.kestrellab.library.N3dsCrypto
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Decrypts an encrypted 3DS game once, with the player's own aes_keys.txt (and seeds), so the 3DS emulator (Azahar,
 * which refuses encrypted games) can start it, as the iPhone app does (N3DSDecryption). The work is the iPhone's own
 * library (N3dsCrypto). The difference here: the player's file is read where it is and never changed. A cartridge image
 * or program is copied into Kestrel Lab's own folder and decrypted there, in place, with the library's journal, so a
 * stopped run continues where it stopped; a .cia becomes its decrypted game program, a .cxi there. Play then starts
 * the game from that copy (GameFiles.use).
 */
object N3dsDecryption {
    private val context get() = KestrelApp.context
    private fun folder(game: Game) = File(context.getExternalFilesDir(null) ?: context.filesDir, "3DS/${game.id}")
    private fun journal(file: File) = File(file.parentFile, ".${file.name}.texel-3ds-decrypt")
    private fun done(file: File) = File(file.path + ".done")

    /** The player's file, open for reading, and the path the library reads it by. */
    private fun <T> source(game: Game, use: (path: String, size: Long) -> T): T? {
        val descriptor = runCatching { context.contentResolver.openFileDescriptor(Uri.parse(game.uri), "r") }.getOrNull() ?: return null
        return descriptor.use { use("/proc/self/fd/${it.fd}", it.statSize) }
    }

    /** The decrypted copy to start, when it is complete and made from the file the game is now. Off the main thread. */
    fun ready(game: Game): File? {
        val files = folder(game).listFiles { file -> file.name.startsWith("game.") && done(file).isFile && !journal(file).exists() }
            ?: return null
        val copy = files.firstOrNull { it.extension !in setOf("done", "copying", "texel-tmp") } ?: return null
        val size = source(game) { _, size -> size } ?: return null
        return copy.takeIf { done(it).readText().trim() == size.toString() }
    }

    /**
     * True when the game has to be decrypted before it can start: still encrypted, or a stopped run to continue. A .cia
     * always goes through it, encrypted or not, since the emulator can't start a .cia: it becomes its game program.
     * Off the main thread.
     */
    fun needs(game: Game): Boolean {
        if (game.entry != null || ready(game) != null) return false
        return source(game) { path, _ -> N3dsCrypto.info(path)?.let { it.encrypted || it.partly || it.cia } } == true ||
            folder(game).listFiles()?.any { it.name.endsWith(".texel-3ds-decrypt") } == true
    }

    /** Whether the player's keys are needed: the file is still encrypted (an unencrypted .cia only needs taking apart). */
    private fun needsKeys(game: Game) = source(game) { path, _ -> N3dsCrypto.info(path)?.let { it.encrypted || it.partly } } != false

    /** Takes away a game's decrypted copy (when the game leaves the library). */
    fun forget(game: Game) { folder(game).deleteRecursively() }

    /** Decrypts the game into Kestrel Lab's folder. Blocks. `report` gets 0 to 1. Returns the file to start. Throws N3dsCrypto.Failure. */
    fun run(game: Game, report: (Float) -> Unit, cancel: () -> Boolean): File {
        // An unencrypted .cia needs no key: an empty keys file stands in.
        val keys = N3ds.keysFile.takeIf { it.isFile || needsKeys(game) }
            ?: File(context.cacheDir, "no-3ds-keys.txt").apply { writeText("") }
        if (!keys.isFile) throw N3dsCrypto.Failure(N3dsCrypto.KEYS_FILE, "no keys file")
        val seeds = N3ds.seedsFile.takeIf { it.isFile }?.path
        return source(game) { path, size ->
            val info = N3dsCrypto.info(path) ?: throw N3dsCrypto.Failure(N3dsCrypto.UNSUPPORTED, "not a 3DS file")
            val folder = folder(game).apply { mkdirs() }
            var start = 0f
            var share = 1f
            val progress = N3dsCrypto.Progress { done, total ->
                report(start + share * if (total <= 0) 0f else minOf(1f, done.toFloat() / total))
                cancel()
            }
            val target: File
            if (info.cia) {
                target = File(folder, "game.cxi")
                done(target).delete()
                N3dsCrypto.run(path, target.path, true, keys.path, seeds, progress)
            } else {
                target = File(folder, "game." + game.extension.lowercase().ifEmpty { "3ds" })
                done(target).delete()
                // The copy first (a third of the bar), unless a stopped run left one with its journal.
                if (!target.isFile || !journal(target).exists()) {
                    share = 0.3f
                    copy(path, size, target, progress)
                    start = 0.3f
                    share = 0.7f
                }
                N3dsCrypto.run(target.path, null, false, keys.path, seeds, progress)
            }
            done(target).writeText(size.toString())
            folder.listFiles { file -> file.name.startsWith("game.") && file != target && file != done(target) }?.forEach { it.delete() }
            report(1f)
            target
        } ?: throw N3dsCrypto.Failure(N3dsCrypto.IO, "The game's file can't be opened.")
    }

    private fun copy(path: String, size: Long, target: File, progress: N3dsCrypto.Progress) {
        val free = runCatching { StatFs(target.parent).availableBytes }.getOrDefault(Long.MAX_VALUE)
        val margin = 64L shl 20
        if (free < size + margin) throw N3dsCrypto.Failure(N3dsCrypto.NO_SPACE, "Not enough free space (needs ${(size + margin - free + (1 shl 20) - 1) shr 20} MB free).")
        val partial = File(target.path + ".copying")
        File(path).inputStream().use { input ->
            partial.outputStream().use { output ->
                val buffer = ByteArray(4 shl 20)
                var done = 0L
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    output.write(buffer, 0, read)
                    done += read
                    if (progress.step(done, size)) throw N3dsCrypto.Failure(N3dsCrypto.CANCELLED, "cancelled while copying")
                }
                output.fd.sync()
            }
        }
        journal(target).delete()
        if (!partial.renameTo(target)) throw N3dsCrypto.Failure(N3dsCrypto.IO, "Can't save the copy.")
    }

    // MARK: The card on screen

    enum class Phase { Running, Stopping, Finished, Paused, Failed }

    /** One decryption on screen: progress, Cancel, and Play once it is done. */
    class Job(val game: Game, val from: SaveState?, val fresh: Boolean) {
        var phase by mutableStateOf(Phase.Running)
            private set
        var progress by mutableFloatStateOf(0f)
            private set
        var failure by mutableStateOf<N3dsCrypto.Failure?>(null)
            private set
        var resuming by mutableStateOf(false)
            private set
        /** A .cia is turned into a new file, so a stopped run starts again instead of continuing. */
        var restarts by mutableStateOf(false)
            private set
        private val stop = AtomicBoolean(false)
        private var working = false

        fun start() {
            if (working) return
            working = true
            phase = Phase.Running
            failure = null
            stop.set(false)
            KestrelApp.scope.launch {
                withContext(Dispatchers.IO) {
                    restarts = game.extension.equals("cia", true)
                    resuming = folder(game).listFiles()?.any { it.name.endsWith(".texel-3ds-decrypt") } == true
                }
                var last = -1f
                val outcome = withContext(Dispatchers.IO) {
                    runCatching {
                        run(game, { value ->
                            if (value - last >= 0.004f || value >= 1f) {
                                last = value
                                KestrelApp.scope.launch { progress = maxOf(progress, value) }
                            }
                        }, { stop.get() })
                    }
                }
                working = false
                val problem = outcome.exceptionOrNull()
                when {
                    problem == null -> { progress = 1f; phase = Phase.Finished }
                    problem is N3dsCrypto.Failure && problem.status == N3dsCrypto.CANCELLED -> phase = Phase.Paused
                    else -> {
                        failure = problem as? N3dsCrypto.Failure ?: N3dsCrypto.Failure(N3dsCrypto.IO, problem.message ?: "")
                        phase = Phase.Failed
                    }
                }
                if (stop.get() && phase != Phase.Finished) phase = Phase.Paused
                AppLog.write("game", "3DS decryption of '${game.fileName}': $phase" + (failure?.let { " (${it.status}: ${it.detail})" } ?: ""))
                if (phase == Phase.Finished) {
                    delay(1200)
                    if (job === this@Job) {
                        job = null
                        Session.play(game, from, fresh)
                    }
                }
            }
        }

        fun cancel() {
            if (phase != Phase.Running) return
            phase = Phase.Stopping
            stop.set(true)
        }

        val running get() = phase == Phase.Running || phase == Phase.Stopping
    }

    /** The decryption on screen (ui/N3dsDecryptionCard), or null. */
    var job by mutableStateOf<Job?>(null)

    /** An encrypted game and no keys: the card's explanation instead of a decryption. */
    var noKeys by mutableStateOf<Game?>(null)

    /** Play pressed on an encrypted game: decrypt it with the player's keys, or say how to add them. */
    fun begin(game: Game, from: SaveState?, fresh: Boolean) {
        if (job?.running == true) return
        KestrelApp.scope.launch {
            if (!withContext(Dispatchers.IO) { N3ds.keysFile.isFile || !needsKeys(game) }) {
                noKeys = game
                return@launch
            }
            job = Job(game, from, fresh).also { it.start() }
        }
    }

    /** The player's seed files, picked from the card: added to the seeds here, then the run starts again. False when none was a seed. */
    suspend fun addSeeds(uris: List<Uri>): Boolean = withContext(Dispatchers.IO) {
        var added = 0
        for (uri in uris) {
            val name = runCatching {
                context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
            }.getOrNull() ?: continue
            val bytes = runCatching { context.contentResolver.openInputStream(uri)?.use { it.readBytes() } }.getOrNull() ?: continue
            if (bytes.size > 32 shl 20) continue
            added += runCatching { N3ds.addSeeds(name, bytes).size }.getOrDefault(0)
        }
        if (added > 0) com.samgoldsteinm.kestrellab.library.SystemFiles.arrived()
        added > 0
    }
}
