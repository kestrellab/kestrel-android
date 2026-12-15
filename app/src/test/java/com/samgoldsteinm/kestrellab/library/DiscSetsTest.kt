package com.samgoldsteinm.kestrellab.library

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DiscSetsTest {
    private fun game(name: String, folder: String = "PS1", system: GameSystem = GameSystem.Ps1) =
        Game(id = "$folder/$name", title = name, system = system, uri = "$folder/$name", fileName = name)

    private fun group(games: List<Game>, lists: Map<String, List<String>> = emptyMap()) =
        DiscSets.group(games, { it.uri.substringBeforeLast('/') }) { lists[it.id] }.map { it.fileName }

    @Test fun theDiscNumberIsFoundInTheUsualNames() {
        assertEquals(DiscSets.Numbered("final fantasy vii (usa).cue", 2), DiscSets.numbered("Final Fantasy VII (USA) (Disc 2).cue"))
        assertEquals(DiscSets.Numbered("game (europe).chd", 1), DiscSets.numbered("Game (Europe) (Disc 1 of 3).chd"))
        assertEquals(DiscSets.Numbered("game.iso", 2), DiscSets.numbered("Game [Disk 02].iso"))
        assertEquals(DiscSets.Numbered("game (usa).bin", 3), DiscSets.numbered("Game (USA) (CD3).bin"))
        assertEquals(DiscSets.Numbered("tales of symphonia.rvz", 2), DiscSets.numbered("Tales of Symphonia Disc2.rvz"))
        assertNull(DiscSets.numbered("Discworld (USA).cue"))
        assertNull(DiscSets.numbered("Crash Bandicoot (USA).cue"))
        // Two numbers say nothing for sure.
        assertNull(DiscSets.numbered("Game (Disc 1) (Disc 2).cue"))
    }

    @Test fun aPlaylistIsItsLinesWithoutComments() {
        assertEquals(listOf("Game (Disc 1).cue", "Discs/Game (Disc 2).cue"),
            DiscSets.playlist("﻿#EXTM3U\r\nGame (Disc 1).cue\r\n\r\n  .\\Discs\\Game (Disc 2).cue  \r\n# the end\r\n"))
    }

    @Test fun onlyWholeSetsAreOrdered() {
        assertEquals(listOf("a", "b", "c"), DiscSets.ordered(listOf("c" to 3, "a" to 1, "b" to 2)))
        assertNull(DiscSets.ordered(listOf("a" to 1, "c" to 3)))
        assertNull(DiscSets.ordered(listOf("a" to 1, "b" to 1)))
        assertNull(DiscSets.ordered(listOf("b" to 2, "c" to 3)))
        assertNull(DiscSets.ordered(listOf("a" to 1)))
    }

    @Test fun aNumberedSetIsOneGame() {
        val games = listOf(game("FF7 (USA) (Disc 1).cue"), game("FF7 (USA) (Disc 2).cue"), game("FF7 (USA) (Disc 3).cue"), game("Crash (USA).cue"))
        assertEquals(listOf("FF7 (USA) (Disc 1).cue", "Crash (USA).cue"), group(games))
    }

    @Test fun anIncompleteSetStaysAsItIs() {
        val games = listOf(game("FF7 (USA) (Disc 2).cue"), game("FF7 (USA) (Disc 3).cue"))
        assertEquals(games.map { it.fileName }, group(games))
        val gap = listOf(game("FF7 (USA) (Disc 1).cue"), game("FF7 (USA) (Disc 3).cue"))
        assertEquals(gap.map { it.fileName }, group(gap))
    }

    @Test fun discsInOtherFoldersOrOfOtherKindsAreApart() {
        val games = listOf(game("Game (Disc 1).cue", "A"), game("Game (Disc 2).cue", "B"), game("Game (Disc 1).chd", "C"), game("Game (Disc 2).iso", "C"))
        assertEquals(games.map { it.fileName }, group(games))
    }

    @Test fun consolesThatCantChangeDiscsKeepEveryDisc() {
        val games = listOf(game("Game (Disc 1).cue", system = GameSystem.SegaCd), game("Game (Disc 2).cue", system = GameSystem.SegaCd))
        assertEquals(games.map { it.fileName }, group(games))
    }

    @Test fun thePlaylistHidesTheDiscsItLists() {
        val list = game("Game.m3u")
        val games = listOf(list, game("Game (Disc 1).cue"), game("Game (Disc 2).cue"), game("Other.cue"), game("Game (Disc 1).cue", "PS1/Sub"))
        assertEquals(listOf("Game.m3u", "Other.cue", "Game (Disc 1).cue"), group(games, mapOf(list.id to listOf("Game (Disc 1).cue", "Game (Disc 2).cue"))))
        // A list naming discs in a folder under its own.
        assertEquals(listOf("Game.m3u", "Game (Disc 2).cue", "Other.cue"),
            group(games.filter { it.uri != "PS1/Game (Disc 1).cue" }, mapOf(list.id to listOf("sub/game (disc 1).cue"))))
        // Unread, it hides nothing; the numbered set still makes one game.
        assertEquals(listOf("Game.m3u", "Game (Disc 1).cue", "Other.cue", "Game (Disc 1).cue"), group(games))
    }
}
