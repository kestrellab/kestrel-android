package com.samgoldsteinm.kestrellab.emulation

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import com.samgoldsteinm.kestrellab.KestrelApp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.io.File

/**
 * Each game's achievements as they were the last time it was played signed in, for its page (the iPhone's
 * RetroAchievements.GameRecord): kept when the game's list loads and whenever one is unlocked. Only what rcheevos
 * listed: nothing is asked of the server for a game that isn't running, but its leaderboards' scores.
 */
object AchievementRecords {
    /** The game's title on the server, its achievements and its leaderboards. */
    class Record(val title: String, val achievements: List<Achievements.Achievement>, val leaderboards: List<Achievements.Leaderboard>) {
        val unlocked get() = achievements.count { it.unlocked }
    }

    /** Goes up when a record is written, so a game page looks again. */
    var changed by mutableIntStateOf(0)
        internal set

    private val folder get() = File(KestrelApp.context.filesDir, "achievements")
    private fun file(id: String) = File(folder, id.replace(Regex("[^A-Za-z0-9._-]"), "_") + ".txt")

    /** What rcheevos lists now, kept for the game being played. On the main thread, where rcheevos is answered. */
    fun keep(gameId: String?) {
        if (gameId == null) return
        val text = write(Native.raList(), Native.raLeaderboards())
        if (read(text)?.achievements.isNullOrEmpty()) return
        KestrelApp.scope.launch(Dispatchers.IO) {
            save(gameId, text)
            launch(Dispatchers.Main) { changed++ }
        }
    }

    /** Writes a game's record (`write`'s text). Off the main thread. */
    internal fun save(gameId: String, text: String) = runCatching {
        folder.mkdirs()
        val part = File(folder, "${file(gameId).name}.part")
        part.writeText(text)
        part.renameTo(file(gameId))
    }.getOrDefault(false)

    /** Forgets a game's record (the self-test's own). */
    internal fun forget(gameId: String) { file(gameId).delete(); changed++ }

    /** The game's record, or null if it was never played signed in. Off the main thread. */
    fun of(gameId: String): Record? = file(gameId).takeIf { it.isFile }?.let { runCatching { read(it.readText()) }.getOrNull() }

    /** The host's two lists in one text: achievements (with the game's title first), a line with a form feed, leaderboards. */
    fun write(achievements: String, leaderboards: String) = achievements.trimEnd('\n') + "\n\u000C\n" + leaderboards

    fun read(text: String): Record? {
        val list = text.substringBefore("\n\u000C\n")
        val boards = text.substringAfter("\n\u000C\n", "")
        val title = list.lineSequence().firstOrNull()?.takeIf { it.isNotEmpty() && '\t' !in it } ?: return null
        return Record(title, AchievementLines.achievements(list), AchievementLines.leaderboards(boards))
    }
}
