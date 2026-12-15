package com.samgoldsteinm.kestrellab.emulation

import org.junit.Assert.assertEquals
import org.junit.Test

class ShortcutsTest {
    @Test fun nothingSavedIsTheUsualFour() {
        assertEquals(listOf(Shortcut.QuickRewind, Shortcut.Save, Shortcut.Load, Shortcut.FastForward), Shortcut.read(""))
    }

    @Test fun fourNamesComeBackAsTheyWere() {
        val slots = listOf(Shortcut.Menu, Shortcut.None, Shortcut.Timeline, Shortcut.Screenshot)
        assertEquals(slots, Shortcut.read(Shortcut.write(slots)))
    }

    @Test fun anUnknownNameOrTheWrongCountIsTheUsualFour() {
        assertEquals(Shortcut.defaults, Shortcut.read("Menu,None,Nonsense,Save"))
        assertEquals(Shortcut.defaults, Shortcut.read("Menu,Save"))
    }

    @Test fun onePlaceChanges() {
        assertEquals(listOf(Shortcut.QuickRewind, Shortcut.Menu, Shortcut.Load, Shortcut.FastForward), Shortcut.change(Shortcut.defaults, 1, Shortcut.Menu))
    }

    @Test fun passingPlayerOneGoesRoundEveryone() {
        assertEquals(listOf(7, 9, 5), Seats.pass(listOf(5, 7, 9)))
        assertEquals(listOf(9, 5, 7), Seats.pass(Seats.pass(listOf(5, 7, 9))))
        assertEquals(listOf(5), Seats.pass(listOf(5)))
    }

    @Test fun makingOnePlayerOneSwapsItWithTheOneWhoWas() {
        assertEquals(listOf(9, 7, 5), Seats.makeFirst(listOf(5, 7, 9), 9))
        assertEquals(listOf(5, 7, 9), Seats.makeFirst(listOf(5, 7, 9), 5))
        assertEquals(listOf(5, 7, 9), Seats.makeFirst(listOf(5, 7, 9), 4))
    }
}
