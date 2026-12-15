package com.samgoldsteinm.kestrellab.emulation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class EffectWatchTest {
    /** The second at which the notice comes, or -1. */
    private fun dueAt(watch: EffectWatch, seconds: List<Pair<Float, Boolean>>): Int =
        seconds.indexOfFirst { (rate, counting) -> watch.record(rate, 60f, counting) }

    @Test fun slowForLongEnoughAfterTheStart() {
        val seconds = List(EffectWatch.WARM_UP) { 30f to true } + List(EffectWatch.SLOW_SECONDS) { 40f to true }
        assertEquals("slow seconds while it starts don't count", EffectWatch.WARM_UP + EffectWatch.SLOW_SECONDS - 1, dueAt(EffectWatch(), seconds))
    }

    @Test fun aFastSecondStartsAgain() {
        val slow = List(EffectWatch.SLOW_SECONDS - 1) { 40f to true }
        val seconds = List(EffectWatch.WARM_UP) { 60f to true } + slow + listOf(59f to true) + slow
        assertEquals(-1, dueAt(EffectWatch(), seconds))
    }

    @Test fun secondsNotCountedStartAgain() {
        val slow = List(EffectWatch.SLOW_SECONDS - 1) { 40f to true }
        val seconds = List(EffectWatch.WARM_UP) { 60f to true } + slow + listOf(40f to false) + slow
        assertEquals(-1, dueAt(EffectWatch(), seconds))
    }

    @Test fun onlyOnce() {
        val watch = EffectWatch()
        val seconds = List(EffectWatch.WARM_UP) { 60f to true } + List(EffectWatch.SLOW_SECONDS * 3) { 10f to true }
        assertEquals(1, seconds.count { (rate, counting) -> watch.record(rate, 60f, counting) })
        assertFalse("no full speed known", EffectWatch().record(10f, 0f, true))
    }
}
