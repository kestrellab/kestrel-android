package com.samgoldsteinm.kestrellab.library

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LibraryOrganizingTest {
    private fun game(file: String, system: GameSystem = GameSystem.Snes, year: Int? = null, genre: String? = null, players: Int? = null) =
        Game(id = file, title = Library.titleOf(file), system = system, uri = "games/$file", fileName = file, year = year, genre = genre, players = players)

    private val found = Known("Kestrel Quest, The (USA)", 1993, "Platform", 2)

    @Test fun aRecognisedGameTakesTheDatabasesNameAndFacts() {
        val game = Library.recognised(game("kq_final.sfc"), found, null)
        assertEquals("The Kestrel Quest", game.title)
        assertEquals("Kestrel Quest, The (USA)", game.known)
        assertEquals(1993, game.year)
        assertEquals("Platform", game.genre)
        assertEquals(2, game.players)
        assertEquals(GameIndex.VERSION, game.checked)
        assertEquals("USA", game.region)
    }

    @Test fun thePlayersOwnNameAndFactsAreKept() {
        val named = Library.renamed(game("kq_final.sfc"), "My Quest")
        assertEquals("kq final", named.originalTitle)
        val looked = Library.recognised(named.copy(year = 2001, factsByHand = true), found, null)
        assertEquals("My Quest", looked.title)
        assertEquals(2001, looked.year)
        assertNull(looked.genre)
        assertEquals("Kestrel Quest, The (USA)", looked.known)
        // Renaming back to the same name changes nothing.
        assertEquals(named, Library.renamed(named, " My Quest "))
    }

    @Test fun aGameMovedToAnotherConsoleIsLookedUpAgain() {
        val looked = Library.recognised(game("kestrel.bin", GameSystem.Atari2600), found, GameSystem.Genesis)
        assertEquals("genesis", looked.looksLike)
        val moved = Library.moved(looked, GameSystem.Genesis)
        assertEquals(GameSystem.Genesis, moved.system)
        assertEquals(0, moved.checked)
        assertNull(moved.known)
        assertNull(moved.looksLike)
        assertNull(moved.year)
        assertEquals("kestrel", moved.title)
        assertTrue(moved.systemByHand)
        // Chosen by hand, it isn't said to look like another console's again.
        assertNull(Library.recognised(moved, null, GameSystem.Atari2600).looksLike)
    }

    @Test fun theReleaseYearSortPutsTheNewestFirstAndUnknownLast() {
        val games = listOf(game("b.sfc", year = 1991), game("a.sfc"), game("c.sfc", year = 1995), game("d.sfc", year = 1991))
        val sorted = Library.sorted(games, null, "", LibrarySort.Year, false, LibraryFilter())
        assertEquals(listOf("c.sfc", "b.sfc", "d.sfc", "a.sfc"), sorted.map { it.fileName })
    }

    @Test fun recentlyAddedPutsTheLastAddedFirst() {
        val games = listOf(game("b.sfc").copy(addedAt = 100), game("c.sfc").copy(addedAt = 300), game("a.sfc").copy(addedAt = 100), game("d.sfc").copy(addedAt = 200))
        assertEquals(listOf("c.sfc", "d.sfc", "a.sfc", "b.sfc"), Library.recentlyAdded(games).map { it.fileName })
    }

    @Test fun filtersNarrowByGenrePlayersDecadeAndCollection() {
        val games = listOf(game("a.sfc", year = 1991, genre = "Racing", players = 2), game("b.sfc", year = 1995, genre = "Platform", players = 1),
            game("c.sfc", year = 2003, genre = "Racing", players = 4), game("d.sfc"))
        fun shown(filter: LibraryFilter) = Library.sorted(games, null, "", LibrarySort.Title, false, filter).map { it.fileName }
        assertEquals(listOf("a.sfc", "c.sfc"), shown(LibraryFilter(genre = "Racing")))
        assertEquals(listOf("a.sfc", "c.sfc"), shown(LibraryFilter(players = 2)))
        assertEquals(listOf("a.sfc", "b.sfc"), shown(LibraryFilter(decade = 1990)))
        assertEquals(listOf("b.sfc", "d.sfc"), shown(LibraryFilter(GameCollection("x", "Mine", listOf("d.sfc", "b.sfc")))))
        assertFalse(LibraryFilter(GameCollection("x", "Mine")).narrowing)
        assertTrue(LibraryFilter(decade = 1990).narrowing)
        assertEquals(listOf("Platform", "Racing"), LibraryFilter.genres(games))
        assertEquals(listOf(1990, 2000), LibraryFilter.decades(games))
        assertEquals(listOf(2, 3, 4), LibraryFilter.playerCounts(games))
        // Search finds the database's name too.
        val known = games.map { if (it.fileName == "d.sfc") it.copy(known = "Falcon Flight (Japan)") else it }
        assertEquals(listOf("d.sfc"), Library.sorted(known, null, "falcon", LibrarySort.Title, false, LibraryFilter()).map { it.fileName })
    }

    @Test fun collectionsAreMadeFilledRenamedAndDeleted() {
        val edits = Collections.Edits
        assertNull(edits.create(emptyList(), "   ", emptyList(), "1", 0))
        var all = edits.create(emptyList(), " Couch co-op ", listOf("a", "a", "b"), "1", 5)!!.first
        assertEquals(listOf(GameCollection("1", "Couch co-op", listOf("a", "b"), 5)), all)
        all = edits.create(all, "Later", emptyList(), "2", 6)!!.first
        all = edits.toggle(all, "c", "1")
        assertEquals(listOf("a", "b", "c"), all[0].games)
        all = edits.toggle(all, "a", "1")
        assertEquals(listOf("b", "c"), all[0].games)
        all = edits.add(all, listOf("b", "d"), "2")
        assertEquals(listOf("b", "d"), all[1].games)
        all = edits.remove(all, listOf("b", "x"), "2")
        assertEquals(listOf("d"), all[1].games)
        all = edits.rename(all, "2", "Someday")
        assertEquals("Someday", all[1].name)
        assertEquals(all, edits.rename(all, "2", " "))
        all = edits.delete(all, "1")
        assertEquals(listOf("2"), all.map { it.id })
    }
}
