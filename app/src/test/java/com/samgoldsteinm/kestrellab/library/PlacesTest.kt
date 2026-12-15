package com.samgoldsteinm.kestrellab.library

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlacesTest {
    private val pkg = "com.samgoldsteinm.kestrellab"
    private val device = "/storage/emulated/0/Android/data/$pkg/files"
    private val card = "/storage/1A2B-3C4D/Android/data/$pkg/files"

    @Test fun theChoiceIsThisDeviceACardOrAMissingCard() {
        assertEquals(Places.Chosen.Device, Places.chosen("", listOf(card)))
        assertEquals(Places.Chosen.Volume(card), Places.chosen(card, listOf(card)))
        assertEquals("taken out", Places.Chosen.Missing(card), Places.chosen(card, emptyList()))
        assertEquals("another card in its place", Places.Chosen.Missing(card), Places.chosen(card, listOf("/storage/9999-0000/Android/data/$pkg/files")))
    }

    @Test fun pathsBelowTheAppsFolderAreTheSameOnEveryVolume() {
        assertEquals("Games/NES/Game.nes", Places.relative("$device/Games/NES/Game.nes", pkg))
        assertEquals("Games/NES/Game.nes", Places.relative("$card/Games/NES/Game.nes", pkg))
        assertNull("the player's own file", Places.relative("/storage/emulated/0/Download/Game.nes", pkg))
        assertNull("another app's folder", Places.relative("/storage/emulated/0/Android/data/other.app/files/Games/x.nes", pkg))
    }

    @Test fun aGameOnACardThatWasTakenOutIsSaidToBeMissing() {
        assertTrue(Places.onMissingVolume("$card/Games/NES/Game.nes", pkg, listOf(device)))
        assertFalse("its card is in", Places.onMissingVolume("$card/Games/NES/Game.nes", pkg, listOf(device, card)))
        assertFalse("on this device", Places.onMissingVolume("$device/Games/NES/Game.nes", pkg, listOf(device)))
        assertFalse("not the app's own", Places.onMissingVolume("/storage/1A2B-3C4D/Games/Game.nes", pkg, listOf(device)))
    }

    @Test fun theMoveTakesGamesAndDownloadsButNothingHalfWritten() {
        assertTrue(Places.moves("Games/NES/Game.nes"))
        assertTrue("an old iPhone game's copy", Places.moves("Games/Game.ipa"))
        assertTrue("a download under way", Places.moves("Drive/" + "a".repeat(64)))
        assertTrue(Places.moves("Drive/" + "a".repeat(64) + ".have"))
        assertFalse(Places.moves("Games/NES/Game.nes.part"))
        assertFalse("a set being put together", Places.moves("Games/PS2/Game [abc].part/disc.iso"))
        assertFalse("touchHLE's own saves stay", Places.moves("Saves/com.example/x"))
        assertFalse(Places.moves("Wi-Fi Sync/Kestrel Lab Sync/x"))
        assertFalse(Places.moves("Games"))
        assertFalse(Places.moves("Games/.hidden"))
    }

    @Test fun kindsAreToldByWhereTheyAre() {
        assertEquals(Places.Kind.Received, Places.kind("Games/NES/Game.nes"))
        assertEquals(Places.Kind.Received, Places.kind("Games/PS2/Game [abcd1234]/disc.iso"))
        assertEquals(Places.Kind.OldIphone, Places.kind("Games/Game.ipa"))
        assertEquals(Places.Kind.Downloading, Places.kind("Drive/abc"))
        assertEquals(Places.Kind.Other, Places.kind("Saves/x"))
    }

    @Test fun otherNamesChangeOnlyTheFile() {
        assertEquals(listOf("Games/NES/Game.nes", "Games/NES/Game (2).nes", "Games/NES/Game (3).nes"), Places.names("Games/NES/Game.nes").take(3).toList())
        assertEquals(listOf("Drive/abc", "Drive/abc (2)"), Places.names("Drive/abc").take(2).toList())
        assertEquals("a dot in the folder", "Games/v1.2/Game (2)", Places.names("Games/v1.2/Game").drop(1).first())
        assertEquals("a name that starts with a dot keeps it", "Games/.x (2)", Places.names("Games/.x").drop(1).first())
    }

    /** A move goes file by file; here is what it finds when it starts again after being stopped at each point. */
    @Test fun aStoppedMoveCarriesOnWithoutLosingOrDoublingAGame() {
        val game = "Games/NES/Game.nes"
        // Not started on this file: copied.
        assertEquals(game to Places.Step.Copy, Places.place(game, { false }, { false }))
        // Stopped after the copy was put in place, before or after the library was told: the copy is used, and the original goes.
        assertEquals(game to Places.Step.Finish, Places.place(game, { it == game }, { it == game }))
        // Another game with the same name is there: this one gets the next free name, and nothing is replaced.
        assertEquals("Games/NES/Game (2).nes" to Places.Step.Copy, Places.place(game, { it == game }, { false }))
        // Stopped after that copy: it is found under its own name.
        val second = "Games/NES/Game (2).nes"
        assertEquals(second to Places.Step.Finish, Places.place(game, { it == game || it == second }, { it == second }))
    }

    @Test fun roomKeepsAMargin() {
        assertTrue(Places.enoughRoom(0, 0))
        assertTrue(Places.enoughRoom(1L shl 30, (1L shl 30) + Places.MARGIN))
        assertFalse(Places.enoughRoom(1L shl 30, (1L shl 30) + Places.MARGIN - 1))
        assertFalse(Places.enoughRoom(5, 100))
    }

    @Test fun sizesReadAsAndroidCountsThem() {
        assertEquals("0 bytes", Places.size(0))
        assertEquals("1 byte", Places.size(1))
        assertEquals("999 bytes", Places.size(999))
        assertEquals("1 KB", Places.size(1000))
        assertEquals("1.5 KB", Places.size(1500))
        assertEquals("12 KB", Places.size(12_300))
        assertEquals("340 MB", Places.size(340_000_000))
        assertEquals("1 GB", Places.size(999_600_000))
        assertEquals("32 GB", Places.size(32_000_000_000))
        assertEquals("4.2 GB", Places.size(4_240_000_000))
        assertEquals("1.2 TB", Places.size(1_200_000_000_000))
    }

    @Test fun aGamesFilesAreChosenTogether() {
        val sheet = Places.group("Games/PlayStation/Crash [abc123de].cue")
        assertEquals(sheet, Places.group("Games/PlayStation/Crash [99887766].bin"))
        assertEquals("Games/PlayStation/Crash", sheet)
        assertEquals("Crash", Places.groupTitle(sheet))
        // Another game in the same folder is apart.
        assertTrue(sheet != Places.group("Games/PlayStation/Spyro [abc123de].cue"))
        // An old iPhone game's copy, and a download under way, are each one of their own.
        assertEquals("Games/Flappy Bird v1.1.ipa", Places.group("Games/Flappy Bird v1.1.ipa"))
        assertEquals("Flappy Bird v1.1", Places.groupTitle("Games/Flappy Bird v1.1.ipa"))
        assertEquals("Drive/0123abcd", Places.group("Drive/0123abcd"))
        // A received file without a hash in its name is a game of its own.
        assertEquals("Games/NES/Tetris.nes", Places.group("Games/NES/Tetris.nes"))
        assertEquals("Tetris", Places.groupTitle("Games/NES/Tetris.nes"))
    }

    @Test fun theVisibleFolderIsFoundToo() {
        val shown = "/storage/1A2B-3C4D/Android/media/$pkg"
        assertEquals("Games/NES/Game.nes", Places.relative("$shown/Games/NES/Game.nes", pkg))
        assertEquals("Games/NES/Game.nes", Places.relative("/storage/emulated/0/Android/media/$pkg/Games/NES/Game.nes", pkg))
        assertNull("another app's", Places.relative("/storage/emulated/0/Android/media/other.app/Games/x.nes", pkg))
        assertTrue("a card that was taken out", Places.onMissingVolume("$shown/Games/NES/Game.nes", pkg, listOf("/storage/emulated/0/Android/media/$pkg")))
    }

    @Test fun aCardChosenBeforeIsItsVisibleFolderNow() {
        assertEquals("/storage/1A2B-3C4D/Android/media/$pkg", Places.visible(card, pkg))
        assertEquals("/storage/emulated/0/Android/media/$pkg", Places.visible(device, pkg))
        assertEquals("this device stays this device", "", Places.visible("", pkg))
        assertEquals("already moved", "/storage/1A2B-3C4D/Android/media/$pkg", Places.visible("/storage/1A2B-3C4D/Android/media/$pkg", pkg))
    }

    @Test fun theFilesAppsNameForTheFolder() {
        assertEquals("primary:Android/media/$pkg", Places.documentId("/storage/emulated/0/Android/media/$pkg"))
        assertEquals("1A2B-3C4D:Android/media/$pkg", Places.documentId("/storage/1A2B-3C4D/Android/media/$pkg"))
        assertNull("the app's private folder", Places.documentId("/data/user/0/$pkg/files"))
        assertNull("another user's", Places.documentId("/storage/emulated/10/Android/media/$pkg"))
        assertEquals("SD card › Android › media › $pkg", Places.shown("SD card", pkg))
    }
}
