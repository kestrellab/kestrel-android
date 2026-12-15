package com.samgoldsteinm.kestrellab.ui

import android.content.ClipData
import android.content.ClipboardManager
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.samgoldsteinm.kestrellab.App
import com.samgoldsteinm.kestrellab.Page
import com.samgoldsteinm.kestrellab.emulation.CrashReport
import com.samgoldsteinm.kestrellab.emulation.CrashReports
import com.samgoldsteinm.kestrellab.emulation.Watchdog
import com.samgoldsteinm.kestrellab.library.Game
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Over the game while it plays: the watchdog, and when the game stops making pictures, the question. Wait gives it more
 * time; End game keeps its in-game save and a report, and starts Kestrel Lab again.
 */
@Composable
fun GameWatch(game: Game) {
    LaunchedEffect(game.id) { Watchdog.watch(game) }
    val what = Watchdog.stalled ?: return
    var ending by remember { mutableStateOf(false) }
    val first = remember { FocusRequester() }
    BackHandler { Watchdog.waitLonger() }
    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.55f)), Alignment.Center) {
        Column(Modifier.windowInsetsPadding(barInsets()).verticalScroll(rememberScrollState()).padding(24.dp).widthIn(max = 440.dp)
            .glass(24.dp, 0.4f).padding(22.dp), Arrangement.spacedBy(12.dp)) {
            Txt("NOT RESPONDING", 12f, weight = 800, spacing = 1.6f, colour = colours.v)
            Txt("${game.title} isn't responding", 21f, weight = 800, lines = 3)
            Txt("$what It may come back by itself: some games stop like this for a while when they load. " +
                "Ending it starts Kestrel Lab again. Its in-game save is kept, and a report is kept under Settings › Crash reports.",
                14f, weight = 500, colour = Wafer.copy(alpha = 0.8f))
            BrandButton("Wait", Modifier.fillMaxWidth().focusRequester(first)) { Watchdog.waitLonger() }
            QuietButton(if (ending) "Ending…" else "End game", Modifier.fillMaxWidth()) {
                if (!ending) { ending = true; Watchdog.endGame(game) }
            }
        }
    }
    LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
}

private fun dateOf(time: Long) = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(time))

/** Settings › Crash reports: the ones kept here, newest first. */
@Composable
fun CrashReportsScreen() {
    val reports by produceState<List<CrashReport>?>(null, CrashReports.changed) { value = withContext(Dispatchers.IO) { CrashReports.all() } }
    var clearing by remember { mutableStateOf(false) }
    SettingsPage("Crash reports", { if (!reports.isNullOrEmpty()) Pill("Delete all") { clearing = true } }) {
        val list = reports
        when {
            list == null -> {}
            list.isEmpty() -> Card("None") {
                Txt("No crash reports. When a game stops with an error, stops responding or doesn't start, or Kestrel Lab closes during a game, a report appears here.",
                    14f, weight = 500, colour = Wafer.copy(alpha = 0.75f), modifier = Modifier.padding(vertical = 10.dp))
            }
            else -> Card("Kept on this device", "Kestrel Lab keeps the last ${com.samgoldsteinm.kestrellab.emulation.CrashStore.LIMIT}. " +
                "They hold the game, the console, this device and the app's log from that game, never your keys, system files or accounts. " +
                "Nothing is sent unless you send it.") {
                list.forEach { report ->
                    LinkRow(report.game.ifEmpty { "A game" }, "${report.console.ifEmpty { "?" }} · ${dateOf(report.time)}\n${report.kind.words}") {
                        App.open(Page.CrashReport(report.id))
                    }
                }
            }
        }
    }
    if (clearing) Ask("Delete every crash report?", "They can't be brought back.", "Delete all", { clearing = false }) { CrashReports.clear() }
}

/** One report, as it is sent: Send report, Copy, Delete, and the whole text. */
@Composable
fun CrashReportScreen(id: String) {
    val context = LocalContext.current
    val report by produceState<CrashReport?>(null, id, CrashReports.changed) { value = withContext(Dispatchers.IO) { CrashReports.get(id) } }
    var deleting by remember { mutableStateOf(false) }
    var copied by remember { mutableStateOf(false) }
    val shown = report
    SettingsPage(shown?.game?.ifEmpty { null } ?: "Crash report") {
        if (shown == null) {
            Txt("This report was deleted.", 14f, weight = 500, colour = Wafer.copy(alpha = 0.7f))
            return@SettingsPage
        }
        Card(shown.kind.words, "${shown.console.ifEmpty { "?" }} · ${dateOf(shown.time)}") {
            if (shown.message.isNotEmpty()) Txt(shown.message, 14f, weight = 500, colour = Wafer.copy(alpha = 0.85f), modifier = Modifier.padding(vertical = 8.dp))
            Row(Modifier.padding(vertical = 8.dp), Arrangement.spacedBy(8.dp)) {
                Pill("Send report") { CrashReports.share(shown) }
                Pill(if (copied) "Copied" else "Copy") {
                    context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("Kestrel Lab crash report", shown.text()))
                    copied = true
                }
                Pill("Delete") { deleting = true }
            }
            Txt("Send report opens Android's share sheet, addressed to ${com.samgoldsteinm.kestrellab.emulation.Reports.EMAIL} for an email app. You see it before it goes.",
                12f, weight = 500, colour = Wafer.copy(alpha = 0.55f), modifier = Modifier.padding(bottom = 8.dp))
        }
        Card("The whole report") {
            // Long lines scroll sideways; the log is cut to its last part when the report is kept.
            Box(Modifier.fillMaxWidth().padding(vertical = 8.dp).background(Color.Black.copy(alpha = 0.3f), RoundedCornerShape(12.dp))
                .horizontalScroll(rememberScrollState()).padding(10.dp)) {
                Txt(shown.text().takeLast(40_000), 11f, weight = 500, colour = Wafer.copy(alpha = 0.75f))
            }
        }
    }
    if (deleting) Ask("Delete this report?", "It can't be brought back.", "Delete", { deleting = false }) { CrashReports.delete(id); App.back() }
}
