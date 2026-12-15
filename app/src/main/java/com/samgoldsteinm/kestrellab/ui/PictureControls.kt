package com.samgoldsteinm.kestrellab.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Album
import androidx.compose.material.icons.rounded.CropFree
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.SwapVert
import androidx.compose.material.icons.rounded.ViewAgenda
import androidx.compose.material.icons.rounded.ZoomOutMap
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.dp
import com.samgoldsteinm.kestrellab.App
import com.samgoldsteinm.kestrellab.Prefs
import com.samgoldsteinm.kestrellab.emulation.AmbientGlow
import com.samgoldsteinm.kestrellab.emulation.DiscSwitch
import com.samgoldsteinm.kestrellab.emulation.DualScreens
import com.samgoldsteinm.kestrellab.emulation.GameSettings
import com.samgoldsteinm.kestrellab.emulation.PictureAdjust
import com.samgoldsteinm.kestrellab.emulation.Session
import com.samgoldsteinm.kestrellab.library.Game

/** The pause menu's discs, two screens and picture: Switch disc, Layout and Swap, Adjust picture, Reset picture, Glow. */
@Composable
fun PictureActions(game: Game, room: Boolean) {
    val own = GameSettings[game]
    val discs = DiscSwitch.discs
    if (discs != null || game.system.twoScreens) ActionRow {
        if (discs != null) Action(Icons.Rounded.Album, "Disc", Modifier.weight(1f), value = "${discs.first} of ${discs.second}", enabled = !room) { DiscSwitch.next() }
        if (game.system.twoScreens) {
            Action(Icons.Rounded.ViewAgenda, "Layout", Modifier.weight(1f), lit = own.screens != com.samgoldsteinm.kestrellab.emulation.ScreenLayout.Automatic) {
                val next = own.screens.next()
                GameSettings.change(game) { copy(screens = next) }
                App.notice = "Screen layout: ${next.label}" + if (!DualScreens.touchShown(game.system, next, own.swapScreens)) ". Swap screens to reach the touch screen." else ""
            }
            Action(Icons.Rounded.SwapVert, "Swap screens", Modifier.weight(1f), lit = own.swapScreens) { Session.swapScreens() }
        }
    }
    if (discs != null && room) Txt("Discs can't be changed in an online room: every player's game has to keep the same disc in.", 12f, weight = 500,
        colour = Wafer.copy(alpha = 0.6f))
    val sideways = LocalConfiguration.current.screenWidthDp > LocalConfiguration.current.screenHeightDp
    val adjusted = (if (sideways) own.pictureSideways else own.pictureUpright) != null
    ActionRow {
        Action(Icons.Rounded.ZoomOutMap, "Adjust picture", Modifier.weight(1f)) { PictureAdjust.begin(game, sideways) }
        if (own.pictureUpright != null || own.pictureSideways != null)
            Action(Icons.Rounded.CropFree, "Reset picture", Modifier.weight(1f), lit = adjusted) {
                PictureAdjust.resetAll(game)
                App.notice = "The picture is back where it was."
            }
        if (game.system in AmbientGlow.systems) Action(Icons.Rounded.LightMode, "Glow", Modifier.weight(1f), lit = Prefs.ambientGlow) {
            Prefs.ambientGlow = !Prefs.ambientGlow
            Session.applyArea()
        }
    }
}

/**
 * Adjust picture, over the paused game: drag to move the picture, pinch to zoom. With a controller the d-pad moves it,
 * L and R zoom, A saves, B cancels and Y puts it back. Kept for this game, upright and sideways apart.
 */
@Composable
fun PictureAdjustOverlay() {
    val focus = remember { FocusRequester() }
    BackHandler { PictureAdjust.finish(save = false) }
    // Start resumes the game: what was made is kept.
    LaunchedEffect(Session.paused) { if (!Session.paused) PictureAdjust.finish(save = true) }
    PadKeys { key ->
        when (key) {
            PadKey.Left -> { PictureAdjust.nudge(zoomBy = 1 / ZOOM_STEP); true }
            PadKey.Right -> { PictureAdjust.nudge(zoomBy = ZOOM_STEP); true }
            PadKey.Favorite -> { PictureAdjust.reset(); true }
            else -> false
        }
    }
    Box(Modifier.fillMaxSize()
        .pointerInput(Unit) {
            awaitEachGesture {
                awaitFirstDown(requireUnconsumed = false)
                PictureAdjust.gestureStart()
                var pan = Offset.Zero
                var zoom = 1f
                do {
                    val event = awaitPointerEvent()
                    pan += event.calculatePan()
                    zoom *= event.calculateZoom()
                    if (event.changes.any { it.positionChanged() }) PictureAdjust.gesture(pan.x, pan.y, zoom)
                    event.changes.forEach { if (it.positionChanged()) it.consume() }
                } while (event.changes.any { it.pressed })
            }
        }
        .focusRequester(focus).focusable()
        .onKeyEvent { event ->
            if (event.type != KeyEventType.KeyDown) return@onKeyEvent false
            when (event.key) {
                Key.DirectionUp -> PictureAdjust.nudge(dy = -STEP)
                Key.DirectionDown -> PictureAdjust.nudge(dy = STEP)
                Key.DirectionLeft -> PictureAdjust.nudge(dx = -STEP)
                Key.DirectionRight -> PictureAdjust.nudge(dx = STEP)
                Key.DirectionCenter, Key.Enter -> PictureAdjust.finish(save = true)
                else -> return@onKeyEvent false
            }
            true
        }) {
        Column(Modifier.align(Alignment.TopCenter).windowInsetsPadding(WindowInsets.displayCutout).padding(top = 10.dp, start = 16.dp, end = 16.dp)
            .widthIn(max = 520.dp).glass(22.dp, 0.55f).padding(14.dp), Arrangement.spacedBy(8.dp), Alignment.CenterHorizontally) {
            Txt("Drag to move the picture, pinch to zoom", 14f, weight = 600, lines = 2)
            if (App.controller) Txt("D-pad moves · L and R zoom · A saves · B cancels · Y resets", 12f, weight = 500, colour = Wafer.copy(alpha = 0.75f), lines = 2)
            Txt("${(PictureAdjust.current.zoom * 100).toInt()}%", 12f, weight = 600, colour = Wafer.copy(alpha = 0.75f), lines = 1)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Pill("Reset") { PictureAdjust.reset() }
                Pill("Cancel") { PictureAdjust.finish(save = false) }
                Pill("Save") { PictureAdjust.finish(save = true) }
            }
        }
    }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
}

private const val STEP = 0.02f
private const val ZOOM_STEP = 1.06f
