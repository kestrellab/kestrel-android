package com.samgoldsteinm.kestrellab.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WheelTest {
    /** A tablet's row: about 1.7 games a second is a gentle swipe, 14 as fast as a finger goes. */
    @Test fun gentleSwipesMoveOneGame() {
        for (speed in listOf(1.2f, 1.7f, 2.5f)) {
            assertEquals(4, landing(3f, 3.15f, speed, 10))
            assertEquals(2, landing(3f, 2.85f, -speed, 10))
        }
        assertEquals("a touch that hardly moves", 3, landing(3f, 3.05f, 0.1f, 10))
        assertEquals("a slow drag most of the way", 4, landing(3f, 3.3f, 0f, 10))
        assertEquals("a slow drag over three games", 6, landing(3f, 5.9f, 0f, 10))
    }

    @Test fun fasterSwipesGoFurther() {
        val stops = listOf(2f, 4f, 7f, 10f, 14f).map { landing(0f, 0.4f, it, 100) }
        assertEquals(stops.sorted(), stops)
        assertTrue("$stops", stops[0] == 1 && stops[2] in 2..4 && stops[4] in 6..8)
        assertEquals("the end of the row", 9, landing(7f, 7.4f, 14f, 10))
        assertEquals("its beginning", 0, landing(1f, 0.6f, -14f, 10))
    }

    /** Opening the next book must leave the books either side of the two where they are, when all of them fit. */
    @Test fun booksStandStill() {
        val before = shelf(7, 2f, 44f, 8f, 520f, 900f)
        for (step in 0..20) {
            val now = shelf(7, 2f + step / 20f, 44f, 8f, 520f, 900f)
            for (i in listOf(0, 1, 2, 4, 5, 6)) assertEquals("book $i at $step", before[i].first, now[i].first, 0.01f)
        }
        assertEquals("the last one's right edge", 520f + 6 * 52f, before.last().let { it.first + it.second }, 0.01f)
    }

    @Test fun aLongShelfSlidesOneWayAndShowsTheOpenBook() {
        var last = shelf(10, 0f, 44f, 8f, 448f, 760f)
        for (step in 1..180) {
            val at = step / 20f
            val now = shelf(10, at, 44f, 8f, 448f, 760f)
            val still = now.indices.filter { kotlin.math.abs(it - at) > 1.1f }
            for (i in still) assertTrue("book $i at $at", now[i].first <= last[i].first + 0.01f && last[i].first - now[i].first < 1f)
            if (step % 20 == 0) now[step / 20].let { (x, width) -> assertTrue("open at $at: $x", x >= -0.01f && x + width <= 760.01f) }
            last = now
        }
    }

    /** What each picture adds to the background once all are drawn. */
    private fun seen(alphas: List<Float>) = alphas.indices.map { i -> alphas[i] * alphas.drop(i + 1).fold(1f) { left, a -> left * (1 - a) } }

    @Test fun colourBlendHasNoJump() {
        for (blend in listOf(0f, 0.25f, 0.5f, 0.75f, 0.999f, 1f)) {
            val (from, to) = seen(layered(listOf(1 - blend, blend), 0.6f))
            assertEquals(0.6f * (1 - blend), from, 0.001f)
            assertEquals(0.6f * blend, to, 0.001f)
        }
        seen(layered(listOf(0.1f, 0.2f, 0.3f, 0.4f), 0.6f)).forEachIndexed { i, share -> assertEquals(0.06f * (i + 1), share, 0.001f) }
    }
}
