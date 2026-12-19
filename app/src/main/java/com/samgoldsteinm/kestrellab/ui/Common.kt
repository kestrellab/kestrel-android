package com.samgoldsteinm.kestrellab.ui

import com.samgoldsteinm.kestrellab.library.ArtKind
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.unit.dp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.sp
import com.samgoldsteinm.kestrellab.App
import com.samgoldsteinm.kestrellab.Page
import com.samgoldsteinm.kestrellab.emulation.Session
import com.samgoldsteinm.kestrellab.library.Art
import com.samgoldsteinm.kestrellab.library.Game
import com.samgoldsteinm.kestrellab.library.Library

/** The controller buttons menus use besides the d-pad, A and B. */
enum class PadKey { Left, Right, Favorite, Secondary, Menu }

/** The screens listening for them, the newest first. MainActivity sends them here. */
object PadMenus {
    private val listeners = mutableListOf<(PadKey) -> Boolean>()
    fun add(listener: (PadKey) -> Boolean) { listeners.add(listener) }
    fun remove(listener: (PadKey) -> Boolean) { listeners.remove(listener) }
    fun send(key: PadKey) = listeners.asReversed().toList().any { it(key) }
}

@Composable
fun PadKeys(handle: (PadKey) -> Boolean) {
    val latest by rememberUpdatedState(handle)
    DisposableEffect(Unit) {
        val listener: (PadKey) -> Boolean = { latest(it) }
        PadMenus.add(listener)
        onDispose { PadMenus.remove(listener) }
    }
}

class AddGames(val folder: () -> Unit, val files: () -> Unit)

/** Android's own pickers. What is chosen there is all Kestrel Lab can see, and it can only read it. */
@Composable
fun rememberAddGames(): AddGames {
    val folder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { it?.let(Library::addFolder) }
    // Files picked go to Add files' list, to be checked before they are added; archives are opened there.
    val files = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) {
        if (it.isNotEmpty()) { com.samgoldsteinm.kestrellab.library.AddFiles.pending = it; App.open(Page.AddFiles) }
    }
    return remember(folder, files) {
        AddGames({ open { folder.launch(null) } }, { open { files.launch(arrayOf("*/*")) } })
    }
}

private fun open(picker: () -> Unit) {
    try {
        picker()
    } catch (_: android.content.ActivityNotFoundException) {
        App.notice = "This device has no file picker, so games can't be added here."
    }
}

@Composable
fun rememberCoverPicker(game: Game, kind: ArtKind): () -> Unit {
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? -> uri?.let { Art.choose(game, it, kind) } }
    return { open { launcher.launch("image/*") } }
}

/** A game's menu, from holding it. `select` starts choosing several games, where the screen can. */
@Composable
fun GameMenu(game: Game, select: (() -> Unit)? = null, close: () -> Unit) {
    var renaming by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf(false) }
    var collections by remember { mutableStateOf(false) }
    var cores by remember { mutableStateOf(false) }

    @Composable
    fun entry(text: String, action: () -> Unit) = DropdownMenuItem({ Txt(text, 15f, weight = 600) }, action)

    DropdownMenu(!renaming && !removing && !collections && !cores, close) {
        entry("Play") { close(); Session.play(game) }
        entry("Game page") { close(); App.open(Page.GameDetails(game.id)) }
        entry(if (game.favorite) "Remove favorite" else "Favorite") { close(); Library.toggleFavorite(game.id) }
        entry("Collections…") { collections = true }
        // As the iPhone's controller grid has them when A is held: the game's own settings, and its core where there is a choice.
        entry("Game settings") { close(); App.open(Page.GameSettings(game.id)) }
        if (com.samgoldsteinm.kestrellab.emulation.CoreChoice.supports(game.system)) entry("Core…") { cores = true }
        if (select != null) entry("Select") { close(); select() }
        entry("Artwork") { close(); App.open(Page.Covers(game.id)) }
        entry("Rename") { renaming = true }
        entry(if (game.year == null && game.genre == null && game.players == null) "Add details" else "Edit details") { close(); LibraryDialogs.details = game.id }
        entry("Change system") { close(); LibraryDialogs.picking = game.id }
        if (com.samgoldsteinm.kestrellab.library.HomeShortcuts.canPin(com.samgoldsteinm.kestrellab.KestrelApp.context))
            entry("Add to Home Screen") { close(); com.samgoldsteinm.kestrellab.library.HomeShortcuts.pin(com.samgoldsteinm.kestrellab.KestrelApp.context, game) }
        entry("Remove from library") { removing = true }
    }
    DropdownMenu(collections, close) { CollectionEntries(listOf(game.id), close) }
    DropdownMenu(cores, close) { CoreEntries(game, close) }
    if (renaming) RenameDialog(game) { renaming = false; close() }
    if (removing) RemoveDialog(game) { removing = false; close() }
}

@Composable
fun RenameDialog(game: Game, close: () -> Unit) {
    var name by remember { mutableStateOf(game.title) }
    AlertDialog(close, {
        Row {
            // The name it came with, or was recognised by, back again.
            game.originalTitle?.let { TextButton({ Library.useOriginalName(game.id); close() }) { Txt("Use the original name", 15f) } }
            TextButton({ Library.rename(game.id, name); close() }) { Txt("Rename", 15f, colour = colours.v) }
        }
    },
        dismissButton = { TextButton(close) { Txt("Cancel", 15f) } },
        title = { Txt("Rename game", 20f, weight = 800) },
        text = {
            androidx.compose.foundation.layout.Column {
                OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), singleLine = true, textStyle = TextStyle(fontFamily = Rounded, fontSize = 16.sp))
                Txt("Your name shows in the library, in search and in menus. Its saves, cover and manual stay as they are.",
                    12f, weight = 500, colour = Wafer.copy(alpha = 0.6f), modifier = Modifier.padding(top = 8.dp))
            }
        })
}

@Composable
fun RemoveDialog(game: Game, close: () -> Unit) = Ask("Remove ${game.title}?",
    if (game.isCopy) "It leaves the library, and its file in Kestrel Lab's own folder is deleted from this device. To play it again you need another copy of the game. Its saves and save states are kept, and a copy on your iPhone isn't touched."
    else "It leaves the library. The game file, its saves and its save states are kept, and adding the game again brings everything back.",
    if (game.isCopy) "Delete" else "Remove", close) {
    App.pages.removeAll { it == Page.GameDetails(game.id) }
    Library.remove(game.id)
}

@Composable
fun Ask(title: String, text: String, yes: String, close: () -> Unit, other: Pair<String, () -> Unit>? = null, action: () -> Unit) {
    AlertDialog(close, {
        Row {
            other?.let { (words, act) -> TextButton({ close(); act() }) { Txt(words, 15f) } }
            TextButton({ close(); action() }) { Txt(yes, 15f, colour = colours.rose) }
        }
    },
        dismissButton = { TextButton(close) { Txt("Cancel", 15f) } },
        title = { Txt(title, 20f, weight = 800) }, // A long one scrolls where the screen is short.
        text = { Txt(text, 15f, weight = 500, colour = Wafer.copy(alpha = 0.8f), modifier = Modifier.verticalScroll(rememberScrollState())) })
}
