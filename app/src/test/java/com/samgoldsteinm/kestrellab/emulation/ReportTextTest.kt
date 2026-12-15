package com.samgoldsteinm.kestrellab.emulation

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReportTextTest {
    @Test fun everyPartIsThere() {
        val body = ReportText.body("Nintendo 64", "Test Cart", "This game could not be started.", "It stops at the title.", true, "Kestrel Lab 0.1.0", "log line")
        assertTrue(body.startsWith("What happened:\nIt stops at the title."))
        assertTrue(body.contains("Console: Nintendo 64\n"))
        assertTrue(body.contains("Game: Test Cart\n"))
        assertTrue(body.contains("Error: This game could not be started.\n"))
        assertTrue(body.contains("Log attached: yes"))
        assertTrue(body.contains("— Details —\nlog line"))
        assertTrue(body.endsWith("— About this device —\nKestrel Lab 0.1.0"))
    }

    @Test fun emptyPartsSaySo() {
        val body = ReportText.body(null, " ", "", "", false, "d")
        assertTrue(body.contains("(not filled in)"))
        assertTrue(body.contains("Console: not given"))
        assertTrue(body.contains("Game: not given"))
        assertFalse(body.contains("Error:"))
        assertFalse(body.contains("— Details —"))
    }

    @Test fun nothingThatSignsIn() {
        val body = ReportText.body("Game Boy", "", "", "my password=hunter2 and https://user:secret@example.org/r?token=abc", false, "",
            "GET https://retroachievements.org/dorequest.php?u=me&t=TOKEN123")
        assertFalse(body.contains("hunter2"))
        assertFalse(body.contains("secret"))
        assertFalse(body.contains("abc"))
        assertFalse(body.contains("TOKEN123"))
        assertTrue(body.contains("https://example.org/…"))
        assertTrue(body.contains("https://retroachievements.org/…"))
    }

    @Test fun longPartsAreCut() {
        val body = ReportText.body(null, "", "", "x".repeat(10_000), false, "", "y".repeat(10_000))
        assertTrue(body.length < 2 * ReportText.LIMIT + 400)
    }
}
