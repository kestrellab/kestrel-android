package com.samgoldsteinm.kestrellab.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.samgoldsteinm.kestrellab.emulation.Achievements
import com.samgoldsteinm.kestrellab.emulation.AchievementRecords
import androidx.compose.material.icons.rounded.EmojiEvents

/** Settings › Playing: signing in to RetroAchievements. */
@Composable
fun AchievementsCard() {
    Card("RetroAchievements", "A free community site (retroachievements.org) with achievements for older games. Only your name and a sign-in token are kept " +
        "on this device, never your password. Achievements are off in online rooms.") {
        val user = Achievements.user
        if (user != null) {
            Txt("Signed in as $user · ${Achievements.points} points", 15f, weight = 600, modifier = Modifier.padding(vertical = 6.dp))
            SwitchRow("Achievements while playing", "Unlocks show at the bottom of the screen.", Achievements.onState) { Achievements.on = it }
            SwitchRow("Show challenge badges", "Badges for achievements the game is tracking right now, at the top of the screen until you earn or fail them.",
                Achievements.showChallengesState) { Achievements.showChallenges = it }
            LinkRow("Sign out") { Achievements.signOut() }
        } else {
            var name by remember { mutableStateOf("") }
            var password by remember { mutableStateOf("") }
            val style = TextStyle(fontFamily = Rounded, fontSize = 16.sp)
            OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), label = { Txt("Name", 13f, weight = 500) }, singleLine = true, textStyle = style)
            OutlinedTextField(password, { password = it }, Modifier.fillMaxWidth().padding(top = 6.dp), label = { Txt("Password", 13f, weight = 500) },
                singleLine = true, textStyle = style, visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))
            Achievements.problem?.let { Txt(it, 13f, weight = 500, colour = colours.rose, modifier = Modifier.padding(top = 6.dp)) }
            Row(Modifier.fillMaxWidth(), Arrangement.End, Alignment.CenterVertically) {
                TextButton({ Achievements.signIn(name, password); password = "" }, enabled = name.isNotBlank() && password.isNotEmpty() && !Achievements.signingIn) {
                    Txt(if (Achievements.signingIn) "Signing in…" else "Sign in", 15f, colour = colours.v)
                }
            }
        }
    }
}

/** Settings › Playing, under the sign-in: where achievements can be earned here. */
@Composable
fun AchievementConsolesCard() {
    Card("Consoles with achievements", "Achievements load when a game starts. Disc games are recognised from the disc itself, as RetroAchievements lists them.") {
        Txt(Achievements.consoles().joinToString(", ") + ".", 14f, weight = 500, colour = Wafer.copy(alpha = 0.8f), modifier = Modifier.padding(vertical = 8.dp))
    }
}

/** Pause menu: the game's achievements, and its leaderboards when it has any. */
@Composable
fun AchievementsList() {
    val boards = remember { Achievements.leaderboards() }
    var showing by remember { mutableStateOf(false) }
    if (boards.isNotEmpty()) Row(Modifier.fillMaxWidth().padding(bottom = 4.dp), Arrangement.spacedBy(8.dp)) {
        Choice("Achievements", !showing) { showing = false }
        Choice("Leaderboards", showing) { showing = true }
    }
    if (showing) Leaderboards(boards) else AchievementRows()
}

@Composable
private fun Choice(text: String, on: Boolean, action: () -> Unit) {
    Box(Modifier.tap(17.dp, lift = 1.03f, action = action).height(34.dp).glass(17.dp, if (on) 0f else 0.2f, lifted = false)
        .background(if (on) colours.u.copy(alpha = 0.45f) else Color.Transparent, RoundedCornerShape(17.dp)).padding(horizontal = 14.dp), Alignment.Center) {
        Txt(text, 13f, weight = 700, lines = 1)
    }
}

/** The game's leaderboards; one opened shows its Top 50, or the 50 around you. */
@Composable
private fun Leaderboards(boards: List<Achievements.Leaderboard>) {
    var open by remember { mutableStateOf<Achievements.Leaderboard?>(null) }
    var around by remember { mutableStateOf(false) }
    val board = open
    if (board == null) {
        boards.forEach { item ->
            Column(Modifier.fillMaxWidth().tap(10.dp, lift = 1.01f) { open = item; around = false; Achievements.fetch(item.id, false) }.padding(vertical = 6.dp)) {
                Txt(item.title, 15f, weight = 600)
                if (item.description.isNotEmpty()) Txt(item.description, 12f, weight = 500, colour = Wafer.copy(alpha = 0.6f))
            }
        }
        return
    }
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        Txt(board.title, 15f, weight = 700, modifier = Modifier.weight(1f))
        Pill("All") { open = null }
    }
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), Arrangement.spacedBy(8.dp)) {
        Choice("Top 50", !around) { around = false; Achievements.fetch(board.id, false) }
        Choice("Around you", around) { around = true; Achievements.fetch(board.id, true) }
    }
    val shown = Achievements.entries?.takeIf { it.board == board.id && it.around == around }
    val rows = shown?.rows
    when {
        shown?.problem != null -> Txt(shown.problem, 13f, weight = 500, colour = colours.rose)
        rows == null -> Txt("Loading…", 13f, weight = 500, colour = Wafer.copy(alpha = 0.6f))
        rows.isEmpty() -> Txt(if (around) "You have no score on this leaderboard yet." else "No scores yet.", 13f, weight = 500, colour = Wafer.copy(alpha = 0.6f))
        else -> rows.forEach { row ->
            Row(Modifier.fillMaxWidth().background(if (row.mine) colours.u.copy(alpha = 0.25f) else Color.Transparent, RoundedCornerShape(8.dp))
                .padding(horizontal = 6.dp, vertical = 5.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                Txt("${row.rank}", 13f, weight = 800, colour = colours.v, modifier = Modifier.width(40.dp), lines = 1)
                Txt(row.name, 14f, weight = if (row.mine) 800 else 600, modifier = Modifier.weight(1f), lines = 1)
                Txt(row.score, 14f, weight = 700, lines = 1)
            }
        }
    }
    if (shown?.rows != null && shown.total > 0) Txt("${shown.total} on this leaderboard", 11f, weight = 600, colour = Wafer.copy(alpha = 0.5f),
        modifier = Modifier.padding(top = 4.dp))
}

/** The game's achievements, unlocked ones first: the running game's, or a game's as last played (`kept`). */
@Composable
private fun AchievementRows(kept: List<Achievements.Achievement>? = null) {
    val list = remember(kept) { kept ?: Achievements.list() }
    Txt("${list.count { it.unlocked }} of ${list.size} unlocked · ${list.filter { it.unlocked }.sumOf { it.points }} of ${list.sumOf { it.points }} points",
        13f, weight = 600, colour = Wafer.copy(alpha = 0.6f))
    list.forEach { item ->
        // On the game's page each row takes the controller's focus, so the list scrolls with it.
        Column(Modifier.fillMaxWidth().then(if (kept != null) Modifier.tap(10.dp, lift = 1.01f) {} else Modifier).padding(vertical = 5.dp)) {
            Txt((if (item.unlocked) "✓ " else "") + item.title + " · ${item.points}", 15f, weight = if (item.unlocked) 700 else 600,
                colour = if (item.unlocked) colours.v else Wafer)
            Txt(item.description + if (item.progress.isNotEmpty()) " (${item.progress})" else "", 12f, weight = 500, colour = Wafer.copy(alpha = 0.6f))
        }
    }
}

/** A game page's Achievements tile: how many are unlocked, as last played signed in. None shown for a game never played so. */
@Composable
fun AchievementsTile(game: com.samgoldsteinm.kestrellab.library.Game) {
    if (Achievements.console(game.system) == 0) return
    val record by androidx.compose.runtime.produceState<AchievementRecords.Record?>(null, game.id, AchievementRecords.changed) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { AchievementRecords.of(game.id) }
    }
    val kept = record ?: return
    GlassTile(androidx.compose.material.icons.Icons.Rounded.EmojiEvents, "Achievements", Modifier.fillMaxWidth(),
        "${kept.unlocked} of ${kept.achievements.size} unlocked" + if (kept.leaderboards.isNotEmpty()) " · leaderboards" else "") {
        com.samgoldsteinm.kestrellab.App.open(com.samgoldsteinm.kestrellab.Page.Achievements(game.id))
    }
}

/** A game's achievements and leaderboards between games, from its page: the list as it was when last played. */
@Composable
fun AchievementsScreen(id: String) {
    val game = com.samgoldsteinm.kestrellab.library.Library.game(id) ?: return
    val record by androidx.compose.runtime.produceState<AchievementRecords.Record?>(null, id, AchievementRecords.changed) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { AchievementRecords.of(id) }
    }
    var showing by remember { mutableStateOf(false) }
    SettingsPage("Achievements") {
        val kept = record ?: return@SettingsPage
        Txt(kept.title + if (kept.title != game.title) " · ${game.title}" else "", 15f, weight = 700)
        if (kept.leaderboards.isNotEmpty()) Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
            Choice("Achievements", !showing) { showing = false }
            Choice("Leaderboards", showing) { showing = true }
        }
        Column(Modifier.fillMaxWidth().glass(20.dp, 0.22f).padding(horizontal = 16.dp, vertical = 10.dp)) {
            if (showing) Leaderboards(kept.leaderboards) else AchievementRows(kept.achievements)
        }
        Txt(if (showing) "RetroAchievements only records scores in Hardcore, so scores from Kestrel Lab aren't sent. You can still see everyone's rankings."
            else "Softcore. Updated each time you play this game while signed in to RetroAchievements.", 12f, weight = 500, colour = Wafer.copy(alpha = 0.55f))
    }
}
