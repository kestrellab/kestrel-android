package com.samgoldsteinm.kestrellab.ui

import android.content.Context
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.SportsEsports
import androidx.compose.material.icons.rounded.TouchApp
import androidx.compose.material.icons.rounded.VideogameAsset
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.samgoldsteinm.kestrellab.App
import com.samgoldsteinm.kestrellab.BuildConfig
import com.samgoldsteinm.kestrellab.KestrelApp
import com.samgoldsteinm.kestrellab.Page
import com.samgoldsteinm.kestrellab.library.Library
import com.samgoldsteinm.kestrellab.library.Places

/**
 * The welcome tour: a few pages on first start, on what Kestrel Lab is, adding your own games and system files, playing
 * by controller or touch, where its files are, and playing online. Skippable at every page, and opened again from Help.
 */
object Welcome {
    private val store by lazy { KestrelApp.context.getSharedPreferences("settings", Context.MODE_PRIVATE) }
    private const val DONE = "onboarding.done"

    /** At start, once the library is loaded: opens the tour on a first start. Someone with games already has seen enough. Not in the self-test build. */
    fun atStart(): Boolean {
        if (store.getBoolean(DONE, false)) return false
        val returning = Library.games.isNotEmpty() || Library.data.folders.isNotEmpty()
        if (returning || BuildConfig.BUILD_TYPE == "debug") { done(); return false }
        App.open(Page.Welcome)
        return true
    }

    fun done() { store.edit().putBoolean(DONE, true).apply() }
}

private class TourPage(val icon: ImageVector, val title: String, val text: String)

@Composable
fun WelcomeScreen() {
    val context = LocalContext.current
    val pages = remember {
        listOf(
            TourPage(Icons.Rounded.VideogameAsset, "Welcome to Kestrel Lab",
                "Play the games you own from more than fifty consoles, on this phone or tablet. Free, with no ads and nothing to buy, and its source open for anyone to read."),
            TourPage(Icons.Rounded.FolderOpen, "Your games, your copies",
                "Kestrel Lab comes with no games. Add your own: single files, zips, 7z and other archives, or a whole folder that is looked through as you add to it. " +
                    "Before anything goes in, you see what was found and for which console, and what was left out and why."),
            TourPage(Icons.Rounded.Memory, "Most consoles need nothing else",
                "A few need a file from the console itself, such as its BIOS, firmware or keys. If you have yours, add it in Settings, System files, or with your games: " +
                    "it is recognised and kept for its console. Kestrel Lab never includes or fetches any of them."),
            TourPage(Icons.Rounded.SportsEsports, "Play your way",
                "Connect a controller by Bluetooth or USB and it drives the menus too. Without one, the touch buttons appear over the game, upright or sideways, " +
                    "and their look can be changed. In a game, the menu button or the controller's Start brings up the pause menu."),
            TourPage(Icons.Rounded.TouchApp, "Where your files are",
                "Kestrel Lab keeps its folders where a file manager can see them: ${Places.shown("Internal storage", context.packageName)}. " +
                    "Games, System, Texture Packs, Manuals and Save Backups are there, for you to look in, copy, or fill by hand. Settings, Storage says more, and can use an SD card."),
            TourPage(Icons.Rounded.Groups, "Play together",
                "Play with a friend over the internet: one opens a room and shares its code, the other joins with the same game. " +
                    "Open Online play from a game's page. Your saves can also go between your devices, in Settings."),
        )
    }
    var at by remember { mutableIntStateOf(0) }
    val last = at == pages.lastIndex
    val first = remember { FocusRequester() }
    val still = remember { Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f }
    fun finish() { Welcome.done(); App.pages.removeAll { it == Page.Welcome } }
    fun go(to: Int) { at = to.coerceIn(0, pages.lastIndex) }
    BackHandler { if (at > 0) go(at - 1) else finish() }
    PadKeys { key -> when (key) { PadKey.Left -> { go(at - 1); true }; PadKey.Right -> { go(at + 1); true }; else -> false } }

    Aurora()
    BoxWithConstraints(Modifier.fillMaxSize().windowInsetsPadding(barInsets()).pointerInput(Unit) {
        var travel = 0f
        detectHorizontalDragGestures(onDragStart = { travel = 0f }, onDragEnd = {
            if (travel < -120f) go(at + 1) else if (travel > 120f) go(at - 1)
        }) { _, amount -> travel += amount }
    }) {
        val sideways = maxWidth > maxHeight && maxHeight < 560.dp
        val short = maxHeight < 640.dp
        Column(Modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Row(Modifier.widthIn(max = 760.dp).fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                Dots(pages.size, at)
                if (!last) Pill("Skip") { finish() }
            }
            AnimatedContent(at, Modifier.weight(1f).fillMaxWidth(), transitionSpec = {
                val way = if (targetState > initialState) 1 else -1
                if (still) fadeIn(tween(0)) togetherWith fadeOut(tween(0))
                else (slideInHorizontally(tween(260)) { it / 5 * way } + fadeIn(tween(260))) togetherWith (slideOutHorizontally(tween(200)) { -it / 5 * way } + fadeOut(tween(200)))
            }, label = "tour") { shown ->
                val page = pages[shown]
                Box(Modifier.fillMaxSize(), Alignment.Center) {
                    if (sideways) Row(Modifier.widthIn(max = 760.dp), Arrangement.spacedBy(28.dp), Alignment.CenterVertically) {
                        Badge(page.icon, 120)
                        Words(page, Modifier.weight(1f))
                    } else Column(Modifier.widthIn(max = 560.dp), Arrangement.spacedBy(24.dp), Alignment.CenterHorizontally) {
                        Badge(page.icon, if (short) 110 else 150)
                        Words(page, Modifier)
                    }
                }
            }
            Row(Modifier.widthIn(max = 560.dp).fillMaxWidth(), Arrangement.spacedBy(12.dp)) {
                if (last) {
                    QuietButton("Start playing", Modifier.weight(1f)) { finish() }
                    // The picker is opened by Add files, which stays on screen to hear what was chosen.
                    BrandButton("Add games", Modifier.weight(1f).focusRequester(first)) {
                        finish()
                        com.samgoldsteinm.kestrellab.library.AddFiles.pickOnOpen = true
                        App.open(Page.AddFiles)
                    }
                } else {
                    if (at > 0) QuietButton("Back", Modifier.weight(1f)) { go(at - 1) }
                    BrandButton("Continue", Modifier.weight(1f).focusRequester(first)) { go(at + 1) }
                }
            }
        }
    }
    // The main button has the controller's focus on each page, so A goes on.
    LaunchedEffect(at) { runCatching { first.requestFocus() } }
}

@Composable
private fun Words(page: TourPage, modifier: Modifier) {
    Column(modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(12.dp)) {
        Txt(page.title, 28f, weight = 900)
        Txt(page.text, 16f, weight = 500, colour = Wafer.copy(alpha = 0.82f))
    }
}

@Composable
private fun Badge(icon: ImageVector, size: Int) {
    Box(Modifier.size(size.dp).glow(colours.violet.copy(alpha = 0.45f), (size / 2).dp, 30.dp).clip(CircleShape).raised((size / 2).dp, 18.dp), Alignment.Center) {
        Icon(icon, null, Modifier.size((size * 0.46f).dp), Color.White)
    }
}

@Composable
private fun Dots(count: Int, at: Int) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        repeat(count) { index ->
            Box(Modifier.height(8.dp).width(if (index == at) 22.dp else 8.dp).background(if (index == at) colours.v else Color.White.copy(alpha = 0.3f), RoundedCornerShape(4.dp)))
        }
        Spacer(Modifier.width(4.dp))
    }
}
