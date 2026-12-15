package com.samgoldsteinm.kestrellab.emulation

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LogFilesTest {
    @Test fun linesAndTheirContinuationsComeBack() {
        val text = LogFiles.format(1_700_000_000_000, "error: boom\n  at a.b()\n  at c.d()") + LogFiles.format(1_700_000_000_500, "app: next")
        val entries = LogFiles.parse("half a line from before\n$text")
        assertEquals(2, entries.size)
        assertEquals(1_700_000_000_000, entries[0].time)
        assertEquals("error: boom\n\t  at a.b()\n\t  at c.d()", entries[0].text)
        assertEquals("app: next", entries[1].text)
    }

    @Test fun keepsAboutTenMinutesOfOpenTime() {
        // Ten minutes of a line a second, a day closed, then five minutes.
        val day = 86_400_000L
        val first = (0 until 600).map { LogFiles.Entry(1_000_000L + it * 1000L, "a$it") }
        val second = (0 until 300).map { LogFiles.Entry(1_000_000L + day + it * 1000L, "b$it") }
        val kept = LogFiles.lastMinutes((second + first).shuffled(), minutes = 10, idle = 60_000)
        // All of the second run (299 s), the day closed counts as one minute, then the last 241 s of the first run.
        assertEquals("b299", kept.last().text)
        assertTrue(kept.any { it.text == "b0" })
        assertEquals("a358", kept.first().text)
        val span = kept.zipWithNext { a, b -> minOf(60_000L, b.time - a.time) }.sum()
        assertTrue(span in 599_000L..601_000L)
        assertEquals(kept.sortedBy { it.time }, kept)
    }

    @Test fun shortLogsAreKeptWhole() {
        val entries = listOf(LogFiles.Entry(5, "x"), LogFiles.Entry(1, "y"))
        assertEquals(listOf("y", "x"), LogFiles.lastMinutes(entries).map { it.text })
        assertTrue(LogFiles.lastMinutes(emptyList()).isEmpty())
    }

    private fun ring(size: Int, head: Long, fill: (ByteArray) -> Unit): ByteArray {
        val file = ByteArray(LogFiles.RING_HEADER + size)
        "KLRING1".toByteArray().copyInto(file)
        for (i in 0 until 8) file[8 + i] = (head ushr (8 * i)).toByte()
        fill(file)
        return file
    }

    @Test fun ringBeforeItGoesRound() {
        val lines = "1 core I: one\n2 core W: two\n"
        val file = ring(64, lines.length.toLong()) { lines.toByteArray().copyInto(it, LogFiles.RING_HEADER) }
        assertEquals(lines, LogFiles.unroll(file))
    }

    @Test fun ringAfterItWentRound() {
        // Writes lines into a 32-byte ring exactly as host.cpp does, then unrolls it.
        val size = 32
        var head = 0L
        val data = ByteArray(size)
        val written = (1..9).map { "$it core I: l$it\n" }
        for (line in written) for (b in line.toByteArray()) { data[(head % size).toInt()] = b; head++ }
        val file = ring(size, head) { data.copyInto(it, LogFiles.RING_HEADER) }
        val text = LogFiles.unroll(file)
        assertTrue(text.endsWith("9 core I: l9\n"))
        // Only whole lines, and the newest ones.
        val lines = text.trimEnd().lines()
        assertEquals(written.takeLast(lines.size).map { it.trimEnd() }, lines)
        assertTrue(lines.size >= 2)
    }

    @Test fun ringThatIsntOneGivesNothing() {
        assertEquals("", LogFiles.unroll(ByteArray(100)))
        assertEquals("", LogFiles.unroll(ByteArray(10)))
    }

    @Test fun twoFilesTakeTurns() {
        val folder = Files.createTempDirectory("log").toFile()
        try {
            val log = LogFiles.Rolling(folder, "app", 100)
            repeat(50) { log.add(LogFiles.format(1_700_000_000_000 + it, "line $it")) }
            log.close()
            assertTrue(File(folder, "app.log").length() <= 100)
            assertTrue(File(folder, "app.old.log").length() <= 100)
            assertEquals(setOf("app.log", "app.old.log"), folder.list()!!.toSet())
            val entries = LogFiles.parse(LogFiles.Rolling(folder, "app", 100).text())
            assertEquals("line 49", entries.last().text)
            assertEquals(entries.sortedBy { it.time }, entries)
            // A new process carries on where the last one stopped.
            val again = LogFiles.Rolling(folder, "app", 100)
            again.add(LogFiles.format(1_800_000_000_000, "after"))
            assertEquals("after", LogFiles.parse(again.text()).last().text)
            again.close()
        } finally { folder.deleteRecursively() }
    }

    @Test fun nothingThatSignsInIsKept() {
        val scrubbed = LogFiles.scrub("GET https://user:pw@api.example.org/api2/game.php?devid=x&sspassword=secret&ssid=me failed")
        assertEquals("GET https://api.example.org/… failed", scrubbed)
        assertEquals("login token=… user ok", LogFiles.scrub("login token=abc123 user ok"))
        assertEquals("Password: …", LogFiles.scrub("Password: hunter2"))
        assertEquals("author: someone", LogFiles.scrub("author: someone"))
        assertEquals("signal 11 (SIGSEGV), code 1 (SEGV_MAPERR)", LogFiles.scrub("signal 11 (SIGSEGV), code 1 (SEGV_MAPERR)"))
    }

    @Test fun readableHasTheDateAndTime() {
        val text = LogFiles.readable(listOf(LogFiles.Entry(0, "app: started\n\tmore")))
        assertTrue(Regex("""^\d{4}-\d\d-\d\d \d\d:\d\d:\d\d\.\d{3} app: started\n    \tmore\n$""").matches(text))
    }

    @Test fun sinceTheLastGameStarted() {
        val entries = listOf(LogFiles.Entry(5, "game: starting a NES game"), LogFiles.Entry(1, "app: started"), LogFiles.Entry(9, "game: failed: no"),
            LogFiles.Entry(7, "game: starting a SNES game"), LogFiles.Entry(8, "core: hello"))
        assertEquals(listOf(7L, 8L, 9L), LogFiles.since(entries, "game: starting").map { it.time })
        assertEquals("the last ones when no game started", listOf(1L, 5L), LogFiles.since(entries.take(2), "nothing").map { it.time })
        assertEquals(listOf(8L, 9L), LogFiles.since(entries, "game: starting", most = 2).map { it.time })
    }
}
