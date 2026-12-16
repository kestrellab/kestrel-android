package com.samgoldsteinm.kestrellab.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.samgoldsteinm.kestrellab.emulation.DeltaSkin
import com.samgoldsteinm.kestrellab.emulation.DeltaSkins
import com.samgoldsteinm.kestrellab.library.Game
import com.samgoldsteinm.kestrellab.library.GameSystem
import kotlinx.coroutines.launch

/**
 * Settings › Controls › Controller skins, as the iPhone's SkinPickerView: for each console, Kestrel's own buttons or a
 * `.deltaskin` the player imported, with a preview upright or sideways, Import and Remove. Skins made by the community
 * belong to their makers, so none comes with the app and nothing is downloaded.
 */
@Composable
fun DeltaSkinsScreen(start: String?) {
    LaunchedEffect(Unit) { DeltaSkins.load() }
    var system by remember { mutableStateOf(start?.let(GameSystem::of)?.takeIf { it in DeltaSkins.consoles } ?: GameSystem.GameBoyAdvance) }
    var sideways by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf<String?>(null) }
    var removing by remember { mutableStateOf<DeltaSkin?>(null) }
    val scope = rememberCoroutineScope()
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        scope.launch {
            val said = uris.map { DeltaSkins.import(it) }
            note = said.joinToString(" ") { it.message }
            // Shown for the console it is for, if this one isn't.
            said.firstNotNullOfOrNull { it.skin }?.takeIf { system !in it.systems }?.let { system = it.systems.first() }
        }
    }
    SettingsPage("Controller skins", action = { Pill("Import") { pick.launch(arrayOf("*/*")) } }, tabs = {
        Row(Modifier.widthIn(max = 720.dp).horizontalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 10.dp), Arrangement.spacedBy(8.dp)) {
            DeltaSkins.consoles.forEach { Choice(it.tag, it == system) { system = it } }
        }
    }) {
        note?.let { Txt(it, 13f, weight = 600, colour = colours.v) }
        Card(system.label, "Import a .deltaskin file made for ${system.label}. Skins made by the community belong to their makers, so Kestrel Lab doesn't " +
            "include any. A skin with no layout for the way the device is held uses Kestrel's own buttons that way.") {
            Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), Arrangement.spacedBy(8.dp)) {
                Choice("Upright", !sideways, Modifier.weight(1f)) { sideways = false }
                Choice("Sideways", sideways, Modifier.weight(1f)) { sideways = true }
            }
            val chosen = DeltaSkins.chosen(system)
            ChoiceRow("Kestrel's own buttons", "The console skin or Full view, as Touch controls has them", chosen == null) { DeltaSkins.choose(system, null) }
            for (skin in DeltaSkins.of(system)) SkinRow(skin, sideways, chosen?.id == skin.id, { DeltaSkins.choose(system, skin) }) { removing = skin }
            if (DeltaSkins.of(system).isEmpty()) Txt("No ${system.label} skins yet. Import opens your files; a .deltaskin opened or shared from another app comes here too.",
                12f, weight = 500, colour = Wafer.copy(alpha = 0.6f), modifier = Modifier.padding(vertical = 8.dp))
        }
    }
    removing?.let { skin ->
        Ask("Remove ${skin.name}?", "It is deleted from Kestrel Lab. Games that used it go back to Kestrel's own buttons. You can import it again from its file.",
            "Remove", { removing = null }) { scope.launch { DeltaSkins.remove(skin); note = "Removed ${skin.name}." } }
    }
}

/** One imported skin: its picture the way the device is held, its name, what it has, and Remove. */
@Composable
private fun SkinRow(skin: DeltaSkin, sideways: Boolean, picked: Boolean, use: () -> Unit, remove: () -> Unit) {
    Row(Modifier.fillMaxWidth().tap(12.dp, lift = 1.01f, action = use).padding(vertical = 8.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        SkinPreview(skin, sideways, Modifier.size(if (sideways) 120.dp else 72.dp, if (sideways) 68.dp else 120.dp))
        Column(Modifier.weight(1f), Arrangement.spacedBy(3.dp)) {
            Txt(skin.name, 15f, weight = 600, lines = 2)
            val upright = skin.layout(false, false) != null
            val wide = skin.layout(true, false) != null
            Txt(when { upright && wide -> "Upright and sideways"; upright -> "Upright only"; else -> "Sideways only" }, 12f, weight = 500,
                colour = Wafer.copy(alpha = 0.6f))
            if (skin.layout(sideways, false) == null) Txt(if (sideways) "Sideways: Kestrel's own buttons" else "Upright: Kestrel's own buttons", 12f, weight = 500,
                colour = Wafer.copy(alpha = 0.6f))
        }
        if (picked) Icon(Icons.Rounded.Check, "Chosen", Modifier.size(20.dp), colours.v)
        Pill("Remove", action = remove)
    }
}

/** A skin's own picture, fitted in `modifier`'s box; black until it is drawn. */
@Composable
fun SkinPreview(skin: DeltaSkin, sideways: Boolean, modifier: Modifier) {
    val layout = skin.preview(sideways)
    val px = with(LocalDensity.current) { 240.dp.roundToPx() }
    val image = layout?.let { rememberSkinImage(skin, it.image, if (it.mapW >= it.mapH) px else (px * it.mapW / it.mapH).toInt(),
        if (it.mapW >= it.mapH) (px * it.mapH / it.mapW).toInt() else px) }
    Box(modifier.clip(RoundedCornerShape(8.dp)).background(Color.Black), Alignment.Center) {
        image?.let { Image(it, skin.name, Modifier.fillMaxWidth(), contentScale = ContentScale.Fit) }
    }
}

/** A game's own skin, on its settings (its page and the pause menu): as for its console, Kestrel's own buttons, or one imported. */
@Composable
fun GameSkinRow(game: Game) {
    val skins = DeltaSkins.of(game.system)
    if (skins.isEmpty()) return
    val console = DeltaSkins.chosen(game.system)?.name ?: "Kestrel's own buttons"
    PickRow("Controller skin", listOf(Option<String?>(null, "As for every ${game.system.label} game", console),
        Option<String?>(DeltaSkins.OWN, "Kestrel's own buttons")) + skins.map { Option<String?>(it.id, it.name) },
        DeltaSkins.gameChoice(game)?.takeIf { id -> id == DeltaSkins.OWN || skins.any { it.id == id } }, "Imported skins, for this game only",
        preview = { id -> skins.firstOrNull { it.id == id }?.let { SkinPreview(it, false, Modifier.size(36.dp, 60.dp)) } }) { DeltaSkins.setGameChoice(game, it) }
}

/** The console's imported skin, in Touch controls: Kestrel's own buttons or one of those imported for it. */
@Composable
fun ConsoleSkinRow(system: GameSystem) {
    val skins = DeltaSkins.of(system)
    if (skins.isEmpty()) return
    PickRow("Imported skin", listOf(Option<String?>(null, "Kestrel's own buttons")) + skins.map { Option<String?>(it.id, it.name) },
        DeltaSkins.chosen(system)?.id, "For every ${system.label} game") { id -> DeltaSkins.choose(system, skins.firstOrNull { it.id == id }) }
}
