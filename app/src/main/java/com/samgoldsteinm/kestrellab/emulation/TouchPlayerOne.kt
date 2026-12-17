package com.samgoldsteinm.kestrellab.emulation

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import com.samgoldsteinm.kestrellab.KestrelApp
import com.samgoldsteinm.kestrellab.library.Game
import com.samgoldsteinm.kestrellab.library.GameSystem

/**
 * A game's "Touch controls for Player 1", as on the iPhone (GamePreferences.touchPlayerOne): while several play, the
 * touch buttons stay on this device's screen as Player 1 and the controllers start at Player 2 (Pads.touchFirst). Only
 * for consoles with more than one player's controls; never in an online room, where each device is its own player.
 */
object TouchPlayerOne {
    private val store by lazy { KestrelApp.context.getSharedPreferences("touch-player-one", Context.MODE_PRIVATE) }

    /** Goes up when a game's choice changes, so the rows showing it look again. */
    var changed by mutableIntStateOf(0)
        private set

    private val oneController = ScreenEffect.handhelds + setOf(GameSystem.N3ds, GameSystem.Vita, GameSystem.Switch, GameSystem.Switch2)

    fun offered(system: GameSystem) = system !in oneController

    fun on(game: Game): Boolean {
        changed
        return offered(game.system) && store.getBoolean(game.id, false)
    }

    fun set(game: Game, on: Boolean) {
        store.edit().putBoolean(game.id, on).apply()
        changed++
        // Straight away, if the game is being played.
        Session.applySettings()
    }
}
