package com.samgoldsteinm.kestrellab.ui

import android.net.Uri
import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.FileDownload
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.samgoldsteinm.kestrellab.App
import com.samgoldsteinm.kestrellab.KestrelApp
import com.samgoldsteinm.kestrellab.emulation.GameSettings
import com.samgoldsteinm.kestrellab.emulation.PackPlan
import com.samgoldsteinm.kestrellab.emulation.TexturePacks
import com.samgoldsteinm.kestrellab.library.Game
import com.samgoldsteinm.kestrellab.library.GameSystem
import com.samgoldsteinm.kestrellab.library.SaveImport
import com.samgoldsteinm.kestrellab.library.SaveProblem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** A game's own save-file import: [pick] opens the picker; [take] is for files picked elsewhere (a save given to the state import). */
class SaveFileImport(val pick: () -> Unit, val take: (List<Uri>, String) -> Unit, val working: Boolean)

/**
 * In-game saves for this one game, from other emulators or devices, through the same import as Settings › Import saves:
 * what was found is shown, and put in place when the player says so. Shows its own question.
 */
@Composable
fun rememberSaveFileImport(game: Game): SaveFileImport {
    var working by remember { mutableStateOf(false) }
    var asking by remember { mutableStateOf<Triple<List<SaveImport.Found>, List<Pair<String, String>>, String>?>(null) }
    fun take(uris: List<Uri>, note: String) {
        if (working || uris.isEmpty()) return
        working = true
        KestrelApp.scope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { SaveImport.scanFor(uris, game) }.getOrNull() }
            working = false
            when {
                result == null -> App.notice = note + "That file couldn't be read."
                result.first.isEmpty() -> App.notice = note + (result.second.firstOrNull()?.second ?: "There's no save for ${game.system.label} in that.")
                else -> asking = Triple(result.first, result.second, note)
            }
        }
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { take(it, "") }
    asking?.let { (found, left, note) ->
        val replaces = found.any { SaveImport.replaces(it, game) }
        val text = note + found.joinToString(" ") { "${it.name}: ${it.kind.what}." } +
            (if (replaces) " It replaces ${game.title}'s save; what is there now is backed up first, under Settings › Data › Save backup." else "") +
            (if (left.isEmpty()) "" else " Left out: " + left.joinToString(" ") { "${it.first}: ${it.second}" }) +
            " The game reads it when it starts, so Play starts it from the beginning, not from where you left it."
        Ask(if (found.size == 1) "Import this save?" else "Import ${found.size} saves?", text, "Import", { asking = null; KestrelApp.scope.launch(Dispatchers.IO) { SaveImport.discard() } }) {
            asking = null
            working = true
            KestrelApp.scope.launch {
                App.notice = try {
                    val done = SaveImport.commit(found.associateWith { game })
                    "Imported ${if (done.count == 1) "the save" else "${done.count} saves"} for ${game.title}. Play starts the game, which reads it." + done.problems.joinToString("") { " $it" }
                } catch (cancelled: CancellationException) { throw cancelled }
                catch (problem: SaveProblem) { problem.message!! }
                catch (_: Exception) { "Not every save could be put in place. What was there before is in Save backup." }
                working = false
            }
        }
    }
    return SaveFileImport({ runCatching { picker.launch(arrayOf("*/*")) }.onFailure { App.notice = "This device has no file picker." } }, ::take, working)
}

/** The card in Saves beside "Import a save state": the game's own save, the one that keeps what it unlocked. */
@Composable
fun SaveFileTile(importer: SaveFileImport) {
    GlassTile(Icons.Outlined.FileDownload, "Import a save file", Modifier.fillMaxWidth(),
        if (importer.working) "Looking at it…" else "From another emulator or device: .gci, .sav, .srm, memory cards") { importer.pick() }
}

/**
 * GameCube, Wii, PSP, 3DS, Nintendo 64 and PS2 games: the game's HD texture pack. Whether one is there (its folder, how many
 * files, how big), adding one from a zip or a folder, turning it on or off for this game, and taking it away.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TexturePackCard(game: Game) {
    val context = LocalContext.current
    var changed by remember { mutableIntStateOf(0) }
    var adding by remember { mutableStateOf<String?>(null) }
    var removing by remember { mutableStateOf(false) }
    val id by produceState<String?>(null, game.id, changed) { value = withContext(Dispatchers.IO) { TexturePacks.gameId(game) } }
    val pack by produceState<TexturePacks.Installed?>(null, game.id, changed, id) { value = withContext(Dispatchers.IO) { TexturePacks.installed(game, id) } }
    val on = GameSettings[game].hdTextures
    fun add(source: TexturePacks.Source) {
        if (adding != null) return
        adding = "Adding…"
        KestrelApp.scope.launch {
            App.notice = try {
                val known = withContext(Dispatchers.IO) { TexturePacks.gameId(game) }
                val added = withContext(Dispatchers.IO) {
                    TexturePacks.install(game, source, known) { count -> KestrelApp.scope.launch(Dispatchers.Main) { adding = "Adding… ${"%,d".format(count)} files" } }
                }
                if (!GameSettings[game].hdTextures) GameSettings.change(game) { copy(hdTextures = true) }
                "Added ${"%,d".format(added.files)} textures (${Formatter.formatShortFileSize(context, added.bytes)}) under ${added.id}. They load the next time ${game.title} starts." +
                    if (added.left > 0) " ${"%,d".format(added.left)} other ${if (added.left == 1) "file was" else "files were"} left out: the emulator doesn't use ${if (added.left == 1) "it" else "them"}." else ""
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (problem: PackPlan.Problem) { problem.message }
            catch (_: Exception) { "The pack couldn't be copied. There may not be enough space, or a file couldn't be read." }
            adding = null
            changed++
        }
    }
    val zip = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let { picked ->
            val name = runCatching {
                context.contentResolver.query(picked, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
            }.getOrNull().orEmpty()
            // A zip is read as it is; a 7z or other archive is unpacked first.
            add(if (name.isEmpty() || name.endsWith(".zip", true)) TexturePacks.Zip(picked) else TexturePacks.Archive(picked, name))
        }
    }
    val folder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri -> uri?.let { add(TexturePacks.Tree(it)) } }
    val dolphin = game.system == GameSystem.GameCube || game.system == GameSystem.Wii

    Txt("Texture pack", 18f, weight = 800, modifier = Modifier.padding(top = 4.dp))
    Column(Modifier.fillMaxWidth().glass(16.dp, 0.22f).padding(horizontal = 14.dp, vertical = 10.dp), Arrangement.spacedBy(8.dp)) {
        val installed = pack
        Txt(when {
            adding != null -> adding!!
            installed != null -> "Installed in ${installed.folders.joinToString(", ")}: ${"%,d".format(installed.files)} ${if (installed.files == 1) "file" else "files"}, " +
                Formatter.formatShortFileSize(context, installed.bytes) + "."
            id != null -> "None yet. This game's ID is $id: a pack for it is named that way."
            else -> "None yet."
        }, 15f, weight = 600)
        Txt(when {
            dolphin -> "Packs made for Dolphin: pictures named tex1_….png or .dds. Pick the pack's zip, 7z or folder; Kestrel Lab puts it under the game's ID and leaves out other files."
            game.system == GameSystem.N64 -> "Packs made for GLideN64: a folder of PNGs. Pick its zip, 7z or folder; it goes under the name inside the game file."
            game.system == GameSystem.Ps2 -> "Packs made for PCSX2: a folder named with the game's serial, with its pictures in replacements. Pick its zip, 7z or folder; " +
                "Kestrel Lab puts it under the serial and leaves out dumps and other files. ARMSX2 only."
            else -> "Pick the pack's zip, 7z or folder; Kestrel Lab puts it under the game's ID and leaves out other files."
        } + if (id == null && installed == null) " This game's file doesn't say its ID, so the pack's folder has to be named with it." else "", 12f, weight = 500, colour = Color.White.copy(alpha = 0.6f))
        if (installed != null) SwitchRow("HD textures", "Used the next time this game starts. Big packs need a lot of memory.", on) { GameSettings.change(game) { copy(hdTextures = it) } }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Pill(if (installed == null) "Add a zip or 7z" else "Replace from a zip or 7z") {
                if (adding == null) runCatching { zip.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/x-7z-compressed", "application/x-tar",
                    "application/gzip", "application/x-xz", "application/x-bzip2", "application/octet-stream")) }.onFailure { App.notice = "This device has no file picker." }
            }
            Pill(if (installed == null) "Add a folder" else "Replace from a folder") {
                if (adding == null) runCatching { folder.launch(null) }.onFailure { App.notice = "This device has no file picker." }
            }
            if (installed != null && adding == null) Pill("Remove") { removing = true }
        }
    }
    if (removing) pack?.let { installed ->
        Ask("Remove the texture pack?", "${installed.folders.joinToString(", ")} (${"%,d".format(installed.files)} files) is deleted from Kestrel Lab. The zip or folder you added it from stays.",
            "Remove", { removing = false }) {
            removing = false
            KestrelApp.scope.launch {
                withContext(Dispatchers.IO) { TexturePacks.remove(game, id) }
                if (GameSettings[game].hdTextures) GameSettings.change(game) { copy(hdTextures = false) }
                changed++
                App.notice = "Texture pack removed."
            }
        }
    }
}
