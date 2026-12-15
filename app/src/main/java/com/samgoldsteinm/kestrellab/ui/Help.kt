package com.samgoldsteinm.kestrellab.ui

import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.samgoldsteinm.kestrellab.App
import com.samgoldsteinm.kestrellab.Page
import com.samgoldsteinm.kestrellab.emulation.Reports
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** The help articles that come with the app (assets/help.json), in sections; one opens at a time. */
@Composable
fun HelpScreen() {
    val context = LocalContext.current
    val sections by produceState(emptyList<Pair<String, List<Pair<String, String>>>>()) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                val all = JSONObject(context.assets.open("help.json").bufferedReader().readText()).getJSONArray("sections")
                (0 until all.length()).map { i ->
                    val section = all.getJSONObject(i)
                    val articles = section.getJSONArray("articles")
                    section.getString("title") to (0 until articles.length()).map { j ->
                        articles.getJSONObject(j).let { it.getString("title") to it.getString("body") }
                    }
                }
            }.getOrDefault(emptyList())
        }
    }
    var open by remember { mutableStateOf<String?>(null) }
    SettingsPage("Help") {
        Card("Guides") {
            LinkRow("Adding games", "How, which files each console takes, system files and texture packs") { App.open(Page.AddingGames) }
            LinkRow("The welcome tour", "The pages shown when Kestrel Lab first starts") { App.open(Page.Welcome) }
        }
        sections.forEach { (title, articles) ->
            Card(title) {
                articles.forEach { (question, answer) ->
                    LinkRow(question) { open = if (open == question) null else question }
                    if (open == question) Txt(answer, 14f, weight = 500, colour = Wafer.copy(alpha = 0.8f), modifier = Modifier.padding(bottom = 12.dp))
                }
            }
        }
        Card("Still stuck?") {
            LinkRow("Report a problem", "A short form, sent through the share sheet with this device's details") { Reports.problem() }
            LinkRow("Crash reports", "Games that stopped, froze or didn't start: read, send or delete them") { App.open(Page.CrashReports) }
            LinkRow("Share the app's log", "The last minutes of what Kestrel Lab and its emulators did, and any crash") {
                com.samgoldsteinm.kestrellab.emulation.AppLog.share(context)
            }
            // What touchHLE wrote last time, which its folder keeps out of a file manager's reach.
            if (com.samgoldsteinm.kestrellab.emulation.OldIphone.lastLog() != null)
                LinkRow("Share the old iPhone games' log", "What touchHLE wrote the last time a game ran, to send wherever you like") {
                    com.samgoldsteinm.kestrellab.emulation.OldIphone.shareLog(context)
                }
        }
    }
}
