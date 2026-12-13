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

    /** At start: keeps the app's own errors, and looks for what the last run left behind. */
    fun begin() {
        val before = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching {
                val trace = error.stackTraceToString().lineSequence().take(40).joinToString("\n")
                crash.writeText("Kestrel Lab stopped with an error${playing.takeIf { it.exists() }?.let { " while playing " + it.readText() } ?: ""}:\n$trace")
                playing.delete()
            }
            before?.uncaughtException(thread, error)
        }
        pending = when {
            crash.exists() -> runCatching { crash.readText() }.getOrNull()
            playing.exists() -> runCatching { "Kestrel Lab closed while playing ${playing.readText()}, with no message: the emulator stopped, or Android needed the memory." }.getOrNull()
            else -> null
        }
        crash.delete()
        playing.delete()
    }

    /** A game is on screen: if the app dies now, the next start says so. */
    fun playing(game: Game?) {
        runCatching {
            if (game == null) playing.delete()
            else playing.writeText("${game.system.label} (${runCatching { Native.coreName() }.getOrDefault("?")})")
        }
    }

    fun sendCrash() {
        val what = pending ?: return
        pending = null
        mail("Kestrel Lab closed unexpectedly (${BuildConfig.VERSION_NAME})",
            "Anything to add? What were you doing when it happened?\n\n\n\n— What happened —\n${what.take(3000)}\n\n— About this device —\n${details()}")
    }

    fun dismiss() { pending = null }
}
