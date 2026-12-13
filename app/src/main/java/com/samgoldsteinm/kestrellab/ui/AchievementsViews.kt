package com.samgoldsteinm.kestrellab.ui

import androidx.compose.foundation.layout.Arrangement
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

/** Settings › Playing: signing in to RetroAchievements. */
@Composable
fun AchievementsCard() {
    Card("RetroAchievements", "A free community site (retroachievements.org) with achievements for older games. Only your name and a sign-in token are kept " +
        "on this device, never your password. Achievements are off in online rooms. Disc games come later.") {
        val user = Achievements.user
        if (user != null) {
            Txt("Signed in as $user · ${Achievements.points} points", 15f, weight = 600, modifier = Modifier.padding(vertical = 6.dp))
            SwitchRow("Achievements while playing", "Unlocks show at the bottom of the screen.", Achievements.onState) { Achievements.on = it }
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

/** Pause menu: the game's achievements, unlocked ones first. */
@Composable
fun AchievementsList() {
    val list = remember { Achievements.list() }
    Txt("${list.count { it.unlocked }} of ${list.size} unlocked · ${list.filter { it.unlocked }.sumOf { it.points }} of ${list.sumOf { it.points }} points",
        13f, weight = 600, colour = Wafer.copy(alpha = 0.6f))
    list.forEach { item ->
        Column(Modifier.fillMaxWidth().padding(vertical = 5.dp)) {
            Txt((if (item.unlocked) "✓ " else "") + item.title + " · ${item.points}", 15f, weight = if (item.unlocked) 700 else 600,
                colour = if (item.unlocked) colours.v else Wafer)
            Txt(item.description + if (item.progress.isNotEmpty()) " (${item.progress})" else "", 12f, weight = 500, colour = Wafer.copy(alpha = 0.6f))
        }
    }
}
