package com.samgoldsteinm.kestrellab.emulation

import android.content.Context
import androidx.compose.runtime.mutableStateMapOf
import androidx.core.content.edit
import com.samgoldsteinm.kestrellab.KestrelApp
import com.samgoldsteinm.kestrellab.library.Game
import com.samgoldsteinm.kestrellab.library.GameSystem
import com.samgoldsteinm.kestrellab.library.SystemFiles

/**
 * Which emulator runs a console that has more than one, as on the iPhone (CoreChoice.swift, AlternateCores.swift) and the
 * PC: Settings > Emulator cores holds a default for each such console, and each game can choose its own (GameChoices.core).
 * A game with no choice of its own follows the console's default; with neither, it starts on the console's automatic pick,
 * the core it always had (GameSystem.core), which is the fastest. The second cores are cores/build-alternates.sh's.
 *
 * A choice a game file can't run on falls back to the automatic pick: a file type the core doesn't open, or a system file
 * it needs and System files lacks (Beetle PSX's scph5500/5501/5502.bin, Beetle Lynx's lynxboot.img). The Saturn's and the
 * PS2's automatic pick, as on the iPhone, is the core that needs no BIOS when the player has none: the faster one stays
 * the pick whenever it can play.
 *
 * Online play never follows a choice: every device of a room plays on the console's own core (OnlinePlay, docs/netplay.md).
 */
object CoreChoice {
    /** A core for the player: its library's name (lib<core>_libretro.so), its name, and one line on what it is like. */
    data class Option(val core: String, val name: String, val summary: String)

    /** The consoles with a choice, in the order Settings lists them. */
    val consoles = listOf(GameSystem.Nes, GameSystem.Snes, GameSystem.GameBoy, GameSystem.GameBoyColor, GameSystem.GameBoyAdvance,
        GameSystem.Ds, GameSystem.Ps1, GameSystem.PcEngine, GameSystem.Lynx, GameSystem.ColecoVision, GameSystem.Saturn, GameSystem.Ps2)

    /** The second cores, which keep the files they write under a game's name in a save folder of the game's own. */
    val alternates = setOf("fceumm", "nestopia", "bsnes", "sameboy", "gpsp", "desmume", "swanstation", "mednafen_psx_hw", "geargrafx",
        "mednafen_lynx", "yabause", "play", PokeDaisy.CORE)

    fun supports(system: GameSystem) = options(system).size > 1

    /** The cores for a console, its own (the automatic pick's usual core) first. */
    fun options(system: GameSystem): List<Option> = when (system) {
        GameSystem.Nes -> listOf(
            Option("mesen", "Mesen", "The most accurate. Run-ahead, cheats and online play."),
            Option("fceumm", "FCEUmm", "Light and fast, with the most unusual and unlicensed cartridge boards. No run-ahead or online play."),
            Option("nestopia", "Nestopia UE", "Accurate and light. No run-ahead or online play."))
        GameSystem.Snes -> listOf(
            Option("mesens", "Mesen-S", "Accurate, with every add-on chip. Run-ahead, cheats and online play."),
            Option("bsnes", "bsnes", "Near's accurate engine, with HD Mode 7 for sharper 3D-style maps. Heavier. No run-ahead or online play."))
        GameSystem.GameBoy, GameSystem.GameBoyColor -> listOf(
            Option("mgba", "mGBA", "Fast and accurate. Run-ahead and cheats."),
            Option("sameboy", "SameBoy", "The most accurate Game Boy engine, with Super Game Boy borders and colours. A little heavier. No run-ahead."))
        GameSystem.GameBoyAdvance -> listOf(
            Option("mgba", "mGBA", "Accurate. Run-ahead and cheats."),
            Option("gpsp", "gpSP", "Lighter, for long play on battery; less accurate. Uses its own BIOS unless yours is in System files. No run-ahead."))
        GameSystem.Ds -> listOf(
            Option("melonds", "melonDS", "Accurate and the faster of the two. Run-ahead and cheats."),
            Option("desmume", "DeSmuME", "The other DS engine, for games melonDS gets wrong. Much slower: 2D games are fine, 3D games may slow down."))
        GameSystem.Ps1 -> listOf(
            Option("pcsx_rearmed", "PCSX ReARMed", "Fast. Cheats and online play."),
            Option("swanstation", "SwanStation", "Accurate; runs without a BIOS (built-in OpenBIOS) if yours isn't in System files. Heavier. No online play."),
            Option("mednafen_psx_hw", "Beetle PSX HW", "Mednafen's accurate engine, drawn with the GPU. Needs scph5500/5501/5502.bin in System files. The heaviest."))
        GameSystem.PcEngine -> listOf(
            Option("mednafen_pce_fast", "Beetle PCE Fast", "Mednafen tuned for speed. Run-ahead and online play."),
            Option("mednafen_supergrafx", "Beetle SuperGrafx", "Mednafen with the SuperGrafx chips as well. No run-ahead or online play."),
            Option("geargrafx", "Geargrafx", "Accurate. No run-ahead or online play."))
        GameSystem.Lynx -> listOf(
            Option("handy", "Handy", "Runs without a boot ROM. Run-ahead."),
            Option("mednafen_lynx", "Beetle Lynx", "Mednafen's version of Handy. Needs your lynxboot.img in System files. No run-ahead."))
        GameSystem.ColecoVision -> listOf(
            Option("gearcoleco", "Gearcoleco", "Accurate, with the Super Game Module. Online play."),
            Option("jollycv", "JollyCV", "Accurate and light, with the Super Game Module. No online play."))
        GameSystem.Saturn -> listOf(
            Option("mednafen_saturn", "Beetle Saturn", "The most accurate. Needs your Saturn BIOS in System files."),
            Option("yabause", "Yabause", "Lighter, and runs without a BIOS (built-in stand-in). Fewer games run correctly."))
        GameSystem.Ps2 -> listOf(
            Option("armsx2", "ARMSX2", "The most compatible and fastest. Needs your PS2 BIOS in System files."),
            Option("play", "Play!", "Runs without a BIOS, and opens .cue images as they are. Slower than ARMSX2, and fewer games are playable."))
        else -> emptyList()
    }

    /** The automatic pick, for consoles where it depends on the BIOS; null where the console's own core is the default. */
    fun automaticSummary(system: GameSystem): String? = when (system) {
        GameSystem.Saturn -> "Beetle Saturn when your Saturn BIOS is in System files, otherwise Yabause."
        GameSystem.Ps2 -> "ARMSX2 when your PS2 BIOS is in System files, otherwise Play!."
        else -> null
    }

    /** What switching cores does to a game's saves. */
    fun switchNote(system: GameSystem): String = when (system) {
        GameSystem.Ds -> "Save states from the other core won't load. DeSmuME keeps a game's saves in a file of its own, so in-game saves made on one core don't show on the other; switching back finds them again."
        GameSystem.Saturn -> "Save states from the other core won't load. Each core keeps the Saturn's save memory in its own file, so in-game saves made on one core don't show on the other; switching back finds them again."
        GameSystem.Ps2 -> "Save states from the other core won't load. Each core keeps its own memory cards, so in-game saves made on one core may not show on the other; switching back finds them again."
        else -> "Save states from the other core won't load. Battery saves (the game's own saves) carry over."
    }

    fun name(core: String, system: GameSystem) = options(system).firstOrNull { it.core == core }?.name
        ?: PokeDaisy.option.takeIf { it.core == core }?.name ?: core

    /** The cores this game can choose from: its console's, and PokeDaisy's companion core for a Pokémon game (never a
     *  console's default). Reads the game's header the first time: off the main thread. */
    fun options(game: Game): List<Option> = options(game.system) + listOfNotNull(PokeDaisy.option.takeIf { PokeDaisy.offered(game) })

    // ---- Settings' defaults ----

    private val store by lazy { KestrelApp.context.getSharedPreferences("cores", Context.MODE_PRIVATE) }
    private val defaults = mutableStateMapOf<String, String>()
    private var read = false

    private fun known(): Map<String, String> {
        if (!read) {
            read = true
            store.all.forEach { (key, value) -> if (value is String) defaults[key] = value }
        }
        return defaults
    }

    /** Settings' default for the console; null is Automatic (the console's own core, or its automatic pick). */
    fun systemDefault(system: GameSystem): String? = known()[system.id]?.takeIf { core -> options(system).any { it.core == core } }

    /** Null goes back to Automatic. */
    fun setDefault(system: GameSystem, core: String?) {
        known()
        if (core == null || options(system).none { it.core == core }) defaults.remove(system.id) else defaults[system.id] = core
        store.edit { if (core == null) remove(system.id) else putString(system.id, core) }
    }

    /** The title of Settings' default, for "Use default (...)". */
    fun defaultTitle(system: GameSystem): String =
        systemDefault(system)?.let { name(it, system) } ?: if (automaticSummary(system) != null) "Automatic" else options(system).firstOrNull()?.name.orEmpty()

    // ---- The core a game starts on ----

    /** The core this game asked for: its own choice, then Settings' default; null is Automatic. */
    fun requested(game: Game): String? {
        if (!supports(game.system)) return null
        val own = GameSettings[game].core
        if (own != null && options(game).any { it.core == own }) return own
        return systemDefault(game.system)
    }

    /** The core a game runs on. Online, always the console's own (its rooms' copy, [room]): every device of a room plays alike. Off the main thread. */
    fun forGame(game: Game, online: Boolean = false): String {
        if (online) return room(game.system)
        if (!supports(game.system)) return game.system.core
        val chosen = requested(game)
        return if (chosen != null && canRun(chosen, game)) chosen else automatic(game)
    }

    /**
     * The core an online room plays a console on: its own, or for Nintendo 64 a second copy of it built for rooms, with the
     * PC's and the iPhone's arithmetic (cores/build-more.sh, docs/online-cores.md "Fractions"). The usual one stays the
     * faster, for playing alone; the room's copy is used only for that session and never saved as a choice.
     */
    fun room(system: GameSystem): String = if (system == GameSystem.N64) "${system.core}_online" else system.core

    /** The Saturn and the PS2 without the player's BIOS start on the core that needs none. */
    fun automatic(game: Game): String = when {
        game.system == GameSystem.Saturn && SystemFiles.missing(GameSystem.Saturn) != null -> "yabause"
        game.system == GameSystem.Ps2 && SystemFiles.missing(GameSystem.Ps2) != null -> "play"
        else -> game.system.core
    }

    /** False for a core that can't open this game's file, or is missing a system file it can't do without. */
    fun canRun(core: String, game: Game): Boolean {
        if (extensions(core)?.contains(game.extension.lowercase()) == false) return false
        return when (core) {
            "mednafen_psx_hw" -> listOf("scph5500.bin", "scph5501.bin", "scph5502.bin").any(SystemFiles::has)
            "mednafen_lynx" -> SystemFiles.has("lynxboot.img")
            "jollycv" -> SystemFiles.has("colecovision.rom") || SystemFiles.has("coleco.rom")
            "mednafen_saturn" -> SystemFiles.missing(GameSystem.Saturn) == null
            "armsx2" -> SystemFiles.missing(GameSystem.Ps2) == null
            PokeDaisy.CORE -> PokeDaisy.offered(game)
            else -> true
        }
    }

    /** The endings each second core opens, where it opens fewer than the console's own; null where it opens them all. */
    private fun extensions(core: String): Set<String>? = when (core) {
        "swanstation" -> setOf("exe", "psexe", "cue", "bin", "img", "iso", "chd", "pbp", "ecm", "mds", "m3u")
        "mednafen_psx_hw" -> setOf("exe", "cue", "toc", "ccd", "m3u", "pbp", "chd", "bin", "img", "iso")
        "bsnes" -> setOf("sfc", "smc", "bs")
        "desmume" -> setOf("nds", "ids", "bin")
        "geargrafx" -> setOf("pce", "sgx")
        "mednafen_lynx" -> setOf("lnx", "lyx", "o")
        // JollyCV as the ColecoVision's second core: not .ddp tapes (ADAM).
        "jollycv" -> setOf("col", "cv", "rom", "bin")
        else -> null
    }

    /** Whether the core needs the console's system files checked before it starts: the two that run without a BIOS don't. */
    fun needsSystemFiles(core: String) = core != "yabause" && core != "play"

    private val translated = android.os.Build.SUPPORTED_ABIS.firstOrNull()?.startsWith("x86") == true

    /** Options set for a second core unless the player chose otherwise; the console's own core keeps GameSystem's. */
    fun options(core: String): Map<String, String> = when (core) {
        // Its ARM64 recompiler, with fastmem through a table; the software renderer, which needs no graphics context and is
        // the most accurate; the console's own resolution keeps it light. Where ARM code is translated (an x86 device or
        // emulator) the recompiler's code and its fault handler go wrong, so it interprets instead.
        "swanstation" -> mapOf("swanstation_CPU_ExecutionMode" to if (translated) "CachedInterpreter" else "Recompiler",
            "swanstation_CPU_FastmemMode" to if (translated) "Disabled" else "LUT",
            "swanstation_GPU_Renderer" to "Software", "swanstation_GPU_ResolutionScale" to "1")
        // Drawn with OpenGL ES 3, with Lightrec, its recompiler, at the console's own resolution.
        "mednafen_psx_hw" -> mapOf("beetle_psx_hw_renderer" to "hardware_gl", "beetle_psx_hw_cpu_dynarec" to "execute",
            "beetle_psx_hw_internal_resolution" to "1x(native)")
        // The interpreter (the only CPU mode in an arm64 build), the screens stacked as melonDS draws them, and a finger on
        // the bottom screen as the stylus, with no cursor of its own. Two threads draw 3D.
        "desmume" -> mapOf("desmume_cpu_mode" to "interpreter", "desmume_screens_layout" to "top/bottom", "desmume_screens_gap" to "0",
            "desmume_pointer_mouse" to "enabled", "desmume_pointer_type" to "touch", "desmume_num_cores" to "2")
        // A TV picture is 4:3 (its default is square pixels).
        "geargrafx" -> mapOf("geargrafx_aspect_ratio" to "4:3 DAR")
        // The player's gba_bios.bin when it is in System files, otherwise its own free BIOS.
        "gpsp" -> mapOf("gpsp_bios" to "auto")
        // Super Game Boy games start on the Super Game Boy, with their border and colours.
        "sameboy" -> mapOf("sameboy_model" to "Auto (SGB)", "sameboy_border" to "Super Game Boy only")
        // Its built-in stand-in BIOS when the player has no saturn_bios.bin.
        "yabause" -> mapOf("yabause_force_hle_bios" to "disabled")
        else -> emptyMap()
    }

    /** The controller a core is told it has, where its number differs from the console's own core's. */
    fun controller(core: String, system: GameSystem): Int? = when (core) {
        // SwanStation's DualShock (RETRO_DEVICE_SUBCLASS(ANALOG, 0)); PCSX ReARMed's and Beetle PSX's is subclass 1.
        "swanstation" -> (1 shl 8) or 5
        else -> system.controller
    }

    /** Emulators that write files of their own under fixed names, or under the game's: each game gets a folder. */
    fun ownFolder(core: String) = core !in setOf("mesen", "mesens", "mgba", "clownmdemu")
}
