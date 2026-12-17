package com.samgoldsteinm.kestrellab.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Devices
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.Wifi
import com.samgoldsteinm.kestrellab.emulation.Session
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.samgoldsteinm.kestrellab.App
import com.samgoldsteinm.kestrellab.Prefs
import com.samgoldsteinm.kestrellab.emulation.LinkCable
import com.samgoldsteinm.kestrellab.emulation.OnlinePlay
import com.samgoldsteinm.kestrellab.library.Library
import com.samgoldsteinm.kestrellab.netplay.NetplayPhase
import kotlinx.coroutines.delay

/** Hosting a room for a game, or joining a friend's with its code. `id` is the game the page was opened from, if any. */
@Composable
fun OnlineScreen(id: String?) {
    val opened = id?.let { Library.game(it) }
    val game = opened?.takeIf { it.system in OnlinePlay.systems }
    // A Game Boy game's own end of a link cable (LinkCable.kt).
    val cabled = opened?.takeIf { it.system in LinkCable.systems }
    var cableCode by remember { mutableStateOf("") }
    val cable = LinkCable.status
    var code by remember { mutableStateOf("") }
    val status = OnlinePlay.status
    val busy = OnlinePlay.busy
    // A joiner in the host's lobby before its own game is open (docs/online-cores.md, section 7).
    if (status != null && lobbyShowing(status) && App.playing == null && busy == null) {
        Aurora()
        RoomLobby(status)
        return
    }
    SettingsPage("Play online") {
        Txt("Play with a friend over the internet, on Kestrel Lab for Android, iPhone or Windows. One of you hosts and gives the other the room code. Up to four can play.",
            14f, weight = 500, colour = Color.White.copy(alpha = 0.75f))
        OnlinePlay.problem?.let { why -> Card("The last room") { Txt(why, 14f, weight = 600, modifier = Modifier.padding(vertical = 8.dp)) } }
        LinkCable.problem?.let { why -> Card("The last cable") { Txt(why, 14f, weight = 600, modifier = Modifier.padding(vertical = 8.dp)) } }
        if (cable != null) Card("Your link cable") {
            Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                if (cable.phase != NetplayPhase.PLAYING) CircularProgressIndicator(Modifier.size(20.dp), color = colours.v, strokeWidth = 2.dp)
                Txt(LinkCable.line(cable), 15f, Modifier.weight(1f), weight = 600)
                Pill(if (cable.phase == NetplayPhase.PLAYING) "Unplug" else "Cancel") { LinkCable.leave() }
            }
            cable.code?.takeIf { cable.open }?.let { Txt("Room code: $it", 22f, weight = 800, spacing = 3f, lines = 1, modifier = Modifier.padding(bottom = 8.dp)) }
        } else if (status != null || busy != null) Card("Your room") {
            Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(20.dp), color = colours.v, strokeWidth = 2.dp)
                Txt(busy ?: OnlinePlay.line(status!!), 15f, Modifier.weight(1f), weight = 600)
                Pill("Cancel") { OnlinePlay.leave() }
            }
        } else {
            if (game != null) Card("Host", "The game starts at once, and the room code is shown over it. Your game, your settings and your saves are used.") {
                LinkRow("Open a room for ${game.title}", game.system.label) { OnlinePlay.host(game) }
            }
            if (cabled != null) Card("Link cable", "Two Game Boys joined by a cable, as for trading and battling in Pokémon. Each of you plays your own game " +
                "with your own save, and it may be another one, as Red with Blue. Your friend needs Kestrel Lab for Android.") {
                LinkRow("Open a cable room for ${cabled.title}", "Your friend joins with the code") { LinkCable.host(cabled) }
                fun plugIn() { if (cableCode.length == 6) LinkCable.join(cabled, cableCode) }
                Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                    OutlinedTextField(cableCode, { text -> cableCode = text.uppercase().filter { it in 'A'..'Z' || it in '2'..'9' }.take(6) }, Modifier.weight(1f).widthIn(max = 260.dp),
                        label = { Txt("Friend's cable code", 13f, weight = 500) }, singleLine = true,
                        textStyle = TextStyle(fontFamily = Rounded, fontSize = 22.sp, letterSpacing = 4.sp),
                        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, keyboardType = KeyboardType.Ascii, imeAction = ImeAction.Go),
                        keyboardActions = KeyboardActions(onGo = { plugIn() }))
                    if (cableCode.length == 6) Pill("Plug in") { plugIn() }
                }
            }
            Card("Join a friend", "You need your own copy of exactly the same game file: it is found in your library by itself. Your own saves of it aren't changed.") {
                fun join() { if (code.length == 6) OnlinePlay.join(code) }
                Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                    OutlinedTextField(code, { text -> code = text.uppercase().filter { it in 'A'..'Z' || it in '2'..'9' }.take(6) }, Modifier.weight(1f).widthIn(max = 260.dp),
                        label = { Txt("Room code", 13f, weight = 500) }, singleLine = true,
                        textStyle = TextStyle(fontFamily = Rounded, fontSize = 22.sp, letterSpacing = 4.sp),
                        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, keyboardType = KeyboardType.Ascii, imeAction = ImeAction.Go),
                        keyboardActions = KeyboardActions(onGo = { join() }))
                    if (code.length == 6) Pill("Join") { join() }
                }
            }
        }
        var name by remember { mutableStateOf(Prefs.playerName) }
        Card("Your name", "What friends see. Left empty, it is this device's name.") {
            OutlinedTextField(name, { name = it.take(40); Prefs.playerName = name }, Modifier.fillMaxWidth().padding(vertical = 8.dp), singleLine = true,
                placeholder = { Txt(OnlinePlay.name, 16f, weight = 500, colour = Color.White.copy(alpha = 0.5f)) },
                textStyle = TextStyle(fontFamily = Rounded, fontSize = 16.sp))
        }
        Card("Good to know", "The room code, your names, your internet addresses and the game's name go through Kestrel Lab's own small server, so that your devices find each other. The game itself is never sent.") {
            Txt("Works with " + OnlinePlay.systems.joinToString { it.label } + ".", 13f, weight = 500, modifier = Modifier.padding(top = 8.dp))
            Txt("Fast-forward, run-ahead, restarting and loading saves are off in a room. Leaving the app leaves the room.", 13f, weight = 500, modifier = Modifier.padding(vertical = 8.dp))
        }
    }
}

/**
 * Over the game, as on the iPhone: the code until a friend is there, then one line for a moment: who is playing and as
 * which player, the connection and its time there and back, and "…" for the menu.
 */
@Composable
fun RoomBadge(modifier: Modifier) {
    val cable = LinkCable.status
    val status = OnlinePlay.status ?: cable ?: return
    val line = if (cable != null && OnlinePlay.status == null) LinkCable.line(status) else OnlinePlay.line(status)
    var fresh by remember { mutableStateOf(true) }
    LaunchedEffect(line, status.notice) { fresh = true; delay(6000); fresh = false }
    if (status.phase == NetplayPhase.PLAYING && !fresh) return
    // The room's own news, unless it says what the line says already ("Playing with …").
    val notice = status.notice?.takeIf { fresh && it !in line && !it.startsWith("Playing with") }
    Column(modifier.glass(16.dp, 0.5f, lifted = false).padding(horizontal = 12.dp, vertical = 7.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            val playing = status.phase == NetplayPhase.PLAYING
            if (playing) Icon(Icons.Rounded.Devices, null, Modifier.size(16.dp), Color.White)
            Txt(line, 13f, lines = 1)
            if (playing) {
                status.roundTrip?.let { ms ->
                    val colour = if (ms < 60) Color(0xFF4CD964) else if (ms < 120) Color(0xFFFFCC4D) else Color(0xFFFF6161)
                    Icon(Icons.Rounded.Wifi, null, Modifier.size(15.dp), colour)
                    Txt("$ms ms", 13f, colour = colour, lines = 1)
                }
                Icon(Icons.Rounded.MoreHoriz, "Menu", Modifier.size(22.dp).tap(11.dp, reachable = false) { Session.pause() }, Color.White)
            }
        }
        notice?.let { Txt(it, 12f, weight = 500, colour = Color.White.copy(alpha = 0.8f), lines = 2) }
    }
}

/** The room in the pause menu: its code to pass on, the connection, and the way out. */
@Composable
fun RoomPanel() {
    val cable = LinkCable.status.takeIf { OnlinePlay.status == null }
    val status = OnlinePlay.status ?: cable ?: return
    val context = LocalContext.current
    Txt(if (cable != null) LinkCable.line(status) else OnlinePlay.line(status), 14f, weight = 600)
    val details = listOfNotNull(status.roundTrip?.let { "$it ms there and back" }, if (status.delay > 0) "buttons wait ${status.delay} frames" else null, if (status.relayed) "through a relay" else null)
    if (details.isNotEmpty()) Txt(details.joinToString(" · "), 12f, weight = 500, colour = Wafer.copy(alpha = 0.6f))
    val code = status.code
    if (code != null && status.open) Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Txt("Room code", 12f, weight = 500, colour = Wafer.copy(alpha = 0.6f))
            Txt(code, 24f, weight = 800, spacing = 3f, lines = 1)
        }
        Pill("Copy") {
            (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("Room code", code))
            App.notice = "Copied."
        }
        Pill("Share") {
            // Another app in front ends the room, so this is for a share sheet that stays over the game.
            runCatching { context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, code), null)) }
        }
    }
    if (cable != null) Pill("Unplug the cable") { LinkCable.leave() }
    // Friends who came after Start, for the host to see (and, on a large console, start again with).
    if (cable == null && status.host) status.lobby?.takeIf { it.begun }?.let { LobbyWaiting(it) }
    Txt("The game goes on while this menu is open.", 12f, weight = 500, colour = Wafer.copy(alpha = 0.6f))
}
