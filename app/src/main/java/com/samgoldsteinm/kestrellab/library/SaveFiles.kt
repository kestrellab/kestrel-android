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
 *   files/GameSystems/<id>/pcsx2/memcards/…  a PS2 game's own memory cards (the iPhone's GameMemoryCards), the same
 *                         cards ARMSX2 keeps in the game's folder here. The iPhone's earlier card for every game
 *                         (files/System/pcsx2/memcards) becomes the card of each PS2 game that has none, as the iPhone
 *                         does when such a game first starts
 *   android/…             what only this app can use: save states, and folders some emulators keep for themselves. Not
 *                         under files/, where the iPhone would copy them in and keep them for nothing
 * Games, system files and keys are never in it. Restoring matches each game by id, or else by title and console.
 */
object SaveBackup {
    val folder get() = Storage.folder(Storage.Kind.SaveBackups).apply { mkdirs() }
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
                    if (game.system == GameSystem.Ps2) ps2Cards(game).forEach { put(it, "files/GameSystems/$id/pcsx2/memcards/${it.name}") }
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

    /** A PS2 game's memory cards in its folder, as ARMSX2 names them: Mcd001.ps2, and folder cards. */
    private fun ps2Cards(game: Game): List<File> = File(filesDir, "Saves/${game.id}").listFiles { file -> isCard(file.name) }.orEmpty().sortedBy { it.name }
    private fun isCard(name: String) = Regex("""(?i)mcd\d+\.(ps2|mcd|bin)""").matches(name)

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
            val shared = mutableListOf<Pair<ZipEntry, String>>()
            val plan = zip.entries().asSequence().filter { !it.isDirectory }.mapNotNull { entry ->
                val parts = entry.name.split('/')
                if (parts.any { it.isEmpty() || it == "." || it == ".." || '\\' in it }) return@mapNotNull null
                // The iPhone's card for every PS2 game, from before each had its own: kept for the games with none (below).
                if (parts.size >= 5 && parts.take(4) == listOf("files", "System", "pcsx2", "memcards")) {
                    shared += entry to parts.drop(4).joinToString("/")
                    return@mapNotNull null
                }
                // Only these places, whatever else a file claims.
                val (id, place) = when {
                    parts.size == 3 && parts[0] == "files" && parts[1] == "Saves" && parts[2].endsWith(".sav") -> parts[2].removeSuffix(".sav").uppercase() to { game: Game -> "Saves/${game.id}.sav" }
                    // A PS2 game's own cards, in the game's folder, where ARMSX2 keeps them here (cores/patches/armsx2-0001).
                    parts.size >= 6 && parts[0] == "files" && parts[1] == "GameSystems" && parts[3] == "pcsx2" && parts[4] == "memcards" ->
                        parts[2].uppercase() to { game: Game -> if (game.system == GameSystem.Ps2) "Saves/${game.id}/${parts.drop(5).joinToString("/")}" else null }
                    parts.size >= 4 && parts[0] == "android" && parts[1] in setOf("Saves", "States") ->
                        parts[2].uppercase() to { game: Game -> "${parts[1]}/${game.id}/${parts.drop(3).joinToString("/")}" }
                    else -> return@mapNotNull null
                }
                val game = games[id]
                if (game == null) { titles[id]?.let(left::add); return@mapNotNull null }
                Triple(entry, game, place(game) ?: return@mapNotNull null)
            }.toList().let { found ->
                // Each PS2 game with no card of its own, in the backup or here, starts from the shared one.
                val carded = found.filter { (_, game, path) -> game.system == GameSystem.Ps2 && isCard(path.removePrefix("Saves/${game.id}/").substringBefore('/')) }.map { it.second.id }.toSet()
                found + games.values.distinctBy { it.id }.filter { it.system == GameSystem.Ps2 && it.id !in carded && ps2Cards(it).isEmpty() }
                    .flatMap { game -> shared.map { (entry, rest) -> Triple(entry, game, "Saves/${game.id}/$rest") } }
            }.distinctBy { it.third }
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
 * Saves made by other emulators and by the consoles' own save tools: files, or zips of files and folders. Each is matched
 * to a game and put where that game's emulator reads it (SaveFormats turns it into that emulator's form):
 *   cartridges     .sav .srm .sa1: the battery save (Saves/<id>.sav), the same raw bytes everywhere
 *   DS             .sav .dsv: melonDS's own file in the game's folder, without DeSmuME's footer, at a round size
 *   PlayStation    cards .mcr .mcd .mc .srm .gme .vmp .vgs .vm1 ...: memory card 1, which is the battery save; single
 *                  saves .mcs .psx .psv are put on that card
 *   Nintendo 64    RetroArch's combined .srm, or Mupen64Plus' .eep .sra .fla .mpk put in their places in it
 *   GameCube       .gci .gcs .sav, and every save on a whole card (.raw .gcp): Dolphin's GCI folder for slot A
 *   PS2            whole PCSX2 cards (.ps2): slot 1 (Mcd001.ps2 in the game's folder)
 *   Saturn         .bkr (inside) and .bcr (cartridge): Beetle Saturn's files, named for the game's file
 *   Dreamcast      whole VMUs (.bin .vmu): Flycast's VMU A1 for the game
 *   PSP, Vita, Wii, Wii U, 3DS: save folders in a zip, into the emulator's own folders in the game's
 * What can't be used is listed with the reason.
 */
object SaveImport {
    sealed interface Kind {
        /** What it is, for the list. */
        val what: String
        /** Two saves with the same slot for one game would write the same place: only one of them goes in. */
        val slot: String
    }
    data object Battery : Kind { override val what = "Cartridge save"; override val slot = "battery" }
    data object DsSave : Kind { override val what = "DS save"; override val slot = "battery" }
    data object Ps1Card : Kind { override val what = "PlayStation memory card"; override val slot = "battery" }
    class Ps1Single(val name: String) : Kind { override val what = "PlayStation save ($name), put on memory card 1"; override val slot = "ps1-$name" }
    data object N64Whole : Kind { override val what = "Nintendo 64 save"; override val slot = "battery" }
    class N64Piece(val part: SaveFormats.N64Part) : Kind { override val what = "Nintendo 64 ${part.label}, put in the game's save"; override val slot = "n64-${part.name}" }
    data object Ps2Card : Kind { override val what = "PS2 memory card, for slot 1"; override val slot = "ps2" }
    class GcSave(val code: String, val file: String) : Kind { override val what = "GameCube save ($code), for memory card A"; override val slot = "gci-$file" }
    data object SaturnInside : Kind { override val what = "Saturn save memory"; override val slot = "bkr" }
    data object SaturnCart : Kind { override val what = "Saturn cartridge save memory"; override val slot = "bcr" }
    data object Vmu : Kind { override val what = "Dreamcast VMU, for controller 1"; override val slot = "vmu" }
    /** A save folder, put at `place` inside the game's saves folder, replacing what is there. `code` is the game's when the path says it. */
    class Folder(val system: GameSystem, val place: String, val code: String?, label: String = "save folder") : Kind {
        override val what = "${system.label} $label"
        override val slot = "folder-$place"
    }

    class Found(val name: String, val data: File, val kind: Kind, val systems: Set<GameSystem>, val names: List<String>) {
        /** The games it may belong to, the likeliest first. */
        var likely = emptyList<Game>()
        /** Set when one game is clearly meant; otherwise the player says. */
        var sure: Game? = null
    }

    /** `left`: files that can't be used, each with the reason. `ignored`: other files, which aren't saves. */
    class Scan(val found: List<Found>, val left: List<Pair<String, String>>, val ignored: Int)

    class Done(val count: Int, val problems: List<String>)

    private val cartridges = setOf(GameSystem.GameBoy, GameSystem.GameBoyColor, GameSystem.GameBoyAdvance, GameSystem.Nes, GameSystem.Snes,
        GameSystem.PcEngine, GameSystem.WonderSwan, GameSystem.VirtualBoy, GameSystem.Jaguar, GameSystem.Genesis, GameSystem.Sg1000,
        GameSystem.MasterSystem, GameSystem.GameGear, GameSystem.ColecoVision, GameSystem.Ds)
    private const val LARGEST = 72L shl 20 // the largest PS2 card
    private const val BATTERY = 16L shl 20
    private const val UNPACKED = 1L shl 30
    private val footer = "|<--Snip above here to create a raw sav by excluding this DeSmuME savedata footer:".toByteArray()
    private val footerEnd = "|-DESMUME SAVE-|".toByteArray()
    private val folder get() = File(KestrelApp.context.cacheDir, "Import")
    /** Disc codes of the GameCube and Wii games, read once a scan needs them. */
    private var codes = mapOf<String, String>()

    private val ps1Cards = setOf("mcr", "mcd", "mc", "gme", "vmp", "vgs", "ddf", "vm1", "psm", "ps1", "mci", "srm", "sav", "bin")
    private val states = Regex("""(state\d*|st\d|ss\d|sav\d|\d{3}|savestate|oops|ppst|p2s|dst|frz|gs\d|state\.auto)""")

    /** Copies what was picked and works out which game each save is for. Away from the main thread. */
    fun scan(picked: List<Uri>, unpacked: List<Pair<String, File>> = emptyList()): Scan {
        folder.deleteRecursively()
        folder.mkdirs()
        val found = mutableListOf<Found>()
        val left = mutableListOf<Pair<String, String>>()
        var ignored = 0
        var serial = 0
        fun stage(bytes: ByteArray): File = File(folder, "s${serial++}").also { it.writeBytes(bytes) }

        fun take(name: String, file: File) {
            val plain = name.substringAfterLast('/')
            val ending = plain.substringAfterLast('.', "").lowercase()
            if (plain.startsWith("._") || plain.startsWith(".")) { ignored++; return }
            fun leave(reason: String) { left += name to reason }
            val size = file.length()
            if (size == 0L) return leave("It's empty.")
            if (size > LARGEST) {
                if (ending in setOf("sav", "srm", "ps2", "raw", "gcp", "bin")) leave("It's too large to be a save.") else ignored++
                return
            }
            val head = start(file, 0x1000)
            fun add(kind: Kind, systems: Set<GameSystem>, data: File = file, names: List<String> = listOf(plain)) { found += Found(name, data, kind, systems, names) }
            fun whole() = file.readBytes()
            // GameCube saves of every kind.
            if (ending in setOf("gci", "gcs") || ending == "sav" && String(head, 0, minOf(12, head.size), Charsets.ISO_8859_1) == "DATELGC_SAVE") {
                val gci = SaveFormats.gci(whole()) ?: return leave("This isn't a GameCube save the app can read.")
                return add(GcSave(gci.code, gci.fileName), setOf(GameSystem.GameCube), stage(gci.bytes))
            }
            if (ending in setOf("raw", "gcp")) {
                val saves = SaveFormats.cardSaves(whole()) ?: return leave("This isn't a GameCube memory card the app can read.")
                for (gci in saves) add(GcSave(gci.code, gci.fileName), setOf(GameSystem.GameCube), stage(gci.bytes), listOf(plain, String(gci.title, Charsets.ISO_8859_1) + ".x"))
                return
            }
            if (ending == "ps2" || ending in setOf("mcd", "bin") && SaveFormats.ps2Card(head, size)) {
                return if (SaveFormats.ps2Card(head, size)) add(Ps2Card, setOf(GameSystem.Ps2)) else leave("This isn't a PS2 memory card the app can read.")
            }
            when (ending) {
                "psu", "max", "cbs", "xps", "sps", "npo" -> return leave("PS2 single saves (.$ending) can't be used yet. A whole memory card (.ps2) can.")
                "vms", "vmi", "dci" -> return leave("Single Dreamcast saves (.$ending) can't be used yet. A whole VMU (.bin, .vmu) can.")
                "brm" -> return leave("Sega CD saves (.brm) can't be used: this app's Sega CD emulator keeps each save in a file of its own.")
                "smpc" -> return leave("The Saturn's clock and language setting isn't needed: the Saturn's saves are in its .bkr file.")
                "zip", "7z", "rar" -> return leave("A zip inside a zip: unzip the outer one and choose this one on its own.")
            }
            if (plain.equals("data.bin", ignoreCase = true)) return leave("Wii saves copied off a Wii (data.bin) are locked to that console. The save's folder from Dolphin (title/00010000/…/data) can be used, in a zip.")
            if (states.matches(ending)) return leave("Save states of other emulators can't be used. In-game saves can.")
            SaveFormats.n64Part(ending, size.toInt())?.let { return add(N64Piece(it), setOf(GameSystem.N64)) }
            if (ending in setOf("eep", "sra", "fla", "mpk")) return leave("This isn't a Nintendo 64 save of a size the app knows.")
            if (ending in setOf("mcs", "psx", "psv")) {
                val save = SaveFormats.ps1Single(ending, whole()) ?: return leave("This isn't a PlayStation save the app can read.")
                return add(Ps1Single(save.name), setOf(GameSystem.Ps1), stage(save.blocks), listOf(plain))
            }
            if (ending == "bkr" || ending == "bcr") {
                val inside = ending == "bkr"
                val memory = SaveFormats.saturn(whole(), if (inside) SaveFormats.SATURN_INTERNAL else SaveFormats.SATURN_CART)
                    ?: return leave("This isn't a Saturn save memory the app can read.")
                return add(if (inside) SaturnInside else SaturnCart, setOf(GameSystem.Saturn), stage(memory))
            }
            if (ending in setOf("vmu", "bin") && size == SaveFormats.VMU_SIZE.toLong() && SaveFormats.vmu(whole())) return add(Vmu, setOf(GameSystem.Dreamcast))
            if (ending == "vmu") return leave("This isn't a whole Dreamcast VMU.")
            if (ending in ps1Cards && size in SaveFormats.PS1_CARD.toLong()..SaveFormats.PS1_CARD + 3904L) {
                SaveFormats.ps1Card(whole())?.let { card -> return add(Ps1Card, setOf(GameSystem.Ps1), if (card.size.toLong() == size) file else stage(card)) }
            }
            if (ending in setOf("sav", "srm") && size == SaveFormats.N64_SIZE.toLong()) return add(N64Whole, setOf(GameSystem.N64))
            if (ending == "dsv" || ending == "sav" && ends(file)) return add(DsSave, setOf(GameSystem.Ds))
            if (ending in setOf("sav", "srm", "sa1")) return if (size <= BATTERY) add(Battery, cartridges) else leave("It's too large to be a cartridge save.")
            if (ending in setOf("mcr", "mcd", "mc", "gme", "vmp", "vgs", "ddf", "vm1", "psm", "mci")) return leave("This isn't a PlayStation memory card the app can read.")
            ignored++
        }

        /** Save folders of the consoles that keep their saves in folders; everything else, file by file. */
        fun walk(dir: File, relative: String, top: String, depth: Int) {
            if (depth > 12 || dir.name == "__MACOSX") return
            val children = dir.listFiles().orEmpty().sortedBy { it.name }
            val names = children.map { it.name }
            fun hex(text: String, count: Int) = text.length == count && text.all { it in '0'..'9' || it.lowercaseChar() in 'a'..'f' }
            val parent = dir.parentFile?.name.orEmpty()
            val grand = dir.parentFile?.parentFile?.name.orEmpty().lowercase()
            val pspName = Regex("[A-Z]{4}[0-9]{5}.*")
            val kind: Kind? = when {
                // PSP: SAVEDATA/<game ID and more>/PARAM.SFO
                pspName.matches(dir.name) && names.any { it.equals("PARAM.SFO", ignoreCase = true) } && "sce_sys" !in names ->
                    Folder(GameSystem.Psp, "PSP/SAVEDATA/${dir.name}", dir.name.take(9))
                // Vita: savedata/<title ID>/sce_sys/...
                Regex("[A-Z]{4}[0-9]{5}").matches(dir.name) && "sce_sys" in names -> Folder(GameSystem.Vita, "Vita3K/user/00/savedata/${dir.name}", dir.name)
                // Wii (Dolphin): title/00010000/<game>/data
                dir.name == "data" && hex(parent, 8) && grand in setOf("00010000", "00010001", "00010004", "00010005") ->
                    Folder(GameSystem.Wii, "User/Wii/title/$grand/${parent.lowercase()}/data", SaveFormats.wiiCode(parent))
                // 3DS (Citra, Azahar): title/00040000/<game>/data
                dir.name == "data" && hex(parent, 8) && grand in setOf("00040000", "00040002") ->
                    Folder(GameSystem.N3ds, "title/$grand/${parent.lowercase()}/data", null)
                // 3DS extra data (Citra, Azahar): extdata/00000000/<id>, as Kestrel Lab exports it
                hex(dir.name, 8) && parent == "00000000" && grand == "extdata" ->
                    Folder(GameSystem.N3ds, "extdata/00000000/${dir.name.lowercase()}", null, "extra data")
                // Wii U (Cemu): usr/save/00050000/<game>/user and meta
                hex(dir.name, 8) && parent.lowercase() == "00050000" && ("user" in names || "meta" in names) ->
                    Folder(GameSystem.WiiU, "Cemu/save/${dir.name.lowercase()}", null)
                else -> null
            }
            if (kind != null) {
                val sfo = children.firstOrNull { it.name.equals("PARAM.SFO", ignoreCase = true) } ?: File(dir, "sce_sys/param.sfo")
                val title = sfo.takeIf { it.isFile && it.length() < 1 shl 16 }?.let { SaveFormats.sfoTitle(it.readBytes()) }
                found += Found(relative, dir, kind, setOf((kind as Folder).system), listOfNotNull(title, top).map { "$it.x" })
                return
            }
            for (child in children) {
                val path = "$relative/${child.name}"
                if (child.isDirectory) walk(child, path, top, depth + 1) else if (child.isFile) take(path, child)
            }
        }

        for (uri in picked) {
            val name = nameOf(uri)
            val file = File(folder, "p${serial++}")
            copy(uri, file)
            val archive = if (name.substringAfterLast('.', "").lowercase() in Archives.endings) Archives.kind(name, start(file, 512)) ?: Archives.kind(name, ByteArray(0)) else null
            if (archive == null) { take(name, file); continue }
            val into = File(folder, "z${serial++}").apply { mkdirs() }
            if (archive == Archives.Kind.Zip) {
                if (!unzip(file, into)) left += name to "This zip can't be opened, is too large, or has a password. Add it in Settings, Add files, which asks for the password."
                else walk(into, name, name.substringBeforeLast('.'), 0)
            } else try {
                Archives.unpack(Archives.Source.of(file), archive, name, into, null, Archives.Watch(room = { folder.usableSpace }, margin = 64L shl 20))
                walk(into, name, name.substringBeforeLast('.'), 0)
            } catch (locked: Archives.Locked) {
                left += name to "It has a password. Add it in Settings, Add files, which asks for the password."
            } catch (full: Archives.Full) {
                left += name to "There isn't enough space to unpack it."
            } catch (e: IOException) {
                left += name to (if (e is Archives.Problem) e.message!! else "This archive can't be opened.")
            }
            file.delete()
        }
        // Archives Add files has unpacked already, each with its name.
        for ((name, dir) in unpacked) walk(dir, name, name.substringBeforeLast('.'), 0)
        // Folder saves of consoles with no game in the library can't go anywhere.
        val known = Library.games.map { it.system }.toSet()
        val (usable, homeless) = found.partition { it.systems.any(known::contains) }
        homeless.forEach { left += it.name to "There's no ${it.systems.first().label} game in your library. Add the game, then import again." }
        // Read from the discs only when a save says its game's code.
        codes = if (usable.none { codeOf(it.kind) != null }) emptyMap()
            else Library.games.filter { it.system == GameSystem.GameCube || it.system == GameSystem.Wii }
                .mapNotNull { game -> Discs.wiiCode(Uri.parse(game.uri))?.let { game.id to it } }.toMap()
        usable.forEach(::match)
        return Scan(usable, left, ignored)
    }

    /** Unpacks a zip, keeping only names that stay inside `into`, and stopping at a total no save comes near. */
    private fun unzip(zip: File, into: File): Boolean = try {
        ZipFile(zip).use { archive ->
            var total = 0L
            for ((index, entry) in archive.entries().asSequence().withIndex()) {
                if (index >= 20000) return false
                val parts = entry.name.replace('\\', '/').split('/').filter { it.isNotEmpty() && it != "." }
                if (parts.isEmpty() || parts.any { it == ".." }) continue
                val target = File(into, parts.joinToString("/"))
                if (entry.isDirectory) { target.mkdirs(); continue }
                target.parentFile!!.mkdirs()
                archive.getInputStream(entry).use { from ->
                    target.outputStream().use { to ->
                        val buffer = ByteArray(1 shl 16)
                        while (true) {
                            val count = from.read(buffer)
                            if (count < 0) break
                            total += count
                            if (total > UNPACKED) return false
                            to.write(buffer, 0, count)
                        }
                    }
                }
            }
            true
        }
    } catch (_: IOException) {
        false
    }

    fun discard() { folder.deleteRecursively() }

    /** A file's first bytes, as many as there are up to `count`. */
    private fun start(file: File, count: Int): ByteArray = file.inputStream().use { from ->
        val bytes = ByteArray(count)
        var have = 0
        while (have < count) {
            val read = from.read(bytes, have, count - have)
            if (read < 0) break
            have += read
        }
        bytes.copyOf(have)
    }

    private fun ends(file: File): Boolean = file.length() > 122 && java.io.RandomAccessFile(file, "r").use {
        it.seek(file.length() - footerEnd.size)
        ByteArray(footerEnd.size).also(it::readFully).contentEquals(footerEnd)
    }

    private fun words(name: String) = name.lowercase().replace(Regex("""\([^)]*\)|\[[^\]]*]"""), " ").split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() }

    /** 1 for the game's own file name, 0.95 for the same words, otherwise the share of words in common. */
    internal fun score(save: String, game: Game): Float {
        // DuckStation's cards for each game: "<game>_1.mcd", "<game>_2.mcd".
        val stem = save.substringBeforeLast('.').replace(Regex("_[12]$"), "")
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

    /** The game code a save says it belongs to, for the consoles whose discs say theirs. */
    private fun codeOf(kind: Kind) = when (kind) {
        is GcSave -> kind.code
        is Folder -> kind.code?.takeIf { kind.system == GameSystem.Wii }
        else -> null
    }

    private fun match(one: Found) {
        val games = Library.games.filter { it.system in one.systems }
        val code = codeOf(one.kind)
        val byCode = if (code == null) emptyList() else games.filter { codes[it.id]?.take(4) == code }
        val scored = games.map { game -> game to one.names.maxOf { score(it, game) } }.sortedByDescending { it.second }
        one.likely = byCode + scored.map { it.first }.filter { it !in byCode }
        val best = scored.filter { it.second >= 0.95f }
        val exact = best.filter { it.second == 1f }
        one.sure = byCode.singleOrNull() ?: if (byCode.isNotEmpty()) null else (exact.singleOrNull() ?: best.singleOrNull())?.first
    }

    // Where each emulator reads its saves.

    private fun own(game: Game) = File(filesDir, "Saves/${game.id}")
    /** The battery save; melonDS keeps its own file in the game's folder. */
    private fun battery(game: Game) = if (game.system == GameSystem.Ds) File(own(game), "${game.id}.sav") else savesOf(game)
    /** Beetle Saturn and Flycast name their files for the game's file; one already there keeps its name. */
    private fun named(game: Game, ending: String) =
        own(game).listFiles { file -> file.isFile && file.name.endsWith(ending) }?.singleOrNull() ?: File(own(game), game.originalName + ending)
    private fun ps2Card(game: Game) = own(game).listFiles { file -> file.isFile && file.name.lowercase().startsWith("mcd001.") }?.firstOrNull() ?: File(own(game), "Mcd001.ps2")
    /** Dolphin's slot A folder for the game's region: the disc's own, else the one the player chose, else one already there, else the save's. */
    private fun gcCard(game: Game, code: String): File {
        val made = File(own(game), "User/GC").listFiles()?.filter { File(it, "Card A").isDirectory }.orEmpty()
        val region = codes[game.id]?.let(SaveFormats::gcRegion) ?: SaveExport.chosenRegion(game)?.folder ?: made.singleOrNull()?.name ?: SaveFormats.gcRegion(code)
        return File(own(game), "User/GC/$region/Card A")
    }
    /** Azahar's SD card folder for the console's own two IDs: those already there, else the zeros it starts with. */
    private fun n3dsRoot(game: Game): File {
        val base = File(own(game), "Azahar/sdmc/Nintendo 3DS")
        val id0 = base.listFiles()?.singleOrNull { it.isDirectory }
        val id1 = id0?.listFiles()?.singleOrNull { it.isDirectory }
        return id1 ?: File(base, "0".repeat(32) + "/" + "0".repeat(32))
    }

    private fun target(one: Found, game: Game): File = when (val kind = one.kind) {
        is Ps2Card -> ps2Card(game)
        is GcSave -> File(gcCard(game, kind.code), kind.file)
        is SaturnInside -> named(game, ".bkr")
        is SaturnCart -> named(game, ".bcr")
        is Vmu -> named(game, ".A1.bin")
        is Folder -> if (kind.system == GameSystem.N3ds) File(n3dsRoot(game), kind.place) else File(own(game), kind.place)
        else -> battery(game)
    }

    /** The consoles whose saves come in as files here; PSP, Vita, Wii, Wii U and 3DS have Import saves on the game's page instead. */
    fun takes(system: GameSystem) = system in cartridges || system in setOf(GameSystem.Ps1, GameSystem.N64, GameSystem.Ps2, GameSystem.GameCube,
        GameSystem.Saturn, GameSystem.Dreamcast)

    /**
     * Of what a scan found, what can go into this one game, and the rest with the reason. `code`: the game's disc code
     * (GameCube, Wii), when it is known: a save for another game, or another region of it, would sit on the card unread.
     * Two saves for one place: the last one.
     */
    fun forGame(found: List<Found>, game: Game, code: String?): Pair<List<Found>, List<Pair<String, String>>> {
        val left = mutableListOf<Pair<String, String>>()
        val kept = mutableListOf<Found>()
        for (one in found) {
            val its = codeOf(one.kind)
            when {
                game.system !in one.systems -> left += one.name to "${one.kind.what.substringBefore(',')}: not a save for ${game.system.label}."
                its != null && code != null && its != code.take(4) -> left += one.name to
                    if (its.take(3) == code.take(3)) "It's a save for another region's copy of this game ($its); yours is ${code.take(4)}, which doesn't read it."
                    else "It's a save for another game ($its); this one is ${code.take(4)}."
                else -> { kept.removeAll { clash(it, one) }; kept += one }
            }
        }
        return kept to left
    }

    /** [scan], for one game: what it found that can go into it, and everything left out, with the reason. Away from the main thread. */
    fun scanFor(picked: List<Uri>, game: Game): Pair<List<Found>, List<Pair<String, String>>> {
        val scan = scan(picked)
        val code = if (game.system == GameSystem.GameCube || game.system == GameSystem.Wii) Discs.wiiCode(Uri.parse(game.uri)) else null
        val (kept, left) = forGame(scan.found, game, code)
        return kept to scan.left + left
    }

    fun replaces(one: Found, game: Game) = target(one, game).let { it.isFile || it.isDirectory && it.list().orEmpty().isNotEmpty() }

    /** Whether two saves would take the same place in one game. */
    fun clash(a: Found, b: Found) = a.kind.slot == b.kind.slot

    /** Puts each save in place, after a backup of those games' saves. Says how many went in, and what couldn't. */
    suspend fun commit(chosen: Map<Found, Game>): Done = quietly {
        val games = chosen.values.distinctBy { it.id }
        SaveBackup.before("save import", games)
        games.forEach { SaveStates.setAside(it.id) }
        var count = 0
        val problems = mutableListOf<String>()
        for ((game, mine) in chosen.entries.groupBy({ it.value }, { it.key })) {
            // Nintendo 64: one save, with the parts in their places.
            val n64 = mine.filter { it.kind is N64Whole || it.kind is N64Piece }
            if (n64.isNotEmpty()) {
                val whole = n64.lastOrNull { it.kind is N64Whole }?.data?.readBytes() ?: battery(game).takeIf { it.isFile }?.readBytes()
                val merged = SaveFormats.n64Merge(whole, n64.mapNotNull { one -> (one.kind as? N64Piece)?.let { it.part to one.data.readBytes() } })
                merged.left.forEach { part -> problems += "The ${part.label} for ${game.title} needs the game's own save first: play it once, leave it, then import again." }
                if (merged.save.isNotEmpty()) { replace(battery(game)) { it.writeBytes(merged.save) }; count += n64.size - merged.left.size }
            }
            // PlayStation: memory card 1, then the single saves put on it.
            val ps1 = mine.filter { it.kind is Ps1Card || it.kind is Ps1Single }
            if (ps1.isNotEmpty()) {
                var card = ps1.lastOrNull { it.kind is Ps1Card }?.data?.readBytes()
                    ?: battery(game).takeIf { it.isFile && it.length() == SaveFormats.PS1_CARD.toLong() }?.readBytes()?.takeIf { SaveFormats.ps1Card(it) != null }
                    ?: SaveFormats.ps1Format()
                count += ps1.count { it.kind is Ps1Card }
                for (one in ps1) {
                    val kind = one.kind as? Ps1Single ?: continue
                    val put = SaveFormats.ps1Put(card, SaveFormats.Ps1Save(kind.name, one.data.readBytes()))
                    if (put == null) problems += "${one.name} doesn't fit on ${game.title}'s memory card: it's full." else { card = put; count++ }
                }
                replace(battery(game)) { it.writeBytes(card) }
            }
            for (one in mine) {
                if (one in n64 || one in ps1) continue
                val to = target(one, game)
                when (val kind = one.kind) {
                    is Folder -> {
                        to.deleteRecursively()
                        to.parentFile!!.mkdirs()
                        if (!one.data.copyRecursively(to, overwrite = true)) throw IOException("copy")
                    }
                    is GcSave -> {
                        val gci = SaveFormats.Gci(one.data.readBytes())
                        // Dolphin reads every .gci in the folder: two of one save would clash, whatever their names.
                        to.parentFile?.listFiles { file -> file.name.endsWith(".gci", ignoreCase = true) }?.forEach { old ->
                            val head = start(old, 40)
                            if (gci.same(head)) old.delete()
                        }
                        replace(to) { it.writeBytes(gci.bytes) }
                    }
                    is DsSave, is Battery -> {
                        val data = one.data.readBytes().let { if (game.system == GameSystem.Ds) round(it) else it }
                        replace(to) { it.writeBytes(data) }
                    }
                    else -> replace(to) { part -> one.data.inputStream().use { from -> part.outputStream().use { from.copyTo(it) } } }
                }
                count++
            }
        }
        discard()
        Done(count, problems)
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
