package com.samgoldsteinm.kestrellab.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WhatsNewNotesTest {
    private val text = "- Newest line.\r\n- A line that goes\r\n  on below.\r\n\r\n- Fixed: the oldest.\r\n"

    @Test fun linesAreTheDashedOnes() {
        assertEquals(listOf("Newest line.", "A line that goes on below.", "Fixed: the oldest."), WhatsNewNotes.items(text))
        assertEquals(emptyList<String>(), WhatsNewNotes.items(""))
        assertEquals("text before the first line is left out", listOf("One"), WhatsNewNotes.items("Heading\n- One"))
    }

    @Test fun newLinesAreTheUnread() {
        val items = WhatsNewNotes.items(text)
        val read = setOf(WhatsNewNotes.mark("A line that goes on below."), WhatsNewNotes.mark("Fixed: the oldest."))
        assertEquals(setOf(0), WhatsNewNotes.fresh(items, read))
        assertEquals(emptySet<Int>(), WhatsNewNotes.fresh(items, items.map(WhatsNewNotes::mark).toSet()))
        assertEquals("a reworded line counts as new", setOf(0, 1, 2), WhatsNewNotes.fresh(items, setOf("x")))
    }

    @Test fun theFirstTimeOnlyTheTopFew() {
        val many = (1..20).map { "Line $it" }
        assertEquals((0 until WhatsNewNotes.FIRST_TIME).toSet(), WhatsNewNotes.fresh(many, null))
        assertEquals(setOf(0, 1), WhatsNewNotes.fresh(listOf("a", "b"), null))
    }

    @Test fun itOpensOnceAfterAnUpdate() {
        assertTrue(WhatsNewNotes.opens(seenBuild = 120, build = 125, returning = true, freshCount = 3))
        assertFalse("the same build", WhatsNewNotes.opens(125, 125, true, 3))
        assertFalse("nothing new", WhatsNewNotes.opens(120, 125, true, 0))
        assertFalse("a new player", WhatsNewNotes.opens(null, 125, false, 6))
        assertTrue("someone who played before the page existed", WhatsNewNotes.opens(null, 125, true, 6))
    }
}
