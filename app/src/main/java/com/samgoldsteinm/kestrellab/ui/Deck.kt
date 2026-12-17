package com.samgoldsteinm.kestrellab.ui

import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.spring
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.samgoldsteinm.kestrellab.library.Art
import com.samgoldsteinm.kestrellab.library.Game
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** The sideways "Jump back in" layouts. */
enum class DeckStyle(val label: String, val detail: String) {
    Spotlight("Spotlight row", "The front card in the middle, its neighbours angled either side."),
    Stacks("Book stacks", "Earlier games stacked behind, the next ones waiting on the right."),
    Cinema("Cinema", "The game's art fills the top, the others on a filmstrip."),
    Spines("Spines", "The others stand as spines; the chosen one opens out.")
}

/** How much of a large screen there is: 0 on a phone held sideways, 1 on a tablet, where Cinema's words and films grow. */
fun roomy(scale: Float) = ((scale - 1f) / 0.25f).coerceIn(0f, 1f)

private fun mix(a: Float, b: Float, t: Float) = a + (b - a) * t

/** Runs the deck to a game with the iPhone's spring. */
suspend fun Animatable<Float, AnimationVector1D>.settle(target: Int) {
    if (Motion.still) snapTo(target.toFloat()) else animateTo(target.toFloat(), spring(0.86f, 158f, 0.001f))
}

/** How many more games the wheel turns when let go at `speed` games a second: a gentle swipe hardly any, a fast one many. */
fun coast(speed: Float): Float = speed.coerceIn(-16f, 16f).let { it * (0.2f + 0.02f * abs(it)) }

/** The game a wheel let go at `at` stops on, having been taken hold of at `from`. A short but clear swipe moves one. */
fun landing(from: Float, at: Float, speed: Float, count: Int): Int {
    val start = from.roundToInt()
    val moved = at - from
    val end = (at + coast(speed)).roundToInt()
    val target = when {
        end != start -> end
        moved > 0.02f && speed > 1f || moved > 0.2f && speed > -0.5f -> start + 1
        moved < -0.02f && speed < -1f || moved < -0.2f && speed < 0.5f -> start - 1
        else -> start
    }
    return target.coerceIn(0, max(0, count - 1))
}

/** Lets the wheel run on to a game from the speed the finger left it at, slowing evenly all the way. */
private suspend fun Animatable<Float, AnimationVector1D>.spin(target: Int, speed: Float) {
    if (Motion.still) return snapTo(target.toFloat())
    val way = target - value
    // A spring without bounce slows like a wheel does when its pull matches the speed it starts at.
    val pull = if (way * speed > 0) (speed / way).coerceIn(if (abs(way) < 1.5f) 5f else 2f, 12.5f) else 9f
    animateTo(target.toFloat(), spring(1f, pull * pull, 0.001f), if (way * speed > 0) speed else 0f)
}

/**
 * The row as a wheel: it follows the finger over any number of games, and runs on when let go, further the faster the
 * swipe was. A finger put down while it turns stops it.
 */
fun Modifier.swipeGames(position: Animatable<Float, AnimationVector1D>, count: Int, scope: CoroutineScope,
                        settled: (Int) -> Unit) = pointerInput(count) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        val caught = abs(position.velocity) > 0.8f
        if (caught) {
            down.consume() // it stops the wheel, and presses nothing
            scope.launch { position.stop() }
        }
        // The same touch on its way back up: the card under the finger has taken it by now, for a press. Waiting for a
        // swipe any earlier, that would look like somebody else's.
        awaitPointerEvent()
        val first = awaitHorizontalTouchSlopOrCancellation(down.id) { change, _ -> change.consume() }
        if (first == null) {
            if (caught) {
                val target = position.value.roundToInt().coerceIn(0, max(0, count - 1))
                scope.launch { position.settle(target) }
                settled(target)
            }
            return@awaitEachGesture
        }
        val step = max(size.width * 0.45f, 180.dp.toPx())
        val last = (count - 1).toFloat()
        val start = position.value
        var at = start
        val speed = VelocityTracker()
        var moved = 0f
        speed.addPosition(first.uptimeMillis, first.position)
        horizontalDrag(first.id) { change ->
            moved += change.positionChange().x
            speed.addPosition(change.uptimeMillis, change.position)
            change.consume()
            at = (start - moved / step).coerceIn(-0.3f, last + 0.3f)
            val to = at
            scope.launch { position.snapTo(to) }
        }
        val rate = -speed.calculateVelocity().x / step
        val target = landing(start, at, rate, count)
        scope.launch { position.spin(target, rate.coerceIn(-16f, 16f)) }
        settled(target)
    }
}

/**
 * The deck itself. `position` is where it is, in games (1.4 is 40% of the way from the second to the third), and every
 * card's place, size, angle and order is worked out from it. Moving it only places the cards again: nothing is built or
 * measured anew, except Spines, whose cards change width.
 */
@Composable
fun Deck(style: DeckStyle, games: List<Game>, position: () -> Float, current: Int, scale: Float, modifier: Modifier = Modifier,
         info: @Composable (Game, Float, Boolean) -> Unit, open: (Game) -> Unit, select: (Int) -> Unit) {
    if (games.isEmpty()) return
    when (style) {
        DeckStyle.Spotlight -> SpotlightRow(games, position, current, scale, modifier, info, open, select)
        DeckStyle.Stacks -> Stacks(games, position, current, scale, modifier, info, open, select)
        DeckStyle.Cinema -> Cinema(games, position, current, scale, modifier, info, open, select)
        DeckStyle.Spines -> Spines(games, position, current, scale, modifier, info, open, select)
    }
}

/** How settled the deck is on the game whose details are shown: 1 on it, 0 towards the next, so they fade out and back in. */
private fun settled(position: Float, current: Int, quick: Float = 2.4f) =
    if (position.roundToInt() != current) 0f else max(0f, 1 - abs(position - current) * quick)

/** A card that a finger can press. A controller drives the deck as a whole, so the cards themselves are skipped. */
@Composable
private fun Modifier.card(index: Int, current: Int, game: Game, open: (Game) -> Unit, select: (Int) -> Unit) =
    focusProperties { canFocus = false }.semantics { contentDescription = spoken(game) }
        .clickable(null, null, onClickLabel = if (index == current) "Open the game" else "Bring the game to the front") { if (index == current) open(game) else select(index) }

// ---- Spotlight row ---------------------------------------------------------------------------------------------------

/** The front card in the middle with its details and buttons; its neighbours tucked behind, turned away in depth. */
@Composable
private fun SpotlightRow(games: List<Game>, position: () -> Float, current: Int, scale: Float, modifier: Modifier,
                         info: @Composable (Game, Float, Boolean) -> Unit, open: (Game) -> Unit, select: (Int) -> Unit) {
    val violet = colours.violet
    Layout(content = {
        games.forEachIndexed { index, game ->
            key(game.id) {
                Box(Modifier.glow(violet.copy(alpha = 0.4f), 22.dp, 26.dp, 12.dp).glow(Color.Black.copy(alpha = 0.45f), 22.dp, 14.dp, 10.dp)) {
                    DeckArt(game, 22.dp, Modifier.fillMaxSize().card(index, current, game, open, select)) {
                        min(1f, abs(index - position()) * 0.56f) * 0.3f
                    }
                    // Darker only where the words are, and only on the card that shows them.
                    Spacer(Modifier.fillMaxSize().graphicsLayer { alpha = max(0f, 1 - abs(index - position()) * 1.8f) }.clip(RoundedCornerShape(22.dp))
                        .wash(Brush.verticalGradient(0.42f to Color.Transparent, 0.7f to Color.Black.copy(alpha = 0.5f), 1f to Color.Black.copy(alpha = 0.8f))))
                    // Only the game in front has its words: on a card tucked behind it they would be cut off.
                    Box(Modifier.align(Alignment.BottomStart).fading { alpha = max(0f, 1 - abs(index - position()) * 1.8f) }.padding(16.dp)) { info(game, 20f * min(scale, 1.2f), index == current) }
                }
            }
        }
    }, modifier) { cards, space ->
        val w = space.maxWidth.toFloat()
        val h = space.maxHeight.toFloat()
        val gap = 26.dp.toPx()
        val tall = h - 16.dp.toPx()
        // As tall as wide art would be, but narrower, so a cover fills more of it. A phone's keeps the width its words need.
        val full = min((w * 0.5f).coerceIn(min(340.dp.toPx(), w), 620.dp.toPx() * scale), tall * WIDE)
        val ch = full / WIDE
        val cw = max(ch * 1.85f, min(full, 400.dp.toPx()))
        val placed = cards.map { it.measure(Constraints.fixed(cw.roundToInt(), ch.roundToInt())) }
        layout(space.maxWidth, space.maxHeight) {
            val at = position()
            placed.forEachIndexed { index, card ->
                val d = index - at
                if (abs(d) > 3.2f) return@forEachIndexed
                val v = (d * 0.56f).coerceIn(-1f, 1f)
                val x = w / 2 - cw / 2 + d * (cw + gap) - v * (gap + cw * 0.3f)
                card.placeWithLayer(x.roundToInt(), ((h - ch) / 2).roundToInt(), zIndex = -abs(d)) {
                    // Removed animations: the cards stand flat, side by side, as on the iPhone with Reduce Motion.
                    rotationY = if (Motion.still) 0f else -v * 36
                    scaleX = if (Motion.still) 1f else 1 - abs(v) * 0.2f
                    scaleY = scaleX
                    cameraDistance = 2 * cw / 72
                    compositingStrategy = CompositingStrategy.ModulateAlpha
                    alpha = (3.2f - abs(d)).coerceIn(0f, 1f)
                }
            }
        }
    }
}

// ---- Book stacks -----------------------------------------------------------------------------------------------------

private class StackPlace(val x: Float, val y: Float, val scale: Float, val angle: Float, val dim: Float, val opacity: Float, val z: Float)

/** Where a card sits `d` games from the front: behind it (d < 0), crossing to it (0 < d < 1), or on the right stack. */
private fun stackPlace(d: Float, x0: Float, y0: Float, rx: Float, small: Float, dp: Float): StackPlace {
    fun left(k: Float) = StackPlace(x0 - k * 14 * dp, y0 - k * 10 * dp, 1 - k * 0.03f, 0f, min(k, 4f) * 0.13f,
        if (k <= 3) 1f else max(0f, 4 - k), 100 - k * 10)
    fun right(j: Float) = StackPlace(rx + j * 22 * dp, y0 + (22 - j * 12) * dp, small * (1 - j * 0.05f), -28f, 0.05f + min(j, 4f) * 0.15f,
        if (j <= 3) 1f else max(0f, 4 - j), 50 - j * 10)
    if (d <= 0) return left(-d)
    if (d >= 1) return right(d - 1)
    val a = left(0f)
    val b = right(0f)
    return StackPlace(mix(a.x, b.x, d), mix(a.y, b.y, d), mix(a.scale, b.scale, d), b.angle * d, b.dim * d, 1f, 110f)
}

@Composable
private fun Stacks(games: List<Game>, position: () -> Float, current: Int, scale: Float, modifier: Modifier,
                   info: @Composable (Game, Float, Boolean) -> Unit, open: (Game) -> Unit, select: (Int) -> Unit) {
    Layout(content = {
        Box(Modifier.fading { alpha = settled(position(), current, 5f) }) { info(games[current], 24f * min(scale, 1.3f), true) }
        Box(Modifier.graphicsLayer { alpha = if (current < games.lastIndex) settled(position(), current) else 0f }) {
            Txt("UP NEXT ›", 10f * scale, weight = 800, spacing = 1.5f, colour = Color.White.copy(alpha = 0.55f))
        }
        games.forEachIndexed { index, game ->
            key(game.id) {
                Box(Modifier.glow(Color.Black.copy(alpha = 0.5f), 16.dp, 14.dp, 10.dp)) {
                    DeckArt(game, 16.dp, Modifier.fillMaxSize().card(index, current, game, open, select)) {
                        stackPlace(index - position(), 0f, 0f, 0f, 1f, 1f).dim
                    }
                }
            }
        }
    }, modifier) { parts, space ->
        val dp = density * scale
        val w = space.maxWidth.toFloat()
        val cw = min(w * 0.34f, 330 * dp)
        val ch = cw * 9 / 16
        val x0 = (20 + 3 * 14) * dp
        val y0 = 44 * dp
        val small = 0.58f
        val rx = w - cw * small - (3 * 22 + 28) * dp
        val infoX = x0 + cw + 26 * dp
        val words = parts[0].measure(Constraints(maxWidth = max(160 * dp, rx - infoX - 18 * dp).roundToInt()))
        val next = parts[1].measure(Constraints())
        val cards = parts.drop(2).map { it.measure(Constraints.fixed(cw.roundToInt(), ch.roundToInt())) }
        layout(space.maxWidth, space.maxHeight) {
            val at = position()
            cards.forEachIndexed { index, card ->
                val d = index - at
                if (abs(d) >= 4.2f) return@forEachIndexed
                val t = stackPlace(d, x0, y0, rx, small, dp)
                // Sized from its corner, but turned about the middle of its left edge, so both far corners draw in alike.
                card.placeWithLayer(t.x.roundToInt(), (t.y - (1 - t.scale) * ch / 2).roundToInt(), zIndex = t.z) {
                    transformOrigin = TransformOrigin(0f, 0.5f)
                    scaleX = t.scale
                    scaleY = t.scale
                    rotationY = if (Motion.still) 0f else t.angle
                    cameraDistance = 2 * cw / 72
                    compositingStrategy = CompositingStrategy.ModulateAlpha
                    alpha = t.opacity
                }
            }
            // Over the stacks, but under the card that is crossing between them.
            words.place(infoX.roundToInt(), (y0 + 8 * dp).roundToInt(), 105f)
            next.place((rx + 4 * dp).roundToInt(), min(y0 + ch * small + 54 * dp, space.maxHeight - next.height - 2 * dp).roundToInt(), 105f)
        }
    }
}

// ---- Cinema ----------------------------------------------------------------------------------------------------------

/** The art fills the screen behind (Backdrop draws it); here are its details and the filmstrip of the others. */
@Composable
private fun Cinema(games: List<Game>, position: () -> Float, current: Int, scale: Float, modifier: Modifier,
                   info: @Composable (Game, Float, Boolean) -> Unit, open: (Game) -> Unit, select: (Int) -> Unit) {
    val brand = colours.brand
    val growth = 0.04f
    Layout(content = {
        Box(Modifier.fading { alpha = settled(position(), current) }) { info(games[current], 28f * min(scale, 1.4f) * mix(1f, 1.2f, roomy(scale)), true) }
        games.forEachIndexed { index, game ->
            key(game.id) {
                Box(Modifier.glow(Color.Black.copy(alpha = 0.45f), 12.dp, 8.dp, 5.dp).drawWithCache {
                    val out = 4.dp.toPx()
                    val line = 2.dp.toPx()
                    onDrawWithContent {
                        drawContent()
                        val near = max(0f, 1 - abs(index - position()))
                        if (near > 0) drawRoundRect(brand, Offset(line / 2 - out, line / 2 - out), Size(size.width + 2 * out - line, size.height + 2 * out - line),
                            CornerRadius(14.dp.toPx()), near, Stroke(line))
                    }
                }) {
                    DeckArt(game, 12.dp, Modifier.fillMaxSize().card(index, current, game, open, select), if (roomy(scale) > 0f) 900 else 400) {
                        (1 - max(0f, 1 - abs(index - position()))) * 0.12f
                    }
                }
            }
        }
    }, modifier) { parts, space ->
        val dp = density * scale
        val w = space.maxWidth.toFloat()
        val h = space.maxHeight.toFloat()
        val grown = mix(1f, 1.4f, roomy(scale))
        val tw = 123 * dp * grown
        val th = 69 * dp * grown
        val gap = 12 * dp
        val words = parts[0].measure(Constraints(maxWidth = (w * 0.44f).roundToInt()))
        val films = parts.drop(1).map { it.measure(Constraints.fixed(tw.roundToInt(), th.roundToInt())) }
        layout(space.maxWidth, space.maxHeight) {
            words.place((20 * density).roundToInt(), min(h * 0.2f, h - words.height - 14 * dp).coerceAtLeast(0f).roundToInt())
            val at = position()
            films.forEachIndexed { index, film ->
                val d = index - at
                if (abs(d) >= 7) return@forEachIndexed
                val near = max(0f, 1 - abs(d))
                // The front one is a little larger and ringed: those after it move over by as much.
                val room = d.coerceIn(0f, 1f) * (tw * growth + 4 * dp * (1 + growth))
                film.placeWithLayer((w * 0.5f + d * (tw + gap) + room).roundToInt(), (h - th - 18 * dp).roundToInt()) {
                    transformOrigin = TransformOrigin(0f, 1f)
                    scaleX = 1 + growth * near
                    scaleY = scaleX
                    compositingStrategy = CompositingStrategy.ModulateAlpha
                    alpha = if (d < -0.4f) max(0f, 1 + (d + 0.4f) * 2.5f) else 1f
                }
            }
        }
    }
}

// ---- Spines ----------------------------------------------------------------------------------------------------------

/**
 * Where each book stands, with the shelf open at `at`: the one closing gives its width to the one opening, and nothing
 * else moves. A shelf longer than the screen also slides a little, evenly from its beginning to its end.
 */
fun shelf(count: Int, at: Float, spine: Float, gap: Float, open: Float, room: Float): List<Pair<Float, Float>> {
    val total = open + (count - 1) * (spine + gap)
    var x = if (count > 1) -max(0f, total - room) * at / (count - 1) else 0f
    return List(count) { i ->
        val width = spine + (open - spine) * max(0f, 1 - abs(i - at))
        (x to width).also { x += width + gap }
    }
}

/** The open book's size, and its cover's: the cover stands whole at the left, the words beside it. */
private class OpenBook(val size: IntSize, shape: Float?, gap: Float, buttons: Float) {
    /** Nothing for a game without a cover, whose pattern fills the book. */
    val cover = if (shape == null) 0f else min(size.width.toFloat(), size.height * shape)
    /** What the closed book shows the middle of. */
    val middle = if (shape == null) size.width / 2f else cover / 2
    val words = (size.width - cover - gap).coerceIn(min(buttons, size.width * 0.6f), size.width * 0.66f)
}

/** A picture always as large as the open book, seen through a book as wide as it is now: opening it uncovers more. */
private fun Modifier.uncovered(book: () -> OpenBook) = layout { picture, space ->
    val open = book()
    val width = max(space.maxWidth, open.size.width)
    val placed = picture.measure(Constraints.fixed(width, space.maxHeight))
    layout(space.maxWidth, space.maxHeight) {
        placed.place(-(open.middle - space.maxWidth / 2f).coerceIn(0f, (width - space.maxWidth).toFloat()).roundToInt(), 0)
    }
}

/** Words set once, for the open book, so they don't wrap again while it closes. */
private fun Modifier.unsqueezed(book: () -> OpenBook) = layout { words, space ->
    val room = book().words.roundToInt()
    val placed = words.measure(Constraints(maxWidth = room, maxHeight = space.maxHeight))
    val width = min(room, space.maxWidth)
    layout(width, placed.height) { placed.place(width - room, 0) }
}

/** The others stand as slim spines with their titles up them; the chosen one opens out like a book off the shelf. */
@Composable
private fun Spines(games: List<Game>, position: () -> Float, current: Int, scale: Float, modifier: Modifier,
                   info: @Composable (Game, Float, Boolean) -> Unit, open: (Game) -> Unit, select: (Int) -> Unit) {
    fun openness(index: Int) = max(0f, 1 - abs(index - position()))
    var opened by remember { mutableStateOf(IntSize.Zero) }
    Layout(content = {
        games.forEachIndexed { index, game ->
            key(game.id) {
                val shape = Art.cover(game, 900, Art.fitting(game.id, if (opened.height > 0) opened.width.toFloat() / opened.height else 0f))?.let { it.width.toFloat() / it.height }
                val space = with(LocalDensity.current) { 18.dp.toPx() }
                val buttons = with(LocalDensity.current) { 220.dp.toPx() }
                val book = { OpenBook(opened, shape, space, buttons) }
                Box(Modifier.glow(Color.Black.copy(alpha = 0.5f), 16.dp, 12.dp, 8.dp).clip(RoundedCornerShape(16.dp))) {
                    DeckArt(game, 16.dp, Modifier.fillMaxSize().card(index, current, game, open, select),
                        inside = Modifier.uncovered(book), left = true) { (1 - openness(index)) * 0.35f }
                    Spacer(Modifier.fillMaxSize().graphicsLayer { alpha = openness(index) }.drawBehind {
                        // Only under the words: the cover keeps its own colours.
                        val open = book()
                        val from = min(if (open.cover > 0) open.cover else size.width, size.width - open.words - space).coerceAtLeast(0f)
                        drawRect(Brush.horizontalGradient(0f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.5f), startX = from, endX = from + space))
                    })
                    // The title up the spine, read from the bottom as on a book.
                    Box(Modifier.align(Alignment.CenterStart).graphicsLayer { alpha = max(0f, 1 - openness(index) * 2.5f) }) {
                        Upwards(scale) { Txt(game.title, 12f * scale, weight = 800, lines = 1, shadow = true) }
                    }
                    if (index == current) {
                        Box(Modifier.align(Alignment.CenterEnd).fading { alpha = ((openness(index) - 0.6f) / 0.4f).coerceIn(0f, 1f).let { it * it } }.unsqueezed(book)) {
                            info(game, 21f * min(scale, 1.3f), true)
                        }
                    }
                }
            }
        }
    }, modifier) { cards, space ->
        val dp = density * scale
        val at = position()
        val spine = 44 * dp
        val gap = 8 * dp
        val wide = min(space.maxWidth * 0.54f, 470 * dp)
        val h = space.maxHeight - 10 * density
        val side = 20 * density
        IntSize(wide.roundToInt(), h.roundToInt()).let { if (opened != it) opened = it }
        val books = shelf(cards.size, at, spine, gap, wide, space.maxWidth - 2 * side)
        val placed = cards.mapIndexed { i, card -> card.measure(Constraints.fixed(books[i].second.roundToInt(), h.roundToInt())) }
        layout(space.maxWidth, space.maxHeight) {
            placed.forEachIndexed { i, card ->
                val x = books[i].first + side
                if (x + books[i].second > -40 && x < space.maxWidth + 40) card.placeWithLayer(x.roundToInt(), (4 * density).roundToInt())
            }
        }
    }
}

/** Turns its content a quarter turn, in a column as wide as a spine. */
@Composable
private fun Upwards(scale: Float, content: @Composable () -> Unit) {
    Layout(content) { parts, space ->
        val room = (space.maxHeight - 28.dp.roundToPx()).coerceAtLeast(0)
        val text = parts[0].measure(Constraints(maxWidth = room))
        val column = (44.dp.toPx() * scale).roundToInt().coerceAtLeast(text.height)
        layout(column, space.maxHeight) {
            // From the bottom of the spine, turned about its own middle.
            val middle = space.maxHeight - 14.dp.roundToPx() - text.width / 2
            text.placeWithLayer(column / 2 - text.width / 2, middle - text.height / 2) { rotationZ = -90f }
        }
    }
}
