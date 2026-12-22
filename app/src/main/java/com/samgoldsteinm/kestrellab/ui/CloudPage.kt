package com.samgoldsteinm.kestrellab.ui

import android.accounts.AccountManager
import android.app.Activity
import android.content.ActivityNotFoundException
import android.net.Uri
import android.provider.DocumentsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.samgoldsteinm.kestrellab.App
import com.samgoldsteinm.kestrellab.Page
import com.samgoldsteinm.kestrellab.Prefs
import com.samgoldsteinm.kestrellab.sync.Cloud
import com.samgoldsteinm.kestrellab.sync.CloudPlace
import com.samgoldsteinm.kestrellab.sync.Dropbox
import com.samgoldsteinm.kestrellab.sync.Google
import com.samgoldsteinm.kestrellab.sync.PcSync
import com.samgoldsteinm.kestrellab.sync.SyncLog
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Settings › Data › Cloud Sync: saves, states and system files kept in step with the player's other devices through Google
 * Drive, a folder they choose, or their PC, as on the iPhone and the PC.
 */
@Composable
fun CloudScreen() {
    val context = LocalContext.current
    var leaving by remember { mutableStateOf(false) }
    var pairing by remember { mutableStateOf(false) }
    val account = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { answer ->
        if (answer.resultCode == Activity.RESULT_OK) answer.data?.getStringExtra(AccountManager.KEY_ACCOUNT_NAME)?.let(Cloud::connectDrive)
    }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { Cloud.answered(it.resultCode == Activity.RESULT_OK) }
    val folder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { tree: Uri? ->
        if (tree != null) Cloud.connectFolder(tree, runCatching { DocumentsContract.getTreeDocumentId(tree).substringAfterLast(':').substringAfterLast('/') }.getOrNull()?.ifBlank { null })
    }
    LaunchedEffect(Cloud.question) {
        Cloud.question?.let { question -> try { ask.launch(question) } catch (_: RuntimeException) { Cloud.answered(false) } }
    }
    LaunchedEffect(Unit) { Cloud.foreground() }
    val place = Cloud.place
    SettingsPage("Cloud Sync") {
        Card("Where", "In-game saves, save states, play time and your BIOS and system files stay the same on your iPhone, PC and this device. " +
            "Games you choose go there too, for your other devices to add, and games they put there can be added here.") {
            if (place == null) {
                LinkRow("Google Drive", "The \"Kestrel Lab Sync\" folder your iPhone or PC syncs to") {
                    try { account.launch(Google.chooser()) } catch (_: ActivityNotFoundException) { App.notice = "This device has no Google accounts." }
                }
                LinkRow("Dropbox", if (Dropbox.configured) "Sign in on Dropbox's own page. The same app folder as your iPhone's Dropbox sync"
                    else "Not set up in this build yet") {
                    if (!Dropbox.configured) App.notice = "Dropbox sign-in needs Kestrel Lab's Dropbox app key, which this build doesn't have yet."
                    else try { context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, Dropbox.begin())) }
                        catch (_: ActivityNotFoundException) { App.notice = "This device has no web browser for Dropbox's sign-in page." }
                }
                LinkRow("A folder", "On this device, an SD card, or a folder another app keeps in step with a cloud") {
                    try { folder.launch(null) } catch (_: ActivityNotFoundException) { App.notice = "This device has no folder picker." }
                }
                LinkRow("Your PC (Wi-Fi)", "Kestrel Lab on a PC on this Wi-Fi, with Wi-Fi sync on") { pairing = true }
            } else {
                Txt(place.title, 15f, weight = 700, modifier = Modifier.padding(vertical = 8.dp), lines = 2)
                Cloud.status?.let {
                    Row(Modifier.padding(vertical = 8.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(16.dp), color = colours.v, strokeWidth = 2.dp)
                        Txt(it, 13f, weight = 600, modifier = Modifier.weight(1f))
                        TextButton({ Cloud.stop() }) { Txt("Stop", 14f, weight = 700, colour = colours.v) }
                    }
                }
                Cloud.problem?.let { Txt(it, 13f, weight = 600, colour = colours.rose, modifier = Modifier.padding(vertical = 8.dp)) }
                Txt("Last sync: " + (place.last?.let { DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(it * 1000)) } ?: "not yet"),
                    13f, weight = 500, colour = Color.White.copy(alpha = 0.7f), modifier = Modifier.padding(vertical = 4.dp))
                LinkRow("Sync now", "It also syncs by itself when you open Kestrel Lab and when a game ends") { Cloud.sync() }
                LinkRow("Restore games removed from this device", "Removing a game from your library keeps its cloud copy") {
                    val count = Cloud.restoreRemoved()
                    App.notice = when (count) { 0 -> "No games were removed from this device since they came."; 1 -> "Bringing back 1 game."; else -> "Bringing back $count games." }
                }
                LinkRow("Disconnect", "Nothing is deleted, here or there") { leaving = true }
            }
        }
        if (place != null) {
            if (Cloud.conflicts.isNotEmpty()) Card("Choose a save", "These were played on two devices without syncing in between. The one you don't choose is replaced everywhere.") {
                Cloud.conflicts.forEach { Versions(it) { version -> Cloud.choose(it, version) } }
            }
            Card("To your other devices", "Only what you choose, and what another device asks for. What was sent stays when a sync is stopped or cut off: the next one carries on.") {
                val chosen = Cloud.sending.size
                LinkRow("Choose games to send", if (chosen == 0) "None yet" else if (chosen == 1) "1 game" else "$chosen games") { App.open(Page.WifiSend(cloud = true)) }
            }
            Card("From your other devices", "Games they have put there, to add to the library here. Their saves and states come with them.") {
                if (place.kind == CloudPlace.DRIVE) LinkRow("Get games from Google Drive", "Downloads go on where they stopped") { App.open(Page.Drive) }
                else {
                    val new = Cloud.offers.count { !it.here && it.game != null }
                    LinkRow("Choose what to add to this Android", when {
                        Cloud.picked.isNotEmpty() -> "${Cloud.picked.size} marked"
                        Cloud.wants.isNotEmpty() -> "Waiting for ${Cloud.wants.size}"
                        new == 0 -> "Nothing new"
                        else -> "$new to choose from"
                    }) { App.open(Page.WifiGet(cloud = true)) }
                }
            }
            Card("Also sync") {
                SwitchRow("BIOS and system files", "Both ways, with every sync. A file already here is never replaced.", place.bios) { Cloud.bios(it) }
                SwitchRow("HD texture packs", "Into Texture Packs, where the emulators read them. They can be large.", Prefs.syncTextures) { Prefs.syncTextures = it; Cloud.sync() }
                SwitchRow("Manuals", "For games that have none on the other device.", Prefs.syncManuals) { Prefs.syncManuals = it; Cloud.sync() }
            }
        }
        Card("Sync log", "What Cloud Sync did, to send with a problem report. It holds no passwords or keys.") {
            LinkRow("Send sync log") { SyncLog.share(context) }
        }
    }
    if (leaving) Ask("Disconnect Cloud Sync?", "Your games, saves and states stay on this device, and nothing is removed from the sync folder.", "Disconnect", { leaving = false }) { Cloud.disconnect() }
    if (pairing) PcPairing({ pairing = false }) { host, code ->
        Cloud.pair(host, code).also { if (it == null) pairing = false }
    }
}

/** Finding the PC and typing the code it shows. */
@Composable
private fun PcPairing(close: () -> Unit, pair: suspend (String, String) -> String?) {
    var host by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    var found by remember { mutableStateOf<List<Pair<String, String>>?>(null) }
    var trying by remember { mutableStateOf(false) }
    // Said in the window itself: a notice would be behind it.
    var problem by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(Unit) { found = withContext(Dispatchers.IO) { PcSync.browse() } }
    val style = TextStyle(fontFamily = Rounded, fontSize = 16.sp)
    AlertDialog(close, {
        val ready = !trying && host.isNotBlank() && code.isNotBlank()
        TextButton({
            trying = true
            problem = null
            keyboard?.hide()
            scope.launch { try { problem = pair(host, code) } finally { trying = false } }
        }, enabled = ready) { Txt("Pair", 15f, colour = if (ready) colours.v else Color.White.copy(alpha = 0.4f)) }
    },
        dismissButton = { TextButton(close) { Txt("Cancel", 15f) } },
        title = { Txt("Your PC", 20f, weight = 800) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Txt("On the PC, open Kestrel Lab, turn on Wi-Fi sync and choose Pair a phone. It shows a code.", 14f, weight = 500,
                    colour = Color.White.copy(alpha = 0.8f), modifier = Modifier.padding(bottom = 8.dp))
                when (val list = found) {
                    null -> Txt("Looking for PCs on this Wi-Fi…", 13f, weight = 600)
                    else -> if (list.isEmpty()) Txt("None found. Type the PC's address instead.", 13f, weight = 600)
                        else list.forEach { (name, address) -> ChoiceRow(name, address, host == address) { host = address; problem = null } }
                }
                OutlinedTextField(host, { host = it; problem = null }, Modifier.fillMaxWidth().padding(top = 6.dp), label = { Txt("PC's address", 13f, weight = 500) }, singleLine = true, textStyle = style)
                OutlinedTextField(code, { code = it; problem = null }, Modifier.fillMaxWidth().padding(top = 6.dp), label = { Txt("Code", 13f, weight = 500) }, singleLine = true, textStyle = style)
                if (trying) Row(Modifier.padding(top = 12.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(16.dp), color = colours.v, strokeWidth = 2.dp)
                    Txt("Pairing with your PC…", 14f, weight = 600)
                }
                problem?.let { Txt(it, 14f, weight = 600, colour = colours.rose, modifier = Modifier.padding(top = 12.dp)) }
            }
        })
}
