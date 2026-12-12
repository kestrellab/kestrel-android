package com.samgoldsteinm.kestrellab.library

import android.net.Uri
import android.provider.OpenableColumns
import com.samgoldsteinm.kestrellab.App
import com.samgoldsteinm.kestrellab.KestrelApp
import com.samgoldsteinm.kestrellab.emulation.SaveStates
import com.samgoldsteinm.kestrellab.emulation.Session
import java.io.File
import java.io.IOException
import java.text.SimpleDateFormat
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import org.json.JSONArray
import org.json.JSONObject

/** Something about the player's save files, in words for the player. */
class SaveProblem(message: String) : IOException(message)

private val filesDir get() = KestrelApp.context.filesDir
private fun savesOf(game: Game) = File(filesDir, "Saves/${game.id}.sav")
private fun stamp() = SimpleDateFormat("yyyy-MM-dd HH.mm.ss", Locale.US).format(Date())

/** Puts a file in place whole or not at all. */
private fun replace(target: File, write: (File) -> Unit) {
    target.parentFile!!.mkdirs()
    val part = File(target.path + ".part")
    try {
        write(part)
        if (!part.renameTo(target)) throw IOException("rename")
    } finally {
        part.delete()
    }
}

/** A picked file's name. */
private fun nameOf(uri: Uri): String = KestrelApp.context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
    ?.use { if (it.moveToFirst()) it.getString(0) else null } ?: uri.lastPathSegment.orEmpty().substringAfterLast('/')

private fun copy(uri: Uri, to: File) {
    KestrelApp.context.contentResolver.openInputStream(uri)!!.use { from -> to.outputStream().use { from.copyTo(it) } }
}

/** Does `work` with no game running: a game being played would write its own save over it. */
private suspend fun <T> quietly(work: () -> T): T {
    if (App.playing != null) throw SaveProblem("Close the game you're playing first.")
    var result: Result<T>? = null
    Session.withSaves("") { result = runCatching(work) }
    return result!!.getOrThrow()
}

/**
 * Every save on this device in one zip, in the iPhone's layout (its Sync/SaveBackup.swift), so each app can restore the
 * other's:
 *   manifest.json         the games the files belong to: id, title, console
 *   files/Saves/<id>.sav  battery saves, the same bytes on both
 *   android/…             what only this app can use: save states, and folders some emulators keep for themselves. Not
 *                         under files/, where the iPhone would copy them in and keep them for nothing
 * Games, system files and keys are never in it. Restoring matches each game by id, or else by title and console.
 */
object SaveBackup {
    val folder get() = File(filesDir, "Save Backups").apply { mkdirs() }
    private const val BEFORE = "Before "

    class Restored(val files: Int, val games: Int, val left: List<String>)

    /** Backups on this device, newest first. */
    fun existing(): List<File> = folder.listFiles { file -> file.extension == "zip" }.orEmpty().sortedByDescending { it.lastModified() }

    /** The iPhone names games by UUID; an id here is the same 32 digits without the dashes. */
    internal fun uuid(id: String): String =
        if (Regex("[0-9a-f]{32}").matches(id)) Regex("(.{8})(.{4})(.{4})(.{4})(.{12})").replace(id, "$1-$2-$3-$4-$5").uppercase()
        else UUID.nameUUIDFromBytes(id.toByteArray()).toString().uppercase()

    suspend fun create(states: Boolean): File = quietly { write(Library.games, states, "Saves ${stamp()}") }

    /** What restoring and importing do first. The last ten of these are kept; the player's own are never touched. */
    internal fun before(what: String, games: List<Game>) {
        try { write(games, true, "$BEFORE$what ${stamp()}") } catch (_: SaveProblem) { return } // nothing there yet to keep
        existing().filter { it.name.startsWith(BEFORE) }.drop(10).forEach { it.delete() }
    }

    private fun write(games: List<Game>, states: Boolean, name: String): File {
        // Two in one second are still two backups.
        val at = generateSequence(1) { it + 1 }.map { File(folder, if (it == 1) "$name.zip" else "$name ($it).zip") }.first { !it.exists() }
        var count = 0
        replace(at) { part ->
            ZipOutputStream(part.outputStream().buffered()).use { zip ->
                fun put(file: File, path: String) {
                    if (file.isDirectory) return file.listFiles().orEmpty().sorted().forEach { put(it, "$path/${it.name}") }
                    if (!file.isFile || file.name.endsWith(".part")) return
                    zip.putNextEntry(ZipEntry(path).apply { time = file.lastModified() })
                    file.inputStream().use { it.copyTo(zip) }
                    zip.closeEntry()
                    count++
                }
                for (game in games) {
                    val id = uuid(game.id)
                    put(savesOf(game), "files/Saves/$id.sav")
                    put(File(filesDir, "Saves/${game.id}"), "android/Saves/$id")
                    if (states) put(File(filesDir, "States/${game.id}"), "android/States/$id")
                }
                if (count == 0) throw SaveProblem("There are no saves on this device yet.")
                val manifest = JSONObject().put("version", 1).put("created", Instant.now().truncatedTo(ChronoUnit.SECONDS).toString())
                    .put("includesStates", states)
                    .put("games", JSONArray(games.map { JSONObject().put("id", uuid(it.id)).put("title", it.title).put("system", it.system.id) }))
                zip.putNextEntry(ZipEntry("manifest.json"))
                zip.write(manifest.toString(2).toByteArray())
                zip.closeEntry()
            }
        }
        return at
    }

    suspend fun restore(from: Uri): Restored = quietly {
        val copy = File(KestrelApp.context.cacheDir, "restore.zip")
        try {
            copy(from, copy)
            restore(copy)
        } finally {
            copy.delete()
        }
    }

    private fun restore(archive: File): Restored {
        val zip = try { ZipFile(archive) } catch (_: IOException) { throw SaveProblem("This file isn't a Kestrel Lab save backup.") }
        return zip.use {
            val manifest = runCatching { JSONObject(zip.getInputStream(zip.getEntry("manifest.json")).use { it.readBytes().decodeToString() }) }.getOrNull()
                ?.takeIf { it.has("games") } ?: throw SaveProblem("This file isn't a Kestrel Lab save backup.")
            if (manifest.optInt("version", 1) > 1) throw SaveProblem("This backup was made by a newer version of Kestrel Lab.")
            val mine = Library.games.associateBy { uuid(it.id) }
            val titles = mutableMapOf<String, String>()
            val games = mutableMapOf<String, Game>()
            val list = manifest.getJSONArray("games")
            for (i in 0 until list.length()) {
                val one = list.getJSONObject(i)
                val id = one.getString("id").uppercase()
                titles[id] = one.optString("title")
                (mine[id] ?: Library.games.firstOrNull { it.title == one.optString("title") && it.system.id == one.optString("system") })?.let { games[id] = it }
            }
            val left = sortedSetOf<String>()
            val plan = zip.entries().asSequence().filter { !it.isDirectory }.mapNotNull { entry ->
                val parts = entry.name.split('/')
                if (parts.any { it.isEmpty() || it == "." || it == ".." || '\\' in it }) return@mapNotNull null
                // Only these places, whatever else a file claims.
                val (id, place) = when {
                    parts.size == 3 && parts[0] == "files" && parts[1] == "Saves" && parts[2].endsWith(".sav") -> parts[2].removeSuffix(".sav").uppercase() to { game: Game -> "Saves/${game.id}.sav" }
                    parts.size >= 4 && parts[0] == "android" && parts[1] in setOf("Saves", "States") ->
                        parts[2].uppercase() to { game: Game -> "${parts[1]}/${game.id}/${parts.drop(3).joinToString("/")}" }
                    else -> return@mapNotNull null
                }
                val game = games[id]
                if (game == null) { titles[id]?.let(left::add); return@mapNotNull null }
                Triple(entry, game, place(game))
            }.toList()
            if (plan.isEmpty()) return Restored(0, 0, left.toList())
            val touched = plan.map { it.second }.distinctBy { it.id }
            before("restore", touched)
            // Play would go on from where the game was left, with the save it had then.
            touched.forEach { SaveStates.setAside(it.id) }
            for ((entry, _, path) in plan) replace(File(filesDir, path)) { part -> zip.getInputStream(entry).use { from -> part.outputStream().use { from.copyTo(it) } } }
            // Save states are listed by when they were made.
            for ((entry, _, path) in plan) if (path.startsWith("States/") && entry.time > 0) File(filesDir, path).setLastModified(entry.time)
            Restored(plan.size, touched.size, left.toList())
        }
    }
}

/**
 * Saves made by other emulators: files named like their games, or zips of them. Cartridge saves are the same raw bytes
 * everywhere. A DeSmuME save loses its footer, and a DS save gets the round size melonDS tells the memory's kind by.
 */
object SaveImport {
    class Found(val name: String, val data: File, val systems: Set<GameSystem>) {
        /** The games it may belong to, the likeliest first. */
        var likely = emptyList<Game>()
        /** Set when one game is clearly meant; otherwise the player says. */
        var sure: Game? = null
    }

    class Scan(val found: List<Found>, val ignored: Int)

    private val cartridges = setOf(GameSystem.GameBoy, GameSystem.GameBoyColor, GameSystem.GameBoyAdvance, GameSystem.Nes, GameSystem.Snes,
        GameSystem.PcEngine, GameSystem.WonderSwan, GameSystem.VirtualBoy, GameSystem.Jaguar, GameSystem.Genesis, GameSystem.Sg1000,
        GameSystem.MasterSystem, GameSystem.GameGear, GameSystem.ColecoVision, GameSystem.Ds)
    private val endings = setOf("sav", "srm", "sa1", "dsv")
    private const val LARGEST = 16L shl 20
    private val footer = "|<--Snip above here to create a raw sav by excluding this DeSmuME savedata footer:".toByteArray()
    private val footerEnd = "|-DESMUME SAVE-|".toByteArray()
    private val folder get() = File(KestrelApp.context.cacheDir, "Import")

    /** Copies what was picked and works out which game each save is for. Away from the main thread. */
    fun scan(picked: List<Uri>): Scan {
        folder.deleteRecursively()
        folder.mkdirs()
        val found = mutableListOf<Found>()
        var ignored = 0
        fun take(name: String, file: File) {
            val plain = name.substringAfterLast('/')
            val ending = plain.substringAfterLast('.', "").lowercase()
            // A PlayStation card or a combined Nintendo 64 save: consoles that aren't here yet.
            val elsewhere = file.length() == 0x48800L || file.length() == 131072L && file.inputStream().use { it.read() == 'M'.code && it.read() == 'C'.code }
            if (ending !in endings || file.length() !in 1..LARGEST || elsewhere || plain.startsWith("._")) { ignored++; file.delete(); return }
            found += Found(plain, file, if (ending == "dsv" || ends(file)) setOf(GameSystem.Ds) else cartridges)
        }
        for (uri in picked) {
            val name = nameOf(uri)
            val file = File(folder, "${found.size + ignored}-picked")
            copy(uri, file)
            if (!name.endsWith(".zip", ignoreCase = true)) { take(name, file); continue }
            try {
                ZipFile(file).use { zip ->
                    zip.entries().asSequence().filter { !it.isDirectory }.take(5000).forEachIndexed { index, entry ->
                        if (entry.name.substringAfterLast('.', "").lowercase() !in endings || entry.size > LARGEST) { ignored++; return@forEachIndexed }
                        val out = File(folder, "${file.name}-$index")
                        zip.getInputStream(entry).use { from -> out.outputStream().use { to -> limited(from, to) } }
                        take(entry.name, out)
                    }
                }
            } catch (_: IOException) {
                ignored++
            }
            file.delete()
        }
        found.forEach(::match)
        return Scan(found, ignored)
    }

    /** A zip can claim one size and hold another. */
    private fun limited(from: java.io.InputStream, to: java.io.OutputStream) {
        val buffer = ByteArray(1 shl 16)
        var left = LARGEST + 1
        while (left > 0) {
            val count = from.read(buffer, 0, minOf(left, buffer.size.toLong()).toInt())
            if (count < 0) break
            to.write(buffer, 0, count)
            left -= count
        }
    }

    fun discard() { folder.deleteRecursively() }

    private fun ends(file: File): Boolean = file.length() > 122 && java.io.RandomAccessFile(file, "r").use {
        it.seek(file.length() - footerEnd.size)
        ByteArray(footerEnd.size).also(it::readFully).contentEquals(footerEnd)
    }

    private fun words(name: String) = name.lowercase().replace(Regex("""\([^)]*\)|\[[^\]]*]"""), " ").split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() }

    /** 1 for the game's own file name, 0.95 for the same words, otherwise the share of words in common. */
    internal fun score(save: String, game: Game): Float {
        val stem = save.substringBeforeLast('.')
        val names = listOf(game.originalName, game.title)
        if (names.any { it.equals(stem, ignoreCase = true) }) return 1f
        val mine = words(stem)
        if (mine.isEmpty()) return 0f
        val little = setOf("the", "a", "of")
        return names.maxOf { name ->
            val its = words(name)
            val a = mine.toSet() - little
            val b = its.toSet() - little
            if (its == mine) 0.95f else if (a.isEmpty() || b.isEmpty()) 0f else 2f * (a intersect b).size / (a.size + b.size)
        }
    }

    private fun match(one: Found) {
        val scored = Library.games.filter { it.system in one.systems }.map { it to score(one.name, it) }.sortedByDescending { it.second }
        one.likely = scored.map { it.first }
        val best = scored.filter { it.second >= 0.95f }
        val exact = best.filter { it.second == 1f }
        one.sure = (exact.singleOrNull() ?: best.singleOrNull())?.first
    }

    /** Where a game's emulator looks for its save. melonDS keeps its own file in the game's folder. */
    private fun target(game: Game) = if (game.system == GameSystem.Ds) File(filesDir, "Saves/${game.id}/${game.id}.sav") else savesOf(game)

    fun replaces(game: Game) = target(game).exists()

    /** Puts each save in place, after a backup of those games' saves. Says how many went in. */
    suspend fun commit(chosen: Map<Found, Game>): Int = quietly {
        val games = chosen.values.distinctBy { it.id }
        SaveBackup.before("save import", games)
        for ((one, game) in chosen) {
            val data = one.data.readBytes().let { if (game.system == GameSystem.Ds) round(it) else it }
            SaveStates.setAside(game.id)
            replace(target(game)) { it.writeBytes(data) }
        }
        discard()
        chosen.size
    }

    /** No DeSmuME footer, and a size that is a power of two: a few bytes over are cut, anything else filled as erased memory is. */
    internal fun round(data: ByteArray): ByteArray {
        val at = if (data.size > footer.size) (maxOf(0, data.size - 512)..data.size - footer.size).firstOrNull { from -> footer.indices.all { data[from + it] == footer[it] } } else null
        val raw = if (at != null) data.copyOf(at) else data
        val size = raw.size
        if (size == 0 || size and (size - 1) == 0) return raw
        val floor = Integer.highestOneBit(size)
        if (floor >= 512 && size - floor <= 1024) return raw.copyOf(floor)
        return raw.copyOf(floor * 2).also { it.fill(0xFF.toByte(), size, it.size) }
    }
}
