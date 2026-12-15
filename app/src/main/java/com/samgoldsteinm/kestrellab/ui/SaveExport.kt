package com.samgoldsteinm.kestrellab.ui

import android.content.ClipData
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.samgoldsteinm.kestrellab.App
import com.samgoldsteinm.kestrellab.KestrelApp
import com.samgoldsteinm.kestrellab.emulation.Session
import com.samgoldsteinm.kestrellab.library.GameSystem
import com.samgoldsteinm.kestrellab.library.Library
import com.samgoldsteinm.kestrellab.library.SaveExport
import com.samgoldsteinm.kestrellab.library.SaveProblem
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * A game's page › Export saves: its in-game save or memory cards, each in the forms other emulators read, sent through the
 * share sheet or saved where the player picks. The GameCube's card region, for a disc whose own can't be read, and the
 * 3DS's save and extra data, in and out.
 */
@Composable
fun SaveExportScreen(id: String) {
    val game = Library.game(id) ?: return SettingsPage("Export saves") { Txt("This game is no longer in the library.", 14f, weight = 500) }
    val context = LocalContext.current
    var changed by remember { mutableIntStateOf(0) }
    var working by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf<File?>(null) }
    val groups by produceState<List<SaveExport.Group>?>(null, game.id, changed, Session.savesChanged) {
        value = withContext(Dispatchers.IO) { runCatching { SaveExport.groups(game) }.getOrDefault(emptyList()) }
    }
    val disc by produceState<SaveExport.Region?>(null, game.id) {
        if (game.system == GameSystem.GameCube) value = withContext(Dispatchers.IO) { SaveExport.discRegion(game) }
    }
    val importer = rememberSaveFileImport(game)

    val saveAs = { uri: android.net.Uri? ->
        val file = saving
        saving = null
        if (uri != null && file != null) KestrelApp.scope.launch {
            App.notice = try { withContext(Dispatchers.IO) { SaveExport.copy(file, uri) }; "Saved ${file.name}." }
            catch (cancelled: CancellationException) { throw cancelled } catch (_: Exception) { "It couldn't be saved there." }
        }
        Unit
    }
    val binary = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream"), saveAs)
    val zip = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip"), saveAs)

    fun take(choice: SaveExport.Choice, share: Boolean) {
        if (working) return
        working = true
        KestrelApp.scope.launch {
            val file = try { SaveExport.make(game, choice) } catch (cancelled: CancellationException) { throw cancelled } catch (problem: Exception) {
                working = false
                App.notice = (problem as? SaveProblem)?.message ?: "That save couldn't be read. Check the free space."
                return@launch
            }
            working = false
            if (file == null) { App.notice = "Close the game first, then export its save."; return@launch }
            if (share) {
                val uri = FileProvider.getUriForFile(context, context.packageName + ".logs", file)
                val send = Intent(Intent.ACTION_SEND).setType(choice.mime).putExtra(Intent.EXTRA_STREAM, uri)
                    .putExtra(Intent.EXTRA_SUBJECT, "${game.title}: ${file.name}").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                send.clipData = ClipData.newRawUri("", uri)
                runCatching { context.startActivity(Intent.createChooser(send, "Share the save").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                    .onFailure { App.notice = "No app here can take it." }
            } else {
                saving = file
                runCatching { (if (choice.mime == "application/zip") zip else binary).launch(file.name) }.onFailure { saving = null; App.notice = "This device has no file picker." }
            }
        }
    }

    SettingsPage("Export saves") {
        Txt(game.title, 15f, weight = 700, colour = Wafer.copy(alpha = 0.7f), modifier = Modifier.padding(start = 6.dp))
        val list = groups
        if (list != null && list.isEmpty()) Card("No saves yet") {
            Txt("Play the game and save in it first. Save states are on the game's page: hold one to share it.", 14f, weight = 500,
                colour = Wafer.copy(alpha = 0.75f), modifier = Modifier.padding(vertical = 10.dp))
        }
        list.orEmpty().forEach { group ->
            Card(group.title, group.footer) {
                group.choices.forEach { choice ->
                    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp), Arrangement.spacedBy(6.dp)) {
                        Txt(choice.title, 15f, weight = 600)
                        Txt(choice.detail, 12f, weight = 500, colour = Wafer.copy(alpha = 0.6f))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Pill("Share") { take(choice, share = true) }
                            Pill("Save as…") { take(choice, share = false) }
                        }
                    }
                }
            }
        }
        if (game.system == GameSystem.GameCube) {
            val chosen = remember(changed) { SaveExport.chosenRegion(game) }
            Card("Card region", if (disc != null) "Dolphin keeps a card for each region and uses the one the disc is for. Saves you import go on that card, in slot A."
                else "Kestrel Lab can't read this disc's region. Choose the one it is for, so saves you import go on the card Dolphin reads (slot A).") {
                val shown = disc
                if (shown != null) Txt("This disc is for ${shown.label}.", 14f, weight = 600, modifier = Modifier.padding(vertical = 10.dp))
                else SaveExport.Region.entries.forEach { region ->
                    ChoiceRow(region.label, "", chosen == region) { SaveExport.chooseRegion(game, region); changed++ }
                }
            }
        }
        if (game.system == GameSystem.GameCube || game.system == GameSystem.N3ds) Card("Import", if (game.system == GameSystem.N3ds)
            "A zip of a save folder or extra data, as Azahar, Citra or Kestrel Lab export them." else "A .gci, .gcs or .sav save, or a whole card (.raw, .gcp).") {
            LinkRow(if (importer.working) "Looking at it…" else "Import a save file", "What it replaces is backed up first, under Save backup") { importer.pick() }
        }
    }
}
