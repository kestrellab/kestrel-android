package com.samgoldsteinm.kestrellab.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.samgoldsteinm.kestrellab.App
import com.samgoldsteinm.kestrellab.Page
import com.samgoldsteinm.kestrellab.emulation.CommunityOnline
import com.samgoldsteinm.kestrellab.emulation.CommunityRules
import com.samgoldsteinm.kestrellab.emulation.OnlineConsole
import com.samgoldsteinm.kestrellab.emulation.WfcServer
import com.samgoldsteinm.kestrellab.library.Game
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Settings › Playing › Online, as on the iPhone (OnlineSettingsView.swift): which consoles play online, the community
 * servers they use and the names other players see. A game's own settings can turn it on or off for that game alone
 * (OnlineGameRow). Room-code play has its own page (Online.kt).
 */
@Composable
fun OnlineSettingsScreen() {
    val context = LocalContext.current
    // The console waiting for the player to read the note about community servers.
    var pending by remember { mutableStateOf<OnlineConsole?>(null) }
    fun turn(console: OnlineConsole, on: Boolean) {
        if (on && !CommunityOnline.noticeAccepted) pending = console else CommunityOnline.setForAll(console, on)
    }
    @Composable
    fun toggle(console: OnlineConsole, title: String = console.featureName) =
        SwitchRow(title, "For every game. A game's own setting wins.", CommunityOnline.noticeAccepted && CommunityOnline.forAll(console)) { turn(console, it) }

    SettingsPage("Online") {
        Txt("Online play is off until you turn it on, here for every game of a console or in a game's own settings. It uses servers run by volunteers, " +
            "never Nintendo's or Sony's.", 14f, weight = 500, colour = Color.White.copy(alpha = 0.75f))
        Card("Guides") {
            LinkRow("How to play online", "A short animation of each way, step by step") { App.open(Page.OnlineGuide("friend")) }
            LinkRow("Play with a friend by room code", "Older consoles and the GameCube, between Android, iPhone and PC") { App.open(Page.Online()) }
        }
        Card(OnlineConsole.Dreamcast.title, OnlineConsole.Dreamcast.help) {
            LinkRow("Show me how") { App.open(Page.OnlineGuide("dreamcast")) }
            toggle(OnlineConsole.Dreamcast)
            SwitchRow("Broadband adapter instead of the modem", "For the few games made for the adapter. Most online games use the modem.",
                CommunityOnline.text(OnlineConsole.Dreamcast, "bba") == "true") { CommunityOnline.setText(OnlineConsole.Dreamcast, "bba", it.toString()) }
        }
        Card(OnlineConsole.Psp.title, OnlineConsole.Psp.help) {
            LinkRow("Show me how") { App.open(Page.OnlineGuide("psp")) }
            toggle(OnlineConsole.Psp)
            val server = CommunityOnline.text(OnlineConsole.Psp, "server").ifEmpty { CommunityRules.pspServers[0].host }
            PickRow("Ad hoc server", CommunityRules.pspServers.map { Option(it.host, it.name, it.detail) } + Option(CommunityRules.CUSTOM, "Your own server"), server) {
                CommunityOnline.setText(OnlineConsole.Psp, "server", it)
            }
            if (server == CommunityRules.CUSTOM) Field("Server address", CommunityOnline.text(OnlineConsole.Psp, "customServer"), KeyboardType.Uri) {
                CommunityOnline.setText(OnlineConsole.Psp, "customServer", it.take(100))
            }
            val nickname = CommunityOnline.text(OnlineConsole.Psp, "nickname")
            Field("Nickname", nickname) { CommunityOnline.setText(OnlineConsole.Psp, "nickname", CommunityRules.cleanPspNickname(it)) }
            if (nickname.isNotEmpty() && nickname.length < 3) Note("A nickname needs at least 3 letters or digits.", warn = true)
        }
        Card(OnlineConsole.GameCube.title, OnlineConsole.GameCube.help) {
            LinkRow("Show me how") { App.open(Page.OnlineGuide("gamecube")) }
            toggle(OnlineConsole.GameCube)
            val adapter = CommunityRules.gameCubeAdapter(CommunityOnline.store)
            PickRow("Adapter", CommunityRules.Adapter.entries.map { Option(it, it.title) }, adapter) { CommunityOnline.setText(OnlineConsole.GameCube, "adapter", it.key) }
            if (adapter == CommunityRules.Adapter.XLink) {
                val address = CommunityOnline.text(OnlineConsole.GameCube, "xlinkIP")
                Field("XLink Kai computer's address", address, KeyboardType.Decimal) { CommunityOnline.setText(OnlineConsole.GameCube, "xlinkIP", it.take(15)) }
                if (!CommunityRules.isIPv4(address.trim()))
                    Note("The local address of the computer running XLink Kai, such as 192.168.1.20. Without it the adapter stays unplugged.")
            } else {
                val dns = CommunityOnline.text(OnlineConsole.GameCube, "dns")
                Field("DNS server (${CommunityRules.DEFAULT_GAMECUBE_DNS})", dns, KeyboardType.Decimal) { CommunityOnline.setText(OnlineConsole.GameCube, "dns", it.take(15)) }
                if (dns.isNotEmpty() && !CommunityRules.isIPv4(dns.trim())) Note("Not an address: Schtserv's is used.", warn = true)
            }
        }
        WfcCard(::turn)
        Card("Servers and their rules", CommunityRules.NOTICE_TEXT) {
            listOf("DCNet (Dreamcast)" to "https://flyca.st/",
                "PPSSPP's ad hoc server list" to "https://www.ppsspp.org/docs/multiplayer/adhoc-servers/",
                "PPSSPP's infrastructure servers" to "https://www.ppsspp.org/docs/multiplayer/infrastructure-servers/",
                "Schtserv rules (Phantasy Star Online)" to "https://www.schtserv.com/forums/app.php/schtserv-server-rules",
                "XLink Kai disclaimer and privacy" to "https://www.teamxlink.co.uk/disclaimer",
                "Wiimmfi (DS and Wii)" to "https://wiimmfi.de/",
                "WiiLink WFC (DS and Wii)" to "https://wfc.wiilink.ca/",
                "PKMClassic (Pokémon DS)" to "https://pkmnclassic.net/").forEach { (name, link) ->
                LinkRow(name) { runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(link))) } }
            }
        }
    }
    pending?.let { console ->
        CommunityNotice({ pending = null }) { CommunityOnline.noticeAccepted = true; CommunityOnline.setForAll(console, true) }
    }
}

/** Nintendo Wi-Fi for the DS and the Wii: the switches, the community servers, the list's refresh and the login's reset. */
@Composable
private fun WfcCard(turn: (OnlineConsole, Boolean) -> Unit) {
    val scope = rememberCoroutineScope()
    var info by remember { mutableStateOf<WfcServer?>(null) }
    var refreshing by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var resetting by remember { mutableStateOf(false) }
    val chosen = CommunityOnline.chosen()
    Card("Nintendo Wi-Fi (DS & Wii)", "Nintendo closed its Nintendo Wi-Fi Connection in 2014. These community servers took its place, and Kestrel Lab only " +
        "ever sends DS and Wii games to the one you pick, never to Nintendo. Every player you meet must use the same server. In the game, use its own " +
        "Nintendo WFC menu.") {
        LinkRow("Show me how (DS)") { App.open(Page.OnlineGuide("ds")) }
        LinkRow("Show me how (Wii)") { App.open(Page.OnlineGuide("wii")) }
        val ds = CommunityOnline.dsCoreHere
        SwitchRow("Nintendo DS", if (ds) "For every DS game. A game's own setting wins." else "Not available in this version yet: it needs the DS core with Wi-Fi (melonDS DS).",
            ds && CommunityOnline.noticeAccepted && CommunityOnline.forAll(OnlineConsole.Ds)) { if (ds) turn(OnlineConsole.Ds, it) }
        SwitchRow("Wii", "For every Wii game. A game's own setting wins.", CommunityOnline.noticeAccepted && CommunityOnline.forAll(OnlineConsole.Wii)) { turn(OnlineConsole.Wii, it) }
        Txt("Server", 13f, weight = 600, colour = Wafer.copy(alpha = 0.6f), modifier = Modifier.padding(top = 8.dp))
        CommunityOnline.servers.forEach { server ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) { ChoiceRow(server.name, server.bestFor, chosen?.id == server.id) { CommunityOnline.choose(server) } }
                Icon(Icons.Outlined.Info, "About ${server.name}", Modifier.padding(start = 6.dp).size(40.dp).tap(20.dp) { info = server }.padding(9.dp), Color.White.copy(alpha = 0.8f))
            }
        }
        if (CommunityOnline.servers.isEmpty()) Note("No server list. Tap Refresh server list.")
        chosen?.let { Note(CommunityRules.wfcNote(it)) }
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                LinkRow("Refresh server list", "From Kestrel Lab's own copy on GitHub") {
                    if (refreshing) return@LinkRow
                    refreshing = true
                    message = null
                    scope.launch { message = CommunityOnline.refresh(); refreshing = false }
                }
            }
            if (refreshing) CircularProgressIndicator(Modifier.size(20.dp), color = colours.v, strokeWidth = 2.dp)
        }
        message?.let { Note(it) }
        LinkRow("Reset Nintendo Wi-Fi login") { resetting = true }
    }
    info?.let { server ->
        val context = LocalContext.current
        AlertDialog({ info = null }, { TextButton({ info = null }) { Txt("OK", 15f) } },
            dismissButton = { if (server.site.isNotEmpty()) TextButton({ info = null; runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(server.site))) } }) { Txt("Open website", 15f) } },
            title = { Txt(server.name, 20f, weight = 800) },
            text = { Txt(server.info + "\n\nDNS server: " + server.dns, 15f, weight = 500, colour = Wafer.copy(alpha = 0.8f), modifier = Modifier.verticalScroll(rememberScrollState())) })
    }
    if (resetting) Ask("Reset Nintendo Wi-Fi login?", "This clears the Wi-Fi login the DS and the Wii keep for Nintendo Wi-Fi Connection. Your friend codes in every DS " +
        "and Wii game are lost and your friends must add you again; some servers also treat you as a new player. Game saves stay. Do this when you change " +
        "servers and a game won't connect.", "Reset", { resetting = false }) {
        scope.launch {
            val removed = withContext(Dispatchers.IO) { CommunityOnline.resetLogins() }
            message = if (removed > 0) "The Nintendo Wi-Fi login is reset. The next connection makes a new one." else "There was no Nintendo Wi-Fi login to reset."
        }
    }
}

/** The note about community servers, the first time online play is turned on. */
@Composable
fun CommunityNotice(close: () -> Unit, accept: () -> Unit) {
    AlertDialog(close, { TextButton({ close(); accept() }) { Txt("Turn on", 15f, colour = colours.v) } },
        dismissButton = { TextButton(close) { Txt("Cancel", 15f) } },
        title = { Txt(CommunityRules.NOTICE_TITLE, 20f, weight = 800) },
        text = { Txt(CommunityRules.NOTICE_TEXT, 15f, weight = 500, colour = Wafer.copy(alpha = 0.8f), modifier = Modifier.verticalScroll(rememberScrollState())) })
}

/**
 * A game's own online switch, in Game settings, for the consoles that play online through community servers. Until
 * changed it follows Settings › Online. Turning it on the first time shows the note about community servers.
 */
@Composable
fun OnlineGameRow(game: Game) {
    val console = OnlineConsole.of(game.system) ?: return
    if (!CommunityOnline.available(console)) return
    var asking by remember { mutableStateOf(false) }
    val choice = CommunityOnline.gameChoice(game)
    val on = CommunityOnline.noticeAccepted && (choice ?: CommunityOnline.forAll(console))
    SwitchRow(console.featureName, if (choice == null) "Follows Settings › Online. Changes apply the next time you start this game."
        else "For this game. Changes apply the next time you start it.", on) { next ->
        if (next && !CommunityOnline.noticeAccepted) asking = true else CommunityOnline.setGameChoice(game, next)
    }
    if (asking) CommunityNotice({ asking = false }) { CommunityOnline.noticeAccepted = true; CommunityOnline.setGameChoice(game, true) }
}

/** A line of text to type: what is typed is kept at once. */
@Composable
private fun Field(label: String, value: String, keyboard: KeyboardType = KeyboardType.Ascii, change: (String) -> Unit) {
    OutlinedTextField(value, change, Modifier.fillMaxWidth().padding(vertical = 6.dp), singleLine = true,
        label = { Txt(label, 13f, weight = 500) }, textStyle = TextStyle(fontFamily = Rounded, fontSize = 16.sp),
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, keyboardType = keyboard))
}

@Composable
private fun Note(text: String, warn: Boolean = false) =
    Txt(text, 12f, weight = 500, colour = if (warn) Color(0xFFFF8A8A) else Wafer.copy(alpha = 0.6f), modifier = Modifier.padding(vertical = 4.dp))

