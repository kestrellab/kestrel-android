package com.samgoldsteinm.kestrellab.ui

import android.util.LruCache
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.samgoldsteinm.kestrellab.Prefs
import com.samgoldsteinm.kestrellab.library.GameSystem
import com.samgoldsteinm.kestrellab.library.Library
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.withContext

/*
 * A small picture of the touch controls in each look, for the list of looks. A console's housing is drawn by the very code
 * the game's touch layer uses (renderSkinPicture), sideways as on a tablet, once, off the main thread, and kept; the glass
 * buttons by the touch layer's own drawing (drawGlassPad), laid out for a sideways tablet and shrunk. Scrolling the list
 * only lays down finished pictures.
 */

private val WIDTH = 96.dp
private val HEIGHT = 60.dp

/** The screen the preview is laid out for, in dp: a sideways tablet, the shape of the preview. */
private const val SCREEN_W = 800f
private const val SCREEN_H = 500f

/** A look drawn: its picture, or none for the glass buttons (drawn live, they cost nothing to keep). */
private class Drawn(val image: ImageBitmap?, val glass: Boolean)

private object LookPictures {
    /** A few dozen pictures of under 100 KB each. */
    val kept = LruCache<String, Drawn>(80)

    /** Two at a time, so a long list doesn't take every core. */
    @OptIn(ExperimentalCoroutinesApi::class)
    val worker = Dispatchers.Default.limitedParallelism(2)
}

/** The look a game follows when it has none of its own: the one in Settings, if its console has it. */
fun settingsLook(system: GameSystem): String {
    val chosen = Prefs.padLook.lowercase()
    return if (lookChoices(system).any { it.id == chosen }) chosen else LOOK_CONSOLE
}

/** The console Settings' previews show: the last one played that has a housing, or the Super NES. */
fun previewSystem(): GameSystem = Library.games.sortedByDescending { it.lastPlayedAt ?: 0L }.asSequence().map { it.system }.distinct()
    .firstOrNull { skinSpec(it) != null } ?: GameSystem.Snes

/** The touch controls of `system` in the look `look`, small. */
@Composable
fun LookPreview(system: GameSystem, look: String) {
    val density = LocalDensity.current
    val width = with(density) { WIDTH.roundToPx() }
    val height = with(density) { HEIGHT.roundToPx() }
    val key = "${system.name}/$look/$width/$height"
    val drawn by produceState(LookPictures.kept.get(key), key) {
        value = LookPictures.kept.get(key) ?: withContext(LookPictures.worker) {
            val place = skinPlacement(system, look, Size(width.toFloat(), height.toFloat()), 0f, 0f, 0f, null)
            val made = if (place == null) Drawn(null, glass = true) else Drawn(runCatching { renderSkinPicture(place) }.getOrNull(), glass = false)
            made.also { LookPictures.kept.put(key, it) }
        }
    }
    val shape = RoundedCornerShape(8.dp)
    // Behind it, a dark screen: what shows through the housing's opening, and what the glass buttons lie over.
    Box(Modifier.size(WIDTH, HEIGHT).clip(shape)
        .background(Brush.verticalGradient(listOf(Color(0xFF1B2030), Color(0xFF07080C))))
        .border(1.dp, Color.White.copy(alpha = 0.12f), shape)) {
        val now = drawn
        when {
            now == null -> {}
            now.image != null -> Image(now.image, null, Modifier.fillMaxSize())
            now.glass -> GlassPreview(system)
        }
    }
}

@Composable
private fun GlassPreview(system: GameSystem) {
    val density = LocalDensity.current
    val measurer = rememberTextMeasurer()
    val brand = colours.brand
    val tint = Prefs.padTint.colour
    val opacity = Prefs.padOpacity
    val px = density.density
    val padSize = Prefs.padSize
    val layout = remember(system, px, padSize) {
        touchLayout(system, IntSize((SCREEN_W * px).toInt(), (SCREEN_H * px).toInt()), 0f, 0f, 0f, SCREEN_H * px, px, padSize)
    }
    // Its own layer: drawn once, not again while the list scrolls.
    Canvas(Modifier.fillMaxSize().graphicsLayer { alpha = opacity }) {
        val shrink = size.width / (SCREEN_W * px)
        withTransform({ scale(shrink, shrink, Offset.Zero) }) {
            drawGlassPad(layout, 0, 0, Offset.Zero, Offset.Zero, measurer, px, density.fontScale, brand, tint)
        }
    }
}
