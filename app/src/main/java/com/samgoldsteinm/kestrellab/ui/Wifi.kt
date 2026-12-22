package com.samgoldsteinm.kestrellab.ui

import com.samgoldsteinm.kestrellab.Prefs
import android.text.format.Formatter
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.samgoldsteinm.kestrellab.App
import com.samgoldsteinm.kestrellab.Page
import com.samgoldsteinm.kestrellab.library.Library
import com.samgoldsteinm.kestrellab.sync.Conflict
import com.samgoldsteinm.kestrellab.sync.Revision
import com.samgoldsteinm.kestrellab.sync.Slots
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
    DisposableEffect(Unit) {
        Share.watching = true
        onDispose { Share.watching = false; Share.endCode() }
    }
    SettingsPage("Share with iPhone") {
        Card("Wi-Fi sharing", "Works while Kestrel Lab is open on this device. Both devices have to be on the same Wi-Fi; nothing goes through the internet.") {
            SwitchRow("Share with my iPhone", "Games you choose, and in-game saves and save states both ways.", Share.on) { if (it) warning = true else Share.turn(false) }
            if (Share.on) Share.status?.let {
                Row(Modifier.padding(vertical = 8.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(16.dp), color = colours.v, strokeWidth = 2.dp)
                    Txt(it, 13f, weight = 600)
                }
            }
            val vpn by produceState(false) { while (true) { value = withContext(Dispatchers.IO) { Share.vpn() }; delay(3000) } }
            if (Share.on && vpn) Txt("A VPN is on. It can make sharing many times slower. Turn it off while you sync, or leave Kestrel Lab out of it in the VPN's own settings.",
                14f, weight = 600, modifier = Modifier.padding(vertical = 8.dp))
            if (Share.on) Share.lastMoved?.let { last ->
                val bytes = last.bytes
                val seconds = last.seconds
                Txt("Last transfer: ${Formatter.formatShortFileSize(context, bytes)} in ${if (seconds < 60) "${seconds.toInt().coerceAtLeast(1)} s" else "${(seconds / 60).toInt()} min ${(seconds % 60).toInt()} s"}, " +
                    "${"%.1f".format(bytes / 1e6 / seconds)} MB/s." + (last.wifi?.let { "\nWi-Fi: $it." } ?: "") +
                    (last.waiting?.let { "\nOf the time spent receiving, ${(it * 100).toInt()}% was waiting for the iPhone or the Wi-Fi, and the rest was saving on this device." } ?: ""), 13f, weight = 500, colour = Color.White.copy(alpha = 0.7f), modifier = Modifier.padding(vertical = 8.dp))
            }
            Share.problem?.let { Txt(it, 13f, weight = 600, colour = colours.rose, modifier = Modifier.padding(vertical = 8.dp)) }
        }
        if (Share.on) {
            Pairing { forgetting = it }
            if (Share.conflicts.isNotEmpty()) Card("Choose a save", "These were played on both devices without syncing in between. The one you don't choose is replaced on both.") {
                Share.conflicts.forEach { Versions(it) { version -> Share.choose(it, version) } }
            }
            Card("iPhone to Android", "What your iPhone has, to add to the library on this device. A game's saves come with it. BIOS and firmware from an older Kestrel Lab wait until you choose them.") {
                SwitchRow("Add games by themselves", "Games your iPhone sends go straight into the library.", Share.automatic) { Share.addByItself(it) }
                val new = Share.offers.count { !it.here }
                LinkRow("Choose what to add to this Android", when {
                    Share.picked.isNotEmpty() -> "${Share.picked.size} marked"
                    Share.wants.isNotEmpty() -> "Waiting for ${Share.wants.size}: added after the iPhone syncs"
                    Share.offers.isEmpty() -> "What your iPhone syncs shows up here"
                    new == 0 -> "Everything is on this device"
                    else -> "$new to choose from"
                }) { App.open(Page.WifiGet()) }
                if (Share.older.isNotEmpty()) Txt("Sending only what you choose needs the newest Kestrel Lab on ${Share.older.joinToString(" and ")}. Until then, everything it syncs is sent.", 13f,
                    weight = 500, colour = Color.White.copy(alpha = 0.7f), modifier = Modifier.padding(vertical = 8.dp))
            }
            Card("Android to iPhone", "What this device has, to send to your iPhone. In-game saves and save states need nothing turned on: they sync by themselves for every game both devices have. What you choose is sent the next time the iPhone syncs, to every device paired with this one.") {
                val count = Library.games.count { it.id in Share.sending && !it.inParts }
                val files = Share.sendingFiles.size
                LinkRow("Choose what to send to your iPhone", if (count + files == 0) "None yet" else amount(count, files)) { App.open(Page.WifiSend()) }
            }
            val space by produceState(0L, Share.status, Share.offers) { value = withContext(Dispatchers.IO) { Share.space() } }
            Card("Texture packs and manuals", "Both ways with every sync. Only what a device doesn't have goes across, and nothing is replaced.") {
                SwitchRow("HD texture packs", "Into Texture Packs, where the emulators read them. They can be large.", Prefs.syncTextures) { Prefs.syncTextures = it }
                SwitchRow("Manuals", "For games that have none on the other device.", Prefs.syncManuals) { Prefs.syncManuals = it }
            }
            Card("Files waiting to be added or sent", "What your iPhone sent that you haven't added yet, and what is on its way to it. Clearing them doesn't touch your library, your saves or your iPhone.") {
                LinkRow("Clear the waiting files", Formatter.formatShortFileSize(context, space)) { emptying = true }
            }
        }
    }
    if (warning) Ask("Before you turn this on",
        "Games your iPhone sends are added to the library, unless you turn that off on this page. An iPhone with an older Kestrel Lab first sends a shared copy of everything it syncs, its BIOS and firmware files too. " +
            "That can be many gigabytes, and this device has ${Formatter.formatShortFileSize(context, remember { Share.room() })} free. " +
            "To send less, turn on Choose which games sync on the iPhone first.\n\n" +
            "In-game saves and save states then update on both devices by themselves. If a game was played on both, you choose which save to keep, and the other one is replaced.\n\n" +
            "If the iPhone uses iCloud, Google Drive, Dropbox or a folder now, disconnect that on it first. Its games and saves stay.", "Turn on", { warning = false }) { Share.turn(true) }
    forgetting?.let { phone ->
        Ask("Forget ${phone.name}?", "It can't connect until it is paired again. Games and saves already on this device stay.", "Forget", { forgetting = null }) { Share.forget(phone) }
    }
    if (emptying) Ask("Clear the waiting files?", "Your library and saves stay on both devices. Games your iPhone sent that you haven't added yet are deleted from this one, and have to be sent again. Your iPhone has to be disconnected in its Cloud Sync settings and paired again.", "Clear",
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
    Card(if (Share.phones.isEmpty()) "Pair your iPhone" else "Paired", "Your iPhone can be paired with this device and your PC at once. If it uses iCloud, Google Drive, Dropbox or a folder now, disconnect that first; its games and saves stay. An older version of Kestrel Lab on the iPhone also has to be disconnected from your PC.") {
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
                "2. Under Your devices (Wi-Fi), tap Find my devices (or Add another device), then ${Share.deviceName}. An older version says Your PC and Find my PC." +
                (if (address != null) "\n    If it isn't found, tap Enter a device's address and type $address." else "") +
                "\n3. Type the code above. It works for 5 minutes.\n\n" +
                "An older Kestrel Lab on the iPhone sends its whole library. If it is a big one, turn on Choose which games sync there first: saves come last, and a full device stops them.", 14f, weight = 500, colour = Color.White.copy(alpha = 0.8f))
        }
        if (address == null) Txt("This device isn't on a Wi-Fi network right now.", 13f, weight = 600, colour = colours.rose, modifier = Modifier.padding(vertical = 8.dp))
    }
}

/** The versions of one save to choose from. */
@Composable
fun Versions(conflict: Conflict, choose: (Revision) -> Unit) {
    Column(Modifier.padding(vertical = 8.dp), Arrangement.spacedBy(6.dp)) {
        Txt(if (conflict.slot == Slots.BATTERY) conflict.title else "${conflict.title} · ${Slots.title(conflict.slot)}", 15f, weight = 800)
        conflict.versions.forEach { version ->
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Txt(version.device, 14f, weight = 600, lines = 1)
                    Txt(if (version.files.isEmpty()) "Deleted" else DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(version.time)), 12f,
                        weight = 500, colour = Wafer.copy(alpha = 0.6f))
                }
                Pill("Use this") { choose(version) }
            }
        }
    }
}
