package com.samgoldsteinm.kestrellab.library

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HomeShortcutsTest {
    private fun game(folder: String, name: String, system: GameSystem = GameSystem.Nes) =
        Game(id = "$folder/$name", title = name.substringBeforeLast('.'), system = system, uri = "$folder/$name", fileName = name)

    @Test fun aShortcutFindsItsGameById() {
        val games = listOf(game("a", "One.nes"), game("a", "Two.nes"))
        assertEquals("a/Two.nes", HomeShortcuts.find(games, HomeShortcuts.Target("a/Two.nes", "Two.nes", "nes"))?.id)
    }

    @Test fun aGameAddedAgainFromAnotherFolderIsFoundByItsFileAndConsole() {
        val games = listOf(game("b", "One.nes"), game("b", "One.sfc", GameSystem.Snes))
        assertEquals("b/One.nes", HomeShortcuts.find(games, HomeShortcuts.Target("a/One.nes", "One.nes", "nes"))?.id)
    }

    @Test fun aRemovedGameIsNotFound() {
        assertNull(HomeShortcuts.find(listOf(game("a", "Two.nes")), HomeShortcuts.Target("a/One.nes", "One.nes", "nes")))
        // Not when the file is on another console only, nor when two copies would leave it a guess.
        assertNull(HomeShortcuts.find(listOf(game("b", "One.nes", GameSystem.GameBoy)), HomeShortcuts.Target("a/One.nes", "One.nes", "nes")))
        assertNull(HomeShortcuts.find(listOf(game("b", "One.nes"), game("c", "One.nes")), HomeShortcuts.Target("a/One.nes", "One.nes", "nes")))
        assertNull(HomeShortcuts.find(listOf(game("b", "One.nes")), HomeShortcuts.Target("a/One.nes", null, null)))
    }
}
