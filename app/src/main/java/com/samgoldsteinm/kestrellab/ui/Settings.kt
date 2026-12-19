package com.samgoldsteinm.kestrellab.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.samgoldsteinm.kestrellab.emulation.PhonePads
import com.samgoldsteinm.kestrellab.emulation.Reports
import com.samgoldsteinm.kestrellab.emulation.ScreenEffect
import kotlinx.coroutines.delay
import androidx.compose.material.icons.outlined.Wifi
import androidx.compose.material.icons.outlined.TouchApp
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material.icons.outlined.SportsEsports
import androidx.compose.material.icons.outlined.Tv
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.foundation.horizontalScroll
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.samgoldsteinm.kestrellab.App
import com.samgoldsteinm.kestrellab.BuildConfig
import com.samgoldsteinm.kestrellab.KestrelApp
import com.samgoldsteinm.kestrellab.Page
import com.samgoldsteinm.kestrellab.Prefs
import com.samgoldsteinm.kestrellab.library.Art
import com.samgoldsteinm.kestrellab.library.GameSystem
import com.samgoldsteinm.kestrellab.library.Library
import com.samgoldsteinm.kestrellab.library.Manuals
import com.samgoldsteinm.kestrellab.sync.Cloud
import com.samgoldsteinm.kestrellab.sync.Drive
import com.samgoldsteinm.kestrellab.sync.Share
import com.samgoldsteinm.kestrellab.sync.Updates
import androidx.compose.material3.LinearProgressIndicator
import com.samgoldsteinm.kestrellab.emulation.StartupScreens
import com.samgoldsteinm.kestrellab.library.SystemFile
import com.samgoldsteinm.kestrellab.library.SystemFiles
import com.samgoldsteinm.kestrellab.library.SwitchFiles
import com.samgoldsteinm.kestrellab.library.VitaSystem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

const val SOURCE = "https://github.com/kestrellab/kestrel-android"

/** A page of settings: the title with a way back, and cards down the middle. */
@Composable
fun SettingsPage(title: String, action: @Composable () -> Unit = {}, tabs: @Composable () -> Unit = {}, content: @Composable ColumnScope.() -> Unit) {
    Aurora()
    Column(Modifier.fillMaxSize().windowInsetsPadding(barInsets()), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(Modifier.widthIn(max = 720.dp).fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            GlassButton(Icons.AutoMirrored.Rounded.ArrowBack, "Back") { App.back() }
            Txt(title, 24f, weight = 800, modifier = Modifier.weight(1f), lines = 1)
            action()
        }
        tabs()
        Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally) {
            Column(Modifier.widthIn(max = 720.dp).padding(horizontal = 20.dp, vertical = 8.dp), Arrangement.spacedBy(18.dp), content = content)
            Spacer(Modifier.height(30.dp))
        }
    }
}

@Composable
fun Card(title: String, footer: String = "", content: @Composable ColumnScope.() -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
        Txt(title.uppercase(), 12f, weight = 800, spacing = 1.2f, colour = Color.White.copy(alpha = 0.6f), modifier = Modifier.padding(start = 6.dp))
        Column(Modifier.fillMaxWidth().glow(colours.u.copy(alpha = 0.16f), 20.dp, 18.dp, hollow = true).glass(20.dp, 0.22f).padding(horizontal = 16.dp, vertical = 8.dp), content = content)
        if (footer.isNotEmpty()) Txt(footer, 12f, weight = 500, colour = Color.White.copy(alpha = 0.55f), modifier = Modifier.padding(horizontal = 6.dp))
    }
}

@Composable
fun LinkRow(title: String, detail: String = "", action: () -> Unit) {
    Row(Modifier.fillMaxWidth().tap(12.dp, lift = 1.01f, action = action).padding(vertical = 10.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Txt(title, 15f, weight = 600)
            if (detail.isNotEmpty()) Txt(detail, 12f, weight = 500, colour = Wafer.copy(alpha = 0.6f))
        }
        Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, Modifier.size(20.dp), Color.White.copy(alpha = 0.5f))
    }
}

@Composable
fun ChoiceRow(title: String, detail: String, picked: Boolean, leading: (@Composable () -> Unit)? = null, action: () -> Unit) {
    Row(Modifier.fillMaxWidth().tap(12.dp, lift = 1.01f, action = action).padding(vertical = 9.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
        leading?.invoke()
        Column(Modifier.weight(1f)) {
            Txt(title, 15f, weight = 600)
            if (detail.isNotEmpty()) Txt(detail, 12f, weight = 500, colour = Wafer.copy(alpha = 0.6f))
        }
        if (picked) Icon(Icons.Rounded.Check, "Chosen", Modifier.size(20.dp), colours.v)
    }
}

enum class SettingsPart(val icon: ImageVector) {
    Display(Icons.Outlined.Tv), Playing(Icons.Outlined.SportsEsports), Library(Icons.Outlined.GridView), Controls(Icons.Outlined.TouchApp),
    Data(Icons.Outlined.Wifi), About(Symbols.Info)
}

@Composable
fun SettingsScreen() {
    val context = LocalContext.current
    val add = rememberAddGames()
    var removing by remember { mutableStateOf<String?>(null) }
    var refetching by remember { mutableStateOf(false) }
    val part = Prefs.settingsPart
    SettingsPage("Settings", tabs = {
        Row(Modifier.widthIn(max = 720.dp).horizontalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 10.dp), Arrangement.spacedBy(8.dp)) {
            SettingsPart.entries.forEach { Choice(it.name, it == part, icon = it.icon) { Prefs.settingsPart = it } }
        }
    }) {
        when (part) {
            SettingsPart.Display -> {
                Card("Appearance") {
                    LinkRow("Home design", "The theme, the game tiles and the sideways row, with a preview") { App.open(Page.HomeDesign) }
                    LinkRow("App icon", "Nine kestrels to choose from") { App.open(Page.Icons) }
                    SwitchRow("Hide game names", "Covers only in the library.", Prefs.hideNames) { Prefs.hideNames = it }
                }
                Card("Music and sounds", "Sounds: a soft click as a controller or a remote moves through the menus. Quiet while a game plays and on silent.") {
                    LinkRow("Menu music", if (Prefs.music) "On" else "Off. Built-in tracks, or songs of your own") { App.open(Page.MenuMusic) }
                    SliderRow("Menu sounds", if (Prefs.soundLevel <= 0f) "Off" else "${(Prefs.soundLevel * 100).toInt()}%", Prefs.soundLevel, 0f..1f) {
                        Prefs.soundLevel = if (it < 0.03f) 0f else it
                    }
                }
                Card("Accessibility") {
                    SwitchRow("Remove animations", if (Motion.systemStill) "On while Android's own Remove animations is on." else
                        "Pages, menus and the game shelf change at once, and the cards stand flat.", Prefs.removeAnimations || Motion.systemStill) {
                        Prefs.removeAnimations = it
                    }
                }
                Card("Layout", "Each can have its own. The controller works in both.") {
                    SwitchRow("Console grid by touch", "", Prefs.touchGrid) { Prefs.touchGrid = it }
                    SwitchRow("Console grid with a controller", "", Prefs.controllerGrid) { Prefs.controllerGrid = it }
                }
                Card("Picture", "The defaults for every game. A game can have its own, on its page or in the pause menu.") {
                    PickRow("Screen effect, handhelds", effectOptions(ScreenEffect.choices(ScreenEffect.handhelds)), Prefs.handheldEffect, "Game Boy, Game Boy Advance, DS, Game Gear and the like",
                        preview = { EffectPreview(it) }, header = { EffectPreviewHeader() }) { Prefs.handheldEffect = it }
                    PickRow("Screen effect, TV consoles", effectOptions(ScreenEffect.choices(ScreenEffect.televisions)), Prefs.televisionEffect, "NES, Super NES, Genesis, Atari and the like",
                        preview = { EffectPreview(it) }, header = { EffectPreviewHeader() }) { Prefs.televisionEffect = it }
                    PickRow("Picture with touch buttons", touchPictureOptions(), Prefs.touchPicture, "Only while the touch buttons show. Not for DS games.") { Prefs.touchPicture = it }
                    SwitchRow("Smooth picture", "Softens the pixels instead of keeping them sharp. Not used with a screen effect.", Prefs.smoothPicture) { Prefs.smoothPicture = it }
                    PickRow("Performance", performanceOptions(), Prefs.performance, "For N64, Dreamcast, PSP, GameCube, Wii, 3DS, PS2 and Vita. A game can have its own; " +
                        "a resolution chosen for a game wins. Used the next time a game starts.") { Prefs.performance = it }
                    PickRow("Battery saver", batteryOptions(), Prefs.batterySaver, BATTERY_SAVER_DETAIL) {
                        Prefs.batterySaver = it
                        com.samgoldsteinm.kestrellab.emulation.Session.batterySetting()
                    }
                    SwitchRow("Ambient glow", "The game's own colours, blurred and dimmed, around the picture. NES, SNES, Game Boy, N64 and PSP.", Prefs.ambientGlow) { Prefs.ambientGlow = it }
                }
                Card("While playing") {
                    SwitchRow("Show the time", "Small and faint, in the top corner.", Prefs.showClock) { Prefs.showClock = it }
                    SwitchRow("Show the frame rate", "How many frames the game makes each second.", Prefs.showRate) { Prefs.showRate = it }
                }
            }
            SettingsPart.Playing -> {
                Card("Playing") {
                    SwitchRow("Continue where you left off", "Play returns to the moment you stopped. “Start again” is on the game's page.", Prefs.resumeGames) { Prefs.resumeGames = it }
                    SwitchRow("Rewind", "Keeps the last 30 seconds to 3 minutes of a game to go back to. Open it from the menu, or with both triggers on consoles that don't use them.", Prefs.rewind) { Prefs.rewind = it }
                    PickRow("Auto save", com.samgoldsteinm.kestrellab.emulation.SaveStates.INTERVALS.map {
                            Option(it, if (it == 0) "Off" else "Every " + com.samgoldsteinm.kestrellab.emulation.SaveStates.intervalLabel(it)) },
                        Prefs.autoSave, "A save every so often while you play, the last ${com.samgoldsteinm.kestrellab.emulation.SaveStates.SERIES_KEPT} kept for the " +
                            "rewind timeline in the pause menu. Not for the consoles whose saves are large, such as N64, PSP and GameCube.") { Prefs.autoSave = it }
                    SwitchRow("Keep a 30-second replay", "The last 30 seconds of play are kept, so Save last 30 seconds in the pause menu, a shortcut or a controller " +
                        "button makes a video of them in Movies › Kestrel Lab, with the screen effect and the sound. Uses more battery while you play. Not in online rooms.",
                        Prefs.keepReplay) { com.samgoldsteinm.kestrellab.emulation.Session.replaySetting(it) }
                    PickRow("Game language", languageOptions(), Prefs.language, "For consoles that had a language setting: DS, Neo Geo Pocket, WonderSwan") { Prefs.language = it }
                }
                Card("Response", "Run-ahead plays a frame or two ahead out of sight to hide a game's own lag. It takes more power, works on the lighter consoles, " +
                    "and steps back by itself when a game can't keep up. A shorter sound delay answers sooner; a longer one stops crackling.") {
                    PickRow("Run-ahead", aheadOptions(), Prefs.runAhead) { Prefs.runAhead = it }
                    PickRow("Sound delay", latencyOptions(), Prefs.latency) { Prefs.latency = it }
                }
                Card("Emulator cores", "A second emulator for some consoles, for games the first gets wrong.") {
                    LinkRow("Emulator cores", "NES, Super NES, Game Boy, DS, PlayStation, Saturn, PS2 and more") { App.open(Page.EmulatorCores) }
                }
                Card("Online", "Online play is off until you turn it on. It uses servers run by volunteers, never Nintendo's or Sony's.") {
                    LinkRow("Online", "Dreamcast, PSP, GameCube, DS and Wii through community servers") { App.open(Page.OnlineSettings) }
                    LinkRow("Play with a friend by room code", "Join a friend's room, or open one from a game's page") { App.open(Page.Online()) }
                    LinkRow("How to play online", "A short animation of each way, step by step") { App.open(Page.OnlineGuide("friend")) }
                }
                AchievementsCard()
                AchievementConsolesCard()
                Card("Kestrel Labs", "Experiments, each off until you turn it on.") {
                    LinkRow("Kestrel Labs", listOfNotNull("Show touches".takeIf { Labs.showTouches }, "Rewind on more consoles".takeIf { Labs.heavyRewind })
                        .joinToString(" and ").ifEmpty { "Show touches, rewind on more consoles" }.let { if (Labs.showTouches || Labs.heavyRewind) "$it: on" else it }) { App.open(Page.Labs) }
                }
            }
            SettingsPart.Library -> {
                Card("Games", "The games stay where they are. Kestrel Lab can only read the folders you choose, and never changes them.") {
                    Library.data.folders.forEach { folder ->
                        Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                            Txt(Library.folderName(folder), 15f, weight = 600, modifier = Modifier.weight(1f), lines = 2)
                            Pill("Remove") { removing = folder }
                        }
                    }
                    LinkRow("Add a folder of games") { add.folder() }
                    LinkRow("Add game files") { add.files() }
                    LinkRow("Add files", "Anything: games, system files, manuals, saves, save states and texture packs, each where it belongs") { App.open(Page.AddFiles) }
                    LinkRow("Games from Google Drive", "Any folder in your Drive, looked through for games to download and add") { App.open(Page.DriveGames) }
                    if (Library.data.folders.isNotEmpty()) LinkRow("Look for new games", "Also done each time Kestrel Lab opens") { Library.rescan() }
                    LinkRow("System files", "Files from your own consoles, which some games need") { App.open(Page.SystemFiles) }
                }
                Card("Covers", "Only the game's name is sent: to the community's libretro-thumbnails collection on GitHub" + (if (Art.catalog) ", and to SteamGridDB for wide and tall art, banners and covers it doesn't have." else ".")) {
                    SwitchRow("Find box art online", "Covers for games without one, and wide art for Cinema.", Prefs.onlineCovers) { Prefs.onlineCovers = it }
                    val all = Art.All
                    LinkRow(if (all.running) "Stop looking for covers" else "Find all missing covers",
                        if (all.running) "${all.done} of ${all.total}, ${all.found} found" else all.report ?: "Looks every game without one up now") { if (all.running) all.stop() else all.start() }
                    if (!all.running) LinkRow("Fetch all artwork again", "Every game's automatic artwork looked up afresh. Pictures you picked yourself stay.") { refetching = true }
                }
                Card("Manuals") {
                    LinkRow("Game manuals", if (Manuals.Batch.running) "Looking: ${Manuals.Batch.done} of ${Manuals.Batch.total}, ${Manuals.Batch.found} found"
                        else "Your own, or found on ScreenScraper.fr") { App.open(Page.Manuals) }
                }
            }
            SettingsPart.Controls -> {
                Card("Controllers", "A controller needs no setting up: connect it and play.") {
                    LinkRow("Controller buttons", "Give them other jobs, for a console or one game") { App.open(Page.Mapping()) }
                    SwitchRow("Rumble", "Shakes the controller when the game does, or taps this device gently without one.", Prefs.rumble) { Prefs.rumble = it }
                    if (Prefs.rumble) SliderRow("Rumble strength", "${(Prefs.rumbleStrength * 100).toInt()}%", Prefs.rumbleStrength, 0.1f..1f) { Prefs.rumbleStrength = it }
                }
                ControllerHelpCard()
                PhonePadsCard()
                PadClientCard()
                Card("Touch buttons") {
                LinkRow("Controller skins", "Delta skins you import, for each console") { App.open(Page.Skins()) }
                val shown = remember { previewSystem() }
                PickRow("Look", lookOptions(null), Prefs.padLook.lowercase(), "Every console's housing; a game's settings has its console's own colours too",
                    preview = { LookPreview(shown, it) }) { Prefs.padLook = it }
                SliderRow("How clearly they show", "${(Prefs.padOpacity * 100).toInt()}%", Prefs.padOpacity, 0.2f..1f) { Prefs.padOpacity = it }
                SliderRow("Size", "${(Prefs.padSize * 100).toInt()}%", Prefs.padSize, 0.8f..1.5f) { Prefs.padSize = it }
                PickRow("Colour", PadTint.entries.map { Option(it, it.label) }, Prefs.padTint, "The glass of every touch button") { Prefs.padTint = it }
                SwitchRow("Vibration", "A small tap for each button.", Prefs.vibration) { Prefs.vibration = it }
                }
                ShortcutsCard()
            }
            SettingsPart.Data -> {
                Card("Saves") {
                    LinkRow("Save backup", "Every save in one file, and back from one") { App.open(Page.SaveBackup) }
                    LinkRow("Import saves", "From other emulators") { App.open(Page.SaveImport) }
                }
                Card("Storage", "Games in folders you added stay where they are and aren't counted.") {
                    LinkRow("Storage", "What Kestrel Lab keeps, and where the games it downloads go: this device or an SD card") { App.open(Page.Storage) }
                }
                Card("Your iPhone", "Both devices have to be on the same Wi-Fi. Nothing goes through the internet.") {
                LinkRow("Share with iPhone", if (Share.on) "On: games and saves go both ways" else "Send games and saves between this device and Kestrel Lab on an iPhone") { App.open(Page.Wifi) }
                }
                Card("Cloud Sync", "Saves, states and system files in step with your iPhone and PC, through Google Drive, Dropbox, a folder you choose, or your PC.") {
                    LinkRow("Cloud Sync", Cloud.place?.let { place -> Cloud.problem ?: Cloud.status ?: place.title } ?: "Off") { App.open(Page.Cloud) }
                }
                Card("Google Drive", "Goes through the internet. Kestrel Lab sees only its own sync folder there, not your other files.") {
                    LinkRow("Get games from Google Drive", if (Drive.account == null) "What your iPhone has synced there" else Drive.status ?: "Connected") { App.open(Page.Drive) }
                }
            }
            SettingsPart.About -> {
                Card("Help and feedback", "A report goes through Android's share sheet and feedback opens your email app, each with this device's details and no game titles. " +
                    "Nothing is sent until you send it. The app's log stays on this device unless you share it.") {
                LinkRow("What's new", "What each update brought") { WhatsNew.open() }
                LinkRow("Help", "Answers to common questions") { App.open(Page.Help) }
                LinkRow("Report a problem", "A short form, then the share sheet") { Reports.problem() }
                LinkRow("Crash reports", "Games that stopped, froze or didn't start, kept on this device") { App.open(Page.CrashReports) }
                LinkRow("Send feedback", "Ideas are welcome") { Reports.feedback() }
            }
                UpdatesCard()
                Card("About", "Kestrel Lab is free, with no ads. It comes with no games: play the ones you own.") {
                LinkRow("Licences and credits") { App.open(Page.Licences) }
                LinkRow("Source code", "GPL-3.0") { runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(SOURCE))) } }
                Txt("Version ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})", 13f, weight = 600, colour = Wafer.copy(alpha = 0.6f),
                    modifier = Modifier.padding(vertical = 8.dp))
                }
            }
        }
    }
    if (refetching) Ask("Fetch all artwork again?", "Every game's covers and art found automatically are looked up again, and replaced where something is found. " +
        "Pictures you chose yourself (from this version on), and games whose artwork you removed, stay as they are.", "Fetch again", { refetching = false }) { Art.All.start(again = true) }
    removing?.let { folder ->
        Ask("Remove ${Library.folderName(folder)}?", "Its games leave the library. The files, saves and save states are kept.", "Remove",
            { removing = null }) { Library.removeFolder(folder) }
    }
}

/** Updates from inside the app, as on Windows: the check is the player's to turn on, and each install is theirs to start. */
@Composable
private fun UpdatesCard() {
    val context = LocalContext.current
    Card("Updates", "The check asks this project's GitHub releases for the newest build and sends nothing else. The download is installed only " +
        "if it is exactly the file GitHub lists. Android asks you to confirm, closes Kestrel Lab and puts the new version in place; your games, " +
        "saves and settings stay.") {
        SwitchRow("Check for updates when Kestrel Lab opens", "", Prefs.checkUpdates) { Prefs.checkUpdates = it; if (it) Updates.check(quiet = true) }
        val release = Updates.available
        val progress = Updates.progress
        when {
            release == null -> LinkRow("Check now", when { Updates.checking -> "Checking…"; Updates.mine == null -> "This copy has no build number"; else -> "This is build ${Updates.mine}" }) { Updates.check(quiet = false) }
            progress != null -> {
                LinkRow("Cancel the download", "Downloading build ${release.build}: ${(progress * release.size / MB).toLong()} of ${release.size / MB} MB") { Updates.cancel() }
                LinearProgressIndicator({ progress }, Modifier.fillMaxWidth().padding(bottom = 8.dp), color = colours.v, trackColor = Color.White.copy(alpha = 0.15f))
            }
            Updates.installing -> Txt("Android is installing build ${release.build}…", 15f, weight = 600, modifier = Modifier.padding(vertical = 10.dp))
            else -> LinkRow("Download and install", "${release.title}, ${release.size / MB} MB. This is build ${Updates.mine}.") { Updates.install(context) }
        }
        Updates.said?.let { Txt(it, 13f, weight = 600, colour = Wafer.copy(alpha = 0.75f), modifier = Modifier.padding(vertical = 8.dp)) }
    }
}

private const val MB = 1024 * 1024

/** Which button does what in the menus, for a controller (MainActivity and the screens' PadKeys). */
@Composable
private fun ControllerHelpCard() {
    Card("A controller in the menus") {
        listOf("Move" to "D-pad or left stick", "Choose, or play the game in front" to "A", "Back" to "B", "The game's page, or more for the one in front" to "X",
            "Favourite" to "Y", "Previous or next console" to "L1 and R1", "Quick menu" to "Start",
            "The game's menu while playing" to "Start and Select together, or the Home button", "Back to the game from its menu" to "Start").forEach { (what, button) ->
            Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                Txt(what, 14f, weight = 600, modifier = Modifier.weight(1f))
                Txt(button, 14f, weight = 700, colour = colours.v)
            }
        }
    }
}

/** The code that lets a phone in, as a picture for its camera and as a number. */
@Composable
private fun PhonePadsCard() {
    Card("Phones as controllers", "Any phone on the same Wi-Fi can be a controller, in its browser or in Kestrel Lab on an iPhone. Nothing goes through the internet.") {
        SwitchRow("Use phones as controllers", "Up to four. It works while Kestrel Lab is open on this device.", Prefs.phonePads) { PhonePads.turn(it) }
        PhonePads.problem?.let { Txt(it, 13f, weight = 600, colour = colours.rose, modifier = Modifier.padding(vertical = 8.dp)) }
        if (Prefs.phonePads && PhonePads.problem == null) {
            val code = PhonePads.code
            val link by produceState<String?>(null, code) { while (true) { value = withContext(Dispatchers.IO) { PhonePads.link() }; delay(3000) } }
            val address = link
            val square = remember(address) { address?.let(::codeSquare) }
            Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), Arrangement.spacedBy(18.dp), Alignment.CenterVertically) {
                if (square != null) Image(square, "A code to scan with the phone's camera", Modifier.size(148.dp).clip(RoundedCornerShape(12.dp)), filterQuality = FilterQuality.None)
                Column(Modifier.weight(1f), Arrangement.spacedBy(7.dp)) {
                    if (address == null) Txt("Connect this device to your Wi-Fi first.", 15f, weight = 600)
                    else {
                        Txt("Scan this with the other phone's camera, and open the page it shows.", 15f, weight = 600)
                        Txt("Or open ${address.substringBefore("/?")} in its browser and enter:", 13f, weight = 500, colour = Color.White.copy(alpha = 0.75f))
                        Txt(code.chunked(3).joinToString(" "), 26f, weight = 800)
                    }
                }
            }
            PhonePads.names.entries.sortedByDescending { it.key }.forEach { (id, name) ->
                Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                    Txt("$name is connected", 14f, weight = 600, colour = colours.v, lines = 2, modifier = Modifier.weight(1f))
                    Txt("Remove", 13f, weight = 600, colour = colours.rose, modifier = Modifier.tap(10.dp) { PhonePads.remove(id) }.padding(horizontal = 12.dp, vertical = 8.dp))
                }
            }
        }
    }
}

/** A QR code, one pixel to a square: drawn larger without smoothing. */
private fun codeSquare(text: String): ImageBitmap {
    val code = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0, mapOf(EncodeHintType.MARGIN to 4))
    val pixels = IntArray(code.width * code.height) { if (code.get(it % code.width, it / code.width)) 0xFF000000.toInt() else 0xFFFFFFFF.toInt() }
    return Bitmap.createBitmap(pixels, code.width, code.height, Bitmap.Config.ARGB_8888).asImageBitmap()
}

/** What each console can use from the player's own, and what is there already. */
@Composable
fun SystemFilesScreen() {
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) KestrelApp.scope.launch { App.notice = withContext(Dispatchers.IO) { SystemFiles.keep(uris) } }
    }
    var removing by remember { mutableStateOf<SystemFile?>(null) }
    // The Switch's and Switch 2's keys and firmware have the same names for both: each row adds its own (SwitchFiles).
    var adding by remember { mutableStateOf<SystemFile?>(null) }
    val pickKeys = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val file = adding
        if (uri != null && file != null) KestrelApp.scope.launch { App.notice = withContext(Dispatchers.IO) { runCatching { SwitchFiles.addKeys(file, uri) }.getOrDefault("That file couldn't be kept.") } }
    }
    val pickFirmware = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        val file = adding
        if (uris.isNotEmpty() && file != null) KestrelApp.scope.launch {
            App.notice = "Adding the firmware…"
            App.notice = withContext(Dispatchers.IO) { runCatching { SwitchFiles.addFirmware(file, uris) }.getOrDefault("The firmware couldn't be added. Check the free space.") }
        }
    }
    val pickFirmwareFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        val file = adding
        if (uri != null && file != null) KestrelApp.scope.launch {
            App.notice = "Copying the firmware…"
            App.notice = withContext(Dispatchers.IO) { runCatching { SwitchFiles.addFirmware(file, uri) }.getOrDefault("The firmware couldn't be copied. Check the free space.") }
        }
    }
    var removingVita by remember { mutableStateOf<Boolean?>(null) }
    // The PlayStation Vita's firmware and fonts, as installed: true, true when both are.
    val vita by produceState(false to false, SystemFiles.changed) {
        value = withContext(Dispatchers.IO) { runCatching { VitaSystem.firmware() to VitaSystem.fonts() }.getOrDefault(false to false) }
    }
    val listed = remember(SystemFiles.changed) { SystemFiles.listed() }
    val have = remember(listed) { listed.filter { SystemFiles.has(it.name) }.toSet() }
    var query by remember { mutableStateOf(SystemFilesSearch.query) }
    var missing by remember { mutableStateOf(false) }
    // The sections that match, the best first while searching; the Vita's firmware and fonts are a section of their own.
    val vitaNames = listOf("Firmware", "Fonts", "PUP")
    val sections = remember(listed, have, query, missing) {
        listed.filter { !missing || it !in have }.groupBy { it.system }.mapNotNull { (system, files) ->
            val whole = com.samgoldsteinm.kestrellab.library.SystemSearch.fileScore(system, emptyList(), query)
            val shown = if (whole > 1) files else files.filter { com.samgoldsteinm.kestrellab.library.SystemSearch.fileScore(system, listOf(it.name.substringAfterLast('/')) + it.alsoCalled, query) > 0 }
            if (shown.isEmpty()) null else Triple(system, shown, maxOf(whole, if (shown.isEmpty()) 0 else 1))
        }.sortedByDescending { if (query.isBlank()) 0 else it.third }
    }
    val vitaShown = com.samgoldsteinm.kestrellab.library.SystemSearch.fileScore(GameSystem.Vita, vitaNames, query) > 0 && (!missing || !(vita.first && vita.second))
    SettingsPage("System files", { Pill("Add files") { pick.launch(arrayOf("*/*")) } }) {
        Txt("Some consoles had a small program of their own inside, and their games won't run without it. Kestrel Lab doesn't include or look for these " +
            "files: they have to come from your own console. Any that sit in your games folders are picked up when the folder is added.",
            14f, weight = 500, colour = Color.White.copy(alpha = 0.75f))
        SearchBox(query, "Search consoles or files") { query = it; SystemFilesSearch.query = it }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Choice("Missing only", missing, height = 34.dp) { missing = !missing } }
        if (sections.isEmpty() && !vitaShown) Column(Modifier.fillMaxWidth().padding(vertical = 24.dp), Arrangement.spacedBy(12.dp), Alignment.CenterHorizontally) {
            Txt(if (query.isNotBlank()) "No system files match “${query.trim()}”" else "None missing", 15f, weight = 600, colour = Color.White.copy(alpha = 0.65f))
            Pill(if (query.isNotBlank()) "Clear search" else "Show all") { query = ""; SystemFilesSearch.query = ""; missing = false }
        }
        sections.forEach { (system, files, _) ->
            Card(system.label, if (system.experimental) com.samgoldsteinm.kestrellab.emulation.Experimental.LABEL else "") {
                files.forEach { file ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Txt(file.name.substringAfterLast('/'), 15f, weight = 600)
                            Txt(file.about, 12f, weight = 500, colour = Wafer.copy(alpha = 0.6f))
                            fileLine(file)?.let { Txt(it, 12f, weight = 500, colour = Wafer.copy(alpha = 0.45f)) }
                        }
                        if (file !in have && SwitchFiles.isFirmware(file)) Pill("Folder") {
                            adding = file
                            runCatching { pickFirmwareFolder.launch(null) }
                        }
                        if (file in have) Pill("Remove") { removing = file }
                        else if (SwitchFiles.ours(file)) Pill(if (file.needed) "Add · needed" else "Add") {
                            adding = file
                            runCatching { if (SwitchFiles.isFirmware(file)) pickFirmware.launch(arrayOf("*/*")) else pickKeys.launch(arrayOf("*/*")) }
                        }
                        else Txt(if (file.needed) "Needed" else "Optional", 13f, weight = 600, colour = if (file.needed) colours.rose else Wafer.copy(alpha = 0.6f))
                    }
                }
                StartupSwitch(system, have)
            }
        }
        // The player's own Wii's Miis, saves and channels (ui/WiiBackupScreen).
        if (!missing && com.samgoldsteinm.kestrellab.library.SystemSearch.fileScore(GameSystem.Wii, listOf("System backup", "NAND", "BootMii", "Mii Channel"), query) > 0)
            Card(GameSystem.Wii.label) {
                LinkRow("Import your Wii's system backup", "Optional. Brings your own Wii's Miis, saves and channels, such as the Mii Channel, into Kestrel Lab.") { App.open(Page.WiiBackup) }
            }
        if (vitaShown) Card(GameSystem.Vita.label) {
            listOf(false to ("Firmware" to "The console's system update, a .PUP file of your own. Some games need its parts"),
                true to ("Fonts" to "The font package, also a .PUP file. Games that show text in the console's fonts need it")).forEach { (fonts, words) ->
                Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Txt(words.first, 15f, weight = 600)
                        Txt(words.second, 12f, weight = 500, colour = Wafer.copy(alpha = 0.6f))
                    }
                    if (if (fonts) vita.second else vita.first) Pill("Remove") { removingVita = fonts }
                    else Txt("Optional", 13f, weight = 600, colour = Wafer.copy(alpha = 0.6f))
                }
            }
        }
    }
    removingVita?.let { fonts ->
        Ask(if (fonts) "Remove the PlayStation Vita fonts?" else "Remove the PlayStation Vita firmware?", "Kestrel Lab's installed copy is deleted. Your own file stays where it is.",
            "Remove", { removingVita = null }) { KestrelApp.scope.launch(Dispatchers.IO) { VitaSystem.remove(fonts) } }
    }
    removing?.let { file ->
        Ask("Remove ${file.name.substringAfterLast('/')}?", "Kestrel Lab's copy is deleted. Your own file stays where it is.", "Remove", { removing = null }) { SystemFiles.remove(file) }
    }
}

/** A system file's size and the other names it is taken under, or null when there is neither. */
private fun fileLine(file: SystemFile): String? =
    listOfNotNull(file.size.ifEmpty { null }, file.alsoCalled.filter { it != file.name.substringAfterLast('/') }.takeIf { it.isNotEmpty() }?.joinToString(", ", "also ")).joinToString(" · ").ifEmpty { null }

/** A console's "Show the start-up screen", once its files are there (StartupScreens). */
@Composable
private fun StartupSwitch(system: GameSystem, have: Set<SystemFile>) {
    if (system !in StartupScreens.switchable) return
    val ready = remember(have) { StartupScreens.ready(system) }
    if (!ready) return
    SwitchRow("Show the start-up screen", "Before each game, from your own file, as the console did. Not in online rooms.", StartupScreens.shown(system)) {
        StartupScreens.show(system, it)
    }
}

/** What System files is searched for, kept while it is away (and set by the self-test). */
object SystemFilesSearch {
    var query by mutableStateOf("")
}

/**
 * Pick the home screen's look and see it before it is used. The preview is the real home screen, small, in the choices
 * being tried; nothing changes until Apply.
 */
@Composable
fun HomeDesign() {
    val now = Look(Prefs.palette, Prefs.tiles, Prefs.deck)
    var look by remember { mutableStateOf(now) }
    var sideways by remember { mutableStateOf(true) }
    val changed = look != now
    SettingsPage("Home design", {
        if (changed) {
            Pill("Undo") { look = now }
            Box(Modifier.tap(21.dp) {
                val matched = IconChoice.current(KestrelIcons.context).palette == Prefs.palette
                Prefs.palette = look.palette
                Prefs.tiles = look.tiles
                Prefs.deck = look.deck
                if (matched) KestrelIcons.matching(look.palette)
            }.raised(21.dp, 10.dp, look.palette.brand, look.palette.u).height(42.dp).padding(horizontal = 20.dp), Alignment.Center) { Txt("Apply", 15f, weight = 800) }
        }
    }) {
        Row(Modifier.align(Alignment.CenterHorizontally), Arrangement.spacedBy(8.dp)) {
            listOf(false to "Upright", true to "Sideways").forEach { (value, label) ->
                Choice(label, sideways == value) { sideways = value }
            }
        }
        HomePreview(look, sideways, Modifier.align(Alignment.CenterHorizontally))
        Txt(if (changed) "This is a preview. Tap Apply to use it." else "This is your home screen now.", 13f, weight = 600,
            colour = Color.White.copy(alpha = 0.6f), modifier = Modifier.align(Alignment.CenterHorizontally))
        Card("Colour theme") {
            Palette.entries.chunked(4).forEach { row ->
                Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), Arrangement.spacedBy(12.dp)) {
                    row.forEach { palette ->
                        val picked = palette == look.palette
                        val shape = RoundedCornerShape(11.dp)
                        Column(Modifier.weight(1f).tap(11.dp) { look = look.copy(palette = palette) }, Arrangement.spacedBy(5.dp), Alignment.CenterHorizontally) {
                            // The white outline is the swatch's own edge, so the two always fit.
                            Box(Modifier.fillMaxWidth().height(38.dp).raised(11.dp, if (picked) 11.dp else 3.dp, palette.brand, palette.u)
                                .then(if (picked) Modifier.border(2.5.dp, Color.White, shape) else Modifier), Alignment.Center) {
                                if (picked) Icon(Icons.Rounded.Check, null, Modifier.size(20.dp), Color.White)
                            }
                            Txt(palette.name, 12f, weight = if (picked) 800 else 600, colour = Color.White.copy(alpha = if (picked) 1f else 0.6f))
                        }
                    }
                    repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
        Card("Game tiles") { TileStyle.entries.forEach { ChoiceRow(it.label, it.detail, it == look.tiles) { look = look.copy(tiles = it) } } }
        Card("Jump back in, sideways", "How the top row looks with the screen sideways. You can also change it from the row's label.") {
            DeckStyle.entries.forEach { ChoiceRow(it.label, it.detail, it == look.deck) { look = look.copy(deck = it); sideways = true } }
        }
    }
}

@Composable
private fun HomePreview(look: Look, sideways: Boolean, modifier: Modifier) {
    val shape = RoundedCornerShape(22.dp)
    val state = remember(sideways) { HomeState() }
    val real = LocalDensity.current
    val size = if (sideways) Modifier.fillMaxWidth().widthIn(max = 560.dp).height(300.dp) else Modifier.width(230.dp).height(440.dp)
    // A controller passes over the preview: nothing in it can be used.
    Box(modifier.then(size).focusProperties { onEnter = { cancelFocusChange() } }.focusGroup().glow(look.palette.u.copy(alpha = 0.35f), 22.dp, 18.dp, 8.dp).clip(shape).border(1.5.dp, Color.White.copy(alpha = 0.2f), shape)) {
        KestrelTheme(look) {
            // The same screen at about half its size.
            CompositionLocalProvider(LocalDensity provides Density(real.density * if (sideways) 0.5f else 0.58f, 1f)) {
                Home(state, live = false, sideways = sideways)
            }
        }
        Box(Modifier.fillMaxSize().pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent().changes.forEach { it.consume() } } }
            .clickable(null, null, enabled = false) {})
    }
}

@Composable
fun Licences() {
    val context = LocalContext.current
    val texts by produceState(emptyList<Pair<String, String>>()) {
        value = withContext(Dispatchers.IO) {
            context.assets.list("licenses").orEmpty().sorted().map { name ->
                name.removeSuffix(".txt").replace('_', ' ') to context.assets.open("licenses/$name").bufferedReader().readText()
            }
        }
    }
    var open by remember { mutableStateOf<String?>(null) }
    SettingsPage("Licences and credits") {
        Card("Kestrel Lab") {
            Txt("Kestrel Lab is free software under the GNU General Public License, version 3. Its source code is at $SOURCE.\n\n" +
                "The iPhone app it follows is based on Texel by hernan0078 (git.intrapixel.com/texel/Texel, originally at github.com/hernan0078/Texel), also GPL-3.0.\n\n" +
                "The consoles are played by Mesen (NES) and Mesen-S (Super NES) by Sour, mGBA (Game Boy, Game Boy Color, Game Boy Advance) by Vicki Pfau, " +
                "and ClownMDEmu (Genesis, Sega CD) by Clownacy; and by Stella (Atari 2600), a5200 (Atari 5200), ProSystem (Atari 7800), Handy (Atari Lynx), Virtual Jaguar (Atari Jaguar), Gearsystem (Master System, Game Gear, SG-1000), Gearcoleco (ColecoVision), Beetle PCE Fast (PC Engine), Beetle SuperGrafx (SuperGrafx), Beetle VB (Virtual Boy), Beetle NeoPop (Neo Geo Pocket), Beetle WonderSwan (WonderSwan), Geolith (Neo Geo, Neo Geo CD) with lithogen for MAME's Neo Geo sets, blueMSX with C-BIOS (MSX), Beetle PC-FX (PC-FX), VICE (Commodore 64, VIC-20, PET, Plus/4, Commodore 128), PUAE with AROS (Amiga), DOSBox Pure (DOS), AppleWin (Apple II), atari800 with Altirra's OS (Atari 8-bit), 81 (ZX81), Fuse (ZX Spectrum), X Millennium (Sharp X1), Neko Project II kai (PC-98), Caprice32 (Amstrad CPC), Mini vMac (Macintosh), Hatari (Atari ST), melonDS (Nintendo DS), PokeMini (Pokémon Mini), FreeIntv (Intellivision), vecx (Vectrex), gw-libretro (Game & Watch), O2EM (Odyssey² and Videopac), FreeChaF (Channel F), Potator (Supervision), SameDuck (Mega Duck), JollyCV (CreatiVision, My Vision), EmuSCV (Super Cassette Vision), VeMUlator (VMU), Uzem (Uzebox), fake-08 (PICO-8), TIC-80 (TIC-80), WASM-4 (WASM-4), LowRes NX (LowRes NX), Arduous (Arduboy), JAXE (CHIP-8), MicroW8 (MicroW8), GameTank (GameTank), PCSX-ReARMed (PlayStation), mupen64plus-next with GLideN64 (Nintendo 64), Beetle Saturn (Sega Saturn), Flycast (Dreamcast, NAOMI, Atomiswave), MAME (Arcade), PPSSPP (PSP), Dolphin (GameCube, Wii), Azahar (Nintendo 3DS), ARMSX2, from PCSX2 (PlayStation 2); Vita3K (PlayStation Vita), with FFmpeg and OpenSSL; Cemu, in SSimco's Android port (Wii U); hakuX, with its FEX fork and xemu's sound chip (Xbox); Eden and Eglantine, with dynarmic, FFmpeg and OpenSSL (the experimental consoles; our patches and build script are under Licence texts, Eden source and Eglantine source); touchHLE, as iDared 32bit ships it, with SDL 2 (old iPhone games); its libstdc++ and libgcc_s come from Apple's iPhone OS 4.0 SDK under GPL-2.0-or-later, with their source at github.com/kestrellab/kestrel-third-party-source. The PlayStation 2 widescreen and no-interlacing patches were made by the PCSX2 community and collected by the PCSX2 project (github.com/PCSX2/pcsx2_patches), with no licence stated. Authors include Arapapa, PeterDelta, ElHecht, Gabominated, nemesis2000, El_Patas, asasega, CRASHARKI, Little Giant, Silent, Souzooka and many others; each patch file names its author where known, and the patches remain their authors' work. The Vectrex system ROM comes with vecx, as its owners allow. Each is built from its published source at a fixed version. Box art comes from the " +
                "libretro-thumbnails community. The screen effects are Greg Hogan's zfast LCD and CRT shaders and Timothy Lottes's public domain CRT shader, from the libretro shader collections, as adapted by Texel, and Texel's own Game Boy green, soft LCD and arcade CRT. Achievements come from RetroAchievements.org, through its rcheevos library; CHD, PBP and CSO discs are read for them with Romain Tisserand's libchdr (with its bundled LZMA, miniz and Zstandard) and Texel's disc reader. Archives are opened with Apache Commons Compress, with Commons IO and Commons Lang, and XZ for Java. The menu music is made by the app; the track Glass is Texel's. Manuals found online come from ScreenScraper.fr and its contributors. Games are recognised, and their release year, genre and players filled in, from the libretro-database project's lists (from No-Intro, Redump and GameTDB), under CC BY-SA 4.0. The text is set in Nunito.\n\nThe Pokémon companion core: Based on PokeDaisy by Lidor Itzhari - https://pokedaisy.com. GPL-3.0, over mGBA.\n\nNone of them endorse this app. Console names belong to their owners.",
                14f, weight = 500, modifier = Modifier.padding(vertical = 8.dp))
        }
        Card("Licence texts") {
            texts.forEach { (name, text) ->
                LinkRow(name) { open = if (open == name) null else name }
                // In pieces: some hold a whole patch, longer than one text can be laid out.
                if (open == name) remember(text) { text.lines().chunked(100) { it.joinToString("\n") } }.forEach { piece ->
                    Txt(piece, 11f, weight = 500, colour = Wafer.copy(alpha = 0.75f))
                }
            }
        }
    }
}
