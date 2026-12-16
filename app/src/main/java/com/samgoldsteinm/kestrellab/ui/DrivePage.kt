package com.samgoldsteinm.kestrellab.ui

import com.samgoldsteinm.kestrellab.Prefs
import android.accounts.AccountManager
import android.app.Activity
import android.content.ActivityNotFoundException
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.samgoldsteinm.kestrellab.App
import com.samgoldsteinm.kestrellab.Page
import com.samgoldsteinm.kestrellab.sync.Drive
import com.samgoldsteinm.kestrellab.sync.Google

/** Games, system files and saves the player's iPhone has put in Google Drive. */
@Composable
fun DriveScreen() {
    var leaving by remember { mutableStateOf(false) }
    val choose = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { answer ->
        if (answer.resultCode == Activity.RESULT_OK) answer.data?.getStringExtra(AccountManager.KEY_ACCOUNT_NAME)?.let(Drive::connect)
    }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { Drive.answered(it.resultCode == Activity.RESULT_OK) }
    LaunchedEffect(Unit) { if (Drive.offers.isEmpty()) Drive.run() else Drive.recount() }
    LaunchedEffect(Drive.question) {
        Drive.question?.let { question -> try { ask.launch(question) } catch (_: RuntimeException) { Drive.answered(false) } }
    }
    SettingsPage("Google Drive") {
        Card("Google Drive", "Kestrel Lab sees only the sync folder made by Kestrel Lab, not your other files. Getting games here only reads from Drive. To send saves, states and system files there too, turn on Cloud Sync with Google Drive.") {
            val account = Drive.account
            if (account == null) LinkRow("Connect Google Drive", "Choose the Google account your iPhone syncs to") {
                try { choose.launch(Google.chooser()) } catch (_: ActivityNotFoundException) { App.notice = "This device has no Google accounts." }
            } else {
                Txt(account, 15f, weight = 700, modifier = Modifier.padding(vertical = 8.dp), lines = 1)
                Drive.status?.let {
                    Row(Modifier.padding(vertical = 8.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(16.dp), color = colours.v, strokeWidth = 2.dp)
                        Txt(it, 13f, weight = 600)
                    }
                }
                Drive.problem?.let { Txt(it, 13f, weight = 600, colour = colours.rose, modifier = Modifier.padding(vertical = 8.dp)) }
                if (Drive.status == null) LinkRow("Look again", "For what your iPhone has synced since") { Drive.run() }
                LinkRow("Disconnect", "Games and saves already on this device stay") { leaving = true }
            }
        }
        if (Drive.account != null) Card("iPhone to Android", "A game comes with its newest in-game save, if this device has none for it. A save already here is never replaced. Keep Kestrel Lab open while it downloads; if it stops, it carries on from there next time.") {
            val new = Drive.offers.count { !it.here }
            LinkRow("Choose what to add to this Android", when {
                Drive.wants.isNotEmpty() -> "${Drive.wants.size} still to come"
                Drive.picked.isNotEmpty() -> "${Drive.picked.size} marked"
                Drive.offers.isEmpty() -> Drive.nothing
                new == 0 -> "Everything is on this device"
                else -> "$new to choose from"
            }) { App.open(Page.WifiGet(drive = true)) }
        }
        Card("Also from your other devices", "Only what this device doesn't have comes, and nothing here is replaced.") {
            SwitchRow("HD texture packs", "Into Texture Packs, where the emulators read them. They can be large.", Prefs.syncTextures) { Prefs.syncTextures = it; if (it) Drive.run() }
            SwitchRow("Manuals", "For games here that have none.", Prefs.syncManuals) { Prefs.syncManuals = it; if (it) Drive.run() }
        }
        Card("On your iPhone") {
            Txt("In Kestrel Lab, open Settings › Data › Cloud Sync and connect Google Drive. Its games show up here when its sync is done; a newer Kestrel Lab on the iPhone lists them as they arrive. " +
                "It has to be the sync folder you can see in Google Drive: an iPhone that was connected before there was one has to switch to it first. " +
                "Your BIOS, system files and firmware come here by themselves with each sync; the iPhone sends them while \"BIOS and system files\" is on in its Cloud Sync.", 14f, weight = 500,
                modifier = Modifier.padding(vertical = 8.dp))
        }
    }
    if (leaving) Ask("Disconnect Google Drive?", "Games and saves already on this device stay, and nothing in Google Drive is changed. A download that isn't finished is given up.", "Disconnect", { leaving = false }) { Drive.disconnect() }
}
