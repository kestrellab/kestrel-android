package com.samgoldsteinm.kestrellab.emulation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The replay's picture size and where a saved clip starts (Replay.kt). */
class ReplayTest {
    @Test fun sizesAreMultiplesOfSixteenNear528Lines() {
        for (shape in listOf(4f / 3, 16f / 9, 10f / 9, 3f / 2, 2f / 3, 8f / 7, 0f, 100f)) {
            val (width, height) = Replay.size(shape)
            assertEquals(0, width % 16)
            assertEquals(0, height % 16)
            assertTrue("$shape: $width x $height", width in 160..960 && height in 160..528)
        }
        assertEquals(704 to 528, Replay.size(4f / 3))
        assertEquals(928 to 528, Replay.size(16f / 9))
    }

    private fun times(seconds: Int, keyEvery: Int) = LongArray(seconds * 30) { it * 1_000_000L / 30 } to BooleanArray(seconds * 30) { it % keyEvery == 0 }

    @Test fun aClipStartsAtTheFirstKeyFrameWithinItsLength() {
        val (times, keys) = times(40, 30)
        val first = Replay.firstKept(times, keys, 30.0)
        assertTrue(keys[first])
        val length = (times.last() - times[first]) / 1e6
        assertTrue("$length", length in 29.0..30.0)
    }

    @Test fun lessThanItsLengthPlayedIsAllOfIt() {
        val (times, keys) = times(12, 30)
        assertEquals(0, Replay.firstKept(times, keys, 30.0))
        assertEquals(-1, Replay.firstKept(LongArray(0), BooleanArray(0), 30.0))
    }

    @Test fun withoutAKeyFrameInTheWindowTheFirstKeyFrame() {
        val (times, keys) = times(20, 600)
        assertEquals(0, Replay.firstKept(times, keys, 5.0))
    }
}
