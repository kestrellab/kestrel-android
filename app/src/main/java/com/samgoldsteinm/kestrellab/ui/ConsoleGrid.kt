package com.samgoldsteinm.kestrellab.ui

import androidx.compose.foundation.border
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.ViewAgenda
import android.text.format.Formatter
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.ViewAgenda
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.samgoldsteinm.kestrellab.App
import com.samgoldsteinm.kestrellab.Page
import com.samgoldsteinm.kestrellab.Prefs
import com.samgoldsteinm.kestrellab.emulation.Session
import com.samgoldsteinm.kestrellab.library.Game
import com.samgoldsteinm.kestrellab.library.GameSystem
import com.samgoldsteinm.kestrellab.library.Library
import com.samgoldsteinm.kestrellab.library.LibrarySort
import com.samgoldsteinm.kestrellab.library.Collections
import com.samgoldsteinm.kestrellab.library.LibraryFilter

/** What the grid remembers while other screens are over it. */
class GridState {
    var tab by mutableStateOf<String?>(null)
    var focused by mutableStateOf<String?>(null)
}

/** The controller's layout: one full-screen grid, everything reachable from the pad. It works by touch too. */
@Composable
fun ConsoleGrid(state: GridState) {
    val systems = Library.systems
    val recent = remember(Library.data) { Library.quickPlay(null, 60).filter { it.lastPlayedAt != null } }
    val tabs = buildList {
        add("all" to "All")
        if (Library.games.isNotEmpty()) add("added" to "Recently added")
        if (recent.isNotEmpty()) add("recent" to "Recent")
        systems.forEach { add(it.id to it.tag) }
        // The player's collections after the consoles, as on the home screen.
        Collections.all.forEach { add("collection:${it.id}" to it.name) }
    }
    // It opens on what was played last.
    val tab = state.tab?.takeIf { key -> tabs.any { it.first == key } } ?: if (recent.isNotEmpty()) "recent" else "all"
    val system = GameSystem.of(tab)
    val collection = Collections.find(tab.removePrefix("collection:").takeIf { tab.startsWith("collection:") })
    val games = remember(Library.data, tab, collection) {
        when (tab) {
            "recent" -> recent
            "added" -> Library.recentlyAdded()
            else -> Library.games(system, "", LibrarySort.Title, false, LibraryFilter(collection))
        }
    }
    val focused = games.firstOrNull { it.id == state.focused } ?: games.firstOrNull()
    val aspect = system?.boxAspect ?: PORTRAIT
    val first = remember(tab) { FocusRequester() }
    val add = rememberAddGames()

    fun show(key: String) {
        state.tab = key
        state.focused = null
    }

    Aurora()
    HideStatusBar()
    BoxWithConstraints(Modifier.fillMaxSize().windowInsetsPadding(barInsets().only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))) {
        // A short, wide screen gets one row of big covers that scrolls sideways; taller ones a grid.
        val shelf = maxHeight < 480.dp && maxWidth > maxHeight
        val narrow = maxWidth < 600.dp
        val bottom = Modifier.windowInsetsPadding(barInsets().only(WindowInsetsSides.Bottom))

        @Composable
        fun tile(game: Game, modifier: Modifier) {
            var menu by remember { mutableStateOf(false) }
            val start = game.id == (state.focused ?: games.firstOrNull()?.id)
            Box(modifier) {
                GameArt(game, Modifier.fillMaxSize().then(if (start) Modifier.focusRequester(first) else Modifier)
                    .onFocusChanged { if (it.isFocused) state.focused = game.id }
                    .tap(12.dp, lift = 1.07f, onLong = { menu = true }, label = spoken(game), hint = if (App.controller || game.id == focused?.id) "Open the game" else "Choose the game") {
                        if (App.controller || game.id == focused?.id) App.open(Page.GameDetails(game.id)) else state.focused = game.id
                    }
                    .ring(!App.controller && game.id == focused?.id, 12.dp, 3.dp)
                    .glow(Color.Black.copy(alpha = 0.45f), 12.dp, 8.dp, 6.dp)
                    .clip(RoundedCornerShape(12.dp)).border(1.dp, edge(0.34f, 0.06f), RoundedCornerShape(12.dp)), title = true, mixed = system == null, tag = system == null)
                if (menu) GameMenu(game) { menu = false }
            }
        }

        @Composable
        fun names(modifier: Modifier) {
            if (Prefs.hideNames || focused == null) return
            val context = LocalContext.current
            Column(modifier) {
                Txt(focused.title, if (narrow) 18f else 22f, weight = 800, lines = 1)
                Txt("${focused.system.label} · ${Formatter.formatShortFileSize(context, focused.size)}", 13f, weight = 600,
                    colour = Color.White.copy(alpha = 0.65f), lines = 1)
            }
        }

        Column(Modifier.fillMaxSize()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(top = 8.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                // Android's status bar makes way for the grid; the time, connection and battery are here instead.
                if (narrow) StatusRow() else Logo(30.dp)
                Spacer(Modifier.weight(1f))
                if (!narrow) StatusRow()
                // Who is Player 1, 2, 3 and their charge, as in the pause card; tapped, any of them can be made Player 1. Narrow, in the quick menu.
                if (!narrow) SeatsBadge()
                BarGlass {
                    BarButton(Symbols.Sliders, "Quick menu") { App.quickMenu = true }
                    AddButton()
                    BarButton(Icons.Outlined.ViewAgenda, "Switch to the library layout") { App.useGrid(false) }
                    BarButton(Icons.Outlined.Settings, "Settings") { App.open(Page.Settings) }
                }
            }
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(top = if (shelf) 8.dp else 14.dp, bottom = 6.dp),
                Arrangement.spacedBy(8.dp)) {
                tabs.forEach { (key, label) ->
                    Choice(label, key == tab, height = if (shelf) 32.dp else 36.dp) { show(key) }
                }
            }
            if (games.isEmpty()) {
                Column(Modifier.padding(24.dp).widthIn(max = 420.dp), Arrangement.spacedBy(14.dp)) {
                    Txt("Add your first game", 24f, weight = 800)
                    BrandButton("Add a folder of games", Modifier.fillMaxWidth()) { add.folder() }
                }
            } else if (shelf) {
                LazyRow(Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 24.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    items(games, key = { it.id }) { tile(it, Modifier.fillMaxHeight().aspectRatio(aspect, matchHeightConstraintsFirst = true)) }
                }
                Row(bottom.padding(horizontal = 24.dp).height(48.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
                    names(Modifier.weight(1f))
                    if (App.controller) Hints()
                }
            } else {
                Box(Modifier.weight(1f)) {
                    LazyVerticalGrid(GridCells.Adaptive(if (narrow) 140.dp else 160.dp), Modifier.fillMaxSize()
                        .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent {
                            drawContent()
                            drawRect(Brush.verticalGradient(0f to Color.Transparent, 1f to Color.Black, endY = 26.dp.toPx()), blendMode = BlendMode.DstIn)
                        }, contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 20.dp, bottom = 120.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        items(games, key = { it.id }) { tile(it, Modifier.aspectRatio(aspect)) }
                    }
                    if (!Prefs.hideNames || App.controller) Row(
                        bottom.align(Alignment.BottomCenter).padding(horizontal = 16.dp, vertical = 8.dp).fillMaxWidth()
                            .glow(Color.Black.copy(alpha = 0.4f), 24.dp, 18.dp, 8.dp).clip(RoundedCornerShape(24.dp))
                            .background(colours.substrate.copy(alpha = 0.88f)).glass(24.dp, lifted = false).height(62.dp).padding(horizontal = 18.dp),
                        Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
                        names(Modifier.weight(1f))
                        if (App.controller && !narrow) Hints()
                    }
                }
            }
        }
    }
    if (App.controller && games.isNotEmpty()) LaunchedEffect(tab) { runCatching { first.requestFocus() } }
    PadKeys { key ->
        val at = tabs.indexOfFirst { it.first == tab }
        when (key) {
            PadKey.Left -> { if (at > 0) show(tabs[at - 1].first); true }
            PadKey.Right -> { if (at < tabs.lastIndex) show(tabs[at + 1].first); true }
            PadKey.Favorite -> { focused?.let { Library.toggleFavorite(it.id) }; true }
            PadKey.Secondary -> { focused?.let { Session.play(it) }; true }
            PadKey.Menu -> { App.quickMenu = true; true }
        }
    }
    BackHandler(state.tab != null) { state.tab = null; state.focused = null }
}

@Composable
private fun Hints() {
    Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
        // A TV's remote or a keyboard: no X, Y, L1, R1 or Start, so the consoles and the menu are up in the bar.
        if (!com.samgoldsteinm.kestrellab.emulation.Pads.connected) {
            Hint("OK", "Open")
            Hint("▲", "Consoles, menu and settings")
            return@Row
        }
        Hint("A", "Open")
        Hint("X", "Play")
        Hint("Y", "Favorite")
        Hint("L1 R1", "Consoles")
        Hint("START", "Menu")
    }
}

@Composable
fun Hint(button: String, label: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.widthIn(min = 28.dp).height(26.dp).background(Color.White.copy(alpha = 0.16f), CircleShape).padding(horizontal = 8.dp), Alignment.Center) {
            Txt(button, 11f, weight = 800, lines = 1)
        }
        Txt(label, 14f, weight = 600, lines = 1)
    }
}
