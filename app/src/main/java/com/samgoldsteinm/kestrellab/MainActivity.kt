package com.samgoldsteinm.kestrellab

import com.samgoldsteinm.kestrellab.ui.PadControllerScreen
import com.samgoldsteinm.kestrellab.emulation.PadClient
import android.content.Intent
import com.samgoldsteinm.kestrellab.emulation.PhonePads
import com.samgoldsteinm.kestrellab.ui.raised
import com.samgoldsteinm.kestrellab.ui.showTouches
import android.os.Bundle
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.samgoldsteinm.kestrellab.emulation.ComputerKeys
import com.samgoldsteinm.kestrellab.ui.ComputerKeyboard
import com.samgoldsteinm.kestrellab.emulation.Pads
import com.samgoldsteinm.kestrellab.emulation.Session
import com.samgoldsteinm.kestrellab.emulation.Reports
import com.samgoldsteinm.kestrellab.emulation.AppLog
import com.samgoldsteinm.kestrellab.library.GameSystem
import com.samgoldsteinm.kestrellab.library.Art
import com.samgoldsteinm.kestrellab.library.Library
import com.samgoldsteinm.kestrellab.library.Manuals
import com.samgoldsteinm.kestrellab.music.MenuSounds
import com.samgoldsteinm.kestrellab.music.Music
import com.samgoldsteinm.kestrellab.sync.Cloud
import com.samgoldsteinm.kestrellab.sync.Drive
import com.samgoldsteinm.kestrellab.sync.Share
import com.samgoldsteinm.kestrellab.ui.ConsoleGrid
import com.samgoldsteinm.kestrellab.ui.QuickControls
import com.samgoldsteinm.kestrellab.ui.ScreenControls
import com.samgoldsteinm.kestrellab.ui.StatusRow
import com.samgoldsteinm.kestrellab.ui.HelpScreen
import com.samgoldsteinm.kestrellab.ui.Ask
import com.samgoldsteinm.kestrellab.ui.GamePage
import com.samgoldsteinm.kestrellab.ui.GameSettingsScreen
import com.samgoldsteinm.kestrellab.ui.MappingScreen
import com.samgoldsteinm.kestrellab.ui.GridState
import com.samgoldsteinm.kestrellab.ui.Home
import com.samgoldsteinm.kestrellab.ui.HomeDesign
import com.samgoldsteinm.kestrellab.ui.HomeState
import com.samgoldsteinm.kestrellab.ui.IconsScreen
import com.samgoldsteinm.kestrellab.ui.KestrelTheme
import com.samgoldsteinm.kestrellab.ui.Licences
import com.samgoldsteinm.kestrellab.ui.PadKey
import com.samgoldsteinm.kestrellab.ui.PadMenus
import com.samgoldsteinm.kestrellab.ui.Palette
import com.samgoldsteinm.kestrellab.ui.Player
import com.samgoldsteinm.kestrellab.ui.Pill
import com.samgoldsteinm.kestrellab.ui.RewindKeys
import com.samgoldsteinm.kestrellab.ui.SaveBackupScreen
import com.samgoldsteinm.kestrellab.ui.StorageScreen
import com.samgoldsteinm.kestrellab.ui.SaveImportScreen
import com.samgoldsteinm.kestrellab.ui.AddFilesScreen
import com.samgoldsteinm.kestrellab.ui.SettingsScreen
import com.samgoldsteinm.kestrellab.ui.SystemFilesScreen
import com.samgoldsteinm.kestrellab.ui.SwitchRow
import com.samgoldsteinm.kestrellab.ui.Txt
import com.samgoldsteinm.kestrellab.ui.CoversScreen
import com.samgoldsteinm.kestrellab.ui.ManualReader
import com.samgoldsteinm.kestrellab.ui.ManualScreen
import com.samgoldsteinm.kestrellab.ui.ManualsScreen
import com.samgoldsteinm.kestrellab.ui.MenuMusicScreen
import com.samgoldsteinm.kestrellab.ui.OnlineScreen
import com.samgoldsteinm.kestrellab.ui.DriveScreen
import com.samgoldsteinm.kestrellab.ui.WifiGetScreen
import com.samgoldsteinm.kestrellab.ui.WifiSendScreen
import com.samgoldsteinm.kestrellab.ui.WifiScreen
import com.samgoldsteinm.kestrellab.ui.barInsets
import com.samgoldsteinm.kestrellab.ui.colours
import com.samgoldsteinm.kestrellab.ui.glass
import com.samgoldsteinm.kestrellab.ui.glow
import com.samgoldsteinm.kestrellab.ui.tap
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(state: Bundle?) {
        enableEdgeToEdge(SystemBarStyle.dark(android.graphics.Color.TRANSPARENT), SystemBarStyle.dark(android.graphics.Color.TRANSPARENT))
        super.onCreate(state)
        Pads.watch()
        com.samgoldsteinm.kestrellab.ui.Motion.watch(this)
        // A TV has no touch screen: the menus start as they are for a controller, with the first place lit.
        if (!Pads.touchScreen) App.controller = true
        KestrelApp.scope.launch {
            Library.load()
            // A game's home screen shortcut that started the app (not again when Android makes the window again).
            if (state == null) com.samgoldsteinm.kestrellab.library.HomeShortcuts.received(intent)
            com.samgoldsteinm.kestrellab.library.HomeShortcuts.keep(applicationContext)
            SelfTest.begin(this@MainActivity)
            com.samgoldsteinm.kestrellab.emulation.Achievements.start()
            // A first start opens the welcome tour, and What's New waits for another time.
            if (!com.samgoldsteinm.kestrellab.ui.Welcome.atStart()) com.samgoldsteinm.kestrellab.ui.WhatsNew.atStart()
        }
        KestrelApp.scope.launch { com.samgoldsteinm.kestrellab.sync.Updates.start(applicationContext) }
        // The imported skins, and a .deltaskin the app was opened with (not again when Android makes the window again).
        KestrelApp.scope.launch {
            com.samgoldsteinm.kestrellab.emulation.DeltaSkins.load()
            if (state == null) com.samgoldsteinm.kestrellab.emulation.DeltaSkins.received(intent)
        }
        setContent { KestrelTheme { Root() } }
    }

    /** A game's home screen shortcut, or a .deltaskin opened or shared, while the app is open. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (com.samgoldsteinm.kestrellab.library.HomeShortcuts.received(intent)) return
        com.samgoldsteinm.kestrellab.emulation.DeltaSkins.received(intent)
    }

    override fun onStart() {
        super.onStart()
        com.samgoldsteinm.kestrellab.ui.TvScreen.watch(this)
        if (Session.stage == Session.Stage.Playing) Reports.playing(App.playing)
        Session.foreground()
        Share.foreground()
        Drive.foreground()
        PhonePads.foreground(this)
        Music.foreground()
        com.samgoldsteinm.kestrellab.sync.Updates.foreground(this)
    }

    override fun onStop() {
        super.onStop()
        // Android may end an app it can't see without any fault of its own: that isn't a crash.
        Reports.playing(null)
        Session.background()
        Share.background()
        PhonePads.background()
        Music.background()
        com.samgoldsteinm.kestrellab.sync.Updates.background()
        Manuals.Batch.stop("Stopped when Kestrel Lab left the screen. Start again to carry on.")
    }

    override fun onWindowFocusChanged(focused: Boolean) {
        super.onWindowFocusChanged(focused)
        // A call, the notification shade, another window: nothing happens to the player while they look away.
        if (!focused) Session.pause()
    }

    // In a room's lobby the controller walks the lobby's buttons: the game waits.
    val inGame get() = App.playing != null && Session.stage == Session.Stage.Playing && !Session.paused && !com.samgoldsteinm.kestrellab.emulation.OnlinePlay.inLobby

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        // A home computer takes a real keyboard's keys as its own; a controller's buttons still go to its joystick.
        val computer = App.playing?.system?.takeIf { it.computer }
        if (inGame && computer != null && ComputerKeys.key(event)) return true
        if (inGame && computer != null && Pads.isPadKey(event)) {
            // A controller's Select opens and closes the drawn keyboard; while it is open, the controller types on it.
            if (event.keyCode == KeyEvent.KEYCODE_BUTTON_SELECT) { if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) ComputerKeyboard.toggle(); return true }
            if (ComputerKeyboard.padKey(computer, event)) return true
        }
        if (inGame && event.keyCode != KeyEvent.KEYCODE_BACK && Pads.key(event)) return true
        if (Session.rewinding && App.reading == null && RewindKeys.key(event)) return true
        if (!Pads.isPadKey(event)) return super.dispatchKeyEvent(event)
        App.controller = true
        val pressed = event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0
        if (event.action == KeyEvent.ACTION_DOWN) menuSound(event.keyCode, pressed)
        fun menu(key: PadKey): Boolean { if (pressed) PadMenus.send(key); return true }
        return when (event.keyCode) {
            KeyEvent.KEYCODE_BUTTON_A -> super.dispatchKeyEvent(KeyEvent(event.downTime, event.eventTime, event.action, KeyEvent.KEYCODE_DPAD_CENTER,
                event.repeatCount, event.metaState, event.deviceId, 0, event.flags, InputDevice.SOURCE_DPAD))
            KeyEvent.KEYCODE_BUTTON_B -> { if (pressed) onBackPressedDispatcher.onBackPressed(); true }
            KeyEvent.KEYCODE_BUTTON_L1 -> menu(PadKey.Left)
            KeyEvent.KEYCODE_BUTTON_R1 -> menu(PadKey.Right)
            KeyEvent.KEYCODE_BUTTON_Y -> menu(PadKey.Favorite)
            KeyEvent.KEYCODE_BUTTON_X -> menu(PadKey.Secondary)
            // A TV remote's menu key, where it has one, is a controller's Start.
            KeyEvent.KEYCODE_BUTTON_START, KeyEvent.KEYCODE_BUTTON_MODE, KeyEvent.KEYCODE_MENU -> {
                if (pressed) { if (App.reading != null) App.reading = null else if (App.playing != null) Session.resume() else if (App.quickMenu) App.quickMenu = false else PadMenus.send(PadKey.Menu) }
                true
            }
            else -> super.dispatchKeyEvent(event)
        }
    }

    /** The menus' click for a controller's or a remote's key, as on the iPhone (MenuSounds): moving repeats while held, the rest once. */
    private fun menuSound(code: Int, first: Boolean) {
        val cue = when (code) {
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT,
            KeyEvent.KEYCODE_BUTTON_L1, KeyEvent.KEYCODE_BUTTON_R1 -> MenuSounds.Cue.Move
            KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_BUTTON_X, KeyEvent.KEYCODE_BUTTON_Y,
            KeyEvent.KEYCODE_BUTTON_START, KeyEvent.KEYCODE_BUTTON_MODE, KeyEvent.KEYCODE_MENU -> MenuSounds.Cue.Confirm.takeIf { first }
            KeyEvent.KEYCODE_BUTTON_B, KeyEvent.KEYCODE_BACK -> MenuSounds.Cue.Back.takeIf { first }
            else -> null
        } ?: return
        MenuSounds.play(cue)
    }

    /** A button of a phone's, in the menus: the same as a controller's. */
    fun phoneKey(id: Int, code: Int, down: Boolean, repeat: Int) {
        // The menus can't be walked through while Android thinks in touches.
        if (down && window.decorView.isInTouchMode) window.decorView.requestFocusFromTouch()
        val now = android.os.SystemClock.uptimeMillis()
        dispatchKeyEvent(KeyEvent(now, now, if (down) KeyEvent.ACTION_DOWN else KeyEvent.ACTION_UP, code, repeat, 0, id, 0, 0, InputDevice.SOURCE_GAMEPAD))
    }

    /** In menus the stick and the hat are left to Android, which turns them into the d-pad. */
    override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean {
        if (inGame && Pads.motion(event)) return true
        if (Session.rewinding) RewindKeys.motion(event)
        return super.dispatchGenericMotionEvent(event)
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) App.controller = false
        return super.dispatchTouchEvent(event)
    }
}

@Composable
private fun Root() {
    val home = remember { HomeState().also { HomeState.open = it } }
    val grid = remember { GridState() }
    val view = LocalView.current
    val awake = Share.awake || Cloud.status != null || Drive.status != null || PhonePads.names.isNotEmpty() || PadClient.active || App.reading != null || Manuals.Batch.running || Art.All.running ||
        com.samgoldsteinm.kestrellab.emulation.N3dsDecryption.job?.running == true
    DisposableEffect(awake) {
        view.keepScreenOn = awake
        onDispose { view.keepScreenOn = false }
    }
    ScreenControls()
    Box(Modifier.fillMaxSize().background(colours.graphite)) {
        val playing = App.playing
        if (playing != null) {
            // Kestrel Labs › Show touches watches over the whole game, its buttons and its menus.
            Box(Modifier.fillMaxSize().showTouches(com.samgoldsteinm.kestrellab.ui.Labs.showTouches)) { Player(playing) }
        } else {
            // Only the screen in front is there at all, so a controller can't wander into one behind it.
            Crossfade(App.pages.lastOrNull(), animationSpec = com.samgoldsteinm.kestrellab.ui.moving(tween(180)), label = "page") { page ->
                Box(Modifier.fillMaxSize()) {
                    when (page) {
                        null -> if (App.grid) ConsoleGrid(grid) else Home(home)
                        is Page.GameDetails -> GamePage(page.id)
                        Page.Settings -> SettingsScreen()
                        Page.HomeDesign -> HomeDesign()
                        Page.Icons -> IconsScreen()
                        Page.Licences -> Licences()
                        Page.Help -> HelpScreen()
                        Page.Welcome -> com.samgoldsteinm.kestrellab.ui.WelcomeScreen()
                        Page.AddingGames -> com.samgoldsteinm.kestrellab.ui.AddingGamesScreen()
                        is Page.Covers -> CoversScreen(page.id)
                        is Page.Manual -> ManualScreen(page.id)
                        is Page.Cheats -> com.samgoldsteinm.kestrellab.ui.CheatsScreen(page.id)
                        is Page.AddOns -> com.samgoldsteinm.kestrellab.ui.AddOnsScreen(page.id)
                        is Page.VitaLicense -> com.samgoldsteinm.kestrellab.ui.VitaLicenseScreen(page.id)
                        Page.WiiBackup -> com.samgoldsteinm.kestrellab.ui.WiiBackupScreen()
                        Page.Manuals -> ManualsScreen()
                        Page.MenuMusic -> MenuMusicScreen()
                        Page.SaveBackup -> SaveBackupScreen()
                        Page.SaveImport -> SaveImportScreen()
                        Page.AddFiles -> AddFilesScreen()
                        Page.Storage -> StorageScreen()
                        is Page.Skins -> com.samgoldsteinm.kestrellab.ui.DeltaSkinsScreen(page.system)
                        is Page.Online -> OnlineScreen(page.id)
                        Page.OnlineSettings -> com.samgoldsteinm.kestrellab.ui.OnlineSettingsScreen()
                        is Page.OnlineGuide -> com.samgoldsteinm.kestrellab.ui.OnlineGuideScreen(page.id)
                        is Page.GameSettings -> GameSettingsScreen(page.id)
                        is Page.Mapping -> MappingScreen(page.system?.let(GameSystem::of), page.mapping)
                        Page.SystemFiles -> SystemFilesScreen()
                        Page.Wifi -> WifiScreen()
                        is Page.WifiGet -> WifiGetScreen(page.system, page.drive, page.cloud)
                        Page.Cloud -> com.samgoldsteinm.kestrellab.ui.CloudScreen()
                        Page.Drive -> DriveScreen()
                        Page.DriveGames -> com.samgoldsteinm.kestrellab.ui.DriveGamesScreen()
                        is Page.WifiSend -> WifiSendScreen(page.system, page.cloud)
                        Page.WhatsNew -> com.samgoldsteinm.kestrellab.ui.WhatsNewScreen()
                        Page.Labs -> com.samgoldsteinm.kestrellab.ui.LabsScreen()
                        Page.EmulatorCores -> com.samgoldsteinm.kestrellab.ui.EmulatorCoresScreen()
                        is Page.Report -> com.samgoldsteinm.kestrellab.ui.ReportScreen(page)
                        Page.CrashReports -> com.samgoldsteinm.kestrellab.ui.CrashReportsScreen()
                        is Page.CrashReport -> com.samgoldsteinm.kestrellab.ui.CrashReportScreen(page.id)
                        is Page.SaveExport -> com.samgoldsteinm.kestrellab.ui.SaveExportScreen(page.id)
                        is Page.Achievements -> com.samgoldsteinm.kestrellab.ui.AchievementsScreen(page.id)
                    }
                }
            }
            BackHandler(App.pages.isNotEmpty()) { App.back() }
            AnimatedVisibility(App.quickMenu, enter = fadeIn(com.samgoldsteinm.kestrellab.ui.moving(tween(140))), exit = fadeOut(com.samgoldsteinm.kestrellab.ui.moving(tween(140)))) { QuickMenu() }
            // Choosing a game's console, its details, a collection's name: over whichever screen asked.
            com.samgoldsteinm.kestrellab.ui.LibraryOverlays()
            // An encrypted 3DS game being decrypted before it starts.
            com.samgoldsteinm.kestrellab.ui.N3dsDecryptionCard()
            if (Reports.pending != null && App.playing == null)
                Ask("Kestrel Lab closed unexpectedly", (Reports.pending?.lineSequence()?.first()?.removeSuffix(":") ?: "It closed during a game last time.") + "\n\nA report helps find the cause. It opens filled in with the error and this device's details; " +
                    "you add what you were doing, choose whether the app's log (with the file names of the games it opened) goes too, and send it " +
                    "through the share sheet. You see it before it goes.", "Write a report",
                    Reports::dismiss, "Share the log" to { AppLog.share(KestrelApp.context) }, Reports::sendCrash)
        }
        App.reading?.let { game ->
            val manual = remember(game.id) { Manuals.of(game) }
            if (manual != null) ManualReader(game, manual) { App.reading = null } else LaunchedEffect(game.id) { App.reading = null }
        }
        if (PadClient.active) PadControllerScreen()
        Notices(Modifier.align(Alignment.BottomCenter))
        App.restartFor?.let { game ->
            val why = if (game.system != GameSystem.Xbox) "The ${game.system.label} emulator can't start another game until the app starts again."
                else "The Xbox emulator keeps the last game it played until the app starts again."
            Ask("Restart Kestrel Lab?", "$why Restart now, then open ${game.title}.",
                "Restart", { App.restartFor = null }) { restart() }
        }
    }
}

/** Themes, the layout and settings, one press away from anywhere in the library. */
@Composable
private fun QuickMenu() {
    val start = remember { FocusRequester() }
    BackHandler { App.quickMenu = false }
    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.5f)).clickable(null, null) { App.quickMenu = false }) {
        Column(Modifier.align(Alignment.TopEnd).windowInsetsPadding(barInsets()).padding(12.dp).widthIn(max = 380.dp)
            .glow(colours.violet.copy(alpha = 0.3f), 24.dp, 26.dp).glow(Color.Black.copy(alpha = 0.55f), 24.dp, 20.dp, 10.dp).clip(RoundedCornerShape(24.dp)).background(colours.substrate).glass(24.dp, lifted = false)
            .clickable(null, null) {}.semantics { paneTitle = "Quick menu" }.verticalScroll(rememberScrollState()).padding(18.dp), Arrangement.spacedBy(12.dp)) {
            Txt("Quick menu", 20f, weight = 800)
            StatusRow(large = true)
            com.samgoldsteinm.kestrellab.ui.SeatsBadge()
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
                Palette.entries.forEachIndexed { index, palette ->
                    val size = if (Prefs.palette == palette) 40.dp else 34.dp
                    Box(Modifier.weight(1f).then(if (index == 0) Modifier.focusRequester(start) else Modifier).tap(20.dp, label = "${palette.name} theme") { Prefs.palette = palette }, Alignment.Center) {
                        Box(Modifier.size(size).raised(20.dp, if (Prefs.palette == palette) 9.dp else 3.dp, palette.brand, palette.u))
                    }
                }
            }
            QuickControls()
            // The last game's replay, kept until the next game starts (Replay).
            if (com.samgoldsteinm.kestrellab.emulation.Replay.held && App.playing == null)
                com.samgoldsteinm.kestrellab.ui.LinkRow("Save the last 30 seconds", "Of ${com.samgoldsteinm.kestrellab.emulation.Replay.heldTitle}, to Movies › Kestrel Lab") {
                    Session.saveReplay()
                }
            SwitchRow("Console grid", "One full-screen grid, made for a controller.", App.grid) { App.useGrid(it) }
            SwitchRow("Hide game names", "", Prefs.hideNames) { Prefs.hideNames = it }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Pill("Home design") { App.quickMenu = false; App.open(Page.HomeDesign) }
                Pill("Settings") { App.quickMenu = false; App.open(Page.Settings) }
            }
        }
    }
    LaunchedEffect(Unit) { runCatching { start.requestFocus() } }
}

/** The app again, in a new process: the Xbox emulator can only start one game in each. */
private fun restart() {
    val context = KestrelApp.context
    val launch = context.packageManager.getLaunchIntentForPackage(context.packageName) ?: return
    context.startActivity(Intent.makeRestartActivityTask(launch.component))
    Runtime.getRuntime().exit(0)
}

/** What a scan is doing, and short sentences for the player. */
@Composable
private fun Notices(modifier: Modifier) {
    val text = Library.progress ?: App.notice
    if (Library.progress == null) LaunchedEffect(App.notice) {
        val shown = App.notice ?: return@LaunchedEffect
        delay(2500L + shown.length * 45L)
        if (App.notice == shown) App.notice = null
    }
    // TalkBack reads each notice as it comes, without moving from where the player is.
    if (text != null) Row(modifier.windowInsetsPadding(barInsets()).padding(20.dp).widthIn(max = 560.dp)
        .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }.clip(RoundedCornerShape(18.dp))
        .background(colours.substrate).glass(18.dp, lifted = false).padding(horizontal = 18.dp, vertical = 12.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        if (Library.progress != null) CircularProgressIndicator(Modifier.size(18.dp), color = colours.v, strokeWidth = 2.dp)
        Txt(text, 14f, weight = 600)
    }
}
