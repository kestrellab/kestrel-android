package com.samgoldsteinm.kestrellab.ui

import android.content.Intent
import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.samgoldsteinm.kestrellab.App
import com.samgoldsteinm.kestrellab.BuildConfig
import com.samgoldsteinm.kestrellab.KestrelApp
import com.samgoldsteinm.kestrellab.Page
import com.samgoldsteinm.kestrellab.emulation.CrashReport
import com.samgoldsteinm.kestrellab.emulation.CrashReports
import com.samgoldsteinm.kestrellab.emulation.FrameRates
import com.samgoldsteinm.kestrellab.emulation.FrameRecord
import com.samgoldsteinm.kestrellab.emulation.HowItRuns
import com.samgoldsteinm.kestrellab.emulation.Reports
import com.samgoldsteinm.kestrellab.library.Game
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * On a game's page: how well it ran on this device, from what the app measured and kept here (the frame rate of the
 * last long enough session, its crash reports, when it was last played), and "How does it run?", a report the player
 * sends through the share sheet.
 */
@Composable
fun HowItRunsCard(game: Game) {
    val seen by produceState<Pair<FrameRecord?, List<CrashReport>>>(null to emptyList(), game.id, CrashReports.changed, game.lastPlayedAt) {
        value = withContext(Dispatchers.IO) { FrameRates.get(game.id) to CrashReports.of(game.id) }
    }
    val (record, problems) = seen
    val verdict = HowItRuns.verdict(record, problems.firstOrNull()?.time)
    var reporting by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().glass(18.dp, 0.22f).padding(16.dp), Arrangement.spacedBy(6.dp)) {
        Txt("How it runs here", 13f, weight = 800, colour = Color.White.copy(alpha = 0.6f))
        Txt(verdict.words, 17f, weight = 800, colour = when (verdict) {
            HowItRuns.Verdict.Well -> colours.v
            HowItRuns.Verdict.Problems -> colours.rose
            else -> Color.White
        })
        Txt(HowItRuns.speed(record), 13f, weight = 500, colour = Wafer.copy(alpha = 0.75f))
        val last = problems.firstOrNull()
        if (last == null) Txt("No crashes or freezes kept for it.", 13f, weight = 500, colour = Wafer.copy(alpha = 0.75f))
        else Txt("${problems.size} ${if (problems.size == 1) "problem" else "problems"} kept, the last ${ago(last.time).lowercase()}: ${last.kind.words.lowercase()}. See them ›",
            13f, weight = 600, colour = Wafer.copy(alpha = 0.85f), modifier = Modifier.tap(10.dp) { App.open(Page.CrashReports) }.padding(vertical = 4.dp))
        Txt(game.lastPlayedAt?.let { "Last played ${ago(it).lowercase()}." } ?: "Not played yet.", 13f, weight = 500, colour = Wafer.copy(alpha = 0.75f))
        Pill(if (record == null && problems.isEmpty()) "Tell us how it runs" else "How does it run for you?", Modifier.padding(top = 6.dp)) { reporting = true }
    }
    if (reporting) HowDoesItRun(game, record, problems.size) { reporting = false }
}

/** Three answers and a note, then the share sheet, with the game, console, device and measured frame rate filled in. */
@Composable
private fun HowDoesItRun(game: Game, record: FrameRecord?, problems: Int, close: () -> Unit) {
    var rating by remember { mutableStateOf(HowItRuns.Rating.Great) }
    var note by remember { mutableStateOf("") }
    AlertDialog(close, {
        TextButton({
            close()
            val body = HowItRuns.report(game.title, game.system.label, rating, record, problems, "${Build.MANUFACTURER} ${Build.MODEL}",
                "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})", "${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})", note)
            val send = Intent(Intent.ACTION_SEND).setType("text/plain")
                .putExtra(Intent.EXTRA_EMAIL, arrayOf(Reports.EMAIL))
                .putExtra(Intent.EXTRA_SUBJECT, "Kestrel Lab game report: ${game.title} (${game.system.label})")
                .putExtra(Intent.EXTRA_TEXT, body)
            runCatching { KestrelApp.context.startActivity(Intent.createChooser(send, "Send the report").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                .onFailure { App.notice = "No app here can send it. Write to ${Reports.EMAIL}" }
        }) { Txt("Next", 15f, colour = colours.v) }
    },
        dismissButton = { TextButton(close) { Txt("Cancel", 15f) } },
        title = { Txt("How does it run?", 20f, weight = 800) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                HowItRuns.Rating.entries.forEach { option -> ChoiceRow(option.words, "", rating == option) { rating = option } }
                if (record != null) Txt("Last time you played: " + HowItRuns.speed(record) + " It goes with the report.", 12f, weight = 500,
                    colour = Wafer.copy(alpha = 0.6f), modifier = Modifier.padding(vertical = 6.dp))
                OutlinedTextField(note, { note = it.take(4000) }, Modifier.fillMaxWidth().heightIn(min = 90.dp).padding(vertical = 6.dp),
                    textStyle = TextStyle(fontFamily = Rounded, fontSize = 15.sp), minLines = 3, maxLines = 6,
                    label = { Txt("Speed, problems, settings you changed (optional)", 12f, weight = 500) })
                Txt("Next opens Android's share sheet with the game's name, the console, this device's model and the app and Android versions. " +
                    "You see it before it goes.", 12f, weight = 500, colour = Wafer.copy(alpha = 0.55f))
            }
        })
}
