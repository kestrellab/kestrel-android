package com.samgoldsteinm.kestrellab.emulation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AchievementRecordsTest {
    private val list = "Pocket Comet\n5\t10\t1\tFirst steps\tStart the game\thttps://x/5.png\t\n6\t25\t0\tCollector\tFind every star\thttps://x/6_lock.png\t3/10\n"

    @Test fun aRecordKeepsTheTitleAchievementsAndLeaderboards() {
        val record = AchievementRecords.read(AchievementRecords.write(list, "12\t1\tFastest lap\tBeat the clock\n"))!!
        assertEquals("Pocket Comet", record.title)
        assertEquals(listOf(5, 6), record.achievements.map { it.id })
        assertEquals(1, record.unlocked)
        assertEquals("3/10", record.achievements[1].progress)
        assertEquals(listOf("Fastest lap"), record.leaderboards.map { it.title })
    }

    @Test fun aGameWithoutLeaderboardsHasNone() {
        assertEquals(0, AchievementRecords.read(AchievementRecords.write(list, ""))!!.leaderboards.size)
    }

    @Test fun aListWithoutItsGamesTitleIsNoRecord() {
        assertNull(AchievementRecords.read(AchievementRecords.write("5\t10\t1\tA\tB\tC\t\n", "")))
        assertNull(AchievementRecords.read(""))
    }
}
