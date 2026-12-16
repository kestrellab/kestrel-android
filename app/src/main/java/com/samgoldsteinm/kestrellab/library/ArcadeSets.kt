package com.samgoldsteinm.kestrellab.library

import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.system.Os
import android.system.OsConstants
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import com.samgoldsteinm.kestrellab.KestrelApp
import com.samgoldsteinm.kestrellab.emulation.AppLog
import java.io.File
import java.util.zip.Inflater
import java.util.zip.InflaterInputStream
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * One MAME ROM set the arcade core runs, from assets/arcade/arcade_games.json: the iPhone's and the PC's game list, made by
 * the iPhone's Tools/arcade/make_game_list.py from MAME's own list for the drivers built into the core (cores/build-mame.sh).
 */
class ArcadeSet(
    val title: String,
    val parent: String?,
    /** The BIOS set it runs on (neogeo). */
    val bios: String?,
    /** False for BIOS and device sets, which are not games. */
    val isGame: Boolean,
    /** Device sets with ROMs of their own that the game needs (qsound_hle, namco51...). */
    val devices: List<String>,
    /** The CRC-32s of the ROMs the set needs. */
    val crcs: Set<Int>,
    /** CHD disc images it needs (CPS3 discs), and those of them MAME has no good dump of. */
    val discs: List<String>,
    val undumped: List<String>,
    /** MAME's driver status: g good, i imperfect, p preliminary. */
    val status: String?,
    /** The screen's rotation in degrees: 90 and 270 are upright screens. */
    val rotation: Int,
    /** Buttons per player (MAME's count, 1 to 6 shown) and players. */
    val buttons: Int,
    val players: Int,
    /** Whether MAME can keep the game's place. */
    val states: Boolean,
    /** Controls other than a joystick (dial, paddle, lightgun...). */
    val controls: String?,
    val year: String?,
    val maker: String?,
) {
    val vertical get() = rotation == 90 || rotation == 270
}

/**
 * Arcade ROM sets: MAME's (the Arcade console), and those of Sega's NAOMI and Sammy's Atomiswave, which Flycast runs. The
 * iPhone's ArcadeSets, ArcadeDisks and NaomiSets, and the PC's ArcadeSets.
 *
 * Both emulators open a game by its set name (the zip's name) and look for its parent set beside it; MAME also looks in
 * System files' mame/bios and mame/roms. The player's files stay where they are, under any name: before a game starts, a
 * folder in the app's cache gets links to the game, its parent, BIOS and device sets and its discs under MAME's names
 * (links to the open files themselves, so nothing is copied; a copy only for a file that can't be linked so).
 * Only the player's own files: none is ever included or fetched.
 */
object ArcadeSets {
    private class Table(val mame: String, val sets: Map<String, ArcadeSet>)

    private val table: Table by lazy {
        val text = runCatching { KestrelApp.context.assets.open("arcade/arcade_games.json").use { String(it.readBytes(), Charsets.UTF_8) } }.getOrNull()
            ?: return@lazy Table("", emptyMap())
        val root = Json.parseToJsonElement(text).jsonObject
        val sets = HashMap<String, ArcadeSet>()
        for ((name, value) in root["sets"]!!.jsonObject) {
            val item = value as JsonObject
            fun text(key: String) = item[key]?.jsonPrimitive?.contentOrNull
            fun number(key: String) = item[key]?.jsonPrimitive?.intOrNull
            fun words(key: String) = text(key)?.split(' ')?.filter { it.isNotEmpty() }.orEmpty()
            sets[name] = ArcadeSet(text("t") ?: name, text("p"), text("b"), text("x") == null, words("d"),
                words("c").mapTo(HashSet()) { java.lang.Long.parseLong(it, 16).toInt() }, words("h"), words("u"), text("s"),
                number("r") ?: 0, (number("k") ?: 2).coerceIn(1, 6), number("n") ?: 2, number("v") == 1, text("i"), text("y"), text("m"))
        }
        Table(root["mame"]?.jsonPrimitive?.contentOrNull.orEmpty(), sets)
    }

    val sets: Map<String, ArcadeSet> get() = table.sets
    /** The MAME version the core and its list come from. ROM sets must match it. */
    val mameVersion: String get() = table.mame

    /** Which sets each ROM belongs to, by its CRC-32. */
    private val setsByCrc: Map<Int, List<String>> by lazy {
        val index = HashMap<Int, MutableList<String>>()
        for ((name, set) in sets) for (crc in set.crcs) index.getOrPut(crc) { mutableListOf() } += name
        index
    }

    /** A set MAME knows: its driver and title. */
    class KnownSet(val name: String, val driver: String, val title: String)

    /** Every MAME set that takes coins, not only those the core runs (the iPhone's mame_all_sets.bin, raw deflate). */
    private val allSets: Map<String, KnownSet> by lazy {
        val sets = HashMap<String, KnownSet>()
        runCatching {
            InflaterInputStream(KestrelApp.context.assets.open("arcade/mame_all_sets.bin"), Inflater(true)).bufferedReader(Charsets.UTF_8).useLines { lines ->
                for (line in lines) {
                    if (line.startsWith("#")) continue
                    val fields = line.split('\t', limit = 4)
                    if (fields.size == 4) sets[fields[0]] = KnownSet(fields[0], fields[1], fields[3])
                }
            }
        }
        sets
    }

    /** The NAOMI and Atomiswave boards' BIOS sets, by MAME's names (Flycast's naomi_roms.cpp). The player's own. */
    val naomiBiosNames = listOf("naomi", "naomi2", "naomigd", "hod2bios", "f355dlx", "f355bios", "airlbios", "awbios")

    /** The systems whose games are ROM sets: the zip is the game, opened by its emulator as it is, never unpacked. */
    val systems = setOf(GameSystem.Arcade, GameSystem.Naomi, GameSystem.Atomiswave)

    /** The set name in a file's name. The American Laser Games BIOS is often found as algbios.zip. */
    fun stem(name: String): String = name.substringAfterLast('/').substringBeforeLast('.').lowercase().let { if (it == "algbios") "alg_bios" else it }

    private fun isZip(name: String) = name.endsWith(".zip", ignoreCase = true)

    /** Whether only a console uses this file type: an archive with one inside is a console game, whatever its name. */
    private fun isConsoleFile(name: String): Boolean {
        val ending = name.substringAfterLast('.', "").lowercase()
        return ending !in setOf("", "bin", "rom", "img", "prg", "int", "min", "cv", "col", "abs", "o", "sg", "ws", "gb", "md", "neo", "chd") &&
            (GameSystem.forName(name) != null || ending in Discs.extensions)
    }

    // ---- Which set a file is ----------------------------------------------------------------------------------------

    /** The set an archive is: by its name, else by its ROMs' checksums ("Robotron 2084.zip"). Null when it's neither. */
    fun name(fileName: String, items: List<Library.ZipItem>): String? =
        if (!isZip(fileName)) null else stem(fileName).takeIf { it in sets } ?: byContents(items)

    /** Two or more files, at least half of them ROMs of one set, and nothing only a console uses. */
    private fun byContents(items: List<Library.ZipItem>): String? {
        if (items.size < 2 || items.any { isConsoleFile(it.name) }) return null
        val counts = HashMap<String, Int>()
        for (item in items) setsByCrc[item.crc]?.forEach { counts[it] = (counts[it] ?: 0) + 1 }
        // The most matching ROMs; on a tie a game before a BIOS set, then the shorter (parent) name.
        val best = counts.entries.sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenByDescending { sets[it.key]!!.isGame }
            .thenBy { it.key.length }.thenBy { it.key }).firstOrNull() ?: return null
        return best.key.takeIf { best.value >= 2 && best.value * 2 >= items.size }
    }

    /**
     * The set the core knows this archive as. Its name is a MAME set's and it holds a ROM of that set, so a zipped console
     * game that shares a set's name ("pacman.zip") isn't one. `strict` takes nothing on its name alone.
     */
    private fun recognised(fileName: String, items: List<Library.ZipItem>, strict: Boolean): String? {
        val name = name(fileName, items) ?: return null
        // The set's own ROMs, or its clones' for a merged parent set.
        val known = HashSet(sets[name]!!.crcs).apply { sets.values.filter { it.parent == name }.forEach { addAll(it.crcs) } }
        if (items.any { it.crc in known }) return name
        // Named after the set, with ROMs from another MAME version: the name decides when it holds several files and none
        // that only a console or a PC program uses.
        return name.takeIf { !strict && items.size >= 2 && items.none { isConsoleFile(it.name) || it.name.substringAfterLast('.', "").lowercase() in setOf("exe", "com", "bat") } }
    }

    /** A NAOMI or Atomiswave game's set, by the archive's name (BIOS sets left out). */
    private fun naomiSet(fileName: String): KnownSet? =
        if (!isZip(fileName) || stem(fileName) in naomiBiosNames) null
        else allSets[stem(fileName)]?.takeIf { it.driver == "naomi" || it.driver == "dc_atomiswave" }

    /** What a zip is, for the library. */
    sealed class Kind {
        /** A game for one of the arcade systems. */
        class Game(val system: GameSystem, val set: String) : Kind()
        /** A BIOS or device set (neogeo.zip, qsound_hle.zip): MAME reads it for the games that need it. */
        class Support(val set: String) : Kind()
        /** A NAOMI or Atomiswave board's BIOS (naomi.zip, awbios.zip): Flycast reads it from the dc folder. */
        class BoardBios(val set: String) : Kind()
    }

    /** What a zip is by its name and its files, or null when it is none of these (a zip of console games). */
    fun kind(fileName: String, items: List<Library.ZipItem>, strict: Boolean = false): Kind? = runCatching {
        if (!isZip(fileName) || items.isEmpty()) return null
        if (stem(fileName) in naomiBiosNames && items.none { isConsoleFile(it.name) }) return Kind.BoardBios(stem(fileName))
        naomiSet(fileName)?.let { naomi ->
            if (items.size < (if (strict) 2 else 1) || items.any { isConsoleFile(it.name) }) return null
            return Kind.Game(if (naomi.driver == "dc_atomiswave") GameSystem.Atomiswave else GameSystem.Naomi, naomi.name)
        }
        val name = recognised(fileName, items, strict) ?: return null
        if (sets[name]!!.isGame) Kind.Game(GameSystem.Arcade, name) else Kind.Support(name)
    }.getOrNull()

    /** MAME's title, as its game list has it: what cover art is filed under. Null for anything else. */
    fun fullTitle(fileName: String, set: String?, system: GameSystem): String? = when (system) {
        // A Neo Geo set filed under the Neo Geo keeps MAME's title, which its cover is filed under too.
        GameSystem.Arcade, GameSystem.NeoGeo -> (set ?: stem(fileName).takeIf { it in sets })?.let { sets[it]?.title }
        GameSystem.Naomi, GameSystem.Atomiswave -> naomiSet(fileName)?.title
        else -> null
    }

    /** The title for the library, without the region and revision after it ("Street Fighter II: The World Warrior"). */
    fun title(fileName: String, set: String?, system: GameSystem): String? {
        val full = fullTitle(fileName, set, system) ?: return null
        return full.replace(Regex("""\s*\([^()]*\)"""), "").trim().ifEmpty { full }
    }

    /** For an arcade set MAME knows that the core here doesn't include: a sentence for the player. Null for anything else. */
    fun notIncluded(fileName: String, items: List<Library.ZipItem>): String? {
        if (!isZip(fileName) || stem(fileName) in sets || naomiSet(fileName) != null) return null
        val set = allSets[stem(fileName)] ?: return null
        if (items.size < 2 || items.any { isConsoleFile(it.name) }) return null
        return "${set.title} (${fileName.substringAfterLast('/')}) is an arcade game that Kestrel Lab's MAME doesn't include."
    }

    // ---- The player's BIOS sets, device sets and discs -----------------------------------------------------------------

    /** BIOS and device sets for MAME, where it looks (System files' mame/bios). */
    val biosFolder get() = File(SystemFiles.folder, "mame/bios")
    /** Discs for MAME, each in a folder named after its set: mame/roms/sfiii3/cap-33s-2.chd. */
    val romsFolder get() = File(SystemFiles.folder, "mame/roms")
    /** The NAOMI and Atomiswave BIOS sets, where Flycast looks (its system folder's dc folder). */
    val boardBiosFolder get() = File(SystemFiles.folder, "dc")
    /** The player's GD-ROM disc images for NAOMI games, by MAME's names (gdl-0001.chd). */
    val naomiDiscs get() = File(SystemFiles.folder, "NAOMI/disks")

    /** Everything the player added for MAME and for the boards, as paths in System files. */
    fun installed(): List<String> {
        val root = SystemFiles.folder
        val zips = listOf(biosFolder, boardBiosFolder).flatMap { folder -> folder.listFiles { f -> f.isFile && isZip(f.name) }.orEmpty().toList() }
            .filter { it.parentFile == biosFolder || stem(it.name) in naomiBiosNames }
        val discs = romsFolder.listFiles { f -> f.isDirectory }.orEmpty().flatMap { it.listFiles { f -> f.name.endsWith(".chd", true) }.orEmpty().toList() } +
            naomiDiscs.listFiles { f -> f.name.endsWith(".chd", true) }.orEmpty()
        return (zips + discs).map { it.relativeTo(root).invariantSeparatorsPath }.sorted()
    }

    /**
     * For Settings › System files: each BIOS and device set and disc kept for the arcade games, and a line saying what they
     * are when there is none yet. The boards' BIOS sets are in SystemFiles' own list.
     */
    fun systemFiles(): List<SystemFile> {
        val kept = installed().filter { !it.startsWith("dc/") }.map { path ->
            val name = path.substringAfterLast('/')
            val system = if (path.startsWith("NAOMI/")) GameSystem.Naomi else GameSystem.Arcade
            val about = when {
                name.endsWith(".chd", true) -> if (system == GameSystem.Naomi) "A GD-ROM game's disc" else "The disc of ${path.substringAfter("mame/roms/").substringBefore('/')}"
                else -> sets[stem(name)]?.title ?: "An arcade BIOS or device set"
            }
            SystemFile(path, system, false, about)
        }
        val none = SystemFile("Arcade BIOS and device sets", GameSystem.Arcade, false,
            "From MAME $mameVersion, with MAME's names (neogeo.zip, qsound_hle.zip…). Add them here or like games: a game that needs one says which")
        return kept.ifEmpty { listOf(none) }
    }

    /** A GD-ROM disc image named as MAME names them (gdl-0001.chd, gds-0007.chd). */
    fun isNaomiDisc(name: String) = Regex("""^gd[lst]-\d{4}[a-z]?\.chd$""", RegexOption.IGNORE_CASE).matches(name.substringAfterLast('/'))

    /** A set and its parents, nearest first. */
    private fun lineage(name: String): List<String> {
        val chain = mutableListOf<String>()
        var next: String? = name
        while (next != null && next !in chain) { val set = sets[next] ?: break; chain += next; next = set.parent }
        return chain
    }

    /** Every other set a game reads ROMs from: its parents, their BIOS, and its device sets. */
    private fun needs(name: String): List<String> {
        val chain = lineage(name)
        return (chain.drop(1) + chain.mapNotNull { sets[it]!!.bios } + sets[name]!!.devices.filter { sets[it]?.crcs?.isNotEmpty() == true })
            .filter { it != name }.distinct()
    }

    /** The sets whose folders should hold a disc: for each game that names it, the oldest ancestor that names it too. */
    private val discOwners: Map<String, List<String>> by lazy {
        val owners = HashMap<String, MutableList<String>>()
        for ((name, set) in sets) if (set.isGame) for (disc in set.discs) {
            val owner = lineage(name).takeWhile { member -> sets[member]!!.discs.any { it.equals(disc, true) } }.last()
            val list = owners.getOrPut(disc.lowercase()) { mutableListOf() }
            if (owner !in list) list += owner
        }
        owners
    }

    /** The disc a CHD is and the sets it is for: by MAME's name (cap-33s-2.chd), or the only disc of the set its folder is named after. */
    fun discPlacement(name: String, folder: String): Pair<String, List<String>>? {
        if (!name.endsWith(".chd", true)) return null
        var disc = stem(name)
        if (disc !in discOwners) {
            val set = sets[folder.lowercase()]?.takeIf { it.isGame && it.discs.size == 1 } ?: return null
            disc = set.discs[0].lowercase()
        }
        return disc to discOwners[disc]!!
    }

    /** A disc image an arcade game needs, rather than a console's disc: kept by the player, and read when its game starts. */
    fun isDisc(name: String, folder: String) = discPlacement(name, folder) != null || isNaomiDisc(name)

    /**
     * Keeps a BIOS or device set, a board's BIOS, or a disc, where its emulator looks. Returns the name it is kept under,
     * or null when it is none of these. Off the main thread.
     */
    fun install(uri: Uri, name: String, folder: String = ""): String? {
        val resolver = KestrelApp.context.contentResolver
        val target = when {
            isNaomiDisc(name) -> File(naomiDiscs, name.substringAfterLast('/').lowercase())
            name.endsWith(".chd", true) -> discPlacement(name, folder)?.let { (disc, owners) -> File(romsFolder, "${owners[0]}/$disc.chd") } ?: return null
            else -> {
                val items = runCatching { Library.zipItems(uri) }.getOrNull() ?: return null
                when (val kind = kind(name, items)) {
                    is Kind.Support -> File(biosFolder, "${kind.set}.zip")
                    is Kind.BoardBios -> File(boardBiosFolder, "${kind.set}.zip")
                    else -> return null
                }
            }
        }
        target.parentFile?.mkdirs()
        val part = File(target.path + ".part")
        resolver.openInputStream(uri)?.use { input -> part.outputStream().use { input.copyTo(it, 1 shl 16) } } ?: return null
        if (!part.renameTo(target)) { part.delete(); return null }
        // The same disc for another set (a clone that names it too): its own copy, as there are no links in System files.
        if (target.extension == "chd" && target.parentFile?.parentFile == romsFolder) {
            discPlacement(name, folder)?.second?.drop(1)?.forEach { other ->
                val more = File(romsFolder, "$other/${target.name}")
                if (!more.exists()) runCatching { more.parentFile?.mkdirs(); Os.symlink(target.path, more.path) }
            }
        }
        SystemFiles.arrived()
        return target.relativeTo(SystemFiles.folder).invariantSeparatorsPath
    }

    // ---- The library's sets, and what a game reads -------------------------------------------------------------------

    /** The zips' lists of files, by where the zip is, its size and when it changed: read once. */
    private val listings = java.util.concurrent.ConcurrentHashMap<String, List<Library.ZipItem>>()

    fun items(uri: Uri, size: Long): List<Library.ZipItem>? {
        val key = "$uri|$size"
        listings[key]?.let { return it }
        return runCatching { Library.zipItems(uri) }.getOrNull()?.also { listings[key] = it }
    }

    /** The set a library game is. */
    fun setOf(game: Game): String? = when (game.system) {
        GameSystem.Arcade -> stem(game.fileName).takeIf { it in sets } ?: items(Uri.parse(game.uri), game.size)?.let { byContents(it) }
        GameSystem.Naomi, GameSystem.Atomiswave -> naomiSet(game.fileName)?.name
        else -> null
    }

    /** A game's set, as the game page and the touch buttons need it; null for any other game. */
    fun setFor(game: Game): ArcadeSet? = if (game.system == GameSystem.Arcade) setOf(game)?.let { sets[it] } else null

    /** Where a file is: one of the player's (by its address) or one in System files. */
    private class Source(val uri: Uri?, val file: File?, val inPlace: Boolean)

    private fun exists(uri: Uri): Boolean = runCatching {
        KestrelApp.context.contentResolver.openFileDescriptor(uri, "r")?.use { true } ?: false
    }.getOrDefault(false)

    /** Where a set is, and whether it is where MAME finds it by itself. */
    private fun find(set: String, game: Game): Source? {
        Discs.beside(Uri.parse(game.uri), "$set.zip")?.takeIf(::exists)?.let { return Source(it, null, true) }
        for (folder in listOf(biosFolder, romsFolder)) File(folder, "$set.zip").takeIf { it.isFile }?.let { return Source(null, it, true) }
        // The arcade BIOS added for the Neo Geo serves both.
        if (set == "neogeo") File(SystemFiles.folder, "neogeo.zip").takeIf { it.isFile }?.let { return Source(null, it, false) }
        val other = Library.games.firstOrNull { it.system == GameSystem.Arcade && it.id != game.id && setOf(it) == set } ?: return null
        return Source(Uri.parse(other.uri), null, false)
    }

    private fun listingOf(source: Source): List<Library.ZipItem>? =
        source.file?.let { items(Uri.fromFile(it), it.length()) } ?: source.uri?.let { items(it, -1) }

    /** What an arcade game still needs, for its page and for when it doesn't start. Null when nothing is missing. Off the main thread. */
    fun missing(game: Game): String? {
        if (game.system != GameSystem.Arcade) return null
        return runCatching {
            val name = setOf(game) ?: return null
            val own = items(Uri.parse(game.uri), game.size) ?: return null
            val present = own.mapTo(HashSet()) { it.crc }
            val required = HashSet(sets[name]!!.crcs)
            val absent = mutableListOf<String>()
            for (set in needs(name)) {
                // A BIOS set's own ROMs count too: a game's archive never holds them.
                if (!sets[set]!!.isGame) required += sets[set]!!.crcs
                val found = find(set, game)
                if (found == null) absent += set else listingOf(found)?.forEach { present += it.crc } ?: return null
            }
            val missing = required.count { it !in present }
            val lines = mutableListOf<String>()
            if (missing > 0) {
                lines += "$missing of its ${required.size} ROM files are missing or don't match MAME $mameVersion, so it may not start."
                if (absent.isNotEmpty()) lines += "It also needs ${absent.joinToString { "$it.zip (${sets[it]!!.title})" }}. Add it like a game, or in Settings › System files."
            }
            val discs = sets[name]!!.discs.filter { disc -> discFor(name, disc, game) == null }
            if (discs.isNotEmpty()) lines += if (discs.all { it in sets[name]!!.undumped }) "MAME has no good dump of this game's laserdisc yet, so it can't run."
                else "It also needs its disc image, ${discs.joinToString { "$it.chd" }}. Add it in Settings › System files, or keep it in a folder named ${name} beside the game."
            lines.joinToString(" ").ifEmpty { null }
        }.onFailure { AppLog.write("game", "arcade: ${game.fileName}: ${it.message}") }.getOrNull()
    }

    /** The BIOS and device sets an arcade game needs that are nowhere to be found. Empty when none is missing. */
    fun missingSupport(game: Game): List<String> = runCatching {
        val name = setOf(game) ?: return emptyList()
        needs(name).filter { !sets[it]!!.isGame && find(it, game) == null }
    }.getOrDefault(emptyList())

    /** A disc of the game: in a folder named after one of its sets beside it, beside it, or in System files. */
    private fun discFor(name: String, disc: String, game: Game): Source? {
        val own = Uri.parse(game.uri)
        for (set in lineage(name)) {
            Discs.beside(own, "$set/$disc.chd")?.takeIf(::exists)?.let { return Source(it, null, true) }
            File(romsFolder, "$set/$disc.chd").takeIf { it.exists() }?.let { return Source(null, it, true) }
        }
        return Discs.beside(own, "$disc.chd")?.takeIf(::exists)?.let { Source(it, null, false) }
    }

    /** The game page's notes for an arcade game: MAME's own marks for a driver that isn't finished. */
    fun notes(game: Game): List<String> {
        val set = setFor(game) ?: return emptyList()
        return listOfNotNull(
            "MAME marks this game's emulation as imperfect: some of its sound or graphics may be wrong.".takeIf { set.status == "i" },
            "MAME lists this game as not fully working yet.".takeIf { set.status == "p" },
            "This game uses a ${set.controls}, which the touch buttons and a controller only stand in for.".takeIf { set.controls != null && set.controls != "joy" },
            "MAME can't keep this game's place: save states don't work for it.".takeIf { !set.states })
    }

    /** The message for an arcade game its emulator couldn't start. */
    fun loadProblem(game: Game): String {
        if (game.system != GameSystem.Arcade) return "${game.title} couldn't start. Check that its board's BIOS (naomi.zip, awbios.zip…) is in Settings › System files, " +
            "with its disc if it's a GD-ROM game, and that ${game.fileName} has MAME's name for the game."
        if (setOf(game) == null) return "MAME $mameVersion doesn't know a game called ${game.fileName}. Arcade games are zips named the way MAME names them (sf2.zip, mslug.zip)."
        return "${game.title} couldn't start. " + (missing(game) ?: "The ROM set may be from a different MAME version (this one runs $mameVersion sets) or damaged.")
    }

    // ---- Starting a game ---------------------------------------------------------------------------------------------

    private val stage get() = File(KestrelApp.context.cacheDir, "Arcade")
    /** The player's files held open while their game is played, so the links to them work. */
    private val held = mutableListOf<ParcelFileDescriptor>()

    /**
     * The file the emulator opens: the game's, in a folder of the app's cache, with everything it needs beside it under
     * MAME's names. Null when the game's file can't be opened. Off the main thread; [release] when the game ends.
     */
    @Synchronized
    fun prepare(game: Game): File? {
        release()
        val folder = stage.apply { clear(this); mkdirs() }
        val own = Uri.parse(game.uri)
        val name = setOf(game) ?: stem(game.fileName)
        val plan = LinkedHashMap<String, Source>()
        plan["$name.zip"] = Source(own, null, true)
        when (game.system) {
            GameSystem.Arcade -> if (name in sets) {
                for (set in needs(name)) find(set, game)?.let { found ->
                    // MAME finds those in System files itself; the Neo Geo's neogeo.zip isn't there.
                    if (found.file == null || !found.inPlace) plan["$set.zip"] = found
                }
                for (set in lineage(name)) for (disc in sets[set]!!.discs) discFor(name, disc, game)?.takeIf { it.uri != null }?.let { plan["$set/$disc.chd"] = it }
            }
            else -> {
                // Which set is a NAOMI game's parent is only in Flycast's own list, so every NAOMI and Atomiswave set comes along.
                for (other in Library.games) if (other.id != game.id && other.system in setOf(GameSystem.Naomi, GameSystem.Atomiswave))
                    naomiSet(other.fileName)?.let { plan.putIfAbsent("${it.name}.zip", Source(Uri.parse(other.uri), null, false)) }
                // GD-ROM games: their discs in the set's folder, where Flycast looks: beside the game, or in System files.
                naomiDiscs.listFiles { f -> f.name.endsWith(".chd", true) }?.forEach { plan["$name/${it.name.lowercase()}"] = Source(null, it, false) }
                // A disc kept in the set's folder beside the zip, by MAME's names for them.
                discNamesBeside(own, name).forEach { (path, uri) -> plan["$name/${path.lowercase()}"] = Source(uri, null, false) }
            }
        }
        var linked = 0
        var copied = 0
        for ((path, source) in plan) {
            val target = File(folder, path).apply { parentFile?.mkdirs() }
            if (source.file != null) { Os.symlink(source.file.absolutePath, target.path); linked++; continue }
            val uri = source.uri ?: continue
            if (link(uri, target)) linked++
            else if (copy(uri, target)) copied++
            else if (path == "$name.zip") { AppLog.write("game", "arcade: ${game.fileName} can't be opened"); return null }
        }
        AppLog.write("game", "arcade: ${game.fileName} starts as $name.zip, with ${plan.size - 1} more files beside it ($linked linked, $copied copied)")
        return File(folder, "$name.zip")
    }

    /** NAOMI GD-ROM discs named as MAME names them, in the set's folder beside the game. */
    private fun discNamesBeside(own: Uri, set: String): List<Pair<String, Uri>> {
        if (own.scheme == "file") return File(File(own.path!!).parentFile, set).listFiles { f -> isNaomiDisc(f.name) }.orEmpty().map { it.name to Uri.fromFile(it) }
        return runCatching {
            if (!DocumentsContract.isTreeUri(own)) return emptyList()
            val id = DocumentsContract.getDocumentId(own)
            val cut = maxOf(id.lastIndexOf('/'), id.lastIndexOf(':'))
            if (cut < 0) return emptyList()
            val folder = id.substring(0, cut + 1) + set
            val found = mutableListOf<Pair<String, Uri>>()
            KestrelApp.context.contentResolver.query(DocumentsContract.buildChildDocumentsUriUsingTree(own, folder),
                arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)?.use {
                while (it.moveToNext()) {
                    val name = it.getString(1) ?: continue
                    if (isNaomiDisc(name)) found += name to DocumentsContract.buildDocumentUriUsingTree(own, it.getString(0))
                }
            }
            found
        }.getOrDefault(emptyList())
    }

    /** A link to the open file, through this process's own file descriptor: nothing is copied. False when it can't be read so. */
    private fun link(uri: Uri, target: File): Boolean = runCatching {
        val pfd = KestrelApp.context.contentResolver.openFileDescriptor(uri, "r") ?: return false
        if (!OsConstants.S_ISREG(Os.fstat(pfd.fileDescriptor).st_mode)) { pfd.close(); return false }
        held += pfd
        Os.symlink("/proc/self/fd/${pfd.fd}", target.path)
        // Read through the link as the emulator will: a zip starts with "PK", a disc image with "MComprHD".
        val first = target.inputStream().use { it.read() }
        first >= 0
    }.getOrDefault(false)

    private fun copy(uri: Uri, target: File): Boolean = runCatching {
        target.delete()
        KestrelApp.context.contentResolver.openInputStream(uri)?.use { input -> target.outputStream().use { input.copyTo(it, 1 shl 16) } } != null
    }.getOrDefault(false)

    /** Empties a folder without following its links: a link to a closed file's number may lead anywhere now. */
    private fun clear(folder: File) {
        folder.list()?.forEach { name ->
            val path = File(folder, name)
            val link = runCatching { OsConstants.S_ISLNK(Os.lstat(path.path).st_mode) }.getOrDefault(true)
            if (!link && path.isDirectory) clear(path)
            path.delete()
        }
    }

    /** Closes the player's files held open for the last game, and its links. */
    @Synchronized
    fun release() {
        if (held.isEmpty()) return
        // The links first, while the numbers they name are still these files.
        clear(stage)
        held.forEach { runCatching { it.close() } }
        held.clear()
    }

    /** The buttons the touch layout shows for the game being played (MAME's count for it), and whether its screen stands upright. */
    var playingButtons by mutableIntStateOf(6)
        private set

    /** On the main thread, as a game starts: by the set's name only, so nothing is read. */
    fun playing(game: Game?) {
        playingButtons = when (game?.system) {
            GameSystem.Arcade -> sets[stem(game.fileName)]?.buttons ?: 6
            GameSystem.Atomiswave -> 5
            else -> 6
        }
    }

    /** The name MAME keeps an arcade game's NVRAM under (its set's), by the file's name only; null for any other game. */
    fun nvramName(game: Game): String? = if (game.system == GameSystem.Arcade) stem(game.fileName) else null

    /**
     * An arcade game in an online room (docs/online-cores.md, "arcade"): `mame:<set>:` and the SHA-256 of the CRC-32s MAME's
     * list gives for the set and the sets it reads (parent, BIOS, devices) that are among the player's files, sorted, each
     * as eight lower-case hex digits and a line feed. Files MAME doesn't read, and how the sets are zipped or named, don't
     * count. Null when the set's own zip can't be read. Off the main thread.
     */
    fun onlineKey(game: Game): String? {
        val name = setOf(game) ?: return null
        val wanted = HashSet(sets[name]!!.crcs)
        val present = HashSet<Int>()
        items(Uri.parse(game.uri), game.size)?.forEach { present += it.crc } ?: return null
        for (set in needs(name)) {
            wanted += sets[set]!!.crcs
            find(set, game)?.let(::listingOf)?.forEach { present += it.crc }
        }
        val lines = wanted.filter { it in present }.map { "%08x".format(it) }.sorted().joinToString("") { it + "\n" }
        val sha = java.security.MessageDigest.getInstance("SHA-256").digest(lines.toByteArray())
        return "mame:$name:" + sha.joinToString("") { "%02x".format(it) }
    }

    /** MAME's options for a game: upright games turned by MAME itself, no software lists, mouse or cheats (as the iPhone). */
    val mameOptions = mapOf("mame_rotation_mode" to "internal", "mame_softlists_enable" to "disabled", "mame_mouse_enable" to "disabled",
        "mame_buttons_profiles" to "disabled", "mame_cheats_enable" to "disabled", "mame_boot_to_osd" to "disabled")
}
