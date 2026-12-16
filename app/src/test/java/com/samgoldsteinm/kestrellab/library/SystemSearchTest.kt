package com.samgoldsteinm.kestrellab.library

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SystemSearchTest {
    @Test fun otherNamesFindTheirConsole() {
        assertEquals(GameSystem.Genesis, SystemSearch.results("genesis").first())
        assertEquals(GameSystem.Genesis, SystemSearch.results("Mega Drive").first())
        assertEquals(GameSystem.Nes, SystemSearch.results("famicom").first())
        assertEquals(GameSystem.Snes, SystemSearch.results("super famicom").first())
        assertEquals(GameSystem.PcEngine, SystemSearch.results("turbografx").first())
        assertEquals(GameSystem.Ps1, SystemSearch.results("psx").first())
        assertEquals(GameSystem.GameBoy, SystemSearch.results("gameboy").first())
    }

    @Test fun aMakerFindsAllItsConsoles() {
        val sega = SystemSearch.results("sega")
        listOf(GameSystem.Genesis, GameSystem.Saturn, GameSystem.Dreamcast, GameSystem.GameGear).forEach { assertTrue("$it", it in sega) }
        assertTrue(SystemSearch.results("zzqq").isEmpty())
        assertTrue(SystemSearch.results("  ").isEmpty())
    }

    @Test fun theListIsLetteredWithNumbersLast() {
        val letters = SystemSearch.sections.map { it.first }
        assertEquals(letters.filter { it != "#" }.sorted(), letters.filter { it != "#" })
        assertEquals(GameSystem.entries.size, SystemSearch.sections.sumOf { it.second.size })
        if ("#" in letters) assertEquals("#", letters.last())
    }

    @Test fun systemFilesAreFoundByConsoleFileOrMaker() {
        fun shown(query: String) = SystemFiles.all.filter { SystemSearch.fileScore(it.system, listOf(it.name.substringAfterLast('/')) + it.alsoCalled, query) > 0 }.map { it.system }.toSet()
        assertEquals(setOf(GameSystem.Ps1), shown("psx"))
        assertEquals(setOf(GameSystem.Ps1), shown("scph1001"))
        assertEquals(setOf(GameSystem.Dreamcast), shown("dc_boot"))
        assertTrue(GameSystem.Saturn in shown("sega") && GameSystem.Dreamcast in shown("sega"))
        assertTrue(shown("zzqq").isEmpty())
        assertEquals(SystemFiles.all.map { it.system }.toSet(), shown(""))
        // The console's own name ranks above a file that only contains the words.
        assertTrue(SystemSearch.fileScore(GameSystem.Ps1, emptyList(), "playstation") > SystemSearch.fileScore(GameSystem.Ps1, listOf("x"), "station"))
    }

    @Test fun suggestionsStartWithTheConsoleItIsFor() {
        val suggested = SystemSearch.suggested(GameSystem.Atari2600, "Kestrel.bin", GameSystem.Genesis)
        assertEquals(listOf(GameSystem.Atari2600, GameSystem.Genesis), suggested.take(2))
        assertTrue(GameSystem.ChannelF in suggested)
        assertEquals(suggested.distinct(), suggested)
        assertEquals("Sega · 1988", SystemSearch.subtitle(GameSystem.Genesis))
    }
}
