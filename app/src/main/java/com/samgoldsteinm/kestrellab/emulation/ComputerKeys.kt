package com.samgoldsteinm.kestrellab.emulation

import android.view.InputDevice
import android.view.KeyEvent

/**
 * A home computer's keyboard (MSX): keys from a real keyboard and from the one drawn on the screen, sent to the emulator
 * as libretro key codes (RETROK). Only computers get them: nothing here runs for a console. Main thread.
 */
object ComputerKeys {
    // RETROK codes that aren't characters.
    const val BACKSPACE = 8; const val TAB = 9; const val RETURN = 13; const val ESCAPE = 27; const val SPACE = 32; const val DELETE = 127
    const val UP = 273; const val DOWN = 274; const val RIGHT = 275; const val LEFT = 276; const val INSERT = 277; const val HOME = 278
    const val END = 279; const val PAGE_UP = 280; const val PAGE_DOWN = 281; const val F1 = 282; const val CAPS = 301
    const val RIGHT_SHIFT = 303; const val LEFT_SHIFT = 304; const val RIGHT_CTRL = 305; const val LEFT_CTRL = 306
    const val RIGHT_ALT = 307; const val LEFT_ALT = 308

    private val held = mutableSetOf<Int>()

    fun set(code: Int, down: Boolean) {
        if (code <= 0) return
        if (down) held += code else held -= code
        Native.key(code, down)
    }

    /** Every key up: when the game stops, or the keyboard closes. */
    fun release() {
        held.toList().forEach { Native.key(it, false) }
        held.clear()
    }

    /** A real keyboard's key, typed while a computer plays. True when the computer took it. */
    fun key(event: KeyEvent): Boolean {
        if (!event.isFromSource(InputDevice.SOURCE_KEYBOARD) || event.isFromSource(InputDevice.SOURCE_GAMEPAD)) return false
        if (event.device?.keyboardType != InputDevice.KEYBOARD_TYPE_ALPHABETIC) return false
        val code = retro(event.keyCode) ?: return false
        if (event.repeatCount > 0) return true
        when (event.action) {
            KeyEvent.ACTION_DOWN -> set(code, true)
            KeyEvent.ACTION_UP -> set(code, false)
        }
        return true
    }

    fun retro(key: Int): Int? = when (key) {
        in KeyEvent.KEYCODE_A..KeyEvent.KEYCODE_Z -> 'a'.code + key - KeyEvent.KEYCODE_A
        in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9 -> '0'.code + key - KeyEvent.KEYCODE_0
        in KeyEvent.KEYCODE_F1..KeyEvent.KEYCODE_F12 -> F1 + key - KeyEvent.KEYCODE_F1
        KeyEvent.KEYCODE_SPACE -> SPACE; KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> RETURN
        KeyEvent.KEYCODE_DEL -> BACKSPACE; KeyEvent.KEYCODE_FORWARD_DEL -> DELETE; KeyEvent.KEYCODE_TAB -> TAB
        KeyEvent.KEYCODE_ESCAPE -> ESCAPE; KeyEvent.KEYCODE_INSERT -> INSERT
        KeyEvent.KEYCODE_MOVE_HOME -> HOME; KeyEvent.KEYCODE_MOVE_END -> END
        KeyEvent.KEYCODE_PAGE_UP -> PAGE_UP; KeyEvent.KEYCODE_PAGE_DOWN -> PAGE_DOWN
        KeyEvent.KEYCODE_DPAD_UP -> UP; KeyEvent.KEYCODE_DPAD_DOWN -> DOWN; KeyEvent.KEYCODE_DPAD_LEFT -> LEFT; KeyEvent.KEYCODE_DPAD_RIGHT -> RIGHT
        KeyEvent.KEYCODE_SHIFT_LEFT -> LEFT_SHIFT; KeyEvent.KEYCODE_SHIFT_RIGHT -> RIGHT_SHIFT
        KeyEvent.KEYCODE_CTRL_LEFT -> LEFT_CTRL; KeyEvent.KEYCODE_CTRL_RIGHT -> RIGHT_CTRL
        KeyEvent.KEYCODE_ALT_LEFT -> LEFT_ALT; KeyEvent.KEYCODE_ALT_RIGHT -> RIGHT_ALT; KeyEvent.KEYCODE_CAPS_LOCK -> CAPS
        KeyEvent.KEYCODE_MINUS -> '-'.code; KeyEvent.KEYCODE_EQUALS -> '='.code; KeyEvent.KEYCODE_LEFT_BRACKET -> '['.code
        KeyEvent.KEYCODE_RIGHT_BRACKET -> ']'.code; KeyEvent.KEYCODE_BACKSLASH -> '\\'.code; KeyEvent.KEYCODE_SEMICOLON -> ';'.code
        KeyEvent.KEYCODE_APOSTROPHE -> '\''.code; KeyEvent.KEYCODE_COMMA -> ','.code; KeyEvent.KEYCODE_PERIOD -> '.'.code
        KeyEvent.KEYCODE_SLASH -> '/'.code; KeyEvent.KEYCODE_GRAVE -> '`'.code
        else -> null
    }
}
