package com.samgoldsteinm.kestrellab.emulation

import android.content.Context
import com.samgoldsteinm.kestrellab.KestrelApp
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * How fast a game ran the last time it was played here: one reading a second while it was in front, running at normal
 * speed and not paused. Shown on the game's page ("How it runs here") and added to "How does it run?". As the iPhone's
 * FrameRateLog: the first seconds (loading, the emulator starting) are left out, and a short session makes no record.
 */
@Serializable
data class FrameRecord(
    /** The middle reading: what the game usually ran at. */
    val typical: Float,
    /** The lowest twentieth of the readings, so one hiccup doesn't count but a slow stretch does. */
    val lowest: Float,
    /** The console's own speed, in frames a second: full speed. */
    val full: Float,
    val seconds: Int,
    val time: Long,
) {
    /** Usually at full speed (a frame or two either way is the clock, not the game). */
    val fullSpeed: Boolean get() = full <= 0f || typical >= full * 0.95f

    companion object {
        const val SKIPPED = 10
        const val MINIMUM = 20

        /** The record of one session's readings, or null when it was too short to say. */
        fun of(readings: List<Float>, full: Float, time: Long): FrameRecord? {
            val kept = readings.filter { it.isFinite() && it >= 1f }
            if (kept.size < SKIPPED + MINIMUM) return null
            val sorted = kept.drop(SKIPPED).sorted()
            return FrameRecord(sorted[sorted.size / 2], sorted[sorted.size / 20], full, sorted.size, time)
        }
    }
}

object FrameRates {
    private val json = Json { ignoreUnknownKeys = true }
    private val store by lazy { KestrelApp.context.getSharedPreferences("frameRates", Context.MODE_PRIVATE) }
    private val readings = HashMap<String, MutableList<Float>>()
    private var full = 0f

    /** A reading for the game being played. Main thread. */
    fun add(gameId: String, fps: Float, fullSpeed: Float) {
        if (fullSpeed > 0f) full = fullSpeed
        readings.getOrPut(gameId) { ArrayList() }.add(fps)
    }

    /** The session ended: keeps its record when it played long enough. Main thread. */
    fun finish(gameId: String) {
        val all = readings.remove(gameId) ?: return
        val record = FrameRecord.of(all, full, System.currentTimeMillis()) ?: return
        store.edit().putString(gameId, json.encodeToString(FrameRecord.serializer(), record)).apply()
        AppLog.write("game", "frame rate: usually ${"%.1f".format(java.util.Locale.US, record.typical)}, lowest ${"%.1f".format(java.util.Locale.US, record.lowest)} " +
            "of ${"%.1f".format(java.util.Locale.US, record.full)} over ${record.seconds} s")
    }

    fun get(gameId: String): FrameRecord? = store.getString(gameId, null)?.let { runCatching { json.decodeFromString(FrameRecord.serializer(), it) }.getOrNull() }
}

/**
 * The game page's "How it runs here", from what this device saw: the frame rate of the last session long enough to
 * measure, and the crash reports kept for the game. No list from anywhere else: nothing is fetched.
 */
object HowItRuns {
    enum class Verdict(val words: String) {
        Unknown("Not measured here yet"),
        Well("Runs at full speed here"),
        Slow("Runs below full speed here"),
        Problems("Had problems here"),
    }

    /** Problems count when the last one came after the last measured session, or nothing has been measured since. */
    fun verdict(record: FrameRecord?, lastProblem: Long?): Verdict = when {
        lastProblem != null && (record == null || lastProblem >= record.time) -> Verdict.Problems
        record == null -> Verdict.Unknown
        record.fullSpeed -> Verdict.Well
        else -> Verdict.Slow
    }

    private fun whole(fps: Float) = Math.round(fps).toString()

    /** "Usually 60 fps, lowest 57, over 12 minutes. Full speed is 60." */
    fun speed(record: FrameRecord?): String {
        record ?: return "Play it for half a minute or more and Kestrel Lab measures how fast it runs."
        val minutes = record.seconds / 60
        return "Usually ${whole(record.typical)} fps, lowest ${whole(record.lowest)}, over " +
            (if (minutes >= 1) "$minutes ${if (minutes == 1) "minute" else "minutes"}" else "${record.seconds} seconds") +
            if (record.full > 0f) ". Full speed is ${whole(record.full)}." else "."
    }

    enum class Rating(val words: String, val key: String) { Great("Runs great", "great"), Playable("Playable, with some problems", "playable"), Broken("Doesn't work", "broken") }

    /** "How does it run?": the fields first, one a line, then the player's note. */
    fun report(game: String, console: String, rating: Rating, record: FrameRecord?, problems: Int, device: String, version: String, android: String, note: String): String =
        buildList {
            add("Kestrel Lab game report")
            add("Game: $game")
            add("Console: $console")
            add("Rating: ${rating.key}")
            add("Device: $device")
            add("Android: $android")
            add("Kestrel Lab: $version")
            if (record != null) add("Frame rate: ${whole(record.typical)} fps usually, ${whole(record.lowest)} lowest, full speed ${whole(record.full)} " +
                "(${record.seconds} s played, ${java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date(record.time))})")
            add("Crash reports kept for it: $problems")
            add("")
            note.trim().takeIf { it.isNotEmpty() }?.let { add(it.take(4000)) }
        }.joinToString("\n").trimEnd()
}
