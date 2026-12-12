package com.samgoldsteinm.kestrellab.ui

import android.text.format.DateUtils
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.FilterList
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarBorder
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.samgoldsteinm.kestrellab.App
import com.samgoldsteinm.kestrellab.Page
import com.samgoldsteinm.kestrellab.Prefs
import com.samgoldsteinm.kestrellab.R
import com.samgoldsteinm.kestrellab.emulation.Session
import com.samgoldsteinm.kestrellab.library.Art
import com.samgoldsteinm.kestrellab.library.Game
import com.samgoldsteinm.kestrellab.library.GameSystem
import com.samgoldsteinm.kestrellab.library.Library
import com.samgoldsteinm.kestrellab.library.LibrarySort
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** What the home screen remembers while other screens are over it. */
class HomeState {
    var query by mutableStateOf("")
    var searching by mutableStateOf(false)
    var system by mutableStateOf<GameSystem?>(null)
    var favourites by mutableStateOf(false)
    /** A game picked on the shelf: it stays at the front of the row until another is picked. */
    var picked by mutableStateOf<String?>(null)
    /** The game in front. */
    var front by mutableStateOf<String?>(null)
    val position = Animatable(0f)
    val shelf = LazyGridState()

    fun choose(next: GameSystem?) {
        system = next
        picked = null
        front = null
    }
}

/** "385 games across 12 consoles" */
fun countLine(games: Int, consoles: Int) =
    "$games ${if (games == 1) "game" else "games"} across $consoles ${if (consoles == 1) "console" else "consoles"}"

/** "Just now", "5 minutes ago", "Yesterday" */
fun ago(time: Long): String = if (System.currentTimeMillis() - time < DateUtils.MINUTE_IN_MILLIS) "Just now"
    else DateUtils.getRelativeTimeSpanString(time, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS).toString()

/** When it was last played, then its console's year and the play time, in one quiet line. */
fun facts(game: Game): String {
    val parts = mutableListOf(game.lastPlayedAt?.let {
        ago(it).replaceFirstChar(Char::uppercase)
    } ?: "Not played yet")
    val hours = game.playSeconds / 3600
    if (hours >= 1) parts += "$hours h"
    return parts.joinToString("  ·  ")
}

/**
 * The library. `live` is off for the small copy on the Home design page, which shows the real screen in a look being
 * tried: nothing in it can be pressed, and its games go by on their own.
 */
@Composable
fun Home(state: HomeState, live: Boolean = true, sideways: Boolean? = null) {
    val recent = remember(Library.data, state.system) { Library.quickPlay(state.system) }
    val games = remember(Library.data, state.system, state.query, Prefs.sort, state.favourites) {
        Library.games(state.system, state.query, Prefs.sort, state.favourites)
    }
    val picks = remember(recent, state.picked, Library.data) {
        val picked = state.picked?.let(Library::game)
        if (picked == null || recent.any { it.id == picked.id }) recent else listOf(picked) + recent
    }
    val look = LocalLook.current
    val scope = rememberCoroutineScope()

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = sideways ?: (maxWidth > maxHeight * 1.15f)
        val compact = maxHeight < 480.dp
        val height = maxHeight
        val cinema = wide && look.deck == DeckStyle.Cinema
        Backdrop(picks, { state.position.value }, cinema)

        if (Library.loaded && Library.games.isEmpty()) {
            Column(Modifier.fillMaxSize()) {
                TopBar(state, compact, live)
                EmptyLibrary()
            }
            return@BoxWithConstraints
        }

        /** Brings a game to the front: from the row itself, or from the shelf. */
        fun select(game: Game) {
            if (picks.none { it.id == game.id }) state.picked = game.id
            state.front = game.id
        }

        // The deck follows the game in front, wherever it was chosen.
        LaunchedEffect(state.front, picks.map { it.id }) {
            val index = picks.indexOfFirst { it.id == state.front }.coerceAtLeast(0)
            if (index != state.position.targetValue.roundToInt()) {
                if (abs(index - state.position.value) > 3) state.position.snapTo(max(0f, index - 1f))
                state.position.settle(index)
            }
        }
        if (!live) LaunchedEffect(picks.size, look.deck) {
            while (picks.size > 1) {
                delay(2200)
                state.front = picks[((picks.indexOfFirst { it.id == state.front }.coerceAtLeast(0)) + 1) % minOf(picks.size, 5)].id
            }
        }

        if (wide) {
            Column(Modifier.fillMaxSize()) {
                TopBar(state, compact, live)
                val scale = (height / 600.dp).coerceIn(1f, 1.5f)
                val deckHeight = (if (cinema) 250.dp else 236.dp) * scale
                Shelf(state, games, picks, wide = true, live, ::select) {
                    if (!compact) item(span = { GridItemSpan(maxLineSpan) }, key = "dock") { Dock(state, false, Modifier.bleed(20.dp)) }
                    item(span = { GridItemSpan(maxLineSpan) }, key = "deck") {
                        Column(Modifier.bleed(20.dp).padding(bottom = 6.dp)) {
                            RowHeading(state, picks, wide = true, ::select)
                            Spacer(Modifier.height(6.dp))
                            PadRow(picks, state, ::select, live, Modifier.fillMaxWidth().height(deckHeight)) {
                                Deck(look.deck, picks, { state.position.value.coerceIn(0f, max(0f, picks.size - 1f)) },
                                    picks.indexOfFirst { it.id == state.front }.coerceAtLeast(0), scale,
                                    Modifier.fillMaxSize().swipeGames(state.position, picks.size, scope) { state.front = picks[it].id },
                                    info = { game, size, front -> Details(game, size, look.deck == DeckStyle.Spotlight, front) },
                                    open = { App.open(Page.GameDetails(it.id)) }, select = { state.front = picks[it].id })
                            }
                        }
                    }
                }
            }
        } else {
            Column(Modifier.fillMaxSize()) {
                TopBar(state, false, live)
                SearchField(state, Modifier.padding(horizontal = 20.dp, vertical = 6.dp).fillMaxWidth())
                RowHeading(state, picks, wide = false, ::select)
                PadRow(picks, state, ::select, live, Modifier.fillMaxWidth()) { Stage(picks, state) }
                Dock(state, false)
                Box(Modifier.weight(1f).graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent {
                    drawContent()
                    // The covers dissolve into the spotlight above instead of being cut off at a hard edge.
                    drawRect(Brush.verticalGradient(0f to Color.Transparent, 0.04f to Color.Black), blendMode = BlendMode.DstIn)
                }) { Shelf(state, games, picks, wide = false, live, ::select) {} }
            }
        }
    }
    if (live) {
        PadKeys { key ->
            val order = listOf<GameSystem?>(null) + Library.systems
            val at = order.indexOf(state.system)
            when (key) {
                PadKey.Left -> { order.getOrNull(at - 1).let { if (at > 0) state.choose(it) }; true }
                PadKey.Right -> { if (at < order.lastIndex) state.choose(order[at + 1]); true }
                PadKey.Menu -> { App.quickMenu = true; true }
                else -> false
            }
        }
        BackHandler(state.query.isNotEmpty() || state.searching || state.system != null) {
            if (state.query.isNotEmpty() || state.searching) { state.query = ""; state.searching = false } else state.choose(null)
        }
    }
}

/** Lets one item of a padded grid reach the screen's edges. */
private fun Modifier.bleed(by: Dp) = layout { measurable, space ->
    val extra = by.roundToPx()
    val child = measurable.measure(space.copy(minWidth = space.maxWidth + 2 * extra, maxWidth = space.maxWidth + 2 * extra))
    layout(space.maxWidth, child.height) { child.place(-extra, 0) }
}

// ---- Behind everything -----------------------------------------------------------------------------------------------

/**
 * The colours of the game in front, blending into the next one's as the deck moves. Only this redraws while it does.
 * In Cinema the game's own art fills the whole background, sharp at the top.
 */
@Composable
fun Backdrop(games: List<Game>, position: () -> Float, cinema: Boolean) {
    val p = colours
    val fields = games.map { Art.field(it) }
    val near by remember(games) { derivedStateOf { position().roundToInt() } }
    val heroes = if (cinema) games.mapIndexed { i, game -> if (abs(i - near) <= 1) Art.cover(game, 2000) else null } else emptyList()
    Canvas(Modifier.fillMaxSize()) {
        drawRect(p.graphite)
        val at = position().coerceIn(0f, max(0f, games.size - 1f))
        val lower = floor(at).toInt()
        val blend = at - lower
        fun wash(index: Int, alpha: Float) {
            fields.getOrNull(index)?.let { drawPicture(it, fill = true, alpha = alpha, quality = FilterQuality.Medium) }
        }
        wash(lower, 0.6f)
        if (blend > 0.001f) wash(lower + 1, 0.6f * blend)
        if (cinema) {
            fun hero(index: Int, alpha: Float) {
                val art = heroes.getOrNull(index) ?: return
                val scale = max(size.width / art.width, size.height * 0.85f / art.height)
                val w = art.width * scale
                val h = art.height * scale
                // The upper middle of tall box art is where its picture usually is.
                val top = ((size.height * 0.85f - h) * 0.28f)
                drawImage(art, dstOffset = androidx.compose.ui.unit.IntOffset(((size.width - w) / 2).roundToInt(), top.roundToInt()),
                    dstSize = androidx.compose.ui.unit.IntSize(w.roundToInt(), h.roundToInt()), alpha = alpha, filterQuality = FilterQuality.Medium)
            }
            hero(lower, 1f)
            if (blend > 0.001f) hero(lower + 1, blend)
            drawRect(Brush.verticalGradient(0f to p.graphite.copy(alpha = 0.25f), 0.2f to Color.Transparent, 0.45f to p.graphite.copy(alpha = 0.2f),
                0.8f to p.graphite.copy(alpha = 0.96f), 1f to p.graphite))
            drawRect(Brush.horizontalGradient(0f to p.graphite.copy(alpha = 0.85f), 0.38f to p.graphite.copy(alpha = 0.35f), 0.6f to Color.Transparent))
            drawRect(Brush.verticalGradient(0f to p.violet.copy(alpha = 0.18f), 0.5f to Color.Transparent))
        } else {
            drawRect(Brush.linearGradient(listOf(p.violet.copy(alpha = 0.42f), p.u.copy(alpha = 0.2f), p.graphite.copy(alpha = 0.88f), p.graphite),
                Offset.Zero, Offset(size.width / 2, size.height)))
        }
    }
}

// ---- The bar ---------------------------------------------------------------------------------------------------------

@Composable
fun barInsets() = WindowInsets.systemBars.union(WindowInsets.displayCutout)

@Composable
fun Logo(size: Dp = 28.dp) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
        Image(painterResource(R.drawable.kestrel_mark), null, Modifier.size(size))
        Txt("kestrel lab", 21f * (size / 28.dp), weight = 800, lines = 1)
    }
}

@Composable
private fun TopBar(state: HomeState, compact: Boolean, live: Boolean) {
    val inset = if (live) Modifier.windowInsetsPadding(barInsets().only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)) else Modifier
    Row(inset.fillMaxWidth().padding(start = 20.dp, end = 16.dp, top = 8.dp, bottom = 4.dp).height(if (compact) 42.dp else 46.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Logo()
        Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
            if (compact) { if (state.searching) SearchField(state, Modifier.widthIn(max = 420.dp), focus = true) else Dock(state, true) }
        }
        val size = 40.dp
        if (compact || LocalConfiguration.current.screenWidthDp >= 600) {
            if (!compact && state.searching) SearchField(state, Modifier.width(300.dp), focus = true)
            GlassButton(if (state.searching) Icons.Rounded.Close else Icons.Rounded.Search, if (state.searching) "Close search" else "Search", size = size) {
                state.searching = !state.searching
                if (!state.searching) state.query = ""
            }
        }
        GlassButton(Icons.Rounded.GridView, "Switch to grid layout", size = size) { App.useGrid(true) }
        GlassButton(Icons.Rounded.Tune, "Quick menu", size = size) { App.quickMenu = true }
        AddButton(size)
        GlassButton(Icons.Rounded.Settings, "Settings", size = size) { App.open(Page.Settings) }
    }
}

@Composable
fun AddButton(size: Dp) {
    var open by remember { mutableStateOf(false) }
    val add = rememberAddGames()
    Box {
        GlassButton(Icons.Rounded.Add, "Add", size = size) { open = true }
        DropdownMenu(open, { open = false }) {
            DropdownMenuItem({ Txt("Add a folder of games", 15f, weight = 600) }, { open = false; add.folder() })
            DropdownMenuItem({ Txt("Add game files", 15f, weight = 600) }, { open = false; add.files() })
            DropdownMenuItem({ Txt("Look for new games", 15f, weight = 600) }, { open = false; Library.rescan() },
                enabled = Library.data.folders.isNotEmpty())
        }
    }
}

@Composable
private fun SearchField(state: HomeState, modifier: Modifier, focus: Boolean = false) {
    val request = remember { FocusRequester() }
    Row(modifier.height(40.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.14f)).padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Icon(Icons.Rounded.Search, null, Modifier.size(18.dp), Color.White.copy(alpha = 0.7f))
        Box(Modifier.weight(1f)) {
            if (state.query.isEmpty()) Txt("Search your games", 15f, weight = 600, colour = Color.White.copy(alpha = 0.55f), lines = 1)
            BasicTextField(state.query, { state.query = it }, Modifier.fillMaxWidth().focusRequester(request), singleLine = true,
                textStyle = TextStyle(Color.White, 15.sp, FontWeight(600), fontFamily = Rounded), cursorBrush = SolidColor(colours.v),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search, autoCorrectEnabled = false))
        }
        if (state.query.isNotEmpty()) Icon(Icons.Rounded.Close, "Clear", Modifier.size(18.dp).clickable { state.query = "" }, Color.White)
    }
    if (focus) LaunchedEffect(Unit) { request.requestFocus() }
}

// ---- The consoles ----------------------------------------------------------------------------------------------------

@Composable
private fun Dock(state: HomeState, compact: Boolean, modifier: Modifier = Modifier) {
    val counts = remember(Library.data) { Library.games.groupingBy { it.system }.eachCount() }
    Row(modifier.horizontalScroll(rememberScrollState()).padding(horizontal = if (compact) 10.dp else 20.dp, vertical = if (compact) 4.dp else 10.dp),
        horizontalArrangement = Arrangement.spacedBy(if (compact) 8.dp else 10.dp)) {
        DockTile("All", Library.games.size, state.system == null, compact) { state.choose(null) }
        for (system in Library.systems) DockTile(system.tag, counts[system] ?: 0, state.system == system, compact) { state.choose(system) }
    }
}

@Composable
private fun DockTile(title: String, count: Int, selected: Boolean, compact: Boolean, action: () -> Unit) {
    val radius = if (compact) 11.dp else 15.dp
    val shape = RoundedCornerShape(radius)
    val brand = colours.brand
    val base = Modifier.tap(radius, action = action)
    val face = if (selected) base.glow(colours.u.copy(alpha = 0.6f), radius, if (compact) 8.dp else 12.dp, 3.dp).clip(shape).background(brand)
        .background(Brush.verticalGradient(0f to Color.White.copy(alpha = 0.22f), 0.5f to Color.Transparent))
        .border(1.dp, Color.White.copy(alpha = 0.4f), shape)
    else base.glass(radius, dark = 0.25f)
    val number = Color.White.copy(alpha = if (selected) 0.85f else 0.7f)
    if (compact) {
        Row(face.height(32.dp).padding(horizontal = 11.dp), Arrangement.spacedBy(5.dp), Alignment.CenterVertically) {
            Txt(title, 13f, weight = 800, lines = 1)
            Txt("$count", 10f, colour = number, lines = 1)
        }
    } else {
        Column(face.widthIn(min = 56.dp).height(52.dp).padding(horizontal = 8.dp), Arrangement.Center, Alignment.CenterHorizontally) {
            Txt(title, 13f, weight = 800, lines = 1)
            Txt("$count", 10f, colour = number, lines = 1)
        }
    }
}

// ---- Jump back in ----------------------------------------------------------------------------------------------------

@Composable
private fun RowHeading(state: HomeState, picks: List<Game>, wide: Boolean, select: (Game) -> Unit) {
    val front = picks.firstOrNull { it.id == state.front } ?: picks.firstOrNull()
    val title = when {
        front != null && front.id == state.picked && picks.firstOrNull()?.id == state.picked -> "Selected"
        front?.lastPlayedAt != null -> "Jump back in"
        else -> "Quick play"
    }
    Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp).height(30.dp), verticalAlignment = Alignment.CenterVertically) {
        var menu by remember { mutableStateOf(false) }
        Box {
            Row(if (wide) Modifier.tap(8.dp) { menu = true } else Modifier, Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
                Txt(title.uppercase(), 12f, weight = 900, spacing = 1.6f, colour = Color.White.copy(alpha = 0.72f), lines = 1)
                // The layout can be changed right here, to see each one move.
                if (wide) Icon(Icons.Rounded.KeyboardArrowDown, "Layout", Modifier.size(16.dp), Color.White.copy(alpha = 0.5f))
            }
            DropdownMenu(menu, { menu = false }) {
                DeckStyle.entries.forEach { style ->
                    DropdownMenuItem({ Txt(style.label, 15f, weight = 600) }, { Prefs.deck = style; menu = false },
                        trailingIcon = { if (style == Prefs.deck) Icon(Icons.Rounded.Check, null) })
                }
            }
        }
        Spacer(Modifier.weight(1f))
        if (picks.size > 1) Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            val brand = colours.brand
            picks.forEach { game ->
                val on = game.id == front?.id
                val width by animateDpAsState(if (on) 18.dp else 6.dp, label = "dot")
                Canvas(Modifier.size(width, 6.dp).clickable(null, null) { select(game) }) {
                    val round = CornerRadius(size.height / 2)
                    if (on) drawRoundRect(brand, cornerRadius = round) else drawRoundRect(Color.White.copy(alpha = 0.28f), cornerRadius = round)
                }
            }
        }
    }
}

/** A controller treats the row as one thing: left and right move through it, A plays, Y favourites, X opens the page. */
@Composable
private fun PadRow(picks: List<Game>, state: HomeState, select: (Game) -> Unit, live: Boolean, modifier: Modifier, content: @Composable () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    val index = picks.indexOfFirst { it.id == state.front }.coerceAtLeast(0)
    val brand = colours.brand
    val front = picks.getOrNull(index)
    val request = remember { FocusRequester() }
    // With a controller in hand, home starts here: A plays what was played last.
    if (App.controller && live) LaunchedEffect(Unit) { runCatching { request.requestFocus() } }
    Box(modifier.onKeyEvent { event ->
        if (!focused || event.type != KeyEventType.KeyDown) return@onKeyEvent false
        when (event.key) {
            Key.DirectionLeft -> { picks.getOrNull(index - 1)?.let(select); true }
            Key.DirectionRight -> { picks.getOrNull(index + 1)?.let(select); true }
            Key.DirectionCenter, Key.Enter -> { front?.let { Session.play(it) }; true }
            else -> false
        }
    }.drawWithContent {
        drawContent()
        if (focused) {
            val line = 3.dp.toPx()
            drawRoundRect(brand, Offset(line * 3, line / 2), Size(size.width - line * 6, size.height - line), CornerRadius(24.dp.toPx()), style = Stroke(line))
        }
    }.then(if (App.controller && live) Modifier.focusRequester(request).focusable(interactionSource = source) else Modifier)) { content() }
    if (focused) PadKeys { key ->
        when (key) {
            PadKey.Favorite -> { front?.let { Library.toggleFavorite(it.id) }; true }
            PadKey.Secondary -> { front?.let { App.open(Page.GameDetails(it.id)) }; true }
            else -> false
        }
    }
}

@Composable
fun PlayButton(game: Game, modifier: Modifier = Modifier, reachable: Boolean = false, label: String = "Play", action: () -> Unit = { Session.play(game) }) {
    Row(modifier.tap(22.dp, reachable = reachable, action = action).glow(colours.u.copy(alpha = 0.6f), 22.dp, 12.dp, 4.dp).height(44.dp)
        .clip(CircleShape).background(colours.brand).border(0.8.dp, Color.White.copy(alpha = 0.35f), CircleShape).padding(start = 14.dp, end = 18.dp),
        Arrangement.spacedBy(5.dp, Alignment.CenterHorizontally), Alignment.CenterVertically) {
        Icon(Icons.Rounded.PlayArrow, null, Modifier.size(22.dp), Color.White)
        Txt(label, 16f, weight = 800, lines = 1)
    }
}

@Composable
private fun GameButtons(game: Game) {
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        PlayButton(game)
        GlassButton(Icons.Rounded.Info, "Game page", reachable = false) { App.open(Page.GameDetails(game.id)) }
        GlassButton(if (game.favorite) Icons.Rounded.Star else Icons.Rounded.StarBorder, if (game.favorite) "Remove favorite" else "Favorite",
            reachable = false) { Library.toggleFavorite(game.id) }
    }
}

/** The console, title, facts and buttons. On a spotlight card they share its lower edge; elsewhere they stand beside the art. */
@Composable
private fun Details(game: Game, size: Float, onCard: Boolean, front: Boolean) {
    @Composable
    fun words(modifier: Modifier) = Column(modifier, Arrangement.spacedBy(4.dp)) {
        Txt(game.system.label.uppercase(), 11f, weight = 800, spacing = 1.4f, colour = colours.v, lines = 1)
        Txt(game.title, size, weight = 800, lines = 2)
        Txt(facts(game), 12f, weight = 600, colour = Color.White.copy(alpha = 0.66f), lines = 1)
    }
    if (onCard) {
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(14.dp), Alignment.Bottom) {
            words(Modifier.weight(1f))
            if (front) GameButtons(game)
        }
    } else {
        Column(Modifier.widthIn(max = 420.dp).padding(end = 12.dp), Arrangement.spacedBy(14.dp)) {
            words(Modifier)
            GameButtons(game)
        }
    }
}

/** Upright: one game a page, its cover tilted beside the details. */
@Composable
private fun Stage(picks: List<Game>, state: HomeState) {
    if (picks.isEmpty()) return
    val pager = key(state.system) { rememberPagerState(picks.indexOfFirst { it.id == state.front }.coerceAtLeast(0)) { picks.size } }
    // The finger moves the pager, and the pager moves the backdrop and the game in front.
    LaunchedEffect(pager, picks.map { it.id }) {
        val index = picks.indexOfFirst { it.id == state.front }
        if (index >= 0 && index != pager.currentPage) pager.animateScrollToPage(index)
        launch { snapshotFlow { pager.currentPage + pager.currentPageOffsetFraction }.collect { if (pager.isScrollInProgress) state.position.snapTo(it.coerceIn(0f, picks.size - 1f)) } }
        snapshotFlow { pager.settledPage }.collect { page -> if (!pager.isScrollInProgress) picks.getOrNull(page)?.let { state.front = it.id } }
    }
    LaunchedEffect(state.front) {
        val index = picks.indexOfFirst { it.id == state.front }
        if (index >= 0 && index != pager.targetPage) pager.animateScrollToPage(index)
    }
    HorizontalPager(pager, Modifier.fillMaxWidth()) { page ->
        val game = picks.getOrNull(page) ?: return@HorizontalPager Spacer(Modifier.height(216.dp))
        val shape = RoundedCornerShape(14.dp)
        Row(Modifier.fillMaxWidth().graphicsLayer {
            val away = abs(pager.currentPage + pager.currentPageOffsetFraction - page).coerceAtMost(1f)
            alpha = 1 - 0.75f * away
            scaleX = 1 - 0.06f * away
            scaleY = scaleX
        }.padding(horizontal = 20.dp, vertical = 6.dp), Arrangement.spacedBy(14.dp), Alignment.Bottom) {
            Box(Modifier.width(136.dp).aspectRatio(PORTRAIT).graphicsLayer {
                rotationY = 5f
                transformOrigin = TransformOrigin(0f, 0.5f)
                cameraDistance = size.width / 0.7f / 72
            }.tap(14.dp, reachable = false) { App.open(Page.GameDetails(game.id)) }
                .glow(colours.violet.copy(alpha = 0.5f), 14.dp, 26.dp, 12.dp).glow(Color.Black.copy(alpha = 0.45f), 14.dp, 10.dp, 8.dp)) {
                GameArt(game, Modifier.fillMaxSize().clip(shape).drawWithContent {
                    drawContent()
                    // A glossy sheen, like a real case catching the light.
                    drawRect(Brush.linearGradient(0f to Color.White.copy(alpha = 0.22f), 0.5f to Color.Transparent))
                }.border(1.dp, Brush.linearGradient(listOf(Color.White.copy(alpha = 0.55f), Color.White.copy(alpha = 0.06f))), shape), 900, star = false)
            }
            Column(Modifier.weight(1f), Arrangement.spacedBy(6.dp)) {
                Txt(game.system.label.uppercase(), 11f, weight = 800, spacing = 1.4f, colour = colours.v, lines = 1)
                Txt(game.title, 24f, weight = 800, lines = 2)
                Txt(facts(game), 12f, weight = 600, colour = Color.White.copy(alpha = 0.66f), lines = 1)
                Spacer(Modifier.height(2.dp))
                GameButtons(game)
            }
        }
    }
}

// ---- The shelf -------------------------------------------------------------------------------------------------------

@Composable
private fun Shelf(state: HomeState, games: List<Game>, picks: List<Game>, wide: Boolean, live: Boolean, select: (Game) -> Unit,
                  above: androidx.compose.foundation.lazy.grid.LazyGridScope.() -> Unit) {
    val system = state.system
    val style = LocalLook.current.tiles
    val aspect = system?.boxAspect ?: PORTRAIT
    val front = state.front ?: picks.firstOrNull()?.id
    val inset = if (live) barInsets().asPaddingValues() else PaddingValues(0.dp)
    val side = LocalLayoutDirection.current
    val full = LocalConfiguration.current.screenWidthDp
    val smallest = if (full >= 900) 148.dp else if (wide) 128.dp else 104.dp
    val grid = if (live) state.shelf else remember { LazyGridState() }
    LazyVerticalGrid(GridCells.Adaptive(smallest), Modifier.fillMaxSize().drawBehind {
        // Dark shelf: one raised panel behind every row of games, worked out from the rows on screen.
        if (style != TileStyle.Shelf) return@drawBehind
        val shown = grid.layoutInfo.visibleItemsInfo.filter { it.contentType == "game" }
        if (shown.isEmpty()) return@drawBehind
        val out = 14.dp.toPx()
        val offset = grid.layoutInfo.beforeContentPadding
        val top = if (shown.first().index > (grid.layoutInfo.totalItemsCount - games.size)) -out else shown.first().offset.y + offset - out
        val bottom = shown.maxOf { it.offset.y + it.size.height } + offset + out
        val left = 8.dp.toPx()
        val panel = Size(size.width - 2 * left, bottom - top)
        drawRoundRect(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.62f), Color.Black.copy(alpha = 0.8f)), top, bottom),
            Offset(left, top), panel, CornerRadius(24.dp.toPx()))
        drawRoundRect(Color.White.copy(alpha = 0.12f), Offset(left, top), panel, CornerRadius(24.dp.toPx()), style = Stroke(1.dp.toPx()))
    }, grid, PaddingValues(start = 20.dp + inset.calculateLeftPadding(side), end = 20.dp + inset.calculateRightPadding(side), top = 6.dp,
        bottom = 40.dp + inset.calculateBottomPadding()),
        verticalArrangement = Arrangement.spacedBy(16.dp), horizontalArrangement = Arrangement.spacedBy(14.dp), userScrollEnabled = live) {
        above()
        item(span = { GridItemSpan(maxLineSpan) }, key = "heading") { ShelfHeading(state, games) }
        if (games.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }, key = "none") {
            Txt(if (state.query.isNotEmpty()) "No games match “${state.query}”." else if (state.favourites) "No favorites here yet." else "No games yet.",
                15f, weight = 600, colour = Color.White.copy(alpha = 0.6f))
        }
        items(games, key = { it.id }, contentType = { "game" }) { game ->
            var menu by remember { mutableStateOf(false) }
            val lit = game.id == front
            Box(Modifier.animateItem()) {
                GameTile(game, style, aspect, mixed = system == null, showsName = !Prefs.hideNames, lit = lit && !App.controller,
                    modifier = Modifier.tap(14.dp, onLong = { menu = true }) {
                        // A touch shows the game in the spotlight first; a second one, or a controller, opens its page.
                        if (lit || App.controller) App.open(Page.GameDetails(game.id)) else select(game)
                    })
                if (menu) GameMenu(game) { menu = false }
            }
        }
    }
}

@Composable
private fun ShelfHeading(state: HomeState, games: List<Game>) {
    Column(Modifier.padding(top = 4.dp)) {
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            Txt(state.system?.label ?: "All games", 19f, weight = 800, lines = 1)
            Box(Modifier.height(20.dp).background(Color.White.copy(alpha = 0.1f), CircleShape).padding(horizontal = 7.dp), Alignment.Center) {
                Txt("${games.size}", 12f, colour = Color.White.copy(alpha = 0.8f), lines = 1)
            }
            Spacer(Modifier.weight(1f))
            Txt(Prefs.sort.label, 12f, weight = 600, colour = Color.White.copy(alpha = 0.5f), lines = 1)
            var menu by remember { mutableStateOf(false) }
            Box {
                Box(Modifier.size(38.dp).tap(19.dp) { menu = true }, Alignment.Center) {
                    Icon(Icons.Rounded.FilterList, "Sort and filter", Modifier.size(24.dp), if (state.favourites) colours.v else Color.White)
                }
                DropdownMenu(menu, { menu = false }) {
                    LibrarySort.entries.forEach { sort ->
                        DropdownMenuItem({ Txt(sort.label, 15f, weight = 600) }, { Prefs.sort = sort; menu = false },
                            trailingIcon = { if (sort == Prefs.sort) Icon(Icons.Rounded.Check, null) })
                    }
                    HorizontalDivider()
                    DropdownMenuItem({ Txt("Favorites only", 15f, weight = 600) }, { state.favourites = !state.favourites; menu = false },
                        trailingIcon = { if (state.favourites) Icon(Icons.Rounded.Check, null) })
                }
            }
        }
        if (state.system == null && games.isNotEmpty()) {
            Txt(countLine(games.size, games.mapTo(mutableSetOf()) { it.system }.size), 14f, weight = 600, colour = Color.White.copy(alpha = 0.55f))
        }
    }
}

@Composable
private fun EmptyLibrary() {
    val add = rememberAddGames()
    Box(Modifier.fillMaxSize().padding(20.dp), Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 560.dp).glass(28.dp).padding(22.dp), Arrangement.spacedBy(16.dp)) {
            Image(painterResource(R.drawable.kestrel_mark), null, Modifier.size(64.dp))
            Txt("Add your first game", 26f, weight = 800)
            Txt("Choose the folder your games are in. Kestrel Lab sorts each game by console and finds its cover. The games stay where they are: nothing is copied or moved.",
                15f, weight = 500, colour = Color.White.copy(alpha = 0.7f))
            BrandButton("Add a folder of games", Modifier.fillMaxWidth()) { add.folder() }
            QuietButton("Add game files", Modifier.fillMaxWidth()) { add.files() }
            Txt("This version plays NES, Super NES, Genesis, Game Boy, Game Boy Color and Game Boy Advance.", 13f, weight = 500,
                colour = Color.White.copy(alpha = 0.5f))
        }
    }
}

@Composable
fun BrandButton(text: String, modifier: Modifier = Modifier, action: () -> Unit) {
    Box(modifier.tap(16.dp, lift = 1.02f, action = action).height(52.dp).clip(RoundedCornerShape(16.dp)).background(colours.brand), Alignment.Center) {
        Txt(text, 17f, weight = 800, lines = 1)
    }
}

@Composable
fun QuietButton(text: String, modifier: Modifier = Modifier, action: () -> Unit) {
    Box(modifier.tap(16.dp, lift = 1.02f, action = action).height(52.dp).glass(16.dp), Alignment.Center) { Txt(text, 16f, lines = 1) }
}
