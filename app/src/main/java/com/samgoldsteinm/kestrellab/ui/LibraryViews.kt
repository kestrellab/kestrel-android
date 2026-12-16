package com.samgoldsteinm.kestrellab.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.samgoldsteinm.kestrellab.App
import com.samgoldsteinm.kestrellab.library.Collections
import com.samgoldsteinm.kestrellab.library.Game
import com.samgoldsteinm.kestrellab.library.GameSystem
import com.samgoldsteinm.kestrellab.library.Library
import com.samgoldsteinm.kestrellab.library.LibraryFilter
import com.samgoldsteinm.kestrellab.library.SystemSearch
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** A collection being named: a new one, with these games in it, or one renamed. */
data class Naming(val rename: String? = null, val games: List<String> = emptyList())

/**
 * What the library asks over any screen: which console a game is for, its details, a collection's name. Shown by
 * [LibraryOverlays] at the top of the app, so they stay when the menu that opened them closes.
 */
object LibraryDialogs {
    /** The game whose console is being chosen. */
    var picking by mutableStateOf<String?>(null)
    /** What the picker's search starts with (the self-test's pictures). */
    var query by mutableStateOf("")
    /** The game whose year, genre and players are being edited. */
    var details by mutableStateOf<String?>(null)
    var naming by mutableStateOf<Naming?>(null)
}

@Composable
fun LibraryOverlays() {
    LibraryDialogs.picking?.let(Library::game)?.let { game ->
        SystemPicker(game.system, SystemSearch.suggested(game.system, game.fileName, game.looksLike?.let(GameSystem::of)), LibraryDialogs.query,
            close = { LibraryDialogs.picking = null; LibraryDialogs.query = "" }) { system ->
            if (system != game.system) {
                Library.changeSystem(game.id, system)
                App.notice = "${game.title} is now a ${system.label} game."
            } else Library.keepSystem(game.id)
        }
    }
    LibraryDialogs.details?.let(Library::game)?.let { game -> DetailsDialog(game) { LibraryDialogs.details = null } }
    LibraryDialogs.naming?.let { naming -> CollectionNameDialog(naming) { LibraryDialogs.naming = null } }
}

// ---- Choose a system -------------------------------------------------------------------------------------------------

private class PickerRow(val key: String, val heading: String? = null, val system: GameSystem? = null)

/**
 * Choosing a game's console: a search (by name, other names and maker), the consoles suggested for its file, then every
 * console A to Z with an index down the side. By touch and by controller: the d-pad moves, A picks, B closes, L1 and R1
 * jump a letter. As the iPhone's "Choose a system".
 */
@Composable
fun SystemPicker(current: GameSystem, suggested: List<GameSystem>, initial: String = "", close: () -> Unit, pick: (GameSystem) -> Unit) {
    var query by remember { mutableStateOf(initial) }
    val searching = SystemSearch.compact(query).isNotEmpty()
    val rows = remember(query, suggested) {
        buildList {
            if (searching) SystemSearch.results(query).forEach { add(PickerRow("r-${it.id}", system = it)) }
            else {
                if (suggested.isNotEmpty()) {
                    add(PickerRow("h-suggested", heading = "Suggested"))
                    suggested.forEach { add(PickerRow("s-${it.id}", system = it)) }
                }
                SystemSearch.sections.forEach { (letter, systems) ->
                    add(PickerRow("h-$letter", heading = letter))
                    systems.forEach { add(PickerRow("a-${it.id}", system = it)) }
                }
            }
        }
    }
    val headings = rows.indices.filter { rows[it].heading != null }
    val list = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val field = remember { FocusRequester() }
    val requesters = remember { HashMap<String, FocusRequester>() }
    fun requester(key: String) = requesters.getOrPut(key) { FocusRequester() }
    fun choose(system: GameSystem) { close(); pick(system) }

    /** To a heading's first console, with the controller there too. */
    fun jump(heading: Int) {
        scope.launch {
            list.scrollToItem(heading)
            delay(32)
            rows.getOrNull(heading + 1)?.let { runCatching { requester(it.key).requestFocus() } }
        }
    }

    BackHandler(onBack = close)
    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.6f)).clickable(null, null, onClick = close), Alignment.Center) {
        Column(Modifier.windowInsetsPadding(barInsets()).padding(16.dp).widthIn(max = 600.dp).fillMaxSize()
            .clickable(null, null) {}.background(colours.substrate.copy(alpha = 0.96f), RoundedCornerShape(24.dp)).glass(24.dp, lifted = false)
            .padding(top = 14.dp)) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                Txt("Choose a system", 20f, Modifier.weight(1f), weight = 800, lines = 1)
                Pill("Cancel", action = close)
            }
            Row(Modifier.padding(horizontal = 16.dp, vertical = 10.dp).fillMaxWidth().height(42.dp).glass(21.dp, 0.25f, lifted = false).padding(horizontal = 14.dp),
                Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                Icon(Icons.Rounded.Search, null, Modifier.size(19.dp), Color.White.copy(alpha = 0.7f))
                Box(Modifier.weight(1f)) {
                    if (query.isEmpty()) Txt("Search systems", 15f, weight = 600, colour = Color.White.copy(alpha = 0.5f), lines = 1)
                    BasicTextField(query, { query = it }, Modifier.fillMaxWidth().focusRequester(field), singleLine = true,
                        textStyle = TextStyle(Color.White, 15.sp, FontWeight(600), fontFamily = Rounded), cursorBrush = SolidColor(colours.v),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done, autoCorrectEnabled = false),
                        // Done picks the best match.
                        keyboardActions = KeyboardActions(onDone = { rows.firstNotNullOfOrNull { it.system }?.takeIf { searching }?.let(::choose) }))
                }
                if (query.isNotEmpty()) Icon(Icons.Rounded.Close, "Clear search", Modifier.size(18.dp).clickable { query = "" }, Color.White)
            }
            Row(Modifier.weight(1f).fillMaxWidth()) {
                LazyColumn(Modifier.weight(1f).fillMaxHeight(), list, PaddingValues(start = 8.dp, end = 8.dp, bottom = 20.dp)) {
                    if (searching && rows.isEmpty()) item(key = "none") {
                        Txt("No systems match “$query”", 15f, Modifier.fillMaxWidth().padding(top = 40.dp), weight = 600,
                            colour = Color.White.copy(alpha = 0.6f), align = androidx.compose.ui.text.style.TextAlign.Center)
                    }
                    items(rows, key = { it.key }) { row ->
                        val system = row.system
                        if (system == null) Txt(row.heading.orEmpty().uppercase(), 12f, Modifier.padding(start = 16.dp, top = 14.dp, bottom = 4.dp),
                            weight = 800, spacing = 1.2f, colour = Color.White.copy(alpha = 0.55f), lines = 1)
                        else SystemRow(system, system == current, Modifier.focusRequester(requester(row.key))) { choose(system) }
                    }
                }
                if (!searching) LetterStrip(headings.map { rows[it].heading.orEmpty() }) { jump(headings[it]) }
            }
        }
    }
    LaunchedEffect(Unit) {
        delay(120)
        // With a controller, straight to the console it is under now; by touch, to typing.
        if (App.controller) rows.firstOrNull { it.system != null }?.let { runCatching { requester(it.key).requestFocus() } }
        else runCatching { field.requestFocus() }
    }
    PadKeys { key ->
        val at = list.firstVisibleItemIndex
        when (key) {
            PadKey.Left -> { (headings.lastOrNull { it < at } ?: headings.firstOrNull())?.let(::jump); true }
            PadKey.Right -> { headings.firstOrNull { it > at }?.let(::jump); true }
            else -> false
        }
    }
}

@Composable
private fun SystemRow(system: GameSystem, chosen: Boolean, modifier: Modifier, action: () -> Unit) {
    val subtitle = SystemSearch.subtitle(system)
    Row(modifier.fillMaxWidth().tap(12.dp, lift = 1.01f, action = action).padding(horizontal = 8.dp, vertical = 7.dp),
        Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        SystemBadge(system)
        Column(Modifier.weight(1f)) {
            Txt(system.label, 15f, weight = 700, lines = 1)
            if (subtitle.isNotEmpty()) Txt(subtitle, 12f, weight = 500, colour = Color.White.copy(alpha = 0.55f), lines = 1)
        }
        if (chosen) Icon(Icons.Rounded.Check, "Now", Modifier.size(20.dp), colours.v)
    }
}

/** A console's colours with its short tag, as on its tiles. */
@Composable
fun SystemBadge(system: GameSystem) {
    Box(Modifier.size(50.dp, 30.dp).background(system.gradient, RoundedCornerShape(8.dp)).padding(horizontal = 3.dp), Alignment.Center) {
        Txt(system.tag, if (system.tag.length > 5) 8f else 10f, weight = 800, lines = 1)
    }
}

/** The letters down the side: a tap or a slide jumps to one. */
@Composable
private fun LetterStrip(letters: List<String>, jump: (Int) -> Unit) {
    var last by remember { mutableIntStateOf(-1) }
    fun at(y: Float, height: Int) = (y / height * letters.size).toInt().coerceIn(0, letters.lastIndex)
    Column(Modifier.width(26.dp).fillMaxHeight().padding(vertical = 8.dp).pointerInput(letters) {
        detectTapGestures { jump(at(it.y, size.height)) }
    }.pointerInput(letters) {
        detectVerticalDragGestures(onDragEnd = { last = -1 }) { change, _ ->
            val index = at(change.position.y, size.height)
            if (index != last) { last = index; jump(index) }
        }
    }, Arrangement.SpaceEvenly, Alignment.CenterHorizontally) {
        letters.forEach { Txt(if (it == "Suggested") "★" else it, 10f, weight = 800, colour = colours.v, lines = 1) }
    }
}

/**
 * A search field in a page's own list: it filters as it is typed in. Reached by the controller like any row (A opens the
 * keyboard); B clears it, then leaves.
 */
@Composable
fun SearchBox(query: String, hint: String, modifier: Modifier = Modifier, change: (String) -> Unit) {
    BackHandler(query.isNotEmpty()) { change("") }
    Row(modifier.fillMaxWidth().height(44.dp).glass(22.dp, 0.25f, lifted = false).padding(horizontal = 14.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        Icon(Icons.Rounded.Search, null, Modifier.size(19.dp), Color.White.copy(alpha = 0.7f))
        Box(Modifier.weight(1f)) {
            if (query.isEmpty()) Txt(hint, 15f, weight = 600, colour = Color.White.copy(alpha = 0.5f), lines = 1)
            BasicTextField(query, change, Modifier.fillMaxWidth(), singleLine = true,
                textStyle = TextStyle(Color.White, 15.sp, FontWeight(600), fontFamily = Rounded), cursorBrush = SolidColor(colours.v),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search, autoCorrectEnabled = false))
        }
        if (query.isNotEmpty()) Icon(Icons.Rounded.Close, "Clear search", Modifier.size(22.dp).tap(11.dp) { change("") }, Color.White)
    }
}

// ---- Details ---------------------------------------------------------------------------------------------------------

/** A game's release year, genre and players, by hand. Empty ones are cleared. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DetailsDialog(game: Game, close: () -> Unit) {
    var year by remember { mutableStateOf(game.year?.toString().orEmpty()) }
    var genre by remember { mutableStateOf(game.genre.orEmpty()) }
    var players by remember { mutableIntStateOf(game.players ?: 0) }
    val genres = remember(Library.data) { LibraryFilter.genres(Library.games) }
    fun save() {
        val value = year.trim().toIntOrNull()?.takeIf { it in 1950..2100 }
        Library.setFacts(game.id, value, genre, players.takeIf { it > 0 })
        close()
    }
    AlertDialog(close, { TextButton(::save) { Txt("Save", 15f, colour = colours.v) } },
        dismissButton = { TextButton(close) { Txt("Cancel", 15f) } },
        title = { Txt("Edit details", 20f, weight = 800) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(10.dp)) {
                Txt(game.title, 14f, weight = 600, colour = Wafer.copy(alpha = 0.7f), lines = 2)
                OutlinedTextField(year, { year = it.filter(Char::isDigit).take(4) }, Modifier.fillMaxWidth(), singleLine = true,
                    label = { Txt("Release year", 13f, weight = 600) }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    textStyle = TextStyle(fontFamily = Rounded, fontSize = 16.sp))
                OutlinedTextField(genre, { genre = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Txt("Genre", 13f, weight = 600) },
                    textStyle = TextStyle(fontFamily = Rounded, fontSize = 16.sp))
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Txt("Players", 15f, Modifier.weight(1f), weight = 600)
                    Pill("−") { players = (players - 1).coerceAtLeast(0) }
                    Txt(if (players == 0) "Not set" else "$players", 15f, Modifier.widthIn(min = 56.dp), weight = 700,
                        align = androidx.compose.ui.text.style.TextAlign.Center, lines = 1)
                    Pill("+") { players = (players + 1).coerceAtMost(16) }
                }
                val others = genres.filter { !it.equals(genre, ignoreCase = true) }.take(16)
                if (others.isNotEmpty()) {
                    Txt("Genres in your library", 13f, weight = 700, colour = Wafer.copy(alpha = 0.7f))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        others.forEach { Choice(it, false, height = 32.dp) { genre = it } }
                    }
                }
                Txt("Filled in from the libretro database when the game is recognised. Your changes are kept.", 12f, weight = 500,
                    colour = Wafer.copy(alpha = 0.6f))
            }
        })
}

// ---- Collections -----------------------------------------------------------------------------------------------------

@Composable
private fun CollectionNameDialog(naming: Naming, close: () -> Unit) {
    val renaming = naming.rename?.let(Collections::find)
    var name by remember { mutableStateOf(renaming?.name.orEmpty()) }
    fun done() {
        if (name.isBlank()) return
        if (renaming != null) Collections.rename(renaming.id, name)
        else if (Collections.create(name, naming.games) != null && naming.games.isNotEmpty())
            App.notice = if (naming.games.size == 1) "Added to ${name.trim()}." else "Added ${naming.games.size} games to ${name.trim()}."
        close()
    }
    AlertDialog(close, { TextButton(::done, enabled = name.isNotBlank()) { Txt(if (renaming != null) "Rename" else "Create", 15f, colour = colours.v) } },
        dismissButton = { TextButton(close) { Txt("Cancel", 15f) } },
        title = { Txt(if (renaming != null) "Rename collection" else "New collection", 20f, weight = 800) },
        text = {
            OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Txt("Name", 13f, weight = 600) },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done), keyboardActions = KeyboardActions(onDone = { done() }),
                textStyle = TextStyle(fontFamily = Rounded, fontSize = 16.sp))
        })
}

/**
 * A menu's entries for these games' collections: a tick on each one they are all in (a press puts them in or takes them
 * out), then New collection. `close` closes the menu.
 */
@Composable
fun CollectionEntries(games: List<String>, close: () -> Unit) {
    Collections.all.forEach { collection ->
        val inside = games.isNotEmpty() && games.all { it in collection.games }
        DropdownMenuItem({ Txt(collection.name, 15f, weight = 600, lines = 1) },
            { if (inside) Collections.remove(games, collection.id) else Collections.add(games, collection.id) },
            trailingIcon = { if (inside) Icon(Icons.Rounded.Check, "In it", Modifier.size(20.dp), colours.v) })
    }
    if (Collections.all.isNotEmpty()) HorizontalDivider()
    DropdownMenuItem({ Txt("New collection…", 15f, weight = 600) }, { close(); LibraryDialogs.naming = Naming(games = games) })
}

/** The collections a game is in, in words. */
fun collectionsLine(game: Game): String = Collections.of(game.id).map { it.name }.let { names ->
    when (names.size) { 0 -> "Not in any yet"; 1, 2 -> names.joinToString(" and "); else -> "${names.take(2).joinToString(", ")} and ${names.size - 2} more" }
}

/** The collections on the home screen, under the consoles: a press shows one's games, holding it renames or deletes it. */
@Composable
fun CollectionChips(chosen: String?, modifier: Modifier = Modifier, choose: (String?) -> Unit) {
    val all = Collections.all
    if (all.isEmpty()) return
    val games = remember(Library.data) { Library.games.mapTo(HashSet()) { it.id } }
    var deleting by remember { mutableStateOf<String?>(null) }
    Row(modifier.horizontalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        Txt("COLLECTIONS", 11f, weight = 900, spacing = 1.4f, colour = Color.White.copy(alpha = 0.55f), lines = 1)
        all.forEach { collection ->
            var menu by remember { mutableStateOf(false) }
            Box {
                val on = collection.id == chosen
                val base = Modifier.tap(16.dp, onLong = { menu = true }) { choose(if (on) null else collection.id) }
                Row((if (on) base.raised(16.dp, 8.dp) else base.glass(16.dp, 0.3f)).height(32.dp).padding(horizontal = 12.dp),
                    Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
                    Txt(collection.name, 13f, weight = 800, lines = 1)
                    Txt("${collection.games.count { it in games }}", 10f, colour = Color.White.copy(alpha = 0.75f), lines = 1)
                }
                androidx.compose.material3.DropdownMenu(menu, { menu = false }) {
                    DropdownMenuItem({ Txt("Rename", 15f, weight = 600) }, { menu = false; LibraryDialogs.naming = Naming(rename = collection.id) })
                    DropdownMenuItem({ Txt("Delete", 15f, weight = 600, colour = colours.rose) }, { menu = false; deleting = collection.id })
                }
            }
        }
    }
    deleting?.let(Collections::find)?.let { collection ->
        Ask("Delete ${collection.name}?", "The collection goes. Its games stay in your library.", "Delete", { deleting = null }) {
            if (chosen == collection.id) choose(null)
            Collections.delete(collection.id)
        }
    }
}


/** "This looks like a game for the Genesis": its file is in another console's list. Move it there, or keep it. */
@Composable
fun LooksLikeCard(game: Game) {
    val other = game.looksLike?.let(GameSystem::of) ?: return
    Column(Modifier.fillMaxWidth().glass(16.dp, 0.3f).padding(horizontal = 14.dp, vertical = 12.dp), Arrangement.spacedBy(8.dp)) {
        Txt("This looks like a game for the ${other.label}", 15f, weight = 700)
        Txt("Its file is in the ${other.label}'s list of games, not the ${game.system.label}'s. Move it if it doesn't start, or plays wrongly.", 12f,
            weight = 500, colour = Color.White.copy(alpha = 0.65f))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Pill("Move to ${other.label}") { Library.changeSystem(game.id, other); App.notice = "${game.title} is now a ${other.label} game." }
            Pill("Keep it here") { Library.keepSystem(game.id) }
        }
    }
}

/** One of the game page's facts that can be pressed: to add or change details. */
@Composable
fun FactButton(icon: androidx.compose.ui.graphics.vector.ImageVector, text: String, action: () -> Unit) {
    Row(Modifier.tap(13.5.dp, action = action).height(27.dp).glass(13.5.dp, 0.1f, lifted = false).padding(horizontal = 10.dp),
        Arrangement.spacedBy(5.dp), Alignment.CenterVertically) {
        Icon(icon, null, Modifier.size(14.dp), colours.v)
        Txt(text, 12f, weight = 700, colour = colours.v, lines = 1)
    }
}

/** "1 player", "Up to 4 players" */
fun playersLine(players: Int) = if (players == 1) "1 player" else "Up to $players players"

/** Year and genre, for the home screen's line of facts. */
fun yearAndGenre(game: Game): List<String> = listOfNotNull(game.year?.toString(), game.genre)

