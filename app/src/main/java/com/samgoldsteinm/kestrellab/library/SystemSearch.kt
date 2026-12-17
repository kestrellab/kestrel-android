package com.samgoldsteinm.kestrellab.library

import java.text.Normalizer

/**
 * What the system picker knows about each console: its maker and other names, for its grey line and for searching
 * ("genesis" finds the Mega Drive's console, "famicom" the NES, "sega" every Sega console). As on the iPhone.
 */
object SystemSearch {
    class Facts(val maker: String?, val aliases: List<String> = emptyList())

    fun facts(system: GameSystem): Facts = when (system) {
        GameSystem.ChannelF -> Facts("Fairchild", listOf("fairchild channel f"))
        GameSystem.Atari2600 -> Facts("Atari", listOf("vcs", "atari vcs", "2600"))
        GameSystem.Odyssey2 -> Facts("Magnavox", listOf("videopac", "philips videopac", "philips", "odyssey 2", "o2"))
        GameSystem.Intellivision -> Facts("Mattel", listOf("intv"))
        GameSystem.GameAndWatch -> Facts("Nintendo", listOf("game and watch", "g&w", "lcd"))
        GameSystem.CreatiVision -> Facts("VTech", listOf("dick smith wizard"))
        GameSystem.ColecoVision -> Facts("Coleco", listOf("coleco", "adam"))
        GameSystem.Atari5200 -> Facts("Atari", listOf("5200"))
        GameSystem.Vectrex -> Facts("GCE", listOf("milton bradley"))
        GameSystem.Nes -> Facts("Nintendo", listOf("famicom", "fc", "nintendo entertainment system", "famicom disk system", "fds"))
        GameSystem.Sg1000 -> Facts("Sega", listOf("sg1000", "sc-3000", "sc3000"))
        GameSystem.MyVision -> Facts("Nichibutsu")
        GameSystem.SuperCassetteVision -> Facts("Epoch", listOf("scv"))
        GameSystem.MasterSystem -> Facts("Sega", listOf("sms", "mark iii", "sega mark iii", "sega master system"))
        GameSystem.Atari7800 -> Facts("Atari", listOf("7800"))
        GameSystem.PcEngine -> Facts("NEC", listOf("turbografx", "turbografx-16", "tg16", "tg-16", "pce", "pc engine cd", "turbografx-cd", "cd-rom2"))
        GameSystem.Genesis -> Facts("Sega", listOf("mega drive", "megadrive", "md", "sega genesis"))
        GameSystem.GameBoy -> Facts("Nintendo", listOf("gameboy", "dmg", "super game boy", "sgb"))
        GameSystem.Lynx -> Facts("Atari", listOf("atari lynx"))
        GameSystem.SuperGrafx -> Facts("NEC", listOf("sgx", "super grafx", "pc engine supergrafx"))
        GameSystem.Snes -> Facts("Nintendo", listOf("super famicom", "sfc", "super nintendo", "satellaview"))
        GameSystem.GameGear -> Facts("Sega", listOf("gg", "sega game gear"))
        GameSystem.NeoGeo -> Facts("SNK", listOf("neogeo", "aes", "mvs"))
        GameSystem.Msx -> Facts("ASCII", listOf("msx2", "msx2+", "microsoft"))
        GameSystem.SegaCd -> Facts("Sega", listOf("mega cd", "mega-cd", "megacd", "scd"))
        GameSystem.Supervision -> Facts("Watara", listOf("quickshot"))
        GameSystem.Jaguar -> Facts("Atari", listOf("atari jaguar", "jag"))
        GameSystem.MegaDuck -> Facts("Welback", listOf("cougar boy", "duck"))
        GameSystem.NeoGeoCd -> Facts("SNK", listOf("neogeo cd", "ngcd", "cdz"))
        GameSystem.Ps1 -> Facts("Sony", listOf("ps1", "psx", "psone", "playstation 1"))
        GameSystem.Saturn -> Facts("Sega", listOf("saturn", "ss"))
        GameSystem.VirtualBoy -> Facts("Nintendo", listOf("vb", "vboy"))
        GameSystem.N64 -> Facts("Nintendo", listOf("n64", "ultra 64"))
        GameSystem.GameBoyColor -> Facts("Nintendo", listOf("gameboy color", "game boy colour", "cgb"))
        GameSystem.NeoGeoPocket -> Facts("SNK", listOf("ngpc", "neo geo pocket color", "neogeo pocket"))
        GameSystem.Dreamcast -> Facts("Sega", listOf("dc"))
        GameSystem.Vmu -> Facts("Sega", listOf("visual memory", "vms", "dreamcast vmu"))
        GameSystem.WonderSwan -> Facts("Bandai", listOf("ws", "wsc", "wonderswan color", "swancrystal"))
        GameSystem.Ps2 -> Facts("Sony", listOf("ps2", "playstation2"))
        GameSystem.GameBoyAdvance -> Facts("Nintendo", listOf("gameboy advance", "advance"))
        GameSystem.GameCube -> Facts("Nintendo", listOf("gc", "gcn", "ngc", "game cube"))
        GameSystem.Xbox -> Facts("Microsoft", listOf("original xbox"))
        GameSystem.PokemonMini -> Facts("Nintendo", listOf("pokemini", "pokemon"))
        GameSystem.Ds -> Facts("Nintendo", listOf("ds", "nds", "dsi"))
        GameSystem.Psp -> Facts("Sony", listOf("playstation portable"))
        GameSystem.Wii -> Facts("Nintendo")
        GameSystem.N3ds -> Facts("Nintendo", listOf("3ds", "2ds", "new 3ds"))
        GameSystem.WiiU -> Facts("Nintendo", listOf("wiiu"))
        GameSystem.Switch -> Facts("Nintendo", listOf("switch", "ns", "nx"))
        GameSystem.Switch2 -> Facts("Nintendo", listOf("switch2", "ns2"))
        GameSystem.IphoneOs -> Facts("Apple", listOf("iphone", "ipod touch", "ipa", "ios"))
        GameSystem.Vita -> Facts("Sony", listOf("vita", "ps vita", "psvita", "psv"))
        GameSystem.Naomi -> Facts("Sega", listOf("naomi 2", "naomi2", "sega naomi"))
        GameSystem.Atomiswave -> Facts("Sammy", listOf("aw", "sammy atomiswave"))
        GameSystem.Arcade -> Facts(null, listOf("mame", "coin-op", "cps", "cps1", "cps2", "cps3", "coin op"))
        GameSystem.Chip8 -> Facts(null, listOf("chip 8", "schip", "super-chip", "xo-chip"))
        GameSystem.Uzebox -> Facts(null)
        GameSystem.Pico8 -> Facts("Lexaloffle", listOf("pico", "pico 8", "p8"))
        GameSystem.Tic80 -> Facts("Nesbox", listOf("tic"))
        GameSystem.LowResNx -> Facts(null, listOf("lowres"))
        GameSystem.Arduboy -> Facts(null)
        GameSystem.Wasm4 -> Facts(null, listOf("wasm"))
        GameSystem.MicroW8 -> Facts(null, listOf("micro w8"))
        GameSystem.GameTank -> Facts(null)
        GameSystem.PcFx -> Facts("NEC", listOf("pc fx", "pcfx"))
        GameSystem.C64 -> Facts("Commodore", listOf("c64", "commodore 64", "c=64"))
        GameSystem.Amiga -> Facts("Commodore", listOf("amiga 500", "a500", "a1200"))
        GameSystem.Dos -> Facts("Microsoft", listOf("ms-dos", "msdos", "pc", "ibm pc", "dosbox"))
        GameSystem.Pet -> Facts("Commodore", listOf("pet", "cbm"))
        GameSystem.AppleII -> Facts("Apple", listOf("apple 2", "apple ][", "apple iie", "apple //e"))
        GameSystem.Atari8bit -> Facts("Atari", listOf("atari 800", "800xl", "130xe", "atari xl", "atari xe"))
        GameSystem.Vic20 -> Facts("Commodore", listOf("vic 20", "vic20", "vc-20"))
        GameSystem.Zx81 -> Facts("Sinclair", listOf("zx 81", "timex 1000"))
        GameSystem.ZxSpectrum -> Facts("Sinclair", listOf("spectrum", "zx", "speccy"))
        GameSystem.X1 -> Facts("Sharp", listOf("x1 turbo"))
        GameSystem.Pc98 -> Facts("NEC", listOf("pc-9801", "pc9801", "pc98"))
        GameSystem.AmstradCpc -> Facts("Amstrad", listOf("cpc", "cpc 464", "cpc 6128"))
        GameSystem.Plus4 -> Facts("Commodore", listOf("plus 4", "c16", "commodore 16"))
        GameSystem.Mac -> Facts("Apple", listOf("macintosh", "classic mac", "mac ii"))
        GameSystem.C128 -> Facts("Commodore", listOf("c128", "commodore 128"))
        GameSystem.AtariSt -> Facts("Atari", listOf("st", "atari st", "520st", "1040st"))
        // A console added later, until it has its own line here.
        else -> Facts(null)
    }

    /** The machines made for new games, which have no maker to name. */
    private val fantasy = setOf(GameSystem.Chip8, GameSystem.Uzebox, GameSystem.Pico8, GameSystem.Tic80, GameSystem.LowResNx, GameSystem.Arduboy,
        GameSystem.Wasm4, GameSystem.MicroW8, GameSystem.GameTank)

    /** The grey line under a console's name: its maker and year ("Sega · 1988"), or what kind of machine it is. */
    fun subtitle(system: GameSystem): String {
        val maker = facts(system).maker ?: when {
            system in fantasy -> "Fantasy console"
            system.computer -> "Home computer"
            else -> null
        }
        // Arcade boards of every maker and year, on MAME.
        if (system == GameSystem.Arcade) return "MAME ${ArcadeSets.mameVersion}"
        return listOfNotNull(maker, system.year.toString()).joinToString(" · ")
    }

    /** Lower case, without accents. */
    fun fold(text: String) = Normalizer.normalize(text, Normalizer.Form.NFD).replace(Regex("""\p{Mn}"""), "").lowercase()

    /** Letters and digits only, so "game boy", "gameboy" and "Game-Boy" are the same. */
    fun compact(text: String) = fold(text).filter { it.isLetterOrDigit() }

    /** Every console, A to Z. */
    val alphabetical: List<GameSystem> by lazy { GameSystem.entries.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { fold(it.label) }) }

    /** The letter a console is listed under; names that don't start with a letter go last, under "#". */
    fun letter(system: GameSystem): String = fold(system.label).firstOrNull()?.takeIf { it in 'a'..'z' }?.uppercase() ?: "#"

    /** The A to Z list by first letter. */
    val sections: List<Pair<String, List<GameSystem>>> by lazy {
        alphabetical.groupBy(::letter).toList().sortedBy { (letter, _) -> if (letter == "#") "~" else letter }
    }

    /** How well a console matches what was typed; 0 is not at all. Its name counts most, then its tag and other names, then its maker. */
    fun score(system: GameSystem, query: String): Int {
        val q = fold(query).trim()
        val qc = compact(query)
        if (qc.isEmpty()) return 0
        val facts = facts(system)
        var best = match(system.label, q, qc, 100, 80, 60, 40)
        best = maxOf(best, match(system.tag, q, qc, 90, 65, 0, 0))
        best = maxOf(best, match(system.id, q, qc, 85, 60, 0, 0))
        for (alias in facts.aliases) best = maxOf(best, match(alias, q, qc, 85, 65, 55, 30))
        facts.maker?.let { best = maxOf(best, match(it, q, qc, 50, 45, 40, 0)) }
        return best
    }

    private fun match(text: String, q: String, qc: String, exact: Int, prefix: Int, word: Int, inside: Int): Int {
        val t = fold(text)
        val tc = compact(text)
        if (t == q || tc == qc) return exact
        if (t.startsWith(q) || tc.startsWith(qc)) return prefix
        if (word > 0 && t.split(Regex("""[^\p{L}\p{N}]+""")).any { it.isNotEmpty() && it.startsWith(qc) }) return word
        if (inside > 0 && qc.length >= 2 && qc in tc) return inside
        return 0
    }

    /**
     * How well a system file matches what was typed: by its console (any of its names, or its maker), or by its file's
     * name and the other names it goes by ("scph", "dc_boot"). 0 is not at all; anything matches an empty search.
     */
    fun fileScore(system: GameSystem, names: List<String>, query: String): Int {
        val qc = compact(query)
        if (qc.isEmpty()) return 1
        val byName = names.map(::compact).maxOfOrNull { name -> if (name.startsWith(qc)) 70 else if (qc.length >= 2 && qc in name) 50 else 0 } ?: 0
        return maxOf(score(system, query), byName)
    }

    /** The consoles matching what was typed, the best first, then A to Z. */
    fun results(query: String): List<GameSystem> =
        alphabetical.map { it to score(it, query) }.filter { it.second > 0 }.sortedByDescending { it.second }.map { it.first }

    /** The consoles to offer first for a game: where it is now, what it seems to be, then the others that open its kind of file. */
    fun suggested(current: GameSystem, fileName: String, looksLike: GameSystem? = null): List<GameSystem> {
        val ending = fileName.substringAfterLast('.', "").lowercase()
        val opening = GameSystem.entries.filter { ending in it.extensions } + GameSystem.alsoFor(ending) +
            (if (ending in Discs.extensions) Discs.systems.sortedBy { it.ordinal } else emptyList()) +
            (if (ending in GameSystem.sharedExtensions) GameSystem.sharedConsoles else emptyList())
        return (listOf(current) + listOfNotNull(looksLike) + opening).distinct()
    }
}
