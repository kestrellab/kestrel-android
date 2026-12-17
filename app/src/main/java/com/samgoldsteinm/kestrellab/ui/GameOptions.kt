package com.samgoldsteinm.kestrellab.ui

import com.samgoldsteinm.kestrellab.emulation.TexturePacks
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.samgoldsteinm.kestrellab.App
import com.samgoldsteinm.kestrellab.Page
import com.samgoldsteinm.kestrellab.Prefs
import com.samgoldsteinm.kestrellab.emulation.GameLanguage
import com.samgoldsteinm.kestrellab.emulation.GameSettings
import com.samgoldsteinm.kestrellab.emulation.Mapping
import com.samgoldsteinm.kestrellab.emulation.Mappings
import com.samgoldsteinm.kestrellab.emulation.PadSource
import com.samgoldsteinm.kestrellab.emulation.Pads
import com.samgoldsteinm.kestrellab.emulation.PictureShape
import com.samgoldsteinm.kestrellab.emulation.Ps2EeFloat
import com.samgoldsteinm.kestrellab.emulation.Ps2GsQueue
import com.samgoldsteinm.kestrellab.emulation.Resolution
import com.samgoldsteinm.kestrellab.emulation.PerformanceProfile
import com.samgoldsteinm.kestrellab.emulation.RunAhead
import com.samgoldsteinm.kestrellab.emulation.ScreenEffect
import com.samgoldsteinm.kestrellab.emulation.SoundLatency
import com.samgoldsteinm.kestrellab.emulation.TouchPicture
import com.samgoldsteinm.kestrellab.emulation.WiiController
import com.samgoldsteinm.kestrellab.library.Game
import com.samgoldsteinm.kestrellab.library.GameSystem
import com.samgoldsteinm.kestrellab.library.Library

class Option<out T>(val value: T, val label: String, val detail: String = "")

/** A setting with several choices: its name, what is chosen now, and the list when it is pressed. */
@Composable
fun <T> PickRow(title: String, options: List<Option<T>>, chosen: T, detail: String = "", preview: (@Composable (T) -> Unit)? = null,
                header: (@Composable () -> Unit)? = null, pick: (T) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().tap(12.dp, lift = 1.01f) { open = true }.padding(vertical = 9.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Txt(title, 15f, weight = 600)
            if (detail.isNotEmpty()) Txt(detail, 12f, weight = 500, colour = Wafer.copy(alpha = 0.6f))
        }
        Txt(options.firstOrNull { it.value == chosen }?.label ?: "", 14f, weight = 600, colour = colours.v, lines = 1)
        Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, Modifier.size(20.dp), Color.White.copy(alpha = 0.5f))
    }
    if (open) AlertDialog({ open = false }, { TextButton({ open = false }) { Txt("Cancel", 15f) } },
        title = { Txt(title, 20f, weight = 800) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                header?.invoke()
                options.forEach { option ->
                    val leading: (@Composable () -> Unit)? = preview?.let { show -> @Composable { show(option.value) } }
                    ChoiceRow(option.label, option.detail, option.value == chosen, leading) { open = false; pick(option.value) }
                }
            }
        })
}

fun effectOptions(choices: List<ScreenEffect>) = choices.map { Option(it, it.label, it.detail) }

/** Above the effects' list: which picture their previews show. */
@Composable
fun EffectPreviewHeader() {
    if (com.samgoldsteinm.kestrellab.App.playing != null)
        SwitchRow("Show the game's picture", "Off: a sample picture. Each preview is a piece of the picture, close up.", EffectPictures.gamePicture) { EffectPictures.gamePicture = it }
    else Txt("Each preview is a piece of a sample picture, close up. Open this from a game's pause menu to see the game's own picture.", 12f, weight = 500,
        colour = Wafer.copy(alpha = 0.6f), modifier = Modifier.padding(bottom = 6.dp))
}
fun performanceOptions() = PerformanceProfile.entries.map { Option(it, it.label, it.detail) }
fun batteryOptions() = com.samgoldsteinm.kestrellab.emulation.BatterySaving.entries.map { Option(it, it.label, it.detail) }
const val BATTERY_SAVER_DETAIL = "For GameCube, Wii, PS2, PSP, 3DS, Wii U, Vita, Dreamcast, N64, Saturn and Xbox. About 30 pictures a second instead of 60, " +
    "with the game at its full speed, and the console's own resolution, which changes when a game starts. Never in online rooms. A game can have its own."
fun latencyOptions() = SoundLatency.entries.map { Option(it, it.label, it.detail) }
fun aheadOptions() = RunAhead.entries.map { Option(it, it.label) }
fun touchPictureOptions() = TouchPicture.entries.map { Option(it, it.label, it.detail) }
fun languageOptions() = listOf(Option<GameLanguage?>(null, "Automatic", "This device's language, where the console has it")) +
    GameLanguage.entries.map { Option(it, it.label) }

/** The same choices with Settings' own first, so a game can follow it or not. */
private fun <T> following(default: T, options: List<Option<T>>): List<Option<T?>> =
    listOf(Option<T?>(null, "Default (${options.first { it.value == default }.label})")) + options.map { Option<T?>(it.value, it.label, it.detail) }

/** Everything one game can have its own way: the same rows on its page and in the pause card. */
@Composable
fun GameSettingsRows(game: Game) {
    val own = GameSettings[game]
    val system = game.system
    CoreRow(game)
    GameSkinRow(game)
    PickRow("Aspect ratio", PictureShape.entries.map { Option(it, it.label, it.detail) }, own.shape) { GameSettings.change(game) { copy(shape = it) } }
    if (TouchPicture.supports(system)) PickRow("Picture with touch buttons", following(Prefs.touchPicture, touchPictureOptions()), own.touchPicture,
        if (Pads.connected) "No effect while a controller is connected" else "") { GameSettings.change(game) { copy(touchPicture = it) } }
    if (ScreenEffect.supports(system)) PickRow("Screen effect", following(ScreenEffect.default(system), effectOptions(ScreenEffect.choices(system))), own.effect,
        preview = { EffectPreview(it ?: ScreenEffect.default(system), unlit = system in ScreenEffect.gameBoyFamily) }, header = { EffectPreviewHeader() }) { GameSettings.change(game) { copy(effect = it) } }
    if (ScreenEffect.supports(system) && own.effect(system) != ScreenEffect.None)
        SwitchRow("Keep the effect when the game slows", "Off: Kestrel Lab offers to turn the effect off if the game can't keep full speed with it.", own.keepEffect) {
            GameSettings.change(game) { copy(keepEffect = it) }
        }
    val sharpness = Resolution.choices(system)
    if (PerformanceProfile.supports(system)) PickRow("Performance", following(Prefs.performance, performanceOptions()), own.performance,
        if (own.resolution != null) "This game's own resolution wins over it" else "Used the next time this game starts") { GameSettings.change(game) { copy(performance = it) } }
    if (com.samgoldsteinm.kestrellab.emulation.BatterySaver.supports(system)) PickRow("Battery saver", following(Prefs.batterySaver, batteryOptions()), own.batterySaver,
        "About 30 pictures a second, the game at its full speed; the console's own resolution from the next start. Never in online rooms.") {
        GameSettings.change(game) { copy(batterySaver = it) }
        com.samgoldsteinm.kestrellab.emulation.Session.batterySetting()
    }
    val ownAt = sharpness.indexOf(Resolution.own(system))
    if (sharpness.isNotEmpty()) PickRow("Resolution", listOf(Option<String?>(null, "Default (${Resolution.label(system, Resolution.usual(system).orEmpty())})")) + sharpness.mapIndexed { index, it ->
            Option(it, Resolution.label(system, it), when { index == ownAt -> "The console's own"; index < ownAt -> "Below the console's own: lighter, less sharp"
                index >= ownAt + 2 -> "Heavy. If the game slows down, pick a lower one"; else -> "" }) },
        own.resolution, "Used the next time this game starts") { GameSettings.change(game) { copy(resolution = it) } }
    if (system == GameSystem.Wii) PickRow("Wii controller", listOf(Option<WiiController?>(null, "Automatic", "The one this game is known for")) +
            WiiController.entries.map { Option(it, it.label, it.detail) }, own.wii, "Used the next time this game starts") { GameSettings.change(game) { copy(wii = it) } }
    if (system == GameSystem.Wii) WiiMotionRows(game)
    if (system.twoScreens) {
        PickRow("Screen layout", com.samgoldsteinm.kestrellab.emulation.ScreenLayout.entries.map { Option(it, it.label, it.detail) }, own.screens) {
            GameSettings.change(game) { copy(screens = it) }
        }
        SwitchRow("Swap screens", "The touch screen takes the top screen's place. A finger still reaches the touch screen wherever it is.", own.swapScreens) {
            GameSettings.change(game) { copy(swapScreens = it) }
        }
    }
    if (system == GameSystem.Lynx) PickRow("Rotate screen", com.samgoldsteinm.kestrellab.emulation.LynxRotation.entries.map { Option(it, it.label) }, own.lynxRotation,
        "For games that don't turn the picture themselves") { GameSettings.change(game) { copy(lynxRotation = it) } }
    if (system == GameSystem.Switch || system == GameSystem.Switch2) PickRow("Console mode", com.samgoldsteinm.kestrellab.emulation.SwitchMode.entries.map { Option(it, it.label, it.detail) },
        own.switchMode, "Used the next time this game starts") { GameSettings.change(game) { copy(switchMode = it) } }
    if (system == GameSystem.Vita) PickRow("Vita touch input", com.samgoldsteinm.kestrellab.emulation.VitaTouch.entries.map { Option(it, it.label, it.detail) }, own.vitaTouch) {
        GameSettings.change(game) { copy(vitaTouch = it) }
    }
    if (system == GameSystem.GameCube || system == GameSystem.Wii)
        SwitchRow("Widescreen", "Draws more of the scene at the sides. Some games show glitches at the edges. Used the next time this game starts.", own.widescreen) {
            GameSettings.change(game) { copy(widescreen = it) }
        }
    if (system == GameSystem.Ps2) {
        SwitchRow("Widescreen", "Uses the game's widescreen patch, where there is one. Used the next time this game starts.", own.widescreen) { GameSettings.change(game) { copy(widescreen = it) } }
        SwitchRow("Sharper picture", "Uses the game's patch against flickering lines, where there is one. Used the next time this game starts.", own.sharper) { GameSettings.change(game) { copy(sharper = it) } }
        // As the iPhone's Game settings has them; only ARMSX2 reads them.
        PickRow("EE floating point", listOf(Option<Ps2EeFloat?>(null, "Default (Native)")) + Ps2EeFloat.entries.map { Option(it, it.label, it.detail) },
            own.ps2EeFloat, "ARMSX2 only. Used the next time this game starts") { GameSettings.change(game) { copy(ps2EeFloat = it) } }
        PickRow("GS packet queue", listOf(Option<Ps2GsQueue?>(null, "Default (Ordinary)")) + Ps2GsQueue.entries.map { Option(it, it.label, it.detail) },
            own.ps2GsQueue, "ARMSX2 only. Used the next time this game starts") { GameSettings.change(game) { copy(ps2GsQueue = it) } }
    }
    if (TexturePacks.supports(system)) SwitchRow("HD textures", "Uses this game's HD texture pack, if one is in Texture Packs (synced from your other devices). Big packs need a lot of memory. Used the next time this game starts.",
        own.hdTextures) { GameSettings.change(game) { copy(hdTextures = it) } }
    // The consoles with a choice of resolution are always smoothed.
    if (sharpness.isEmpty()) SwitchRow("Smooth picture", if (own.effect(system) != ScreenEffect.None) "No effect while a screen effect is on." else "Softens the pixels instead of keeping them sharp.",
        own.smooth()) { GameSettings.change(game) { copy(smooth = if (it == Prefs.smoothPicture) null else it) } }
    if (system in RunAhead.systems) PickRow("Run-ahead", following(Prefs.runAhead, aheadOptions()), own.runAhead, "Less lag between a press and the picture") { GameSettings.change(game) { copy(runAhead = it) } }
    PickRow("Sound delay", following(Prefs.latency, latencyOptions()), own.latency) { GameSettings.change(game) { copy(latency = it) } }
    val languages = GameLanguage.choices(system)
    if (languages.isNotEmpty()) PickRow("Game language", listOf(Option<GameLanguage?>(null, "Default (${GameLanguage.used(system, null).label})")) + languages.map { Option(it, it.label) },
        own.language, "Used the next time this game starts, if the game has it") { GameSettings.change(game) { copy(language = it) } }
    OnlineGameRow(game)
    HoldRow(game)
    PickRow("Controller buttons", listOf(Option<String?>(null, "Console's own (${Mappings.chosen(system)?.name ?: "Standard"})")) + Mappings.of(system).map { Option(it.id, it.name) },
        own.mapping) { GameSettings.change(game) { copy(mapping = it) } }
    if (com.samgoldsteinm.kestrellab.emulation.TouchPlayerOne.offered(system)) SwitchRow("Touch controls for Player 1", "Connected controllers start at Player 2.",
        com.samgoldsteinm.kestrellab.emulation.TouchPlayerOne.on(game)) { com.samgoldsteinm.kestrellab.emulation.TouchPlayerOne.set(game, it) }
    SwitchRow("Rumble", if (Prefs.rumble) "Shakes the controller when the game does. Used the next time the game resumes." else "Rumble is off for every game in Settings.",
        own.rumble) { GameSettings.change(game) { copy(rumble = it) } }
}

/** The Wii's MotionPlus, this device as Player 1's Remote, its aim, and the sticks' swings, as on the iPhone. */
@Composable
private fun WiiMotionRows(game: Game) {
    val own = GameSettings[game]
    SwitchRow("Wii MotionPlus", "For the games that need it, such as Wii Sports Resort. Changes the Remotes at once.", own.wiiMotionPlus) {
        GameSettings.change(game) { copy(wiiMotionPlus = it) }
    }
    SwitchRow("Motion · Player 1", "Player 1's Remote tilts and turns as this device does. Hold it flat, its top edge toward the screen. Not in online rooms.",
        own.wiiMotion) { GameSettings.change(game) { copy(wiiMotion = it) } }
    if (own.wiiMotion) SwitchRow("Aim with this device", "The pointer follows where the top edge points. Point at the middle and choose Recenter in the pause menu to line it up.",
        own.wiiAim) { GameSettings.change(game) { copy(wiiAim = it) } }
    SwitchRow("Stick gestures", "With the Remote + Nunchuk: the right stick swings the Remote; hold L3 and move the left stick to swing the Nunchuk.",
        own.wiiGestures) { GameSettings.change(game) { copy(wiiGestures = it) } }
}

/** Which touch buttons stay pressed after a tap: several can. */
@Composable
private fun HoldRow(game: Game) {
    var open by remember { mutableStateOf(false) }
    val hold = GameSettings[game].hold
    val buttons = consoleButtons(game.system)
    val names = buttons.filter { it.first and hold != 0 }.joinToString { it.second }
    LinkRow("Hold buttons", if (names.isEmpty()) "A tap keeps a touch button pressed; another lets it go" else "Held by a tap: $names") { open = true }
    if (open) AlertDialog({ open = false }, { TextButton({ open = false }) { Txt("Done", 15f, colour = colours.v) } },
        title = { Txt("Hold buttons", 20f, weight = 800) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                buttons.forEach { (button, name) -> ChoiceRow(name, "", hold and button != 0) { GameSettings.change(game) { copy(hold = hold xor button) } } }
            }
        })
}

@Composable
fun GameSettingsScreen(id: String) {
    val game = Library.games.firstOrNull { it.id == id } ?: return
    SettingsPage("Game settings") {
        Card(game.title, "These are for this game only. Anything left at its default follows Settings.") { GameSettingsRows(game) }
        if (GameSettings[game] != com.samgoldsteinm.kestrellab.emulation.GameChoices())
            Card("Start over") { LinkRow("Put everything back to its default") { GameSettings.change(game) { com.samgoldsteinm.kestrellab.emulation.GameChoices() } } }
    }
}

// ---- Controller buttons ----------------------------------------------------------------------------------------------

@Composable
fun MappingScreen(system: GameSystem?, mapping: String?) {
    val one = Mappings.find(mapping)
    when {
        one != null -> MappingEditor(one)
        system != null -> SettingsPage("${system.label} buttons", { Pill("New") { App.open(Page.Mapping(system.id, Mappings.add(system).id)) } }) {
            val used = Mappings.chosen(system)
            Card("Used for ${system.label} games", "A game can have its own, in its Game settings.") {
                ChoiceRow("Standard", "Each button does the job of the one in the same place", used == null) { Mappings.use(system, null) }
                Mappings.of(system).forEach { item -> ChoiceRow(item.name, "", used == item) { Mappings.use(system, item) } }
            }
            if (Mappings.of(system).isNotEmpty()) Card("Change") {
                Mappings.of(system).forEach { item -> LinkRow(item.name) { App.open(Page.Mapping(system.id, item.id)) } }
            }
        }
        else -> SettingsPage("Controller buttons") {
            Txt("Give the buttons of your controller other jobs, for one console or one game. The d-pad, the sticks and Start keep theirs.", 14f, weight = 500,
                colour = Color.White.copy(alpha = 0.75f))
            Card("Consoles") {
                val mine = Library.systems
                (mine + GameSystem.entries.filter { it !in mine }).forEach { item ->
                    LinkRow(item.label, Mappings.chosen(item)?.name ?: "Standard") { App.open(Page.Mapping(item.id)) }
                }
            }
        }
    }
}

@Composable
private fun MappingEditor(mapping: Mapping) {
    var renaming by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    val jobs = listOf(Option(0, "Nothing")) + consoleButtons(mapping.system).map { Option(it.first, it.second) } + Option(com.samgoldsteinm.kestrellab.emulation.Pad.FAST, "Fast forward while held") +
            Option(com.samgoldsteinm.kestrellab.emulation.Pad.REPLAY, "Save the last 30 seconds", "With Keep a 30-second replay on")
    var model by remember { mutableStateOf(false) }
    SettingsPage(mapping.name) {
        // As the iPhone's editor: a list, or the two controllers in 3D (MappingScene).
        Card("View") {
            ChoiceRow("List", "Each button and what it does", !model) { model = false }
            ChoiceRow("3D controllers", "Your controller beside the console's: tap a button on one, then the other", model) { model = true }
        }
        if (model) Card("${mapping.system.label} on 3D controllers") { MappingScene(mapping) }
        else Card("${mapping.system.label}: what each button does") {
            PadSource.entries.forEach { source ->
                PickRow(source.label, jobs, mapping.job(source)) { job -> Mappings.update(mapping.copy(jobs = mapping.jobs + (source to job))) }
            }
        }
        Card("This mapping") {
            LinkRow("Rename") { renaming = true }
            LinkRow("Put every button back") { Mappings.update(mapping.copy(jobs = emptyMap())) }
            LinkRow("Delete") { deleting = true }
        }
    }
    if (renaming) {
        var name by remember { mutableStateOf(mapping.name) }
        AlertDialog({ renaming = false }, { TextButton({ if (name.isNotBlank()) Mappings.update(mapping.copy(name = name.trim())); renaming = false }) { Txt("Rename", 15f, colour = colours.v) } },
            dismissButton = { TextButton({ renaming = false }) { Txt("Cancel", 15f) } },
            title = { Txt("Rename", 20f, weight = 800) },
            text = { OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), singleLine = true, textStyle = TextStyle(fontFamily = Rounded, fontSize = 16.sp)) })
    }
    if (deleting) Ask("Delete ${mapping.name}?", "Games that used it go back to the console's own buttons.", "Delete", { deleting = false }) {
        App.back()
        Mappings.delete(mapping)
    }
}
