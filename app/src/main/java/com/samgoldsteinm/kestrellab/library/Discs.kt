package com.samgoldsteinm.kestrellab.library

import android.net.Uri
import android.provider.DocumentsContract
import com.samgoldsteinm.kestrellab.KestrelApp
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.channels.FileChannel

/** Games on discs, and 3DS cards, which are as big: which console one belongs to, and the files beside it. A disc is always read where it is. */
object Discs {
    private val cards = setOf("3ds", "cci", "cxi", "3dsx", "zcci", "zcxi", "z3dsx", "cia")
    val extensions = setOf("cue", "iso", "chd", "gdi", "cdi", "pbp", "cso", "gcm", "rvz", "wia", "wbfs", "ciso", "gcz", "wad", "dol", "zso", "xiso") + cards

    /** The consoles whose games are read where they are, and that this version plays. */
    val systems = setOf(GameSystem.Ps1, GameSystem.Saturn, GameSystem.Dreamcast, GameSystem.Psp, GameSystem.GameCube, GameSystem.Wii, GameSystem.N3ds, GameSystem.Ps2, GameSystem.Vita, GameSystem.SegaCd, GameSystem.WiiU, GameSystem.Xbox, GameSystem.NeoGeoCd, GameSystem.PcFx,
        // Not discs, but as big, and their emulators open them by name (cores/files.c), so they are read where they are too.
        GameSystem.Switch, GameSystem.Switch2)

    sealed interface Kind
    class Plays(val system: GameSystem) : Kind
    /** A console that comes later. */
    data object Later : Kind
    /** The file doesn't say, and neither does its folder. */
    data object Unclear : Kind
    data object NotAGame : Kind

    /** A file beside this one, or null when there is no permission for its folder. */
    fun beside(uri: Uri, name: String): Uri? = runCatching {
        // A file of the app's own, such as one unpacked from an archive.
        if (uri.scheme == "file") return java.io.File(java.io.File(uri.path!!).parentFile, name.replace('\\', '/').removePrefix("./")).takeIf { it.isFile }?.let(Uri::fromFile)
        if (!DocumentsContract.isTreeUri(uri)) return null
        val id = DocumentsContract.getDocumentId(uri)
        val cut = maxOf(id.lastIndexOf('/'), id.lastIndexOf(':'))
        if (cut < 0) return null
        DocumentsContract.buildDocumentUriUsingTree(uri, id.substring(0, cut + 1) + name.replace('\\', '/').removePrefix("./"))
    }.getOrNull()

    private fun <T> channel(uri: Uri, use: (FileChannel) -> T): T? = runCatching {
        KestrelApp.context.contentResolver.openFileDescriptor(uri, "r")?.use { FileInputStream(it.fileDescriptor).channel.use(use) }
    }.getOrNull()

    private fun FileChannel.part(from: Long, size: Int): ByteArray {
        val buffer = ByteBuffer.allocate(size)
        while (buffer.hasRemaining() && read(buffer, from + buffer.position()) > 0) Unit
        return buffer.array().copyOf(buffer.position())
    }
    private fun ByteArray.text(from: Int, size: Int) = if (from >= this.size) "" else String(this, from, minOf(size, this.size - from), Charsets.ISO_8859_1)
    private fun ByteArray.int(at: Int) = (this[at].toInt() and 255) or (this[at + 1].toInt() and 255 shl 8) or (this[at + 2].toInt() and 255 shl 16) or (this[at + 3].toInt() and 255 shl 24)

    fun identify(uri: Uri, name: String, folder: String): Kind {
        val named = forFolder(folder)
        return when (name.substringAfterLast('.').lowercase()) {
            "gdi", "cdi" -> Plays(GameSystem.Dreamcast)
            "xiso" -> Plays(GameSystem.Xbox)
            // A .cia is a game, or an update or DLC that is added from its game's page (Updates and DLC), not as a game.
            "cia" -> when (channel(uri) { file -> N3ds.ciaTitleId { at, count -> file.part(at, count).takeIf { it.size == count } } }?.let { N3ds.kind(true, it) }) {
                N3ds.Kind.Game, null -> Plays(GameSystem.N3ds)
                else -> NotAGame
            }
            in cards -> Plays(GameSystem.N3ds)
            "pbp" -> {
                // Sony's own PlayStation downloads and PSP programs share this ending; the data part says which.
                val inside = channel(uri) { file ->
                    val head = file.part(0, 0x28)
                    if (head.size < 0x28 || head.text(1, 3) != "PBP") "" else file.part(head.int(0x24).toLong() and 0xFFFFFFFFL, 8).text(0, 8)
                }.orEmpty()
                if (inside.startsWith("PSISOIMG") || inside.startsWith("PSTITLE")) Plays(GameSystem.Ps1) else Plays(GameSystem.Psp)
            }
            // Packed, so nothing inside can be read here. PlayStation 2 discs are sometimes kept this way too.
            "cso" -> named ?: Plays(GameSystem.Psp)
            "zso" -> named ?: Plays(GameSystem.Ps2)
            "wbfs", "wad" -> Plays(GameSystem.Wii)
            // The ways GameCube and Wii discs are packed each say which of the two is inside.
            "rvz", "wia" -> when (channel(uri) { it.part(0x48, 4) }?.takeIf { it.size == 4 }?.get(3)?.toInt()) {
                1 -> Plays(GameSystem.GameCube)
                2 -> Plays(GameSystem.Wii)
                else -> NotAGame
            }
            "gcz" -> channel(uri) { it.part(0, 8) }?.takeIf { it.size == 8 && it.int(0) == 0xB10BC001.toInt() }
                ?.let { Plays(if (it.int(4) == 1) GameSystem.Wii else GameSystem.GameCube) } ?: NotAGame
            "ciso" -> channel(uri) { nintendo(it.part(0x8000, 0x20)) } ?: named ?: Unclear
            // A program on its own, as homebrew comes.
            "dol" -> named ?: Plays(GameSystem.GameCube)
            "chd" -> {
                // A GD-ROM is always Dreamcast, as its description says. A CD could be several: its first sectors, unpacked,
                // tell a Sega CD from a Saturn, as on the iPhone (CHDFirstSector), and a PlayStation or Neo Geo CD's own files.
                val described = channel(uri, ::chdTracks).orEmpty()
                if ("CHGD" in described || "CHGT" in described) Plays(GameSystem.Dreamcast)
                else chdSniff(uri)?.takeIf { it is Plays } ?: named ?: Unclear
            }
            "cue" -> {
                val track = firstTrack(uri) ?: return NotAGame
                beside(uri, track)?.let { channel(it, ::sniff) } ?: named ?: Unclear
            }
            // Its emulator opens a Neo Geo CD only from a .cue or a .chd, never a lone .iso.
            else -> channel(uri, ::sniff)?.let { if (it is Plays && it.system == GameSystem.NeoGeoCd) NotAGame else it } ?: named ?: NotAGame
        }
    }

    /** The file a .cue lists first: the one the game itself is on. */
    fun firstTrack(uri: Uri): String? {
        val sheet = channel(uri) { it.part(0, minOf(it.size(), 65536L).toInt()) } ?: return null
        return Regex("""FILE\s+(?:"([^"]+)"|(\S+))""", RegexOption.IGNORE_CASE).find(String(sheet, Charsets.UTF_8))
            ?.let { it.groupValues[1].ifEmpty { it.groupValues[2] } }
    }

    /** Which console a disc is for as far as its ending and its folder say, for one that would have to be downloaded to look inside. */
    fun byName(extension: String, folder: String): Kind = when (extension) {
        "cdi" -> Plays(GameSystem.Dreamcast)
        "xiso" -> Plays(GameSystem.Xbox)
        in cards -> Plays(GameSystem.N3ds)
        "wbfs", "wad" -> Plays(GameSystem.Wii)
        "cso", "pbp" -> forFolder(folder) ?: Plays(GameSystem.Psp)
        "dol" -> forFolder(folder) ?: Plays(GameSystem.GameCube)
        "zso" -> forFolder(folder) ?: Plays(GameSystem.Ps2)
        else -> forFolder(folder) ?: Unclear
    }

    fun forFolder(folder: String): Kind? {
        val plain = folder.lowercase().filter { it.isLetterOrDigit() }
        return when {
            "pcfx" in plain -> Plays(GameSystem.PcFx)
            "playstation2" in plain || "ps2" in plain -> Plays(GameSystem.Ps2)
            "segacd" in plain || "megacd" in plain -> Plays(GameSystem.SegaCd)
            "neogeocd" in plain || "neocd" in plain -> Plays(GameSystem.NeoGeoCd)
            "wiiu" in plain -> Plays(GameSystem.WiiU)
            "xbox360" in plain -> Later
            "xbox" in plain -> Plays(GameSystem.Xbox)
            listOf("3do", "pcengine", "turbografx").any { it in plain } -> Later
            "gamecube" in plain -> Plays(GameSystem.GameCube)
            "wii" in plain -> Plays(GameSystem.Wii)
            "psp" in plain || "portable" in plain -> Plays(GameSystem.Psp)
            "playstation" in plain || "ps1" in plain || "psx" in plain -> Plays(GameSystem.Ps1)
            "saturn" in plain -> Plays(GameSystem.Saturn)
            "dreamcast" in plain -> Plays(GameSystem.Dreamcast)
            else -> null
        }
    }

    /** GameCube and Wii discs each carry a number of their own. */
    private fun nintendo(head: ByteArray): Kind? = when {
        head.size < 0x20 -> null
        head.int(0x1C) == 0x3D9F33C2 -> Plays(GameSystem.GameCube)
        head.int(0x18) == 0xA39E1C5D.toInt() -> Plays(GameSystem.Wii)
        else -> null
    }

    /** The six characters a Wii disc is known by, wherever its packing keeps them. Off the main thread. */
    fun wiiCode(uri: Uri): String? = channel(uri) { file ->
        val start = file.part(0, 4)
        val at = when (start.text(0, 4)) { "RVZ\u0001", "WIA\u0001" -> 0x58L; "WBFS" -> 0x200L; "CISO" -> 0x8000L; else -> 0L }
        file.part(at, 6).text(0, 6)
    }?.takeIf { code -> code.length == 6 && code.all { it in 'A'..'Z' || it in '0'..'9' } }

    /** What a CHD's first sectors say, read through libchdr into a scratch file that sniff reads as a disc of whole sectors. */
    private fun chdSniff(uri: Uri): Kind? = runCatching {
        val sectors = KestrelApp.context.contentResolver.openFileDescriptor(uri, "r")?.use {
            com.samgoldsteinm.kestrellab.emulation.Native.chdSectors(it.fd, 0, CHD_SECTORS)
        } ?: return@runCatching null
        val scratch = java.io.File.createTempFile("chd", ".bin", KestrelApp.context.cacheDir)
        try {
            scratch.writeBytes(sectors)
            FileInputStream(scratch).channel.use(::sniff)
        } finally { scratch.delete() }
    }.getOrNull()

    /** Enough of a CD for its header, its volume descriptor (sector 16) and, on most discs, its top folder. */
    private const val CHD_SECTORS = 64

    /** The names of a CHD's metadata entries. */
    private fun chdTracks(file: FileChannel): String {
        val head = file.part(0, 124)
        if (head.size < 124 || head.text(0, 8) != "MComprHD" || head[15].toInt() != 5) return ""
        val names = StringBuilder()
        var at = ByteBuffer.wrap(head).getLong(48)
        var left = 200
        while (at > 0 && left-- > 0) {
            val entry = file.part(at, 16)
            if (entry.size < 16) break
            names.append(entry.text(0, 4)).append(' ')
            at = ByteBuffer.wrap(entry).getLong(8)
        }
        return names.toString()
    }

    /** Whether a folder's first sector lists a file of this name (an ISO 9660 name may end in ";1"). */
    private fun rootHas(root: ByteArray, name: String): Boolean {
        var at = 0
        while (at + 33 < root.size) {
            val length = root[at].toInt() and 255
            if (length < 34 || at + length > root.size) return false
            val named = root.text(at + 33, root[at + 32].toInt() and 255)
            if (named.equals(name, true) || named.startsWith("$name;", true)) return true
            at += length
        }
        return false
    }

    /** What the disc's own first sectors say. Null when they say nothing known. */
    private fun sniff(file: FileChannel): Kind? {
        val head = file.part(0, 0x40)
        for (start in intArrayOf(0, 0x10)) {
            val text = head.text(start, 0x10)
            if (text.startsWith("SEGA SEGASATURN")) return Plays(GameSystem.Saturn)
            if (text.startsWith("SEGA SEGAKATANA")) return Plays(GameSystem.Dreamcast)
            if (text.startsWith("SEGADISCSYSTEM")) return Plays(GameSystem.SegaCd)
        }
        nintendo(head)?.let { return it }
        // An Xbox disc's own file system says so 64 KB into it: at the start of a trimmed image (.iso or .xiso), or
        // after the video part of a whole one (each of the three kinds of disc starts its game part elsewhere).
        for (start in longArrayOf(0, 0x18300000, 0xFD90000, 0x2080000))
            if (file.size() > start + 0x10014 && file.part(start + 0x10000, 20).text(0, 20) == "MICROSOFT*XBOX*MEDIA") return Plays(GameSystem.Xbox)
        // A PC-FX disc names itself at the start of its data track, which has no ISO 9660 volume.
        for (data in longArrayOf(0, 16, 24)) if (file.part(data, 16).text(0, 16) == "PC-FX:Hu_CD-ROM ") return Plays(GameSystem.PcFx)
        // Sectors as plain data, or whole: the data then starts 24 (or, on a computer's disc, 16) bytes in.
        for ((size, data) in listOf(2048 to 0, 2352 to 24, 2352 to 16)) {
            fun sector(number: Long) = file.part(number * size + data, 2048)
            val volume = sector(16)
            if (volume.text(1, 5) != "CD001" || volume.size < 190) continue
            val system = volume.text(8, 32)
            val root = sector(volume.int(158).toLong())
            // A Neo Geo CD starts from IPL.TXT in its top folder, which no PlayStation disc has.
            if (rootHas(root, "IPL.TXT")) return Plays(GameSystem.NeoGeoCd)
            if ("PLAYSTATION" !in system) return if ("PSP GAME" in system) Plays(GameSystem.Psp) else NotAGame
            var at = 0
            while (at + 34 < root.size && root[at].toInt() != 0) {
                if (root.text(at + 33, 10).equals("SYSTEM.CNF", true)) {
                    val config = sector(root.int(at + 2).toLong()).text(0, 2048)
                    return if (Regex("""(?im)^\s*BOOT2\b""").containsMatchIn(config)) Plays(GameSystem.Ps2) else Plays(GameSystem.Ps1)
                }
                at += root[at].toInt() and 255
            }
            // The earliest PlayStation games have no such file, and a PlayStation 2 disc always does.
            return Plays(GameSystem.Ps1)
        }
        return null
    }
}
