package com.samgoldsteinm.kestrellab.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.samgoldsteinm.kestrellab.App
import com.samgoldsteinm.kestrellab.library.Art
import com.samgoldsteinm.kestrellab.library.Library
import kotlinx.coroutines.launch

/** Covers for a game, found under its name or any other the player types. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CoversScreen(id: String) {
    val game = Library.game(id) ?: return
    var name by remember { mutableStateOf(game.title) }
    var asked by remember { mutableStateOf(game.title) }
    var round by remember { mutableIntStateOf(0) }
    var found by remember { mutableStateOf<Art.Choices?>(null) }
    var taking by remember { mutableStateOf<Art.Choice?>(null) }
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    val own = rememberCoverPicker(game)
    LaunchedEffect(asked, round) {
        found = null
        found = Art.search(game.system, asked)
    }
    fun look() {
        focus.clearFocus()
        asked = name.trim()
        round++
    }

    SettingsPage("Find a cover") {
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
            GameArt(game, Modifier.size(66.dp, 88.dp).clip(RoundedCornerShape(10.dp)).border(1.dp, edge(0.4f, 0.08f), RoundedCornerShape(10.dp)), star = false)
            Column(Modifier.weight(1f), Arrangement.spacedBy(3.dp)) {
                Txt(game.title, 18f, weight = 800, lines = 2)
                Txt(game.system.label, 13f, weight = 600, colour = colours.v)
            }
        }
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
            OutlinedTextField(name, { name = it }, Modifier.weight(1f), label = { Txt("Name to search for", 13f, weight = 500) }, singleLine = true,
                textStyle = TextStyle(fontFamily = Rounded, fontSize = 16.sp), keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { look() }))
            Pill("Search") { look() }
        }
        val now = found
        if (now == null) Row(Modifier.fillMaxWidth().padding(vertical = 18.dp), Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally), Alignment.CenterVertically) {
            CircularProgressIndicator(Modifier.size(22.dp), color = colours.v, strokeWidth = 2.5.dp)
            Txt("Looking for covers…", 15f, weight = 600)
        } else {
            now.silent.forEach { Txt("$it didn't answer. Check the connection and search again.", 13f, weight = 500, colour = colours.rose) }
            if (now.covers.isEmpty() && now.silent.isEmpty()) Txt("No covers were found for “$asked”. Try a shorter name, or the one it has in another country.", 14f, weight = 500,
                colour = Color.White.copy(alpha = 0.75f))
            FlowRow(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp), Arrangement.spacedBy(14.dp)) {
                now.covers.forEach { choice ->
                    key(choice) {
                        CoverChoice(choice, taking == choice) {
                            if (taking == null) {
                                taking = choice
                                scope.launch {
                                    val ok = Art.use(game, choice)
                                    taking = null
                                    App.notice = if (ok) "That's its cover now." else "That cover couldn't be downloaded. Try again or choose another."
                                }
                            }
                        }
                    }
                }
            }
        }
        Card("Other ways") {
            LinkRow(if (Art.searching(id)) "Looking for its cover…" else "Choose the cover by itself", "The best match for the game's own name") { Art.lookAgain(game) }
            LinkRow("A picture from this device") { own() }
        }
    }
}

@Composable
private fun CoverChoice(choice: Art.Choice, taking: Boolean, action: () -> Unit) {
    var picture by remember { mutableStateOf<ImageBitmap?>(null) }
    var ready by remember { mutableStateOf(false) }
    LaunchedEffect(choice) { picture = Art.preview(choice); ready = true }
    if (ready && picture == null) return
    val shape = RoundedCornerShape(12.dp)
    Column(Modifier.width(128.dp).tap(12.dp, action = action), Arrangement.spacedBy(4.dp)) {
        Box(Modifier.fillMaxWidth().height(170.dp).clip(shape).background(Color.Black.copy(alpha = 0.3f)).border(1.dp, edge(0.4f, 0.08f), shape), Alignment.Center) {
            picture?.let { Image(it, choice.name, Modifier.fillMaxSize(), contentScale = ContentScale.Fit) }
            if (picture == null || taking) CircularProgressIndicator(Modifier.size(22.dp), color = colours.v, strokeWidth = 2.5.dp)
        }
        Txt(choice.name, 12f, weight = 600, lines = 2)
        Txt(choice.from, 11f, weight = 500, colour = Color.White.copy(alpha = 0.55f), lines = 1)
    }
}
