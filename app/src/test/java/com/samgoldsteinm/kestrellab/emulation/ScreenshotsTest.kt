package com.samgoldsteinm.kestrellab.emulation

import java.util.Calendar
import org.junit.Assert.assertEquals
import org.junit.Test

class ScreenshotsTest {
    private val at = Calendar.getInstance().apply { set(2026, Calendar.DECEMBER, 15, 9, 5, 7) }.time

    @Test fun theNameIsTheGameAndTheTime() {
        assertEquals("Star Fox 2026-12-15 09.05.07.png", Screenshots.name("Star Fox", at))
    }

    @Test fun whatAFileNameCantHoldIsLeftOut() {
        assertEquals("Zelda Link's Awakening DX 2026-12-15 09.05.07.png", Screenshots.name("Zelda: Link's Awakening / DX", at))
        assertEquals("Game 2026-12-15 09.05.07.png", Screenshots.name(" ?* ", at))
        assertEquals(60 + " 2026-12-15 09.05.07.png".length, Screenshots.name("x".repeat(200), at).length)
    }

    @Test fun smallPicturesAreSavedLarger() {
        assertEquals(4, Screenshots.scale(144))
        assertEquals(4, Screenshots.scale(224))
        assertEquals(2, Screenshots.scale(480))
        assertEquals(1, Screenshots.scale(1088))
    }
}
