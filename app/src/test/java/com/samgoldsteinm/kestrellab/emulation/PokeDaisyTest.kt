package com.samgoldsteinm.kestrellab.emulation

import com.samgoldsteinm.kestrellab.library.GameSystem
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Which games PokeDaisy's core is offered for: made-up headers only, as PokeDaisy's own launcher reads them. */
class PokeDaisyTest {
    private fun gba(code: String) = ByteArray(0x150).also { code.toByteArray(Charsets.ISO_8859_1).copyInto(it, 0xAC) }
    private fun gb(title: String) = ByteArray(0x150).also { title.toByteArray(Charsets.ISO_8859_1).copyInto(it, 0x134) }

    @Test fun theMainGbaGamesAndTheTwoHacks() {
        for (code in listOf("BPEE", "BPRE", "BPGJ", "AXVE", "AXPF", "MONE", "PUVV")) assertTrue(code, PokeDaisy.isPokemon(GameSystem.GameBoyAdvance, gba(code)))
        // Our own test program's code, and other games'.
        for (code in listOf("KSTL", "AGBE", "BPPE", "MONJ", "\u0000\u0000\u0000\u0000")) assertFalse(code, PokeDaisy.isPokemon(GameSystem.GameBoyAdvance, gba(code)))
    }

    @Test fun theMainGameBoyGamesButNotTheSpinOffs() {
        for (title in listOf("POKEMON RED", "POKEMON BLUE", "POKEMON YELLOW", "POKEMON_GLDAAUE", "PM_CRYSTAL", "PKMN HACK")) {
            assertTrue(title, PokeDaisy.isPokemon(GameSystem.GameBoy, gb(title)))
            assertTrue(title, PokeDaisy.isPokemon(GameSystem.GameBoyColor, gb(title)))
        }
        for (title in listOf("POKECARD", "POKEPINBALL", "POKEMON PINBALL", "POKEMON PC", "POKEMON-CG", "KESTREL TEST", "TETRIS"))
            assertFalse(title, PokeDaisy.isPokemon(GameSystem.GameBoyColor, gb(title)))
    }

    @Test fun onlyTheGameBoysAndTheGba() {
        assertFalse(PokeDaisy.isPokemon(GameSystem.Ds, gba("BPEE")))
        assertFalse(PokeDaisy.isPokemon(GameSystem.Nes, gb("POKEMON RED")))
        // A file too short to have a header.
        assertFalse(PokeDaisy.isPokemon(GameSystem.GameBoyAdvance, ByteArray(0x40)))
    }

    @Test fun neverAConsolesDefault() {
        for (system in PokeDaisy.systems) assertTrue(system.core != PokeDaisy.CORE)
    }
}
