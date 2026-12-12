package com.samgoldsteinm.kestrellab.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.samgoldsteinm.kestrellab.library.Art
import com.samgoldsteinm.kestrellab.library.Game
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** How the home grid's game tiles stand off the background. */
enum class TileStyle(val label: String, val detail: String) {
    Plain("Plain", "The art on its own."),
    Card("Card stock", "Each game on a solid card with its name."),
    Glow("Own glow", "Each tile glows in its own game's colours."),
    Case("Game case", "A bevelled frame, like a case on a shelf."),
    Shelf("Dark shelf", "The grid sits on a darker panel.");

    val namesBelow get() = this != Plain
}

const val WIDE = 920f / 430f
const val PORTRAIT = 600f / 900f

/** Draws a picture inside the space, whole, or filling it with the edges cut off. */
fun DrawScope.drawPicture(picture: ImageBitmap, fill: Boolean, alpha: Float = 1f, quality: FilterQuality = FilterQuality.Medium) {
    val sx = size.width / picture.width
    val sy = size.height / picture.height
    val scale = if (fill) max(sx, sy) else min(sx, sy)
    val w = picture.width * scale
    val h = picture.height * scale
    clipRect {
        drawImage(picture, dstOffset = IntOffset(((size.width - w) / 2).roundToInt(), ((size.height - h) / 2).roundToInt()),
            dstSize = IntSize(ceil(w).toInt(), ceil(h).toInt()), alpha = alpha, filterQuality = quality)
    }
}

/**
 * A game's cover in any space. Box art that doesn't fit the space is shown whole over its own softened colours; a game
 * without art gets its console's colours, a pattern of its own and its title.
 */
@Composable
fun GameArt(game: Game, modifier: Modifier = Modifier, pixels: Int = 400, title: Boolean = false, mixed: Boolean = true, tag: Boolean = false,
            star: Boolean = true) {
    val cover = Art.cover(game, pixels)
    val field = if (mixed && cover != null) Art.field(game) else null
    val pattern = Art.pattern(game)
    val gradient = game.system.gradient
    val ground = colours.substrate
    Box(modifier) {
        Canvas(Modifier.matchParentSize()) {
            if (cover == null) {
                drawRect(gradient)
                val cell = size.width / Art.PATTERN_WIDTH
                drawImage(pattern, dstSize = IntSize(size.width.roundToInt(), (cell * Art.PATTERN_HEIGHT).roundToInt()),
                    filterQuality = FilterQuality.None, blendMode = BlendMode.Overlay)
                drawRect(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.55f)), size.height / 2, size.height))
            } else {
                val space = size.width / size.height
                val shape = cover.width.toFloat() / cover.height
                val fits = min(space / shape, shape / space)
                if (fits < 0.98f) {
                    drawRect(ground)
                    if (field != null) {
                        drawPicture(field, fill = true)
                        drawRect(Color.Black.copy(alpha = 0.24f))
                    }
                }
                // Close enough to the space's shape: fill it rather than leave a thin edge.
                drawPicture(cover, fill = fits > 0.94f)
            }
        }
        if (cover == null && title || tag) {
            Column(Modifier.align(Alignment.BottomStart).padding(10.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                if (tag || title) SystemTag(game.system.tag)
                if (cover == null && title) Txt(game.title, 15f, lines = 3)
            }
        }
        if (star && game.favorite) {
            Box(Modifier.align(Alignment.TopEnd).padding(8.dp).background(Color.Black.copy(alpha = 0.45f), CircleShape).padding(6.dp)) {
                Icon(Icons.Rounded.Star, "Favorite", Modifier.size(14.dp), Color.White)
            }
        }
    }
}

@Composable
fun SystemTag(tag: String) {
    Txt(tag, 10f, Modifier.background(Color.Black.copy(alpha = 0.55f), RoundedCornerShape(5.dp)).padding(horizontal = 6.dp, vertical = 2.dp), 700)
}

private fun edge(top: Float, bottom: Float) =
    Brush.verticalGradient(listOf(Color.White.copy(alpha = top), Color.White.copy(alpha = bottom)))

/** One game in the home grid, in the chosen tile style. */
@Composable
fun GameTile(game: Game, style: TileStyle, aspect: Float, mixed: Boolean, showsName: Boolean, lit: Boolean, modifier: Modifier = Modifier) {
    val accent = colours.v

    @Composable
    fun art(radius: Dp, extra: Modifier = Modifier) {
        // A cover that is missing says which game it is on itself; the styles with a name below say it there.
        GameArt(game, Modifier.fillMaxWidth().aspectRatio(aspect).clip(RoundedCornerShape(radius)).then(extra), title = !style.namesBelow && showsName,
            mixed = mixed)
    }

    @Composable
    fun names() {
        if (!showsName) return
        Column(Modifier.fillMaxWidth().padding(horizontal = 3.dp), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Txt(game.title, 12f, lines = 1)
            Txt(game.system.tag, 9f, weight = 800, spacing = 0.8f, lines = 1,
                colour = if (style == TileStyle.Card) accent else Color.White.copy(alpha = 0.5f))
        }
    }

    when (style) {
        TileStyle.Plain -> Box(modifier.ring(lit, 12.dp, 3.dp).glow(Color.Black.copy(alpha = 0.35f), 12.dp, 6.dp, 4.dp)) {
            art(12.dp, if (lit) Modifier else Modifier.border(0.5.dp, Color.White.copy(alpha = 0.12f), RoundedCornerShape(12.dp)))
        }
        TileStyle.Card -> Column(
            modifier.ring(lit, 15.dp, 3.dp).glow(Color.Black.copy(alpha = 0.55f), 15.dp, 11.dp, 9.dp)
                .clip(RoundedCornerShape(15.dp))
                .background(Brush.verticalGradient(listOf(Color(0xFF292929), Color(0xFF121212))))
                .background(accent.copy(alpha = 0.06f))
                .border(1.dp, Brush.verticalGradient(0f to Color.White.copy(alpha = 0.18f), 0.5f to Color.Transparent), RoundedCornerShape(15.dp))
                .padding(start = 6.dp, end = 6.dp, top = 6.dp, bottom = 9.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)) {
            art(10.dp)
            names()
        }
        TileStyle.Glow -> Column(modifier, verticalArrangement = Arrangement.spacedBy(7.dp)) {
            val field = Art.field(game)
            Box(Modifier.drawWithContent {
                // The art's own colours, spread out beneath the tile.
                if (field != null) {
                    val grow = 14.dp.toPx()
                    val down = 12.dp.toPx()
                    val rings = 5
                    for (i in rings downTo 1) {
                        val out = grow * i / rings
                        val corner = androidx.compose.ui.graphics.Path().apply {
                            addRoundRect(androidx.compose.ui.geometry.RoundRect(-out, down - out, size.width + out, size.height + down + out,
                                androidx.compose.ui.geometry.CornerRadius(12.dp.toPx() + out)))
                        }
                        drawContext.canvas.save()
                        drawContext.canvas.clipPath(corner)
                        drawImage(field, dstOffset = IntOffset(-out.roundToInt(), (down - out).roundToInt()),
                            dstSize = IntSize((size.width + 2 * out).roundToInt(), (size.height + 2 * out).roundToInt()), alpha = 0.26f)
                        drawContext.canvas.restore()
                    }
                }
                drawContent()
            }.ring(lit, 12.dp, 3.dp).glow(Color.Black.copy(alpha = 0.5f), 12.dp, 5.dp, 3.dp)) {
                art(12.dp, Modifier.border(1.dp, Color.White.copy(alpha = 0.35f), RoundedCornerShape(12.dp)))
            }
            names()
        }
        TileStyle.Case -> Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Box(Modifier.ring(lit, 14.dp, 3.dp).glow(Color.Black.copy(alpha = 0.65f), 14.dp, 11.dp, 10.dp).clip(RoundedCornerShape(14.dp))
                .background(Brush.linearGradient(0f to Color(0xFF6A6C74), 0.45f to Color(0xFF2A2C33), 1f to Color(0xFF0B0C10)))
                .padding(5.dp)) {
                art(9.dp, Modifier.border(1.dp, Color.Black.copy(alpha = 0.5f), RoundedCornerShape(9.dp)).drawWithContent {
                    drawContent()
                    drawRect(Brush.linearGradient(0f to Color.White.copy(alpha = 0.22f), 0.35f to Color.Transparent,
                        start = Offset.Zero, end = Offset(size.width, size.height)), size = Size(size.width, size.height))
                })
            }
            names()
        }
        TileStyle.Shelf -> Column(modifier, verticalArrangement = Arrangement.spacedBy(7.dp)) {
            Box(Modifier.ring(lit, 12.dp, 3.dp).glow(Color.Black.copy(alpha = 0.8f), 12.dp, 8.dp, 8.dp)) {
                art(12.dp, Modifier.border(1.dp, Color.White.copy(alpha = 0.16f), RoundedCornerShape(12.dp)))
            }
            names()
        }
    }
}

/** A card on the "Jump back in" deck: the art, a lit edge, and a dark layer for cards further back. */
@Composable
fun DeckArt(game: Game, radius: Dp, modifier: Modifier = Modifier, pixels: Int = 900, dim: () -> Float = { 0f }) {
    GameArt(game, modifier.clip(RoundedCornerShape(radius)).border(1.dp, edge(0.38f, 0.06f), RoundedCornerShape(radius)).drawWithContent {
        drawContent()
        val dark = dim()
        if (dark > 0f) drawRect(Color.Black, alpha = dark.coerceAtMost(1f))
    }, pixels = pixels, star = false)
}
