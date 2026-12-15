package com.samgoldsteinm.kestrellab.emulation

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WatchdogTest {
    @Test fun tenStillSecondsAreAStall() {
        val counter = StallCounter()
        for (frames in 100L..130L) assertNull(counter.tick(frames, true))
        // The last of those was frame 130: nine more seconds on it are not yet a stall, the tenth is.
        repeat(9) { assertNull(counter.tick(130, true)) }
        assertEquals(StallCounter.Event.Stalled, counter.tick(130, true))
        assertNull(counter.tick(130, true)) // said once
        assertEquals(StallCounter.Event.Recovered, counter.tick(131, true))
    }

    @Test fun beforeTheFirstFrameItWaitsLonger() {
        val counter = StallCounter()
        assertNull(counter.tick(0, true)) // the game is on screen
        repeat(44) { assertNull(counter.tick(0, true)) }
        assertEquals(StallCounter.Event.Stalled, counter.tick(0, true))
    }

    @Test fun pausedNeverCountsAndWaitAsksAgainLater() {
        val counter = StallCounter()
        repeat(60) { assertNull(counter.tick(500, false)) }
        repeat(10) { assertNull(counter.tick(500, true)) }
        assertEquals(StallCounter.Event.Stalled, counter.tick(500, true))
        counter.waited()
        assertFalse(counter.stalled)
        repeat(29) { assertNull(counter.tick(500, true)) }
        assertEquals(StallCounter.Event.Stalled, counter.tick(500, true))
        // Pausing while it is stalled ends the question.
        assertEquals(StallCounter.Event.Recovered, counter.tick(500, false))
    }

    @Test fun aFrameRateRecordNeedsHalfAMinute() {
        assertNull(FrameRecord.of(List(29) { 60f }, 60f, 1))
        // The first ten seconds don't count, nor readings of nothing.
        val readings = List(10) { 5f } + List(100) { if (it < 10) 30f else 60f } + listOf(0f, Float.NaN)
        val record = FrameRecord.of(readings, 60f, 7)!!
        assertEquals(60f, record.typical)
        assertEquals(30f, record.lowest)
        assertEquals(100, record.seconds)
        assertTrue(record.fullSpeed)
        assertFalse(FrameRecord.of(List(40) { 40f }, 60f, 7)!!.fullSpeed)
    }

    @Test fun howItRunsHereSaysWhatThisDeviceSaw() {
        val well = FrameRecord(59.9f, 55f, 60f, 600, 1000)
        val slow = FrameRecord(41f, 30f, 60f, 45, 1000)
        assertEquals(HowItRuns.Verdict.Unknown, HowItRuns.verdict(null, null))
        assertEquals(HowItRuns.Verdict.Well, HowItRuns.verdict(well, null))
        assertEquals(HowItRuns.Verdict.Slow, HowItRuns.verdict(slow, null))
        // A problem after the last measured session counts; one before it doesn't.
        assertEquals(HowItRuns.Verdict.Problems, HowItRuns.verdict(well, 2000))
        assertEquals(HowItRuns.Verdict.Well, HowItRuns.verdict(well, 500))
        assertEquals(HowItRuns.Verdict.Problems, HowItRuns.verdict(null, 500))
        assertEquals("Usually 60 fps, lowest 55, over 10 minutes. Full speed is 60.", HowItRuns.speed(well))
        assertEquals("Usually 41 fps, lowest 30, over 45 seconds. Full speed is 60.", HowItRuns.speed(slow))
        val body = HowItRuns.report("Kestrel Test", "Game Boy", HowItRuns.Rating.Playable, slow, 2, "Maker Model", "1.0 (1)", "15 (API 35)", "  Slow in town.  ")
        assertTrue(body.startsWith("Kestrel Lab game report\nGame: Kestrel Test\nConsole: Game Boy\nRating: playable\n"))
        assertTrue("Frame rate: 41 fps usually, 30 lowest, full speed 60 (45 s played, " in body)
        assertTrue(body.contains("Crash reports kept for it: 2"))
        assertTrue(body.endsWith("\n\nSlow in town."))
    }

    @Test fun crashReportsAreKeptNewestFirstAndAtMostThirty() {
        val folder = Files.createTempDirectory("crash").toFile()
        try {
            val store = CrashStore(folder)
            for (i in 1..35) store.add(CrashReport(time = i * 1000L, kind = CrashReport.Kind.Frozen, gameId = "g$i", game = "Kestrel $i", console = "Game Boy",
                message = "It stopped.", log = "x".repeat(70_000)))
            val all = store.all()
            assertEquals(30, all.size)
            assertEquals("Kestrel 35", all.first().game)
            assertEquals("Kestrel 6", all.last().game)
            assertEquals(CrashStore.LOG_LIMIT, all.first().log.length)
            val one = all[3]
            assertNotNull(store.get(one.id))
            store.delete(one.id)
            assertNull(store.get(one.id))
            assertEquals(29, store.all().size)
            // A made-up id can't reach outside the folder.
            assertNull(store.get("../../x"))
            val text = all.first().text()
            assertTrue(text.startsWith("Kestrel Lab crash report\nWhat happened: The game stopped responding\n"))
            assertTrue(text.contains("Game: Kestrel 35\nConsole: Game Boy\n"))
            store.clear()
            assertTrue(store.all().isEmpty())
            assertTrue(File(folder, "x.json").let { !it.exists() })
        } finally {
            folder.deleteRecursively()
        }
    }
}
