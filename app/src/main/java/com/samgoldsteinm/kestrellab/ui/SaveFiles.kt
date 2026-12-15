package com.samgoldsteinm.kestrellab.ui

import android.net.Uri
import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.samgoldsteinm.kestrellab.App
import com.samgoldsteinm.kestrellab.KestrelApp
import com.samgoldsteinm.kestrellab.Page
import com.samgoldsteinm.kestrellab.Prefs
import com.samgoldsteinm.kestrellab.library.Game
import com.samgoldsteinm.kestrellab.library.SaveBackup
import com.samgoldsteinm.kestrellab.library.SaveImport
import com.samgoldsteinm.kestrellab.library.SaveProblem
import com.samgoldsteinm.kestrellab.sync.Share
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Every save in one file, and back from one. */
@Composable
fun SaveBackupScreen() {
    val context = LocalContext.current
    var working by remember { mutableStateOf(false) }
    var changed by remember { mutableIntStateOf(0) }
    var message by remember { mutableStateOf("") }
    var restoring by remember { mutableStateOf<Uri?>(null) }
    var deleting by remember { mutableStateOf<File?>(null) }
    var copying by remember { mutableStateOf<File?>(null) }
    val backups = remember(changed) { SaveBackup.existing() }

    fun work(what: suspend () -> String) {
        if (working) return
        working = true
        message = ""
        KestrelApp.scope.launch {
            message = try {
                withContext(Dispatchers.IO) { what() }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (problem: SaveProblem) {
                problem.message!!
            } catch (_: Exception) {
                "That didn't work. There may not be enough free space, or the file can't be read."
            } finally {
                working = false
                changed++
            }
        }
    }

    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { restoring = it }
    val keep = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        val file = copying
        copying = null
        if (uri != null && file != null) work {
            context.contentResolver.openOutputStream(uri, "w")!!.use { to -> file.inputStream().use { it.copyTo(to) } }
            "Copied."
        }
    }
    fun copyOut(file: File) {
        copying = file
        runCatching { keep.launch(file.name) }.onFailure { App.notice = "This device has no file picker." }
    }

    SettingsPage("Save backup") {
        Card("Back up", "One file with the saves of every game. Games, system files and keys are never in it. It stays on this device unless you save a copy somewhere else.") {
            SwitchRow("Include save states", "Can make the file much larger.", Prefs.backupStates) { Prefs.backupStates = it }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    LinkRow("Back up all saves") { val states = Prefs.backupStates; work { SaveBackup.create(states); "Backed up. Save a copy somewhere else to keep it safe." } }
                }
                if (working) CircularProgressIndicator(Modifier.size(20.dp), color = colours.v, strokeWidth = 2.5.dp)
            }
            if (message.isNotEmpty()) Txt(message, 14f, weight = 600, colour = colours.v, modifier = Modifier.padding(vertical = 8.dp))
        }
        Card("Restore", "Saves in the backup replace the same saves here. Yours are backed up first, as “Before restore”. A game that isn't in your library is left out: add it, then restore again.") {
            LinkRow("Restore from a file", "An iPhone's Kestrel Lab backup works too") {
                runCatching { open.launch(arrayOf("application/zip", "application/octet-stream", "application/x-zip-compressed")) }.onFailure { App.notice = "This device has no file picker." }
            }
        }
        if (backups.isNotEmpty()) Card("On this device", "These go when Kestrel Lab is removed. Save a copy of any you want to keep.") {
            backups.forEach { file ->
                Column(Modifier.padding(vertical = 8.dp), Arrangement.spacedBy(8.dp)) {
                    Column {
                        Txt(file.nameWithoutExtension, 15f, weight = 600)
                        Txt(Formatter.formatShortFileSize(context, file.length()), 12f, weight = 500, colour = Wafer.copy(alpha = 0.6f))
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Pill("Restore") { restoring = Uri.fromFile(file) }
                        Pill("Save a copy") { copyOut(file) }
                        Pill("Delete") { deleting = file }
                    }
                }
            }
        }
    }
    restoring?.let { from ->
        Ask("Restore saves from this backup?", "Saves in the backup replace the same saves on this device. Your current saves are backed up first.", "Restore", { restoring = null }) {
            work {
                val done = SaveBackup.restore(from)
                Share.sync()
                val put = if (done.files == 0) "Nothing in this backup matches the games in your library."
                    else "Restored the saves of ${done.games} ${if (done.games == 1) "game" else "games"}."
                put + if (done.left.isEmpty()) "" else " Left out, not in your library: ${done.left.take(20).joinToString(", ")}${if (done.left.size > 20) " and ${done.left.size - 20} more" else ""}."
            }
        }
    }
    deleting?.let { file -> Ask("Delete this backup?", "${file.nameWithoutExtension} can't be brought back.", "Delete", { deleting = null }) { file.delete(); changed++ } }
}

/** Saves from other emulators, each matched to a game and shown before anything is replaced. */
@Composable
fun SaveImportScreen() {
    var working by remember { mutableStateOf(false) }
    var scan by remember { mutableStateOf<SaveImport.Scan?>(null) }
    var message by remember { mutableStateOf("") }
    var choosing by remember { mutableStateOf<SaveImport.Found?>(null) }
    var asking by remember { mutableStateOf(false) }
    val chosen = remember { mutableStateMapOf<SaveImport.Found, Game>() }
    DisposableEffect(Unit) { onDispose { KestrelApp.scope.launch(Dispatchers.IO) { SaveImport.discard() } } }

    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isEmpty() || working) return@rememberLauncherForActivityResult
        working = true
        message = ""
        chosen.clear()
        KestrelApp.scope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { SaveImport.scan(uris) }.getOrNull() }
            working = false
            scan = result
            result?.found?.forEach { one -> one.sure?.let { chosen[one] = it } }
            message = when {
                result == null -> "Those files couldn't be read."
                result.found.isEmpty() && result.left.isEmpty() -> "There are no saves in there that Kestrel Lab can use."
                result.ignored > 0 -> "${result.ignored} other ${if (result.ignored == 1) "file isn't a save" else "files aren't saves"}, so ${if (result.ignored == 1) "it was" else "they were"} left out."
                else -> ""
            }
        }
    }
    fun bringIn() {
        val what = chosen.toMap()
        working = true
        KestrelApp.scope.launch {
            message = try {
                val done = withContext(Dispatchers.IO) { SaveImport.commit(what) }
                scan = null
                chosen.clear()
                Share.sync()
                "Imported ${done.count} ${if (done.count == 1) "save" else "saves"}. “Start again” or Play on the game's page uses it." +
                    done.problems.joinToString("") { " $it" }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (problem: Exception) {
                if (problem is SaveProblem) problem.message!! else "Not every save could be put in place. What was there before is in Save backup."
            } finally {
                working = false
            }
        }
    }

    SettingsPage("Import saves") {
        Card("Saves from other emulators", "In-game saves from RetroArch, Dolphin, DuckStation, PCSX2, PPSSPP, Mupen64Plus, melonDS, mGBA and the like, or a zip of them: " +
            "cartridge and DS saves (.sav, .srm, .dsv), PlayStation memory cards and saves (.mcr, .mcd, .gme, .vmp, .mcs, .psv), Nintendo 64 saves (.srm, .eep, .sra, .fla, .mpk), " +
            "GameCube saves and cards (.gci, .gcs, .sav, .raw), PS2 memory cards (.ps2), Saturn saves (.bkr, .bcr) and Dreamcast VMUs (.bin, .vmu). " +
            "PSP, Vita, Wii, Wii U and 3DS saves go in as their save folders, in a zip. Save states of other emulators can't be used.") {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) { LinkRow("Choose files") { if (!working) runCatching { pick.launch(arrayOf("*/*")) }.onFailure { App.notice = "This device has no file picker." } } }
                if (working) CircularProgressIndicator(Modifier.size(20.dp), color = colours.v, strokeWidth = 2.5.dp)
            }
            if (message.isNotEmpty()) Txt(message, 14f, weight = 600, colour = colours.v, modifier = Modifier.padding(vertical = 8.dp))
        }
        val found = scan?.found.orEmpty()
        if (found.isNotEmpty()) {
            Card("Found", "Tap one to say which game it is for.") {
                found.forEach { one ->
                    val game = chosen[one]
                    LinkRow(one.name, one.kind.what + ". " + if (game == null) "Not imported: no game chosen" else "For ${game.title}, ${game.system.label}" + if (SaveImport.replaces(one, game)) ". Replaces its save" else "") { choosing = if (choosing === one) null else one }
                    if (choosing === one) Column(Modifier.fillMaxWidth().padding(start = 16.dp)) {
                        ChoiceRow("Don't import it", "", game == null) { chosen.remove(one); choosing = null }
                        one.likely.take(12).forEach { other ->
                            ChoiceRow(other.title, other.system.label, game?.id == other.id) {
                                // Two saves for the same place in one game: the last one chosen.
                                chosen.filter { (save, game) -> save !== one && game.id == other.id && SaveImport.clash(save, one) }.keys.forEach { chosen.remove(it) }
                                chosen[one] = other
                                choosing = null
                            }
                        }
                    }
                }
            }
            if (chosen.isNotEmpty() && !working) BrandButton("Import ${chosen.size} ${if (chosen.size == 1) "save" else "saves"}", Modifier.fillMaxWidth()) {
                if (chosen.any { (save, game) -> SaveImport.replaces(save, game) }) asking = true else bringIn()
            }
        }
        val left = scan?.left.orEmpty()
        if (left.isNotEmpty()) Card("Left out", "These can't be imported.") {
            left.take(40).forEach { (name, reason) ->
                Column(Modifier.padding(vertical = 6.dp)) {
                    Txt(name, 15f, weight = 600)
                    Txt(reason, 13f, weight = 500, colour = Wafer.copy(alpha = 0.7f))
                }
            }
            if (left.size > 40) Txt("And ${left.size - 40} more.", 13f, weight = 500, colour = Wafer.copy(alpha = 0.7f))
        }
    }
    val replacing = if (asking) chosen.count { (save, game) -> SaveImport.replaces(save, game) } else 0
    if (asking) Ask("Replace these saves?", "$replacing of these ${if (replacing == 1) "replaces a save" else "replace saves"} already here. " +
        "What is there now is backed up first, under Save backup.", "Replace", { asking = false }) { bringIn() }
}
