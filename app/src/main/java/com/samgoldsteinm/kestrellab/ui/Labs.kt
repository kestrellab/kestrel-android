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

/** Settings › Kestrel Labs: experiments, each off until the player turns it on. Kept with the other settings. */
object Labs {
    private val store by lazy { KestrelApp.context.getSharedPreferences("settings", Context.MODE_PRIVATE) }
    private const val SHOW_TOUCHES = "labs.showTouches"

    private val touches = mutableStateOf(store.getBoolean(SHOW_TOUCHES, false))
    /** Circles where fingers are on the screen while a game plays, for recordings and showing someone how. */
    var showTouches: Boolean
        get() = touches.value
        set(value) { touches.value = value; store.edit().putBoolean(SHOW_TOUCHES, value).apply() }
}

@Composable
fun LabsScreen() {
    SettingsPage("Kestrel Labs") {
        Txt("Experiments that may not work everywhere. Turn one off if a game misbehaves.", 14f, weight = 500, colour = Wafer.copy(alpha = 0.7f))
        Card("While playing") {
            SwitchRow("Show touches", "Draws a circle where you touch the screen while you play, for recordings and tutorials. Touches still reach the game.",
                Labs.showTouches) { Labs.showTouches = it }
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
