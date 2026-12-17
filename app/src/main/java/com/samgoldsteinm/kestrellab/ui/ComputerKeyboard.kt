package com.samgoldsteinm.kestrellab.ui

import android.view.KeyEvent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import com.samgoldsteinm.kestrellab.emulation.ComputerKeys
import com.samgoldsteinm.kestrellab.library.GameSystem

/**
 * A home computer's keyboard over the game, opened with the keyboard button. A PC layout with a top row of the machine's
 * own keys (the MSX's), or of function keys. Shift, Ctrl and GRAPH stay down after a tap until the next key, so one finger can type a capital or
 * a Ctrl combination; a second tap lets go. With a controller, the d-pad moves between keys, A presses one, B closes it.
 */
object ComputerKeyboard {
    class Key(val label: String, val code: Int, val width: Float = 1f, val sticky: Boolean = false)

    var open by mutableStateOf(false)
        private set
    /** The key a controller is on: row, then column. */
    var focus by mutableStateOf(0 to 0)
        private set
    val latched = mutableStateListOf<Int>()
    private var pressedByPad: Int? = null

    fun toggle() { if (open) close() else open = true }

    fun close() {
        open = false
        latched.clear()
        ComputerKeys.release()
    }

    private fun letters(text: String) = text.map { Key(it.uppercase(), it.code) }

    private val commodores = setOf("c64", "vic20", "c128", "plus4", "pet")

    fun rows(system: GameSystem): List<List<Key>> {
        val k = ComputerKeys
        // blueMSX: STOP is End, SELECT Page Up, HOME Home, GRAPH Left Alt (as on the iPhone).
        val top = if (system == GameSystem.Msx) listOf(Key("Esc", k.ESCAPE)) + (1..5).map { Key("F$it", k.F1 + it - 1) } + listOf(
            Key("STOP", k.END, 1.3f), Key("SEL", k.PAGE_UP), Key("HOME", k.HOME, 1.3f), Key("INS", k.INSERT), Key("DEL", k.DELETE),
            Key("GRAPH", k.LEFT_ALT, 1.4f, sticky = true))
            // The other computers take a PC's keys for their own, each as its emulator names them: on a Commodore, Esc is
            // RUN/STOP and Ctrl the Commodore key (VICE); on a Spectrum, Ctrl is Symbol Shift (Fuse).
            else listOf(Key(if (system.id in commodores) "STOP" else "Esc", k.ESCAPE, 1.2f)) + (1..8).map { Key("F$it", k.F1 + it - 1) } +
                listOf(Key("HOME", k.HOME, 1.3f), Key("INS", k.INSERT), Key("DEL", k.DELETE), Key("Alt", k.LEFT_ALT, 1.2f, sticky = true))
        val numbers = listOf(Key("`", '`'.code)) + letters("1234567890") + listOf(Key("-", '-'.code), Key("=", '='.code), Key("⌫", k.BACKSPACE, 1.6f))
        val upper = listOf(Key("Tab", k.TAB, 1.4f)) + letters("qwertyuiop") + listOf(Key("[", '['.code), Key("]", ']'.code), Key("\\", '\\'.code, 1.2f))
        val home = listOf(Key("Caps", k.CAPS, 1.6f)) + letters("asdfghjkl") + listOf(Key(";", ';'.code), Key("'", '\''.code), Key("Return", k.RETURN, 2f))
        val lower = listOf(Key("Shift", k.LEFT_SHIFT, 2.1f, sticky = true)) + letters("zxcvbnm") + listOf(Key(",", ','.code), Key(".", '.'.code),
            Key("/", '/'.code), Key("Shift", k.RIGHT_SHIFT, 1.4f, sticky = true), Key("↑", k.UP))
        val bottom = listOf(Key("Ctrl", k.LEFT_CTRL, 1.4f, sticky = true), Key("", k.SPACE, 8.4f), Key("←", k.LEFT), Key("↓", k.DOWN), Key("→", k.RIGHT))
        return listOf(top, numbers, upper, home, lower, bottom)
    }

    fun press(key: Key, down: Boolean) {
        if (key.sticky) {
            if (!down) return
            if (key.code in latched) { latched.remove(key.code); ComputerKeys.set(key.code, false) }
            else { latched.add(key.code); ComputerKeys.set(key.code, true) }
            return
        }
        ComputerKeys.set(key.code, down)
        if (!down && latched.isNotEmpty()) {
            // The modifiers were for this key: let go of them after it, so the emulator sees them held with it.
            val held = latched.toList()
            latched.clear()
            android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({ held.forEach { ComputerKeys.set(it, false) } }, 60)
        }
    }

    /** A controller's button while the keyboard is open. True when the keyboard took it. */
    fun padKey(system: GameSystem, event: KeyEvent): Boolean {
        if (!open) return false
        val rows = rows(system)
        val down = event.action == KeyEvent.ACTION_DOWN
        val (row, column) = focus
        fun move(r: Int, c: Int) {
            val newRow = r.coerceIn(0, rows.lastIndex)
            // Moving up or down keeps to the key under the same place along the row.
            val target = if (newRow == row) c else {
                val along = rows[row].take(column).sumOf { it.width.toDouble() } + rows[row][column].width / 2
                var sum = 0.0
                rows[newRow].indexOfFirst { key -> sum += key.width; sum >= along }.takeIf { it >= 0 } ?: rows[newRow].lastIndex
            }
            focus = newRow to target.coerceIn(0, rows[newRow].lastIndex)
        }
        when (event.keyCode) {
            KeyEvent.KEYCODE_DPAD_UP -> if (down) move(row - 1, column)
            KeyEvent.KEYCODE_DPAD_DOWN -> if (down) move(row + 1, column)
            KeyEvent.KEYCODE_DPAD_LEFT -> if (down) move(row, column - 1)
            KeyEvent.KEYCODE_DPAD_RIGHT -> if (down) move(row, column + 1)
            KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_DPAD_CENTER -> {
                val key = rows[row][column]
                if (down && event.repeatCount == 0) { pressedByPad = key.code; press(key, true) }
                else if (!down && pressedByPad == key.code) { pressedByPad = null; press(key, false) }
            }
            KeyEvent.KEYCODE_BUTTON_B -> if (down) close()
            else -> return false
        }
        return true
    }
}

@Composable
fun ComputerKeyboardView(system: GameSystem, modifier: Modifier) {
    val rows = ComputerKeyboard.rows(system)
    val view = LocalView.current
    DisposableEffect(Unit) { onDispose { ComputerKeyboard.close() } }
    BoxWithConstraints(modifier.background(Color.Black.copy(alpha = 0.62f), RoundedCornerShape(16.dp)).padding(8.dp)) {
        val units = rows.maxOf { row -> row.sumOf { it.width.toDouble() } }.toFloat()
        val spacing = 4.dp
        val unit = (maxWidth - spacing * (units - 1)) / units
        val height = (unit * 0.92f).coerceIn(28.dp, 40.dp)
        Column(verticalArrangement = Arrangement.spacedBy(spacing)) {
            rows.forEachIndexed { r, row ->
                Row(horizontalArrangement = Arrangement.spacedBy(spacing)) {
                    row.forEachIndexed { c, key ->
                        val held = key.code in ComputerKeyboard.latched
                        val focused = ComputerKeyboard.focus == r to c && com.samgoldsteinm.kestrellab.emulation.Pads.connected
                        Box(Modifier.width(unit * key.width + spacing * (key.width - 1f).coerceAtLeast(0f)).height(height)
                            .background(if (held) Color.White.copy(alpha = 0.45f) else Color.White.copy(alpha = 0.14f), RoundedCornerShape(7.dp))
                            .then(if (focused) Modifier.border(2.dp, Color.White, RoundedCornerShape(7.dp)) else Modifier)
                            .pointerInput(key) {
                                awaitEachGesture {
                                    awaitFirstDown(requireUnconsumed = false).consume()
                                    view.performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP)
                                    ComputerKeyboard.press(key, true)
                                    do {
                                        val event = awaitPointerEvent()
                                        event.changes.forEach { it.consume() }
                                    } while (event.changes.any { it.pressed })
                                    ComputerKeyboard.press(key, false)
                                }
                            }, Alignment.Center) {
                            Txt(key.label, if (key.label.length > 2) 10f else 13f, weight = 700, lines = 1)
                        }
                    }
                }
            }
        }
    }
}
