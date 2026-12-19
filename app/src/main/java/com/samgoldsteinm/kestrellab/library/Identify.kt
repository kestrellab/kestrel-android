package com.samgoldsteinm.kestrellab.library

import android.net.Uri
import com.samgoldsteinm.kestrellab.App
import com.samgoldsteinm.kestrellab.KestrelApp
import java.io.FileInputStream
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Recognises the games in the library by what is in their files (GameIndex): their names as the database has them,
 * their region, year, genre and players, and whether a game seems to be another console's. One game at a time, in the
 * background, never while a game is being played. What is found is kept with the game, so no file is read twice.
 */
object Identify {
    private val running = AtomicBoolean(false)

    /** Whether games are being looked up now. */
    val busy: Boolean get() = running.get()

    /** Looks up every game not looked up yet. */
    fun pending() {
        if (!running.compareAndSet(false, true)) return
        KestrelApp.scope.launch {
            try {
                while (true) {
                    val next = withContext(Dispatchers.Main) { waiting() } ?: break
                    // Never while a game is played, nor beside a scan of the folders, which reads files of its own.
                    while (App.playing != null || Library.progress != null) delay(3000)
                    val (found, other) = withContext(Dispatchers.IO) { runCatching { look(next) }.getOrDefault(null to null) }
                    val cover = found != null && withContext(Dispatchers.IO) { runCatching { Art.missing(next.id) }.getOrDefault(false) }
                    withContext(Dispatchers.Main) {
                        Library.identified(next.id, next.system, found, other)
                        if (cover) Art.askAgain(next.id)
                    }
                }
            } finally {
                running.set(false)
            }
            // Games added while the last one was being read.
            if (withContext(Dispatchers.Main) { waiting() } != null) pending()
        }
    }

    private fun waiting(): Game? = Library.games.firstOrNull { it.checked < GameIndex.VERSION && it.system in GameIndex.covered }

    /** The consoles a cartridge is easily put under by mistake, each with the others. */
    private val families = listOf(setOf(GameSystem.GameBoy, GameSystem.GameBoyColor), setOf(GameSystem.MasterSystem, GameSystem.GameGear, GameSystem.Sg1000),
        setOf(GameSystem.PcEngine, GameSystem.SuperGrafx), setOf(GameSystem.Atari2600, GameSystem.Atari5200, GameSystem.Atari7800))

    private fun neighbours(game: Game): List<GameSystem> =
        if (game.extension in GameSystem.sharedExtensions) GameSystem.sharedConsoles.filter { it != game.system && it in GameIndex.covered }
        else families.firstOrNull { game.system in it }?.filter { it != game.system }.orEmpty()

    /** Small enough to be read into memory to be tried against other consoles' lists. */
    const val SHARED_LIMIT = 16L shl 20

    /** What the database says the game is, and another console whose list has it instead. Off the main thread. */
    private fun look(game: Game, quick: Boolean = false): Pair<Known?, GameSystem?> {
        // A file in the cloud would have to be downloaded to be read: it goes by its name.
        val uri = Uri.parse(game.uri)
        if (uri.scheme != "file" && Library.isCloud(uri)) return null to null
        if (game.system in GameIndex.discs) return disc(game, quick) to null
        val size = game.size.takeIf { it > 0 } ?: return null to null
        val head = Library.stream(game).use { it.upTo(512) }
        GameIndex.find(game.system, GameIndex.cartridgeKeys(game.system, head, size) { Library.stream(game) })?.let { return it to null }
        val others = neighbours(game)
        if (others.isEmpty() || size > SHARED_LIMIT) return null to null
        val bytes = Library.read(game)
        val other = GameIndex.consoles(others) { GameIndex.cartridgeKeys(it, head, bytes.size.toLong()) { bytes.inputStream() } }.firstOrNull()
        return null to other?.first
    }

    /** The console of a .bin or .rom whose folder doesn't say, when a list of cartridges has it. Off the main thread. */
    fun consoleByChecksum(open: () -> InputStream): GameSystem? {
        val bytes = open().use { it.upTo(SHARED_LIMIT.toInt() + 1) }
        if (bytes.isEmpty() || bytes.size > SHARED_LIMIT) return null
        val head = bytes.copyOf(minOf(512, bytes.size))
        return GameIndex.consoles(GameSystem.sharedConsoles.filter { it in GameIndex.covered }) {
            GameIndex.cartridgeKeys(it, head, bytes.size.toLong()) { bytes.inputStream() }
        }.firstOrNull()?.first
    }

    /** CD consoles whose first track the lists also know by its checksum. */
    private val tracked = setOf(GameSystem.Ps1, GameSystem.Saturn, GameSystem.SegaCd, GameSystem.Dreamcast, GameSystem.NeoGeoCd)

    /** Images whose sectors are stored as they are: packed ones (.chd, .cso, .pbp...) can't be read here. */
    private val plain = setOf("bin", "iso", "img", "gcm", "rvz", "wia", "wbfs", "ciso")

    /**
     * A game about to be added, with the name the database has for it: what it is, not what its file is called. A disc is
     * known by its first sectors here; one that takes reading whole is looked up after it is added. Off the main thread.
     */
    fun named(game: Game): Game {
        if (game.system !in GameIndex.covered || game.checked >= GameIndex.VERSION) return game
        val (found, other) = runCatching { look(game, quick = true) }.getOrNull() ?: return game
        return if (found == null && other == null) game else Library.recognised(game, found, other)
    }

    /** `quick`: only by its serial, from its first sectors. */
    private fun disc(game: Game, quick: Boolean): Known? {
        if (game.entry != null) return null
        val tracks = dataFiles(Uri.parse(game.uri), game.fileName, 0)
        // The serial first, from the disc's own first sectors: only a few kilobytes are read.
        for (track in tracks) {
            if (track.second !in plain) continue
            val probes = withPart(track.first) { part -> GameIndex.discKeys(game.system, part) }.orEmpty()
            GameIndex.find(game.system, probes)?.let { return it }
        }
        if (quick) return null
        // Then a CD's first track whole, when it is no bigger than a CD: its checksum is listed.
        val first = tracks.firstOrNull()?.takeIf { game.system in tracked && it.second in setOf("bin", "iso", "img") } ?: return null
        val size = sizeOf(first.first)
        val probe = GameIndex.trackKey(size) { KestrelApp.context.contentResolver.openInputStream(first.first) ?: throw IOException("can't be opened") } ?: return null
        return GameIndex.find(game.system, listOf(probe))
    }

    /**
     * A PS2 or PlayStation disc's serial as its SYSTEM.CNF names it, in capitals and digits ("SLUS20946"), read from its
     * first sectors; null for a packed image (.chd, .cso) or a disc that doesn't say. Off the main thread.
     */
    fun discSerial(game: Game): String? {
        if (game.entry != null) return null
        for (track in dataFiles(Uri.parse(game.uri), game.fileName, 0)) {
            if (track.second !in plain) continue
            withPart(track.first) { part -> GameIndex.discKeys(game.system, part) }.orEmpty().firstOrNull { it.key.startsWith("s") }?.let { return it.key.drop(1) }
        }
        return null
    }

    private fun sizeOf(uri: Uri): Long = runCatching {
        KestrelApp.context.contentResolver.openFileDescriptor(uri, "r")?.use { it.statSize } ?: 0L
    }.getOrDefault(0L)

    /**
     * The files a disc's data is in, first track first, each with its ending: a .cue's first file, a .gdi's data tracks,
     * the first disc of a .m3u, or the image itself.
     */
    private fun dataFiles(uri: Uri, name: String, depth: Int): List<Pair<Uri, String>> {
        val ending = name.substringAfterLast('.', "").lowercase()
        return when (ending) {
            "cue" -> Discs.firstTrack(uri)?.let { track -> Discs.beside(uri, track)?.let { listOf(it to track.substringAfterLast('.', "").lowercase()) } }.orEmpty()
            "gdi" -> gdiTracks(uri).mapNotNull { track -> Discs.beside(uri, track)?.let { it to track.substringAfterLast('.', "").lowercase() } }
            "m3u" -> if (depth > 0) emptyList() else runCatching {
                KestrelApp.context.contentResolver.openInputStream(uri)?.use { DiscSets.playlist(String(it.upTo(65536), Charsets.UTF_8)) }
            }.getOrNull()?.firstOrNull()?.let { first -> Discs.beside(uri, first)?.let { dataFiles(it, first, depth + 1) } }.orEmpty()
            else -> listOf(uri to ending)
        }
    }

    /** A .gdi's tracks, the first one first, then its data tracks (kind 4), where a Dreamcast's header is. */
    private fun gdiTracks(uri: Uri): List<String> {
        val text = runCatching { KestrelApp.context.contentResolver.openInputStream(uri)?.use { String(it.upTo(16384), Charsets.UTF_8) } }.getOrNull() ?: return emptyList()
        val tracks = text.lines().drop(1).mapNotNull { line ->
            Regex("""^\s*(\d+)\s+\d+\s+(\d+)\s+\d+\s+(?:"([^"]+)"|(\S+))""").find(line)?.let { it.groupValues[2] to it.groupValues[3].ifEmpty { it.groupValues[4] } }
        }
        return (tracks.take(1) + tracks.drop(1).filter { it.first == "4" }).map { it.second }.distinct()
    }

    /** Up to `limit` bytes from the start (InputStream.readNBytes is only on newer Android). */
    private fun InputStream.upTo(limit: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(65536)
        while (out.size() < limit) {
            val count = read(buffer, 0, minOf(buffer.size, limit - out.size()))
            if (count < 0) break
            out.write(buffer, 0, count)
        }
        return out.toByteArray()
    }

    private fun <T> withPart(uri: Uri, use: (GameIndex.Part) -> T): T? = runCatching {
        KestrelApp.context.contentResolver.openFileDescriptor(uri, "r")?.use { descriptor ->
            FileInputStream(descriptor.fileDescriptor).channel.use { channel ->
                use(GameIndex.Part { at, count ->
                    if (at < 0 || count <= 0) ByteArray(0) else {
                        val buffer = ByteBuffer.allocate(count)
                        while (buffer.hasRemaining() && channel.read(buffer, at + buffer.position()) > 0) Unit
                        buffer.array().copyOf(buffer.position())
                    }
                })
            }
        }
    }.getOrNull()
}
