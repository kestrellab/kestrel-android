package com.samgoldsteinm.kestrellab.emulation

import android.net.Uri
import com.samgoldsteinm.kestrellab.library.Game
import com.samgoldsteinm.kestrellab.library.GameSystem
import com.samgoldsteinm.kestrellab.library.Library
import java.util.concurrent.ConcurrentHashMap

/**
 * PokeDaisy's companion core (cores/build-pokedaisy.sh), based on PokeDaisy by Lidor Itzhari - https://pokedaisy.com:
 * mGBA with a Pokémon companion (party, Pokédex, map, bag, battle hints, a widescreen overworld) drawn into the core's own
 * picture, so it needs no screens of the app's. A second core offered only for Game Boy, Color and Advance Pokémon games,
 * in a game's own Game settings > Core: never a console's default, and never online (CoreChoice.forGame keeps a room on
 * the console's own mGBA).
 *
 * Which games: the rule of PokeDaisy's own launcher (pokemon_rom in its linux/main.c), the same in the iPhone and PC apps:
 * the cartridge's header, never its name.
 *
 * Its buttons: X opens the companion, Y (standing in for a stick press) its quick menu. A controller's upper and left
 * face buttons send them as they are; the touch buttons get DAISY and QUICK while this core is playing (TouchPad's faces,
 * placed on every housing by SkinLayout's skinLayout).
 * It is handed the game's own save folder and keeps its settings in a pokedaisy folder there. The host answers none of
 * its own environment calls, its link opener (0x2000F) included, so it shows no links and nothing reaches the network.
 */
object PokeDaisy {
    const val CORE = "pokedaisy_gbc"

    val systems = setOf(GameSystem.GameBoy, GameSystem.GameBoyColor, GameSystem.GameBoyAdvance)

    val option = CoreChoice.Option(CORE, "PokeDaisy",
        "Based on PokeDaisy by Lidor Itzhari (pokedaisy.com): mGBA with a Pokémon companion, its party, Pokédex, map, bag and " +
            "battle hints, and a widescreen overworld. DAISY (X on a controller) opens it, QUICK (Y) its quick menu. Not used online.")

    /** The retail GBA games' codes without their language letter (FireRed, LeafGreen, Emerald, Ruby, Sapphire), and two hacks' own. */
    private val gbaCodes = listOf("BPR", "BPG", "BPE", "AXV", "AXP", "MONE", "PUVV")
    /** Pinball, the card games and the like, whose titles start as the main games' do. */
    private val spinOffs = listOf("POKECARD", "POKEPINBALL", "POKEMON PC", "POKEMONPC", "POKEMON-CG", "POKEMON PINB")

    /** A main Pokémon game by its cartridge header (at least its first 0x150 bytes): a GBA game code, or a Game Boy title. */
    fun isPokemon(system: GameSystem, head: ByteArray): Boolean {
        fun text(at: Int, count: Int) = if (head.size < at + count) null else String(head, at, count, Charsets.ISO_8859_1)
        return when (system) {
            GameSystem.GameBoyAdvance -> text(0xAC, 4)?.let { code -> gbaCodes.any { code.startsWith(it) } } == true
            GameSystem.GameBoy, GameSystem.GameBoyColor -> {
                val title = text(0x134, 16) ?: return false
                spinOffs.none { title.startsWith(it) } && (title.startsWith("POKE") || title.startsWith("PM_") || title.startsWith("PK"))
            }
            else -> false
        }
    }

    /** What each game's header said, by its id: read once. */
    private val known = ConcurrentHashMap<String, Boolean>()

    /** The self-test's own program, which is no Pokémon game, may start on this core (debug builds only set it). */
    @Volatile var testProgram: String? = null

    /** Offered for this game. Reads its header the first time: off the main thread. */
    fun offered(game: Game): Boolean {
        if (game.system !in systems) return false
        if (game.id == testProgram) return true
        return known.getOrPut(game.id) {
            runCatching {
                val uri = Uri.parse(game.uri)
                // A file in the cloud would have to be downloaded to be read: it goes by its name, as their launcher does
                // with discs it can't read.
                if (uri.scheme != "file" && Library.isCloud(uri)) return@runCatching "pokemon" in game.fileName.lowercase()
                val head = Library.stream(game).use { input ->
                    val bytes = ByteArray(0x150)
                    var got = 0
                    while (got < bytes.size) { val n = input.read(bytes, got, bytes.size - got); if (n < 0) break; got += n }
                    bytes.copyOf(got)
                }
                isPokemon(game.system, head)
            }.getOrDefault(false)
        }
    }

    /** While this core plays: the companion's key and its quick menu's, as touch buttons. */
    val companionKey = Pad.X to "DAISY"
    val menuKey = Pad.Y to "QUICK"

    /** The layouts' tests draw them without a game. */
    @Volatile var testKeys = false

    /** Whether the touch buttons have the companion's keys: while a game plays on this core. */
    fun keysShown() = testKeys || (com.samgoldsteinm.kestrellab.App.playing != null && Session.core == CORE)
}
