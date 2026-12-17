package com.samgoldsteinm.kestrellab.ui

import androidx.compose.material.icons.outlined.Groups
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.material.icons.rounded.AdsClick
import androidx.compose.material.icons.rounded.CenterFocusStrong
import androidx.compose.ui.geometry.Offset
import android.app.Activity
import android.graphics.Rect
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.MenuBook
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.FastForward
import androidx.compose.material.icons.rounded.FastRewind
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.Timeline
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.EmojiEvents
import androidx.compose.material.icons.rounded.SportsEsports
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Upload
import androidx.compose.material.icons.rounded.BrightnessMedium
import androidx.compose.material.icons.rounded.PhotoCamera
import androidx.compose.material.icons.rounded.ScreenRotation
import androidx.compose.material.icons.rounded.TouchApp
import androidx.compose.material.icons.rounded.Smartphone
import androidx.compose.material.icons.rounded.OpenInFull
import androidx.compose.foundation.layout.statusBars
import androidx.compose.ui.platform.LocalWindowInfo
import com.samgoldsteinm.kestrellab.emulation.LynxRotation
import com.samgoldsteinm.kestrellab.emulation.VitaTouch
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.samgoldsteinm.kestrellab.App
import com.samgoldsteinm.kestrellab.Prefs
import com.samgoldsteinm.kestrellab.R
import com.samgoldsteinm.kestrellab.emulation.Pads
import com.samgoldsteinm.kestrellab.emulation.DeltaSkins
import com.samgoldsteinm.kestrellab.emulation.SkinScreens
import com.samgoldsteinm.kestrellab.emulation.GameSettings
import com.samgoldsteinm.kestrellab.emulation.Mappings
import com.samgoldsteinm.kestrellab.emulation.PadSource
import com.samgoldsteinm.kestrellab.emulation.SaveState
import com.samgoldsteinm.kestrellab.emulation.Session
import com.samgoldsteinm.kestrellab.library.Art
import com.samgoldsteinm.kestrellab.library.Game
import com.samgoldsteinm.kestrellab.library.GameSystem
import com.samgoldsteinm.kestrellab.library.Manuals
import com.samgoldsteinm.kestrellab.library.ArcadeSets
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** The game, full screen, with the touch buttons when no controller is connected. */
@Composable
fun Player(game: Game) {
    val activity = LocalContext.current as Activity
    DisposableEffect(Unit) {
        val window = activity.window
        val bars = WindowCompat.getInsetsController(window, window.decorView)
        bars.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        bars.hide(WindowInsetsCompat.Type.systemBars())
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose {
            bars.show(WindowInsetsCompat.Type.systemBars())
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }
    // A dialog or the pull-down shade brings Android's bars back: hidden again whenever the game has the screen again.
    val focused = LocalWindowInfo.current.isWindowFocused
    LaunchedEffect(focused, Session.paused, Session.stage) {
        if (focused) WindowCompat.getInsetsController(activity.window, activity.window.decorView).hide(WindowInsetsCompat.Type.systemBars())
    }
    BackHandler { if (Session.stage == Session.Stage.Playing && !Session.paused) Session.pause() else if (Session.paused) Session.resume() else Session.leave() }

    BoxWithConstraints(Modifier.fillMaxSize().background(Color.Black)) {
        val density = LocalDensity.current
        val direction = LocalLayoutDirection.current
        val size = IntSize(constraints.maxWidth, constraints.maxHeight)
        val cutout = WindowInsets.displayCutout
        val left = cutout.getLeft(density, direction)
        val right = cutout.getRight(density, direction)
        val top = cutout.getTop(density)
        val upright = size.height > size.width
        // No touch buttons on a TV, nor while a remote or a keyboard plays (until the screen is touched again).
        val touch = (!Pads.connected && Pads.touchScreen && !App.controller) || Pads.touchFirst
        // A TV or monitor shows the game; this device keeps only the buttons.
        val tv = TvScreen.display?.takeIf { TvScreen.suits(game.system) }
        // The console's own housing around the picture, unless the player chose the glass buttons.
        val shape = GameSettings[game].shape.ratio
        val look = lookFor(game.system)
        // An imported skin (DeltaSkinPad.kt), the game's own or its console's, when it has a layout for this orientation.
        val deltaSkin = if (touch && tv == null) DeltaSkins.active(game, TouchControls.fullView(game.system)) else null
        val delta = remember(deltaSkin, size) { DeltaPlaced.of(deltaSkin, size.width, size.height) }
        // Full view: the picture as large as it fits, the console's buttons over it (FullView.kt).
        // The editor stays open when a controller is used in it: the overlay is laid out for it even while touch is hidden.
        val full = (touch || (TouchControls.editing && Session.paused)) && tv == null && TouchControls.offered(game.system) && TouchControls.fullView(game.system) && delta == null
        // Where Android's own bars still are while they show (they are hidden while playing), so nothing goes under them.
        val statusTop = WindowInsets.statusBars.getTop(density)
        val skin = remember(game.system, size, left, right, top, touch, tv == null, look, shape, Session.wii, full, Session.core, delta, ArcadeSets.playingButtons) {
            if (touch && tv == null && !full && delta == null) skinPlacement(game.system, look, androidx.compose.ui.geometry.Size(size.width.toFloat(), size.height.toFloat()),
                left.toFloat(), right.toFloat(), if (upright) top.toFloat() else 0f, shape.takeIf { it > 0f }, Session.wii) else null
        }
        val skinArt by produceState<SkinArt?>(null, skin) {
            value = null
            value = skin?.let { withContext(Dispatchers.Default) { runCatching { renderSkin(it) }.getOrNull() } }
        }
        val strip = touch && tv == null && Prefs.shortcutsShown
        val safe = WindowInsets.safeDrawing
        val room = if (!full) null else FullViewRoom(game.system, Session.wii, size.width.toFloat(), size.height.toFloat(), safe.getLeft(density, direction).toFloat(),
            safe.getTop(density).toFloat(), safe.getRight(density, direction).toFloat(), safe.getBottom(density).toFloat(), density.density, Prefs.padSize,
            if (strip) usableShortcuts(game) else emptyList())
        // The game's own layout if it has one, otherwise its console's (TouchEditor.kt).
        val overlayLayout = if (room != null) TouchControls.layout(game) else null
        val plan = remember(room, overlayLayout, Session.core) { room?.plan(overlayLayout ?: OverlayLayout()) }
        val overlayArt = rememberOverlayArt(plan, game.system, Session.wii)
        val editing = TouchControls.editing && Session.paused && room != null
        // Upright, the picture takes the top and the buttons the rest. Sideways it has the whole height.
        val picture = if (delta != null) delta.picture else if (skin != null) skin.picture else if (plan != null) plan.picture else if (upright && touch) Rect(left, top, size.width - right, top +
            // Two screens, one above the other, get more of the height.
            if (game.system.twoScreens) minOf((size.height - top) * 3 / 5, if (game.system == GameSystem.N3ds) size.width * 6 / 5 else size.width * 3 / 2) else minOf((size.height - top) * 11 / 20, size.width * 9 / 10))
        else Rect(left, if (upright) top else 0, size.width - right, size.height)
        SideEffect {
            SkinScreens.set(if (tv == null) delta?.pieces else null)
            if (tv == null) Session.area(picture, touch)
        }

        if (tv != null) {
            TvPicture(tv)
            Txt("Playing on ${tv.name}", 14f, weight = 600, colour = Color.White.copy(alpha = 0.5f), lines = 1,
                modifier = Modifier.align(Alignment.Center))
        } else AndroidView({ context ->
            SurfaceView(context).apply {
                holder.addCallback(object : SurfaceHolder.Callback {
                    override fun surfaceCreated(holder: SurfaceHolder) = Session.surface(holder.surface)
                    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) = Session.applyArea()
                    override fun surfaceDestroyed(holder: SurfaceHolder) = Session.drop(holder.surface)
                })
            }
        // What TalkBack says of the picture: the game that is playing, and how to reach its menu.
        }, Modifier.fillMaxSize().semantics { contentDescription = "${game.title}, ${game.system.label}, playing. The menu button pauses it." })

        // The shortcuts strip (ui/Shortcuts.kt): upright under the picture, where the glass buttons make room for it or a
        // housing has room under its screen; sideways with the glass buttons, beside the menu button at the top.
        val stripRoom = with(density) { 52.dp.toPx() }
        val skinBand = skin?.takeIf { strip && upright && !it.layout.wide }?.let { placed ->
            val deckTop = placed.y(placed.layout.deck.top)
            (deckTop - picture.bottom).takeIf { it >= with(density) { 30.dp.toPx() } }?.let { picture.bottom.toFloat() to it }
        }
        if (Session.stage == Session.Stage.Playing) {
            val bottom = size.height - with(density) { 12.dp.roundToPx() }
            if (touch && delta != null) DeltaSkinPad(delta, game)
            else if (touch && !editing) {
                val layout = remember(game.system, Session.wii, size, left, right, picture, Prefs.padSize, tv, skin, strip, plan, Session.core, ArcadeSets.playingButtons) {
                    plan?.touch ?: skin?.touchLayout() ?: touchLayout(game.system, size, left.toFloat(), right.toFloat(),
                        if (upright && tv == null) picture.bottom.toFloat() + if (strip) stripRoom else 0f else 0f, bottom.toFloat(),
                        density.density, Prefs.padSize, Session.wii)
                }
                TouchPad(layout, if (skin != null) skinArt else null, plan, overlayArt, if (plan != null) TouchControls.opacity(game.system) else Prefs.padOpacity)
            } else if (game.system.twoScreens) {
                TouchPad(null)
            }
            val menu = skin?.menu
            if (touch && plan != null) {
                val opacity = TouchControls.opacity(game.system)
                // The overlay's MENU and the Wii U's swap key, where they are drawn.
                with(density) {
                    plan.menu?.let { m -> Box(Modifier.offset(x = m.left.toDp() - 6.dp, y = m.top.toDp() - 6.dp).size(m.width.toDp() + 12.dp, m.height.toDp() + 12.dp)
                        .clickable(null, null, onClickLabel = "Pause") { Session.pause() }.semantics { contentDescription = "Menu" }) }
                    plan.swap?.let { m -> Box(Modifier.offset(x = m.left.toDp() - 4.dp, y = m.top.toDp() - 4.dp).size(m.width.toDp() + 8.dp, m.height.toDp() + 8.dp)
                        .clickable(null, null) { Session.swapScreens() }.semantics { contentDescription = "Swap screens" }) }
                }
                // The shortcuts float over the picture, beside L and R sideways and above the controls upright.
                if (!Session.paused) {
                    val slots = com.samgoldsteinm.kestrellab.emulation.Shortcut.read(Prefs.shortcutSlots)
                    val tint = if (TouchControls.look(game.system) == OverlayLook.Tinted) Color(TouchControls.tint(game.system)) else null
                    for (quick in plan.quick) OverlayShortcut(game, quick, slots[quick.slot], quick.alpha ?: opacity, tint)
                }
            } else if (touch && delta != null) {
                // A skin without a menu button of its own: a faint one in the top corner (the back gesture opens it too).
                if (!delta.layout.hasMenu) Box(with(density) { Modifier.offset(x = left.toDp() + 14.dp, y = 12.dp + maxOf(top, statusTop).toDp()) }
                    .fading { alpha = 0.6f }.size(40.dp).tap(20.dp, reachable = false) { Session.pause() }.glass(20.dp, 0.3f), Alignment.Center) {
                    Icon(Icons.Rounded.Menu, "Menu", Modifier.size(20.dp), Color.White)
                }
            } else if (touch && skin != null && menu != null) {
                // The skin's own MENU key.
                with(density) {
                    Box(Modifier.offset(x = menu.left.toDp() - 6.dp, y = menu.top.toDp() - 6.dp).size(menu.width.toDp() + 12.dp, menu.height.toDp() + 12.dp)
                        .clickable(null, null, onClickLabel = "Pause") { Session.pause() }.semantics { contentDescription = "Menu" })
                }
                // The Wii U's swap key: the GamePad's screen in place of the TV's, or back.
                skin.swap?.let { swap ->
                    with(density) {
                        Box(Modifier.offset(x = swap.left.toDp() - 4.dp, y = swap.top.toDp() - 4.dp).size(swap.width.toDp() + 8.dp, swap.height.toDp() + 8.dp)
                            .clickable(null, null) { Session.swapScreens() }.semantics { contentDescription = "Swap screens" })
                    }
                }
            } else if (touch) {
                // The menu, out of the thumbs' way: in the top corner sideways, under the picture upright.
                val at = if (upright) with(density) { Modifier.align(Alignment.TopCenter).offset(y = picture.bottom.toDp() + 8.dp) }
                else with(density) { Modifier.offset(x = left.toDp() + 14.dp, y = 12.dp + statusTop.toDp()) }
                val menuButton = @Composable { modifier: Modifier ->
                    Box(modifier.fading { alpha = Prefs.padOpacity }.size(40.dp).tap(20.dp, reachable = false) { Session.pause() }.glass(20.dp, 0.3f),
                        Alignment.Center) { Icon(Icons.Rounded.Menu, "Menu", Modifier.size(20.dp), Color.White) }
                }
                if (strip && !Session.paused) {
                    if (upright) ShortcutStrip(game, 40.dp, at) { menuButton(Modifier) }
                    else {
                        menuButton(at)
                        ShortcutStrip(game, 40.dp, with(density) { Modifier.offset(x = left.toDp() + 66.dp, y = 12.dp + statusTop.toDp()) })
                    }
                } else menuButton(at)
            }
            // Under a housing's screen, where there is room for it.
            if (skinBand != null && !Session.paused) with(density) {
                val button = (skinBand.second.toDp() - 6.dp).coerceAtMost(36.dp)
                ShortcutStrip(game, button, Modifier.align(Alignment.TopCenter).offset(y = skinBand.first.toDp() + (skinBand.second.toDp() - button) / 2))
            }
        }
        if (game.system.computer && Session.stage == Session.Stage.Playing && !Session.paused) {
            // A home computer's keyboard: the button at the top, the keys along the bottom, over the touch buttons.
            Box(with(density) { Modifier.align(Alignment.TopEnd).offset(x = -right.toDp() - 14.dp - if (!touch && Session.canRewind) 52.dp else 0.dp,
                y = 12.dp + if (upright) top.toDp() else 0.dp) }
                .fading { alpha = Prefs.padOpacity * if (ComputerKeyboard.open) 1f else 0.6f }.size(40.dp)
                .tap(20.dp, reachable = false) { ComputerKeyboard.toggle() }.glass(20.dp, 0.3f), Alignment.Center) {
                Icon(Icons.Rounded.Keyboard, "Keyboard", Modifier.size(20.dp), Color.White)
            }
            if (ComputerKeyboard.open) with(density) {
                ComputerKeyboardView(game.system, Modifier.align(Alignment.BottomCenter).padding(start = left.toDp() + 8.dp, end = right.toDp() + 8.dp, bottom = 8.dp)
                    .widthIn(max = 760.dp).fillMaxWidth())
            }
        }
        if (!touch && Session.canRewind && !Session.paused) {
            // A controller hides the touch buttons; this one stays in reach.
            Box(with(density) { Modifier.align(Alignment.TopEnd).offset(x = -right.toDp() - 14.dp, y = 12.dp + if (upright) top.toDp() else 0.dp) }
                .fading { alpha = Prefs.padOpacity * 0.6f }.size(40.dp).tap(20.dp, reachable = false) { Session.openRewind() }.glass(20.dp, 0.3f), Alignment.Center) {
                Icon(Icons.Rounded.FastRewind, "Rewind", Modifier.size(20.dp), Color.White)
            }
        }
        if (Session.stage == Session.Stage.Playing && !Session.paused) {
            // Beside the menu button where there is one, faint enough to forget.
            val at = with(density) {
                if (upright) Modifier.offset(x = left.toDp() + 14.dp, y = maxOf(top, statusTop).toDp() + 8.dp)
                else if (plan != null) Modifier.offset(x = left.toDp() + 16.dp, y = 6.dp + statusTop.toDp())
                else Modifier.offset(x = left.toDp() + if (strip && skin == null) 78.dp + shortcutStripWidth(40.dp) else if (touch) 66.dp else 16.dp, y = 14.dp + statusTop.toDp())
            }
            Readout(at)
        }
        val inLobby = Session.online != null && lobbyShowing(com.samgoldsteinm.kestrellab.emulation.OnlinePlay.status)
        if ((Session.online != null || com.samgoldsteinm.kestrellab.emulation.LinkCable.status != null) && Session.stage == Session.Stage.Playing && !Session.paused && !inLobby)
            RoomBadge(Modifier.align(Alignment.TopCenter).offset(y = with(density) { maxOf(top, statusTop).toDp() } + 10.dp))
        // Achievement challenges under way, and the offer to drop a screen effect the game can't keep up with.
        if (Session.stage == Session.Stage.Playing && !Session.paused) InGameNotes(game, Modifier.align(Alignment.TopCenter).offset(y = with(density) { top.toDp() } + 10.dp))
        // The room's lobby, over the waiting game, until the host's Start (docs/online-cores.md, section 7).
        if (inLobby && Session.stage == Session.Stage.Playing && !Session.paused) com.samgoldsteinm.kestrellab.emulation.OnlinePlay.status?.let { RoomLobby(it) }
        AnimatedVisibility(Session.stage == Session.Stage.Loading, enter = fadeIn(tween(0)), exit = fadeOut(moving(tween(220)))) { Loading(game) }
        if (Session.stage == Session.Stage.Failed) GameProblem(game)
        // A game that stops making pictures: the watchdog's question, over everything but the menus.
        GameWatch(game)
        AnimatedVisibility(Session.rewinding && Session.stage == Session.Stage.Playing, enter = fadeIn(moving(tween(160))), exit = fadeOut(moving(tween(160)))) { RewindView(game) }
        AnimatedVisibility(Session.timeline && Session.stage == Session.Stage.Playing, enter = fadeIn(moving(tween(160))), exit = fadeOut(moving(tween(160)))) { RewindTimeline(game) }
        if (Session.liningUp != null && Session.stage == Session.Stage.Playing && !Session.paused) LiningUp()
        if (Session.paused && Session.stage == Session.Stage.Playing && com.samgoldsteinm.kestrellab.emulation.PictureAdjust.editing != null) PictureAdjustOverlay()
        // The touch-control editor, over the paused game.
        if (editing && Session.stage == Session.Stage.Playing && room != null) TouchEditor(game, room)
        AnimatedVisibility(Session.paused && !Session.rewinding && !Session.timeline && Session.stage == Session.Stage.Playing && !editing &&
            com.samgoldsteinm.kestrellab.emulation.PictureAdjust.editing == null, enter = fadeIn(moving(tween(120))), exit = fadeOut(moving(tween(120)))) {
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.5f)).clickable(null, null) { Session.resume() }, Alignment.Center) {
                PauseCard(game)
            }
        }
    }
}

/**
 * Lining up the Wii's pointer: the game runs with its pointer put in one place, then another, and the player taps where it
 * shows each time. Taps reach nothing else meanwhile.
 */
@Composable
private fun LiningUp() {
    val step = Session.liningUp ?: return
    BackHandler { Session.stopLiningUp() }
    Box(Modifier.fillMaxSize().pointerInput(step) {
        detectTapGestures { Session.linedUp(it.x, it.y) }
    }) {
        Column(Modifier.align(Alignment.TopCenter).windowInsetsPadding(WindowInsets.safeDrawing).padding(top = 12.dp, start = 16.dp, end = 16.dp)
            .glass(16.dp, 0.55f).padding(horizontal = 16.dp, vertical = 12.dp),
            Arrangement.spacedBy(8.dp), Alignment.CenterHorizontally) {
            Txt("Tap where the pointer is · ${step + 1} of 2", 15f, weight = 700, lines = 2)
            Txt("The game's own pointer, wherever it shows. Tap carefully: this sets where your taps land in this game.", 12f, weight = 500,
                colour = Wafer.copy(alpha = 0.7f), lines = 3)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Txt("Cancel", 13f, weight = 600, modifier = Modifier.tap(10.dp) { Session.stopLiningUp() }.padding(horizontal = 12.dp, vertical = 8.dp))
                Txt("Back to the usual", 13f, weight = 600, modifier = Modifier.tap(10.dp) { Session.stopLiningUp(usual = true) }.padding(horizontal = 12.dp, vertical = 8.dp))
            }
        }
    }
}

/** The time, the frame rate and the speed, whichever the player wants to see. */
@Composable
private fun Readout(modifier: Modifier) {
    Row(modifier, Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
        if (Prefs.showClock) {
            val context = LocalContext.current
            val time by produceState("") {
                while (true) {
                    value = android.text.format.DateFormat.getTimeFormat(context).format(java.util.Date())
                    delay(5000)
                }
            }
            Txt(time, 12f, weight = 600, colour = Color.White.copy(alpha = 0.4f), lines = 1)
        }
        if (Prefs.showRate && Session.rate > 0) Badge("${Math.round(Session.rate)} fps")
        if (Session.speed != 1f) Badge("${Session.speed.toInt()}×")
    }
}

@Composable
private fun Badge(text: String) =
    Box(Modifier.background(Color.Black.copy(alpha = 0.5f), RoundedCornerShape(12.dp)).padding(horizontal = 9.dp, vertical = 4.dp)) { Txt(text, 12f, lines = 1) }

/** The kestrel over the game's own colours while the game opens. */
@Composable
private fun Loading(game: Game) {
    val field = Art.field(game)
    val ground = colours.graphite
    val breath by rememberInfiniteTransition(label = "loading").animateFloat(0.94f, 1.04f, infiniteRepeatable(tween(700), RepeatMode.Reverse), "breath")
    // TalkBack says the game is opening, once, as the screen comes.
    Box(Modifier.fillMaxSize().semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite; contentDescription = "Opening ${game.title}" }, Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            drawRect(ground)
            field?.let { drawPicture(it, fill = true, alpha = 0.5f) }
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(18.dp)) {
            Image(painterResource(R.drawable.kestrel_mark), null, Modifier.size(96.dp).graphicsLayer { if (!Motion.still) { scaleX = breath; scaleY = breath } })
            Txt(game.title, 18f, weight = 800, lines = 2)
        }
    }
}

// ---- The pause card --------------------------------------------------------------------------------------------------

/** Light on the card's edge, brightest at the top left. */
private val cardRim = Brush.linearGradient(0f to Color.White.copy(alpha = 0.50f), 0.4f to Color.White.copy(alpha = 0.14f), 1f to Color.White.copy(alpha = 0.24f))

private enum class Panel { Actions, Saves, Settings, Buttons, Achievements, Cheats, Touch }

/** What the pause menu asks before it does it. */
private enum class Question { Restart, Exit }

/** The pause menu's short word for each turn of the Lynx's picture. */
private val LynxRotation.short get() = when (this) {
    LynxRotation.Automatic -> "auto"; LynxRotation.Off -> "off"; LynxRotation.Clockwise -> "right"; LynxRotation.UpsideDown -> "180°"; LynxRotation.Anticlockwise -> "left"
}

@Composable
private fun PauseCard(game: Game) {
    val p = colours
    val start = remember { FocusRequester() }
    var panel by remember { mutableStateOf(Panel.Actions) }
    // Touch controls asked for from elsewhere (the self-test): its sheet, at once.
    LaunchedEffect(TouchControls.sheet) { if (TouchControls.sheet) { panel = Panel.Touch; TouchControls.sheet = false } }
    val saves = rememberSaves(game)
    var asking by remember { mutableStateOf<Question?>(null) }
    BackHandler(panel != Panel.Actions) { panel = Panel.Actions }
    // The shoulder buttons dim and brighten the screen, as on the iPhone.
    PadKeys { key ->
        when (key) {
            PadKey.Left -> { SystemControls.nudgeBrightness(-1f / 16); true }
            PadKey.Right -> { SystemControls.nudgeBrightness(1f / 16); true }
            else -> false
        }
    }
    when (asking) {
        Question.Restart -> return Check(Icons.Rounded.Refresh, "Restart this game?", "Progress since your last save will be lost.", "Restart", { asking = null }) {
            asking = null
            Session.restart()
        }
        Question.Exit -> return Check(Icons.Rounded.Close, "Exit game?", if (Session.online == null && Prefs.resumeGames && game.system.states)
            "${game.title} closes. Next time it goes on from here." else "${game.title} closes. Progress since your last save will be lost.", "Exit", { asking = null }) {
            asking = null
            Session.leave()
        }
        null -> {}
    }

    // Large text (Android's font size at 130% or more): one column, as on the iPhone, so nothing is squeezed beside the game.
    val large = LocalDensity.current.fontScale >= 1.3f
    BoxWithConstraints(Modifier.windowInsetsPadding(WindowInsets.displayCutout).padding(14.dp).semantics { paneTitle = "Paused" }) {
        val wide = maxWidth >= 585.dp && !large
        val shape = RoundedCornerShape(24.dp)
        val card = Modifier.widthIn(max = 724.dp).heightIn(max = if (wide) 420.dp else 640.dp).clickable(null, null) {}
            .glow(p.violet.copy(alpha = 0.35f), 24.dp, 30.dp).glow(Color.Black.copy(alpha = 0.6f), 24.dp, 18.dp, 10.dp).clip(shape).background(p.graphite)
            .background(Brush.linearGradient(listOf(p.violet.copy(alpha = 0.18f), p.substrate, p.u.copy(alpha = 0.09f))))
            // The glow of the theme at its top, and light along its edge.
            .background(Brush.radialGradient(listOf(p.u.copy(alpha = 0.26f), Color.Transparent), Offset(200f, 0f), 900f))
            .border(1.dp, cardRim, shape).padding(16.dp)

        @Composable
        fun aboutGame(modifier: Modifier) = Column(modifier, Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                GameArt(game, Modifier.size(50.dp, 66.dp).glow(Color.Black.copy(alpha = 0.5f), 9.dp, 6.dp, 4.dp).clip(RoundedCornerShape(9.dp))
                    .border(1.dp, cardRim, RoundedCornerShape(9.dp)), star = false)
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Txt(game.system.label, 12f, colour = p.v, lines = 1)
                    Txt(game.title, 19f, weight = 800, lines = 3)
                }
            }
            Row(Modifier.fillMaxWidth().focusRequester(start).tap(14.dp, lift = 1.02f) { Session.resume() }.raised(14.dp, 10.dp).height(50.dp),
                Arrangement.spacedBy(7.dp, Alignment.CenterHorizontally), Alignment.CenterVertically) {
                Icon(Icons.Rounded.PlayArrow, null, Modifier.size(20.dp), Color.White)
                Txt("Resume", 16f, lines = 1)
            }
            Column(Modifier.fillMaxWidth().glass(14.dp, 0.1f, lifted = false).padding(horizontal = 12.dp, vertical = 6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(Icons.AutoMirrored.Rounded.VolumeUp, null, Modifier.size(16.dp), p.v)
                    Txt("Game sound", 12f, lines = 1)
                    Spacer(Modifier.weight(1f))
                    Txt("${(Prefs.volume * 100).toInt()}%", 11f, colour = Wafer.copy(alpha = 0.6f))
                }
                KestrelSlider(Prefs.volume, label = "Game sound") { Session.changeVolume(it) }
            }
            LevelRow(Icons.Rounded.BrightnessMedium, "Brightness", SystemControls.shownBrightness()) { SystemControls.brightness = it.coerceAtLeast(0.02f) }
            if (Session.online == null) SeatsBadge()
        }

        @Composable
        fun actions(modifier: Modifier) = Column(modifier, Arrangement.spacedBy(6.dp)) {
            when (panel) {
                Panel.Actions -> {
                    Txt("Game controls", 14f, weight = 600, colour = Wafer.copy(alpha = 0.6f))
                    val room = Session.online != null
                    // Online through a community server: loading saves and fast-forward are off, as in a room.
                    val locked = room || Session.community
                    if (room || com.samgoldsteinm.kestrellab.emulation.LinkCable.status != null) RoomPanel()
                    val newest = saves.firstOrNull { !it.automatic }
                    ActionRow {
                        Action(Icons.Rounded.Download, "Save state", Modifier.weight(1f), enabled = game.system.states && !room) { Session.save() }
                        Action(Icons.Rounded.Upload, "Load state", Modifier.weight(1f), enabled = newest != null && !locked) { newest?.let(Session::load) }
                        Action(Icons.Rounded.History, "Saves", Modifier.weight(1f), enabled = saves.isNotEmpty() && !locked) { panel = Panel.Saves }
                    }
                    ActionRow {
                        val speeds = listOf(1f, 2f, 3f, 4f)
                        Action(Icons.Rounded.FastForward, "Speed", Modifier.weight(1f), value = "${Session.speed.toInt()}×", lit = Session.speed != 1f, enabled = !locked) {
                            Session.changeSpeed(speeds[(speeds.indexOf(Session.speed) + 1) % speeds.size])
                        }
                        Action(Icons.Rounded.Tune, "Game settings", Modifier.weight(1f)) { panel = Panel.Settings }
                        if (Pads.connected)
                            Action(Icons.Rounded.SportsEsports, "Buttons", Modifier.weight(1f)) { panel = Panel.Buttons }
                        if (com.samgoldsteinm.kestrellab.emulation.Achievements.game != null)
                            Action(Icons.Rounded.EmojiEvents, "Achievements", Modifier.weight(1f)) { panel = Panel.Achievements }
                        Action(Icons.Rounded.Refresh, "Restart", Modifier.weight(1f), enabled = !room) { asking = Question.Restart }
                    }
                    ActionRow {
                        Action(Icons.Rounded.PhotoCamera, "Screenshot", Modifier.weight(1f)) { Session.screenshot() }
                        // Keep a 30-second replay (Settings › Playing): the last half minute as a video.
                        if (com.samgoldsteinm.kestrellab.emulation.Replay.held && !room)
                            Action(Icons.Rounded.Videocam, "Save last 30 seconds", Modifier.weight(1f)) { Session.saveReplay() }
                        // Local players only: in a room each device is its own player.
                        if (!room && Pads.seats().size > 1) Action(Icons.Rounded.SwapHoriz, "Pass Player 1", Modifier.weight(1f)) {
                            Pads.passPlayerOne()?.let { App.notice = "Player 1: $it" }
                        }
                        if (cheatsOffered(game.system)) Action(CheatsIcon, "Cheats", Modifier.weight(1f)) { panel = Panel.Cheats }
                        if (game.system == GameSystem.Lynx) {
                            val turn = GameSettings[game].lynxRotation
                            Action(Icons.Rounded.ScreenRotation, "Rotate", Modifier.weight(1f), value = turn.short, lit = turn != LynxRotation.Automatic) {
                                val next = turn.next()
                                GameSettings.change(game) { copy(lynxRotation = next) }
                                App.notice = "Screen rotation: ${next.label}"
                            }
                        }
                        // The 3DS's motion: from Player 1's controller when it has sensors, else this device; or off, lying still.
                        if (game.system == GameSystem.N3ds) {
                            val motion = com.samgoldsteinm.kestrellab.emulation.Motion
                            Action(Icons.Rounded.ScreenRotation, "Motion", Modifier.weight(1f), value = motion.describe(), lit = motion.enabled) {
                                motion.enabled = !motion.enabled
                                App.notice = if (!motion.enabled) "Motion off: the 3DS lies still." else if (motion.describe() == "Controller")
                                    "Motion on: tilt and turn your controller to move the 3DS." else "Motion on: tilt and turn this device to move the 3DS."
                            }
                        }
                        if (game.system == GameSystem.Vita) {
                            val touch = GameSettings[game].vitaTouch
                            Action(Icons.Rounded.TouchApp, "Touch", Modifier.weight(1f), value = if (touch == VitaTouch.Front) "front" else "rear", lit = touch != VitaTouch.Front) {
                                val next = touch.next()
                                GameSettings.change(game) { copy(vitaTouch = next) }
                                App.notice = "Vita touch input: ${next.label}"
                            }
                        }
                    }
                    if (TouchControls.offered(game.system)) ActionRow {
                        // The iPhone's toggle between the console's housing and the full-screen overlay, and its sheet.
                        val full = TouchControls.fullView(game.system)
                        Action(Icons.Rounded.Smartphone, "Console skin", Modifier.weight(1f), lit = !full) { TouchControls.setFullView(game.system, false) }
                        Action(Icons.Rounded.OpenInFull, "Full view", Modifier.weight(1f), lit = full) { TouchControls.setFullView(game.system, true) }
                        Action(Icons.Rounded.SportsEsports, "Touch controls", Modifier.weight(1f)) { panel = Panel.Touch }
                    }
                    PictureActions(game, room)
                    if (game.system == GameSystem.Wii) ActionRow {
                        Action(Icons.Rounded.AdsClick, "Line up the pointer", Modifier.weight(1f)) { Session.lineUpPointer() }
                        // Aiming with this device (WiiMotion): where it points now becomes the middle of the picture.
                        if (GameSettings[game].wiiMotion && GameSettings[game].wiiAim && Session.online == null)
                            Action(Icons.Rounded.CenterFocusStrong, "Recenter", Modifier.weight(1f)) {
                                com.samgoldsteinm.kestrellab.emulation.WiiMotion.recenter()
                                App.notice = "Pointer centred: point at the middle of the screen when you tap Recenter."
                            }
                    }
                    if (!game.system.states) Txt("This console's emulator can't keep save states. Saves made inside a game still work.", 12f, weight = 500,
                        colour = Wafer.copy(alpha = 0.6f))
                    ActionRow {
                        if (Session.canRewind) Action(Icons.Rounded.FastRewind, "Rewind", Modifier.weight(1f)) { Session.openRewind() }
                        if (Session.canOpenTimeline) Action(Icons.Rounded.Timeline, "Timeline", Modifier.weight(1f)) { Session.openTimeline() }
                        // The host closes the room for everyone; a friend leaves it.
                        if (room) Action(Icons.Rounded.Close, if (Session.online?.host == true) "Close the room" else "Leave the room", Modifier.weight(1f)) { Session.endOnline() }
                        // A room is opened from the game's own start: the game is left where it is, and the room page opens for it.
                        else if (game.system in com.samgoldsteinm.kestrellab.emulation.OnlinePlay.systems) Action(Icons.Outlined.Groups, "Play online with a friend", Modifier.weight(1f)) {
                            Session.leave(); App.open(com.samgoldsteinm.kestrellab.Page.Online(game.id))
                        }
                        if (Manuals.of(game) != null) Action(Icons.AutoMirrored.Rounded.MenuBook, "Manual", Modifier.weight(1f)) { App.reading = game }
                        // A stray press on a controller can't end the game: it asks first. A tap is meant.
                        Action(Icons.Rounded.Close, "Exit game", Modifier.weight(1f), destructive = true) { if (App.controller) asking = Question.Exit else Session.leave() }
                    }
                }
                Panel.Saves -> SavesPanel(saves) { panel = Panel.Actions }
                Panel.Settings -> SettingsPanel(game) { panel = Panel.Actions }
                Panel.Buttons -> ButtonsPanel(game) { panel = Panel.Actions }
                Panel.Touch -> {
                    PanelHeading("Touch controls") { panel = Panel.Actions }
                    TouchControlsContent(game) { TouchControls.editing = true }
                }
                Panel.Cheats -> {
                    PanelHeading("Cheats") { panel = Panel.Actions }
                    CheatsContent(game, inGame = true)
                }
                Panel.Achievements -> {
                    PanelHeading(com.samgoldsteinm.kestrellab.emulation.Achievements.game ?: "Achievements") { panel = Panel.Actions }
                    AchievementsList()
                }
            }
        }

        if (wide) {
            Row(card.height(IntrinsicSize.Max), Arrangement.spacedBy(14.dp)) {
                aboutGame(Modifier.width(290.dp).verticalScroll(rememberScrollState()))
                Box(Modifier.width(1.dp).fillMaxHeight().background(Color.White.copy(alpha = 0.08f)))
                actions(Modifier.weight(1f).verticalScroll(rememberScrollState()))
            }
        } else {
            Column(card.verticalScroll(rememberScrollState()), Arrangement.spacedBy(12.dp)) {
                aboutGame(Modifier.fillMaxWidth())
                actions(Modifier.fillMaxWidth())
            }
        }
    }
    LaunchedEffect(Unit) { runCatching { start.requestFocus() } }
}

/** A question in place of the pause menu, by touch or controller, with the safe answer first and chosen. */
@Composable
private fun Check(icon: ImageVector, title: String, text: String, go: String, keep: () -> Unit, action: () -> Unit) {
    val p = colours
    val first = remember { FocusRequester() }
    val shape = RoundedCornerShape(22.dp)
    BackHandler { keep() }
    Column(Modifier.windowInsetsPadding(WindowInsets.displayCutout).padding(24.dp).widthIn(max = 380.dp).clickable(null, null) {}
        .glow(Color.Black.copy(alpha = 0.6f), 22.dp, 18.dp, 10.dp).clip(shape).background(p.graphite)
        .background(Brush.linearGradient(listOf(p.violet.copy(alpha = 0.14f), p.substrate))).border(1.dp, cardRim, shape).padding(18.dp),
        Arrangement.spacedBy(14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Icon(icon, null, Modifier.size(22.dp), p.rose)
            Txt(title, 19f, weight = 800)
        }
        Txt(text, 14f, weight = 500, colour = Wafer.copy(alpha = 0.75f))
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
            Box(Modifier.weight(1f).focusRequester(first).tap(12.dp, lift = 1.03f) { keep() }.raised(12.dp, 8.dp).height(46.dp), Alignment.Center) {
                Txt("Keep playing", 14f, lines = 1)
            }
            Box(Modifier.weight(1f).tap(12.dp, lift = 1.03f) { action() }.glass(12.dp, 0f, lifted = false).background(p.rose.copy(alpha = 0.22f), RoundedCornerShape(12.dp))
                .height(46.dp), Alignment.Center) {
                Txt(go, 14f, lines = 1)
            }
        }
    }
    LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
}

@Composable
internal fun ActionRow(content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit) =
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(6.dp), content = content)

@Composable
internal fun Action(icon: ImageVector, label: String, modifier: Modifier, value: String? = null, lit: Boolean = false, enabled: Boolean = true,
                   destructive: Boolean = false, action: () -> Unit) {
    val p = colours
    val shape = RoundedCornerShape(14.dp)
    Column(modifier.fading { alpha = if (enabled) 1f else 0.45f }.semantics { if (lit) stateDescription = "On" }.tap(14.dp, lift = 1.03f, enabled = enabled, action = action)
        .glass(14.dp, if (destructive || lit) 0f else 0.12f, lifted = false).heightIn(min = 64.dp)
        .background(if (destructive) p.rose.copy(alpha = 0.22f) else if (lit) p.u.copy(alpha = 0.40f) else Color.Transparent, shape).padding(horizontal = 4.dp, vertical = 8.dp),
        Arrangement.spacedBy(4.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
        Icon(icon, null, Modifier.size(22.dp), if (destructive) p.rose else p.v)
        Txt(if (value == null) label else "$label $value", 12f, lines = if (LocalDensity.current.fontScale >= 1.3f) 2 else 1)
    }
}

@Composable
private fun PanelHeading(title: String, back: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Txt(title, 17f, weight = 800)
        Spacer(Modifier.weight(1f))
        Pill("Done", action = back)
    }
}

@Composable
private fun SavesPanel(saves: List<SaveState>, back: () -> Unit) {
    var deleting by remember { mutableStateOf<SaveState?>(null) }
    PanelHeading("Saves", back)
    Txt("Tap one to go back to it. Hold one to delete it.", 12f, weight = 500, colour = Wafer.copy(alpha = 0.6f))
    saves.chunked(2).forEach { pair ->
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            pair.forEach { save -> SaveTile(save, 150.dp, { deleting = save }) { Session.load(save) } }
        }
    }
    deleting?.let { save -> Ask("Delete this save?", "It can't be brought back.", "Delete", { deleting = null }) { Session.delete(save) } }
}

@Composable
private fun SettingsPanel(game: Game, back: () -> Unit) {
    PanelHeading("Game settings", back)
    GameSettingsRows(game)
    Txt("For every game", 14f, weight = 600, colour = Wafer.copy(alpha = 0.6f), modifier = Modifier.padding(top = 10.dp))
    // This console's own choices, its other colours among them; or whatever Settings has.
    val following = lookChoices(null).firstOrNull { it.id == Prefs.padLook.lowercase() }?.name ?: "The console's own"
    PickRow("Touch buttons' look", listOf(Option<String?>(null, "As in Settings", following)) + lookOptions(game.system),
        Prefs.consoleLook(game.system)?.lowercase(), "For every ${game.system.label} game",
        preview = { LookPreview(game.system, it ?: settingsLook(game.system)) }) {
            Prefs.setConsoleLook(game.system, it)
            // A skin's colours, chosen: the skin, as on the iPhone.
            TouchControls.setFullView(game.system, false)
        }
    SwitchRow("Vibration", "A small tap for each touch button.", Prefs.vibration) { Prefs.vibration = it }
    SliderRow("Touch buttons", "${(Prefs.padOpacity * 100).toInt()}%", Prefs.padOpacity, 0.2f..1f) { Prefs.padOpacity = it }
    SliderRow("Touch button size", "${(Prefs.padSize * 100).toInt()}%", Prefs.padSize, 0.8f..1.5f) { Prefs.padSize = it }
}

/** What the controller's buttons do in this game, changed without leaving it. */
@Composable
private fun ButtonsPanel(game: Game, back: () -> Unit) {
    val system = game.system
    val own = GameSettings[game].mapping?.let(Mappings::find)?.takeIf { it.system == system }
    val active = Mappings.active(game)
    PanelHeading("Controller buttons", back)
    Txt("Used for this game", 14f, weight = 600, colour = Wafer.copy(alpha = 0.6f))
    ChoiceRow("As for every ${system.label} game", Mappings.chosen(system)?.name ?: "Standard", own == null) {
        GameSettings.change(game) { copy(mapping = null) }
    }
    Mappings.of(system).forEach { item ->
        ChoiceRow(item.name, "", own == item) { GameSettings.change(game) { copy(mapping = item.id) } }
    }
    LinkRow("A new mapping for this game") {
        val made = Mappings.add(system)
        Mappings.update(made.copy(name = game.title.take(40)))
        GameSettings.change(game) { copy(mapping = made.id) }
    }
    if (active != null) {
        Txt("${active.name}: what each button does", 14f, weight = 600, colour = Wafer.copy(alpha = 0.6f), modifier = Modifier.padding(top = 10.dp))
        val jobs = listOf(Option(0, "Nothing")) + consoleButtons(system).map { Option(it.first, it.second) } + Option(com.samgoldsteinm.kestrellab.emulation.Pad.FAST, "Fast forward while held") +
            Option(com.samgoldsteinm.kestrellab.emulation.Pad.REPLAY, "Save the last 30 seconds", "With Keep a 30-second replay on")
        PadSource.entries.forEach { source ->
            PickRow(source.label, jobs, active.job(source)) { job -> Mappings.update(active.copy(jobs = active.jobs + (source to job))) }
        }
        LinkRow("Put every button back") { Mappings.update(active.copy(jobs = emptyMap())) }
    } else {
        Txt("Each button does the job of the one in the same place. Make a mapping to give them others.", 12f, weight = 500, colour = Wafer.copy(alpha = 0.6f))
    }
}

@Composable
fun SwitchRow(title: String, detail: String, on: Boolean, change: (Boolean) -> Unit) {
    // TalkBack hears a switch, on or off, under its name.
    Row(Modifier.fillMaxWidth().semantics { role = Role.Switch; toggleableState = ToggleableState(on) }.tap(12.dp, lift = 1.01f) { change(!on) }
        .padding(vertical = 6.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Txt(title, 15f, weight = 600)
            if (detail.isNotEmpty()) Txt(detail, 12f, weight = 500, colour = Wafer.copy(alpha = 0.6f))
        }
        KestrelSwitch(on)
    }
}

@Composable
fun SliderRow(title: String, value: String, at: Float, range: ClosedFloatingPointRange<Float>, change: (Float) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Row {
            Txt(title, 15f, weight = 600, modifier = Modifier.weight(1f))
            Txt(value, 13f, weight = 600, colour = Wafer.copy(alpha = 0.6f))
        }
        KestrelSlider(at, range, title, change)
    }
}
