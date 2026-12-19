package com.samgoldsteinm.kestrellab.library

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class SameGameTest {
    private var count = 0
    private fun game(file: String, system: GameSystem = GameSystem.Snes, known: String? = null, title: String = known?.let(GameIndex::displayTitle) ?: Library.titleOf(file)) =
        Game(id = "${count++}", title = title, system = system, uri = "games/$file", fileName = file, known = known)

    private fun found(here: Game, new: Game) = SameGame.Index(listOf(here)) { "" }.find(new)
    private fun same(one: String, other: String) = assertNotNull("$one = $other", found(game(one), game(other)))
    private fun apart(one: String, other: String) = assertNull("$one, $other", found(game(one), game(other)))

    @Test fun theSameNameIsTheSameGameWhateverItsFileIs() {
        same("Kestrel Quest.sfc", "kestrel_quest.smc")
        same("Legend of Kestrel, The (USA).sfc", "The Legend of Kestrel.sfc")
        same("Legend of Kestrel, The - Wings (USA).sfc", "Legend of Kestrel - Wings.sfc")
        same("Pok\u00e9 Kestrel.sfc", "Poke Kestrel.sfc")
        same("Moss & Stone.sfc", "Moss and Stone.sfc")
        same("Kestrel Quest.sfc", "Kestrel Quest (1).sfc")
        same("Kestrel Quest.sfc", "Kestrel Quest - Copy.sfc")
    }

    @Test fun regionsLanguagesRevisionsAndDumpsAreTheSameGame() {
        same("Kestrel Quest (USA).sfc", "Kestrel Quest (Europe) (En,Fr,De) (Rev 1).sfc")
        same("Kestrel Quest (U) [!].sfc", "Kestrel Quest (Japan) (v1.1).sfc")
        same("Kestrel Quest (USA, Europe).sfc", "Kestrel Quest (E) (M5) [a1].sfc")
        same("Kestrel Quest (USA).iso", "Kestrel Quest (USA) (Greatest Hits) [SLUS-00594].chd")
        same("Kestrel Quest.nsp", "Kestrel Quest [0100ABCD12345000][v0].nsp")
        same("Kestrel Quest [RMCE01].wbfs", "Kestrel Quest [RMCP01].rvz")
    }

    @Test fun hacksDemosDiscsAndUpdatesAreGamesOfTheirOwn() {
        apart("Kestrel Quest (USA).sfc", "Kestrel Quest (Hack).sfc")
        apart("Kestrel Quest (USA).sfc", "Kestrel Quest (USA) [T+Spa].sfc")
        apart("Kestrel Quest (USA).sfc", "Kestrel Quest (USA) (Beta).sfc")
        apart("Kestrel Quest (Disc 1).cue", "Kestrel Quest (Disc 2).cue")
        apart("Kestrel Quest (Side A).tap", "Kestrel Quest (Side B).tap")
        apart("Kestrel Quest.nsp", "Kestrel Quest [0100ABCD12345800][v65536].nsp")
        apart("Kestrel Quest.sfc", "Kestrel Quest 2.sfc")
        apart("Kestrel Fit.sfc", "Kestrel Fit+.sfc")
        same("Kestrel Quest (Disc 1).cue", "Kestrel Quest.chd")
        same("Kestrel Quest (Disc 2).cue", "Kestrel Quest (Europe) (Disc 2 of 3).chd")
    }

    @Test fun anotherConsolesGameIsAnother() =
        assertNull(found(game("Kestrel Quest.sfc"), game("Kestrel Quest.md", GameSystem.Genesis)))

    @Test fun aNameThatSaysNothingIsNotCompared() {
        apart("disc.gdi", "disc.gdi")
        apart("EBOOT.PBP", "EBOOT.PBP")
        apart("game1.iso", "game1.iso")
        // Recognised, it has a name.
        assertNotNull(found(game("disc.gdi", known = "Kestrel Quest (USA)"), game("Kestrel Quest (Japan).chd")))
    }

    @Test fun aRecognisedGameGoesByItsNameNotItsFiles() {
        val here = game("kq_final.sfc", known = "Kestrel Quest, The (USA)")
        assertNotNull(found(here, game("zz07.sfc", known = "Kestrel Quest, The (Europe)")))
        assertNotNull(found(here, game("Kestrel Quest (Japan).sfc")))
        assertNull(found(here, game("kq_final.sfc", known = "Comet Run (USA)")))
        // The name the player gave it counts as well.
        assertNotNull(found(here.copy(title = "My Quest"), game("My Quest.sfc")))
    }

    @Test fun aListOfDiscsIsNotACopyOfTheDiscBesideIt() {
        val disc = game("Kestrel Quest (Disc 1).cue", GameSystem.Ps1)
        val list = game("Kestrel Quest.m3u", GameSystem.Ps1)
        assertNull(SameGame.Index(listOf(disc)) { "PS1" }.find(list))
        assertNotNull(SameGame.Index(listOf(disc)) { it.id }.find(list))
    }

    @Test fun plainNames() {
        assertEquals("kestrelquest", SameGame.plain("The Kestrel: Quest!"))
        // The marks that make one kana another stay.
        assertEquals("\u304c", SameGame.plain("\u304c"))
        assertNull(SameGame.plain("???"))
    }
}
