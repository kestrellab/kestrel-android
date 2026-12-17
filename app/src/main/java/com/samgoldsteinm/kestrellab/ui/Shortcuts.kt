package com.samgoldsteinm.kestrellab.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.FastForward
import androidx.compose.material.icons.rounded.FastRewind
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material.icons.rounded.PhotoCamera
import androidx.compose.material.icons.rounded.SportsEsports
import androidx.compose.material.icons.rounded.Timeline
import androidx.compose.material.icons.rounded.Upload
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.samgoldsteinm.kestrellab.App
import com.samgoldsteinm.kestrellab.KestrelApp
import com.samgoldsteinm.kestrellab.Prefs
import com.samgoldsteinm.kestrellab.emulation.Pads
import com.samgoldsteinm.kestrellab.emulation.SaveStates
import com.samgoldsteinm.kestrellab.emulation.Session
import com.samgoldsteinm.kestrellab.emulation.Shortcut
import com.samgoldsteinm.kestrellab.library.Game
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

val Shortcut.icon: ImageVector? get() = when (this) {
    Shortcut.None -> null
    Shortcut.QuickRewind -> Icons.Rounded.FastRewind
    Shortcut.Timeline -> Icons.Rounded.Timeline
    Shortcut.Save -> Icons.Rounded.Download
    Shortcut.Load -> Icons.Rounded.Upload
    Shortcut.FastForward -> Icons.Rounded.FastForward
    Shortcut.Screenshot -> Icons.Rounded.PhotoCamera
    Shortcut.Replay -> Icons.Rounded.Videocam
    Shortcut.Menu -> Icons.Rounded.Menu
}

/** Whether this game can use a shortcut now: rewinding, saves and speed need a game that keeps states, and no room. */
/** The places (0 to 3) of the shortcuts chosen that this game can use. */
fun usableShortcuts(game: Game): List<Int> = Shortcut.read(Prefs.shortcutSlots).withIndex().filter { (_, s) -> s.icon != null && s.works(game) }.map { it.index }

private fun Shortcut.works(game: Game) = when (this) {
    Shortcut.None -> false
    Shortcut.QuickRewind -> Session.canRewind
    Shortcut.Timeline -> Session.canOpenTimeline
    Shortcut.Save -> game.system.states
    Shortcut.Load -> game.system.states && Session.online == null
    Shortcut.FastForward -> Session.online == null
    Shortcut.Screenshot, Shortcut.Menu -> true
    Shortcut.Replay -> com.samgoldsteinm.kestrellab.emulation.Replay.held
}

private fun Shortcut.run(game: Game) {
    when (this) {
        Shortcut.None -> {}
        Shortcut.QuickRewind -> Session.openRewind()
        Shortcut.Timeline -> Session.openTimeline()
        Shortcut.Save -> Session.save()
        Shortcut.Load -> KestrelApp.scope.launch {
            val newest = withContext(Dispatchers.IO) { SaveStates.list(game.id).firstOrNull { !it.automatic } }
            if (newest != null) Session.load(newest) else App.notice = "There's no save state yet. Save state makes one."
        }
        Shortcut.FastForward -> Session.changeSpeed(if (Session.speed == 1f) 2f else 1f)
        Shortcut.Screenshot -> Session.screenshot()
        Shortcut.Replay -> Session.saveReplay()
        Shortcut.Menu -> Session.pause()
    }
}

/** The four shortcuts, in their places; one the game can't use leaves its place empty. */
@Composable
fun ShortcutStrip(game: Game, size: Dp, modifier: Modifier = Modifier, extra: (@Composable () -> Unit)? = null) {
    Row(modifier, Arrangement.spacedBy(size / 4), Alignment.CenterVertically) {
        Shortcut.read(Prefs.shortcutSlots).forEach { shortcut -> ShortcutButton(game, shortcut, size) }
        extra?.invoke()
    }
}

/** One shortcut: a glass disc with its icon, lit while it is on; an empty place if the game can't use it. `tint` colours the glass. */
@Composable
fun ShortcutButton(game: Game, shortcut: Shortcut, size: Dp, modifier: Modifier = Modifier, opacity: Float = Prefs.padOpacity, tint: Color? = null) {
    val icon = shortcut.icon
    if (icon == null || !shortcut.works(game)) Spacer(modifier.size(size))
    else {
        val lit = shortcut == Shortcut.FastForward && Session.speed != 1f
        Box(modifier.fading { alpha = opacity }.size(size).tap(size / 2, reachable = false) { shortcut.run(game) }
            .glass(size / 2, if (lit || tint != null) 0f else 0.3f)
            .background(if (lit) colours.u.copy(alpha = 0.5f) else tint?.copy(alpha = 0.72f) ?: Color.Transparent, RoundedCornerShape(size / 2)),
            Alignment.Center) { Icon(icon, shortcut.label, Modifier.size(size / 2), Color.White) }
    }
}

/** How many dp the strip takes across, for placing what comes after it. */
fun shortcutStripWidth(size: Dp, extra: Int = 0): Dp = size * (4 + extra) + size / 4 * (3 + extra)

/** Settings › Controls: the strip on or off, and what each of its places holds. */
@Composable
fun ShortcutsCard() {
    Card("Shortcuts", "A strip under the game's picture while the touch buttons show, upright, and at the top sideways. " +
        "With a console's housing it shows where the housing leaves room under the screen.") {
        SwitchRow("Show the shortcuts", "Four buttons of your choice, such as quick rewind, save and fast forward.", Prefs.shortcutsShown) { Prefs.shortcutsShown = it }
        if (Prefs.shortcutsShown) {
            val slots = Shortcut.read(Prefs.shortcutSlots)
            slots.forEachIndexed { place, shortcut ->
                PickRow(listOf("First", "Second", "Third", "Fourth")[place], Shortcut.entries.map { Option(it, it.label) }, shortcut) {
                    Prefs.shortcutSlots = Shortcut.write(Shortcut.change(slots, place, it))
                }
            }
            if (slots != Shortcut.defaults) LinkRow("Put the usual four back") { Prefs.shortcutSlots = "" }
        }
    }
}

/**
 * The controllers in seats, in the pause menu: each one's player number and charge. Tapped, a list to make any of them
 * Player 1 without unplugging the others.
 */
@Composable
fun SeatsBadge(modifier: Modifier = Modifier) {
    val seats = Pads.seats()
    if (seats.isEmpty()) return
    var open by remember { mutableStateOf(false) }
    val seatColours = listOf(Color(0xFF5C9EFF), Color(0xFFFF6161), Color(0xFF5CD680), Color(0xFFFFCC4D))
    Row(modifier.tap(14.dp, enabled = seats.size > 1) { open = true }.glass(14.dp, 0.1f, lifted = false).padding(horizontal = 8.dp, vertical = 6.dp),
        Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
        if (seats.size == 1) {
            Icon(Icons.Rounded.SportsEsports, null, Modifier.size(16.dp), Color.White)
            Txt(seats[0].name, 12f, weight = 600, lines = 1)
            seats[0].charge?.let { Txt("${(it * 100).toInt()}%", 11f, weight = 600, colour = Wafer.copy(alpha = 0.7f), lines = 1) }
        } else seats.forEach { seat ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                val colour = seatColours[(seat.player - 1) % seatColours.size]
                Box(Modifier.background(colour, RoundedCornerShape(5.dp)).let { if (seat.player == 1) it.border(1.dp, Color.White, RoundedCornerShape(5.dp)) else it }
                    .padding(horizontal = 4.dp), Alignment.Center) { Txt("P${seat.player}", 11f, weight = 800, colour = Color.Black, lines = 1) }
                seat.charge?.let { Txt((if (seat.charging) "+" else "") + "${(it * 100).toInt()}%", 11f, weight = 600, colour = Wafer.copy(alpha = 0.7f), lines = 1) }
            }
        }
    }
    if (open) AlertDialog({ open = false }, { TextButton({ open = false }) { Txt("Done", 15f, colour = colours.v) } },
        title = { Txt("Player 1", 20f, weight = 800) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Txt("Player 1 plays as the first player and moves through the menus.", 13f, weight = 500, colour = Wafer.copy(alpha = 0.7f),
                    modifier = Modifier.padding(bottom = 6.dp))
                seats.forEach { seat ->
                    ChoiceRow(if (seat.player == 1) "${seat.name} · Player 1" else "Make ${seat.name} Player 1",
                        "Player ${seat.player}" + (seat.charge?.let { " · ${(it * 100).toInt()}%" } ?: ""), seat.player == 1) {
                        if (seat.player != 1) Pads.makePlayerOne(seat.id)?.let { App.notice = "Player 1: $it" }
                        open = false
                    }
                }
            }
        })
}
