package com.samgoldsteinm.kestrellab.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.SportsEsports
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.samgoldsteinm.kestrellab.App
import com.samgoldsteinm.kestrellab.KestrelApp
import com.samgoldsteinm.kestrellab.Page
import com.samgoldsteinm.kestrellab.Prefs
import com.samgoldsteinm.kestrellab.emulation.CoreChoice
import com.samgoldsteinm.kestrellab.emulation.GameSettings
import com.samgoldsteinm.kestrellab.emulation.Mappings
import com.samgoldsteinm.kestrellab.library.Game
import com.samgoldsteinm.kestrellab.library.SystemFiles
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** What a game is waiting for before it can start, if anything: its console's files, for the core it would start on. Off the main thread. */
fun missingBeforePlay(game: Game): String? = runCatching {
    if (game.system.experimental) null // the page says why itself
    else if (CoreChoice.needsSystemFiles(CoreChoice.forGame(game))) SystemFiles.missing(game) else null
}.getOrNull()

/**
 * On a game's page before Play, as on the iPhone: the system file the game needs and doesn't have yet, with Add BIOS…,
 * which takes the player's own file straight into System files. Gone once it is there.
 */
@Composable
fun SystemFileNotice(game: Game) {
    val missing by produceState<String?>(null, game.id, SystemFiles.changed) { value = withContext(Dispatchers.IO) { missingBeforePlay(game) } }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { picked ->
        if (picked.isNotEmpty()) KestrelApp.scope.launch { App.notice = withContext(Dispatchers.IO) { SystemFiles.keep(picked) } }
    }
    val why = missing ?: return
    Column(Modifier.fillMaxWidth().glass(18.dp, 0.3f).padding(14.dp), Arrangement.spacedBy(10.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.Memory, null, Modifier.size(20.dp), colours.v)
            Txt("Needs a file from your own console", 15f, weight = 800, lines = 2)
        }
        Txt(why.replace("If you have yours, add it in Settings, under System files.", "Add yours here, or in Settings › System files."), 13f, weight = 500,
            colour = Color.White.copy(alpha = 0.75f))
        Pill("Add BIOS…") { runCatching { pick.launch(arrayOf("*/*")) }.onFailure { App.notice = "This device has no file picker." } }
    }
}

/**
 * The game's controls in one menu, as the iPhone's game page has it: the console's profile or one of its own, a way to the
 * profiles themselves, and the touch controls.
 */
@Composable
fun ControlsTile(game: Game) {
    var open by remember { mutableStateOf(false) }
    val system = game.system
    val own = GameSettings[game].mapping
    val profiles = Mappings.of(system)
    @Composable
    fun entry(text: String, ticked: Boolean = false, action: () -> Unit) = DropdownMenuItem({ Txt(text, 15f, weight = 600, lines = 2) }, { open = false; action() },
        trailingIcon = { if (ticked) Icon(Icons.Rounded.Check, null) })
    Box {
        GlassTile(Icons.Outlined.SportsEsports, "Controls", Modifier.fillMaxWidth(), Mappings.active(game)?.name ?: "Standard") { open = true }
        DropdownMenu(open, { open = false }) {
            entry("Use the ${system.label} profile (${Mappings.chosen(system)?.name ?: "Standard"})", own == null || profiles.none { it.id == own }) {
                GameSettings.change(game) { copy(mapping = null) }
            }
            profiles.forEach { profile -> entry(profile.name, own == profile.id) { GameSettings.change(game) { copy(mapping = profile.id) } } }
            HorizontalDivider()
            entry("Controller profiles…") { App.open(Page.Mapping(system.id)) }
            entry("Touch controls…") { Prefs.settingsPart = SettingsPart.Controls; App.open(Page.Settings) }
        }
    }
}
