package com.samgoldsteinm.kestrellab.library

import java.io.File

/**
 * The player's own 3DS keys and seeds, and what a 3DS file is, as the iPhone app has them (N3DSSeeds, N3DSPackage).
 * The keys are an aes_keys.txt dumped from the player's own 3DS; seeds come from their own seeddb.bin or a game's own
 * seed file. Kestrel Lab never includes, looks up or downloads either.
 */
object N3ds {
    /** Where the iPhone keeps them too: Azahar's own sysdata folder, in System files. */
    const val KEYS = "Azahar/sysdata/aes_keys.txt"
    const val SEEDS = "Azahar/sysdata/seeddb.bin"
    val keysFile get() = File(SystemFiles.folder, KEYS)
    val seedsFile get() = File(SystemFiles.folder, SEEDS)

    class Problem(message: String) : Exception(message)

    // MARK: Keys

    /** What adding a keys file says: null when complete, else the note naming the keys it lacks. Throws Problem when it isn't one. */
    fun keysNote(text: String): String? {
        val missing = try {
            N3dsCrypto.missing(text)
        } catch (_: N3dsCrypto.Failure) {
            throw Problem("That isn't an aes_keys.txt. Its lines start with slot0x, such as slot0x25KeyX=.")
        }
        if (missing.isEmpty()) return null
        return "3DS keys added, but some encrypted games also need these keys, which the file doesn't have: ${missing.joinToString(", ")}. " +
            "Add them to aes_keys.txt and add it again."
    }

    /** Keeps the player's keys file. Off the main thread. Null when complete, else a note. Throws Problem. */
    fun addKeys(bytes: ByteArray): String? {
        if (bytes.size > 1 shl 20) throw Problem("That isn't an aes_keys.txt. Its lines start with slot0x, such as slot0x25KeyX=.")
        val note = keysNote(String(bytes, Charsets.UTF_8))
        write(keysFile, bytes)
        return note
    }

    // MARK: Seeds

    /**
     * The title ID a single-seed file is named after ("00040000001BEF00.dat", as GodMode9 and seed tools save it), or
     * null when it isn't one: 16 bytes, named with 16 hex digits and .dat or .bin.
     */
    fun singleSeedTitleId(name: String, size: Long): Long? {
        val ext = name.substringAfterLast('.', "").lowercase()
        val stem = name.substringAfterLast('/').substringBeforeLast('.')
        if (ext !in setOf("dat", "bin") || stem.length != 16 || size != 16L) return null
        return stem.toULongOrNull(16)?.toLong()
    }

    /** Worth reading as seeds: a game's seed file, or a seeddb.bin. */
    fun isSeedFile(name: String, size: Long) =
        singleSeedTitleId(name, size) != null || name.substringAfterLast('/').equals("seeddb.bin", ignoreCase = true)

    /**
     * The seeds in a seeddb.bin, by title ID: a 16-byte header holding the count, then 32 bytes per seed (title ID,
     * little-endian; the 16-byte seed; 8 bytes of padding). Throws Problem when it isn't one.
     */
    fun parseSeeds(bytes: ByteArray): Map<Long, ByteArray> {
        if (bytes.size < 16) throw Problem("That file isn't a seeddb.bin.")
        val count = le32(bytes, 0)
        if (count <= 0 || count > 1 shl 20 || bytes.size < 16L + count * 32L) throw Problem("That file isn't a seeddb.bin.")
        val seeds = LinkedHashMap<Long, ByteArray>()
        for (i in 0 until count) {
            val at = 16 + i * 32
            seeds[le64(bytes, at)] = bytes.copyOfRange(at + 8, at + 24)
        }
        return seeds
    }

    fun serializeSeeds(seeds: Map<Long, ByteArray>): ByteArray {
        val out = ByteArray(16 + seeds.size * 32)
        val count = seeds.size
        for (i in 0 until 4) out[i] = (count ushr (8 * i)).toByte()
        seeds.entries.sortedWith { a, b -> java.lang.Long.compareUnsigned(a.key, b.key) }.forEachIndexed { index, (id, seed) ->
            val at = 16 + index * 32
            for (i in 0 until 8) out[at + i] = (id ushr (8 * i)).toByte()
            seed.copyInto(out, at + 8, 0, minOf(16, seed.size))
        }
        return out
    }

    /** Adds seeds to the database at `database`, replacing any for the same titles. Returns how many it added. */
    fun mergeSeeds(incoming: Map<Long, ByteArray>, database: File): Int {
        val seeds = LinkedHashMap(runCatching { parseSeeds(database.readBytes()) }.getOrDefault(emptyMap()))
        for ((id, seed) in incoming) if (seed.size == 16) seeds[id] = seed
        write(database, serializeSeeds(seeds))
        return incoming.size
    }

    /** Adds the seed in a single-seed file, or every seed in a seeddb.bin. Returns the title IDs added. Throws Problem. */
    fun addSeeds(name: String, bytes: ByteArray, database: File = seedsFile): List<Long> {
        val single = singleSeedTitleId(name, bytes.size.toLong())
        val seeds = if (single != null) mapOf(single to bytes) else try {
            parseSeeds(bytes)
        } catch (_: Problem) {
            throw Problem("$name isn't a seeddb.bin or a game's seed file (<title ID>.dat).")
        }
        mergeSeeds(seeds, database)
        return seeds.keys.toList()
    }

    // MARK: What a file is

    sealed interface Kind {
        data object Game : Kind
        /** An update for the game whose title ID is `base`. */
        data class Update(val base: Long) : Kind
        /** Downloadable content for the game whose title ID is `base`. */
        data class AddOn(val base: Long) : Kind
        /** A system title, theme or other package Kestrel Lab can't use (its title ID's category). */
        data class Unusable(val category: Long) : Kind
    }

    private const val GAME_HIGH = 0x00040000L
    private const val DEMO_HIGH = 0x00040002L
    private const val UPDATE_HIGH = 0x0004000EL
    private const val ADDON_HIGH = 0x0004008CL

    /** The kind from the title ID's category (its high half); only a .cia can be an update or DLC. */
    fun kind(cia: Boolean, titleId: Long): Kind {
        if (!cia) return Kind.Game
        val low = titleId and 0xFFFFFFFFL
        return when (val high = titleId ushr 32) {
            GAME_HIGH, DEMO_HIGH -> Kind.Game
            UPDATE_HIGH -> Kind.Update(GAME_HIGH shl 32 or low)
            ADDON_HIGH -> Kind.AddOn(GAME_HIGH shl 32 or low)
            else -> Kind.Unusable(high)
        }
    }

    fun hex8(value: Long) = "%08x".format(value and 0xFFFFFFFFL)

    /** Reads `count` bytes at `offset` of a file, or null when it is shorter. */
    fun interface Reader { fun read(offset: Long, count: Int): ByteArray? }

    private fun align(value: Long) = (value + 63) and 63L.inv()

    /**
     * A .cia's title ID, from its title metadata (big-endian at 0x18C, after the RSA-2048 signature), or null when the
     * file isn't a .cia: a 0x2020-byte header, then the certificates, ticket, metadata and contents, each 64-byte aligned.
     */
    fun ciaTitleId(file: Reader): Long? {
        val head = file.read(0, 0x20) ?: return null
        if (le32(head, 0) != 0x2020) return null
        val tmd = align(align(align(0x2020L) + (le32(head, 0x08).toLong() and 0xFFFFFFFFL)) + (le32(head, 0x0C).toLong() and 0xFFFFFFFFL))
        val id = file.read(tmd + 0x18C, 8) ?: return null
        return id.fold(0L) { value, byte -> value shl 8 or (byte.toLong() and 255) }
    }

    /**
     * False when a 3DS file is shorter than its own header says (a copy cut short, or damaged); null when it isn't a
     * cartridge image, program or .cia. Trimmed cartridge images are fine: only the partitions have to be there.
     */
    fun isComplete(size: Long, file: Reader): Boolean? {
        val head = file.read(0, 0x200) ?: return if (size > 0) false else null
        val magic = String(head, 0x100, 4, Charsets.ISO_8859_1)
        fun u32(at: Int) = le32(head, at).toLong() and 0xFFFFFFFFL
        if (magic == "NCSD") {
            var end = 0L
            for (i in 0 until 8) if (u32(0x124 + i * 8) > 0) end = maxOf(end, (u32(0x120 + i * 8) + u32(0x124 + i * 8)) * 0x200)
            return end > 0 && size >= end
        }
        if (magic == "NCCH") return size >= u32(0x104) * 0x200
        if (u32(0) != 0x2020L) return null
        val body = align(0x2020) + align(u32(8)) + align(u32(0xC)) + align(u32(0x10)) + le64(head, 0x18)
        val meta = u32(0x14)
        return size >= if (meta > 0) align(body) + meta else body
    }

    /**
     * The extra data a game says it uses (its extended header's storage information), 0 for none. Null when that can't be told:
     * still encrypted, not a cartridge image or program, or a game that lists several instead.
     */
    fun extdataId(file: Reader): Long? {
        val head = file.read(0, 0x200) ?: return null
        fun magic(block: ByteArray) = String(block, 0x100, 4, Charsets.ISO_8859_1)
        val at = if (magic(head) == "NCSD") (le32(head, 0x120).toLong() and 0xFFFFFFFFL) * 0x200 else 0L
        val program = if (at == 0L) head else file.read(at, 0x200) ?: return null
        // The "no encryption" flag, and an extended header.
        if (magic(program) != "NCCH" || (program[0x18F].toInt() and 4) == 0 || le32(program, 0x180) == 0) return null
        val extended = file.read(at + 0x200, 0x400) ?: return null
        // It names the program again: anything else isn't a header read right.
        if (le64(extended, 0x200) != le64(program, 0x118) || (extended[0x24F].toInt() and 2) != 0) return null
        return le64(extended, 0x230)
    }

    // MARK: Words

    /** What happened and what to do, in plain words for the player (the iPhone's sentences, for this device). */
    fun explain(failure: N3dsCrypto.Failure): String = when (failure.status) {
        N3dsCrypto.MISSING_KEY -> "Your aes_keys.txt is missing ${missingKeyNames(failure.detail).ifEmpty { "a key this game needs" }}. " +
            "Add it to the file, add the file again in Settings › System files › Nintendo 3DS, then press Play."
        N3dsCrypto.KEYS_FILE -> "Your aes_keys.txt can't be read. Add it again in Settings › System files › Nintendo 3DS."
        N3dsCrypto.NEEDS_SEED -> "This game also needs its seed: the small .dat file named after the game's title ID (or a seeddb.bin), " +
            "from your own 3DS. Tap Add seed file to pick it, or add it later in Settings › System files › Nintendo 3DS."
        N3dsCrypto.UNSUPPORTED -> "Kestrel Lab can't decrypt this kind of 3DS file. Add the game itself (a .3ds, .cci, .cxi or .cia), not an update, DLC or DSiWare."
        N3dsCrypto.NO_SPACE -> neededBytes(failure.detail)?.let { "There isn't enough free space. Free up at least ${size(it)} on this device, then press Play." }
            ?: "There isn't enough free space on this device. Free up some space, then press Play."
        N3dsCrypto.CORRUPT -> "The decrypted game didn't match its checksums, so it wasn't used. Your aes_keys.txt may have a wrong key, or this copy of the game is damaged."
        N3dsCrypto.NO_MEMORY -> "This device ran low on memory. Close other apps, then press Play: Kestrel Lab continues where it stopped."
        N3dsCrypto.CANCELLED -> "Decryption paused. Press Play to continue where it stopped."
        else -> "Kestrel Lab couldn't read or write this game's files. Make sure there's free space, then press Play: Kestrel Lab continues where it stopped."
    }

    /** The key names in "The keys file is missing: a, b." */
    fun missingKeyNames(message: String): String {
        val at = message.indexOf("missing: ")
        if (at < 0) return ""
        return message.substring(at + 9).substringBefore('.').trim()
    }

    /** "… (needs 812 MB free)." from the library's space check. */
    fun neededBytes(message: String): Long? {
        val at = message.indexOf("needs ")
        if (at < 0) return null
        return message.substring(at + 6).takeWhile { it.isDigit() }.toLongOrNull()?.shl(20)
    }

    fun size(bytes: Long): String = when {
        bytes >= 1L shl 30 -> "%.1f GB".format(bytes / (1024.0 * 1024 * 1024))
        else -> "${(bytes + (1 shl 20) - 1) shr 20} MB"
    }

    private fun write(file: File, bytes: ByteArray) {
        file.parentFile?.mkdirs()
        val part = File(file.path + ".part")
        part.writeBytes(bytes)
        if (!part.renameTo(file)) { file.delete(); part.renameTo(file) }
    }

    private fun le32(b: ByteArray, at: Int) = (b[at].toInt() and 255) or (b[at + 1].toInt() and 255 shl 8) or
        (b[at + 2].toInt() and 255 shl 16) or (b[at + 3].toInt() and 255 shl 24)
    private fun le64(b: ByteArray, at: Int) = (le32(b, at).toLong() and 0xFFFFFFFFL) or (le32(b, at + 4).toLong() shl 32)
}
