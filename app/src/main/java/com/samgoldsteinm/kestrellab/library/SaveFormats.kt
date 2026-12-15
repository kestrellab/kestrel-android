package com.samgoldsteinm.kestrellab.library

/**
 * Save files as other emulators and the consoles' own save tools write them, turned into what this app's emulators read.
 * Only bytes in and bytes out: SaveImport finds the files and puts the results in place.
 */
object SaveFormats {
    private fun ByteArray.u8(at: Int) = this[at].toInt() and 255
    private fun ByteArray.be16(at: Int) = u8(at) shl 8 or u8(at + 1)
    private fun ByteArray.le16(at: Int) = u8(at) or (u8(at + 1) shl 8)
    private fun ByteArray.le32(at: Int) = le16(at) or (le16(at + 2) shl 16)
    private fun ByteArray.startsWith(text: String, at: Int = 0) = size >= at + text.length && text.indices.all { this[at + it] == text[it].code.toByte() }
    private fun ByteArray.ascii(at: Int, count: Int) = String(this, at, count, Charsets.ISO_8859_1)
    private fun alnum(text: String) = text.all { it in 'A'..'Z' || it in 'a'..'z' || it in '0'..'9' }

    // GameCube (Dolphin's GCMemcard, GCMemcardUtils.cpp)

    const val GC_BLOCK = 0x2000
    const val GC_ENTRY = 0x40

    /** One GameCube save as a .gci: its 64-byte directory entry, then its blocks. */
    class Gci(val bytes: ByteArray) {
        /** The game's four letters ("GALE"). */
        val code get() = bytes.ascii(0, 4)
        val maker get() = bytes.ascii(4, 2)
        /** The save's own name on the card, up to its first zero. */
        val title get() = bytes.copyOfRange(8, 40).let { it.copyOf(it.indexOf(0.toByte()).takeIf { end -> end >= 0 } ?: 32) }
        /** How many 8 KB blocks it takes on a card. */
        val blocks get() = (bytes.size - GC_ENTRY) / GC_BLOCK
        /** The save's name as text, for a list. */
        val name get() = String(title, Charsets.ISO_8859_1).trim()
        /** What Dolphin tells two saves apart by: game, maker and name. */
        fun same(head: ByteArray) = head.size >= 40 && (0 until 6).all { head[it] == bytes[it] } && (8 until 40).all { head[it] == bytes[it] }

        /** Dolphin's name for it in a GCI folder: maker-game-name.gci, with what a file name can't hold written as __xx__. */
        val fileName: String get() {
            // Dolphin escapes a double underscore first, so that it can't be taken for an escape.
            val plain = "$maker-$code-${String(title, Charsets.ISO_8859_1)}".replace("__", "__5f____5f__")
            val name = StringBuilder()
            for (c in plain) {
                // Dolphin keeps bytes above 0x7F as they are; here a name is text, so they are written as escapes too.
                if (c.code <= 0x1F || c.code >= 0x7F || c in "\"*/:<>?\\|") name.append("__%02x__".format(c.code)) else name.append(c)
            }
            return "$name.gci"
        }
    }

    /** Whether a directory entry is one: a game code and maker of letters and digits, and a size that fits. */
    private fun entry(head: ByteArray, at: Int): Boolean {
        if (head.size < at + GC_ENTRY) return false
        return alnum(head.ascii(at, 4)) && alnum(head.ascii(at + 4, 2)) && head[at + 8] != 0.toByte()
    }

    /**
     * A .gci, .gcs (GameShark, MaxDrive) or .sav (Action Replay, "DATELGC_SAVE") as a .gci. They differ only in their
     * header, which Dolphin tells apart by the size left over from whole blocks. Null when it isn't one.
     */
    fun gci(data: ByteArray): Gci? {
        val blocks = data.size / GC_BLOCK
        if (blocks < 1) return null
        val entry: ByteArray
        when (data.size % GC_BLOCK) {
            GC_ENTRY -> {
                if (!entry(data, 0) || data.be16(0x38) != blocks) return null
                entry = data.copyOf(GC_ENTRY)
            }
            0x150 -> {
                if (!data.startsWith("GCSAVE") || !entry(data, 0x110)) return null
                entry = data.copyOfRange(0x110, 0x150)
                // Its block count is always 1 there: the real one is what the size says.
                entry[0x38] = (blocks shr 8).toByte()
                entry[0x39] = blocks.toByte()
            }
            0xC0 -> {
                if (!data.startsWith("DATELGC_SAVE")) return null
                entry = data.copyOfRange(0x80, 0xC0)
                // Some of its bytes are swapped in pairs compared with the card's own entry.
                for (p in intArrayOf(0x06, 0x2C, 0x2E, 0x30, 0x32, 0x34, 0x36, 0x38, 0x3A, 0x3C, 0x3E)) entry[p] = entry[p + 1].also { entry[p + 1] = entry[p] }
                if (!entry(entry, 0) || entry.be16(0x38) != blocks) return null
            }
            else -> return null
        }
        return Gci(entry + data.copyOfRange(data.size - blocks * GC_BLOCK, data.size))
    }

    /**
     * Every save on a whole memory card image (.raw, .gcp), each as a .gci. Of the two copies of the directory and of the
     * block table, the one written last counts. Null when it isn't a card.
     */
    fun cardSaves(image: ByteArray): List<Gci>? {
        if (image.size % GC_BLOCK != 0 || image.size / GC_BLOCK < 5 || image.size > 16 shl 20) return null
        val total = image.size / GC_BLOCK
        fun counter(block: Int, at: Int) = image.be16(block * GC_BLOCK + at).toShort()
        val directory = if (counter(1, 0x1FFA) >= counter(2, 0x1FFA)) 1 else 2
        val table = (if (counter(3, 4) >= counter(4, 4)) 3 else 4) * GC_BLOCK
        val saves = mutableListOf<Gci>()
        for (index in 0 until 127) {
            val at = directory * GC_BLOCK + index * GC_ENTRY
            if ((0 until 4).all { image[at + it] == 0xFF.toByte() }) continue
            if (!entry(image, at)) return null
            val count = image.be16(at + 0x38)
            var block = image.be16(at + 0x36)
            val data = ByteArray(count * GC_BLOCK)
            for (n in 0 until count) {
                if (block < 5 || block >= total) return null
                System.arraycopy(image, block * GC_BLOCK, data, n * GC_BLOCK, GC_BLOCK)
                block = image.be16(table + 0x0A + (block - 5) * 2)
            }
            if (count == 0) return null
            saves += Gci(image.copyOfRange(at, at + GC_ENTRY) + data)
        }
        return saves.takeIf { it.isNotEmpty() }
    }

    private fun put16(to: ByteArray, at: Int, value: Int) { to[at] = (value shr 8).toByte(); to[at + 1] = value.toByte() }

    /**
     * Dolphin's checksums of a card's system block: the sum of its big-endian words, and the sum of each word inverted,
     * with 0xFFFF written as 0 (GCMemcard CalculateMemcardChecksums).
     */
    fun gcChecksums(data: ByteArray, from: Int, count: Int): Pair<Int, Int> {
        var sum = 0
        var inverted = 0
        for (at in from until from + count step 2) {
            val word = data.be16(at)
            sum = (sum + word) and 0xFFFF
            inverted = (inverted + (word xor 0xFFFF)) and 0xFFFF
        }
        return (if (sum == 0xFFFF) 0 else sum) to (if (inverted == 0xFFFF) 0 else inverted)
    }

    private fun gcSign(card: ByteArray, at: Int, from: Int, count: Int) {
        val (sum, inverted) = gcChecksums(card, from, count)
        put16(card, at, sum)
        put16(card, at + 2, inverted)
    }

    /**
     * A whole memory card image (.raw) with these saves on it, laid out as Dolphin formats a card: the smallest of the
     * usual sizes they fit, from Memory Card 251 up. A Japanese card is marked as Shift-JIS. Null when they don't fit
     * on the largest card, or there are more than a card's 127.
     */
    fun gcCard(saves: List<Gci>, japanese: Boolean): ByteArray? {
        if (saves.size > 127) return null
        val used = saves.sumOf { it.blocks }
        val megabits = intArrayOf(16, 32, 64, 128).firstOrNull { it * 16 - 5 >= used } ?: return null
        val total = megabits * 16
        val card = ByteArray(total * GC_BLOCK) { 0xFF.toByte() }
        // Block 0, the header: no serial or format time (Dolphin takes the card's own when it loads it), the size and the encoding.
        card.fill(0, 0, 0x26)
        put16(card, 0x22, megabits)
        put16(card, 0x24, if (japanese) 1 else 0)
        gcSign(card, 0x1FC, 0, 0x1FC)
        // Blocks 3 and 4, the block table: each block's next, 0xFFFF for a save's last.
        val table = ByteArray(GC_BLOCK)
        var next = 5
        for ((index, save) in saves.withIndex()) {
            val first = next
            for (n in 0 until save.blocks) {
                put16(table, 0x0A + (first + n - 5) * 2, if (n == save.blocks - 1) 0xFFFF else first + n + 1)
                System.arraycopy(save.bytes, GC_ENTRY + n * GC_BLOCK, card, (first + n) * GC_BLOCK, GC_BLOCK)
            }
            next += save.blocks
            // Blocks 1 and 2, the directory: the save's entry, pointing at where it now is.
            val at = GC_BLOCK + index * GC_ENTRY
            System.arraycopy(save.bytes, 0, card, at, GC_ENTRY)
            put16(card, at + 0x36, first)
            put16(card, at + 0x38, save.blocks)
        }
        put16(card, GC_BLOCK + 0x1FFA, 0)
        gcSign(card, GC_BLOCK + 0x1FFC, GC_BLOCK, 0x1FFC)
        System.arraycopy(card, GC_BLOCK, card, 2 * GC_BLOCK, GC_BLOCK)
        put16(table, 4, 0)
        put16(table, 6, total - 5 - used)
        put16(table, 8, next - 1)
        gcSign(table, 0, 4, GC_BLOCK - 4)
        System.arraycopy(table, 0, card, 3 * GC_BLOCK, GC_BLOCK)
        System.arraycopy(table, 0, card, 4 * GC_BLOCK, GC_BLOCK)
        return card
    }

    /** Dolphin's folder for a region, from a game code's fourth letter (DiscIO CountryCodeToRegion). */
    fun gcRegion(code: String): String = when (code.getOrNull(3)) {
        'J', 'W', 'K', 'Q', 'T' -> "JAP"
        'E', 'B', 'N' -> "USA"
        else -> "EUR"
    }

    // PlayStation

    const val PS1_CARD = 0x20000
    private const val PS1_FRAME = 0x80

    /** A PlayStation memory card without another tool's header: none, Connectix (64), PSP (128) or DexDrive (3904). */
    fun ps1Card(data: ByteArray): ByteArray? =
        intArrayOf(0, 64, 128, 3904).firstOrNull { data.size == it + PS1_CARD && data.startsWith("MC", it) }?.let { data.copyOfRange(it, data.size) }

    /** One PlayStation save: its name on the card ("BASLUS-00067...") and its blocks. */
    class Ps1Save(val name: String, val blocks: ByteArray)

    private fun ps1Save(name: String, blocks: ByteArray): Ps1Save? {
        val plain = name.trimEnd('\u0000')
        if (plain.isEmpty() || plain.length > 20 || plain.any { it.code !in 0x20..0x7E }) return null
        if (blocks.isEmpty() || blocks.size % 0x2000 != 0 || blocks.size > 15 * 0x2000 || !blocks.startsWith("SC")) return null
        return Ps1Save(plain, blocks)
    }

    /** A single save: .mcs (a directory frame, then the blocks), .psx (Action Replay, 54 bytes of header) or .psv (PS3). */
    fun ps1Single(ending: String, data: ByteArray): Ps1Save? = when (ending) {
        "mcs" -> if (data.size > PS1_FRAME) ps1Save(data.ascii(0x0A, 20), data.copyOfRange(PS1_FRAME, data.size)) else null
        "psx" -> if (data.size > 54) ps1Save(data.ascii(0, 20), data.copyOfRange(54, data.size)) else null
        "psv" -> if (data.size > 0x84 && data.startsWith("\u0000VSP")) ps1Save(data.ascii(0x64, 20), data.copyOfRange(0x84, data.size)) else null
        else -> null
    }

    private fun ps1Checksum(card: ByteArray, frame: Int) {
        var sum = 0
        for (i in 0 until PS1_FRAME - 1) sum = sum xor (card[frame * PS1_FRAME + i].toInt() and 255)
        card[frame * PS1_FRAME + PS1_FRAME - 1] = sum.toByte()
    }

    private fun ps1Free(card: ByteArray, block: Int) {
        val at = block * PS1_FRAME
        card.fill(0, at, at + PS1_FRAME)
        card[at] = 0xA0.toByte()
        card[at + 8] = 0xFF.toByte()
        card[at + 9] = 0xFF.toByte()
        ps1Checksum(card, block)
    }

    /** An empty card, as a console formats one. */
    fun ps1Format(): ByteArray {
        val card = ByteArray(PS1_CARD)
        card[0] = 'M'.code.toByte()
        card[1] = 'C'.code.toByte()
        ps1Checksum(card, 0)
        for (block in 1..15) ps1Free(card, block)
        // No broken sectors.
        for (frame in 16..35) {
            card.fill(0xFF.toByte(), frame * PS1_FRAME, frame * PS1_FRAME + 4)
            card[frame * PS1_FRAME + 8] = 0xFF.toByte()
            card[frame * PS1_FRAME + 9] = 0xFF.toByte()
            ps1Checksum(card, frame)
        }
        System.arraycopy(card, 0, card, 63 * PS1_FRAME, PS1_FRAME)
        return card
    }

    /** The card with the save on it, in place of one of the same name. Null when there isn't room. */
    fun ps1Put(card: ByteArray, save: Ps1Save): ByteArray? {
        val out = card.copyOf()
        fun state(block: Int) = out.u8(block * PS1_FRAME)
        for (block in 1..15) {
            if (state(block) != 0x51 || out.ascii(block * PS1_FRAME + 0x0A, 20).trimEnd('\u0000') != save.name) continue
            var at = block
            val seen = mutableSetOf<Int>()
            while (at in 1..15 && seen.add(at)) {
                val next = out.le16(at * PS1_FRAME + 8)
                ps1Free(out, at)
                at = if (next == 0xFFFF) -1 else next + 1
            }
        }
        val count = save.blocks.size / 0x2000
        val free = (1..15).filter { state(it) and 0xF0 == 0xA0 }.take(count)
        if (free.size < count) return null
        free.forEachIndexed { n, block ->
            val at = block * PS1_FRAME
            out.fill(0, at, at + PS1_FRAME)
            out[at] = (if (n == 0) 0x51 else if (n == count - 1) 0x53 else 0x52).toByte()
            if (n == 0) for (i in 0 until 4) out[at + 4 + i] = (save.blocks.size shr (8 * i)).toByte()
            val next = if (n == count - 1) 0xFFFF else free[n + 1] - 1
            out[at + 8] = next.toByte()
            out[at + 9] = (next shr 8).toByte()
            save.name.toByteArray(Charsets.ISO_8859_1).copyInto(out, at + 0x0A)
            ps1Checksum(out, block)
            System.arraycopy(save.blocks, n * 0x2000, out, block * 0x2000, 0x2000)
        }
        return out
    }

    /**
     * Each save on a card as a .mcs (MemcardRex, PSXGameEdit): its directory frame, then its blocks. A save whose chain
     * of blocks is broken is left out.
     */
    fun ps1Saves(card: ByteArray): List<Ps1Save> {
        if (card.size != PS1_CARD) return emptyList()
        val saves = mutableListOf<Ps1Save>()
        for (block in 1..15) {
            if (card.u8(block * PS1_FRAME) != 0x51) continue
            val name = card.ascii(block * PS1_FRAME + 0x0A, 20).trimEnd('\u0000')
            val chain = mutableListOf<Int>()
            var at = block
            while (at in 1..15 && at !in chain) {
                chain += at
                val next = card.le16(at * PS1_FRAME + 8)
                at = if (next == 0xFFFF) -1 else next + 1
            }
            if (at != -1) continue
            val blocks = ByteArray(chain.size * 0x2000)
            chain.forEachIndexed { n, b -> System.arraycopy(card, b * 0x2000, blocks, n * 0x2000, 0x2000) }
            ps1Save(name, blocks)?.let { saves += it }
        }
        return saves
    }

    /** One save as a .mcs: a directory frame for it alone, then its blocks. */
    fun ps1Mcs(save: Ps1Save): ByteArray {
        val frame = ByteArray(PS1_FRAME)
        frame[0] = 0x51
        for (i in 0 until 4) frame[4 + i] = (save.blocks.size shr (8 * i)).toByte()
        frame[8] = 0xFF.toByte()
        frame[9] = 0xFF.toByte()
        save.name.toByteArray(Charsets.ISO_8859_1).copyInto(frame, 0x0A)
        var sum = 0
        for (i in 0 until PS1_FRAME - 1) sum = sum xor (frame[i].toInt() and 255)
        frame[PS1_FRAME - 1] = sum.toByte()
        return frame + save.blocks
    }

    /** The names of the saves on a card, for tests and for saying what is there. */
    fun ps1Names(card: ByteArray): List<String> = (1..15).filter { card.u8(it * PS1_FRAME) == 0x51 }.map { card.ascii(it * PS1_FRAME + 0x0A, 20).trimEnd('\u0000') }

    /** The size a save on a card says it has. */
    fun ps1Size(card: ByteArray, name: String): Int? = (1..15).firstOrNull { card.u8(it * PS1_FRAME) == 0x51 && card.ascii(it * PS1_FRAME + 0x0A, 20).trimEnd('\u0000') == name }
        ?.let { card.le32(it * PS1_FRAME + 4) }

    // PlayStation 2

    private val ps2Sizes = setOf(8_388_608L, 8_650_752L, 17_301_504L, 34_603_008L, 69_206_016L)

    /** A PCSX2 card (with or without ECC, 8 to 64 MB), told by its first bytes and its size. */
    fun ps2Card(head: ByteArray, size: Long) = size in ps2Sizes && head.startsWith("Sony PS2 Memory Card Format ")

    // Nintendo 64: Mupen64Plus-Next's one save, as RetroArch keeps it

    const val N64_SIZE = 0x48800
    enum class N64Part(val at: Int, val label: String) { Eeprom(0, "EEPROM"), Mempak(0x800, "controller pak"), Sram(0x20800, "SRAM"), Flash(0x28800, "FlashRAM") }

    /** Which part a standalone Mupen64Plus file is, by its ending and size. */
    fun n64Part(ending: String, size: Int): N64Part? = when {
        ending == "eep" && size in 1..0x800 -> N64Part.Eeprom
        ending == "sra" && size in 1..0x8000 -> N64Part.Sram
        ending == "fla" && size == 0x20000 -> N64Part.Flash
        ending == "mpk" && (size == 0x8000 || size == 0x20000) -> N64Part.Mempak
        else -> null
    }

    class N64Result(val save: ByteArray, val left: List<N64Part>)

    /**
     * The combined save with these parts in it, over `base` (a whole one). Without a whole one only the first parts can be
     * written: the emulator keeps its own formatted memory past the end of a shorter file, so the SRAM and FlashRAM are
     * left out and said to be.
     */
    fun n64Merge(base: ByteArray?, parts: List<Pair<N64Part, ByteArray>>): N64Result {
        val whole = base?.size == N64_SIZE
        var save: ByteArray = if (whole) base!!.copyOf() else ByteArray(0)
        val left = mutableListOf<N64Part>()
        for ((part, data) in parts) {
            if (!whole && (part == N64Part.Sram || part == N64Part.Flash)) { left += part; continue }
            if (save.size < part.at + data.size) {
                val grown = save.copyOf(part.at + data.size)
                // Erased EEPROM where nothing was.
                grown.fill(0xFF.toByte(), save.size, minOf(N64Part.Mempak.at, grown.size).coerceAtLeast(save.size))
                save = grown
            }
            data.copyInto(save, part.at)
        }
        return N64Result(save, left)
    }

    /**
     * The parts of a combined save as standalone Mupen64Plus keeps them (.eep, .mpk, .sra, .fla), each only when it holds
     * something: a part that is all one byte was never written. Empty for anything but a whole combined save.
     */
    fun n64Parts(save: ByteArray): List<Pair<N64Part, ByteArray>> {
        if (save.size != N64_SIZE) return emptyList()
        val parts = N64Part.entries
        return parts.mapIndexedNotNull { i, part ->
            val end = if (i + 1 < parts.size) parts[i + 1].at else N64_SIZE
            val bytes = save.copyOfRange(part.at, end)
            if (bytes.all { it == bytes[0] }) null else part to bytes
        }
    }

    // Saturn (Beetle Saturn keeps only the bytes that mean something: 32 KB inside, 512 KB on a cartridge)

    const val SATURN_INTERNAL = 0x8000
    const val SATURN_CART = 0x80000
    private const val SATURN_MAGIC = "BackUpRam Format"

    /** Backup memory of this size as Beetle Saturn keeps it, from its own file or one with every other byte filler (Yabause, Kronos, SSF). */
    fun saturn(data: ByteArray, size: Int): ByteArray? = when (data.size) {
        size -> data.takeIf { it.startsWith(SATURN_MAGIC) }
        size * 2 -> ByteArray(size) { data[it * 2 + 1] }.takeIf { it.startsWith(SATURN_MAGIC) }
        else -> null
    }

    // Dreamcast

    const val VMU_SIZE = 0x20000

    /** A whole VMU (128 KB), told by its root block, the last one, which starts with sixteen 0x55 bytes. */
    fun vmu(data: ByteArray) = data.size == VMU_SIZE && (0 until 16).all { data[255 * 512 + it] == 0x55.toByte() }

    // PSP and Vita: PARAM.SFO

    /** The TITLE in a PARAM.SFO, or null. */
    fun sfoTitle(data: ByteArray): String? = runCatching {
        if (!data.startsWith("\u0000PSF")) return null
        val keys = data.le32(8)
        val values = data.le32(12)
        val count = data.le32(16)
        for (i in 0 until minOf(count, 256)) {
            val at = 20 + i * 16
            val keyStart = keys + data.le16(at)
            val keyEnd = (keyStart until data.size).first { data[it] == 0.toByte() }
            if (data.ascii(keyStart, keyEnd - keyStart) != "TITLE") continue
            val length = data.le32(at + 4)
            val start = values + data.le32(at + 12)
            return String(data, start, length, Charsets.UTF_8).trimEnd('\u0000').trim().ifEmpty { null }
        }
        null
    }.getOrNull()

    /** A Wii title's low half ("524d4745") as the game code it is ("RMGE"), or null. */
    fun wiiCode(low: String): String? = runCatching {
        String(ByteArray(4) { low.substring(it * 2, it * 2 + 2).toInt(16).toByte() }, Charsets.ISO_8859_1).takeIf(::alnum)
    }.getOrNull()
}
