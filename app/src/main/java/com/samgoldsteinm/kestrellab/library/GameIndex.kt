package com.samgoldsteinm.kestrellab.library

import com.samgoldsteinm.kestrellab.KestrelApp
import java.io.InputStream
import java.io.Reader
import java.util.zip.CRC32

/** What the libretro database says about one game: its name there ("Legend of Kestrel, The (USA)"), and the facts it has. */
data class Known(val name: String, val year: Int? = null, val genre: String? = null, val players: Int? = null) {
    val title: String get() = GameIndex.displayTitle(name)
    val region: String? get() = GameIndex.region(name)
}

/**
 * The games the app recognises by what is in their files: a checksum for cartridges, the disc's own serial for discs,
 * looked up in the No-Intro and Redump lists of the libretro database. The lists come with the app, made at build time
 * by tools/make_game_index.py from the database at a fixed revision: nothing is downloaded. Each console's list is read
 * the first time it is needed, off the main thread.
 */
object GameIndex {
    /** Raised when the way games are recognised changes, so that every game is looked at again. */
    const val VERSION = 1

    /** Discs are known by their serial (and a CD by its first track's checksum); every other console by the file's checksum. */
    val discs = setOf(GameSystem.Ps1, GameSystem.Ps2, GameSystem.Psp, GameSystem.Saturn, GameSystem.SegaCd, GameSystem.Dreamcast,
        GameSystem.NeoGeoCd, GameSystem.GameCube, GameSystem.Wii)

    /** The consoles there is a list for. */
    val covered = setOf(GameSystem.Nes, GameSystem.Snes, GameSystem.Genesis, GameSystem.GameBoy, GameSystem.GameBoyColor, GameSystem.GameBoyAdvance,
        GameSystem.N64, GameSystem.Ds, GameSystem.PcEngine, GameSystem.SuperGrafx, GameSystem.Atari2600, GameSystem.Atari5200, GameSystem.Atari7800,
        GameSystem.Lynx, GameSystem.Jaguar, GameSystem.VirtualBoy, GameSystem.NeoGeoPocket, GameSystem.WonderSwan, GameSystem.Sg1000,
        GameSystem.MasterSystem, GameSystem.GameGear, GameSystem.ColecoVision, GameSystem.Intellivision, GameSystem.PokemonMini, GameSystem.Msx,
        GameSystem.ChannelF, GameSystem.Odyssey2, GameSystem.Vectrex, GameSystem.SuperCassetteVision, GameSystem.Supervision,
        GameSystem.CreatiVision, GameSystem.Arduboy) + discs

    /** Where a console's list is read from: the app's own, or a test's. Null when there is none. */
    @Volatile var source: (GameSystem) -> Reader? = { system ->
        runCatching { KestrelApp.context.assets.open("gamedb/${system.id}.tsv").reader(Charsets.UTF_8) }.getOrNull()
    }

    private val lists = HashMap<GameSystem, Map<String, Known>>()

    /** Forgets the lists read, after [source] changes. */
    fun forget() = synchronized(lists) { lists.clear() }

    /** One console's list: key ("c" and a CRC-32, or "s" and a serial) to the game. Empty when there is none. */
    fun list(system: GameSystem): Map<String, Known> = synchronized(lists) {
        lists.getOrPut(system) { if (system in covered) source(system)?.use(::parse).orEmpty() else emptyMap() }
    }

    /** Reads a list: name, year, genre, players and keys, separated by tabs, a game a line. */
    fun parse(reader: Reader): Map<String, Known> {
        val found = HashMap<String, Known>()
        reader.buffered().forEachLine { line ->
            val parts = line.split('\t')
            if (parts.size < 5 || parts[0].isBlank()) return@forEachLine
            val known = Known(parts[0], parts[1].toIntOrNull(), parts[2].ifBlank { null }, parts[3].toIntOrNull())
            // The first game listed under a key keeps it: the lists put the main release first.
            for (key in parts[4].split(' ')) if (key.length > 1) found.putIfAbsent(key, known)
        }
        return found
    }

    /** A key to look for, and, when it is only a guess, a word the name must have (a region the disc's header names). */
    data class Probe(val key: String, val mustSay: String? = null)

    /** The game the first of these keys finds, in order. */
    fun find(system: GameSystem, probes: List<Probe>): Known? {
        if (probes.isEmpty()) return null
        val list = list(system)
        return probes.firstNotNullOfOrNull { probe -> list[probe.key]?.takeIf { probe.mustSay == null || probe.mustSay in it.name } }
    }

    /** The consoles, of these, whose list has a game under one of these keys, each with the game. */
    fun consoles(among: Collection<GameSystem>, keys: (GameSystem) -> List<Probe>): List<Pair<GameSystem, Known>> =
        among.mapNotNull { system -> find(system, keys(system))?.let { system to it } }

    // ---- Names --------------------------------------------------------------------------------------------------------

    private val TAGS = Regex("""\s*[(\[][^)\]]*[)\]]""")
    private val ARTICLE = Regex("""^(.*?), (The|A|An)(?= - |$)""")

    /** A database name as a title: no tags, and "Legend of Kestrel, The - Wings" becomes "The Legend of Kestrel - Wings". */
    fun displayTitle(name: String): String {
        val plain = name.replace(TAGS, "").trim()
        return plain.replace(ARTICLE, "$2 $1").trim().ifEmpty { name }
    }

    private val REGIONS = setOf("USA", "Europe", "Japan", "World", "Korea", "Brazil", "Asia", "Australia", "Canada", "China", "Taiwan",
        "Hong Kong", "France", "Germany", "Spain", "Italy", "Netherlands", "Sweden", "Denmark", "Norway", "Finland", "Russia", "UK",
        "Scandinavia", "Portugal", "Greece", "Poland", "India", "Mexico", "Argentina", "New Zealand", "Belgium", "Switzerland", "Austria",
        "Ireland", "Israel", "South Africa", "Latin America", "Unknown")

    internal fun isRegion(word: String) = word in REGIONS

    /** The region a database name gives first ("USA", "Europe", "USA, Europe"), or null. */
    fun region(name: String): String? {
        val first = Regex("""\(([^)]*)\)""").find(name)?.groupValues?.get(1) ?: return null
        return first.takeIf { group -> group.split(',').map(String::trim).all { it in REGIONS } }
    }

    // ---- Cartridges ---------------------------------------------------------------------------------------------------

    /** Cartridges bigger than this aren't read whole to be recognised: none is, but a file with the wrong ending may be. */
    const val CARTRIDGE_LIMIT = 600L shl 20

    /**
     * The keys a cartridge may be listed under, the likeliest first. `head` is its first 512 bytes (or all of a smaller
     * one); `open` gives the whole file from its start, read once (twice for a trimmed DS card, which isn't). The lists
     * leave out the headers copiers and emulators add, and keep the Nintendo 64's own byte order.
     */
    fun cartridgeKeys(system: GameSystem, head: ByteArray, size: Long, open: () -> InputStream): List<Probe> {
        if (size <= 0 || size > CARTRIDGE_LIMIT) return emptyList()
        val skip = when {
            system == GameSystem.Nes && head.startsWith("NES\u001A") -> 16L
            system == GameSystem.Nes && head.startsWith("FDS\u001A") -> 16L
            system == GameSystem.Snes && size % 1024 == 512L -> 512L
            (system == GameSystem.PcEngine || system == GameSystem.SuperGrafx) && size % 8192 == 512L -> 512L
            else -> 0L
        }
        // Also without a header some lists name a dump without: Lynx's 64 bytes, the 7800's 128.
        val alsoWithout = when {
            system == GameSystem.Lynx && head.startsWith("LYNX") && size > 64 -> 64L
            system == GameSystem.Atari7800 && head.size > 10 && String(head, 1, 9, Charsets.ISO_8859_1) == "ATARI7800" && size > 128 -> 128L
            else -> 0L
        }
        val order = if (system == GameSystem.N64) n64Order(head) else 0
        val whole = CRC32()
        val after = CRC32()
        open().use { input ->
            val buffer = ByteArray(1 shl 16)
            var at = 0L
            while (true) {
                var count = input.read(buffer)
                if (count < 0) break
                if (count == 0) continue
                // A Nintendo 64 dump read in another byte order: swapped back in whole words (a read may stop between them).
                if (order != 0) {
                    while (count % 4 != 0) { val more = input.read(buffer, count, 1); if (more <= 0) break; count += more }
                    swap(buffer, count, order)
                }
                val from = (skip - at).coerceIn(0, count.toLong()).toInt()
                if (from < count) whole.update(buffer, from, count - from)
                if (alsoWithout > 0) {
                    val cut = (alsoWithout - at).coerceIn(0, count.toLong()).toInt()
                    if (cut < count) after.update(buffer, cut, count - cut)
                }
                at += count
            }
        }
        val keys = mutableListOf(whole.value)
        if (alsoWithout > 0) keys += after.value
        // A DS card trimmed of the filler after its game: the list has the whole card, filled with FF or 00.
        if (system == GameSystem.Ds && head.size >= 0x84 && (head[0x14].toInt() and 255) <= 12) {
            val capacity = (128L * 1024) shl (head[0x14].toInt() and 255)
            val used = (head[0x80].toLong() and 255) or ((head[0x81].toLong() and 255) shl 8) or ((head[0x82].toLong() and 255) shl 16) or ((head[0x83].toLong() and 255) shl 24)
            if (used in 0x200..size && size < capacity) for (fill in intArrayOf(0xFF, 0x00)) keys += Crc.appending(whole.value, capacity - size, fill)
        }
        return keys.map { Probe("c" + "%08X".format(it)) }
    }

    private fun ByteArray.startsWith(text: String) = size >= text.length && text.indices.all { this[it].toInt() and 255 == text[it].code }

    /** 0: big-endian, as the list has it (.z64); 2: swapped in pairs (.v64); 4: little-endian words (.n64). */
    private fun n64Order(head: ByteArray): Int = when {
        head.size < 4 -> 0
        head[0] == 0x37.toByte() && head[1] == 0x80.toByte() -> 2
        head[0] == 0x40.toByte() && head[1] == 0x12.toByte() -> 4
        else -> 0
    }

    private fun swap(data: ByteArray, count: Int, order: Int) {
        if (order == 2) {
            var i = 0
            while (i + 1 < count) { val t = data[i]; data[i] = data[i + 1]; data[i + 1] = t; i += 2 }
        } else {
            var i = 0
            while (i + 3 < count) {
                var t = data[i]; data[i] = data[i + 3]; data[i + 3] = t
                t = data[i + 1]; data[i + 1] = data[i + 2]; data[i + 2] = t
                i += 4
            }
        }
    }

    // ---- Discs --------------------------------------------------------------------------------------------------------

    /** Part of a disc image: `count` bytes from `at`, or fewer at its end. */
    fun interface Part { fun read(at: Long, count: Int): ByteArray }

    /** Capitals and digits only: "SLUS_005.94" and "SLUS-00594" are both SLUS00594. */
    fun serial(text: String) = text.uppercase().filter { it in 'A'..'Z' || it in '0'..'9' }

    /**
     * The keys a disc may be listed under, read from the disc's first data file (a .cue's first track, a .gdi's first
     * track, or the image itself), in its own sectors: nothing is read whole. Empty when it doesn't say.
     */
    fun discKeys(system: GameSystem, disc: Part): List<Probe> = when (system) {
        GameSystem.Ps1, GameSystem.Ps2 -> Iso9660.open(disc)?.file("SYSTEM.CNF")?.let { config ->
            Regex("""[A-Z]{4}[_-]\d{3}\.\d{2}""").find(String(config, Charsets.ISO_8859_1).uppercase())?.let { listOf(Probe("s" + serial(it.value))) }
        }.orEmpty()
        GameSystem.Psp -> Iso9660.open(disc)?.file("UMD_DATA.BIN")?.let { data ->
            serial(String(data, 0, minOf(16, data.size), Charsets.ISO_8859_1).substringBefore('|')).takeIf { it.isNotEmpty() }?.let { listOf(Probe("s$it")) }
        }.orEmpty()
        GameSystem.Saturn -> saturn(disc)
        GameSystem.SegaCd -> segaCd(disc)
        GameSystem.Dreamcast -> dreamcast(disc)
        GameSystem.GameCube, GameSystem.Wii -> nintendoCode(disc)?.let { listOf(Probe("s$it")) }.orEmpty()
        else -> emptyList()
    }

    private fun text(bytes: ByteArray, from: Int, count: Int): String? =
        if (from + count > bytes.size) null else String(bytes, from, count, Charsets.ISO_8859_1).takeIf { field -> field.all { it.code in 32..126 } }

    private fun raw(bytes: ByteArray, from: Int, count: Int) = if (from >= bytes.size) "" else String(bytes, from, minOf(count, bytes.size - from), Charsets.ISO_8859_1)

    /**
     * "SEGA SEGASATURN " opens the first data sector, plainly or after a raw sector's 16-byte header; the product number
     * follows at 0x20 (ten characters) and the areas at 0x40. European discs end their number in -50, which the field may
     * cut short.
     */
    private fun saturn(disc: Part): List<Probe> {
        val head = disc.read(0, 0x60)
        for (start in intArrayOf(0, 16)) {
            if (text(head, start, 16) != "SEGA SEGASATURN ") continue
            val number = serial(text(head, start + 0x20, 10) ?: continue).ifEmpty { continue }
            val areas = raw(head, start + 0x40, 16)
            return listOf(Probe("s$number")) + if ('E' in areas) listOf(Probe("s${number}50", "(Europe"), Probe("s${number}0", "(Europe")) else emptyList()
        }
        return emptyList()
    }

    /** The Sega CD's boot sector repeats a Genesis cartridge's header after its own 256 bytes: "GM MK-4401 -00" at 0x180. */
    private fun segaCd(disc: Part): List<Probe> {
        val head = disc.read(0, 0x210)
        for (start in intArrayOf(0, 16)) {
            val sign = text(head, start, 14) ?: continue
            if (!sign.startsWith("SEGADISCSYSTEM") && !sign.startsWith("SEGABOOTDISC")) continue
            var field = (text(head, start + 0x180, 14) ?: continue).trim()
            if (field.startsWith("GM") || field.startsWith("AI")) field = field.drop(2)
            val code = field.substringBefore(" -")
            return listOf(serial(code), serial(field)).filter { it.isNotEmpty() }.distinct().map { Probe("s$it") }
        }
        return emptyList()
    }

    /**
     * A Dreamcast disc's first track opens with "SEGA SEGAKATANA" (after a raw sector's header, if raw), the serial at 64
     * and the areas at 48. Some American discs print MK- where the list has only the number.
     */
    private fun dreamcast(disc: Part): List<Probe> {
        val head = disc.read(0, 0x80)
        for (start in intArrayOf(0, 16, 24)) {
            if (text(head, start, 15) != "SEGA SEGAKATANA") continue
            val number = serial(text(head, start + 64, 10) ?: continue).ifEmpty { continue }
            val areas = raw(head, start + 48, 8)
            val digits = number.removePrefix("MK")
            return listOf(Probe("s$number")) +
                if ('U' in areas && number.startsWith("MK") && digits.isNotEmpty() && digits.all(Char::isDigit)) listOf(Probe("s$digits", "(USA")) else emptyList()
        }
        return emptyList()
    }

    /** The six characters a GameCube or Wii disc is known by, wherever its packing keeps them. */
    fun nintendoCode(disc: Part): String? {
        val start = disc.read(0, 4)
        val at = when (if (start.size == 4) String(start, Charsets.ISO_8859_1) else "") { "RVZ\u0001", "WIA\u0001" -> 0x58L; "WBFS" -> 0x200L; "CISO" -> 0x8000L; else -> 0L }
        val code = disc.read(at, 6)
        return if (code.size == 6) String(code, Charsets.ISO_8859_1).takeIf { it.all { c -> c in 'A'..'Z' || c in '0'..'9' } } else null
    }

    /** A CD's first track, read whole, as the lists know it. Only for one no bigger than a CD. */
    fun trackKey(size: Long, open: () -> InputStream): Probe? {
        if (size <= 0 || size > (1L shl 30)) return null
        val crc = CRC32()
        open().use { input ->
            val buffer = ByteArray(1 shl 16)
            while (true) { val count = input.read(buffer); if (count < 0) break; crc.update(buffer, 0, count) }
        }
        return Probe("c" + "%08X".format(crc.value))
    }

    /** Just enough of a CD or DVD's file system to read one small file from its top folder, in plain or raw sectors. */
    class Iso9660 private constructor(private val disc: Part, private val sector: Int, private val offset: Int, private val root: Long, private val rootSize: Int) {
        companion object {
            fun open(disc: Part): Iso9660? {
                for ((sector, offset) in listOf(2048 to 0, 2352 to 24, 2352 to 16)) {
                    val volume = disc.read(16L * sector + offset, 190)
                    if (volume.size < 190 || String(volume, 1, 5, Charsets.ISO_8859_1) != "CD001") continue
                    return Iso9660(disc, sector, offset, little(volume, 158), little(volume, 166).toInt().coerceIn(0, 1 shl 20))
                }
                return null
            }

            private fun little(bytes: ByteArray, at: Int): Long = (bytes[at].toLong() and 255) or ((bytes[at + 1].toLong() and 255) shl 8) or
                ((bytes[at + 2].toLong() and 255) shl 16) or ((bytes[at + 3].toLong() and 255) shl 24)
        }

        private fun read(extent: Long, size: Int): ByteArray {
            val out = java.io.ByteArrayOutputStream()
            var number = extent
            while (out.size() < size) {
                val chunk = disc.read(number * sector + offset, minOf(2048, size - out.size()))
                if (chunk.isEmpty()) break
                out.write(chunk)
                number++
            }
            return out.toByteArray()
        }

        /** The first 64 KB of a file in the top folder, or null. */
        fun file(name: String): ByteArray? {
            val folder = read(root, rootSize)
            var at = 0
            while (at < folder.size) {
                val length = folder[at].toInt() and 255
                if (length == 0) { at = (at / 2048 + 1) * 2048; continue }
                if (at + 33 > folder.size) break
                val nameLength = folder[at + 32].toInt() and 255
                if (at + 33 + nameLength <= folder.size) {
                    val entry = String(folder, at + 33, nameLength, Charsets.ISO_8859_1).substringBefore(';')
                    if (entry.equals(name, ignoreCase = true)) return read(little(folder, at + 2), little(folder, at + 10).toInt().coerceIn(0, 1 shl 16))
                }
                at += length
            }
            return null
        }
    }
}

/** CRC-32 sums put together without reading again, as zlib's crc32_combine does. */
object Crc {
    private fun times(matrix: LongArray, vector: Long): Long {
        var sum = 0L
        var v = vector
        var i = 0
        while (v != 0L) { if (v and 1L != 0L) sum = sum xor matrix[i]; v = v ushr 1; i++ }
        return sum
    }

    private fun square(into: LongArray, matrix: LongArray) { for (n in 0 until 32) into[n] = times(matrix, matrix[n]) }

    /** The sum of A then B, from A's sum, B's sum and B's length. */
    fun combine(first: Long, second: Long, length: Long): Long {
        if (length <= 0) return first
        val even = LongArray(32)
        val odd = LongArray(32)
        odd[0] = 0xEDB88320L
        var row = 1L
        for (n in 1 until 32) { odd[n] = row; row = row shl 1 }
        square(even, odd)
        square(odd, even)
        var crc = first
        var left = length
        while (true) {
            square(even, odd)
            if (left and 1L != 0L) crc = times(even, crc)
            left = left shr 1
            if (left == 0L) break
            square(odd, even)
            if (left and 1L != 0L) crc = times(odd, crc)
            left = left shr 1
            if (left == 0L) break
        }
        return (crc xor second) and 0xFFFFFFFFL
    }

    /** The sum of what had `sum`, followed by `count` copies of one byte, without making them. */
    fun appending(sum: Long, count: Long, byte: Int): Long {
        val one = CRC32().apply { update(byte) }.value
        var block = one
        var blockSize = 1L
        var left = count
        var crc = sum
        while (left > 0) {
            if (left and 1L != 0L) crc = combine(crc, block, blockSize)
            left = left shr 1
            if (left > 0) { block = combine(block, block, blockSize); blockSize *= 2 }
        }
        return crc
    }
}
