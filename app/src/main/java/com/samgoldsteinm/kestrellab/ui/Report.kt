package com.samgoldsteinm.kestrellab.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.samgoldsteinm.kestrellab.App
import com.samgoldsteinm.kestrellab.Page
import com.samgoldsteinm.kestrellab.emulation.AppLog
import com.samgoldsteinm.kestrellab.emulation.ReportText
import com.samgoldsteinm.kestrellab.emulation.Reports
import com.samgoldsteinm.kestrellab.library.GameSystem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Settings › Report a problem, Help, and the notice after Kestrel Lab closed during a game: the console, the game, the
 * error, what happened and whether the app's log goes too. Send report opens Android's share sheet; nothing leaves the
 * device until the player sends it from the app they pick.
 */
@Composable
fun ReportScreen(start: Page.Report) {
    val consoles = remember { listOf(Option<String?>(null, "Not about one console")) + GameSystem.entries.map { Option<String?>(it.label, it.label) }.sortedBy { it.label } }
    var console by remember { mutableStateOf(start.console?.let { given -> consoles.firstOrNull { it.value.equals(given, ignoreCase = true) }?.value }) }
    var game by remember { mutableStateOf(start.game) }
    var error by remember { mutableStateOf(start.error) }
    var note by remember { mutableStateOf("") }
    var attach by remember { mutableStateOf(true) }
    var showLog by remember { mutableStateOf(false) }
    val style = TextStyle(fontFamily = Rounded, fontSize = 16.sp)
    fun cut(text: String) = text.take(ReportText.LIMIT)
    val ready = note.isNotBlank() || error.isNotBlank()
    SettingsPage("Report a problem", { if (ready) Pill("Send report") { send(console, game, error, note, attach) } }) {
        Card("What happened?", "What were you doing, and does it happen every time? Leave out personal details.") {
            OutlinedTextField(note, { note = cut(it) }, Modifier.fillMaxWidth().heightIn(min = 120.dp).padding(vertical = 8.dp), textStyle = style,
                label = { Txt("What happened", 13f, weight = 500) }, minLines = 4, maxLines = 10)
        }
        Card("The game") {
            PickRow("Console", consoles, console) { console = it }
            OutlinedTextField(game, { game = cut(it) }, Modifier.fillMaxWidth().padding(vertical = 6.dp), singleLine = true, textStyle = style,
                label = { Txt("Game, if it's about one", 13f, weight = 500) })
            OutlinedTextField(error, { error = cut(it) }, Modifier.fillMaxWidth().padding(vertical = 6.dp), textStyle = style, maxLines = 6,
                label = { Txt("What it said, if anything", 13f, weight = 500) })
        }
        Card("The app's log", "The last minutes of what Kestrel Lab and its emulators did, with the names of the game files they opened. " +
            "Web addresses keep only their site, and nothing you signed in with is in it.") {
            SwitchRow("Attach the app's log", "Goes as a file with the report.", attach) { attach = it }
            LinkRow(if (showLog) "Hide the log" else "See the log", "Since the last game started") { showLog = !showLog }
            if (showLog) {
                val log by produceState("…") { value = withContext(Dispatchers.IO) { AppLog.sinceGameStart() }.ifEmpty { "Nothing yet." } }
                Txt(log.takeLast(12_000), 11f, weight = 500, colour = Wafer.copy(alpha = 0.7f), modifier = Modifier.padding(bottom = 10.dp))
            }
        }
        BrandButton(if (ready) "Send report" else "Say what happened first", Modifier.fillMaxWidth()) { if (ready) send(console, game, error, note, attach) }
        Txt("Send report opens Android's share sheet: pick your email app, or anything else, and check it there before it goes. " +
            "It's addressed to ${Reports.EMAIL} for an email app. This device's details go with it: the Android version, the model, " +
            "how many games each console has, the controllers and free space, without game titles.", 12f, weight = 500, colour = Wafer.copy(alpha = 0.55f))
    }
}

private fun send(console: String?, game: String, error: String, note: String, attach: Boolean) {
    Reports.share(console, game, error, note, attach)
    App.back()
}
