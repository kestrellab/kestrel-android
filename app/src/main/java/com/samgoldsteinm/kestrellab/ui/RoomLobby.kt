package com.samgoldsteinm.kestrellab.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.samgoldsteinm.kestrellab.App
import com.samgoldsteinm.kestrellab.emulation.OnlinePlay
import com.samgoldsteinm.kestrellab.emulation.Session
import com.samgoldsteinm.kestrellab.library.GameSystem
import com.samgoldsteinm.kestrellab.netplay.Lobby
import com.samgoldsteinm.kestrellab.netplay.LobbySeat
import com.samgoldsteinm.kestrellab.netplay.NetplayStatus

/** The room's lobby is up: the host's until Start, a joiner's until the host starts the game with them. */
fun lobbyShowing(status: NetplayStatus?): Boolean = status?.lobby?.waiting == true

/**
 * The room's lobby (docs/online-cores.md, section 7): everyone joins first, then the host presses Start. Over the host's
 * waiting game, over a joiner's game once it is open, and on the Play online page before that. By touch and by controller;
 * side by side where the screen is wide, one above the other where it isn't.
 */
@Composable
fun RoomLobby(status: NetplayStatus, modifier: Modifier = Modifier) {
    val lobby = status.lobby ?: return
    val p = colours
    val first = remember { FocusRequester() }
    var why by remember { mutableStateOf<String?>(null) }
    val others = lobby.seats.filter { !it.you }
    val canStart = status.host && others.isNotEmpty() && others.all { it.status == "ready" }
    // Why Start can't be pressed yet goes when what it was about changes.
    LaunchedEffect(lobby.seats) { why = null }

    Box(modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.72f)).clickable(null, null) {}.windowInsetsPadding(WindowInsets.safeDrawing), Alignment.Center) {
        BoxWithConstraints(Modifier.padding(14.dp)) {
            val wide = maxWidth >= 640.dp && maxWidth > maxHeight
            val shape = RoundedCornerShape(24.dp)
            val card = Modifier.widthIn(max = if (wide) 860.dp else 560.dp).fillMaxWidth()
                .glow(p.violet.copy(alpha = 0.35f), 24.dp, 30.dp).glow(Color.Black.copy(alpha = 0.6f), 24.dp, 18.dp, 10.dp).clip(shape).background(p.graphite)
                .background(Brush.linearGradient(listOf(p.violet.copy(alpha = 0.20f), p.substrate, p.u.copy(alpha = 0.10f))))
                .border(1.dp, Brush.linearGradient(listOf(Color.White.copy(alpha = 0.45f), Color.White.copy(alpha = 0.12f))), shape).padding(18.dp)

            @Composable
            fun about(modifier: Modifier) = Column(modifier, Arrangement.spacedBy(14.dp)) {
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Txt(status.game?.system?.let { GameSystem.of(it)?.label } ?: "Online room", 13f, colour = p.v, lines = 1)
                    Txt(status.game?.title ?: "A game", 21f, weight = 800, lines = 3)
                }
                status.code?.let { RoomCode(it) }
                if (status.host) {
                    Txt(if (lobby.large) "Your game waits here. At Start, every device starts it together from your saves."
                        else "Your game waits here until you press Start. Friends who join later drop in once they're ready.", 12f, weight = 500,
                        colour = Wafer.copy(alpha = 0.65f))
                } else if (lobby.large && lobby.begun) {
                    Txt("The match is under way. You'll play from ${lobby.host}'s next Restart with everyone.", 12f, weight = 500, colour = Wafer.copy(alpha = 0.65f))
                }
            }

            @Composable
            fun players(modifier: Modifier) = Column(modifier, Arrangement.spacedBy(8.dp)) {
                Txt("Players", 14f, weight = 600, colour = Wafer.copy(alpha = 0.6f))
                for (seat in 1..4) {
                    val here = lobby.seats.firstOrNull { it.seat == seat }
                    if (here == null) OpenSeat(seat) else SeatRow(here, host = status.host && !lobby.begun)
                }
            }

            @Composable
            fun actions(modifier: Modifier) = Column(modifier, Arrangement.spacedBy(10.dp)) {
                if (status.host) {
                    val shown = why ?: if (others.isEmpty()) "Waiting for friends to join…"
                        else others.firstOrNull { it.status != "ready" }?.let { "Start when everyone is ready. ${it.name}: ${statusLabel(it).lowercase()}." }
                    shown?.let { Txt(it, 13f, weight = 600, colour = Wafer.copy(alpha = 0.75f)) }
                    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
                        Box(Modifier.weight(1f).focusRequester(first).fading { alpha = if (canStart) 1f else 0.5f }
                            .tap(14.dp, lift = 1.03f) { why = OnlinePlay.start() }.raised(14.dp, 10.dp).height(50.dp), Alignment.Center) {
                            Txt("Start", 16f, lines = 1)
                        }
                        Box(Modifier.weight(1f).tap(14.dp, lift = 1.03f) { Session.endOnline(); OnlinePlay.leave() }.glass(14.dp, 0f, lifted = false)
                            .background(p.rose.copy(alpha = 0.22f), RoundedCornerShape(14.dp)).height(50.dp), Alignment.Center) {
                            Txt("Close room", 15f, lines = 1)
                        }
                    }
                } else {
                    val me = lobby.seats.firstOrNull { it.you }
                    val ready = me?.status == "ready"
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (ready) CircularProgressIndicator(Modifier.size(18.dp), color = p.v, strokeWidth = 2.dp)
                        Txt(if (ready) "Waiting for ${lobby.host} to start" else if (me?.status == "checking") "Checking your game…" else "You can't play this game yet",
                            15f, Modifier.weight(1f), weight = 700)
                    }
                    // Why not, and what to do about it.
                    if (!ready && me?.status != "checking") status.notice?.let { Txt(it, 13f, weight = 500, colour = Wafer.copy(alpha = 0.75f)) }
                    Box(Modifier.fillMaxWidth().focusRequester(first).tap(14.dp, lift = 1.03f) {
                        // The game was opened for this room: it closes with it.
                        OnlinePlay.leave()
                        if (App.playing != null) Session.leave()
                    }.glass(14.dp, 0f, lifted = false)
                        .background(p.rose.copy(alpha = 0.22f), RoundedCornerShape(14.dp)).height(50.dp), Alignment.Center) {
                        Txt("Leave", 15f, lines = 1)
                    }
                }
            }

            if (wide) {
                Row(card.heightIn(max = 520.dp), Arrangement.spacedBy(18.dp)) {
                    Column(Modifier.width(300.dp).verticalScroll(rememberScrollState()), Arrangement.spacedBy(16.dp)) {
                        about(Modifier.fillMaxWidth())
                        actions(Modifier.fillMaxWidth())
                    }
                    players(Modifier.weight(1f).verticalScroll(rememberScrollState()))
                }
            } else {
                Column(card.verticalScroll(rememberScrollState()), Arrangement.spacedBy(16.dp)) {
                    about(Modifier.fillMaxWidth())
                    players(Modifier.fillMaxWidth())
                    actions(Modifier.fillMaxWidth())
                }
            }
        }
    }
    LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
}

/** The code, large, to read out or pass on. */
@Composable
private fun RoomCode(code: String) {
    val context = LocalContext.current
    Column(Modifier.fillMaxWidth().glass(16.dp, 0.25f, lifted = false).padding(horizontal = 14.dp, vertical = 10.dp), Arrangement.spacedBy(8.dp)) {
        Txt("Room code", 12f, weight = 500, colour = Wafer.copy(alpha = 0.6f))
        Txt(code, 34f, weight = 900, spacing = 6f, lines = 1)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Pill("Copy") {
                (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("Room code", code))
                App.notice = "Copied."
            }
            Pill("Share") {
                // A share sheet stays over the game; the room waits while it is open.
                runCatching { context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, code), null)) }
            }
        }
    }
}

private fun deviceLabel(device: String) = when (device.lowercase()) { "iphone" -> "iPhone"; "android" -> "Android"; "pc" -> "PC"; else -> "" }

private fun statusLabel(seat: LobbySeat) = when {
    seat.playing -> "Playing"
    !seat.common -> "No emulator in common"
    else -> when (seat.status) {
        "ready" -> "Ready"
        "missing" -> "Missing this game"
        "file" -> "Different game file"
        "bios" -> "Needs the system file" + (seat.need?.let { " $it" } ?: "")
        "old" -> "App too old"
        else -> "Checking…"
    }
}

@Composable
private fun SeatBadge(seat: Int, lit: Boolean) {
    val p = colours
    Box(Modifier.size(38.dp).then(if (lit) Modifier.raised(19.dp, 6.dp) else Modifier.glass(19.dp, 0.3f, lifted = false)), Alignment.Center) {
        Txt("P$seat", 14f, weight = 800, colour = if (lit) Color.White else p.v, lines = 1)
    }
}

@Composable
private fun SeatRow(seat: LobbySeat, host: Boolean) {
    val p = colours
    val good = seat.status == "ready" && seat.common
    val checking = seat.status == "checking" && !seat.playing
    Row(Modifier.fillMaxWidth().heightIn(min = 58.dp).glass(16.dp, 0.18f, lifted = false).padding(horizontal = 10.dp, vertical = 8.dp),
        Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
        SeatBadge(seat.seat, seat.you)
        Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp)) {
            Txt(seat.name, 15f, weight = 700, lines = 1)
            val about = listOfNotNull(deviceLabel(seat.device).ifEmpty { null }, if (seat.seat == 1) "Host" else null, if (seat.you) "You" else null)
            if (about.isNotEmpty()) Txt(about.joinToString(" · "), 12f, weight = 500, colour = Wafer.copy(alpha = 0.6f), lines = 1)
        }
        Row(Modifier.background(if (good) Color(0xFF2FD38A).copy(alpha = 0.18f) else if (checking) Color.White.copy(alpha = 0.08f) else p.rose.copy(alpha = 0.2f), CircleShape)
            .padding(horizontal = 10.dp, vertical = 5.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
            if (checking) CircularProgressIndicator(Modifier.size(12.dp), color = Wafer, strokeWidth = 1.5.dp)
            Txt(statusLabel(seat), 12f, weight = 700, colour = if (good) Color(0xFF7CF0B4) else if (checking) Wafer else Color(0xFFFFB3C0), lines = 1)
        }
        // The host sends a friend away before Start.
        if (host && !seat.you && seat.slot >= 0) GlassButton(Icons.Rounded.Close, "Remove ${seat.name}", size = 38.dp) { OnlinePlay.remove(seat.slot) }
    }
}

@Composable
private fun OpenSeat(seat: Int) {
    Row(Modifier.fillMaxWidth().heightIn(min = 58.dp).border(1.dp, Color.White.copy(alpha = 0.10f), RoundedCornerShape(16.dp)).padding(horizontal = 10.dp, vertical = 8.dp),
        Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
        Box(Modifier.size(38.dp).border(1.dp, Color.White.copy(alpha = 0.18f), CircleShape), Alignment.Center) {
            Txt("P$seat", 14f, weight = 700, colour = Wafer.copy(alpha = 0.4f), lines = 1)
        }
        Txt("Open seat", 14f, weight = 600, colour = Wafer.copy(alpha = 0.4f), lines = 1)
        Spacer(Modifier.weight(1f))
    }
}

/** The host, in the pause menu once playing: friends waiting in the lobby, and a large console's Restart with everyone. */
@Composable
fun LobbyWaiting(lobby: Lobby) {
    val waiting = lobby.seats.filter { !it.you && !it.playing }
    if (waiting.isEmpty()) return
    Column(Modifier.fillMaxWidth().glass(14.dp, 0.1f, lifted = false).padding(horizontal = 12.dp, vertical = 8.dp), Arrangement.spacedBy(6.dp)) {
        Txt("In the lobby", 12f, weight = 600, colour = Wafer.copy(alpha = 0.6f))
        for (seat in waiting) Txt("P${seat.seat} ${seat.name} · ${statusLabel(seat)}", 13f, weight = 600, lines = 1)
        if (lobby.large && waiting.all { it.status == "ready" && it.common }) {
            Spacer(Modifier.height(2.dp))
            Pill("Restart with everyone") { OnlinePlay.start()?.let { App.notice = it } }
        }
    }
}
