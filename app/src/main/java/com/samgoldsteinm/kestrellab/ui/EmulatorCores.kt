package com.samgoldsteinm.kestrellab.ui

import androidx.compose.runtime.Composable
import androidx.compose.material.icons.rounded.Check
import com.samgoldsteinm.kestrellab.App
import com.samgoldsteinm.kestrellab.emulation.CoreChoice
import com.samgoldsteinm.kestrellab.emulation.GameSettings
import com.samgoldsteinm.kestrellab.library.Game

/**
 * Settings > Emulator cores: one default for each console with more than one emulator, as on the iPhone. A game can have
 * its own in its Game settings (CoreRow); a game with neither follows the console's own core, the fastest.
 */
@Composable
fun EmulatorCoresScreen() {
    SettingsPage("Emulator cores") {
        Txt("Some consoles have more than one emulator. Each is the default for that console's games; a game can have its own in its " +
            "Game settings. Online play always uses the console's first emulator, so every player's game runs the same.", 14f, weight = 500,
            colour = Wafer.copy(alpha = 0.7f))
        CoreChoice.consoles.filter(CoreChoice::supports).forEach { system ->
            val chosen = CoreChoice.systemDefault(system)
            Card(system.label, CoreChoice.switchNote(system)) {
                val automatic = CoreChoice.automaticSummary(system)
                if (automatic != null) ChoiceRow("Automatic", automatic, chosen == null) { CoreChoice.setDefault(system, null) }
                CoreChoice.options(system).forEachIndexed { index, option ->
                    val selected = chosen == option.core || (chosen == null && automatic == null && index == 0)
                    ChoiceRow(option.name, option.summary, selected) { CoreChoice.setDefault(system, if (index == 0 && automatic == null) null else option.core) }
                }
            }
        }
    }
}

/** Game settings > Core, for a console with more than one emulator. */
@Composable
fun CoreRow(game: Game) {
    val system = game.system
    if (!CoreChoice.supports(system)) return
    // PokeDaisy's core joins the list for a Pokémon game, told by its header (PokeDaisy.kt), read off the main thread.
    val choices = androidx.compose.runtime.produceState(CoreChoice.options(system), game.id) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { CoreChoice.options(game) }
    }.value
    PickRow("Core", listOf(Option<String?>(null, "Use default (${CoreChoice.defaultTitle(system)})", "Settings > Emulator cores")) +
            choices.map { Option<String?>(it.core, it.name, it.summary) },
        GameSettings[game].core, "Used the next time this game starts. Online play uses ${CoreChoice.options(system).first().name}.",
        header = { Txt(CoreChoice.switchNote(system), 12f, weight = 500, colour = Wafer.copy(alpha = 0.6f)) }) {
        GameSettings.change(game) { copy(core = it) }
    }
}

/** A game's core as menu entries (holding a game): Settings' default or one of the console's cores, the chosen one ticked. */
@Composable
fun CoreEntries(game: Game, close: () -> Unit) {
    val system = game.system
    val choices = androidx.compose.runtime.produceState(CoreChoice.options(system), game.id) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { CoreChoice.options(game) }
    }.value
    val own = GameSettings[game].core
    androidx.compose.material3.DropdownMenuItem({ Txt(CoreChoice.switchNote(system), 12f, weight = 500, colour = Wafer.copy(alpha = 0.6f)) }, {}, enabled = false)
    (listOf<Pair<String?, String>>(null to "Use default (${CoreChoice.defaultTitle(system)})") + choices.map { it.core to it.name }).forEach { (core, name) ->
        androidx.compose.material3.DropdownMenuItem({ Txt(name, 15f, weight = 600) }, {
            GameSettings.change(game) { copy(core = core) }
            App.notice = "$name: used the next time ${game.title} starts."
            close()
        }, trailingIcon = { if (own == core) androidx.compose.material3.Icon(androidx.compose.material.icons.Icons.Rounded.Check, null) })
    }
}
