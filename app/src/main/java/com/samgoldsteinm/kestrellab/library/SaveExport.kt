package com.samgoldsteinm.kestrellab.library

import android.content.Context
import android.net.Uri
import com.samgoldsteinm.kestrellab.KestrelApp
import com.samgoldsteinm.kestrellab.emulation.Session
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * One game's in-game saves and memory cards, out to a file other emulators read: cartridge saves as .sav and .srm,
 * PlayStation cards as .mcd and each save as .mcs, Nintendo 64 saves as RetroArch's .srm and Mupen64Plus's parts, PS2
 * cards, GameCube saves as .gci each or one .raw card, Saturn and Dreamcast saves, and 3DS saves and extra data as
 * Azahar's folders or a Checkpoint folder. Each is made as a file first (filesDir/share/saves), then shared through the
 * share sheet or copied where the player picks. PSP, Wii, Wii U and Vita have Export saves on the game's page instead.
 */
object SaveExport {
    /** One file the player can take: what it is, who reads it, and how to make it. */
    class Choice(val title: String, val detail: String, val name: String, val mime: String, internal val make: (File) -> Unit)

    /** A group of them, under a heading. */
    class Group(val title: String, val footer: String, val choices: List<Choice>)

    private val filesDir get() = KestrelApp.context.filesDir
    private fun own(game: Game) = File(filesDir, "Saves/${game.id}")
    private fun battery(game: Game) = File(filesDir, "Saves/${game.id}.sav")
    private val out get() = File(filesDir, "share/saves")
    private const val BINARY = "application/octet-stream"
    private const val ZIP = "application/zip"

    private val cartridges = setOf(GameSystem.GameBoy, GameSystem.GameBoyColor, GameSystem.GameBoyAdvance, GameSystem.Nes, GameSystem.Snes,
        GameSystem.PcEngine, GameSystem.WonderSwan, GameSystem.VirtualBoy, GameSystem.Jaguar, GameSystem.Genesis, GameSystem.Sg1000,
        GameSystem.MasterSystem, GameSystem.GameGear, GameSystem.ColecoVision)

    /** The consoles this page is for. */
    fun offers(system: GameSystem) = system in cartridges || system in setOf(GameSystem.Ds, GameSystem.Ps1, GameSystem.N64, GameSystem.Ps2,
        GameSystem.GameCube, GameSystem.Saturn, GameSystem.Dreamcast, GameSystem.N3ds)

    /** A name a file can have, anywhere. */
    fun safe(name: String) = name.replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), " ").replace(Regex("\\s+"), " ").trim().take(100).ifEmpty { "Save" }

    // ---- The GameCube's card region -----------------------------------------------------------------------------------

    enum class Region(val folder: String, val label: String) { Usa("USA", "USA"), Europe("EUR", "Europe"), Japan("JAP", "Japan") }

    private val regions by lazy { KestrelApp.context.getSharedPreferences("saveRegions", Context.MODE_PRIVATE) }

    /** The card region the player chose for a game whose disc can't be read; null to follow the disc. */
    fun chosenRegion(game: Game): Region? = regions.getString(game.id, null)?.let { folder -> Region.entries.firstOrNull { it.folder == folder } }
    fun chooseRegion(game: Game, region: Region?) = regions.edit().apply { if (region == null) remove(game.id) else putString(game.id, region.folder) }.apply()

    /** The region the disc says (its game code's fourth letter), or null when it can't be read. Off the main thread. */
    fun discRegion(game: Game): Region? = runCatching { Discs.wiiCode(Uri.parse(game.uri)) }.getOrNull()
        ?.takeIf { it.length >= 4 && it.all(Char::isLetterOrDigit) }?.let { code -> SaveFormats.gcRegion(code).let { f -> Region.entries.first { it.folder == f } } }

    /** Dolphin's slot A folders of the game, with the region each is for. */
    private fun gcFolders(game: Game) = File(own(game), "User/GC").listFiles().orEmpty()
        .mapNotNull { region -> File(region, "Card A").takeIf { it.isDirectory }?.let { region.name to it } }.sortedBy { it.first }

    private fun gciFiles(folder: File) = folder.listFiles { file -> file.isFile && file.name.endsWith(".gci", ignoreCase = true) }.orEmpty().sortedBy { it.name }

    // ---- What there is to take --------------------------------------------------------------------------------------

    /** Every file this game's saves can be taken out as, grouped. Reads the save files: off the main thread. */
    fun groups(game: Game): List<Group> {
        val title = safe(game.title)
        // Emulators that find a save by the game's file name: the same name, with their ending.
        val rom = safe(game.originalName)
        val groups = mutableListOf<Group>()
        fun copyOf(file: File): (File) -> Unit = { to -> file.copyTo(to, overwrite = true) }
        fun bytes(data: ByteArray): (File) -> Unit = { to -> to.writeBytes(data) }
        when (val system = game.system) {
            in cartridges, GameSystem.Ds -> {
                val file = if (system == GameSystem.Ds) listOf(File(own(game), "${game.id}.sav"), battery(game)).firstOrNull { it.isFile && it.length() > 0 } else battery(game)
                if (file != null && file.isFile && file.length() > 0) groups += Group("In-game save", "The game's own save, with everything it unlocked. " +
                    "Other emulators find it by the game's file name, so it is named after yours.", listOf(
                    Choice(".sav", if (system == GameSystem.Ds) "For melonDS, DeSmuME and most DS emulators" else "For mGBA, Mesen and most emulators", "$rom.sav", BINARY, copyOf(file)),
                    Choice(".srm", "For RetroArch", "$rom.srm", BINARY, copyOf(file))))
            }
            GameSystem.Ps1 -> {
                val card = battery(game).takeIf { it.isFile }?.readBytes()?.let(SaveFormats::ps1Card)
                if (card != null) {
                    val singles = SaveFormats.ps1Saves(card).map { save ->
                        Choice(save.name, "One save (${save.blocks.size / 0x2000} ${if (save.blocks.size == 0x2000) "block" else "blocks"}), as .mcs for MemcardRex and card editors",
                            "${safe(save.name)}.mcs", BINARY, bytes(SaveFormats.ps1Mcs(save)))
                    }
                    groups += Group("PlayStation memory card", "Memory card 1, where the game saves. A whole card goes into DuckStation, ePSXe or RetroArch; " +
                        "a single save onto another card with a card editor.", listOf(
                        Choice(".mcd", "The whole card, for DuckStation, ePSXe and card editors", "$title.mcd", BINARY, bytes(card)),
                        Choice(".srm", "The whole card, for RetroArch", "$rom.srm", BINARY, bytes(card))) + singles)
                }
            }
            GameSystem.N64 -> {
                val save = battery(game).takeIf { it.isFile }?.readBytes()
                if (save != null && save.isNotEmpty()) {
                    val parts = SaveFormats.n64Parts(save).map { (part, data) ->
                        val ending = when (part) { SaveFormats.N64Part.Eeprom -> "eep"; SaveFormats.N64Part.Mempak -> "mpk"; SaveFormats.N64Part.Sram -> "sra"; SaveFormats.N64Part.Flash -> "fla" }
                        Choice(".$ending", "The ${part.label} alone, for Mupen64Plus, simple64 and Project64", "$rom.$ending", BINARY, bytes(data))
                    }
                    groups += Group("In-game save", "The cartridge's save and the controller pak, in one file as RetroArch keeps them, or each part alone.",
                        listOf(Choice(".srm", "Everything in one, for RetroArch", "$rom.srm", BINARY, bytes(save))) + parts)
                }
            }
            GameSystem.Ps2 -> {
                val card = own(game).listFiles { file -> file.isFile && file.name.lowercase().startsWith("mcd001.") }?.firstOrNull()
                if (card != null) groups += Group("PS2 memory card", "The game's own card in slot 1.", listOf(
                    Choice(".ps2", "The whole card, for PCSX2", "$title.ps2", BINARY, copyOf(card))))
            }
            GameSystem.GameCube -> {
                for ((region, folder) in gcFolders(game)) {
                    val saves = gciFiles(folder).mapNotNull { file -> runCatching { SaveFormats.gci(file.readBytes()) }.getOrNull()?.let { file to it } }
                    if (saves.isEmpty()) continue
                    val label = Region.entries.firstOrNull { it.folder == region }?.label ?: region
                    val card = Choice(".raw", "Every save on one card, for Dolphin's memory card files and card tools", "MemoryCardA.$region.raw", BINARY) { to ->
                        to.writeBytes(SaveFormats.gcCard(saves.map { it.second }, region == "JAP") ?: throw SaveProblem("These saves don't fit on one memory card."))
                    }
                    groups += Group("GameCube memory card ($label)", "Slot A. Each save is a .gci, which Dolphin's GCI folders and GameCube save tools take; " +
                        "the .raw is a whole card with all of them.", saves.map { (file, gci) ->
                        Choice(gci.name.ifEmpty { file.nameWithoutExtension }, "${gci.code} · ${gci.blocks} ${if (gci.blocks == 1) "block" else "blocks"}, as .gci", file.name, BINARY, copyOf(file))
                    } + card)
                }
            }
            GameSystem.Saturn -> {
                val files = own(game).listFiles { file -> file.isFile && (file.name.endsWith(".bkr") || file.name.endsWith(".bcr")) }.orEmpty().sortedBy { it.name }
                if (files.isNotEmpty()) groups += Group("Saturn save memory", "As Beetle Saturn keeps them, for RetroArch.", files.map { file ->
                    Choice(file.extension.let { ".$it" }, if (file.name.endsWith(".bkr")) "The console's own save memory" else "The save cartridge", file.name, BINARY, copyOf(file))
                })
            }
            GameSystem.Dreamcast -> {
                val files = own(game).listFiles { file -> file.isFile && file.name.endsWith(".bin") && SaveFormats.VMU_SIZE.toLong() == file.length() }.orEmpty().sortedBy { it.name }
                if (files.isNotEmpty()) groups += Group("Dreamcast VMU", "Whole VMUs, for Flycast and VMU tools.", files.map { file ->
                    Choice(file.name.substringBeforeLast(".bin").substringAfterLast('.').let { "VMU $it" }, "As .bin", file.name, BINARY, copyOf(file))
                })
            }
            GameSystem.N3ds -> {
                val root = n3dsRoot(game)
                val saves = root?.let { File(it, "title").listFiles()?.flatMap { kind -> kind.listFiles()?.map { File(it, "data") }.orEmpty() } }
                    ?.filter { data -> data.isDirectory && data.walkTopDown().any { it.isFile } }.orEmpty()
                val extra = root?.let { File(it, "extdata/00000000").listFiles()?.filter { it.isDirectory && it.walkTopDown().any { f -> f.isFile } } }.orEmpty()
                if (root != null && saves.isNotEmpty()) {
                    val prefix = "Nintendo 3DS/" + root.relativeTo(root.parentFile!!.parentFile!!).invariantSeparatorsPath
                    groups += Group("Nintendo 3DS save", "The save folder, laid out as Azahar and Citra keep it under their SD card; " +
                        "or as a folder of save files, as Checkpoint and JKSM make on a 3DS.", listOf(
                        Choice("For Azahar or Citra", "A zip of the save's folder, in place under Nintendo 3DS", "$title 3DS save.zip", ZIP) { to ->
                            zip(to, saves.map { it to "$prefix/" + it.relativeTo(root).invariantSeparatorsPath })
                        },
                        Choice("For a 3DS (Checkpoint)", "A zip of the save files themselves", "$title Checkpoint save.zip", ZIP) { to ->
                            // Azahar keeps the save's files in data/00000001.
                            zip(to, saves.map { (File(it, "00000001").takeIf(File::isDirectory) ?: it) to title })
                        }))
                }
                if (root != null && extra.isNotEmpty()) {
                    val prefix = "Nintendo 3DS/" + root.relativeTo(root.parentFile!!.parentFile!!).invariantSeparatorsPath
                    groups += Group("Nintendo 3DS extra data", "What some games keep beside their save: shared progress and downloads. Laid out as Azahar keeps it.", listOf(
                        Choice("Extra data", "A zip, for Azahar or Citra", "$title 3DS extra data.zip", ZIP) { to ->
                            zip(to, extra.map { it to "$prefix/" + it.relativeTo(root).invariantSeparatorsPath })
                        }))
                }
            }
            else -> {}
        }
        return groups
    }

    /** Azahar's SD card folder for the console's two IDs, when the game has made one. */
    private fun n3dsRoot(game: Game): File? {
        val base = File(own(game), "Azahar/sdmc/Nintendo 3DS")
        val id0 = base.listFiles()?.singleOrNull { it.isDirectory } ?: return null
        return id0.listFiles()?.singleOrNull { it.isDirectory }
    }

    /** Each folder's files, under the given path in the zip. */
    private fun zip(to: File, folders: List<Pair<File, String>>) {
        ZipOutputStream(to.outputStream().buffered()).use { zip ->
            for ((folder, inZip) in folders) folder.walkTopDown().filter { it.isFile && !it.name.endsWith(".part") }.sortedBy { it.path }.forEach { file ->
                zip.putNextEntry(ZipEntry("$inZip/" + file.relativeTo(folder).invariantSeparatorsPath).apply { time = file.lastModified() })
                file.inputStream().use { it.copyTo(zip) }
                zip.closeEntry()
            }
        }
    }

    /** Makes the file, with the game not running. Null when it is being played. */
    suspend fun make(game: Game, choice: Choice): File? {
        var made: File? = null
        val idle = Session.withSaves(game.id) {
            out.deleteRecursively()
            out.mkdirs()
            val file = File(out, choice.name)
            choice.make(file)
            made = file
        }
        return if (idle) made else null
    }

    /** Copies a made file to where the player picked. */
    fun copy(file: File, to: Uri) {
        KestrelApp.context.contentResolver.openOutputStream(to, "w")!!.use { into -> file.inputStream().use { it.copyTo(into) } }
    }
}
