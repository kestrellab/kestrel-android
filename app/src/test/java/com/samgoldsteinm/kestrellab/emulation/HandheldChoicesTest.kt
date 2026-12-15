package com.samgoldsteinm.kestrellab.emulation

import com.samgoldsteinm.kestrellab.library.GameSystem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HandheldChoicesTest {
    @Test fun theLynxTurnStepsAsOnTheIphone() {
        val seen = generateSequence(LynxRotation.Automatic) { it.next() }.take(6).map { it.option }.toList()
        assertEquals(listOf("Auto", "None", "270", "180", "90", "Auto"), seen)
    }

    @Test fun eachConsoleGetsOnlyItsOwnOption() {
        val choices = GameChoices(lynxRotation = LynxRotation.Clockwise, vitaTouch = VitaTouch.Rear)
        assertEquals(mapOf("handy_rot" to "270"), choices.view(GameSystem.Lynx))
        assertEquals(mapOf("vita3k_touch" to "Back panel"), choices.view(GameSystem.Vita))
        assertTrue(choices.view(GameSystem.Nes).isEmpty())
        assertEquals(mapOf("vita3k_touch" to "Front screen"), GameChoices().view(GameSystem.Vita))
    }

    @Test fun theVitaTouchOptionIsOneTheCoreKnows() {
        // cores/patches/vita3k-0001: "Touch goes to; Front screen|Back panel".
        assertEquals(listOf("Front screen", "Back panel"), VitaTouch.entries.map { it.option })
        assertEquals(VitaTouch.Rear, VitaTouch.Front.next())
    }

    @Test fun msxPlaysAhead() {
        assertTrue(GameSystem.Msx in RunAhead.systems)
    }
}
