package com.samgoldsteinm.kestrellab.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.samgoldsteinm.kestrellab.App
import com.samgoldsteinm.kestrellab.KestrelApp
import com.samgoldsteinm.kestrellab.library.AddFiles
import com.samgoldsteinm.kestrellab.library.FileSort
import com.samgoldsteinm.kestrellab.library.Game
import com.samgoldsteinm.kestrellab.sync.Share
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Settings › Add files: anything at all, each sorted and sent where it belongs. Games, system files and manuals go in
 * straight away; saves, save states and texture packs are listed with the game each seems to be for, to be checked first.
 */
@Composable
fun AddFilesScreen() {
    var working by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    var review by remember { mutableStateOf<AddFiles.Review?>(null) }
    var choosing by remember { mutableStateOf<AddFiles.Item?>(null) }
    val chosen = remember { mutableStateMapOf<AddFiles.Item, Game>() }
    DisposableEffect(Unit) { onDispose { KestrelApp.scope.launch(Dispatchers.IO) { AddFiles.discard() } } }

    fun look(files: List<android.net.Uri>, folder: android.net.Uri?) {
        if (working || files.isEmpty() && folder == null) return
        working = true
        message = "Looking at ${if (folder != null) "the folder" else if (files.size == 1) "the file" else "${files.size} files"}…"
        chosen.clear()
        review = null
        KestrelApp.scope.launch {
            val result = try { AddFiles.scan(files, folder) } catch (cancelled: CancellationException) { throw cancelled } catch (_: Exception) { null }
            working = false
            review = result
            result?.items?.forEach { item -> item.sure?.let { chosen[item] = it } }
            message = when {
                result == null -> "Those files couldn't be read."
                result.done.isEmpty() && result.items.isEmpty() && result.left.isEmpty() -> "There's nothing in there Kestrel Lab can use."
                else -> result.done.joinToString(" ")
            }
        }
    }
    val files = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { look(it, null) }
    val folder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { it?.let { tree -> look(emptyList(), tree) } }
    fun putInPlace() {
        val what = chosen.toMap()
        working = true
        KestrelApp.scope.launch {
            message = try {
                AddFiles.commit(what) { progress -> KestrelApp.scope.launch(Dispatchers.Main) { message = progress } }.also { Share.sync() }
            } catch (cancelled: CancellationException) { throw cancelled } catch (_: Exception) { "Not everything could be put in place. There may not be enough space." }
            review = null
            chosen.clear()
            working = false
        }
    }

    SettingsPage("Add files") {
        Card("Anything", "Games, your consoles' system files, manuals, saves from other emulators, save states and texture packs, in any mix, zipped or not. " +
            "Each goes where it belongs. Games, system files and manuals go in at once; saves, states and texture packs are shown first, with the game each is for. " +
            "Pick a game and its texture pack or save together and both go in.") {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    LinkRow("Choose files") { if (!working) runCatching { files.launch(arrayOf("*/*")) }.onFailure { App.notice = "This device has no file picker." } }
                    LinkRow("Choose a folder", "A texture pack's folder, or a folder of games") { if (!working) runCatching { folder.launch(null) }.onFailure { App.notice = "This device has no file picker." } }
                }
                if (working) CircularProgressIndicator(Modifier.size(20.dp), color = colours.v, strokeWidth = 2.5.dp)
            }
            if (message.isNotEmpty()) Txt(message, 14f, weight = 600, colour = colours.v, modifier = Modifier.padding(vertical = 8.dp))
        }
        val items = review?.items.orEmpty()
        if (items.isNotEmpty()) {
            Card("Found", "Tap one to say which game it is for.") {
                items.forEach { item ->
                    val game = chosen[item]
                    val label = when (item.kind) { FileSort.Kind.TexturePack -> item.what; FileSort.Kind.State -> "Save state"; else -> item.what }
                    LinkRow(item.name, "$label. " + if (game == null) "Not added: no game chosen" else "For ${game.title}, ${game.system.label}") { choosing = if (choosing === item) null else item }
                    if (choosing === item) Column(Modifier.fillMaxWidth().padding(start = 16.dp)) {
                        ChoiceRow("Don't add it", "", game == null) { chosen.remove(item); choosing = null }
                        item.likely.take(12).forEach { other ->
                            ChoiceRow(other.title, other.system.label, game?.id == other.id) { chosen[item] = other; choosing = null }
                        }
                    }
                }
            }
            if (chosen.isNotEmpty() && !working) BrandButton("Put ${chosen.size} in place", Modifier.fillMaxWidth()) { putInPlace() }
        }
        val left = review?.left.orEmpty()
        if (left.isNotEmpty()) Card("Left out", "These can't be used.") {
            left.take(40).forEach { (name, reason) ->
                Column(Modifier.padding(vertical = 6.dp)) {
                    Txt(name, 15f, weight = 600)
                    Txt(reason, 13f, weight = 500, colour = Wafer.copy(alpha = 0.7f))
                }
            }
            if (left.size > 40) Txt("And ${left.size - 40} more.", 13f, weight = 500, colour = Wafer.copy(alpha = 0.7f))
        }
    }
}
