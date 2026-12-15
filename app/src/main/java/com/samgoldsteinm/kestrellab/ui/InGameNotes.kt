package com.samgoldsteinm.kestrellab.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import kotlinx.coroutines.delay
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.samgoldsteinm.kestrellab.App
import com.samgoldsteinm.kestrellab.emulation.Achievements
import com.samgoldsteinm.kestrellab.emulation.GameSettings
import com.samgoldsteinm.kestrellab.emulation.ScreenEffect
import com.samgoldsteinm.kestrellab.emulation.Session
import com.samgoldsteinm.kestrellab.library.Game

/** At the top of a game while it plays: achievement challenges under way, and the slowdown offer for a screen effect. */
@Composable
fun InGameNotes(game: Game, modifier: Modifier) {
    Column(modifier.padding(horizontal = 16.dp), Arrangement.spacedBy(8.dp), Alignment.CenterHorizontally) {
        if (Session.slowEffect) SlowdownNotice(game)
        if (Achievements.showChallengesState && Achievements.challenges.isNotEmpty()) ChallengeBadges()
    }
}

/** Badges for the achievements the game is tracking now: they stay until each is earned or failed. Touches pass by. */
@Composable
private fun ChallengeBadges() {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        for (challenge in Achievements.challenges) {
            val shape = RoundedCornerShape(7.dp)
            val picture = Achievements.badges[challenge.badge]
            Box(Modifier.size(32.dp).clip(shape).background(Color.White.copy(alpha = 0.1f)).border(1.5.dp, Color(0xFFFFD34D).copy(alpha = 0.85f), shape)) {
                if (picture != null) Image(picture, challenge.title, Modifier.size(32.dp))
            }
        }
    }
}

/**
 * The game can't keep full speed with its screen effect on: turn the effect off for this game, or keep it and don't ask
 * again for this game (as on the iPhone).
 */
@Composable
private fun SlowdownNotice(game: Game) {
    // It goes by itself after a while; it asks again the next time the game is played.
    LaunchedEffect(Unit) { delay(20_000); Session.slowEffect = false }
    Column(Modifier.widthIn(max = 420.dp).glass(16.dp, 0.55f).padding(horizontal = 16.dp, vertical = 12.dp), Arrangement.spacedBy(8.dp)) {
        Txt("The game is running slowly", 15f, weight = 700)
        Txt("Its screen effect (${GameSettings[game].effect(game.system).label}) takes power this device needs. Turning it off may bring back full speed.",
            12f, weight = 500, colour = Wafer.copy(alpha = 0.75f))
        // A controller plays the game meanwhile: the same choices are in the game's settings, from its menu.
        if (com.samgoldsteinm.kestrellab.emulation.Pads.connected) Txt("With a controller: the game's settings in its menu have Screen effect, and Keep the effect when the game slows.",
            12f, weight = 500, colour = Wafer.copy(alpha = 0.6f))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Pill("Turn it off") {
                GameSettings.change(game) { copy(effect = ScreenEffect.None) }
                Session.slowEffect = false
                App.notice = "Screen effect off for this game"
            }
            Pill("Keep it") {
                GameSettings.change(game) { copy(keepEffect = true) }
                Session.slowEffect = false
            }
        }
    }
}
