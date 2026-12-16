package com.samgoldsteinm.kestrellab.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.samgoldsteinm.kestrellab.App
import com.samgoldsteinm.kestrellab.KestrelApp
import com.samgoldsteinm.kestrellab.emulation.AppLog
import com.samgoldsteinm.kestrellab.library.AddOnProblem
import com.samgoldsteinm.kestrellab.library.AddOnSlot
import com.samgoldsteinm.kestrellab.library.AddOns
import com.samgoldsteinm.kestrellab.library.Game
import com.samgoldsteinm.kestrellab.library.GameSystem
import com.samgoldsteinm.kestrellab.library.Library
import com.samgoldsteinm.kestrellab.library.N3dsAddOns
import com.samgoldsteinm.kestrellab.library.WiiUContent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The update or DLC being added, kept while the page is left and opened again. */
object AddOnJob {
    var game by mutableStateOf<String?>(null)
    var title by mutableStateOf<String?>(null)
    var progress by mutableFloatStateOf(0f)
    var message by mutableStateOf<String?>(null)
    var failed by mutableStateOf(false)
    /** Counts finished changes, so the page reads what is installed again. */
    var changes by mutableIntStateOf(0)
    val running get() = title != null

    fun run(game: Game, title: String, done: String, work: ((Float) -> Unit) -> Unit) {
        if (running) return
        this.game = game.id
        this.title = title
        progress = 0f
        message = null
        KestrelApp.scope.launch {
            val outcome = withContext(Dispatchers.IO) {
                runCatching { work { value -> KestrelApp.scope.launch { progress = maxOf(progress, value) } } }
            }
            val problem = outcome.exceptionOrNull()
            if (problem != null && problem !is AddOnProblem) AppLog.write("game", "Adding an update or DLC failed: $problem")
            failed = problem != null
            message = if (problem == null) done else problem.message ?: "That couldn’t be added."
            this@AddOnJob.title = null
            changes++
        }
    }
}

/** What the game page's Updates and DLC tile says under its name. */
@Composable
fun addOnsSummary(game: Game): String =
    produceState("", game.id, AddOnJob.changes) { value = withContext(Dispatchers.IO) { runCatching { AddOns.read(game).summary }.getOrDefault("") } }.value

/**
 * A game's update and DLC, as the iPhone's sheet has them: what is installed, and adding, replacing and removing the
 * update and DLC from files the player already has. Nothing is downloaded.
 */
@Composable
fun AddOnsScreen(id: String) {
    val game = Library.game(id) ?: return
    val state by produceState<AddOns?>(null, id, AddOnJob.changes) { value = withContext(Dispatchers.IO) { runCatching { AddOns.read(game) }.getOrDefault(AddOns()) } }
    var asking by remember { mutableStateOf<String?>(null) }
    var slot by remember { mutableStateOf(AddOnSlot.Update) }
    val busy = AddOnJob.running
    LaunchedEffect(id) { if (AddOnJob.game != id && !busy) AddOnJob.message = null }

    fun add(uri: Uri, folder: Boolean) {
        val base = state?.base ?: return
        val (title, done) = if (slot == AddOnSlot.Update) "Adding update…" to "Update added." else "Adding DLC…" to "DLC added."
        val chosen = slot
        AddOnJob.run(game, title, done) { progress ->
            when {
                game.system == GameSystem.N3ds -> N3dsAddOns.add(uri, chosen, game, base, progress)
                folder -> WiiUContent.addFolder(uri, chosen, base, progress)
                else -> WiiUContent.addFile(uri, chosen, base, progress)
            }
        }
    }
    val pickFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let { add(it, false) } }
    val pickFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri -> uri?.let { add(it, true) } }
    fun pick(which: AddOnSlot) {
        if (App.playing != null) {
            AddOnJob.failed = true
            AddOnJob.message = "Close the game first: its emulator can't install while a game runs."
            return
        }
        AddOnJob.message = null
        slot = which
        runCatching { pickFile.launch(arrayOf("*/*")) }
    }
    fun remove(which: AddOnSlot) {
        val base = state?.base ?: return
        AddOnJob.message = null
        KestrelApp.scope.launch {
            withContext(Dispatchers.IO) {
                if (game.system == GameSystem.N3ds) N3dsAddOns.remove(which, game, base) else WiiUContent.remove(which, base)
            }
            AddOnJob.changes++
        }
    }

    val formats = if (game.system == GameSystem.WiiU) "Wii U updates and DLC: a .wua file, or a title folder (code, content and meta, or title.tmd)."
        else "3DS updates and DLC are .cia files. An encrypted one needs your aes_keys.txt in System files."
    val footer = "Pick files you already have on this device. Kestrel Lab installs them for this game; they don’t show up as games in your library. $formats"

    SettingsPage("Updates and DLC") {
        Txt(game.title, 18f, weight = 800, lines = 2)
        if (AddOnJob.game == id && (busy || AddOnJob.message != null)) Card("Status") {
            val title = AddOnJob.title
            if (title != null) Column(Modifier.padding(vertical = 8.dp), Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Txt(title, 15f, weight = 600, modifier = Modifier.weight(1f))
                    Txt("${(AddOnJob.progress * 100).toInt()}%", 14f, weight = 600, colour = Wafer.copy(alpha = 0.6f))
                }
                LinearProgressIndicator({ AddOnJob.progress }, Modifier.fillMaxWidth(), color = colours.v, trackColor = Color.White.copy(alpha = 0.15f))
                Txt("Keep Kestrel Lab open until it finishes.", 12f, weight = 500, colour = Wafer.copy(alpha = 0.6f))
            } else AddOnJob.message?.let {
                Txt(it, 15f, weight = 600, colour = if (AddOnJob.failed) colours.rose else Color.White, modifier = Modifier.padding(vertical = 10.dp))
            }
        }
        val now = state
        when {
            now == null -> Txt("Looking…", 15f, weight = 500, colour = Wafer.copy(alpha = 0.6f))
            now.base == null -> Card("Updates and DLC", footer) {
                Txt("Kestrel Lab couldn’t read this game’s title ID, so it can’t tell which updates and DLC belong to it.", 15f, weight = 500,
                    colour = Wafer.copy(alpha = 0.7f), modifier = Modifier.padding(vertical = 10.dp))
            }
            else -> {
                Card("Update") {
                    val update = now.update
                    if (update != null) {
                        LinkRow("✓ " + update.name, update.detail.orEmpty()) {}
                        LinkRow("Replace update…") { if (!busy) asking = "replace" }
                        LinkRow("Remove update") { if (!busy) asking = "update" }
                    } else {
                        Txt("No update installed.", 15f, weight = 500, colour = Wafer.copy(alpha = 0.6f), modifier = Modifier.padding(vertical = 10.dp))
                        LinkRow("Add update…") { if (!busy) pick(AddOnSlot.Update) }
                        if (game.system == GameSystem.WiiU) LinkRow("Add update folder…") { if (!busy) { slot = AddOnSlot.Update; runCatching { pickFolder.launch(null) } } }
                    }
                }
                Card("DLC", footer) {
                    if (now.dlc.isEmpty()) Txt("No DLC installed.", 15f, weight = 500, colour = Wafer.copy(alpha = 0.6f), modifier = Modifier.padding(vertical = 10.dp))
                    else now.dlc.forEach { LinkRow("✓ " + it.name, it.detail.orEmpty()) {} }
                    LinkRow("Add DLC…") { if (!busy) pick(AddOnSlot.Dlc) }
                    if (game.system == GameSystem.WiiU) LinkRow("Add DLC folder…") { if (!busy) { slot = AddOnSlot.Dlc; runCatching { pickFolder.launch(null) } } }
                    if (now.dlc.isNotEmpty()) LinkRow("Remove DLC") { if (!busy) asking = "dlc" }
                }
            }
        }
    }
    val removeText = "The files are deleted from Kestrel Lab. Your saves stay. You can add them again later."
    when (asking) {
        "replace" -> Ask("Replace this game’s update?", "The update installed now is deleted, and the one you pick takes its place. Your saves stay.", "Replace", { asking = null }) {
            asking = null; pick(AddOnSlot.Update)
        }
        "update" -> Ask("Remove this game's update?", removeText, "Remove", { asking = null }) { asking = null; remove(AddOnSlot.Update) }
        "dlc" -> Ask("Remove this game's DLC?", removeText, "Remove", { asking = null }) { asking = null; remove(AddOnSlot.Dlc) }
    }
}
