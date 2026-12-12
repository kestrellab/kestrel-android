package com.samgoldsteinm.kestrellab.ui

import android.view.HapticFeedbackConstants
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.sp
import com.samgoldsteinm.kestrellab.Prefs
import com.samgoldsteinm.kestrellab.emulation.Pad
import com.samgoldsteinm.kestrellab.emulation.Pads
import com.samgoldsteinm.kestrellab.library.GameSystem
import kotlin.math.abs
import kotlin.math.hypot

/** One touch button, in pixels. A pill is three times as wide as it is tall. */
class TouchKey(val button: Int, val label: String, val x: Float, val y: Float, val r: Float, val pill: Boolean = false) {
    fun holds(at: Offset) = if (pill) abs(at.x - x) < r * 2.1f && abs(at.y - y) < r * 1.7f else hypot(at.x - x, at.y - y) < r * 1.32f
}

/** Where everything sits for one console and one screen. */
class TouchLayout(val keys: List<TouchKey>, val padX: Float, val padY: Float, val padR: Float) {
    /** Every button under one finger: between two, it presses both. */
    fun at(point: Offset): Int {
        var held = 0
        for (key in keys) if (key.holds(point)) held = held or key.button
        val dx = point.x - padX
        val dy = point.y - padY
        val far = hypot(dx, dy)
        if (far > padR * 0.2f && far < padR * 1.6f) {
            // Eight even directions.
            if (dx < -far * 0.38f) held = held or Pad.LEFT
            if (dx > far * 0.38f) held = held or Pad.RIGHT
            if (dy < -far * 0.38f) held = held or Pad.UP
            if (dy > far * 0.38f) held = held or Pad.DOWN
        }
        return held
    }
}

/**
 * `top` is where the buttons' part of the screen begins: the whole height sideways, the part under the picture upright.
 * Sideways the buttons sit where thumbs rest, a little under the middle, at the same distance from the edges on a phone
 * and on a tablet.
 */
fun touchLayout(system: GameSystem, size: IntSize, left: Float, right: Float, top: Float, bottom: Float, density: Float, scale: Float): TouchLayout {
    val dp = density * scale
    val sideways = size.width > size.height
    val room = bottom - top
    val padX = left + 98 * dp
    val keysX = size.width - right - 98 * dp
    val middle = if (sideways) top + room * 0.6f else top + room * 0.47f
    val keys = mutableListOf<TouchKey>()
    fun key(button: Int, label: String, dx: Float, dy: Float, r: Float = 31f) { keys += TouchKey(button, label, keysX + dx * dp, middle + dy * dp, r * dp) }

    when (system) {
        GameSystem.Snes -> {
            key(Pad.B, "B", 0f, 48f); key(Pad.A, "A", 48f, 0f); key(Pad.Y, "Y", -48f, 0f); key(Pad.X, "X", 0f, -48f)
        }
        GameSystem.Genesis -> {
            key(Pad.Y, "A", -58f, 42f, 28f); key(Pad.B, "B", 0f, 22f, 28f); key(Pad.A, "C", 58f, 2f, 28f)
            key(Pad.L, "X", -64f, -18f, 20f); key(Pad.X, "Y", -8f, -38f, 20f); key(Pad.R, "Z", 48f, -58f, 20f)
        }
        else -> { key(Pad.B, "B", -36f, 20f, 34f); key(Pad.A, "A", 40f, -14f, 34f) }
    }
    val shoulders = system == GameSystem.Snes || system == GameSystem.GameBoyAdvance
    if (shoulders) {
        val y = (middle - 128 * dp).coerceAtLeast(top + 22 * dp)
        keys += TouchKey(Pad.L, "L", left + 62 * dp, y, 19 * dp, true)
        keys += TouchKey(Pad.R, "R", size.width - right - 62 * dp, y, 19 * dp, true)
    }
    val low = if (sideways) (middle + 122 * dp).coerceAtMost(bottom - 20 * dp) else bottom - 34 * dp
    val selectX = if (sideways) padX else size.width / 2f - 50 * dp
    val startX = if (sideways) keysX else size.width / 2f + 50 * dp
    keys += TouchKey(Pad.SELECT, if (system == GameSystem.Genesis) "MODE" else "SELECT", selectX, low, 13 * dp, true)
    keys += TouchKey(Pad.START, "START", startX, low, 13 * dp, true)
    return TouchLayout(keys, padX, middle, 74 * dp)
}

/** The touch buttons, in the app's own glass. Fingers can slide from one to the next, and any number can be down. */
@Composable
fun TouchPad(system: GameSystem, layout: TouchLayout) {
    var held by remember { mutableIntStateOf(0) }
    val view = LocalView.current
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val p = colours
    DisposableEffect(Unit) { onDispose { Pads.touch(0) } }
    Canvas(Modifier.fillMaxSize().graphicsLayer { alpha = Prefs.padOpacity }.pointerInput(layout) {
        try {
            awaitPointerEventScope {
                while (true) {
                    val event = awaitPointerEvent()
                    var now = 0
                    for (change in event.changes) {
                        if (change.pressed) now = now or layout.at(change.position)
                        change.consume()
                    }
                    if (now != held) {
                        // A touch for each new press, none for letting go.
                        if (Prefs.vibration && now and held.inv() != 0) view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                        held = now
                        Pads.touch(now)
                    }
                }
            }
        } finally {
            held = 0
            Pads.touch(0)
        }
    }) {
        val face = Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.26f), Color.White.copy(alpha = 0.12f)))
        val edge = Color.White.copy(alpha = 0.5f)
        val line = Stroke(1.2f * density.density)
        for (key in layout.keys) {
            val on = held and key.button != 0
            val half = if (key.pill) key.r * 1.9f else key.r
            val corner = Offset(key.x - half, key.y - key.r)
            val size = Size(half * 2, key.r * 2)
            val round = CornerRadius(key.r)
            drawRoundRect(Color.Black.copy(alpha = 0.28f), corner, size, round)
            if (on) drawRoundRect(p.brand, corner, size, round, alpha = 0.85f) else drawRoundRect(face, corner, size, round)
            drawRoundRect(if (on) Color.White else edge, corner, size, round, style = line)
            val points = key.r * (if (key.pill) (if (key.label.length > 1) 0.85f else 1f) else 0.75f) / density.density / density.fontScale
            val text = measurer.measure(key.label, TextStyle(Color.White, points.sp, FontWeight(800), fontFamily = Rounded))
            drawText(text, topLeft = Offset(key.x - text.size.width / 2f, key.y - text.size.height / 2f))
        }
        // The d-pad: one rounded cross, each arm lighting on its own.
        val r = layout.padR
        val arm = r * 0.36f
        val cross = Path().apply {
            addRoundRect(androidx.compose.ui.geometry.RoundRect(layout.padX - arm, layout.padY - r, layout.padX + arm, layout.padY + r, CornerRadius(arm * 0.5f)))
            op(this, Path().apply {
                addRoundRect(androidx.compose.ui.geometry.RoundRect(layout.padX - r, layout.padY - arm, layout.padX + r, layout.padY + arm, CornerRadius(arm * 0.5f)))
            }, androidx.compose.ui.graphics.PathOperation.Union)
        }
        drawPath(cross, Color.Black.copy(alpha = 0.28f))
        drawPath(cross, face)
        fun arm(button: Int, x: Float, y: Float) {
            if (held and button == 0) return
            val middle = Offset(layout.padX + x * (r + arm) / 2, layout.padY + y * (r + arm) / 2)
            val half = if (x != 0f) Size((r - arm) / 2, arm) else Size(arm, (r - arm) / 2)
            drawRoundRect(p.brand, Offset(middle.x - half.width, middle.y - half.height), Size(half.width * 2, half.height * 2), CornerRadius(arm * 0.5f), alpha = 0.85f)
        }
        arm(Pad.LEFT, -1f, 0f); arm(Pad.RIGHT, 1f, 0f); arm(Pad.UP, 0f, -1f); arm(Pad.DOWN, 0f, 1f)
        drawPath(cross, edge, style = line)
    }
}
