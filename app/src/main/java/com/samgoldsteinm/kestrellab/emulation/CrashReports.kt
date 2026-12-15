package com.samgoldsteinm.kestrellab.emulation

import android.content.ClipData
import android.content.Intent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.FileProvider
import com.samgoldsteinm.kestrellab.App
import com.samgoldsteinm.kestrellab.BuildConfig
import com.samgoldsteinm.kestrellab.KestrelApp
import com.samgoldsteinm.kestrellab.library.Game
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Settings › Help and feedback › Crash reports: the last 30 crashes and problems, kept on this device. Each one is made
 * when it happens (a game that stopped, froze or didn't start) or on the next start (Kestrel Lab closed during a game),
 * and leaves only when the player shares it through Android's share sheet.
 */
object CrashReports {
    private val store by lazy { CrashStore(File(KestrelApp.context.filesDir, "reports/list")) }
    private val lock = Any()

    /** Goes up when a report is added or deleted, so lists look again. */
    var changed by mutableIntStateOf(0)
        private set

    fun all(): List<CrashReport> = synchronized(lock) { store.all() }
    fun get(id: String): CrashReport? = synchronized(lock) { store.get(id) }

    /** This game's reports, newest first. Off the main thread. */
    fun of(gameId: String): List<CrashReport> = all().filter { it.gameId == gameId }

    fun delete(id: String) { synchronized(lock) { store.delete(id) }; bump() }
    fun clear() { synchronized(lock) { store.clear() }; bump() }

    private fun bump() { KestrelApp.scope.launch(Dispatchers.Main) { changed++ } }

    /** Keeps a report now, with the log since the game started. From any thread; it reads the log on its own. */
    fun record(kind: CrashReport.Kind, game: Game?, message: String, emulator: String = "", gameTitle: String? = null, console: String? = null,
               gameId: String? = null, time: Long = System.currentTimeMillis()) {
        val work = {
            runCatching {
                val report = CrashReport(time = time, kind = kind, gameId = game?.id ?: gameId, game = game?.title ?: gameTitle.orEmpty(),
                    console = game?.system?.label ?: console.orEmpty(), emulator = emulator, message = LogFiles.scrub(message),
                    device = runCatching { Reports.details() }.getOrDefault("Kestrel Lab ${BuildConfig.VERSION_NAME}"),
                    log = runCatching { AppLog.sinceGameStart() }.getOrDefault(""))
                synchronized(lock) { store.add(report) }
                AppLog.write("app", "crash report kept: ${kind.name}")
            }
            bump()
        }
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) Thread(work).apply { isDaemon = true }.start() else work()
    }

    /** The report through the share sheet: as text, with the report as a file too, for an app that takes one. */
    fun share(report: CrashReport) {
        val context = KestrelApp.context
        KestrelApp.scope.launch {
            val file = withContext(Dispatchers.IO) {
                runCatching {
                    val folder = File(context.filesDir, "logs/share").apply { mkdirs() }
                    File(folder, "kestrel-lab-crash-report.txt").apply { writeText(report.text()) }
                }.getOrNull()
            }
            val send = Intent(Intent.ACTION_SEND).setType("text/plain")
                .putExtra(Intent.EXTRA_EMAIL, arrayOf(Reports.EMAIL))
                .putExtra(Intent.EXTRA_SUBJECT, "Kestrel Lab crash report: ${report.game.ifEmpty { "a game" }} (${report.console.ifEmpty { "?" }})")
                .putExtra(Intent.EXTRA_TEXT, report.text().take(60_000))
            if (file != null) {
                val uri = FileProvider.getUriForFile(context, context.packageName + ".logs", file)
                send.putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                send.clipData = ClipData.newRawUri("", uri)
            }
            runCatching { context.startActivity(Intent.createChooser(send, "Send the report").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                .onFailure { App.notice = "No app here can send it. Write to ${Reports.EMAIL}" }
        }
    }
}
