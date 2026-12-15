package com.samgoldsteinm.kestrellab.emulation

import com.samgoldsteinm.kestrellab.library.GameSystem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PerformanceProfileTest {
    private val psp = listOf("480x272", "960x544", "1440x816")

    @Test fun balancedLeavesTheConsoleAsItIs() {
        assertNull(PerformanceProfile.Balanced.resolution(psp, "960x544"))
    }

    @Test fun performanceIsTheConsolesOwn() {
        assertEquals("480x272", PerformanceProfile.Performance.resolution(psp, "960x544"))
        assertEquals("1", PerformanceProfile.Performance.resolution(listOf("1", "2", "3", "4"), "1"))
    }

    @Test fun qualityIsOneStepAboveTheUsual() {
        assertEquals("1440x816", PerformanceProfile.Quality.resolution(psp, "960x544"))
        assertEquals("2", PerformanceProfile.Quality.resolution(listOf("1", "2", "3", "4"), "1"))
        assertEquals("3x", PerformanceProfile.Quality.resolution(listOf("1x", "2x", "3x", "4x"), "2x"))
    }

    @Test fun qualityStaysAtTheTop() {
        assertNull(PerformanceProfile.Quality.resolution(psp, "1440x816"))
    }

    @Test fun qualityWithoutAUsualIsTheSecondChoice() {
        assertEquals("960x544", PerformanceProfile.Quality.resolution(psp, null))
    }

    @Test fun widescreenOnGameCubeAndWiiIsDolphinsHackOnlyWhenChosen() {
        assertEquals(mapOf("dolphin_widescreen_hack" to "enabled"), GameChoices(widescreen = true).patches(GameSystem.GameCube))
        assertEquals(mapOf("dolphin_widescreen_hack" to "enabled"), GameChoices(widescreen = true).patches(GameSystem.Wii))
        assertTrue(GameChoices().patches(GameSystem.GameCube).isEmpty())
        assertEquals("enabled", GameChoices(widescreen = true).patches(GameSystem.Ps2)["armsx2_widescreen_patches"])
    }
}
