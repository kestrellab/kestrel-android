package com.samgoldsteinm.kestrellab.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.samgoldsteinm.kestrellab.emulation.OnlineConsole
import kotlinx.coroutines.delay

/** One line of a drawn screen. Kind: header, button, switch, value, text (a game's own menu line). */
data class GuideRow(val kind: String, val text: String, val value: String = "")

/** A step: what to do, the screen to do it on (drawn), and which row to choose (-1: just look). `after` is that row's value once chosen. */
data class GuideStep(val caption: String, val screen: String, val rows: List<GuideRow>, val target: Int = -1, val after: String? = null)

/**
 * "How to play online" (the iPhone's OnlineTutorial.swift, the PC's OnlineGuides): for each way of playing online, the
 * screens to go through, drawn here with this app's own words, and the row to choose lit up, played step by step like a
 * short video, with the written steps below.
 */
class OnlineGuide(val id: String, val title: String, val note: String, val steps: List<GuideStep>) {
    companion object {
        private fun header(text: String) = GuideRow("header", text)
        private fun button(text: String, value: String = "") = GuideRow("button", text, value)
        private fun switch(text: String, on: Boolean) = GuideRow("switch", text, if (on) "on" else "off")
        private fun value(text: String, value: String) = GuideRow("value", text, value)
        private fun game(vararg lines: String) = lines.map { GuideRow("text", it) }

        private const val SERVERS = "Online"
        private val open = GuideStep("Open Settings › Playing, then Online.", "Settings",
            listOf(header("Online"), button("Online", "Dreamcast, PSP, GameCube, DS and Wii"), button("Play with a friend by room code")), 1)
        private fun turnOn(console: OnlineConsole) = GuideStep("Under ${console.title}, turn on ${console.featureName}. The first time, read the note about " +
            "community servers and choose Turn on.", SERVERS, listOf(header(console.title), switch(console.featureName, false)), 1, "on")
        private fun server(pick: String) = GuideStep("Under Nintendo Wi-Fi, pick a server. $pick", SERVERS,
            listOf(header("Nintendo Wi-Fi (DS & Wii)"), button("Wiimmfi"), button("WiiLink WFC"), button("Refresh server list")), 2, "✓")
        private fun wfcOn(name: String) = GuideStep("Under Nintendo Wi-Fi, turn on $name. The first time, read the note about community servers and " +
            "choose Turn on.", SERVERS, listOf(header("Nintendo Wi-Fi (DS & Wii)"), switch(name, false)), 1, "on")

        val all = listOf(
            OnlineGuide("friend", "With a friend", "For the older consoles, such as NES, SNES, Genesis, Game Boy, PlayStation and Nintendo 64, and the GameCube. " +
                "Everyone needs their own copy of exactly the same game file. Friends on an iPhone or a PC can join too.", listOf(
                GuideStep("Open the game's page and tap Play online.", "Super Mario Bros.", listOf(button("Play"), button("Play online", "With friends, by room code")), 1),
                GuideStep("Tap Open a room. The game starts, and the room code shows over it.", "Play online",
                    listOf(header("Host"), button("Open a room for Super Mario Bros."), header("Join a friend"), value("Room code", "")), 1),
                GuideStep("Send the code to your friend. It stays in the pause menu, with Copy and Share.", "Paused",
                    listOf(button("Resume"), value("Room code", "LJ32LB"), button("Close the room")), 1),
                GuideStep("Your friend opens Play online from any game's page, or from Settings › Playing › Online, and types the code.", "Your friend's Play online",
                    listOf(header("Join a friend"), value("Room code", "")), 1, "LJ32LB"),
                GuideStep("Kestrel Lab finds the same game in their library, and it starts on both. Their own saves aren't touched.", "The game",
                    game("PLAYER 2 JOINED", "", "▶ 1 PLAYER GAME", "   2 PLAYER GAME")),
            )),
            OnlineGuide("dreamcast", "Dreamcast", "Works with Phantasy Star Online, Quake III Arena, ChuChu Rocket!, Alien Front Online, Daytona USA and about 60 more.", listOf(
                open, turnOn(OnlineConsole.Dreamcast),
                GuideStep("Start the game and open its network or online menu. Any dial-up login works (DCNet suggests flycast1 / password).", "The game",
                    game("NETWORK SETTINGS", "User: flycast1", "Password: ********", "", "▶ CONNECT")),
                GuideStep("The game dials out and Flycast's DCNet connects it to the community servers.", "The game", game("DIALING…", "", "CONNECTED", "Welcome to the lobby")),
            )),
            OnlineGuide("psp", "PSP", "For ad hoc games such as Monster Hunter Freedom Unite, Tekken 6 and Dissidia. Every player must pick the same server.", listOf(
                open, turnOn(OnlineConsole.Psp),
                GuideStep("Pick an ad hoc server. Everyone you play with must pick the same one.", SERVERS,
                    listOf(header("PlayStation Portable"), value("Ad hoc server", "Socom Adhoc Server"), value("Nickname", "")), 1),
                GuideStep("Type a nickname of at least 3 letters or digits. Other players see it.", SERVERS,
                    listOf(header("PlayStation Portable"), value("Ad hoc server", "Socom Adhoc Server"), value("Nickname", "")), 2, "Kestrel"),
                GuideStep("In the game, choose its ad hoc or multiplayer mode and make or join a room with your friends.", "The game",
                    game("MULTIPLAYER", "▶ AD HOC PARTY", "   CREATE ROOM", "   JOIN ROOM")),
            )),
            OnlineGuide("gamecube", "GameCube", "Built in is for Phantasy Star Online and Homeland. XLink Kai is for the LAN games (Mario Kart: Double Dash!!, " +
                "Kirby Air Ride, 1080° Avalanche) and needs a computer on the same Wi-Fi running XLink Kai.", listOf(
                open, turnOn(OnlineConsole.GameCube),
                GuideStep("For Phantasy Star Online or Homeland, keep Adapter on Built in and leave the DNS box empty: Schtserv's server is used.", SERVERS,
                    listOf(header("GameCube"), value("Adapter", "Built in"), value("DNS server (3.18.217.27)", "")), 1),
                GuideStep("Start the game and choose its online option. It connects to the community server.", "The game", game("PHANTASY STAR ONLINE", "▶ ONLINE", "", "Connecting…")),
                GuideStep("For LAN games (Mario Kart: Double Dash!!, Kirby Air Ride), run XLink Kai on a computer on the same Wi-Fi, set Adapter to XLink Kai and " +
                    "type that computer's address.", SERVERS, listOf(header("GameCube"), value("Adapter", "XLink Kai"), value("XLink Kai computer's address", "")), 2, "192.168.1.20"),
                GuideStep("Then start the game's LAN mode. XLink Kai links it with players everywhere as if they were in the same room.", "The game",
                    game("LAN MODE", "▶ START", "", "Players: 2")),
            )),
            OnlineGuide("ds", "DS", "For DS games that used Nintendo Wi-Fi Connection: Mario Kart DS, the Pokémon games, Animal Crossing: Wild World, Tetris DS and more.", listOf(
                open, wfcOn("Nintendo DS"), server("Everyone you play with must use the same one."),
                GuideStep("Start the game and choose its Nintendo WFC option. The first time, the game makes a new login and friend code.", "The game",
                    game("MARIO KART DS", "▶ NINTENDO WFC", "   FRIEND ROSTER", "", "Connecting…")),
                GuideStep("Race or trade with players worldwide, or add friends by their friend codes.", "The game", game("WORLDWIDE", "Players found: 11", "", "▶ START")),
            )),
            OnlineGuide("wii", "Wii", "For Wii games that used Nintendo Wi-Fi Connection. With WiiLink WFC, Mario Kart Wii and about 300 other Wii discs work.", listOf(
                open, wfcOn("Wii"), server("WiiLink WFC works with Mario Kart Wii and about 300 other discs."),
                GuideStep("Start the game and choose its Nintendo WFC option. The first time, the game makes a new login and friend code.", "The game",
                    game("MARIO KART WII", "▶ NINTENDO WFC", "   FRIEND ROSTER", "", "Connecting…")),
                GuideStep("Race or trade with players worldwide, or add friends by their friend codes.", "The game", game("WORLDWIDE", "Players found: 11", "", "▶ START")),
            )),
        )

        fun of(id: String) = all.firstOrNull { it.id == id } ?: all.first()
    }
}

/** The guide on screen: plays like a video (play, pause, back, next, a step to jump to), drawn live in the app's look. */
@Composable
fun OnlineGuideScreen(start: String) {
    var guide by remember { mutableStateOf(OnlineGuide.of(start)) }
    var step by remember { mutableIntStateOf(0) }
    // 0 the screen appears, 1 the row to choose lights up, 2 it is chosen.
    var phase by remember { mutableIntStateOf(0) }
    var playing by remember { mutableStateOf(true) }
    var run by remember { mutableIntStateOf(0) }
    fun go(to: Int) { step = to.coerceIn(0, guide.steps.lastIndex); phase = 0; run++ }
    LaunchedEffect(guide, run, playing) {
        if (!playing) { phase = 2; return@LaunchedEffect }
        while (true) {
            phase = 0
            delay(900); phase = 1
            delay(1100); phase = 2
            delay(1800L + guide.steps[step].caption.length * 35L)
            if (step == guide.steps.lastIndex) { playing = false; return@LaunchedEffect }
            step++
        }
    }
    SettingsPage("How to play online") {
        Row(Modifier.horizontalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
            OnlineGuide.all.forEach { item -> Choice(item.title, item.id == guide.id) { guide = item; step = 0; playing = true; run++ } }
        }
        val current = guide.steps[step]
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.widthIn(max = 460.dp).fillMaxWidth().heightIn(min = 250.dp).glass(20.dp, 0.45f).padding(horizontal = 28.dp, vertical = 14.dp), Alignment.Center) {
                AnimatedContent(guide.id to step, transitionSpec = { fadeIn(moving(spring())) togetherWith fadeOut(moving(spring())) }, label = "guide") { (_, at) ->
                    GuideScreen(guide.steps.getOrNull(at) ?: current, if (at == step) phase else 2)
                }
            }
            Txt(current.caption, 16f, weight = 700, modifier = Modifier.heightIn(min = 44.dp).padding(horizontal = 8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                Pill("Back") { go(step - 1) }
                Pill(if (playing) "Pause" else "Play") {
                    if (!playing && step == guide.steps.lastIndex) step = 0
                    playing = !playing
                    run++
                }
                Pill("Next") { go(step + 1) }
                Txt("Step ${step + 1} of ${guide.steps.size}", 13f, weight = 600, colour = Wafer.copy(alpha = 0.6f))
            }
        }
        Card("Steps", guide.note) {
            guide.steps.forEachIndexed { index, item ->
                Row(Modifier.fillMaxWidth().tap(12.dp, lift = 1.01f) { go(index) }.padding(vertical = 8.dp), Arrangement.spacedBy(12.dp)) {
                    Box(Modifier.size(26.dp).background(if (index == step) colours.v else Color.White.copy(alpha = 0.1f), CircleShape), Alignment.Center) {
                        Txt("${index + 1}", 13f, weight = 800)
                    }
                    Txt(item.caption, 14f, weight = 500, colour = Wafer.copy(alpha = if (index == step) 1f else 0.6f), modifier = Modifier.weight(1f))
                }
            }
        }
    }
}

/** A step's screen: its name, then its rows, the one to choose ringed (phase 1) and then chosen (phase 2). */
@Composable
private fun GuideScreen(step: GuideStep, phase: Int) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Txt(step.screen, 13f, weight = 700, colour = Wafer.copy(alpha = 0.6f), modifier = Modifier.align(Alignment.CenterHorizontally))
        step.rows.forEachIndexed { index, row ->
            when (row.kind) {
                "header" -> Txt(row.text.uppercase(), 11f, weight = 800, colour = Wafer.copy(alpha = 0.55f), modifier = Modifier.padding(start = 12.dp, top = 2.dp))
                "text" -> Txt(row.text, 15f, weight = 700, modifier = Modifier.padding(start = 12.dp))
                else -> {
                    val target = index == step.target
                    val chosen = target && phase == 2
                    val ring by animateFloatAsState(if (target && phase > 0) 1f else 0f, moving(spring()), label = "ring")
                    val shown = if (chosen && step.after != null) step.after else row.value
                    Row(Modifier.fillMaxWidth().height(36.dp).background(Color.White.copy(alpha = if (chosen) 0.2f else 0.08f), RoundedCornerShape(10.dp))
                        .border(2.dp, colours.v.copy(alpha = ring), RoundedCornerShape(10.dp)).padding(horizontal = 12.dp),
                        Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                        Txt(row.text, 14f, weight = 600, lines = 1, modifier = Modifier.weight(1f))
                        if (row.kind == "switch") Box(Modifier.alpha(1f)) { KestrelSwitch(shown == "on") }
                        else if (shown.isNotEmpty()) Txt(shown, 13f, weight = 600, colour = Wafer.copy(alpha = 0.7f), lines = 1)
                    }
                }
            }
        }
    }
}
