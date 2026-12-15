package com.samgoldsteinm.kestrellab.emulation

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.StatFs
import android.view.InputDevice
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.samgoldsteinm.kestrellab.App
import com.samgoldsteinm.kestrellab.BuildConfig
import com.samgoldsteinm.kestrellab.KestrelApp
import com.samgoldsteinm.kestrellab.library.Game
import com.samgoldsteinm.kestrellab.library.Library
import java.io.File

/**
 * Emails to the developer: feedback, a problem report, or a report after Kestrel Lab closed during a game. The player's
 * own email app writes them and nothing leaves the device until they send it. The details are counts only: no game
 * titles, file names or accounts. The same address as the iPhone and PC apps.
 */
object Reports {
    const val EMAIL = "breaklinedev@gmail.com"

    /** What a report says about this device and app. */
    fun details(): String {
        val context = KestrelApp.context
        val counts = Library.games.groupBy { it.system }.entries.sortedByDescending { it.value.size }.joinToString(", ") { "${it.key.tag} ${it.value.size}" }
        val pads = InputDevice.getDeviceIds().toList().mapNotNull { InputDevice.getDevice(it) }.filter(Pads::isController).map { it.name }.distinct()
        val free = runCatching { StatFs(context.filesDir.path).availableBytes / (1024 * 1024) }.getOrNull()
        val memory = (context.getSystemService(Context.ACTIVITY_SERVICE) as android.app.ActivityManager).let {
            android.app.ActivityManager.MemoryInfo().also(it::getMemoryInfo).totalMem / (1024 * 1024)
        }
        return listOf(
            "Kestrel Lab ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
            "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}) · ${Build.MANUFACTURER} ${Build.MODEL} · ${Build.SUPPORTED_ABIS.firstOrNull()} · $memory MB memory",
            "Games: " + counts.ifEmpty { "none" },
            "Controllers: " + pads.joinToString(", ").ifEmpty { "none" },
            "Free space ${free?.let { "$it MB" } ?: "?"}",
        ).joinToString("\n")
    }

    private fun mail(subject: String, body: String) {
        val intent = Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:")).apply {
            putExtra(Intent.EXTRA_EMAIL, arrayOf(EMAIL))
            putExtra(Intent.EXTRA_SUBJECT, subject)
            putExtra(Intent.EXTRA_TEXT, body)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { KestrelApp.context.startActivity(intent) }.onFailure { App.notice = "No email app here. Write to $EMAIL" }
    }

    fun feedback() = mail("Kestrel Lab feedback (${BuildConfig.VERSION_NAME})", "Your idea or suggestion:\n\n\n\n— About this device —\n${details()}")

    fun problem() = mail("Kestrel Lab problem report (${BuildConfig.VERSION_NAME})",
        "What happened, and what were you doing just before? Which game and console?\n\n\n\n— About this device —\n${details()}")

    // ---- After a crash -----------------------------------------------------------------------------------------------

    private val folder get() = File(KestrelApp.context.filesDir, "reports").apply { mkdirs() }
    private val playing get() = File(folder, "playing.txt")
    private val crash get() = File(folder, "crash.txt")

    /** What the last run left: the app's own error, or a game that never ended. Shown once, on the next start. */
    var pending by mutableStateOf<String?>(null)
        private set

    /** At start: keeps the app's own errors, and looks for what the last run left behind (only the app's own process does). */
    fun begin(main: Boolean = true) {
        val before = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching {
                val trace = error.stackTraceToString().lineSequence().take(40).joinToString("\n")
                AppLog.write("error", "on thread ${thread.name}: $trace")
                if (main) {
                    crash.writeText("Kestrel Lab stopped with an error${playing.takeIf { it.exists() }?.let { " while playing " + it.readLines().first() } ?: ""}:\n$trace")
                    playing.delete()
                }
            }
            before?.uncaughtException(thread, error)
        }
        if (!main) return
        val game = runCatching { playing.takeIf { it.exists() }?.readLines() }.getOrNull()
        val setAside = SaveStates.recover()
        if (setAside != null) AppLog.write("game", "the app closed while game $setAside's state was loading: that state is set aside, Play starts the game")
        pending = when {
            crash.exists() -> runCatching { crash.readText() }.getOrNull()
            game != null -> "Kestrel Lab closed while playing ${game.firstOrNull()}, with no message: the emulator stopped, or Android needed the memory."
            else -> null
        }?.let { it + stateNote(setAside) }
        crash.delete()
        playing.delete()
        // Android's own record says how the app ended, when it can (Android 11 and newer); it takes a moment to read.
        Thread {
            val exit = AppLog.exits(KestrelApp.context) ?: return@Thread
            if (game == null || pending?.startsWith("Kestrel Lab closed while playing") != true) return@Thread
            val console = game.getOrNull(1) ?: "game's"
            val why = when (exit.reason) {
                android.app.ApplicationExitInfo.REASON_CRASH_NATIVE -> "the $console emulator crashed" + (exit.crash?.short?.ifEmpty { null }?.let { " ($it)" } ?: "")
                android.app.ApplicationExitInfo.REASON_ANR -> "it stopped responding, and Android closed it"
                android.app.ApplicationExitInfo.REASON_LOW_MEMORY -> "Android needed the memory"
                android.app.ApplicationExitInfo.REASON_SIGNALED -> "Android stopped it (signal ${exit.status})"
                else -> return@Thread
            }
            pending = "Kestrel Lab closed while playing ${game.first()}: $why." + stateNote(setAside)
        }.apply { isDaemon = true }.start()
    }

    private fun stateNote(setAside: String?) = if (setAside == null) "" else
        "\n\nIt happened while loading where you left the game: a save state this emulator can't read, most likely made by an " +
            "earlier version of it. Play now starts the game; that state is still in the game's save states."

    /** A game is loading or on screen: if the app dies now, the next start says so. */
    fun playing(game: Game?, loading: Boolean = false) {
        runCatching {
            if (game == null) playing.delete()
            else playing.writeText("${game.system.label} (${if (loading) game.system.core else runCatching { Native.coreName() }.getOrDefault("?")})\n${game.system.label}")
        }
    }

    fun sendCrash() {
        // The notice's buttons close it (dismiss) before they act.
        val what = pending ?: dismissed ?: return
        dismissed = null
        pending = null
        mail("Kestrel Lab closed unexpectedly (${BuildConfig.VERSION_NAME})",
            "Anything to add? What were you doing when it happened?\n\n\n\n— What happened —\n${what.take(3000)}\n\n— About this device —\n${details()}")
    }

    private var dismissed: String? = null

    fun dismiss() { dismissed = pending ?: dismissed; pending = null }
}
