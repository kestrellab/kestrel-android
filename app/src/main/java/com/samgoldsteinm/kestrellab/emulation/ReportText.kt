package com.samgoldsteinm.kestrellab.emulation

/**
 * The words of a problem report, with nothing of Android in them so the unit tests can check them (Reports sends them).
 * Every part goes through LogFiles.scrub: a web address keeps only its host, and anything like a password or a token is
 * hidden, whoever typed it.
 */
object ReportText {
    /** The longest any one part may be. */
    const val LIMIT = 4000

    fun subject(version: String) = "Kestrel Lab problem report ($version)"

    fun body(console: String?, game: String, error: String, note: String, logAttached: Boolean, details: String, more: String = ""): String {
        fun clean(text: String) = LogFiles.scrub(text.trim()).take(LIMIT)
        return buildString {
            append("What happened:\n").append(clean(note).ifEmpty { "(not filled in)" }).append("\n\n")
            append("— Problem report —\n")
            append("Console: ").append(console?.let(::clean)?.ifEmpty { null } ?: "not given").append('\n')
            append("Game: ").append(clean(game).ifEmpty { "not given" }).append('\n')
            clean(error).takeIf { it.isNotEmpty() }?.let { append("Error: ").append(it).append('\n') }
            append("Log attached: ").append(if (logAttached) "yes" else "no").append("\n\n")
            // A log's end says the most.
            LogFiles.scrub(more.trim()).takeLast(LIMIT).takeIf { it.isNotEmpty() }?.let { append("— Details —\n").append(it).append("\n\n") }
            append("— About this device —\n").append(clean(details))
        }
    }
}
