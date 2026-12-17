package com.samgoldsteinm.kestrellab.ui

import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import kotlinx.coroutines.flow.drop
import androidx.compose.ui.zIndex
import androidx.compose.ui.platform.LocalView
import android.view.HapticFeedbackConstants
import android.text.format.DateUtils
import androidx.activity.compose.BackHandler
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.composed
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.ScrollState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.animateFloatAsState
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
import androidx.compose.foundation.pager.PagerDefaults
import androidx.compose.foundation.pager.PagerSnapDistance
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
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarBorder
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
import androidx.compose.runtime.produceState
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
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.ImageBitmap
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
import com.samgoldsteinm.kestrellab.library.Collections
import com.samgoldsteinm.kestrellab.library.LibraryFilter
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
    /** Recently added, beside All: every game, the last added first. */
    var recent by mutableStateOf(false)
    var favourites by mutableStateOf(false)
    /** The collection shown, by its id; null is every game. */
    var collection by mutableStateOf<String?>(null)
    var genre by mutableStateOf<String?>(null)
    /** Games for at least this many players. */
    var players by mutableStateOf<Int?>(null)
    var decade by mutableStateOf<Int?>(null)
    /** Choosing several games, to put them in a collection together. */
    var selecting by mutableStateOf(false)
    var selected by mutableStateOf(emptySet<String>())
    /** A game picked on the shelf: it stays at the front of the row until another is picked. */
    var picked by mutableStateOf<String?>(null)
    /** The game in front. */
    var front by mutableStateOf<String?>(null)
    val position = Animatable(0f)
    /** The games the row last had, to keep its place when they change. */
    var row = emptyList<String>()
    val shelf = LazyGridState()

    companion object {
        /** The one on screen, for the self-test. */
        var open: HomeState? = null
    }

    fun choose(next: GameSystem?) {
        system = next
        recent = false
        picked = null
        front = null
    }

    /** What the shelf is narrowed to, besides the console and the search. */
    val filter: LibraryFilter get() = LibraryFilter(Collections.find(collection), genre, players, decade)

    fun clearFilters() {
        genre = null
        players = null
        decade = null
        favourites = false
    }

    fun toggle(game: String) {
        selected = if (game in selected) selected - game else selected + game
    }

    fun stopSelecting() {
        selecting = false
        selected = emptySet()
    }
}

/** "385 games across 12 consoles" */
fun countLine(games: Int, consoles: Int) =
    "$games ${if (games == 1) "game" else "games"} across $consoles ${if (consoles == 1) "console" else "consoles"}"

/** "Just now", "5 minutes ago", "Yesterday" */
fun ago(time: Long): String = if (System.currentTimeMillis() - time < DateUtils.MINUTE_IN_MILLIS) "Just now"
    else DateUtils.getRelativeTimeSpanString(time, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS).toString()

/** When it was last played, then its year and genre when they are known, and the play time, in one quiet line. */
fun facts(game: Game): String {
    val parts = mutableListOf(game.lastPlayedAt?.let {
        ago(it).replaceFirstChar(Char::uppercase)
    } ?: "Not played yet")
    parts += yearAndGenre(game)
    val hours = game.totalSeconds / 3600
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
    val filter = state.filter
    val games = remember(Library.data, state.system, state.query, Prefs.sort, state.favourites, filter, state.recent) {
        Library.games(state.system, state.query, Prefs.sort, state.favourites, filter).let { if (state.recent) Library.recentlyAdded(it) else it }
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
        Backdrop(picks, { state.position.value }, cinema, wide)
        // Over Cinema's sharp art, glass shows the art softened. Elsewhere the background is soft already.
        val fields = picks.map { Art.field(it, wide = cinema) }
        val frost = if (cinema && live) remember(fields) { Frost(fields) { state.position.value } } else null
        frost?.size = androidx.compose.ui.geometry.Size(constraints.maxWidth.toFloat(), constraints.maxHeight.toFloat())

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

        // A light tick as another game comes to the front, where the device can give one.
        val view = LocalView.current
        if (live) LaunchedEffect(Unit) {
            snapshotFlow { state.position.value.roundToInt() }.drop(1).collect { view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK) }
        }

        // The deck follows the game in front, wherever it was chosen.
        LaunchedEffect(state.front, picks.map { it.id }) {
            val index = picks.indexOfFirst { it.id == state.front }.coerceAtLeast(0)
            val ids = picks.map { it.id }
            if (ids != state.row) {
                // Another row: from the game that was in the middle, if it is still there.
                val kept = ids.indexOf(state.row.getOrNull(state.position.value.roundToInt()))
                state.row = ids
                state.position.snapTo((if (kept >= 0) kept else index).toFloat())
            }
            if (index != state.position.targetValue.roundToInt()) state.position.settle(index)
        }
        // The game whose details the row shows: the one in the middle, but not each one that flies past.
        val middle by produceState(state.position.value.roundToInt(), state.position) {
            snapshotFlow {
                // The place is read first, every time: a look that reads nothing but the speed is never asked to look again.
                val at = state.position.value.roundToInt()
                if (!state.position.isRunning || abs(state.position.velocity) < 5f) at else null
            }.collect { if (it != null) value = it }
        }
        if (!live) LaunchedEffect(picks.size, look.deck) {
            while (picks.size > 1) {
                delay(2200)
                state.front = picks[((picks.indexOfFirst { it.id == state.front }.coerceAtLeast(0)) + 1) % minOf(picks.size, 5)].id
            }
        }

        val behind = rememberGraphicsLayer()
        if (wide) CompositionLocalProvider(LocalFrost provides frost) {
            Column(Modifier.fillMaxSize()) {
                TopBar(state, compact, live)
                val scale = (height / 600.dp).coerceIn(1f, 1.5f)
                val deckHeight = (if (cinema) 250.dp + 24.dp * roomy(scale) else 236.dp) * scale
                Box(Modifier.weight(1f).then(if (live) Modifier.dissolving(state.shelf) else Modifier)) { Shelf(state, games, picks, wide = true, live, ::select) {
                    if (!compact) item(span = { GridItemSpan(maxLineSpan) }, key = "dock") { Dock(state, false, Modifier.bleed(20.dp)) }
                    item(span = { GridItemSpan(maxLineSpan) }, key = "deck") {
                        Column(Modifier.bleed(20.dp).padding(bottom = 6.dp)) {
                            RowHeading(state, picks, wide = true, ::select)
                            Spacer(Modifier.height(6.dp))
                            PadRow(picks, state, ::select, live, Modifier.fillMaxWidth().height(deckHeight), ring = look.deck != DeckStyle.Cinema) {
                                Deck(look.deck, picks, { state.position.value.coerceIn(0f, max(0f, picks.size - 1f)) },
                                    middle.coerceIn(0, max(0, picks.size - 1)), scale,
                                    Modifier.fillMaxSize().swipeGames(state.position, picks.size, scope) { state.front = picks[it].id },
                                    info = { game, size, front -> Details(game, size, look.deck == DeckStyle.Spotlight, front, if (cinema) 1f + 0.2f * roomy(scale) else 1f) },
                                    open = { App.open(Page.GameDetails(it.id)) }, select = { state.front = picks[it].id })
                            }
                        }
                    }
                } }
            }
        } else {
            Column(Modifier.fillMaxSize()) {
                TopBar(state, false, live)
                RowHeading(state, picks, wide = false, ::select)
                PadRow(picks, state, ::select, live, Modifier.fillMaxWidth()) { Stage(picks, state) }
                Dock(state, false)
                Box(Modifier.weight(1f).seenThrough(behind).dissolving(state.shelf)) { Shelf(state, games, picks, wide = false, live, ::select) {} }
            }
            // Search floats over the games, where a thumb reaches it, and above the keyboard while it is open.
            SearchField(state, Modifier.align(Alignment.BottomCenter)
                .then(if (live) Modifier.windowInsetsPadding(barInsets().union(WindowInsets.ime).only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal)) else Modifier)
                .padding(horizontal = 24.dp, vertical = 8.dp).widthIn(max = 520.dp).fillMaxWidth(), behind = behind)
        }
        if (live && state.selecting) SelectionBar(state, games, Modifier.align(Alignment.BottomCenter)
            .windowInsetsPadding(barInsets().only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal)).padding(12.dp))
    }
    if (live) {
        PadKeys { key ->
            // All, Recently added, then each console.
            val order = listOf<GameSystem?>(null, null) + Library.systems
            val at = if (state.recent) 1 else order.indexOf(state.system)
            fun go(to: Int) { state.choose(order[to]); state.recent = to == 1 }
            when (key) {
                PadKey.Left -> { if (at > 0) go(at - 1); true }
                PadKey.Right -> { if (at < order.lastIndex) go(at + 1); true }
                PadKey.Menu -> { App.quickMenu = true; true }
                else -> false
            }
        }
        // Out of choosing games first, then out of a collection.
        BackHandler(state.selecting || state.collection != null) { if (state.selecting) state.stopSelecting() else state.collection = null }
        if (!state.selecting && state.collection == null) BackHandler(state.query.isNotEmpty() || state.searching || state.system != null || state.recent) {
            if (state.query.isNotEmpty() || state.searching) { state.query = ""; state.searching = false } else state.choose(null)
        }
    }
}

/** Where the content under the floating glass begins. There is one home screen at a time. */
private val behindAt = mutableStateOf(Offset.Zero)

/**
 * What scrolls up under the top melts away there instead of being cut off at a hard edge. The fade grows with the first
 * bit of scrolling, so nothing is faded while the page is at its top, and only then is the page drawn apart.
 */
private fun Modifier.dissolving(grid: LazyGridState): Modifier {
    fun up(most: Float) = if (grid.firstVisibleItemIndex > 0) most else grid.firstVisibleItemScrollOffset.toFloat().coerceAtMost(most)
    return graphicsLayer { compositingStrategy = if (up(1f) > 0) CompositingStrategy.Offscreen else CompositingStrategy.Auto }.drawWithContent {
        drawContent()
        val fade = up(size.height * 0.06f)
        if (fade >= 1) drawRect(Brush.verticalGradient(listOf(Color.Transparent, Color.Black), 0f, fade), blendMode = BlendMode.DstIn)
    }
}

/** Keeps a drawing of this content, for glass floating over it. */
private fun Modifier.seenThrough(layer: GraphicsLayer) = onGloballyPositioned { behindAt.value = it.positionInRoot() }.drawWithContent {
    layer.record { this@drawWithContent.drawContent() }
    drawLayer(layer)
}

/** Glass over content that moves under it: the content, blurred, then the glass. Before Android 12 it is only darker. */
@Composable
private fun Modifier.floating(behind: GraphicsLayer, radius: Dp): Modifier {
    val soft = rememberGraphicsLayer()
    val blurs = android.os.Build.VERSION.SDK_INT >= 31
    val solid = colours.graphite
    val ground = solid.copy(alpha = if (blurs) 0.35f else 0.9f)
    val top = remember { mutableStateOf(Offset.Zero) }
    val shape = RoundedCornerShape(radius)
    return glow(Color.Black.copy(alpha = 0.45f), radius, 14.dp, 6.dp, hollow = true)
        .onGloballyPositioned { top.value = it.positionInRoot() }
        .clip(shape)
        .drawBehind {
            if (blurs) {
                // The real content lies under this, sharp: it is covered first, or its letters show between the blurred ones.
                drawRect(solid)
                val from = behindAt.value
                soft.renderEffect = BlurEffect(14.dp.toPx(), 14.dp.toPx(), TileMode.Clamp)
                soft.record { translate(from.x - top.value.x, from.y - top.value.y) { drawLayer(behind) } }
                drawLayer(soft)
            }
            drawRect(ground)
        }
}

/** Lets one item of a padded grid reach the screen's edges. */
private fun Modifier.bleed(by: Dp) = layout { measurable, space ->
    val extra = by.roundToPx()
    val child = measurable.measure(space.copy(minWidth = space.maxWidth + 2 * extra, maxWidth = space.maxWidth + 2 * extra))
    layout(space.maxWidth, child.height) { child.place(-extra, 0) }
}

// ---- Behind everything -----------------------------------------------------------------------------------------------

/** What the backdrop last drew: each picture and its share. */
private class Washes { var parts: List<Pair<ImageBitmap, Float>> = emptyList() }

/**
 * How opaque to draw pictures over each other, in order, so that each ends up with its share of `total`. Drawn with the
 * shares themselves, the lower ones would show through the upper ones, and vanish at once when they are left out.
 */
fun layered(shares: List<Float>, total: Float): List<Float> {
    var above = 0f
    return shares.asReversed().map { share ->
        val alpha = (total * share / (1 - total * above)).coerceIn(0f, 1f)
        above += share
        alpha
    }.asReversed()
}

/**
 * The colours of the game in front, blending into the next one's as the deck moves. Only this redraws while it does.
 * In Cinema the game's own art fills the whole background, sharp at the top.
 */
@Composable
fun Backdrop(games: List<Game>, position: () -> Float, cinema: Boolean, wide: Boolean) {
    val p = colours
    val fields = games.map { Art.field(it, wide = cinema) }
    val near by remember(games) { derivedStateOf { position().roundToInt() } }
    val patterns = if (cinema) games.mapIndexed { i, game -> if (abs(i - near) <= 1 && !Art.file(game.id).exists()) Art.pattern(game) else null } else emptyList()
    // The cover as it is shows at once; the picture made or found for a whole screen fades in over it when it is ready.
    val covers = if (cinema) games.mapIndexed { i, game -> if (abs(i - near) <= 1) Art.cover(game, 900) else null } else emptyList()
    val heroes = if (cinema) games.mapIndexed { i, game -> if (abs(i - near) <= 1) key(game.id) { Art.hero(game) } else null } else emptyList()
    val ready = heroes.mapIndexed { i, hero -> key(games[i].id) { animateFloatAsState(if (hero != null) 1f else 0f, moving(tween(300)), label = "hero") } }
    val coverReady = covers.mapIndexed { i, cover -> key(games[i].id) { animateFloatAsState(if (cover != null) 1f else 0f, moving(tween(200)), label = "cover") } }
    // Another row of games, such as another console's: its colours fade in over those that were there.
    val last = remember { Washes() }
    val row = games.map { it.id }
    val before = remember(row, cinema) { last.parts }
    val fade = remember(row, cinema) { Animatable(if (before.isEmpty()) 1f else 0f) }
    val coloured = fields.getOrNull(near) != null
    LaunchedEffect(fade, coloured) { if (coloured) fade.animateTo(1f, moving(tween(380))) }
    Canvas(Modifier.fillMaxSize()) {
        drawRect(p.graphite)
        val at = position().coerceIn(0f, max(0f, games.size - 1f))
        val lower = floor(at).toInt()
        val blend = at - lower
        val parts = ArrayList<Pair<ImageBitmap, Float>>(4)
        val shown = fade.value
        if (shown < 1f) before.forEach { (picture, share) -> if (share * (1 - shown) > 0.004f) parts += picture to share * (1 - shown) }
        fields.getOrNull(lower)?.let { if (shown > 0f) parts += it to (1 - blend) * shown }
        fields.getOrNull(lower + 1)?.let { if (blend * shown > 0.001f) parts += it to blend * shown }
        last.parts = parts
        val alphas = layered(parts.map { it.second }, 0.6f)
        parts.forEachIndexed { i, (picture, _) -> drawPicture(picture, fill = true, alpha = alphas[i], quality = FilterQuality.Medium) }
        if (cinema) {
            fun hero(index: Int, alpha: Float) {
                fun picture(art: ImageBitmap, alpha: Float) {
                    val scale = max(size.width / art.width, size.height * 0.85f / art.height)
                    val w = art.width * scale
                    val h = art.height * scale
                    // The upper middle of tall box art is where its picture usually is.
                    val top = ((size.height * 0.85f - h) * Art.HERO_TOP)
                    drawImage(art, dstOffset = androidx.compose.ui.unit.IntOffset(((size.width - w) / 2).roundToInt(), top.roundToInt()),
                        dstSize = androidx.compose.ui.unit.IntSize(w.roundToInt(), h.roundToInt()), alpha = alpha, filterQuality = FilterQuality.Medium)
                }
                val cover = covers.getOrNull(index)
                val sharp = heroes.getOrNull(index)
                val shown = if (sharp == null) 0f else ready[index].value
                if (cover == null && sharp == null) {
                    // No cover: the picture its tile has, as large as a cover would be.
                    val game = games.getOrNull(index) ?: return
                    val pattern = patterns.getOrNull(index) ?: return
                    val area = Size(size.width, size.height * 0.85f)
                    val cell = area.width / Art.PATTERN_WIDTH
                    clipRect(bottom = area.height) {
                        drawRect(game.system.gradient, size = area, alpha = alpha)
                        drawImage(pattern, dstSize = androidx.compose.ui.unit.IntSize(area.width.roundToInt(), (cell * Art.PATTERN_HEIGHT).roundToInt()),
                            alpha = alpha, filterQuality = FilterQuality.None, blendMode = BlendMode.Overlay)
                    }
                    return
                }
                if (cover != null && shown < 1f) picture(cover, alpha * coverReady[index].value)
                if (sharp != null) picture(sharp, alpha * (if (cover == null) 1f else shown))
            }
            hero(lower, 1f)
            if (blend > 0.001f) hero(lower + 1, blend)
            drawRect(Brush.verticalGradient(0f to p.graphite.copy(alpha = 0.25f), 0.2f to Color.Transparent, 0.45f to p.graphite.copy(alpha = 0.2f),
                0.8f to p.graphite.copy(alpha = 0.96f), 1f to p.graphite))
            drawRect(Brush.horizontalGradient(0f to p.graphite.copy(alpha = 0.85f), 0.38f to p.graphite.copy(alpha = 0.35f), 0.6f to Color.Transparent))
            drawRect(Brush.verticalGradient(0f to p.violet.copy(alpha = 0.18f), 0.5f to Color.Transparent))
        } else if (wide) {
            // A wide screen keeps its colour all the way across: it falls away downwards, not into one dark half.
            drawRect(Brush.linearGradient(0f to p.violet.copy(alpha = 0.42f), 0.34f to p.u.copy(alpha = 0.22f), 0.7f to p.graphite.copy(alpha = 0.66f),
                1f to p.graphite.copy(alpha = 0.9f), start = Offset(size.width * 0.3f, 0f), end = Offset(size.width * 0.5f, size.height * 1.05f)))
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
        Image(painterResource(R.drawable.kestrel_mark), null, Modifier.size(size).glow(colours.v.copy(alpha = 0.4f), size * 0.22f, 9.dp))
        Txt("kestrel lab", 21f * (size / 28.dp), weight = 800, lines = 1, shadow = true)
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
        val searchHere = compact || LocalConfiguration.current.let { it.screenWidthDp >= 600 && it.screenWidthDp > it.screenHeightDp }
        if (searchHere && !compact && state.searching) SearchField(state, Modifier.width(300.dp), focus = true)
        BarGlass {
            if (searchHere) BarButton(if (state.searching) Icons.Rounded.Close else Icons.Rounded.Search, if (state.searching) "Close search" else "Search") {
                state.searching = !state.searching
                if (!state.searching) state.query = ""
            }
            BarButton(Icons.Outlined.GridView, "Switch to grid layout") { App.useGrid(true) }
            BarButton(Symbols.Sliders, "Quick menu") { App.quickMenu = true }
            AddButton()
            BarButton(Icons.Outlined.Settings, "Settings") { App.open(Page.Settings) }
        }
    }
}

@Composable
fun AddButton() {
    var open by remember { mutableStateOf(false) }
    val add = rememberAddGames()
    Box {
        BarButton(Icons.Rounded.Add, "Add") { open = true }
        DropdownMenu(open, { open = false }) {
            DropdownMenuItem({ Txt("Add a folder of games", 15f, weight = 600) }, { open = false; add.folder() })
            DropdownMenuItem({ Txt("Add game files", 15f, weight = 600) }, { open = false; add.files() })
            DropdownMenuItem({ Txt("Look for new games", 15f, weight = 600) }, { open = false; Library.rescan() },
                enabled = Library.data.folders.isNotEmpty())
        }
    }
}

@Composable
private fun SearchField(state: HomeState, modifier: Modifier, focus: Boolean = false, behind: GraphicsLayer? = null) {
    val request = remember { FocusRequester() }
    val tall = if (behind != null) 48.dp else 42.dp
    Row((if (behind != null) modifier.floating(behind, tall / 2) else modifier).height(tall).glass(tall / 2, if (behind != null) 0f else 0.22f, lifted = behind == null)
        .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Icon(Icons.Rounded.Search, null, Modifier.size(20.dp), Color.White.copy(alpha = 0.7f))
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
    val scroll = rememberScrollState()
    val side = if (compact) 10.dp else 20.dp
    Row(modifier.horizontalScroll(scroll).padding(horizontal = side, vertical = if (compact) 4.dp else 10.dp),
        horizontalArrangement = Arrangement.spacedBy(if (compact) 8.dp else 10.dp)) {
        DockTile("All", Library.games.size, state.system == null && !state.recent, compact, Modifier.leaving(scroll, side)) { state.choose(null) }
        DockTile("Recently added", Library.games.size, state.recent, compact, Modifier.leaving(scroll, side)) { state.choose(null); state.recent = true }
        for (system in Library.systems) DockTile(system.tag, counts[system] ?: 0, state.system == system, compact, Modifier.leaving(scroll, side)) { state.choose(system) }
    }
}

/** Fades a tile as it leaves the row, instead of letting the edge cut it. Only its layer changes while the row moves. */
private fun Modifier.leaving(scroll: ScrollState, inset: Dp): Modifier = composed {
    val x = remember { mutableFloatStateOf(0f) }
    onPlaced { x.floatValue = it.positionInParent().x }.graphicsLayer {
        val from = inset.toPx() + x.floatValue - scroll.value
        // Faded piece by piece: a layer of its own would cut the tile's glow off square.
        compositingStrategy = CompositingStrategy.ModulateAlpha
        val hidden = max(-from, from + size.width - scroll.viewportSize) / size.width.coerceAtLeast(1f)
        alpha = if (scroll.viewportSize == 0) 1f else (1 - hidden.coerceAtLeast(0f) * 1.6f).coerceIn(0f, 1f)
    }
}

@Composable
private fun DockTile(title: String, count: Int, selected: Boolean, compact: Boolean, modifier: Modifier, action: () -> Unit) {
    val radius = if (compact) 11.dp else 15.dp
    val grown by animateFloatAsState(if (selected && !compact) 1.06f else 1f, moving(spring(0.7f, 500f)), label = "chosen")
    val base = modifier.graphicsLayer { scaleX = grown; scaleY = grown }.tap(radius, action = action)
    val face = if (selected) base.raised(radius, if (compact) 8.dp else 12.dp) else base.glass(radius, dark = 0.3f, lit = true)
    val number = Color.White.copy(alpha = if (selected) 0.85f else 0.7f)
    if (compact) {
        Row(face.height(32.dp).padding(horizontal = 11.dp), Arrangement.spacedBy(5.dp), Alignment.CenterVertically) {
            Txt(title, 13f, weight = 800, lines = 1)
            Txt("$count", 10f, colour = number, lines = 1)
        }
    } else {
        Column(face.widthIn(min = 68.dp).height(52.dp).padding(horizontal = 6.dp), Arrangement.Center, Alignment.CenterHorizontally) {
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
                val width by animateDpAsState(if (on) 18.dp else 6.dp, moving(spring()), label = "dot")
                Canvas(Modifier.size(width, 6.dp).clickable(null, null, onClickLabel = "Bring the game to the front") { select(game) }
                    .semantics { contentDescription = spoken(game); if (on) stateDescription = "In front" }) {
                    val round = CornerRadius(size.height / 2)
                    if (on) drawRoundRect(brand, cornerRadius = round) else drawRoundRect(Color.White.copy(alpha = 0.28f), cornerRadius = round)
                }
            }
        }
    }
}

/** A controller treats the row as one thing: left and right move through it, A plays, Y favourites, X opens the page. */
@Composable
private fun PadRow(picks: List<Game>, state: HomeState, select: (Game) -> Unit, live: Boolean, modifier: Modifier, ring: Boolean = true, content: @Composable () -> Unit) {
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
        // Cinema outlines its front game itself, so the row as a whole has no ring there.
        if (focused && ring) {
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
fun PlayButton(game: Game, modifier: Modifier = Modifier, reachable: Boolean = false, label: String = "Play", grown: Float = 1f,
               action: () -> Unit = { Session.play(game) }) {
    val round = 22.dp * grown
    Row(modifier.tap(round, reachable = reachable, action = action).raised(round).height(round * 2).padding(start = 14.dp * grown, end = 18.dp * grown),
        Arrangement.spacedBy(5.dp, Alignment.CenterHorizontally), Alignment.CenterVertically) {
        Icon(Icons.Rounded.PlayArrow, null, Modifier.size(round), Color.White)
        Txt(label, 16f * grown, weight = 800, lines = 1)
    }
}

@Composable
private fun GameButtons(game: Game, grown: Float = 1f) {
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        PlayButton(game, grown = grown)
        GlassButton(Symbols.Info, "Game page", size = 42.dp * grown, reachable = false) { App.open(Page.GameDetails(game.id)) }
        GlassButton(if (game.favorite) Icons.Rounded.Star else Icons.Rounded.StarBorder, if (game.favorite) "Remove favorite" else "Favorite",
            size = 42.dp * grown, reachable = false) { Library.toggleFavorite(game.id) }
    }
}

/** The console, title, facts and buttons. On a spotlight card they share its lower edge; elsewhere they stand beside the art. */
@Composable
private fun Details(game: Game, size: Float, onCard: Boolean, front: Boolean, grown: Float = 1f) {
    @Composable
    fun words(modifier: Modifier) = Column(modifier, Arrangement.spacedBy(4.dp)) {
        Txt(game.system.label.uppercase(), 11f * grown, weight = 800, spacing = 1.4f, colour = colours.v, lines = 1)
        Txt(game.title, size, weight = 800, lines = 2, shadow = true)
        Txt(facts(game), 12f * grown, weight = 600, colour = Color.White.copy(alpha = 0.66f), lines = 1)
    }
    if (onCard) {
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(14.dp), Alignment.Bottom) {
            words(Modifier.weight(1f))
            if (front) GameButtons(game)
        }
    } else {
        Column(Modifier.widthIn(max = 420.dp * grown).padding(end = 12.dp), Arrangement.spacedBy(14.dp)) {
            words(Modifier)
            GameButtons(game, grown)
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
        if (index >= 0 && index != pager.currentPage) { if (Motion.still) pager.scrollToPage(index) else pager.animateScrollToPage(index) }
        launch { snapshotFlow { pager.currentPage + pager.currentPageOffsetFraction }.collect { if (pager.isScrollInProgress) state.position.snapTo(it.coerceIn(0f, picks.size - 1f)) } }
        snapshotFlow { pager.settledPage }.collect { page -> if (!pager.isScrollInProgress) picks.getOrNull(page)?.let { state.front = it.id } }
    }
    LaunchedEffect(state.front) {
        val index = picks.indexOfFirst { it.id == state.front }
        if (index >= 0 && index != pager.targetPage) { if (Motion.still) pager.scrollToPage(index) else pager.animateScrollToPage(index) }
    }
    // A wheel too: a fast swipe runs past several games, a gentle one moves to the next.
    val wheel = PagerDefaults.flingBehavior(pager, remember {
        object : PagerSnapDistance {
            override fun calculateTargetPage(startPage: Int, suggestedTargetPage: Int, velocity: Float, pageSize: Int, pageSpacing: Int): Int {
                val way = suggestedTargetPage - startPage
                val most = coast(abs(velocity) / max(1, pageSize)).roundToInt().coerceAtLeast(1)
                return startPage + way.coerceIn(-most, most)
            }
        }
    })
    HorizontalPager(pager, Modifier.fillMaxWidth(), flingBehavior = wheel) { page ->
        val game = picks.getOrNull(page) ?: return@HorizontalPager Spacer(Modifier.height(216.dp))
        val shape = RoundedCornerShape(14.dp)
        Row(Modifier.fillMaxWidth().fading {
            val away = abs(pager.currentPage + pager.currentPageOffsetFraction - page).coerceAtMost(1f)
            alpha = 1 - 0.75f * away
            scaleX = if (Motion.still) 1f else 1 - 0.06f * away
            scaleY = scaleX
        }.padding(horizontal = 20.dp, vertical = 6.dp), Arrangement.spacedBy(14.dp), Alignment.Bottom) {
            Box(Modifier.width(136.dp).aspectRatio(PORTRAIT).graphicsLayer {
                rotationY = if (Motion.still) 0f else 5f
                transformOrigin = TransformOrigin(0f, 0.5f)
                cameraDistance = size.width / 0.7f / 72
            }.tap(14.dp, reachable = false, label = spoken(game), hint = "Open the game") { App.open(Page.GameDetails(game.id)) }
                .glow(colours.violet.copy(alpha = 0.5f), 14.dp, 26.dp, 12.dp).glow(Color.Black.copy(alpha = 0.45f), 14.dp, 10.dp, 8.dp)) {
                GameArt(game, Modifier.fillMaxSize().clip(shape).drawWithContent {
                    drawContent()
                    // A glossy sheen, like a real case catching the light.
                    drawRect(Brush.linearGradient(0f to Color.White.copy(alpha = 0.22f), 0.5f to Color.Transparent))
                }.border(1.dp, Brush.linearGradient(listOf(Color.White.copy(alpha = 0.55f), Color.White.copy(alpha = 0.06f))), shape), 900, star = false)
            }
            Column(Modifier.weight(1f), Arrangement.spacedBy(6.dp)) {
                Txt(game.system.label.uppercase(), 11f, weight = 800, spacing = 1.4f, colour = colours.v, lines = 1)
                Txt(game.title, 24f, weight = 800, lines = 2, shadow = true)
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
    // Another console's games fade in together, their glow with them.
    val shown = remember(system) { Animatable(0f) }
    LaunchedEffect(shown) { shown.animateTo(1f, moving(tween(180))) }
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
        bottom = (if (wide) 40.dp else 84.dp) + inset.calculateBottomPadding()),
        verticalArrangement = Arrangement.spacedBy(16.dp), horizontalArrangement = Arrangement.spacedBy(if (wide) 16.dp else 14.dp), userScrollEnabled = live) {
        above()
        item(span = { GridItemSpan(maxLineSpan) }, key = "heading") {
            // The dark shelf begins a little above the first row, and needs its own space under the words.
            Box(Modifier.padding(bottom = if (style == TileStyle.Shelf) 10.dp else 0.dp)) { ShelfHeading(state, games) }
        }
        if (games.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }, key = "none") {
            Txt(if (state.query.isNotEmpty()) "No games match “${state.query}”." else if (state.filter.narrowing) "No games match these filters."
                else if (state.collection != null) "No games in this collection yet. Hold a game to add it." else if (state.favourites) "No favorites here yet." else "No games yet.",
                15f, weight = 600, colour = Color.White.copy(alpha = 0.6f))
        }
        items(games, key = { it.id }, contentType = { "game" }) { game ->
            var menu by remember { mutableStateOf(false) }
            val lit = game.id == front
            // The chosen game stands over its neighbours.
            Box(Modifier.zIndex(if (lit) 1f else 0f).animateItem(fadeInSpec = null, fadeOutSpec = null).graphicsLayer {
                // Faded piece by piece: a layer of its own would cut the tile's glow off square.
                compositingStrategy = CompositingStrategy.ModulateAlpha
                // A tile leaving the screen dims and draws back a little. Only its layer changes while the page scrolls.
                val info = grid.layoutInfo
                val place = info.visibleItemsInfo.firstOrNull { it.key == game.id } ?: return@graphicsLayer run { alpha = shown.value }
                val tall = place.size.height.toFloat()
                // Going under the top it is nearly gone before half of it is hidden; at the bottom it only dims.
                val above = ((-place.offset.y - info.beforeContentPadding) / tall * 2.5f).coerceIn(0f, 1f)
                val below = ((place.offset.y + tall - (info.viewportEndOffset - info.afterContentPadding)) / tall).coerceIn(0f, 1f)
                alpha = (1 - max(0.65f * above, 0.35f * below)) * shown.value
                scaleX = if (Motion.still) 1f else 1 - 0.08f * max(above, below)
                scaleY = scaleX
            }) {
                GameTile(game, style, aspect, mixed = system == null, showsName = !Prefs.hideNames, lit = lit && !App.controller && !state.selecting,
                    modifier = Modifier.tap(14.dp, onLong = { if (state.selecting) state.toggle(game.id) else menu = true }, label = spoken(game),
                        hint = if (state.selecting) "Select" else if (lit || App.controller) "Open the game" else "Show the game in the spotlight") {
                        // A touch shows the game in the spotlight first; a second one, or a controller, opens its page.
                        if (state.selecting) state.toggle(game.id)
                        else if (lit || App.controller) App.open(Page.GameDetails(game.id)) else select(game)
                    })
                if (state.selecting) SelectedMark(game.id in state.selected, Modifier.align(Alignment.TopEnd).padding(6.dp))
                if (menu) GameMenu(game, select = { state.selecting = true; state.selected = setOf(game.id) }) { menu = false }
            }
        }
    }
}

@Composable
private fun ShelfHeading(state: HomeState, games: List<Game>) {
    Column(Modifier.padding(top = 4.dp)) {
        CollectionChips(state.collection, Modifier.padding(bottom = 10.dp)) { state.collection = it; state.picked = null }
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            val collection = Collections.find(state.collection)?.name
            Txt(listOfNotNull(collection, state.system?.label, "Recently added".takeIf { state.recent }).joinToString(" · ").ifEmpty { "All games" }, 19f, Modifier.weight(1f, fill = false), weight = 800, lines = 1)
            Box(Modifier.height(20.dp).background(Color.White.copy(alpha = 0.1f), CircleShape).padding(horizontal = 7.dp), Alignment.Center) {
                Txt("${games.size}", 12f, colour = Color.White.copy(alpha = 0.8f), lines = 1)
            }
            Spacer(Modifier.weight(1f))
            Txt(if (state.recent) "Last added first" else Prefs.sort.label, 12f, weight = 600, colour = Color.White.copy(alpha = 0.5f), lines = 1)
            var menu by remember { mutableStateOf(false) }
            var list by remember { mutableStateOf<String?>(null) }
            Box {
                Box(Modifier.size(38.dp).tap(19.dp) { menu = true }, Alignment.Center) {
                    Icon(Symbols.Filter, "Sort and filter", Modifier.size(24.dp), if (state.favourites || state.filter.narrowing) colours.v else Color.White)
                }
                FilterLists(state, list) { list = null }
                DropdownMenu(menu, { menu = false }) {
                    LibrarySort.entries.forEach { sort ->
                        DropdownMenuItem({ Txt(sort.label, 15f, weight = 600) }, { Prefs.sort = sort; menu = false },
                            trailingIcon = { if (sort == Prefs.sort) Icon(Icons.Rounded.Check, null) })
                    }
                    HorizontalDivider()
                    DropdownMenuItem({ Txt("Favorites only", 15f, weight = 600) }, { state.favourites = !state.favourites; menu = false },
                        trailingIcon = { if (state.favourites) Icon(Icons.Rounded.Check, null) })
                    // Each opens its own list, with what the library's games have.
                    listOf("Genre" to state.genre, "Players" to state.players?.let { "$it+" }, "Decade" to state.decade?.let { "${it}s" }).forEach { (name, now) ->
                        DropdownMenuItem({ Txt(name, 15f, weight = 600) }, { menu = false; list = name },
                            trailingIcon = { Txt(now ?: "Any", 13f, weight = 600, colour = if (now != null) colours.v else Color.White.copy(alpha = 0.5f), lines = 1) })
                    }
                    if (state.favourites || state.filter.narrowing) {
                        HorizontalDivider()
                        DropdownMenuItem({ Txt("Clear filters", 15f, weight = 600) }, { state.clearFilters(); menu = false })
                    }
                }
            }
        }
        if (state.system == null && games.isNotEmpty()) {
            Txt(countLine(games.size, games.mapTo(mutableSetOf()) { it.system }.size), 14f, weight = 600, colour = Color.White.copy(alpha = 0.55f))
        }
        // The Wii's Mii Channel, from the player's own Wii system backup (Settings › System files › Wii).
        if (state.system == com.samgoldsteinm.kestrellab.library.GameSystem.Wii) MiiChannelButton(Modifier.padding(top = 10.dp))
    }
}

/** The genres, player counts or decades the library has, to narrow the shelf to one. */
@Composable
private fun FilterLists(state: HomeState, list: String?, close: () -> Unit) {
    val games = Library.games
    @Composable
    fun <T> entries(values: List<T>, now: T?, label: (T) -> String, set: (T?) -> Unit) {
        DropdownMenuItem({ Txt("Any", 15f, weight = 600) }, { set(null); close() }, trailingIcon = { if (now == null) Icon(Icons.Rounded.Check, null) })
        values.forEach { value ->
            DropdownMenuItem({ Txt(label(value), 15f, weight = 600, lines = 1) }, { set(value); close() },
                trailingIcon = { if (value == now) Icon(Icons.Rounded.Check, null) })
        }
        if (values.isEmpty()) DropdownMenuItem({ Txt("Recognised games fill this in", 13f, weight = 500, colour = Color.White.copy(alpha = 0.6f)) }, close, enabled = false)
    }
    DropdownMenu(list != null, close) {
        when (list) {
            "Genre" -> entries(remember(Library.data) { LibraryFilter.genres(games) }, state.genre, { it }) { state.genre = it }
            "Players" -> entries(remember(Library.data) { LibraryFilter.playerCounts(games) }, state.players, { "$it or more players" }) { state.players = it }
            "Decade" -> entries(remember(Library.data) { LibraryFilter.decades(games) }, state.decade, { "${it}s" }) { state.decade = it }
        }
    }
}

/** A tick on a game being chosen, an empty ring on one that isn't. */
@Composable
private fun SelectedMark(on: Boolean, modifier: Modifier) {
    Box(modifier.size(26.dp).then(if (on) Modifier.raised(13.dp, 6.dp) else Modifier.background(Color.Black.copy(alpha = 0.45f), CircleShape)
        .border(2.dp, Color.White.copy(alpha = 0.85f), CircleShape)), Alignment.Center) {
        if (on) Icon(Icons.Rounded.Check, "Chosen", Modifier.size(18.dp), Color.White)
    }
}

/** While games are being chosen: how many, and what can be done with them together. */
@Composable
private fun SelectionBar(state: HomeState, games: List<Game>, modifier: Modifier) {
    val chosen = state.selected.toList()
    var collections by remember { mutableStateOf(false) }
    Row(modifier.widthIn(max = 640.dp).fillMaxWidth().glass(24.dp, 0.45f).padding(horizontal = 14.dp, vertical = 10.dp),
        Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        Txt(if (chosen.isEmpty()) "Choose games" else "${chosen.size} selected", 15f, Modifier.weight(1f), weight = 800, lines = 1)
        Pill(if (chosen.size == games.size && games.isNotEmpty()) "None" else "All") {
            state.selected = if (chosen.size == games.size) emptySet() else games.mapTo(HashSet()) { it.id }
        }
        if (chosen.isNotEmpty()) {
            Box {
                Pill("Collections") { collections = true }
                DropdownMenu(collections, { collections = false }) { CollectionEntries(chosen) { collections = false } }
            }
            state.collection?.let { id ->
                Pill("Take out") {
                    Collections.remove(chosen, id)
                    App.notice = if (chosen.size == 1) "Taken out of the collection." else "${chosen.size} games taken out of the collection."
                    state.stopSelecting()
                }
            }
        }
        Pill("Done") { state.stopSelecting() }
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
            Txt("It plays ${GameSystem.entries.size} consoles, from the Channel F to the Nintendo DS.", 13f, weight = 500,
                colour = Color.White.copy(alpha = 0.5f))
        }
    }
}

@Composable
fun BrandButton(text: String, modifier: Modifier = Modifier, action: () -> Unit) {
    Box(modifier.tap(16.dp, lift = 1.02f, action = action).height(52.dp).raised(16.dp, 14.dp), Alignment.Center) {
        Txt(text, 17f, weight = 800, lines = 1)
    }
}

@Composable
fun QuietButton(text: String, modifier: Modifier = Modifier, action: () -> Unit) {
    Box(modifier.tap(16.dp, lift = 1.02f, action = action).height(52.dp).glass(16.dp, 0.22f), Alignment.Center) { Txt(text, 16f, lines = 1) }
}
