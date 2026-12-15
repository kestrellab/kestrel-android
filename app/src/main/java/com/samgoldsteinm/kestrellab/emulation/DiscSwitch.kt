package com.samgoldsteinm.kestrellab.emulation

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.samgoldsteinm.kestrellab.App
import com.samgoldsteinm.kestrellab.KestrelApp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The pause menu's Switch disc, for a game on several discs whose emulator can change them. Main thread. */
object DiscSwitch {
    /** The disc in (from 1) and how many there are; null for a game on one disc. */
    var discs by mutableStateOf<Pair<Int, Int>?>(null)
        private set
    private var busy = false

    /** Asks the emulator, once the game has started or a save state was opened. */
    fun look() {
        KestrelApp.scope.launch {
            val found = withContext(Dispatchers.IO) { Native.discs() }
            discs = found?.let { it[1] + 1 to it[0] }
        }
    }

    fun forget() { discs = null }

    /**
     * The next disc in. Not in an online room: the others' games would go on with the disc that was in, and the
     * emulators don't change discs in step.
     */
    fun next() {
        val (_, count) = discs ?: return
        if (Session.online != null) {
            App.notice = "Discs can't be changed in an online room."
            return
        }
        if (busy) return
        busy = true
        KestrelApp.scope.launch {
            val index = withContext(Dispatchers.IO) { Native.nextDisc() }
            busy = false
            if (index < 0) {
                App.notice = "Couldn't switch discs."
                return@launch
            }
            discs = index + 1 to count
            App.notice = "Disc ${index + 1} inserted."
        }
    }
}
