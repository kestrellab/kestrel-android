package com.samgoldsteinm.kestrellab.ui

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import com.samgoldsteinm.kestrellab.KestrelApp
import com.samgoldsteinm.kestrellab.emulation.Session
import com.samgoldsteinm.kestrellab.library.GameSystem

/** Settings › Kestrel Labs: experiments, each off until the player turns it on. Kept with the other settings. */
object Labs {
    private val store by lazy { KestrelApp.context.getSharedPreferences("settings", Context.MODE_PRIVATE) }
    private const val SHOW_TOUCHES = "labs.showTouches"
    private const val HEAVY_REWIND = "labs.heavyRewind"

    private val touches = mutableStateOf(store.getBoolean(SHOW_TOUCHES, false))
    /** Circles where fingers are on the screen while a game plays, for recordings and showing someone how. */
    var showTouches: Boolean
        get() = touches.value
        set(value) { touches.value = value; store.edit().putBoolean(SHOW_TOUCHES, value).apply() }

    /**
     * Consoles whose save states are too large for rewind by default, as on the iPhone (its Sega CD already rewinds here).
     * The Jaguar's are a fixed 2.5 MB; the GameCube's about 40 MB, so it keeps a moment only every two seconds.
     */
    val heavyRewindSystems = listOf(GameSystem.N64, GameSystem.Psp, GameSystem.Dreamcast, GameSystem.Saturn, GameSystem.Jaguar, GameSystem.GameCube)

    private val heavy = mutableStateOf(store.getBoolean(HEAVY_REWIND, false))
    /** Rewind on those consoles too: off unless turned on, since keeping their moments costs memory and can cost speed. */
    var heavyRewind: Boolean
        get() = heavy.value
        set(value) { heavy.value = value; store.edit().putBoolean(HEAVY_REWIND, value).apply(); Session.applySettings() }

    /** Whether this console rewinds through Labs, with the switch on. */
    fun rewinds(system: GameSystem) = heavyRewind && system in heavyRewindSystems

    /**
     * Its pace (Native.rewindPace): a moment every half second at first, as far apart as two seconds when keeping one slows
     * the game, each allowed half a frame. The GameCube's every two seconds, up to four, each allowed three frames: a short
     * hitch, as on the iPhone. States up to 96 MB.
     */
    fun rewindPace(system: GameSystem) = if (system == GameSystem.GameCube) RewindPace(120, 240, 3f, 96) else RewindPace(30, 120, 0.5f, 96)

    class RewindPace(val every: Int, val most: Int, val budget: Float, val largest: Int)
}

@Composable
fun LabsScreen() {
    SettingsPage("Kestrel Labs") {
        Txt("Experiments that may not work everywhere. Turn one off if a game misbehaves.", 14f, weight = 500, colour = Wafer.copy(alpha = 0.7f))
        Card("While playing") {
            SwitchRow("Show touches", "Draws a circle where you touch the screen while you play, for recordings and tutorials. Touches still reach the game.",
                Labs.showTouches) { Labs.showTouches = it }
            SwitchRow("Rewind on N64, PSP, Dreamcast, Saturn, Jaguar and GameCube", "Keeps rewind history on these consoles too. Their save states are large, " +
                "so rewind saves less often (every two seconds on the GameCube), uses more memory, and turns itself off in a game if saving slows the game down.",
                Labs.heavyRewind) { Labs.heavyRewind = it }
        }
    }
}

/**
 * Kestrel Labs › Show touches: a circle under each finger, over everything inside. It only watches (the first pass, nothing
 * taken), so the game's buttons get every touch as before. The circles move in drawing, never by composing again.
 */
@Composable
fun Modifier.showTouches(on: Boolean): Modifier {
    val fingers = remember { mutableStateMapOf<PointerId, Offset>() }
    if (!on) return this
    return pointerInput(Unit) {
        awaitPointerEventScope {
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                for (change in event.changes) if (change.pressed) fingers[change.id] = change.position else fingers.remove(change.id)
            }
        }
    }.drawWithContent {
        drawContent()
        val radius = 22.dp.toPx()
        for (at in fingers.values) {
            drawCircle(Color.White.copy(alpha = 0.28f), radius, at)
            drawCircle(Color.White.copy(alpha = 0.85f), radius, at, style = Stroke(2.dp.toPx()))
        }
    }
}
