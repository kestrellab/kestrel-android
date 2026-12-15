package com.samgoldsteinm.kestrellab.emulation

import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * One crash or problem, kept on this device: a game that stopped with an error, stopped responding, didn't start, or was
 * playing when Kestrel Lab closed. Nothing of Android in it, so the unit tests can make and read them. It holds no keys,
 * BIOS or account details; the log in it has been through LogFiles.scrub.
 */
@Serializable
data class CrashReport(
    val id: String = UUID.randomUUID().toString(),
    val time: Long,
    val kind: Kind,
    val gameId: String? = null,
    val game: String = "",
    val console: String = "",
    val emulator: String = "",
    /** What happened, in the words the player saw. */
    val message: String = "",
    /** The app's version, the device, and the end of the log. */
    val device: String = "",
    val log: String = "",
) {
    enum class Kind(val words: String) {
        Stopped("The game stopped with an error"),
        Frozen("The game stopped responding"),
        Closed("Kestrel Lab closed during the game"),
        NoStart("The game didn't start"),
    }

    /** The whole report as plain text: what is shared or copied. */
    fun text(): String = buildString {
        append("Kestrel Lab crash report\n")
        append("What happened: ").append(kind.words).append('\n')
        append("Date: ").append(SimpleDateFormat("yyyy-MM-dd HH:mm:ss Z", Locale.US).format(Date(time))).append('\n')
        append("Report ID: ").append(id).append("\n\n")
        append("Game: ").append(game.ifEmpty { "not known" }).append('\n')
        append("Console: ").append(console.ifEmpty { "not known" }).append('\n')
        if (emulator.isNotEmpty()) append("Emulator: ").append(emulator).append('\n')
        if (message.isNotEmpty()) append("\nMessage: ").append(message).append('\n')
        if (device.isNotEmpty()) append("\n— About this device —\n").append(device).append('\n')
        append("\n— Log —\n").append(log.ifEmpty { "No log was kept for this one." })
    }.trimEnd()
}

/** The reports in a folder, one file each, newest first, at most `limit`. Not thread-safe by itself: CrashReports locks. */
class CrashStore(private val folder: File, private val limit: Int = LIMIT) {
    private val json = Json { ignoreUnknownKeys = true }

    fun all(): List<CrashReport> = folder.listFiles { file -> file.isFile && file.name.endsWith(".json") }.orEmpty()
        .mapNotNull { file -> runCatching { json.decodeFromString(CrashReport.serializer(), file.readText()) }.getOrNull() }
        .sortedByDescending { it.time }

    fun get(id: String): CrashReport? = file(id)?.takeIf { it.isFile }?.let { runCatching { json.decodeFromString(CrashReport.serializer(), it.readText()) }.getOrNull() }

    /** Keeps it, and lets the oldest go past the limit. */
    fun add(report: CrashReport) {
        folder.mkdirs()
        val file = file(report.id) ?: return
        val part = File(file.path + ".part")
        part.writeText(json.encodeToString(CrashReport.serializer(), report.copy(log = report.log.takeLast(LOG_LIMIT))))
        if (!part.renameTo(file)) { file.delete(); part.renameTo(file) }
        all().drop(limit).forEach { old -> file(old.id)?.delete() }
    }

    fun delete(id: String) { file(id)?.delete() }

    fun clear() { folder.listFiles { file -> file.name.endsWith(".json") }?.forEach { it.delete() } }

    /** Only names a report could have: a made-up id can't reach outside the folder. */
    private fun file(id: String) = if (id.isNotEmpty() && id.all { it.isLetterOrDigit() || it == '-' }) File(folder, "$id.json") else null

    companion object {
        /** As the iPhone and PC apps: the last 30. */
        const val LIMIT = 30
        /** Characters of log kept in each: about the last few hundred lines. */
        const val LOG_LIMIT = 60_000
    }
}
