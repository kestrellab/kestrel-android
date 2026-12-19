package com.samgoldsteinm.kestrellab.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.ui.draw.clip
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.samgoldsteinm.kestrellab.App
import com.samgoldsteinm.kestrellab.KestrelApp
import com.samgoldsteinm.kestrellab.library.AddFiles
import com.samgoldsteinm.kestrellab.library.FileSort
import com.samgoldsteinm.kestrellab.library.Game
import com.samgoldsteinm.kestrellab.library.GameSystem
import com.samgoldsteinm.kestrellab.sync.Share
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Settings › Add files, and where Add games' files go: anything at all, archives too, each sorted and sent where it
 * belongs. System files and manuals go in straight away; the games found are listed with their console, and saves, save
 * states and texture packs with the game each seems to be for, to be checked before anything is added. An archive with
 * a password asks for it here.
 */
@Composable
fun AddFilesScreen() {
    var working by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    var progress by remember { mutableStateOf<AddFiles.Progress?>(null) }
    var review by remember { mutableStateOf<AddFiles.Review?>(null) }
    var choosing by remember { mutableStateOf<AddFiles.Item?>(null) }
    var choosingGame by remember { mutableStateOf<AddFiles.GameItem?>(null) }
    var job by remember { mutableStateOf<Job?>(null) }
    val chosen = remember { mutableStateMapOf<AddFiles.Item, Game>() }
    val consoles = remember { mutableStateMapOf<AddFiles.GameItem, GameSystem>() }
    // Names the player gave games in the list, and the one being named.
    val titles = remember { mutableStateMapOf<AddFiles.GameItem, String>() }
    var naming by remember { mutableStateOf<AddFiles.GameItem?>(null) }
    // Games found that are already in the library: the console each would be for, and the game it is the same as. Left out
    // until the player says to add one anyway.
    val copies = remember { mutableStateMapOf<AddFiles.GameItem, Pair<GameSystem, Game>>() }
    /** Takes those of `items` that are already here out of what will be added. */
    fun leaveOut(items: List<AddFiles.GameItem>, all: List<AddFiles.GameItem>) {
        val found = AddFiles.copies(all, consoles.toMap())
        for (item in items) found[item]?.let { same -> copies[item] = consoles.getValue(item) to same; consoles.remove(item) }
    }
    val passwords = remember { mutableStateMapOf<AddFiles.Locked, String>() }
    DisposableEffect(Unit) { onDispose { job?.cancel(); KestrelApp.scope.launch(Dispatchers.IO) { AddFiles.discard() } } }

    fun tell(next: AddFiles.Progress) { KestrelApp.scope.launch(Dispatchers.Main) { if (working) progress = next } }

    /** Looks at what was picked; `more` adds to the list there is (an archive opened with its password). */
    fun look(files: List<android.net.Uri>, folder: android.net.Uri?, passwords: Map<android.net.Uri, String> = emptyMap(), more: Boolean = false) {
        if (working || files.isEmpty() && folder == null) return
        working = true
        progress = null
        message = "Looking at ${if (folder != null) "the folder" else if (files.size == 1) "the file" else "${files.size} files"}…"
        if (!more) { chosen.clear(); consoles.clear(); titles.clear(); copies.clear(); review = null }
        job = KestrelApp.scope.launch {
            if (!more) withContext(Dispatchers.IO) { AddFiles.discard() }
            val result = try { AddFiles.scan(files, folder, passwords, ::tell) }
                catch (cancelled: CancellationException) { working = false; progress = null; message = "Stopped. Nothing was added."; throw cancelled }
                catch (_: Exception) { null }
            working = false
            progress = null
            job = null
            result?.games?.forEach { item -> item.game?.let { consoles[item] = it.system } }
            result?.items?.forEach { item -> item.sure?.let { chosen[item] = it } }
            val all = if (more) review?.let { mine -> result?.let { mine + it } ?: mine } else result
            review = all
            result?.games?.let { leaveOut(it, all?.games.orEmpty()) }
            message = when {
                all == null -> "Those files couldn't be read."
                all.done.isEmpty() && all.games.isEmpty() && all.items.isEmpty() && all.left.isEmpty() && all.locked.isEmpty() -> "There's nothing in there Kestrel Lab can use."
                all.games.isNotEmpty() && copies.size == all.games.size && all.items.isEmpty() ->
                    (all.done + if (copies.size == 1) "That game is already in your library." else "Those games are already in your library.").joinToString(" ")
                all.games.isNotEmpty() || all.items.isNotEmpty() -> (all.done + "Check the list below, then add.").joinToString(" ")
                else -> all.done.joinToString(" ")
            }
        }
    }
    val files = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { look(it, null) }
    val folder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { it?.let { tree -> look(emptyList(), tree) } }
    LaunchedEffect(Unit) {
        AddFiles.pending?.let { picked -> AddFiles.pending = null; look(picked, null) }
        if (AddFiles.pickOnOpen) { AddFiles.pickOnOpen = false; runCatching { files.launch(arrayOf("*/*")) }.onFailure { App.notice = "This device has no file picker." } }
    }
    fun putInPlace() {
        val now = review ?: return
        val games = consoles.toMap()
        val what = chosen.toMap()
        val names = titles.toMap()
        working = true
        KestrelApp.scope.launch {
            message = try {
                AddFiles.commit(now, games, what, { words -> KestrelApp.scope.launch(Dispatchers.Main) { message = words } }, names).also { Share.sync() }
            } catch (cancelled: CancellationException) { throw cancelled } catch (_: Exception) { "Not everything could be put in place. There may not be enough space." }
            review = null
            chosen.clear()
            consoles.clear()
            titles.clear()
            copies.clear()
            working = false
        }
    }

    SettingsPage("Add files") {
        Card("Anything", "Games, your consoles' system files, manuals, saves from other emulators, save states and texture packs, in any mix: as they are, " +
            "in zips, or in 7z, tar, gzip, xz or bzip2 archives, with a password or not. System files and manuals go in at once. The games found are listed with " +
            "their console, and saves, states and texture packs with the game each is for, so you can check them before anything is added. " +
            "What is unpacked from an archive is kept in Kestrel Lab's Games folder, under Unpacked. RAR files can't be opened.") {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    LinkRow("Choose files") { if (!working) runCatching { files.launch(arrayOf("*/*")) }.onFailure { App.notice = "This device has no file picker." } }
                    LinkRow("Choose a folder", "A texture pack's folder, or a folder of games") { if (!working) runCatching { folder.launch(null) }.onFailure { App.notice = "This device has no file picker." } }
                }
                if (working) CircularProgressIndicator(Modifier.size(20.dp), color = colours.v, strokeWidth = 2.5.dp)
            }
            val now = progress
            if (working && now != null) {
                Txt(now.words, 14f, weight = 600, colour = colours.v, modifier = Modifier.padding(top = 8.dp))
                val part = now.part
                if (part != null) LinearProgressIndicator({ part }, Modifier.fillMaxWidth().padding(vertical = 6.dp), color = colours.v)
                else LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical = 6.dp), color = colours.v)
                job?.let { running -> LinkRow("Stop", "Nothing is added; what was unpacked so far is cleared away") { running.cancel() } }
            } else if (message.isNotEmpty()) Txt(message, 14f, weight = 600, colour = colours.v, modifier = Modifier.padding(vertical = 8.dp))
        }

        val locked = review?.locked.orEmpty()
        if (locked.isNotEmpty()) Card("Needs a password", "The password is used only to open the archive here, and isn't kept.") {
            locked.forEach { archive ->
                Column(Modifier.padding(vertical = 6.dp), Arrangement.spacedBy(6.dp)) {
                    Txt(archive.name, 15f, weight = 600)
                    if (archive.wrong) Txt("That password didn't open it. Try again.", 13f, weight = 600, colour = colours.rose)
                    fun open() {
                        val typed = passwords[archive].orEmpty()
                        if (typed.isEmpty() || working) return
                        review = review?.without(archive, skipped = false)
                        passwords.remove(archive)
                        look(listOf(archive.uri), null, mapOf(archive.uri to typed), more = true)
                    }
                    OutlinedTextField(passwords[archive].orEmpty(), { passwords[archive] = it }, Modifier.fillMaxWidth(), singleLine = true,
                        label = { Txt("Password", 13f, weight = 600) }, visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Go),
                        keyboardActions = KeyboardActions(onGo = { open() }), textStyle = TextStyle(fontFamily = Rounded, fontSize = 16.sp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Pill("Open") { open() }
                        Pill("Skip") { review = review?.without(archive, skipped = true); passwords.remove(archive) }
                    }
                }
            }
        }

        val games = review?.games.orEmpty()
        if (games.isNotEmpty()) {
            Card("Games found", "Tap one to change its name or console, or to leave it out. Nothing is added until you press Add.") {
                games.forEach { item ->
                    val console = consoles[item]
                    val found = item.game?.title ?: com.samgoldsteinm.kestrellab.library.Library.titleOf(item.name.substringAfterLast(" › ").substringAfterLast('/'))
                    val title = titles[item] ?: found
                    val same = copies[item]?.takeIf { console == null }
                    val detail = when {
                        same != null -> "${item.name}. ${same.first.label}. " + (if (com.samgoldsteinm.kestrellab.library.Library.game(same.second.id) != null) "Already in your library" else "Already in this list") +
                            (if (same.second.title.equals(title, ignoreCase = true)) "" else " as ${same.second.title}") + ", so left out"
                        console == null && item.game == null -> "${item.name}. Not added: choose its console"
                        console == null -> "${item.name}. Left out"
                        item.guessed -> "${item.name}. ${console.label}, a guess from the file: check it"
                        else -> "${item.name}. ${console.label}"
                    }
                    ReviewRow(item, title, console, detail) { choosingGame = if (choosingGame === item) null else item }
                    if (choosingGame === item) Column(Modifier.fillMaxWidth().padding(start = 16.dp)) {
                        ChoiceRow("Change its name…", if (titles[item] != null) "Found as $found" else "", false) { naming = item }
                        // The very same file can't be in the library twice; another copy or version can, when the player says so.
                        if (same != null && same.second.id != item.game?.id) ChoiceRow("Add it anyway", "As another copy of ${same.second.title}", false) { consoles[item] = same.first; copies.remove(item); choosingGame = null }
                        ChoiceRow("Don't add it", "", console == null) { consoles.remove(item); choosingGame = null }
                        item.consoles.forEach { system ->
                            ChoiceRow(system.label, "", console == system) {
                                if (console != system && same?.first != system) { consoles[item] = system; copies.remove(item); leaveOut(listOf(item), games) }
                                choosingGame = null
                            }
                        }
                    }
                }
            }
        }
        val items = review?.items.orEmpty()
        if (items.isNotEmpty()) {
            Card("Saves, states and texture packs", "Tap one to say which game it is for.") {
                items.forEach { item ->
                    val game = chosen[item]
                    val label = when (item.kind) { FileSort.Kind.TexturePack -> item.what; FileSort.Kind.State -> "Save state"; else -> item.what }
                    LinkRow(item.name, "$label. " + if (game == null) "Not added: no game chosen" else "For ${game.title}, ${game.system.label}") { choosing = if (choosing === item) null else item }
                    if (choosing === item) Column(Modifier.fillMaxWidth().padding(start = 16.dp)) {
                        ChoiceRow("Don't add it", "", game == null) { chosen.remove(item); choosing = null }
                        // A pack can be for a game found in this list, not added yet.
                        val coming = if (item.kind == FileSort.Kind.TexturePack) games.mapNotNull { found -> found.game?.takeIf { consoles[found] != null && it !in item.likely } } else emptyList()
                        (item.likely + coming).take(12).forEach { other ->
                            ChoiceRow(other.title, other.system.label, game?.id == other.id) { chosen[item] = other; choosing = null }
                        }
                    }
                }
            }
        }
        val count = consoles.size + chosen.size
        if (count > 0 && !working) {
            val words = listOfNotNull(
                consoles.size.takeIf { it > 0 }?.let { "Add $it ${if (it == 1) "game" else "games"}" },
                chosen.size.takeIf { it > 0 }?.let { (if (consoles.isEmpty()) "Put " else "put ") + "$it in place" }).joinToString(" and ")
            BrandButton(words, Modifier.fillMaxWidth()) { putInPlace() }
        }
        val left = review?.left.orEmpty()
        if (left.isNotEmpty()) Card("Left out", "These can't be used, or weren't chosen.") {
            left.take(40).forEach { (name, reason) ->
                Column(Modifier.padding(vertical = 6.dp)) {
                    Txt(name, 15f, weight = 600)
                    Txt(reason, 13f, weight = 500, colour = Wafer.copy(alpha = 0.7f))
                }
            }
            if (left.size > 40) Txt("And ${left.size - 40} more.", 13f, weight = 500, colour = Wafer.copy(alpha = 0.7f))
        }
    }
    naming?.let { item ->
        var name by remember(item) { mutableStateOf(titles[item] ?: item.game?.title ?: com.samgoldsteinm.kestrellab.library.Library.titleOf(item.name.substringAfterLast(" › ").substringAfterLast('/'))) }
        androidx.compose.material3.AlertDialog({ naming = null }, {
            androidx.compose.material3.TextButton({
                if (name.isNotBlank()) titles[item] = name.trim()
                naming = null
            }) { Txt("Use this name", 15f, colour = colours.v) }
        }, dismissButton = {
            androidx.compose.foundation.layout.Row {
                if (titles[item] != null) androidx.compose.material3.TextButton({ titles.remove(item); naming = null }) { Txt("Use the name found", 15f) }
                androidx.compose.material3.TextButton({ naming = null }) { Txt("Cancel", 15f) }
            }
        }, title = { Txt("Name this game", 20f, weight = 800) }, text = {
            Column {
                OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), singleLine = true, textStyle = TextStyle(fontFamily = Rounded, fontSize = 16.sp))
                Txt("The name it has in the library. Its file isn't renamed.", 12f, weight = 500, colour = Wafer.copy(alpha = 0.6f), modifier = Modifier.padding(top = 8.dp))
            }
        })
    }
}

/** A game in the list before adding: its cover (or its console's colours until it has one), its name and what was found. */
@Composable
private fun ReviewRow(item: AddFiles.GameItem, title: String, console: GameSystem?, detail: String, action: () -> Unit) {
    val system = console ?: item.game?.system ?: item.consoles.firstOrNull() ?: GameSystem.Nes
    val shown = remember(item, system) {
        item.game?.copy(system = system) ?: Game("review:${item.name}", title, system, "", fileName = item.name.substringAfterLast('/'))
    }
    // A recognised game's cover is looked for as it would be on its page: it stays with the game once added.
    androidx.compose.runtime.LaunchedEffect(shown.id) { if (item.game?.known != null) com.samgoldsteinm.kestrellab.Prefs.coverStyle.kind?.let { com.samgoldsteinm.kestrellab.library.Art.fetch(shown, it) } }
    Row(Modifier.fillMaxWidth().tap(12.dp, lift = 1.01f, action = action).padding(vertical = 8.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        GameArt(shown, Modifier.width(44.dp).aspectRatio(system.boxAspect.coerceIn(0.6f, 1.6f)).clip(androidx.compose.foundation.shape.RoundedCornerShape(6.dp)),
            pixels = 200, mixed = false, star = false)
        Column(Modifier.weight(1f)) {
            Txt(title, 15f, weight = 600)
            if (detail.isNotEmpty()) Txt(detail, 12f, weight = 500, colour = Wafer.copy(alpha = 0.6f))
        }
        androidx.compose.material3.Icon(androidx.compose.material.icons.Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, Modifier.size(20.dp),
            androidx.compose.ui.graphics.Color.White.copy(alpha = 0.5f))
    }
}
