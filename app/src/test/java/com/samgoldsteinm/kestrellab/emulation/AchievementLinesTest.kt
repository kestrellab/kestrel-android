package com.samgoldsteinm.kestrellab.emulation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AchievementLinesTest {
    @Test fun leaderboardsAreReadALineEach() {
        val boards = AchievementLines.leaderboards("12\t1\tFastest lap\tBeat the clock\n13\t0\tHigh score\t\n")
        assertEquals(2, boards.size)
        assertEquals(12, boards[0].id)
        assertTrue(boards[0].lowerIsBetter)
        assertEquals("Fastest lap", boards[0].title)
        assertFalse(boards[1].lowerIsBetter)
        assertEquals("", boards[1].description)
    }

    @Test fun entriesMarkThePlayersOwn() {
        val rows = AchievementLines.entries("1\t0\tsomeone\t1:02.30\n7\t1\tme\t1:10.00\n")
        assertEquals(listOf(1, 7), rows.map { it.rank })
        assertEquals(listOf(false, true), rows.map { it.mine })
        assertEquals("1:10.00", rows[1].score)
    }

    @Test fun brokenLinesAreLeftOut() {
        assertEquals(0, AchievementLines.entries("\nx\t1\ta\tb\n3\t1\n").size)
        assertEquals(0, AchievementLines.leaderboards("").size)
    }
}
