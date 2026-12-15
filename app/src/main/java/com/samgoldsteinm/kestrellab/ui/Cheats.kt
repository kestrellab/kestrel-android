package com.samgoldsteinm.kestrellab.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.samgoldsteinm.kestrellab.App
import com.samgoldsteinm.kestrellab.emulation.Cheat
import com.samgoldsteinm.kestrellab.emulation.CheatCatalog
import com.samgoldsteinm.kestrellab.emulation.CheatCodes
import com.samgoldsteinm.kestrellab.emulation.CheatWay
import com.samgoldsteinm.kestrellab.emulation.Cheats
import com.samgoldsteinm.kestrellab.emulation.FreezeWatch
import com.samgoldsteinm.kestrellab.emulation.Session
import com.samgoldsteinm.kestrellab.library.Game
import com.samgoldsteinm.kestrellab.library.GameSystem
import com.samgoldsteinm.kestrellab.library.Library
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** A game's cheats, from its page: they go in when it next starts. */
@Composable
fun CheatsScreen(id: String) {
    val game = Library.game(id) ?: return
    SettingsPage("Cheats") { CheatsContent(game, inGame = false) }
}

/** The Cheats entry's picture, on the game's page and in the pause menu. */
val CheatsIcon get() = Icons.Rounded.AutoFixHigh

/** Whether the game's page and the pause menu offer Cheats. */
fun cheatsOffered(system: GameSystem) = CheatCodes.way(system) != null

/** What the game page's Cheats tile says under its name. */
fun cheatsSummary(id: String): String {
    val on = Cheats.saved(id).count { it.enabled }
    return if (on > 0) (if (on == 1) "1 cheat on" else "$on cheats on") else "Type in codes, or find them online"
}

/**
 * The list with a switch for each, typing in a code, a file of codes, and the community lists. The same on the game's
 * page and in the pause menu, where a change goes in at once.
 */
@Composable
fun ColumnScope.CheatsContent(game: Game, inGame: Boolean) {
    val system = game.system
    val way = CheatCodes.way(system)
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val cheats = remember(game.id, Cheats.changed) { Cheats.saved(game.id) }
    var message by remember { mutableStateOf("") }
    var editing by remember { mutableStateOf<Cheat?>(null) }
    var name by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    val style = TextStyle(fontFamily = Rounded, fontSize = 16.sp)
    val room = inGame && Session.online != null

    if (way == null) {
        Txt("${system.label} games can't use cheats here: the emulator takes no codes, and doesn't share the console's memory.", 14f,
            weight = 500, colour = Wafer.copy(alpha = 0.75f))
        return
    }

    fun merge(found: List<Cheat>) {
        // The Dreamcast's and 3DS's lists can give the same writes under several names.
        fun key(cheat: Cheat) = if (system == GameSystem.Dreamcast || system == GameSystem.N3ds) cheat.code + "\n" + cheat.name else cheat.code
        val known = cheats.map(::key).toMutableSet()
        val added = found.filter { known.add(key(it)) }
        if (added.isNotEmpty()) Cheats.save(game, cheats + added)
        message = when {
            found.isEmpty() -> if (system == GameSystem.Dreamcast) "No codes this emulator can take: only constant memory writes are, not conditional ones."
                else "No codes this emulator can take were found."
            added.isEmpty() -> "Those cheats are in your list already."
            else -> "Added ${added.size} " + (if (added.size == 1) "cheat" else "cheats") + ". Turn on the ones you want to use."
        }
    }

    fun toggle(cheat: Cheat) {
        val next = cheats.map { if (it.id == cheat.id) it.copy(enabled = !it.enabled) else it }
        if (!cheat.enabled && CheatCodes.tooMany(system, next.filter { it.enabled })) {
            message = "Turn off another cheat before turning on more."
            return
        }
        Cheats.save(game, next)
    }

    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val text = withContext(Dispatchers.IO) {
                runCatching { context.contentResolver.openInputStream(uri)?.use { input ->
                    // Lists of codes are small: anything far larger is not one.
                    val bytes = input.readBytes()
                    if (bytes.size > 2_000_000) null else String(bytes)
                } }.getOrNull()
            }
            if (text == null) message = "That file couldn't be read." else merge(CheatCodes.parse(text, system))
        }
    }

    when {
        room -> Txt("Cheats are off in online rooms, so everyone's game goes the same way. Yours come back when you play alone.", 14f,
            weight = 600, colour = colours.v)
        inGame && Cheats.memoryMissing && way == CheatWay.Memory ->
            Txt("This game's emulator doesn't share the console's memory, so these cheats can't work in it.", 14f, weight = 600, colour = colours.rose)
        !inGame -> Txt("Cheats you turn on go in when the game starts, and at once when you change them from the pause menu. They stay off in online rooms.",
            12f, weight = 500, colour = Wafer.copy(alpha = 0.6f))
    }

    Card(game.title) {
        if (cheats.isEmpty()) Txt("No cheats yet. Type one in below, or find some online.", 14f, weight = 500, colour = Wafer.copy(alpha = 0.6f),
            modifier = Modifier.padding(vertical = 10.dp))
        cheats.forEach { cheat ->
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                Row(Modifier.weight(1f).tap(12.dp, lift = 1.01f, enabled = !room) { toggle(cheat) }.padding(vertical = 6.dp), Arrangement.spacedBy(12.dp),
                    Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Txt(cheat.shownName, 15f, weight = 600)
                        Txt(cheat.code.replace("+", "  ").replace("\n", "  "), 11f, weight = 500, colour = Wafer.copy(alpha = 0.5f), lines = 2)
                    }
                    KestrelSwitch(cheat.enabled)
                }
                Pill("Edit") {
                    editing = cheat
                    name = cheat.shownName
                    code = cheat.code.replace("+", "\n")
                }
            }
        }
        LinkRow("Add from a file", when (way) {
            CheatWay.Gateway -> "A Gateway .txt"
            CheatWay.Dolphin -> "A .cht file or a Dolphin game .ini"
            CheatWay.Psp -> "A .cht file or a CWCheat .ini"
            else -> "A .cht file"
        }) { runCatching { pick.launch(arrayOf("*/*")) }.onFailure { App.notice = "This device has no file picker." } }
    }

    Card(if (editing == null) "Type in a code" else "Change this cheat", CheatCodes.help(system)) {
        OutlinedTextField(name, { name = it.take(80) }, Modifier.fillMaxWidth().padding(top = 6.dp), singleLine = true, textStyle = style,
            label = { Txt("Name", 13f, weight = 500) })
        OutlinedTextField(code, { code = it.take(4000) }, Modifier.fillMaxWidth().padding(vertical = 6.dp), textStyle = style, minLines = 2, maxLines = 8,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, autoCorrectEnabled = false),
            label = { Txt("Code", 13f, weight = 500) })
        Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), Arrangement.spacedBy(8.dp)) {
            val changing = editing
            Pill(if (changing == null) "Add code" else "Save changes") {
                val valid = CheatCodes.canonical(system, code)
                when {
                    code.isBlank() -> message = "Type in the code first."
                    valid == null -> message = "That code isn't one this console's emulator takes. Check it against the formats above."
                    changing == null -> {
                        merge(listOf(Cheat(name.trim().ifEmpty { "Cheat ${cheats.size + 1}" }, valid)))
                        name = ""; code = ""
                    }
                    else -> {
                        Cheats.save(game, cheats.map { if (it.id == changing.id) it.copy(name = name.trim().ifEmpty { it.name }, code = valid) else it })
                        editing = null; name = ""; code = ""
                        message = "Changed."
                    }
                }
            }
            if (changing != null) {
                Pill("Delete") {
                    Cheats.save(game, cheats.filter { it.id != changing.id })
                    editing = null; name = ""; code = ""
                    message = "Deleted."
                }
                Pill("Cancel") { editing = null; name = ""; code = "" }
            }
        }
    }

    if (message.isNotEmpty()) Txt(message, 14f, weight = 600, colour = colours.v)

    OnlineCheats(game, inGame, ::merge) { message = it }
}

/** Codes from the community lists, looked for only when the player asks. */
@Composable
private fun OnlineCheats(game: Game, inGame: Boolean, merge: (List<Cheat>) -> Unit, say: (String) -> Unit) {
    val system = game.system
    val way = CheatCodes.way(system)
    val directory = CheatCodes.directory(system)
    val direct = way == CheatWay.Dolphin || way == CheatWay.Gateway
    if (directory == null && !direct) return
    val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf(CheatCodes.query(game.title)) }
    var files by remember { mutableStateOf<List<String>?>(null) }
    var catalog by remember { mutableStateOf(emptyList<String>()) }
    var shown by remember { mutableIntStateOf(40) }
    var working by remember { mutableStateOf(false) }
    var identified by remember { mutableStateOf<String?>(null) }

    fun busy(work: suspend () -> Unit) {
        if (working) return
        working = true
        scope.launch {
            try { work() } catch (problem: Exception) { say(problem.message ?: "The cheat list couldn't be reached.") }
            working = false
        }
    }

    fun find() = busy {
        if (direct) {
            val id = if (inGame) Cheats.playingId(game) else null
            if (id == null) {
                say(if (inGame) "This game has no ID for the online list. You can still type codes in."
                    else "Start the game, then open Cheats from the pause menu to look up its codes. You can type codes in here.")
                return@busy
            }
            identified = id
            val found = if (way == CheatWay.Gateway) CheatCatalog.sharkive(id)
                else CheatCatalog.dolphin(id.substringBefore(' '), id.substringAfter(' ', "0"))
            if (found.isEmpty()) say(if (way == CheatWay.Gateway) "The list has no codes this emulator can take for this title." else "The list has no direct writes for this disc and revision.")
            else merge(found)
            return@busy
        }
        catalog = CheatCatalog.names(directory!!)
        files = CheatCodes.matches(catalog, query)
        shown = 40
        say(if (files.isNullOrEmpty()) "No file matches. Try a shorter title." else "Choose the file for your game's region and version.")
    }

    Card("Online cheats", when (way) {
        CheatWay.Dolphin -> "From Dolphin's own game settings. Only plain memory writes are used."
        CheatWay.Gateway -> "From Sharkive, a community collection of 3DS codes."
        else -> "From the libretro cheat database (CC BY-SA 4.0). Asking sends GitHub the console's name; the list of files is kept for a day."
    }) {
        if (!direct) OutlinedTextField(query, { query = it.take(80); if (catalog.isNotEmpty()) { files = CheatCodes.matches(catalog, query); shown = 40 } },
            Modifier.fillMaxWidth().padding(top = 6.dp), singleLine = true, textStyle = TextStyle(fontFamily = Rounded, fontSize = 16.sp),
            label = { Txt("Game title", 13f, weight = 500) })
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) { LinkRow(if (working) "Looking…" else "Find cheats for this game", identified?.let { "Looked up as $it" } ?: "") { find() } }
            if (working) CircularProgressIndicator(Modifier.size(20.dp), color = colours.v, strokeWidth = 2.5.dp)
        }
        files?.take(shown)?.forEach { file ->
            LinkRow(file.substringAfterLast('/').removeSuffix(".cht")) {
                busy { merge(CheatCatalog.cheats(directory!!, file, system)) }
            }
        }
        files?.let { if (it.size > shown) LinkRow("Show more matching files", "${it.size - shown} more") { shown += 40 } }
        Row(Modifier.padding(vertical = 8.dp), Arrangement.spacedBy(8.dp), Alignment.Top) {
            Icon(Icons.Rounded.WarningAmber, null, Modifier.size(18.dp), colours.rose)
            Txt("These codes come from community lists. Some, especially Game Genie codes that change the game's program, can freeze a game. " +
                "If a game freezes, turn its cheats off one at a time to find the one causing it.", 12f, weight = 500, colour = Wafer.copy(alpha = 0.65f))
        }
    }
}

/** On the game's page: the game froze with cheats on last time; turn them off? */
@Composable
fun FreezeHint(game: Game) {
    val incident = remember(game.id, FreezeWatch.noted) { FreezeWatch.pending(game.id) } ?: return
    Column(Modifier.fillMaxWidth().glass(18.dp, 0.22f).padding(14.dp), Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(Icons.Rounded.WarningAmber, null, Modifier.size(20.dp), colours.rose)
            Txt(incident.title, 16f, weight = 800)
        }
        Txt(incident.message, 13f, weight = 500, colour = Wafer.copy(alpha = 0.75f))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Pill("Turn them off") { FreezeWatch.answered(game, turnOff = true); App.notice = "Those cheats are off." }
            Pill("Keep them on") { FreezeWatch.answered(game, turnOff = false) }
        }
    }
}
