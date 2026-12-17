package com.samgoldsteinm.kestrellab.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import com.samgoldsteinm.kestrellab.Prefs
import com.samgoldsteinm.kestrellab.emulation.SaveState
import com.samgoldsteinm.kestrellab.emulation.SaveStates
import com.samgoldsteinm.kestrellab.emulation.Session
import com.samgoldsteinm.kestrellab.library.Game
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The rewind timeline, as on the iPhone: every save of this game, made by hand or every so often, oldest first, ending at
 * now. Play from one, or test one while the place the game is at now is kept on the timeline. By touch (tap a save, tap it
 * again to play) or controller (L and R move, A plays, X tests, B goes back).
 */
@Composable
fun RewindTimeline(game: Game) {
    // The saves, oldest first; "now" is after the last of them.
    val saves by produceState<List<SaveState>?>(null, Session.savesChanged) {
        value = withContext(Dispatchers.IO) { SaveStates.list(game.id).filter { it.series || !it.automatic }.sortedBy { it.time } }
    }
    val now by produceState<ImageBitmap?>(null) { value = withContext(Dispatchers.IO) { runCatching { SaveStates.picture()?.asImageBitmap() }.getOrNull() } }
    val list = saves ?: emptyList()
    val count = list.size + 1
    var selected by remember { mutableIntStateOf(Int.MAX_VALUE) }
    val index = selected.coerceIn(0, count - 1)
    val chosen = list.getOrNull(index)
    var picking by remember { mutableStateOf(false) }
    val row = rememberLazyListState()
    fun move(by: Int) { selected = (index + by).coerceIn(0, count - 1) }
    fun play() = if (chosen == null) Session.resume() else Session.playFrom(chosen, test = false)
    fun test() { if (chosen != null) Session.playFrom(chosen, test = true) }
    BackHandler { Session.closeTimeline() }
    PadKeys { key ->
        when (key) {
            PadKey.Left -> { move(-1); true }
            PadKey.Right -> { move(1); true }
            PadKey.Secondary -> { test(); true }
            else -> false
        }
    }
    LaunchedEffect(index, saves != null) { if (saves != null) (index - 1).coerceAtLeast(0).let { if (Motion.still) row.scrollToItem(it) else row.animateScrollToItem(it) } }

    BoxWithConstraints(Modifier.fillMaxSize().background(Color.Black).windowInsetsPadding(WindowInsets.displayCutout)) {
        // The chosen moment, faint behind everything, to show where the game would land.
        val behind = if (chosen == null) now else rememberSavePicture(chosen)
        behind?.let { Image(it, null, Modifier.fillMaxSize().alpha(0.32f), contentScale = ContentScale.Fit, filterQuality = FilterQuality.None) }
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.8f), colours.violet.copy(alpha = 0.18f), Color.Black.copy(alpha = 0.85f)))))
        val small = maxHeight < 420.dp
        Column(Modifier.fillMaxSize().padding(vertical = if (small) 8.dp else 18.dp), Arrangement.SpaceBetween) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                Icon(Icons.Rounded.History, null, Modifier.size(22.dp), colours.v)
                Column(Modifier.weight(1f)) {
                    Txt("Timeline", 22f, weight = 800, lines = 1)
                    Txt(game.title, 12f, weight = 600, colour = Wafer.copy(alpha = 0.6f), lines = 1)
                }
                if (Session.autoSaves(game.system)) Pill("Auto save · ${SaveStates.intervalLabel(Prefs.autoSave)}") { picking = true }
            }
            Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp)) {
                Txt(if (chosen == null) "Now" else DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.MEDIUM).format(Date(chosen.time)),
                    17f, weight = 800, colour = colours.v, modifier = Modifier.padding(horizontal = 20.dp), lines = 1)
                LazyRow(Modifier.fillMaxWidth().height(if (small) 120.dp else 150.dp), row, PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    itemsIndexed(list, key = { _, save -> save.file.name }) { i, save ->
                        Moment(rememberSavePicture(save), if (save.series) timeOf(save) else save.label, manual = !save.automatic, chosen = i == index, small) {
                            if (i == index) play() else selected = i
                        }
                    }
                    item(key = "now") { Moment(now, "Now", manual = false, chosen = index == count - 1, small) { if (index == count - 1) play() else selected = count - 1 } }
                }
                if (saves != null && list.isEmpty()) Txt(if (Session.autoSaves(game.system) && Prefs.autoSave > 0)
                    "No saves yet. One is made every ${SaveStates.intervalLabel(Prefs.autoSave)} of play, and each save state you make shows here too."
                    else "No saves yet. Each save state you make shows here.", 13f, weight = 500, colour = Wafer.copy(alpha = 0.7f),
                    modifier = Modifier.padding(horizontal = 20.dp))
                if (count > 1) Box(Modifier.widthIn(max = 460.dp).fillMaxWidth().padding(horizontal = 20.dp)) {
                    KestrelSlider(index / (count - 1f), label = "Save to go back to") { selected = Math.round(it * (count - 1)) }
                }
            }
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally), Alignment.CenterVertically) {
                Row(Modifier.tap(22.dp) { play() }.raised(22.dp, 8.dp).height(46.dp).padding(horizontal = 18.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
                    Icon(Icons.Rounded.PlayArrow, null, Modifier.size(20.dp), Color.White)
                    Txt(if (chosen == null) "Resume" else "Play from here", 15f, weight = 800, lines = 1)
                }
                Box(Modifier.alpha(if (chosen == null) 0.4f else 1f).tap(22.dp, enabled = chosen != null) { test() }.glass(22.dp, 0.2f).height(46.dp)
                    .padding(horizontal = 16.dp), Alignment.Center) { Txt("Test", 14f, weight = 700, lines = 1) }
                Box(Modifier.tap(22.dp) { Session.closeTimeline() }.glass(22.dp, 0.2f).height(46.dp).padding(horizontal = 16.dp), Alignment.Center) {
                    Txt("Back", 14f, weight = 700, lines = 1)
                }
                if (!small) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    Box(Modifier.size(9.dp).clip(CircleShape).background(colours.v))
                    Txt("Your saves", 12f, weight = 600, colour = Wafer.copy(alpha = 0.7f), lines = 1)
                }
            }
        }
    }
    if (picking) IntervalChoices { picking = false }
}

/** The auto-save interval's choices, as a list to pick from. */
@Composable
private fun IntervalChoices(close: () -> Unit) {
    androidx.compose.material3.AlertDialog(close, { androidx.compose.material3.TextButton(close) { Txt("Cancel", 15f) } },
        title = { Txt("Auto save", 20f, weight = 800) },
        text = {
            Column {
                Txt("A save every so often while you play; the last ${SaveStates.SERIES_KEPT} are kept here.", 13f, weight = 500, colour = Wafer.copy(alpha = 0.7f),
                    modifier = Modifier.padding(bottom = 6.dp))
                SaveStates.INTERVALS.forEach { seconds ->
                    ChoiceRow(if (seconds == 0) "Off" else "Every ${SaveStates.intervalLabel(seconds)}", "", seconds == Prefs.autoSave) { Prefs.autoSave = seconds; close() }
                }
            }
        })
}

private fun timeOf(save: SaveState) = DateFormat.getTimeInstance(DateFormat.MEDIUM).format(Date(save.time))

@Composable
private fun rememberSavePicture(save: SaveState): ImageBitmap? {
    val picture by produceState<ImageBitmap?>(null, save.file.path, save.time) {
        value = withContext(Dispatchers.IO) { android.graphics.BitmapFactory.decodeFile(save.picture.path)?.asImageBitmap() }
    }
    return picture
}

@Composable
private fun Moment(picture: ImageBitmap?, label: String, manual: Boolean, chosen: Boolean, small: Boolean, action: () -> Unit) {
    val shape = RoundedCornerShape(12.dp)
    val width = if (small) 120.dp else 150.dp
    Column(Modifier.width(width).tap(12.dp, action = action), Arrangement.spacedBy(5.dp), Alignment.CenterHorizontally) {
        Box(Modifier.fillMaxWidth().height(if (small) 80.dp else 100.dp).clip(shape).background(Color.White.copy(alpha = 0.08f))
            .border(if (chosen) 3.dp else 1.dp, if (chosen) colours.v else Color.White.copy(alpha = 0.16f), shape)) {
            picture?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit, filterQuality = FilterQuality.None) }
            if (manual) Box(Modifier.padding(7.dp).size(12.dp).clip(CircleShape).background(colours.v).border(2.dp, Color.White, CircleShape))
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            if (manual) Box(Modifier.size(7.dp).clip(CircleShape).background(colours.v))
            Txt(label, 12f, weight = if (chosen) 800 else 600, colour = if (chosen) Color.White else Wafer.copy(alpha = 0.7f), lines = 1)
        }
    }
}
