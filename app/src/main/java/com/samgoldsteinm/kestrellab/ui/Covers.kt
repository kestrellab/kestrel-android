package com.samgoldsteinm.kestrellab.ui

import com.samgoldsteinm.kestrellab.library.ArtKind
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.ui.unit.Dp
import androidx.compose.material3.Icon
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import kotlin.math.max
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

/** A game's pictures, one for each shape, found under its name or any other the player types. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CoversScreen(id: String) {
    val game = Library.game(id) ?: return
    // Looked up without a version or a second ending, which the places asked don't know.
    var name by remember { mutableStateOf(Library.searchName(game.title)) }
    var asked by remember { mutableStateOf(Library.searchName(game.title)) }
    var round by remember { mutableIntStateOf(0) }
    var kind by remember { mutableStateOf(if (Art.catalog) ArtKind.Wide else ArtKind.Box) }
    var found by remember { mutableStateOf<Art.Choices?>(null) }
    // What was found for each shape stays while another is looked at.
    val kept = remember(asked, round) { mutableMapOf<ArtKind, Art.Choices>() }
    var used by remember { mutableStateOf(emptySet<Art.Choice>()) }
    var taking by remember { mutableStateOf<Art.Choice?>(null) }
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    val own = rememberCoverPicker(game, kind)
    LaunchedEffect(asked, round, kind) {
        found = kept[kind]
        if (found == null) found = Art.search(game.system, asked, kind).also { if (it.silent.isEmpty()) kept[kind] = it }
    }
    fun look() {
        focus.clearFocus()
        asked = name.trim()
        round++
    }

    SettingsPage("Artwork") {
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
            val shape = RoundedCornerShape(10.dp)
            val frame = Modifier.size(if (kind.flat) 124.dp else 58.dp, if (kind.flat) 58.dp else 87.dp).clip(shape).border(1.dp, edge(0.4f, 0.08f), shape)
            val banner = if (kind == ArtKind.Banner) Art.hero(game) else null
            if (banner != null) Image(banner, null, frame, contentScale = ContentScale.Crop)
            else GameArt(game, frame, star = false, kind = if (Art.has(game.id, kind)) kind else Art.fitting(game.id))
            Column(Modifier.weight(1f), Arrangement.spacedBy(3.dp)) {
                Txt(game.title, 18f, weight = 800, lines = 2)
                Txt(game.system.label, 13f, weight = 600, colour = colours.v)
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                ArtKind.entries.forEach { one -> if (Art.catalog || one == ArtKind.Box) Choice(one.label, kind == one) { kind = one } }
            }
            Txt(kind.note, 13f, weight = 500, colour = Color.White.copy(alpha = 0.65f))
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
            Txt("Looking for artwork…", 15f, weight = 600)
        } else {
            now.silent.forEach { Txt("$it didn't answer. Check the connection and search again.", 13f, weight = 500, colour = colours.rose) }
            if (now.covers.isEmpty() && now.silent.isEmpty()) Txt("No artwork of this shape was found for “$asked”. Try a shorter name, or the one it has in another country.", 14f, weight = 500,
                colour = Color.White.copy(alpha = 0.75f))
            if (now.otherShapes) Txt("These come in other shapes. The whole picture is shown, with its own colours around it.", 13f, weight = 500, colour = Color.White.copy(alpha = 0.65f))
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val across = max(2, ((maxWidth + 12.dp) / (if (kind.flat) 212.dp else 140.dp)).toInt())
                val width = (maxWidth - 12.dp * (across - 1)) / across - 0.5.dp
                FlowRow(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp), Arrangement.spacedBy(14.dp)) {
                    now.covers.forEach { choice ->
                        key(choice) {
                            CoverChoice(choice, kind, game.title, width, taking == choice, choice in used) {
                                if (taking == null) {
                                    taking = choice
                                    val shape = kind
                                    scope.launch {
                                        val ok = Art.use(game, choice, shape)
                                        taking = null
                                        if (ok) used = used - now.covers.toSet() + choice
                                        App.notice = if (ok) "That's its ${shape.caption.lowercase()} now." else "That picture couldn't be downloaded. Try again or choose another."
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        Card("Other ways") {
            LinkRow("A picture from this device", "For the shape chosen above") { own() }
            if (Art.any(id)) LinkRow(if (Art.searching(id)) "Looking for its artwork…" else "Reset to automatic artwork", "Gives up your own choices, for every shape") { used = emptySet(); Art.reset(game) }
        }
    }
}

private val ArtKind.flat get() = this == ArtKind.Wide || this == ArtKind.Banner

@Composable
private fun CoverChoice(choice: Art.Choice, kind: ArtKind, title: String, width: Dp, taking: Boolean, used: Boolean, action: () -> Unit) {
    var picture by remember { mutableStateOf<ImageBitmap?>(null) }
    var ready by remember { mutableStateOf(false) }
    LaunchedEffect(choice) { picture = Art.preview(choice); ready = true }
    if (ready && picture == null) return
    val shape = RoundedCornerShape(12.dp)
    Column(Modifier.width(width).tap(12.dp, action = action), Arrangement.spacedBy(4.dp)) {
        Box(Modifier.fillMaxWidth().height(if (kind.flat) width / 2.14f else width * 1.35f).clip(shape).background(Color.Black.copy(alpha = 0.3f)).border(1.dp, edge(0.4f, 0.08f), shape), Alignment.Center) {
            picture?.let { Image(it, choice.name, Modifier.fillMaxSize(), contentScale = ContentScale.Fit) }
            if (picture == null || taking) CircularProgressIndicator(Modifier.size(22.dp), color = colours.v, strokeWidth = 2.5.dp)
            if (used) Icon(Icons.Rounded.CheckCircle, "Chosen", Modifier.align(Alignment.TopEnd).padding(6.dp).size(22.dp), colours.v)
        }
        // Which game it is for, where the name isn't simply this game's.
        if (choice.name != title) Txt(choice.name, 12f, weight = 600, lines = 2)
        Txt(choice.from, 11f, weight = 500, colour = Color.White.copy(alpha = 0.55f), lines = 1)
    }
}
