package com.samgoldsteinm.kestrellab.emulation

import org.junit.Assert.assertEquals
import org.junit.Test

class AutoSaveSeriesTest {
    @Test fun theOldestGoFirst() {
        assertEquals(listOf(2, 1), SaveStates.beyond(listOf(1, 5, 3, 2, 4), 3))
    }

    @Test fun nothingGoesBelowTheLimit() {
        assertEquals(emptyList<Int>(), SaveStates.beyond(listOf(1, 2), SaveStates.SERIES_KEPT - 1))
    }

    @Test fun aFullSeriesMakesRoomForOneMore() {
        val forty = (1..40).toList()
        assertEquals(listOf(1), SaveStates.beyond(forty, SaveStates.SERIES_KEPT - 1))
    }

    @Test fun theIntervalsReadAsOnTheIphone() {
        assertEquals(listOf("Off", "10 s", "30 s", "1 min", "2 min"), SaveStates.INTERVALS.map(SaveStates::intervalLabel))
    }
}
