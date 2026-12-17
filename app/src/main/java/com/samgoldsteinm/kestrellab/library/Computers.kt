package com.samgoldsteinm.kestrellab.library

/**
 * The home computers' games: the endings several of them share (a .dsk is an MSX's, a CPC's, a Spectrum's, an Apple II's
 * or a Mac's), told apart as the iPhone tells them (RomIdentifier): by the folder the player keeps them in, then by what
 * the file says of itself, then the machine most of them are for. Endings only one computer uses are in GameSystem.
 */
object Computers {
    val systems by lazy {
        setOf(
            GameSystem.C64, GameSystem.Amiga, GameSystem.Dos, GameSystem.Pet, GameSystem.AppleII, GameSystem.Atari8bit, GameSystem.Vic20,
            GameSystem.Zx81, GameSystem.ZxSpectrum, GameSystem.X1, GameSystem.Pc98, GameSystem.AmstradCpc, GameSystem.Plus4, GameSystem.Mac,
            GameSystem.C128, GameSystem.AtariSt)
    }

    /** Those whose emulators open the game's file themselves and write to it: each plays from a copy of its own (Session). */
    val workingCopies by lazy { systems - GameSystem.Zx81 - GameSystem.ZxSpectrum }

    /** Each shared ending and the computers it may be for, the likeliest first. A disk image of any kind (.img): by its folder only. */
    private val shared by lazy {
        mapOf(
            "prg" to listOf(GameSystem.C64, GameSystem.Vic20, GameSystem.C128, GameSystem.Plus4, GameSystem.Pet),
            "tap" to listOf(GameSystem.ZxSpectrum, GameSystem.C64, GameSystem.Vic20, GameSystem.C128, GameSystem.Plus4, GameSystem.AmstradCpc),
            "crt" to listOf(GameSystem.C64, GameSystem.Vic20, GameSystem.C128, GameSystem.Plus4),
            "nib" to listOf(GameSystem.AppleII, GameSystem.C64),
            "dsk" to listOf(GameSystem.Msx, GameSystem.AmstradCpc, GameSystem.ZxSpectrum, GameSystem.AppleII, GameSystem.Mac),
            "cas" to listOf(GameSystem.Msx, GameSystem.Atari8bit),
            "sna" to listOf(GameSystem.ZxSpectrum, GameSystem.AmstradCpc),
            "tzx" to listOf(GameSystem.ZxSpectrum, GameSystem.Zx81),
            "fdi" to listOf(GameSystem.Pc98, GameSystem.Amiga),
            "d88" to listOf(GameSystem.Pc98, GameSystem.X1),
            "88d" to listOf(GameSystem.Pc98, GameSystem.X1),
            "2hd" to listOf(GameSystem.Pc98, GameSystem.X1),
            "tfd" to listOf(GameSystem.Pc98, GameSystem.X1),
            "hdm" to listOf(GameSystem.Pc98, GameSystem.X1),
            "xdf" to listOf(GameSystem.Pc98, GameSystem.X1),
            "dup" to listOf(GameSystem.Pc98, GameSystem.X1),
            "img" to listOf(GameSystem.Mac, GameSystem.Pc98, GameSystem.Dos),
        )
    }

    /** The start of a file, and its size, as the rules below read them. */
    private class Head(val bytes: ByteArray, val size: Long) {
        fun text(at: Int, length: Int) = if (bytes.size < at + length) "" else String(bytes, at, length, Charsets.ISO_8859_1)
        fun byte(at: Int) = if (at < bytes.size) bytes[at].toInt() and 255 else -1
        fun word(at: Int) = byte(at) or (byte(at + 1) shl 8)
    }

    /**
     * What a file says of itself, for each computer an ending may be for. A tape or cartridge names its machine; a program
     * says where it loads, and BASIC starts at a different place on each Commodore; the X1's disks are double density (media
     * byte 0), the PC-98's high density; a CPC's disk says so, an Apple II's is 140 KB, a Mac's 400 or 800 KB.
     */
    private class Rule(val ending: String, val system: GameSystem, val says: (Head) -> Boolean)
    private val rules by lazy {
        listOf<Rule>(
            Rule("tap", GameSystem.C64) { it.text(0, 12) == "C64-TAPE-RAW" },
            Rule("tap", GameSystem.Plus4) { it.text(0, 12) == "C16-TAPE-RAW" },
            Rule("sna", GameSystem.AmstradCpc) { it.text(0, 8) == "MV - SNA" },
            Rule("crt", GameSystem.C128) { it.text(0, 14) == "C128 CARTRIDGE" },
            Rule("crt", GameSystem.Vic20) { it.text(0, 15) == "VIC20 CARTRIDGE" },
            Rule("crt", GameSystem.Plus4) { it.text(0, 5) == "PLUS4" || it.text(0, 3) == "C16" },
            Rule("prg", GameSystem.C128) { it.word(0) == 0x1C01 },
            Rule("prg", GameSystem.Vic20) { it.word(0) == 0x1201 || it.word(0) == 0x1001 },
            Rule("prg", GameSystem.Pet) { it.word(0) == 0x0401 },
            Rule("nib", GameSystem.C64) { it.text(0, 13) == "MNIB-1541-RAW" },
            Rule("fdi", GameSystem.Amiga) { it.text(0, 20) == "Formatted Disk Image" },
            Rule("cas", GameSystem.Atari8bit) { it.text(0, 4) == "FUJI" },
            Rule("d88", GameSystem.X1) { it.byte(0x1B) == 0 },
            Rule("88d", GameSystem.X1) { it.byte(0x1B) == 0 },
            Rule("dsk", GameSystem.AmstradCpc) { it.text(0, 8) == "MV - CPC" || it.text(0, 16) == "EXTENDED CPC DSK" },
            Rule("dsk", GameSystem.AppleII) { it.size == 143_360L },
            Rule("dsk", GameSystem.Mac) { it.size == 409_600L || it.size == 819_200L },
        )
    }

    /** Endings that only a folder or the file itself can place. */
    val endings: Set<String> get() = shared.keys

    /** The computers a file with this shared ending may be for; none for any other ending. */
    fun choices(ending: String): List<GameSystem> = shared[ending].orEmpty()

    /** Folder names that mean a computer, however written ("Commodore 64", "c64", "ZX Spectrum"), the most particular first. */
    private val folders by lazy {
        listOf(
            "c128" to GameSystem.C128, "commodore128" to GameSystem.C128, "vic20" to GameSystem.Vic20, "plus4" to GameSystem.Plus4,
            "c16" to GameSystem.Plus4, "commodore16" to GameSystem.Plus4, "commodorepet" to GameSystem.Pet, "c64" to GameSystem.C64,
            "commodore64" to GameSystem.C64, "amiga" to GameSystem.Amiga, "msdos" to GameSystem.Dos, "dosbox" to GameSystem.Dos,
            "appleii" to GameSystem.AppleII, "apple2" to GameSystem.AppleII, "macintosh" to GameSystem.Mac, "atari8bit" to GameSystem.Atari8bit,
            "atari800" to GameSystem.Atari8bit, "atarixl" to GameSystem.Atari8bit, "atarixe" to GameSystem.Atari8bit,
            "atarist" to GameSystem.AtariSt, "zx81" to GameSystem.Zx81, "spectrum" to GameSystem.ZxSpectrum, "sharpx1" to GameSystem.X1,
            "pc98" to GameSystem.Pc98, "pc9801" to GameSystem.Pc98, "amstrad" to GameSystem.AmstradCpc, "cpc" to GameSystem.AmstradCpc,
            "msx" to GameSystem.Msx)
    }

    /** Short names that are a computer's only when they are the whole name, or with "games" after them ("PET", "Mac games"). */
    private val words by lazy {
        listOf<Pair<String, GameSystem>>("pet" to GameSystem.Pet, "mac" to GameSystem.Mac, "dos" to GameSystem.Dos, "x1" to GameSystem.X1, "zx" to GameSystem.ZxSpectrum, "st" to GameSystem.AtariSt)
    }

    fun forFolder(folder: String): GameSystem? {
        val plain = folder.lowercase().filter { it.isLetterOrDigit() }
        if (plain.isEmpty()) return null
        return folders.firstOrNull { it.first in plain }?.second
            ?: words.firstOrNull { (word, _) -> plain.startsWith(word) && plain.removePrefix(word) in setOf("", "games", "roms", "disks", "programs") }?.second
    }

    /**
     * The computer a file with a shared ending is for: its folder's, when that is one the ending fits; else what its first
     * bytes say. `head` gives them, or null where the file can't be read cheaply (in the cloud).
     */
    fun consoleOf(ending: String, folder: String, size: Long, head: () -> ByteArray?): GameSystem? {
        val choices = shared[ending] ?: return null
        forFolder(folder)?.takeIf { it in choices }?.let { return it }
        if (ending == "img") return null
        val bytes = runCatching { head() }.getOrNull() ?: return choices.first()
        val start = Head(bytes, size)
        return rules.firstOrNull { it.ending == ending && it.system in choices && it.says(start) }?.system ?: choices.first()
    }

    /** What a program on a PC is: a zip of one is a DOS game, unless anything in it is another console's. */
    private val programs = setOf("exe", "com", "bat")

    /** A zip that is a DOS game as a whole: it holds a program, and its folder names DOS or nothing names another console. */
    fun isDos(names: List<String>, folder: String): Boolean {
        val endings = names.map { it.substringAfterLast('/').substringAfterLast('.', "").lowercase() }
        if (endings.none { it in programs }) return false
        val named = forFolder(folder) ?: GameSystem.forFolder(folder)
        if (named?.id == "dos") return true
        if (named != null) return false
        return endings.none { GameSystem.forName("x.$it") != null && it !in programs }
    }
}
