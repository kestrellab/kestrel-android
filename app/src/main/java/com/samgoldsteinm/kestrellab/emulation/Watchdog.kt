package com.samgoldsteinm.kestrellab.emulation

import android.content.Intent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.samgoldsteinm.kestrellab.App
import com.samgoldsteinm.kestrellab.KestrelApp
import com.samgoldsteinm.kestrellab.library.Game
import java.io.File
import kotlinx.coroutines.delay

/**
 * Counts the seconds a game makes no new frames while it should. Nothing of Android in it, so the unit tests can drive it.
 * Ten seconds is a stall; before the first frame, 45, since disc games and shader compiles are slow to start. After
 * Wait, it asks again only when the game has been still for another half minute.
 */
class StallCounter(private val limit: Int = 10, private val firstLimit: Int = 45, private val again: Int = 30) {
    enum class Event { Stalled, Recovered }

    private var last = -1L
    var still = 0
        private set
    private var extra = 0
    var stalled = false
        private set

    /** One second has passed: `frames` is the game's frame count, `counting` whether it should be making them. */
    fun tick(frames: Long, counting: Boolean): Event? {
        if (!counting) { last = -1; still = 0; extra = 0; return if (stalled) Event.Recovered.also { stalled = false } else null }
        if (frames != last) {
            val was = stalled
            last = frames
            still = 0
            extra = 0
            stalled = false
            return if (was) Event.Recovered else null
        }
        still++
        if (!stalled && still >= (if (frames == 0L) firstLimit else limit) + extra) {
            stalled = true
            return Event.Stalled
        }
        return null
    }

    /** The player chose to wait. */
    fun waited() {
        stalled = false
        extra = still - (if (last == 0L) firstLimit else limit) + again
    }
}

/**
 * The iPhone's EmulationWatchdog and the PC's, for Android: a game whose emulator stops making frames is noticed, and the
 * player can wait or end it. Ending it keeps its in-game save, keeps a crash report and starts Kestrel Lab again: an
 * emulator stuck in its own code can't be stopped safely, and must not be loaded again in the same process. Also reads
 * the frame rate once a second for FrameRates, while it watches. Runs on the main thread, from the game's screen.
 */
object Watchdog {
    /** A sentence about the stall while the player is asked; null otherwise. */
    var stalled by mutableStateOf<String?>(null)
        private set
    private var counter = StallCounter()
    private val ended get() = File(KestrelApp.context.filesDir, "reports/ended.txt")

    /** Watches `game` until it is no longer being played (the caller's coroutine ends). */
    suspend fun watch(game: Game) {
        counter = StallCounter()
        stalled = null
        try {
            while (App.playing?.id == game.id) {
                delay(1000)
                val counting = Session.stage == Session.Stage.Playing && !Session.paused && !Session.rewinding && Session.online == null
                val frames = if (counting) Native.frames() else 0L
                when (counter.tick(frames, counting)) {
                    StallCounter.Event.Stalled -> {
                        stalled = if (frames == 0L) "It hasn't shown its first picture after ${counter.still} seconds."
                            else "It hasn't made a new picture for ${counter.still} seconds."
                        AppLog.write("game", "stalled: no new frame for ${counter.still} s, after $frames frames (${Native.coreName()})")
                    }
                    StallCounter.Event.Recovered -> {
                        if (stalled != null) AppLog.write("game", "frames are made again")
                        stalled = null
                    }
                    null -> {}
                }
                if (counting && !counter.stalled && Session.speed == 1f && Session.rate > 0f) FrameRates.add(game.id, Session.rate, Native.rate())
            }
        } finally {
            stalled = null
            FrameRates.finish(game.id)
        }
    }

    fun waitLonger() {
        counter.waited()
        stalled = null
        AppLog.write("game", "the player waits for the stalled game")
    }

    /**
     * Ends a game that stopped responding: its in-game save from memory (on a thread of its own, given 3 seconds), a
     * crash report, then a new start of the app.
     */
    fun endGame(game: Game) {
        val what = stalled ?: "It stopped making new pictures."
        AppLog.write("game", "the player ended the stalled game; Kestrel Lab starts again")
        val emulator = runCatching { Native.coreName() }.getOrDefault("")
        val work = Thread {
            runCatching {
                if (Session.online == null) Native.saveRam()?.takeIf { it.isNotEmpty() }?.let { bytes ->
                    val file = File(KestrelApp.context.filesDir, "Saves/${game.id}.sav")
                    if (!file.isFile || !file.readBytes().contentEquals(bytes)) {
                        val part = File(file.path + ".part")
                        part.writeBytes(bytes)
                        if (!part.renameTo(file)) { file.delete(); part.renameTo(file) }
                        AppLog.write("game", "kept the in-game save from memory (${bytes.size} bytes)")
                    }
                }
            }
            CrashReports.record(CrashReport.Kind.Frozen, game, "${game.title} stopped responding. $what The player ended it.", emulator)
            runCatching { ended.parentFile?.mkdirs(); ended.writeText(game.title) }
            Reports.playing(null)
        }.apply { isDaemon = true }
        work.start()
        work.join(4000)
        val context = KestrelApp.context
        val launch = context.packageManager.getLaunchIntentForPackage(context.packageName)
        if (launch != null) context.startActivity(Intent.makeRestartActivityTask(launch.component))
        Runtime.getRuntime().exit(0)
    }

    /** At start: after a game was ended this way, says so once. */
    fun afterRestart() {
        val title = runCatching { ended.takeIf { it.isFile }?.readText() }.getOrNull() ?: return
        ended.delete()
        App.notice = "$title was ended because it stopped responding. Its report is in Settings › Crash reports."
    }
}
