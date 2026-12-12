package com.samgoldsteinm.kestrellab.music

import kotlin.math.abs
import kotlin.math.sqrt
import org.junit.Assert.assertTrue
import org.junit.Test

class SynthTest {
    @Test fun everyTrackIsALoop() {
        for (track in MenuTrack.entries) {
            val loop = Synth.render(track)
            val seconds = loop.size / Synth.RATE.toDouble()
            assertTrue("$track lasts $seconds seconds", seconds in 15.0..60.5)
            val loudest = loop.maxOf { abs(it.toInt()) }
            assertTrue("$track peaks at $loudest", loudest in 1000..13_200)
            val level = sqrt(loop.sumOf { it.toDouble() * it } / loop.size)
            assertTrue("$track has a level of $level", level in 300.0..1600.0)
            // Where the loop meets itself, the sound moves no further than it does elsewhere.
            val steps = (1 until loop.size).maxOf { abs(loop[it] - loop[it - 1]) }
            val seam = abs(loop.first() - loop.last())
            assertTrue("$track jumps by $seam at its seam, by $steps at most elsewhere", seam <= steps)
        }
    }
}
