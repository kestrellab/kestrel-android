package com.samgoldsteinm.kestrellab.emulation

import com.samgoldsteinm.kestrellab.library.GameSystem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DualScreensTest {
    private fun ds(layout: ScreenLayout, swapped: Boolean) = DualScreens.options(GameSystem.Ds, layout, swapped, wide = true)

    @Test fun theDsLayoutsAreMelonDsOwn() {
        assertEquals("Top/Bottom", ds(ScreenLayout.Automatic, false)["melonds_screen_layout"])
        assertEquals("Bottom/Top", ds(ScreenLayout.Stacked, true)["melonds_screen_layout"])
        assertEquals("Left/Right", ds(ScreenLayout.SideBySide, false)["melonds_screen_layout"])
        assertEquals("Right/Left", ds(ScreenLayout.SideBySide, true)["melonds_screen_layout"])
        assertEquals("Hybrid Top", ds(ScreenLayout.BigAndSmall, false)["melonds_screen_layout"])
        assertEquals("Hybrid Bottom", ds(ScreenLayout.BigAndSmall, true)["melonds_screen_layout"])
        assertEquals("Top Only", ds(ScreenLayout.OneScreen, false)["melonds_screen_layout"])
        assertEquals("Bottom Only", ds(ScreenLayout.OneScreen, true)["melonds_screen_layout"])
    }

    @Test fun theBigAndSmallLayoutShowsEachScreenOnce() {
        assertEquals("Bottom", ds(ScreenLayout.BigAndSmall, false)["melonds_hybrid_small_screen"])
        assertEquals("Top", ds(ScreenLayout.BigAndSmall, true)["melonds_hybrid_small_screen"])
    }

    @Test fun the3dsFollowsTheWayItIsHeldOnlyByItself() {
        fun n3ds(layout: ScreenLayout, swapped: Boolean, wide: Boolean) = DualScreens.options(GameSystem.N3ds, layout, swapped, wide)
        assertEquals("large_screen", n3ds(ScreenLayout.Automatic, false, true)["citra_layout_option"])
        assertEquals("default", n3ds(ScreenLayout.Automatic, false, false)["citra_layout_option"])
        assertEquals("side_by_side", n3ds(ScreenLayout.SideBySide, false, false)["citra_layout_option"])
        assertEquals("single_screen", n3ds(ScreenLayout.OneScreen, true, true)["citra_layout_option"])
        assertEquals("Bottom", n3ds(ScreenLayout.OneScreen, true, true)["citra_swap_screen"])
        assertEquals("Top", n3ds(ScreenLayout.Stacked, false, true)["citra_swap_screen"])
        assertTrue(DualScreens.options(GameSystem.Snes, ScreenLayout.SideBySide, true, true).isEmpty())
    }

    /** Where melonDS takes a finger to the touch screen: the screen that shows the touch screen, in every layout. */
    @Test fun aFingerReachesTheTouchScreenInEveryLayout() {
        for (layout in ScreenLayout.entries) for (swapped in listOf(false, true)) {
            val area = DualScreens.dsTouchScreen(ds(layout, swapped))
            if (!DualScreens.touchShown(GameSystem.Ds, layout, swapped)) { assertNull("$layout $swapped", area); continue }
            requireNotNull(area) { "$layout $swapped" }
            // Every touch screen keeps the DS's shape, 4:3, in a picture of the layout's own shape.
            val picture = when (layout) {
                ScreenLayout.Automatic, ScreenLayout.Stacked -> 256f / 384
                ScreenLayout.SideBySide -> 512f / 192
                ScreenLayout.BigAndSmall -> 772f / 384
                ScreenLayout.OneScreen -> 256f / 192
            }
            assertEquals("$layout $swapped", 4f / 3, (area.right - area.left) * picture / (area.bottom - area.top), 0.01f)
        }
        // Swapped, the touch screen is where the top screen was.
        assertTrue(DualScreens.dsTouchScreen(ds(ScreenLayout.Stacked, true))!!.contains(0.5f, 0.25f))
        assertFalse(DualScreens.dsTouchScreen(ds(ScreenLayout.Stacked, true))!!.contains(0.5f, 0.75f))
        assertTrue(DualScreens.dsTouchScreen(ds(ScreenLayout.SideBySide, false))!!.contains(0.75f, 0.5f))
        // The small screen, at the bottom right of the big one.
        assertTrue(DualScreens.dsTouchScreen(ds(ScreenLayout.BigAndSmall, false))!!.contains(0.8f, 0.75f))
        assertFalse(DualScreens.dsTouchScreen(ds(ScreenLayout.BigAndSmall, false))!!.contains(0.3f, 0.5f))
        assertTrue(DualScreens.dsTouchScreen(ds(ScreenLayout.BigAndSmall, true))!!.contains(0.3f, 0.5f))
    }

    @Test fun theLayoutsGoRound() {
        assertEquals(ScreenLayout.Automatic, ScreenLayout.OneScreen.next())
        assertEquals(ScreenLayout.Stacked, ScreenLayout.Automatic.next())
    }
}
