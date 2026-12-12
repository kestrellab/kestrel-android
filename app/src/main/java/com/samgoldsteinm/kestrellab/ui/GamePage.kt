package com.samgoldsteinm.kestrellab.ui

import android.text.format.DateUtils
import android.text.format.Formatter
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarBorder
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.samgoldsteinm.kestrellab.App
import com.samgoldsteinm.kestrellab.emulation.SaveState
import com.samgoldsteinm.kestrellab.emulation.SaveStates
import com.samgoldsteinm.kestrellab.emulation.Session
import com.samgoldsteinm.kestrellab.library.Art
import com.samgoldsteinm.kestrellab.library.Game
import com.samgoldsteinm.kestrellab.library.Library
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** A game's own page: its cover, its facts, its saves, and everything that can be done with it. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun GamePage(id: String) {
    val game = Library.game(id) ?: return
    val saves = rememberSaves(game)
    val cover = rememberCoverPicker(game)
    val start = remember { FocusRequester() }
    var renaming by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf(false) }
    val field = Art.field(game)
    val p = colours

    Canvas(Modifier.fillMaxSize()) {
        drawRect(p.graphite)
        field?.let { drawPicture(it, fill = true, alpha = 0.6f) }
        drawRect(Brush.verticalGradient(listOf(p.violet.copy(alpha = 0.25f), p.graphite.copy(alpha = 0.8f), p.graphite)))
    }
    BoxWithConstraints(Modifier.fillMaxSize().windowInsetsPadding(barInsets())) {
        val wide = maxWidth > 620.dp
        val tall = maxHeight
        val across = maxWidth
        val aspect = game.system.boxAspect

        @Composable
        fun art(width: Dp) {
            val shape = RoundedCornerShape(16.dp)
            GameArt(game, Modifier.width(width).aspectRatio(aspect).glow(Color.Black.copy(alpha = 0.5f), 16.dp, 18.dp, 12.dp)
                .clip(shape).border(1.dp, Color.White.copy(alpha = 0.2f), shape), 900, title = true, star = false)
        }

        @Composable
        fun details(modifier: Modifier) = Column(modifier, Arrangement.spacedBy(12.dp)) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Txt(game.system.label.uppercase(), 12f, weight = 800, spacing = 1.4f, colour = p.v)
                Txt(game.title, if (wide) 32f else 26f, weight = 800)
                Txt(facts(game), 14f, weight = 600, colour = Color.White.copy(alpha = 0.66f))
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp),
                itemVerticalAlignment = Alignment.CenterVertically) {
                val left = saves.firstOrNull { it.automatic }
                PlayButton(game, Modifier.focusRequester(start), reachable = true, label = if (left != null) "Continue" else "Play")
                if (left != null) Pill("Start again") { Session.play(game, fresh = true) }
                GlassButton(if (game.favorite) Icons.Rounded.Star else Icons.Rounded.StarBorder,
                    if (game.favorite) "Remove favorite" else "Favorite") { Library.toggleFavorite(game.id) }
            }
            if (saves.isNotEmpty()) {
                Txt("Saves", 18f, weight = 800, modifier = Modifier.padding(top = 10.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    saves.forEach { save -> SaveTile(save) { Session.play(game, save) } }
                }
            }
            Txt("Game", 18f, weight = 800, modifier = Modifier.padding(top = 10.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Pill("Choose a cover", action = cover)
                Pill("Look for its cover again") { Art.lookAgain(game) }
                Pill("Rename") { renaming = true }
                Pill("Remove from library") { removing = true }
            }
            val context = LocalContext.current
            Txt("${game.fileName}  ·  ${Formatter.formatShortFileSize(context, game.size)}", 12f, weight = 500,
                colour = Color.White.copy(alpha = 0.45f), lines = 2)
        }

        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 8.dp)) {
            GlassButton(Icons.AutoMirrored.Rounded.ArrowBack, "Back") { App.back() }
            Spacer(Modifier.height(14.dp))
            if (wide) {
                Row(horizontalArrangement = Arrangement.spacedBy(32.dp)) {
                    art(minOf(across * 0.36f, (tall - 90.dp) * aspect, 420.dp))
                    details(Modifier.weight(1f))
                }
            } else {
                art(minOf(across * 0.62f, 260.dp))
                Spacer(Modifier.height(20.dp))
                details(Modifier.fillMaxWidth())
            }
            Spacer(Modifier.height(24.dp))
        }
    }
    if (App.controller) LaunchedEffect(Unit) { runCatching { start.requestFocus() } }
    PadKeys { key -> (key == PadKey.Favorite).also { if (it) Library.toggleFavorite(game.id) } }
    if (renaming) RenameDialog(game) { renaming = false }
    if (removing) RemoveDialog(game) { removing = false }
}

/** The game's saves, newest first, looked up again whenever one is written or removed. */
@Composable
fun rememberSaves(game: Game): List<SaveState> {
    val saves by produceState(emptyList<SaveState>(), game.id, Session.savesChanged) {
        value = withContext(Dispatchers.IO) { SaveStates.list(game.id) }
    }
    return saves
}

@Composable
fun SaveTile(save: SaveState, width: Dp = 168.dp, onLong: (() -> Unit)? = null, action: () -> Unit) {
    val picture by produceState<ImageBitmap?>(null, save.file.path, save.time) {
        value = withContext(Dispatchers.IO) { android.graphics.BitmapFactory.decodeFile(save.picture.path)?.asImageBitmap() }
    }
    val shape = RoundedCornerShape(12.dp)
    Column(Modifier.width(width).tap(12.dp, onLong = onLong, action = action), Arrangement.spacedBy(5.dp)) {
        Box(Modifier.fillMaxWidth().aspectRatio(4 / 3f).clip(shape).background(Color.Black).border(1.dp, Color.White.copy(alpha = 0.16f), shape)) {
            picture?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit) }
        }
        Txt(if (save.automatic) "Where you left off" else "Save ${save.number + 1}", 13f, lines = 1)
        Txt(DateUtils.getRelativeTimeSpanString(save.time, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS).toString(), 11f, weight = 600,
            colour = Color.White.copy(alpha = 0.55f), lines = 1)
    }
}

@Composable
fun Pill(text: String, modifier: Modifier = Modifier, action: () -> Unit) {
    Box(modifier.tap(21.dp, action = action).height(42.dp).widthIn(min = 60.dp).glass(21.dp).padding(horizontal = 16.dp), Alignment.Center) {
        Txt(text, 14f, lines = 1)
    }
}
