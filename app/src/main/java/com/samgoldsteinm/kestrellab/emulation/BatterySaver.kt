package com.samgoldsteinm.kestrellab.emulation

import android.content.Context
import android.os.BatteryManager
import android.os.PowerManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.samgoldsteinm.kestrellab.App
import com.samgoldsteinm.kestrellab.KestrelApp
import com.samgoldsteinm.kestrellab.library.Game
import com.samgoldsteinm.kestrellab.library.GameSystem
import com.samgoldsteinm.kestrellab.library.GameSystem.*

/** Battery saver for the consoles that draw in 3D: off, on when the device is warm or its battery low, or always on. */
enum class BatterySaving(val label: String, val detail: String) {
    Off("Off", "Games run as they are."),
    Auto("Automatic", "Turns on when the device gets warm, or when the battery is low and not charging."),
    On("On", "Always, for the consoles that draw in 3D.");
}

/**
 * Battery saver. Where it is on, a game of a heavy console shows about 30 pictures a second instead of 60 (the host still
 * makes every frame, so the game's speed and its sound are as they were: host.cpp, `capped`), the screen is asked for a
 * lower refresh, and the game starts at the console's own resolution through its emulator's option, as Performance does.
 * The resolution is set only when a game starts, as the emulators read it then. Never in an online room, where every
 * device has to run with the same options. Off, nothing of it runs.
 */
object BatterySaver {
    /** The heavy consoles. */
    val systems = setOf(GameCube, Wii, Ps2, Psp, N3ds, WiiU, Vita, Dreamcast, N64, Saturn, Xbox, Switch, Switch2)

    fun supports(system: GameSystem) = system in systems

    /** For the self-test: a thermal status (PowerManager.THERMAL_STATUS_*) or a low battery, as if the device said so. */
    @Volatile var testThermal: Int? = null
    @Volatile var testLowBattery: Boolean? = null

    /** It is on for the game being played. */
    var active by mutableStateOf(false)
        private set
    /** The game started at the console's own resolution because of it. */
    private var lowered = false
    /** Seconds since it was last looked at. */
    private var since = 0

    private val power by lazy { KestrelApp.context.getSystemService(Context.POWER_SERVICE) as PowerManager }
    private val battery by lazy { KestrelApp.context.getSystemService(Context.BATTERY_SERVICE) as BatteryManager }

    fun warm(): Boolean = (testThermal ?: runCatching { power.currentThermalStatus }.getOrDefault(PowerManager.THERMAL_STATUS_NONE)) >=
        PowerManager.THERMAL_STATUS_MODERATE

    fun lowBattery(): Boolean = testLowBattery ?: runCatching {
        val level = battery.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        level in 0..20 && !battery.isCharging
    }.getOrDefault(false)

    /** Why it should be on for this game now, in words, or null when it shouldn't. */
    fun reason(game: Game): String? {
        if (!supports(game.system)) return null
        return when (GameSettings[game].batterySaving()) {
            BatterySaving.Off -> null
            BatterySaving.On -> "it is on in Settings"
            BatterySaving.Auto -> if (warm()) "the device is warm" else if (lowBattery()) "the battery is low" else null
        }
    }

    /**
     * The resolution a game starts with when battery saver is on: the console's own, if the one it would start with is
     * higher. `chosen` is what the game would start with otherwise. Null: leave it. Never in a room.
     */
    fun resolution(game: Game, room: Boolean, chosen: Map<String, String>): Map<String, String>? {
        if (room || reason(game) == null) return null
        val choices = Resolution.choices(game.system)
        val own = Resolution.own(game.system) ?: return null
        val now = chosen.values.firstOrNull() ?: Resolution.usual(game.system) ?: return null
        if (choices.indexOf(now) <= choices.indexOf(own)) return null
        return Resolution.options(game.system, own).takeIf { it.isNotEmpty() }
    }

    /** The game is playing: on now, if it should be (`lowered` if its resolution was lowered for it). Not in a room. */
    fun started(game: Game, room: Boolean, lowered: Boolean) {
        this.lowered = lowered
        since = 0
        active = false
        if (!room) check(game, room = false, now = true)
    }

    /** Every second while a game plays; looks every five. Once on, it stays on until the game ends. */
    fun tick(game: Game, room: Boolean) {
        if (++since < 5) return
        since = 0
        check(game, room, now = false)
    }

    private fun check(game: Game, room: Boolean, now: Boolean) {
        if (room) {
            if (active) Native.cap(false)
            active = false
            return
        }
        if (active) return
        val why = reason(game) ?: return
        active = true
        Native.cap(true)
        AppLog.write("game", "battery saver on: $why")
        val resolution = Resolution.choices(game.system).isNotEmpty()
        App.notice = "Battery saver is on: $why. About 30 pictures a second; the game keeps its speed." +
            when { lowered -> " Lower resolution."; resolution && !now -> " Lower resolution from the next start."; else -> "" }
    }

    /** The player changed it while playing: off now if it is off for this game. */
    fun changed(game: Game, room: Boolean) {
        if (active && reason(game) == null) ended()
        else check(game, room, now = false)
    }

    fun ended() {
        if (active) Native.cap(false)
        active = false
        lowered = false
    }
}
