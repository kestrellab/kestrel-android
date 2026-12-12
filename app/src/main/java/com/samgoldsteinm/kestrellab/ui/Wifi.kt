package com.samgoldsteinm.kestrellab.ui

import android.text.format.Formatter
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import com.samgoldsteinm.kestrellab.App
import com.samgoldsteinm.kestrellab.Page
import com.samgoldsteinm.kestrellab.library.Library
import com.samgoldsteinm.kestrellab.sync.Conflict
import com.samgoldsteinm.kestrellab.sync.Phone
import com.samgoldsteinm.kestrellab.sync.Share
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** Games and saves to and from the player's iPhone. */
@Composable
fun WifiScreen() {
    val context = LocalContext.current
    var forgetting by remember { mutableStateOf<Phone?>(null) }
    var emptying by remember { mutableStateOf(false) }
    var warning by remember { mutableStateOf(false) }
    // Sharing needs the app open, so the screen stays on while this page is.
    val view = LocalView.current
    DisposableEffect(Unit) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false; Share.endCode() }
    }
    SettingsPage("Share with iPhone") {
        Card("Wi-Fi sharing", "Works while Kestrel Lab is open on this device. Both devices have to be on the same Wi-Fi; nothing goes through the internet.") {
            SwitchRow("Share with my iPhone", "Games you choose, and in-game saves both ways. Save states stay on each device.", Share.on) { if (it) warning = true else Share.turn(false) }
            if (Share.on) SwitchRow("BIOS and system files", "Your own files, both ways. One that is already on a device is never replaced.", Share.system) { Share.shareSystem(it) }
            if (Share.on && Share.system && Share.waiting) Txt("Your iPhone also has files for consoles this version doesn't play yet. They stay with the shared copies until it does.", 12f,
                weight = 500, colour = Wafer.copy(alpha = 0.6f), modifier = Modifier.padding(vertical = 6.dp))
            if (Share.on) Share.status?.let {
                Row(Modifier.padding(vertical = 8.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(16.dp), color = colours.v, strokeWidth = 2.dp)
                    Txt(it, 13f, weight = 600)
                }
            }
            Share.problem?.let { Txt(it, 13f, weight = 600, colour = colours.rose, modifier = Modifier.padding(vertical = 8.dp)) }
        }
        if (Share.on) {
            Pairing { forgetting = it }
            if (Share.conflicts.isNotEmpty()) Card("Choose a save", "These were played on both devices without syncing in between. The one you don't choose is replaced on both.") {
                Share.conflicts.forEach { Versions(it) }
            }
            Card("From your iPhone", "A game you add is copied to this device. Its saves come with it.") {
                val ready = Share.offers.filter { it.playable }
                val rest = Share.offers.size - ready.size
                if (Share.offers.isEmpty()) Txt("Nothing new. Games your iPhone syncs show up here.", 14f, weight = 500, colour = Wafer.copy(alpha = 0.7f), modifier = Modifier.padding(vertical = 8.dp))
                if (ready.size > 1) LinkRow("Add all ${ready.size}", Formatter.formatShortFileSize(context, ready.sumOf { it.game.size })) { Share.receive(ready) }
                ready.forEach { offer ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Txt(offer.game.title, 15f, weight = 600, lines = 2)
                            Txt("${offer.system?.label} · ${Formatter.formatShortFileSize(context, offer.game.size)}", 12f, weight = 500, colour = Wafer.copy(alpha = 0.6f))
                        }
                        Pill("Add") { Share.receive(listOf(offer)) }
                    }
                }
                if (rest > 0) Txt("$rest more ${if (rest == 1) "is" else "are"} for consoles this version doesn't play yet.", 13f, weight = 500,
                    colour = Wafer.copy(alpha = 0.6f), modifier = Modifier.padding(vertical = 8.dp))
            }
            Card("To your iPhone") {
                val count = Library.games.count { it.id in Share.sending }
                LinkRow("Choose games to send", if (count == 0) "None yet" else if (count == 1) "1 game" else "$count games") { App.open(Page.WifiGames) }
            }
            val space by produceState(0L, Share.status, Share.offers) { value = withContext(Dispatchers.IO) { Share.space() } }
            Card("Space", "Shared games are kept here for the other device to fetch, beside the ones in your library.") {
                LinkRow("Delete the shared copies", Formatter.formatShortFileSize(context, space)) { emptying = true }
            }
        }
    }
    if (warning) Ask("Before you turn this on",
        "Your iPhone sends its whole library here, with its BIOS and firmware files. That can be many gigabytes, and this device has " +
            "${Formatter.formatShortFileSize(context, remember { Share.room() })} free. To send less, turn on Choose which games sync on the iPhone first.\n\n" +
            "In-game saves then update on both devices by themselves. If a game was played on both, you choose which save to keep, and the other one is replaced.\n\n" +
            "The iPhone has to be disconnected from iCloud or your PC first. Its games and saves stay.", "Turn on", { warning = false }) { Share.turn(true) }
    forgetting?.let { phone ->
        Ask("Forget ${phone.name}?", "It can't connect until it is paired again. Games and saves already on this device stay.", "Forget", { forgetting = null }) { Share.forget(phone) }
    }
    if (emptying) Ask("Delete the shared copies?", "Your games and saves stay on both devices. Your iPhone has to be disconnected in its Cloud Sync settings and paired again.", "Delete",
        { emptying = false }) { Share.empty() }
}

@Composable
private fun Pairing(forget: (Phone) -> Unit) {
    val code = Share.code
    if (code != null) LaunchedEffect(code) {
        delay(5 * 60_000)
        Share.endCode()
    }
    val address = remember(code) { Share.address() }
    Card(if (Share.phones.isEmpty()) "Pair your iPhone" else "Paired", "An iPhone syncs with one place at a time. If yours uses iCloud or a PC now, disconnect that first; its games and saves stay.") {
        Share.phones.forEach { phone ->
            Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                Txt(phone.name, 15f, weight = 600, modifier = Modifier.weight(1f), lines = 1)
                Pill("Forget") { forget(phone) }
            }
        }
        if (code == null) LinkRow(if (Share.phones.isEmpty()) "Show a code" else "Pair another iPhone") { Share.newCode() }
        else Column(Modifier.fillMaxWidth().padding(vertical = 10.dp), Arrangement.spacedBy(8.dp)) {
            Txt("${code.take(4)} ${code.drop(4)}", 34f, weight = 800, spacing = 3f, modifier = Modifier.align(Alignment.CenterHorizontally))
            Txt("1. On the iPhone, open Kestrel Lab, then Settings › Data › Cloud Sync.\n" +
                "2. Under Your PC (Wi-Fi), tap Find my PC, then ${Share.deviceName}. The iPhone calls this device a PC." +
                (if (address != null) "\n    If it isn't found, tap Enter the PC's address and type $address." else "") +
                "\n3. Type the code above. It works for 5 minutes.\n\n" +
                "The iPhone sends its whole library. If it is a big one, turn on Choose which games sync there first: saves come last, and a full device stops them.", 14f, weight = 500, colour = Color.White.copy(alpha = 0.8f))
        }
        if (address == null) Txt("This device isn't on a Wi-Fi network right now.", 13f, weight = 600, colour = colours.rose, modifier = Modifier.padding(vertical = 8.dp))
    }
}

@Composable
private fun Versions(conflict: Conflict) {
    Column(Modifier.padding(vertical = 8.dp), Arrangement.spacedBy(6.dp)) {
        Txt(conflict.title, 15f, weight = 800)
        conflict.versions.forEach { version ->
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Txt(version.device, 14f, weight = 600, lines = 1)
                    Txt(if (version.files.isEmpty()) "Deleted" else DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(version.time)), 12f,
                        weight = 500, colour = Wafer.copy(alpha = 0.6f))
                }
                Pill("Use this") { Share.choose(conflict, version) }
            }
        }
    }
}

/** The library as a list, with a switch for each game. */
@Composable
fun WifiGamesScreen() {
    val context = LocalContext.current
    val games = remember(Library.data) { Library.games.sortedBy { it.title.lowercase() } }
    Aurora()
    Column(Modifier.fillMaxSize().windowInsetsPadding(barInsets()), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(Modifier.widthIn(max = 720.dp).fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            GlassButton(Icons.AutoMirrored.Rounded.ArrowBack, "Back") { App.back() }
            Txt("Games to send", 24f, weight = 800, modifier = Modifier.weight(1f), lines = 1)
        }
        LazyColumn(Modifier.widthIn(max = 720.dp).fillMaxWidth().weight(1f), contentPadding = PaddingValues(horizontal = 24.dp, vertical = 12.dp)) {
            items(games, key = { it.id }) { game ->
                val sent = game.id in Share.sending
                Row(Modifier.fillMaxWidth().tap(12.dp, lift = 1.01f) { Share.send(listOf(game), !sent) }.padding(vertical = 6.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                    GameArt(game, Modifier.size(38.dp, 50.dp).clip(RoundedCornerShape(7.dp)), star = false)
                    Column(Modifier.weight(1f)) {
                        Txt(game.title, 15f, weight = 600, lines = 1)
                        Txt("${game.system.label} · ${Formatter.formatShortFileSize(context, game.size)}", 12f, weight = 500, colour = Wafer.copy(alpha = 0.6f), lines = 1)
                    }
                    KestrelSwitch(sent)
                }
            }
        }
    }
}
