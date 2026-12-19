package com.samgoldsteinm.kestrellab.emulation

import android.app.ActivityManager
import com.samgoldsteinm.kestrellab.App
import com.samgoldsteinm.kestrellab.KestrelApp
import com.samgoldsteinm.kestrellab.library.Game
import com.samgoldsteinm.kestrellab.library.GameSystem
import com.samgoldsteinm.kestrellab.library.SwitchFiles
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Memory for the Switch's and Switch 2's games, the hungriest here. A phone's graphics share the phone's own memory, and
 * Eglantine lets textures grow towards 4 GB of it whatever the device has: on an 8 GB tablet Android then closes the app.
 * Its own two limits (read as its renderer starts) make it let go of textures it hasn't used lately from much lower down. They
 * are where it begins to, not a wall: nothing is refused, textures are only read from the game again more often.
 */
object SwitchMemory {
    private const val BEGIN = "EDEN_NX2_TC_EXPECTED_MIB"
    private const val HARD = "EDEN_NX2_TC_CRITICAL_MIB"

    /** The limits for a device with this much memory, as Android counts it; null where Eglantine's own are right. */
    fun limits(system: GameSystem, totalMb: Long): Map<String, String?> {
        val (begin, hard) = when {
            system != GameSystem.Switch2 || totalMb <= 0 || totalMb >= 14_000 -> null to null
            totalMb >= 10_000 -> "1792" to "2560"
            else -> "1024" to "1536"
        }
        return mapOf(BEGIN to begin, HARD to hard)
    }

    private fun memory() = ActivityManager.MemoryInfo().also { KestrelApp.context.getSystemService(ActivityManager::class.java).getMemoryInfo(it) }

    /** Before a game's emulator starts. Off the main thread. */
    fun prepare(game: Game) {
        if (game.system !in SwitchFiles.systems) return
        val limits = limits(game.system, memory().totalMem shr 20)
        for ((name, value) in limits) Native.env(name, value)
        limits[HARD]?.let { AppLog.write("game", "graphics memory: textures let go from ${limits[BEGIN]} MB, harder from $it MB") }
    }

    /** While it plays, a line in the log every five seconds: what the app holds and what the device has left. */
    fun watch(game: Game) {
        if (game.system !in SwitchFiles.systems) return
        KestrelApp.scope.launch(Dispatchers.IO) {
            while (App.playing?.id == game.id) {
                val now = memory()
                val held = held(runCatching { File("/proc/self/status").readText() }.getOrDefault(""))
                AppLog.write("memory", "$held; the device has ${now.availMem shr 20} of ${now.totalMem shr 20} MB left" + if (now.lowMemory) ", which Android calls low" else "")
                delay(5000)
            }
        }
    }

    /** What /proc/self/status says of the app's own memory, in MB. Graphics memory isn't in it. */
    fun held(status: String): String {
        fun mb(name: String) = status.lineSequence().firstOrNull { it.startsWith("$name:") }?.filter { it.isDigit() }?.toLongOrNull()?.let { it shr 10 } ?: 0
        return "the app holds ${mb("VmRSS")} MB (own ${mb("RssAnon")}, the game's ${mb("RssShmem")}, files ${mb("RssFile")}), ${mb("VmSwap")} MB packed away"
    }

    /** The emulator's own log of the last of these games, its end, for the log the player can share. Nothing that looks like a key. */
    fun lastLog(): String? {
        val logs = listOf("Eglantine", "Eden").flatMap { File(KestrelApp.context.filesDir, "Engines/Switch/$it/log").listFiles().orEmpty().toList() }
        val newest = logs.filter { it.isFile && it.length() > 0 && it.extension in setOf("txt", "log") }.maxByOrNull { it.lastModified() } ?: return null
        val end = newest.inputStream().use { input ->
            input.channel.position((newest.length() - (256L shl 10)).coerceAtLeast(0))
            input.readBytes().toString(Charsets.UTF_8)
        }
        val written = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.US).format(java.util.Date(newest.lastModified()))
        return "\n\n---- ${newest.parentFile?.parentFile?.name}'s log, its end (written $written) ----\n" + end.lines().takeLast(400).joinToString("\n", transform = ::withoutKeys)
    }

    private val keyLike = Regex("(?<![0-9A-Fa-f])[0-9A-Fa-f]{32,}(?![0-9A-Fa-f])")
    fun withoutKeys(line: String) = keyLike.replace(line, "…")
}
