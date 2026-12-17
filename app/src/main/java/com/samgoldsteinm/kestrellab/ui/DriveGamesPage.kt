package com.samgoldsteinm.kestrellab.ui

import android.accounts.AccountManager
import android.app.Activity
import android.content.ActivityNotFoundException
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.samgoldsteinm.kestrellab.App
import com.samgoldsteinm.kestrellab.Page
import com.samgoldsteinm.kestrellab.library.AddFiles
import com.samgoldsteinm.kestrellab.library.Places
import com.samgoldsteinm.kestrellab.sync.Consent
import com.samgoldsteinm.kestrellab.sync.DriveGames
import com.samgoldsteinm.kestrellab.sync.Google
import com.samgoldsteinm.kestrellab.sync.SyncProblem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Settings › Library › Add games from Google Drive: any folder of the player's Drive, browsed, looked through for games,
 * and the ones chosen downloaded and added (sync/DriveGames.kt), as on the iPhone and the PC.
 */
@Composable
fun DriveGamesScreen() {
    val scope = rememberCoroutineScope()
    /** The folders opened, from the top: id and name. */
    val trail = remember { mutableStateListOf<Pair<String, String>>() }
    var items by remember { mutableStateOf<List<DriveGames.Item>?>(null) }
    val chosen = remember { mutableStateMapOf<String, DriveGames.Item>() }
    var found by remember { mutableStateOf<List<DriveGames.Found>?>(null) }
    val taking = remember { mutableStateMapOf<String, Boolean>() }
    var status by remember { mutableStateOf<String?>(null) }
    var part by remember { mutableStateOf<Float?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }
    var job by remember { mutableStateOf<Job?>(null) }
    var again by remember { mutableStateOf(0) }
    var leaving by remember { mutableStateOf(false) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { answer ->
        if (answer.resultCode == Activity.RESULT_OK) answer.data?.getStringExtra(AccountManager.KEY_ACCOUNT_NAME)?.let { DriveGames.connect(it); again++ }
    }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        DriveGames.question = null
        if (it.resultCode == Activity.RESULT_OK) again++ else problem = "Google didn't give access. Look again to try once more."
    }
    LaunchedEffect(DriveGames.question) { DriveGames.question?.let { runCatching { ask.launch(it) }.onFailure { DriveGames.question = null } } }

    /** Runs a step that asks Google, saying what goes wrong. */
    fun work(words: String, step: suspend () -> Unit) {
        job?.cancel()
        problem = null
        status = words
        part = null
        job = scope.launch {
            try { step() }
            catch (consent: Consent) { DriveGames.question = consent.question }
            catch (e: CancellationException) { throw e }
            catch (e: SyncProblem) { problem = e.message }
            catch (e: Exception) { problem = "Google Drive couldn't be reached. Check the connection and try again." }
            finally { status = null; part = null }
        }
    }

    fun flip(item: DriveGames.Item) { if (item.id in chosen) chosen.remove(item.id) else chosen[item.id] = item }

    val here = trail.lastOrNull()
    LaunchedEffect(DriveGames.account, here?.first, again) {
        items = null
        if (DriveGames.account == null || here == null) return@LaunchedEffect
        work("Opening ${here.second}…") { items = withContext(Dispatchers.IO) { DriveGames.list(here.first) } }
    }
    BackHandler(enabled = found != null || trail.isNotEmpty()) {
        job?.cancel()
        if (found != null) found = null else trail.removeAt(trail.lastIndex)
    }

    SettingsPage("Games from Google Drive") {
        Card("Google Drive", "Kestrel Lab only reads your Drive, with Google's read-only access, asked for on Google's own page. Games you choose are downloaded to this device and added; nothing in Drive is changed.") {
            val account = DriveGames.account
            if (account == null) LinkRow("Choose a Google account", "Then browse its folders for games") {
                try { pick.launch(Google.chooser()) } catch (_: ActivityNotFoundException) { App.notice = "This device has no Google accounts." }
            } else {
                Txt(account, 15f, weight = 700, modifier = Modifier.padding(vertical = 8.dp), lines = 1)
                LinkRow("Disconnect", "Games already added stay") { leaving = true }
            }
            status?.let {
                Row(Modifier.padding(vertical = 8.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(16.dp), color = colours.v, strokeWidth = 2.dp)
                    Txt(it, 13f, weight = 600, modifier = Modifier.weight(1f))
                    Pill("Stop") { job?.cancel() }
                }
                part?.let { LinearProgressIndicator({ it }, Modifier.fillMaxWidth().padding(bottom = 8.dp), color = colours.v) }
            }
            problem?.let { Txt(it, 13f, weight = 600, colour = colours.rose, modifier = Modifier.padding(vertical = 8.dp)) }
        }
        if (DriveGames.account == null) return@SettingsPage
        val results = found
        if (results != null) {
            Card("Found", if (results.isEmpty()) "No games are in what you chose." else "Downloaded games go through Add files, where you can check their consoles.") {
                results.forEach { game ->
                    val on = taking[game.file.id] != false
                    ChoiceRow(game.file.name, "${game.folder} · ${Places.size(game.size)}" + if (game.companions.isEmpty()) "" else " · ${game.companions.size + 1} files", on) {
                        taking[game.file.id] = !on
                    }
                }
                val take = results.filter { taking[it.file.id] != false }
                if (take.isNotEmpty()) LinkRow("Download and add ${take.size} ${if (take.size == 1) "game" else "games"}", Places.size(take.sumOf { it.size })) {
                    work("Downloading…") {
                        val total = take.sumOf { it.size }.coerceAtLeast(1)
                        var done = 0L
                        val files = mutableListOf<Uri>()
                        for (game in take) {
                            status = "Downloading ${game.file.name}"
                            val file = withContext(Dispatchers.IO) { DriveGames.download(game) { at -> scope.launch(Dispatchers.Main) { part = (done + at).toFloat() / total } } }
                            done += game.size
                            files += Uri.fromFile(file)
                        }
                        found = null
                        chosen.clear()
                        AddFiles.pending = files
                        App.open(Page.AddFiles)
                    }
                }
                LinkRow("Back to the folders") { found = null }
            }
            return@SettingsPage
        }
        Card(here?.second ?: "Where", if (chosen.isEmpty()) "Choose folders or files to look through, then look for games in them." else "${chosen.size} chosen") {
            if (here == null) {
                LinkRow("My Drive") { trail += DriveGames.MY_DRIVE to "My Drive" }
                LinkRow("Shared with me") { trail += DriveGames.SHARED to "Shared with me" }
            } else {
                LinkRow("Up", trail.dropLast(1).lastOrNull()?.second ?: "Google Drive") { trail.removeAt(trail.lastIndex) }
                val list = items
                if (list != null && list.isEmpty()) Txt("This folder is empty.", 13f, weight = 500, modifier = Modifier.padding(vertical = 8.dp))
                list?.forEach { item ->
                    if (item.folder) {
                        val on = item.id in chosen
                        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                            Row(Modifier.weight(1f)) { LinkRow(item.name, "Folder") { trail += item.id to item.name } }
                            Pill(if (on) "Chosen" else "Choose") { flip(item) }
                        }
                    } else if (DriveGames.isGame(item.name)) {
                        ChoiceRow(item.name, Places.size(item.size), item.id in chosen) { flip(item) }
                    }
                }
            }
            if (chosen.isNotEmpty()) LinkRow("Look for games", "In the ${chosen.size} chosen, and every folder inside them") {
                val what = chosen.values.toList()
                work("Looking…") {
                    val games = withContext(Dispatchers.IO) { DriveGames.scan(what) { words -> scope.launch(Dispatchers.Main) { status = words } } }
                    taking.clear()
                    found = games
                }
            }
        }
    }
    if (leaving) Ask("Disconnect Google Drive?", "Games already added stay on this device, and nothing in Google Drive is changed.", "Disconnect", { leaving = false }) {
        DriveGames.disconnect(); trail.clear(); chosen.clear(); found = null
    }
}
