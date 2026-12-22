package com.samgoldsteinm.kestrellab.sync

import com.samgoldsteinm.kestrellab.library.Game
import com.samgoldsteinm.kestrellab.library.GameSystem
import java.io.File
import java.io.IOException
import java.util.UUID

/**
 * The saves some emulators keep in folders of their own (PSP, Wii, Wii U, Vita, 3DS) and the memory cards (GameCube saves, a PS2
 * game's own cards), in Cloud Sync and Wi-Fi sync as the iPhone syncs them (Texel/Sync/ConsoleSave.swift, SyncSlot): each
 * save is a slot of its own, so two devices can change two of them at once.
 *
 * The PSP's, Wii's, Wii U's, Vita's and GameCube's saves belong to the console there ("console-saves", one slot each, such
 * as `psp/ULUS10041DATA`); here each game keeps its own folder of them (filesDir/Saves/<game id>/…). So a slot is read from
 * the game folders that have it (the newest copy), and put back into all of them; one that no game here has yet goes to
 * every game of that console, which each reads only its own saves from. A PS2 game's own card is the game's slot
 * (`game-ps2-card/Mcd001.ps2`), as on the iPhone. A 3DS save says which title it is for, so one that is new here goes only to
 * that game; 3DS extra data only to games that say they use it, or can't be read to tell.
 */
object ConsoleSlots {
    /** The iPhone's key for saves that belong to the console rather than one game (SyncSlot.consoleKey). */
    const val KEY = "console-saves"

    /** One part of a slot's name, as the iPhone matches it. */
    sealed interface Part {
        fun matches(name: String): Boolean
        data class Literal(val text: String) : Part { override fun matches(name: String) = name == text }
        data object Name : Part { override fun matches(name: String) = true }
        data class Hex(val length: Int) : Part {
            override fun matches(name: String) = name.length == length && name.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }
        }
        data class OneOf(val names: Set<String>) : Part { override fun matches(name: String) = name.lowercase() in names }
        data class Ending(val endings: Set<String>) : Part { override fun matches(name: String) = name.substringAfterLast('.', "").lowercase() in endings }
        /** The Vita's title id, which names its save folder. */
        data object VitaTitle : Part {
            override fun matches(name: String) = name.length in 1..32 && name.all { it in 'A'..'Z' || it in 'a'..'z' || it in '0'..'9' || it == '-' || it == '_' }
        }
        /** The card file names the PS2's emulator here opens (Mcd001.ps2). */
        data object Card : Part { override fun matches(name: String) = Regex("""(?i)mcd\d+\.(ps2|mcd|bin)""").matches(name) }
    }

    /**
     * `id` and `path` are the iPhone's; `fixed` are parts of the slot's name the folder here doesn't have (the Wii U's
     * games' "00050000"); `local` is where the saves are in a game's folder here, and `here` the parts below it.
     */
    class Rule(val id: String, val title: String, val system: GameSystem, val path: List<Part>, val single: Boolean, val local: String,
               val fixed: List<String> = emptyList(), val here: List<Part> = path.drop(fixed.size), val perGame: Boolean = false,
               /** The files of the folder that are the save's; anything else there stays on this device. */
               val takes: (String) -> Boolean = { true },
               /** Folders the emulator expects in it even when they are empty; with these, what isn't the save's is kept beside. */
               val folders: List<String> = emptyList())

    private const val N3DS = "3ds"
    const val EXTDATA = "3ds-extdata"
    private const val N3DS_ROOT = "Azahar/sdmc/Nintendo 3DS"

    /** 3DS extra data has a list of its own beside the device's (Layout.EXTDATA): the iPhone refuses it in the main one. */
    fun isExtdata(slot: String) = slot.startsWith("$EXTDATA/")

    private val gameIds = setOf("00010000", "00010001", "00010004", "00010005")
    val rules = listOf(
        Rule("psp", "PSP save", GameSystem.Psp, listOf(Part.Name), false, "PSP/SAVEDATA"),
        Rule("vita", "Vita save", GameSystem.Vita, listOf(Part.VitaTitle), false, "Vita3K/user/00/savedata"),
        // Cemu keeps a game's saves under usr/save/00050000; the iPhone names the whole of usr/save.
        Rule("wiiu", "Wii U save", GameSystem.WiiU, listOf(Part.OneOf(setOf("00050000", "00050002", "0005000c", "0005000e")), Part.Hex(8)), false, "Cemu/save",
            fixed = listOf("00050000")),
        Rule("gc-gci", "GameCube save", GameSystem.GameCube, listOf(Part.Name, Part.Name, Part.Ending(setOf("gci"))), true, "User/GC"),
        Rule("wii", "Wii save", GameSystem.Wii, listOf(Part.OneOf(gameIds), Part.Hex(8), Part.Literal("data")), false, "User/Wii/title"),
        Rule(N3DS, "Nintendo 3DS save", GameSystem.N3ds, listOf(Part.Hex(32), Part.Hex(32), Part.Literal("title"),
            Part.OneOf(setOf("00040000", "00040002", "0004000e")), Part.Hex(8), Part.Literal("data")), false, N3DS_ROOT),
        Rule(EXTDATA, "Nintendo 3DS extra data", GameSystem.N3ds, listOf(Part.Hex(32), Part.Hex(32), Part.Literal("extdata"), Part.Hex(8), Part.Hex(8)), false, N3DS_ROOT,
            takes = { it == "metadata" || it == "icon" || it.startsWith("user/") || it.startsWith("boss/") }, folders = listOf("user", "boss")),
        Rule("game-ps2-card", "PS2 memory card", GameSystem.Ps2, listOf(Part.Ending(setOf("ps2", "mcd", "bin"))), true, "", here = listOf(Part.Card), perGame = true),
    )

    /** A slot's rule, for the saves of `key` ("console-saves" or a game's), and the slot's name below the rule's id. Null for any other slot. */
    fun rule(slot: String, key: String = KEY): Pair<Rule, List<String>>? {
        if (!safe(slot)) return null
        val parts = slot.split('/')
        val rule = rules.firstOrNull { it.id == parts[0] && it.perGame == (key != KEY) } ?: return null
        val rest = parts.drop(1)
        if (rest.size != rule.path.size || !rule.path.zip(rest).all { (part, name) -> part.matches(name) }) return null
        return rule to rest
    }

    fun isSlot(slot: String, key: String) = rule(slot, key) != null

    /** Where a slot goes in a game's folder here; null when this device's emulator can't use it (another Wii U kind, a card name it doesn't open). */
    fun localPath(slot: String, key: String): String? {
        val (rule, rest) = rule(slot, key) ?: return null
        if (rest.take(rule.fixed.size).map { it.lowercase() } != rule.fixed) return null
        val below = rest.drop(rule.fixed.size)
        if (!rule.here.zip(below).all { (part, name) -> part.matches(name) }) return null
        return (listOf(rule.local) + below).filter { it.isNotEmpty() }.joinToString("/")
    }

    /** The iPhone's words for a slot: "PSP save · ULUS10041DATA". */
    fun title(slot: String): String? {
        val parts = slot.split('/')
        val rule = rules.firstOrNull { it.id == parts.firstOrNull() } ?: return null
        val rest = parts.drop(1)
        if (rest.isEmpty()) return rule.title
        return rule.title + " · " + if (rest.last() == "data" && rest.size >= 2) rest[rest.size - 2] else rest.last()
    }

    /** Whether a version's files are what the iPhone takes for that slot. Never empty here: this device doesn't delete console saves. */
    fun valid(slot: String, key: String, files: Map<String, Blob>): Boolean {
        val (rule, _) = rule(slot, key) ?: return false
        if (files.isEmpty()) return false
        return if (rule.single) files.keys == setOf("save") else files.keys.all { safe(it) && rule.takes(it) }
    }

    /** As the iPhone's SyncedGame.safePath. */
    fun safe(path: String): Boolean = path.isNotEmpty() && '\\' !in path && '\u0000' !in path &&
        path.split('/').all { it.isNotEmpty() && !it.startsWith(".") && it.toByteArray().size <= 255 }

    /** A copy of a slot here: in one game's folder. */
    class Place(val game: Game, val file: File)

    /** A slot that is here, and every copy of it. */
    class Spot(val key: String, val slot: String, val rule: Rule, val places: List<Place>)

    /** A game's own folder of saves. */
    fun folder(root: File, game: Game) = File(root, "Saves/${game.id}")

    /**
     * Every console save here. `root` is the app's files folder; `keyOf` gives a game's key in the sync, for the slots that
     * belong to a game (null leaves its own out).
     */
    fun spots(root: File, games: Collection<Game>, keyOf: (Game) -> String?): List<Spot> {
        val found = LinkedHashMap<Pair<String, String>, Pair<Rule, MutableList<Place>>>()
        for (rule in rules) for (game in games) {
            if (game.system != rule.system) continue
            val key = if (rule.perGame) keyOf(game) ?: continue else KEY
            val base = File(folder(root, game), rule.local)
            walk(base, rule.here, rule.single) { names, file ->
                val slot = (listOf(rule.id) + rule.fixed + names).joinToString("/")
                if (rule(slot, key) != null) found.getOrPut(key to slot) { rule to mutableListOf() }.second += Place(game, file)
            }
        }
        return found.map { (at, value) -> Spot(at.first, at.second, value.first, value.second) }
    }

    private fun walk(folder: File, path: List<Part>, single: Boolean, names: List<String> = emptyList(), visit: (List<String>, File) -> Unit) {
        if (!folder.isDirectory) return
        val part = path[names.size]
        for (child in folder.listFiles().orEmpty().sortedBy { it.name }) {
            if (child.name.startsWith(".") || !part.matches(child.name)) continue
            if (java.nio.file.Files.isSymbolicLink(child.toPath())) continue
            val now = names + child.name
            if (now.size == path.size) { if (if (single) child.isFile else child.isDirectory) visit(now, child) }
            else if (child.isDirectory) walk(child, path, single, now, visit)
        }
    }

    /** A copy's files, by their name in the slot: "save" for a card or a single save, else their path in the folder. */
    fun files(place: Place, rule: Rule, print: (File) -> Blob): Map<String, Blob> {
        if (rule.single) return if (place.file.isFile) sortedMapOf("save" to print(place.file)) else emptyMap()
        val all = sortedMapOf<String, Blob>()
        place.file.walkTopDown().onEnter { it == place.file || !it.name.startsWith(".") }
            .filter { it.isFile && !it.name.startsWith(".") && !it.name.endsWith(".part") }
            .forEach { file -> file.relativeTo(place.file).invariantSeparatorsPath.let { if (safe(it) && rule.takes(it)) all[it] = print(file) } }
        return all
    }

    /** When a copy last changed: its newest file. */
    fun changed(place: Place): Long = if (place.file.isFile) place.file.lastModified()
        else place.file.walkTopDown().filter { it.isFile }.maxOfOrNull { it.lastModified() } ?: 0L

    /** The copy that counts: the one changed last. */
    fun newest(spot: Spot): Place? = spot.places.maxByOrNull(::changed)

    /**
     * Where a version from another device goes: every copy here, or for a console's save that no game here has yet, the
     * same place in each game of that console; for a game's own card, that game. Empty when no game here can use it.
     * A 3DS save goes to the games of its title (`titleOf`), and extra data to those that use it (`extdataOf`; null: can't tell).
     */
    fun targets(root: File, key: String, slot: String, spot: Spot?, games: Collection<Game>, game: Game?,
                titleOf: (Game) -> Long? = { null }, extdataOf: (Game) -> Long? = { null }): List<Place> {
        spot?.places?.takeIf { it.isNotEmpty() }?.let { return it }
        val (rule, _) = rule(slot, key) ?: return emptyList()
        val path = localPath(slot, key) ?: return emptyList()
        val all = games.filter { it.system == rule.system }
        val parts = slot.split('/')
        val owners = when {
            rule.perGame -> listOfNotNull(game)
            // An update's title differs from its game's only in the first half.
            rule.id == N3DS -> parts[5].toLong(16).let { low -> all.filter { one -> titleOf(one)?.let { it and 0xFFFFFFFFL } == low } }
            rule.id == EXTDATA -> ((parts[4].toLong(16) shl 32) or parts[5].toLong(16)).let { id -> all.filter { one -> extdataOf(one).let { it == null || it == id } } }
            else -> all
        }
        return owners.map { Place(it, File(folder(root, it), path)) }
    }

    /**
     * Puts a version in place of a copy: `staged` are its files by their name in the slot. A folder is filled beside the
     * old one and swapped in, so the emulator never finds half of it.
     */
    fun install(place: Place, rule: Rule, staged: Map<String, File>, time: Long) {
        val target = place.file
        val parent = target.parentFile ?: throw IOException("no folder")
        parent.mkdirs()
        if (rule.single) {
            val from = staged["save"] ?: throw IOException("nothing to put in place")
            val part = File(parent, ".${target.name}.sync")
            from.copyTo(part, overwrite = true)
            part.setLastModified(time)
            if (!part.renameTo(target)) { target.delete(); if (!part.renameTo(target)) { part.delete(); throw IOException("can't write ${target.name}") } }
            return
        }
        val fresh = File(parent, ".sync-" + UUID.randomUUID())
        val old = File(parent, ".sync-old-" + UUID.randomUUID())
        try {
            for ((name, from) in staged) {
                val file = File(fresh, name).also { it.parentFile?.mkdirs() }
                if (!file.canonicalPath.startsWith(fresh.canonicalPath + File.separator)) throw IOException("not a name in the folder")
                from.copyTo(file, overwrite = true)
                file.setLastModified(time)
            }
            fresh.mkdirs()
            rule.folders.forEach { File(fresh, it).mkdirs() }
            // What the emulator put beside the save's own files stays.
            if (rule.folders.isNotEmpty()) target.walkTopDown().filter { it.isFile }.forEach { file ->
                val name = file.relativeTo(target).invariantSeparatorsPath
                if (!rule.takes(name)) file.copyTo(File(fresh, name), overwrite = true).setLastModified(file.lastModified())
            }
            if (target.exists() && !target.renameTo(old)) throw IOException("can't move ${target.name} aside")
            if (!fresh.renameTo(target)) {
                old.renameTo(target)
                throw IOException("can't write ${target.name}")
            }
        } finally {
            fresh.deleteRecursively()
            old.deleteRecursively()
        }
    }
}
