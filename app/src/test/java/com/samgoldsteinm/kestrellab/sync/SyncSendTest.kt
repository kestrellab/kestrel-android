package com.samgoldsteinm.kestrellab.sync

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Sending games to a folder kept elsewhere: room, carrying on after a cut, and progress. The data is made by the tests. */
class SyncSendTest {
    private val mb = 1L shl 20

    @Test fun aFileNeedsOnlyThePiecesThatArentThere() {
        val big = Blob("ab", 70 * mb) // three pieces: 32, 32 and 6 MB
        assertEquals(3, big.parts)
        assertEquals(70 * mb, Room.need(big) { false })
        assertEquals(38 * mb, Room.need(big) { it == 0 })
        assertEquals(6 * mb, Room.need(big) { it < 2 })
        assertEquals(0L, Room.need(big) { true })
        assertEquals(0L, Room.need(Blob("cd", 0)) { false })
    }

    @Test fun roomKeepsALittleForSavesAndLists() {
        assertTrue(Room.fits(10 * mb, null))
        assertTrue(Room.fits(100 * mb, 300 * mb))
        assertFalse(Room.fits(101 * mb, 300 * mb))
        assertFalse(Room.fits(1, 100 * mb))
        assertTrue(Room.fits(0, 0))
    }

    @Test fun tooFullNamesTheGamesThatWaited() {
        assertEquals("Your Google Drive is too full for 1 more game (2 GB): A. Their saves are synced. Free up space or add storage, then sync again.",
            Room.tooFull(listOf("A"), "2 GB"))
        assertTrue(Room.tooFull(listOf("A", "B", "C", "D", "E"), "9 GB").contains("5 more games (9 GB): A, B, C and 2 more."))
    }

    @Test fun googleSaysWhereAnUploadGotTo() {
        assertEquals(0L, Google.Range.next(null))
        assertEquals(0L, Google.Range.next(""))
        assertEquals(262_144L, Google.Range.next("bytes=0-262143"))
        assertEquals(1L, Google.Range.next("bytes=0-0"))
    }

    @Test fun googleSpaceLeft() {
        assertEquals(400L, Google.Range.free("1000", "600"))
        assertEquals(0L, Google.Range.free("1000", "1200"))
        assertNull(Google.Range.free(null, "5"))
        assertNull(Google.Range.free("10", null))
    }

    @Test fun copyingTellsHowFarItGot() {
        val data = ByteArray(700_000) { (it % 251).toByte() }
        val heard = mutableListOf<Long>()
        val out = ByteArrayOutputStream()
        assertEquals(700_000L, ByteArrayInputStream(data).copyCounting(out) { heard += it })
        assertArrayEquals(data, out.toByteArray())
        assertEquals(700_000L, heard.last())
        assertEquals(heard.sorted(), heard)
    }

    @Test fun stoppingFromTheProgressStopsTheCopy() {
        val data = ByteArray(1_000_000)
        val out = ByteArrayOutputStream()
        val stopped = runCatching { ByteArrayInputStream(data).copyCounting(out) { if (it > 300_000) throw SyncStopped() } }.exceptionOrNull()
        assertTrue(stopped is SyncStopped)
        assertTrue(stopped is SyncProblem)
        assertTrue(out.size() < data.size)
    }

    @Test fun progressWords() {
        assertEquals("Sending Game · 120 MB of 1.4 GB", Progress.words("Game", "120 MB", "1.4 GB"))
    }
}
