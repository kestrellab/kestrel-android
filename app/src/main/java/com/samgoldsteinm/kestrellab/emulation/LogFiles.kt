package com.samgoldsteinm.kestrellab.emulation

import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * The log's files and lines, with nothing of Android in them so the unit tests can check them (AppLog uses them).
 *
 * A line on disk is "<milliseconds since 1970> <text>"; a line after it that doesn't start so (a "\t" one) belongs to it.
 */
object LogFiles {
    /** One entry: when, and its text (which may run over several lines). */
    data class Entry(val time: Long, val text: String)

    private val start = Regex("^(\\d{10,15}) (.*)$")

    /** The entries in a file's text, in the order written. Lines before the first entry are dropped. */
    fun parse(text: String): List<Entry> {
        val all = ArrayList<Entry>()
        for (line in text.lineSequence()) {
            val found = start.find(line)
            if (found != null) all += Entry(found.groupValues[1].toLong(), found.groupValues[2])
            else if (line.isNotEmpty() && all.isNotEmpty()) all[all.lastIndex] = all.last().let { it.copy(text = it.text + "\n" + line) }
        }
        return all
    }

    /** An entry as written to a file: continuation lines start with a tab. */
    fun format(time: Long, text: String): String =
        "$time " + text.trimEnd().lineSequence().joinToString("\n\t") { it.trimEnd() } + "\n"

    /**
     * The entries from the newest back over about `minutes` of time the app was open: a gap of more than `idle` between two
     * entries (the app closed, or nothing happened) counts as `idle` only. Oldest first.
     */
    fun lastMinutes(entries: List<Entry>, minutes: Int = 10, idle: Long = 60_000): List<Entry> {
        val sorted = entries.sortedBy { it.time }
        if (sorted.isEmpty()) return sorted
        var open = 0L
        var first = sorted.lastIndex
        while (first > 0) {
            open += minOf(idle, (sorted[first].time - sorted[first - 1].time).coerceAtLeast(0))
            if (open > minutes * 60_000L) break
            first--
        }
        return sorted.subList(first, sorted.size)
    }

    /**
     * The entries from the newest one that starts with `marker` on (a game's start, say), at most the last `most` of them,
     * oldest first. All of the last `most` when there is no such entry.
     */
    fun since(entries: List<Entry>, marker: String, most: Int = 80): List<Entry> {
        val sorted = entries.sortedBy { it.time }
        val from = sorted.indexOfLast { it.text.startsWith(marker) }.coerceAtLeast(0)
        return sorted.subList(from, sorted.size).takeLast(most)
    }

    private val address = Regex("""\b([a-zA-Z][a-zA-Z0-9+.-]*://)(?:[^\s/?#@]*@)?([^\s/?#]*)[^\s]*""")
    private val secrets = Regex("""(?i)\b(password|passwd|token|secret|ssid|sspassword|devpassword|apikey|api_key|auth|authorization|bearer|cookie)(\s*[=:]\s*)("[^"]*"|[^\s&,;]+)""")

    /** Without anything that could sign in somewhere: a web address keeps only its scheme and host, and a "token=…" is hidden. */
    fun scrub(text: String): String = text
        .replace(address) { it.groupValues[1] + it.groupValues[2] + if (it.value.length > it.groupValues[1].length + it.groupValues[2].length) "/…" else "" }
        .replace(secrets) { it.groupValues[1] + it.groupValues[2] + "…" }

    private val clock = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US)

    /** Entries as people read them, each with its date and time. */
    fun readable(entries: List<Entry>): String = buildString {
        for (entry in entries) {
            append(synchronized(clock) { clock.format(Date(entry.time)) }).append(' ').append(scrub(entry.text).replace("\n", "\n    ")).append('\n')
        }
    }

    // ---- The emulator's ring (cpp/host.cpp's `ring`) ------------------------------------------------------------------

    const val RING_HEADER = 64
    private val MAGIC = byteArrayOf('K'.code.toByte(), 'L'.code.toByte(), 'R'.code.toByte(), 'I'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte(), '1'.code.toByte(), 0)

    /** The ring file's lines, oldest first: everything after the first line break once it has gone round. */
    fun unroll(file: ByteArray): String {
        if (file.size <= RING_HEADER || !file.copyOfRange(0, 8).contentEquals(MAGIC)) return ""
        var head = 0L
        for (i in 7 downTo 0) head = (head shl 8) or (file[8 + i].toLong() and 0xff)
        val size = file.size - RING_HEADER
        if (head <= 0) return ""
        if (head <= size) return String(file, RING_HEADER, head.toInt(), Charsets.UTF_8)
        val at = (head % size).toInt()
        val bytes = ByteArray(size)
        System.arraycopy(file, RING_HEADER + at, bytes, 0, size - at)
        System.arraycopy(file, RING_HEADER, bytes, size - at, at)
        val text = String(bytes, Charsets.UTF_8)
        return text.substring(text.indexOf('\n') + 1)
    }

    // ---- Kotlin's own lines ---------------------------------------------------------------------------------------------

    /**
     * Two files that take turns: lines are added to `<name>.log`, and once it passes `limit` bytes it becomes `<name>.old.log`
     * (replacing the one before) and a new one starts. So the two never hold more than about twice `limit`. Every line is
     * written straight to the file, so a crash loses nothing that was written.
     */
    class Rolling(private val folder: File, private val name: String, private val limit: Long) {
        val current get() = File(folder, "$name.log")
        val old get() = File(folder, "$name.old.log")
        private var out: FileOutputStream? = null
        private var size = 0L

        @Synchronized
        fun add(line: String) {
            val bytes = line.toByteArray(Charsets.UTF_8)
            val stream = out ?: FileOutputStream(current.also { folder.mkdirs() }, true).also { out = it; size = current.length() }
            val target = if (size > 0 && size + bytes.size > limit) {
                stream.close()
                old.delete()
                current.renameTo(old)
                size = 0
                FileOutputStream(current, true).also { out = it }
            } else stream
            target.write(bytes)
            size += bytes.size
        }

        /** Both files' text, older first. */
        @Synchronized
        fun text(): String = listOf(old, current).filter { it.isFile }.joinToString("") { it.readText() }

        @Synchronized
        fun close() { runCatching { out?.close() }; out = null }
    }
}
