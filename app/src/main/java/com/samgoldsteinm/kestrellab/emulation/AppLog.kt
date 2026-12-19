package com.samgoldsteinm.kestrellab.emulation

import android.app.Activity
import android.app.ActivityManager
import android.app.Application
import android.app.ApplicationExitInfo
import android.content.ClipData
import android.content.ComponentCallbacks2
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import androidx.core.content.FileProvider
import com.samgoldsteinm.kestrellab.App
import com.samgoldsteinm.kestrellab.BuildConfig
import com.samgoldsteinm.kestrellab.KestrelApp
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The log the player can share from Help: about the last ten minutes the app was open, what it and its emulators did, and
 * how the app last closed when that wasn't its own choice. It stays in the app's own folder (files/logs), and leaves the
 * device only when the player shares it. Nothing from signing in anywhere (RetroAchievements, ScreenScraper, Google Drive)
 * is written to it, and web addresses lose everything but their host.
 *
 * Kotlin's lines go to two files that take turns (LogFiles.Rolling), written as they happen. The emulator's lines go to a
 * ring file that cpp/host.cpp maps into memory and writes with no system call, so even a busy emulator isn't slowed.
 */
object AppLog {
    private const val LIMIT = 512L * 1024
    private val folder get() = File(KestrelApp.context.filesDir, "logs")
    private val ring get() = File(folder, "core.ring")
    private val seen get() = File(folder, "exits.last")
    private var file: LogFiles.Rolling? = null
    private var main = true
    @Volatile private var ringOpen = false

    /** How the app last closed, when Android says it wasn't its own choice. */
    data class Exit(val reason: Int, val time: Long, val main: Boolean, val crash: Tombstone?, val status: Int)

    /** At start, in every process: the app's version and the device, and (in the app's own process) how it last ended. */
    fun start(app: Application, process: String) {
        main = process == app.packageName
        file = LogFiles.Rolling(folder, if (main) "app" else "app-" + process.substringAfter(':'), LIMIT)
        write("app", "started Kestrel Lab ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})" +
            (if (main) "" else ", process $process") + " · Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}) · " +
            "${Build.MANUFACTURER} ${Build.MODEL} · ${Build.SUPPORTED_ABIS.firstOrNull()} · " +
            "${runCatching { ActivityManager.MemoryInfo().also(app.getSystemService(ActivityManager::class.java)::getMemoryInfo).totalMem shr 20 }.getOrNull()} MB memory")
        app.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityCreated(activity: Activity, saved: Bundle?) {}
            override fun onActivityStarted(activity: Activity) = write("app", "in sight (${activity.javaClass.simpleName})")
            override fun onActivityResumed(activity: Activity) {}
            override fun onActivityPaused(activity: Activity) {}
            override fun onActivityStopped(activity: Activity) = write("app", "out of sight (${activity.javaClass.simpleName})")
            override fun onActivitySaveInstanceState(activity: Activity, state: Bundle) {}
            override fun onActivityDestroyed(activity: Activity) {
                if (activity.isFinishing) write("app", "closed (${activity.javaClass.simpleName})")
            }
        })
        app.registerComponentCallbacks(object : ComponentCallbacks2 {
            override fun onConfigurationChanged(configuration: Configuration) {}
            @Deprecated("Android still calls it")
            override fun onLowMemory() = write("app", "Android is out of memory")
            @Suppress("DEPRECATION")
            override fun onTrimMemory(level: Int) {
                if (level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW || level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL || level == ComponentCallbacks2.TRIM_MEMORY_COMPLETE)
                    write("app", "Android is short of memory (level $level)")
            }
        })
    }

    /** One line: "area: text". Cheap enough for any thread; never throws. */
    fun write(area: String, text: String) {
        val out = file ?: return
        runCatching { out.add(LogFiles.format(System.currentTimeMillis(), LogFiles.scrub("$area: $text"))) }
    }

    /** The emulator's lines start going to the log. Before a game's emulator loads; off the main thread. */
    fun openCore() {
        if (ringOpen || !main) return
        runCatching { folder.mkdirs(); Native.logOpen(ring.path); ringOpen = true }
    }

    // ---- How the app last ended ------------------------------------------------------------------------------------------

    private val notable = setOf(ApplicationExitInfo.REASON_CRASH_NATIVE, ApplicationExitInfo.REASON_CRASH, ApplicationExitInfo.REASON_ANR,
        ApplicationExitInfo.REASON_LOW_MEMORY, ApplicationExitInfo.REASON_SIGNALED)

    /**
     * Android's record of how the app's processes ended since the last start (Android 11 and newer), added to the log once
     * each, at the time each happened. Returns the newest of the app's own process that wasn't its own choice. Off the main thread.
     */
    fun exits(context: Context): Exit? {
        if (!main || Build.VERSION.SDK_INT < 30) return null
        return runCatching {
            val before = runCatching { seen.readText().trim().toLong() }.getOrDefault(0L)
            val all = context.getSystemService(ActivityManager::class.java).getHistoricalProcessExitReasons(context.packageName, 0, 5)
                .filter { it.timestamp > before }.sortedBy { it.timestamp }
            all.maxOfOrNull { it.timestamp }?.let { folder.mkdirs(); seen.writeText(it.toString()) }
            // Only how the last run ended speaks for it: an older crash in the list was another run's.
            val last = all.lastOrNull { it.processName == context.packageName }
            var newest: Exit? = null
            for (exit in all) {
                if (exit.reason !in notable) continue
                val ownProcess = exit.processName == context.packageName
                val crash = if (exit.reason == ApplicationExitInfo.REASON_CRASH_NATIVE && Build.VERSION.SDK_INT >= 31)
                    runCatching { exit.traceInputStream?.use { Tombstone.decode(upTo(it, 8 shl 20)) } }.getOrNull() else null
                val text = StringBuilder("exit: ${reasonName(exit.reason, exit.status)} in process ${exit.processName.removePrefix(context.packageName).ifEmpty { "main" }}" +
                    ", ${importanceName(exit.importance)}" + (exit.description?.let { " · $it" } ?: ""))
                if (crash != null) text.append('\n').append(crash.readable())
                if (exit.reason == ApplicationExitInfo.REASON_ANR) anrMain(exit)?.let { text.append('\n').append(it) }
                file?.let { runCatching { it.add(LogFiles.format(exit.timestamp, LogFiles.scrub(text.toString()))) } }
                if (ownProcess && exit === last) newest = Exit(exit.reason, exit.timestamp, true, crash, exit.status)
            }
            newest
        }.getOrNull()
    }

    /** The main thread's part of an ANR's trace, where it was stuck. */
    private fun anrMain(exit: ApplicationExitInfo): String? = runCatching {
        val lines = exit.traceInputStream?.use { upTo(it, 4 shl 20) }?.toString(Charsets.UTF_8)?.lines() ?: return null
        val start = lines.indexOfFirst { it.startsWith("\"main\"") }.takeIf { it >= 0 } ?: return null
        lines.drop(start).takeWhile { it.isNotBlank() }.take(40).joinToString("\n")
    }.getOrNull()

    /** At most `limit` bytes of a stream (InputStream.readNBytes is Android 13's). */
    private fun upTo(input: java.io.InputStream, limit: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(64 * 1024)
        while (out.size() < limit) {
            val n = input.read(buffer, 0, minOf(buffer.size, limit - out.size()))
            if (n < 0) break
            out.write(buffer, 0, n)
        }
        return out.toByteArray()
    }

    private fun reasonName(reason: Int, status: Int) = when (reason) {
        ApplicationExitInfo.REASON_CRASH_NATIVE -> "native crash"
        ApplicationExitInfo.REASON_CRASH -> "app error"
        ApplicationExitInfo.REASON_ANR -> "not responding"
        ApplicationExitInfo.REASON_LOW_MEMORY -> "closed by Android for memory"
        ApplicationExitInfo.REASON_SIGNALED -> "stopped by signal $status"
        else -> "reason $reason"
    }

    @Suppress("DEPRECATION")
    private fun importanceName(importance: Int) = when (importance) {
        ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND -> "in front"
        ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND_SERVICE -> "foreground service"
        ActivityManager.RunningAppProcessInfo.IMPORTANCE_VISIBLE -> "visible"
        ActivityManager.RunningAppProcessInfo.IMPORTANCE_PERCEPTIBLE -> "perceptible"
        ActivityManager.RunningAppProcessInfo.IMPORTANCE_SERVICE -> "service"
        ActivityManager.RunningAppProcessInfo.IMPORTANCE_CACHED -> "in the background"
        ActivityManager.RunningAppProcessInfo.IMPORTANCE_GONE -> "gone"
        else -> "importance $importance"
    }

    // ---- Sharing ---------------------------------------------------------------------------------------------------------

    /** The log as one readable file, newest last, written to files/logs/share. Off the main thread. */
    fun export(): File {
        val logs = folder
        val entries = ArrayList<LogFiles.Entry>()
        logs.listFiles { f -> f.name.endsWith(".log") }?.forEach { f ->
            val tag = f.name.removeSuffix(".log").removeSuffix(".old").removePrefix("app").removePrefix("-")
            val text = runCatching { f.readText() }.getOrDefault("")
            LogFiles.parse(text).forEach { entries += if (tag.isEmpty()) it else it.copy(text = "[$tag] ${it.text}") }
        }
        runCatching { if (ring.isFile) entries += LogFiles.parse(LogFiles.unroll(ring.readBytes())) }
        val kept = LogFiles.lastMinutes(entries)
        val out = File(logs, "share").apply { mkdirs() }
        val target = File(out, "kestrel-lab-log.txt")
        val body = LogFiles.readable(kept)
        // touchHLE, which plays old iPhone games, keeps a log of its own: the end of it, for a game that stays black.
        val iphone = runCatching { OldIphone.lastLog() }.getOrNull()?.let { file ->
            val lines = runCatching { file.readLines() }.getOrDefault(emptyList())
            val written = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.US).format(java.util.Date(file.lastModified()))
            "\n\n---- touchHLE's log, the last old iPhone game (written $written" +
                (if (lines.size > 600) ", its last 600 of ${lines.size} lines" else "") + ") ----\n" + lines.takeLast(600).joinToString("\n")
        }.orEmpty()
        target.writeText("Kestrel Lab's log: about the last ten minutes the app was open.\n${Reports.details()}\n\n" +
            (if (body.length > (4 shl 20)) body.takeLast(4 shl 20).substringAfter('\n') else body) + iphone + runCatching { SwitchMemory.lastLog() }.getOrNull().orEmpty())
        return target
    }

    /**
     * What the app and the emulator wrote since the last game started, readable and with nothing that signs in anywhere:
     * the details of a game that didn't start. Off the main thread.
     */
    fun sinceGameStart(): String = runCatching {
        val entries = ArrayList<LogFiles.Entry>()
        file?.let { entries += LogFiles.parse(it.text()) }
        runCatching { if (ring.isFile) entries += LogFiles.parse(LogFiles.unroll(ring.readBytes())) }
        LogFiles.readable(LogFiles.since(entries, "game: starting")).trimEnd()
    }.getOrDefault("")

    /** A short note to go with the file: the version, and the last crash if there was one. */
    private fun summary(): String {
        val crash = folder.listFiles { f -> f.name.endsWith(".log") }.orEmpty().flatMap { LogFiles.parse(runCatching { it.readText() }.getOrDefault("")) }
            .filter { it.text.startsWith("exit: ") }.maxByOrNull { it.time }?.text?.lineSequence()?.take(2)?.joinToString(" · ")
        return "Kestrel Lab ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}), Android ${Build.VERSION.RELEASE}, ${Build.MANUFACTURER} ${Build.MODEL}." +
            (crash?.let { "\nLast exit: ${it.removePrefix("exit: ")}" } ?: "")
    }

    /** Shares the log as a file, to wherever the player chooses. */
    fun share(context: Context) {
        KestrelApp.scope.launch {
            val shared = withContext(Dispatchers.IO) { runCatching { export() to summary() }.getOrNull() }
            if (shared == null) { App.notice = "The log couldn't be put together."; return@launch }
            val uri = FileProvider.getUriForFile(context, context.packageName + ".logs", shared.first)
            val send = Intent(Intent.ACTION_SEND).setType("text/plain")
                .putExtra(Intent.EXTRA_STREAM, uri)
                .putExtra(Intent.EXTRA_SUBJECT, "Kestrel Lab log (${BuildConfig.VERSION_NAME})")
                .putExtra(Intent.EXTRA_TEXT, shared.second)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            send.clipData = ClipData.newRawUri("", uri)
            runCatching { context.startActivity(Intent.createChooser(send, "Share the app's log").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                .onFailure { App.notice = "No app here can take the log." }
        }
    }
}
