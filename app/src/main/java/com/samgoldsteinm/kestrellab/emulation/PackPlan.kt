package com.samgoldsteinm.kestrellab.emulation

import com.samgoldsteinm.kestrellab.library.GameSystem

/**
 * How a texture pack the player picked (a zip or a folder) goes into Texture Packs: which game it is for, and which of its
 * files are kept, under which path. Each emulator reads a game's pack from a folder named with the game's ID, and looks
 * through it and every folder inside it:
 *
 * | Console          | Folder named               | Files it reads                                     |
 * |------------------|----------------------------|----------------------------------------------------|
 * | GameCube and Wii | disc ID (GM4E01), or GM4   | tex1_….png and tex1_….dds (Dolphin's HiresTextures)  |
 * | PSP              | game ID (ULUS10041)        | .png, .dds, .ktx2 and textures.ini (PPSSPP)        |
 * | 3DS              | title ID (16 hex digits)   | .png and .dds (Azahar)                             |
 * | Nintendo 64      | the name inside the ROM    | .png (GLideN64)                                    |
 * | PlayStation 2    | serial (SLUS-20946)        | .png, .dds, .ktx and .astc in replacements/ (PCSX2) |
 *
 * Packs often come wrapped in a folder of their own name, or with a top folder named differently: a folder named with an
 * ID is looked for a few levels down, and otherwise single top folders are unwrapped. Anything else (read-mes, previews,
 * Windows' thumbnail files) is left out. Plain Kotlin, no Android: the unit tests run it as it is.
 */
object PackPlan {
    class Problem(message: String) : Exception(message)

    /** `files`: each kept file's path in the pick, and its path inside the game's pack folder `id`. `left`: files left out. */
    class Plan(val id: String, val files: List<Pair<String, String>>, val left: Int)

    val systems = setOf(GameSystem.GameCube, GameSystem.Wii, GameSystem.Psp, GameSystem.N3ds, GameSystem.N64, GameSystem.Ps2)

    private val dolphin = Regex("[A-Z0-9]{6}")
    private val dolphinShort = Regex("[A-Z0-9]{3}")
    private val psp = Regex("[A-Z]{4}[0-9]{5}")
    private val n3ds = Regex("0004[0-9A-Fa-f]{12}")
    private val ps2 = Regex("[A-Z]{4}-[0-9]{5}")

    /** A PS2 disc's serial as PCSX2 names its folders: "SLUS20946" or "SLUS_209.46" is SLUS-20946. Null if it isn't one. */
    fun ps2Serial(serial: String): String? {
        val plain = serial.uppercase().filter { it in 'A'..'Z' || it in '0'..'9' }
        return if (Regex("[A-Z]{4}[0-9]{5}").matches(plain)) plain.take(4) + "-" + plain.drop(4) else null
    }

    /** Whether a folder name is a game ID as the console's packs name them (N64 packs are named by the ROM's own name). */
    fun isGameId(name: String, system: GameSystem): Boolean = when (system) {
        GameSystem.GameCube, GameSystem.Wii -> dolphin.matches(name) && name.any { it.isLetter() } && name.any { it.isDigit() }
        GameSystem.Psp -> psp.matches(name)
        GameSystem.N3ds -> n3ds.matches(name)
        GameSystem.Ps2 -> ps2.matches(name)
        else -> false
    }

    /** Whether the emulator reads this file of a pack. */
    fun keeps(path: String, system: GameSystem): Boolean {
        val name = path.substringAfterLast('/')
        val ending = name.substringAfterLast('.', "").lowercase()
        return when (system) {
            // Dolphin also matches a pack by gameids/<ID>.txt in it.
            GameSystem.GameCube, GameSystem.Wii -> ending in setOf("png", "dds") || ending == "txt" && path.substringBeforeLast('/', "").substringAfterLast('/').equals("gameids", true)
            GameSystem.Psp -> ending in setOf("png", "dds", "ktx2") || name.equals("textures.ini", true)
            GameSystem.N3ds -> ending in setOf("png", "dds")
            GameSystem.N64 -> ending == "png"
            GameSystem.Ps2 -> ending in setOf("png", "dds", "ktx", "astc")
            else -> false
        }
    }

    /** Folders and files no pack needs: macOS' and Windows' own, and hidden ones. */
    private fun junk(path: String) = path.split('/').any { it.startsWith(".") || it == "__MACOSX" } ||
        path.substringAfterLast('/').lowercase() in setOf("thumbs.db", "desktop.ini")

    /** A path made safe and plain: forward slashes, no empty parts, nothing that climbs out. Null if it would. */
    fun clean(path: String): String? {
        val parts = path.replace('\\', '/').split('/').filter { it.isNotEmpty() && it != "." }
        if (parts.isEmpty() || parts.any { it == ".." }) return null
        return parts.joinToString("/")
    }

    /**
     * Works out how a pack goes in. `paths`: every file in the zip or folder (a folder's own name first). `gameId`: the ID
     * of the game it is being added to, read from the game, when it is known. Throws [Problem] with words for the player.
     */
    fun plan(paths: List<String>, system: GameSystem, gameId: String?): Plan {
        val all = paths.mapNotNull(::clean).filter { !junk(it) }.distinct()
        if (all.isEmpty()) throw Problem("There's nothing in it.")
        val dolphinLike = system == GameSystem.GameCube || system == GameSystem.Wii
        val short = gameId?.takeIf { dolphinLike }?.take(3)

        // A folder named with the game's ID, at most four folders down ("User/Load/Textures/GM4E01" included).
        fun named(name: String) = name == gameId || name == short || gameId == null && isGameId(name, system)
        var prefix: List<String>? = null
        var id: String? = null
        for (depth in 0 until 5) {
            val found = all.mapNotNull { path -> path.split('/').let { parts -> if (parts.size > depth + 1 && named(parts[depth])) parts.take(depth + 1) else null } }.distinct()
            if (found.isNotEmpty()) { prefix = found.first(); id = prefix.last(); break }
        }
        // A folder named with another game's ID: not this game's pack, or another region's, which Dolphin wouldn't load.
        if (id == null && gameId != null) {
            val other = all.flatMap { it.split('/').dropLast(1) }.firstOrNull { isGameId(it, system) && it != gameId }
            if (other != null && dolphinLike && other.take(3) == short)
                throw Problem("This pack is for $other, but your copy of the game is $gameId: another region's. Dolphin only loads a pack made for the game's own ID.")
            if (other != null) throw Problem("This pack is for the game $other, not this one ($gameId).")
        }
        if (id == null) {
            id = gameId ?: throw Problem(when (system) {
                GameSystem.N64 -> "Kestrel Lab couldn't tell which game this pack is for. Name its folder with the name inside the game file, such as SUPER MARIO 64."
                GameSystem.Ps2 -> "Kestrel Lab couldn't tell which game this pack is for. Name its folder with the game's serial, such as SLUS-20946, and add it again."
                else -> "Kestrel Lab couldn't tell which game this pack is for. Name its folder with the game's ID (such as GM4E01, ULUS10041 or a 3DS title ID) and add it again."
            })
            // Packs are often wrapped in a folder or two: a single top folder is taken off.
            var top = emptyList<String>()
            repeat(4) {
                val firsts = all.map { it.removePrefix(top.joinToString("") { part -> "$part/" }) }
                val heads = firsts.map { it.substringBefore('/', "") }
                if (heads.all { it.isNotEmpty() } && heads.distinct().size == 1) top = top + heads.first()
            }
            prefix = top
        }
        val lead = prefix!!.joinToString("") { "$it/" }
        val inside = all.filter { it.startsWith(lead) }
        var kept = inside.filter { keeps(it, system) }.map { it to it.removePrefix(lead) }
        // PCSX2 reads a game's pack from the replacements folder in its serial's: what is in one is kept, the rest (dumps)
        // is not, and a pack without one is put in one.
        if (system == GameSystem.Ps2) kept = kept.filter { it.second.startsWith("replacements/", true) }.map { it.first to "replacements/" + it.second.drop(13) }
            .ifEmpty { kept.map { it.first to "replacements/" + it.second } }
        if (kept.isEmpty()) throw Problem("There are no textures in it: none of its files are pictures ${system.label} packs use.")
        if (dolphinLike && kept.none { it.second.substringAfterLast('/').startsWith("tex1_") })
            throw Problem("None of its pictures are named tex1_…, the names Dolphin looks for. Is it a pack made for Dolphin?")
        return Plan(id!!, kept, all.size - kept.size)
    }

    /**
     * What a picked zip or folder seems to be a pack for, from its paths alone: the console and the ID in a folder's name
     * (null when none says), or null when it isn't a texture pack at all: games, saves and the like have no tex1_ pictures
     * or ID-named picture folders.
     */
    fun guess(paths: List<String>): Pair<GameSystem, String?>? {
        val all = paths.mapNotNull(::clean).filter { !junk(it) }
        val pictures = all.filter { it.substringAfterLast('.', "").lowercase() in setOf("png", "dds", "ktx2") }
        if (pictures.isEmpty() || pictures.size * 2 < all.size) return null
        val folders = pictures.flatMap { it.split('/').dropLast(1) }.distinct()
        if (pictures.any { it.substringAfterLast('/').startsWith("tex1_") }) {
            val id = folders.firstOrNull { isGameId(it, GameSystem.GameCube) }
            return GameSystem.GameCube to id
        }
        for (system in listOf(GameSystem.Psp, GameSystem.N3ds, GameSystem.Ps2)) folders.firstOrNull { isGameId(it, system) }?.let { return system to it }
        if (all.any { it.substringAfterLast('/').equals("textures.ini", true) }) return GameSystem.Psp to null
        return null
    }

    /** The name in a Nintendo 64 ROM's header (0x20, 20 characters), which GLideN64 names packs by. Any of the three byte orders. */
    fun n64Name(head: ByteArray): String? {
        if (head.size < 0x40) return null
        val bytes = head.copyOf(0x40)
        fun swap(a: Int, b: Int) { bytes[a] = bytes[b].also { bytes[b] = bytes[a] } }
        when ((bytes[0].toInt() and 255) to (bytes[1].toInt() and 255)) {
            0x80 to 0x37 -> {}
            0x37 to 0x80 -> for (i in 0 until 0x40 step 2) swap(i, i + 1)
            0x40 to 0x12 -> for (i in 0 until 0x40 step 4) { swap(i, i + 3); swap(i + 1, i + 2) }
            else -> return null
        }
        var name = bytes.copyOfRange(0x20, 0x34).toList()
        name.indexOf(0.toByte()).takeIf { it >= 0 }?.let { name = name.take(it) }
        while (name.lastOrNull() == 0x20.toByte()) name = name.dropLast(1)
        if (name.isEmpty() || name.any { (it.toInt() and 255) !in 0x20 until 0x7F }) return null
        return String(name.toByteArray(), Charsets.US_ASCII).replace(':', '-')
    }

    /** A 3DS card image's media ID (NCSD) or a .cxi's program ID (NCCH): the title ID Azahar names packs by. */
    fun n3dsTitle(header: ByteArray): String? {
        if (header.size < 0x200) return null
        val at = when (String(header, 0x100, 4, Charsets.ISO_8859_1)) { "NCSD" -> 0x108; "NCCH" -> 0x118; else -> return null }
        var id = 0L
        for (i in 7 downTo 0) id = (id shl 8) or (header[at + i].toLong() and 255)
        return "%016X".format(id)
    }
}
