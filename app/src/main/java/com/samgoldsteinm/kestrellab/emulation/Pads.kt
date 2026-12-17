package com.samgoldsteinm.kestrellab.emulation

import android.content.Context
import android.hardware.input.InputManager
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import com.samgoldsteinm.kestrellab.KestrelApp
import com.samgoldsteinm.kestrellab.library.GameSystem
import kotlin.math.abs

/** The controller's buttons as libretro numbers them: by position, so the lower face button is always B. */
object Pad {
    const val B = 1 shl 0
    const val Y = 1 shl 1
    const val SELECT = 1 shl 2
    const val START = 1 shl 3
    const val UP = 1 shl 4
    const val DOWN = 1 shl 5
    const val LEFT = 1 shl 6
    const val RIGHT = 1 shl 7
    const val A = 1 shl 8
    const val X = 1 shl 9
    const val L = 1 shl 10
    const val R = 1 shl 11
    const val L2 = 1 shl 12
    const val R2 = 1 shl 13
    const val L3 = 1 shl 14
    const val R3 = 1 shl 15
    /** A keypad's key, 0 to 11 for 1-9, *, 0, #: the cores' keypad patch reads them on every port (docs/online-cores.md, section 3). */
    fun key(i: Int) = 1 shl (16 + i)
    /** Not the console's: a controller button mapped to it fast-forwards while it is held. Never sent to the game. */
    const val FAST = 1 shl 30
    /** Not the console's either: a controller button mapped to it saves the last 30 seconds (Replay). Never sent to the game. */
    const val REPLAY = 1 shl 29
}

/** Controllers and the touch buttons, gathered into what each player is holding. */
object Pads {
    private class Held(var port: Int) {
        var keys = 0
        var sticks = 0
        val axes = IntArray(4)
        /** How far each trigger is pressed, 0 to 255; a button counts as 255. Only the GameCube's games ask. */
        var left = 0
        var right = 0
    }

    /** A console that reads how far the triggers are pressed: their depth goes in bits 16 to 31 (docs/online-cores.md, section 3). */
    private var analogTriggers = false

    private val held = linkedMapOf<Int, Held>()
    /** Player 1 as last sent to the game: buttons and the four axes. A room reads it on the game's thread. */
    @Volatile var first = IntArray(5)
        private set
    private var touch = 0
    private var touchX = 0
    private var touchY = 0
    /** The second touch stick. */
    private var touchX2 = 0
    private var touchY2 = 0

    /** True while the console being played has a stick of its own. Otherwise the stick presses the d-pad too. */
    @Volatile var stick = false
    /** Touch buttons that a tap keeps pressed, and the ones kept pressed now. */
    private var hold = 0
    var latched by mutableStateOf(0)
        private set
    private var jobs: List<Pair<Int, Int>> = emptyList()
    /** The console has no use of its own for the triggers, so both together open rewind, as on the iPhone. */
    private var triggersRewind = false

    /** The console's own mapping and held buttons, set as a game starts and whenever they change. */
    fun use(system: GameSystem, mapping: Mapping?, hold: Int) {
        jobs = PadSource.entries.map { it.bit to (mapping?.job(it) ?: it.standard(system)) }
        analogTriggers = system == GameSystem.GameCube
        triggersRewind = listOf(PadSource.L2, PadSource.R2).all { source ->
            source.standard(system) != source.bit && (mapping?.job(source) ?: source.standard(system)) == source.standard(system)
        }
        this.hold = hold
        latched = latched and hold
    }

    /** What the buttons pressed on a controller mean to the game. */
    fun meaning(pressed: Int): Int {
        var result = pressed and (Pad.START or Pad.UP or Pad.DOWN or Pad.LEFT or Pad.RIGHT)
        for ((bit, job) in jobs) if (pressed and bit != 0) result = result or job
        return result
    }

    /** A controller or phone in a seat: its device number, its player (1 to 4), its name and, where Android says, its charge. */
    class Seat(val id: Int, val player: Int, val name: String, val charge: Float?, val charging: Boolean)

    /** Goes up when a seat is taken, left or changed, so the pause menu looks again. */
    var seatsChanged by mutableIntStateOf(0)
        private set

    /** The controllers and phones in seats, Player 1 first. */
    fun seats(): List<Seat> {
        seatsChanged
        return held.entries.sortedBy { it.value.port }.mapNotNull { (id, pad) ->
            if (id in phones) return@mapNotNull Seat(id, pad.port + 1, "Phone", null, false)
            val device = InputDevice.getDevice(id)?.takeIf(::isController) ?: return@mapNotNull null
            var charge: Float? = null
            var charging = false
            if (android.os.Build.VERSION.SDK_INT >= 31) runCatching {
                val battery = device.batteryState
                if (battery.isPresent && !battery.capacity.isNaN()) charge = battery.capacity
                charging = battery.status == android.hardware.BatteryState.STATUS_CHARGING
            }
            Seat(id, pad.port + 1, device.name.ifBlank { "Controller" }, charge, charging)
        }
    }

    /** Hands Player 1 to the next controller in a seat (the pause menu's Pass Player 1). The new Player 1's name, or null. */
    fun passPlayerOne(): String? = reseat(Seats.pass(seats().map { it.id }))

    /** Makes one controller Player 1: it swaps seats with the one who was. */
    fun makePlayerOne(id: Int): String? = reseat(Seats.makeFirst(seats().map { it.id }, id))

    private fun reseat(order: List<Int>): String? {
        if (order.size < 2) return null
        val ports = order.mapNotNull { held[it]?.port }.sorted()
        if (ports.size != order.size) return null
        // Nothing stays pressed on the way: every seat lets go first.
        order.zip(ports).forEach { (id, port) -> held[id]?.let { it.keys = 0; it.sticks = 0; it.axes.fill(0); it.left = 0; it.right = 0; it.port = port } }
        for (port in ports) Native.input(port, 0, 0, 0, 0, 0)
        seatsChanged++
        return seats().firstOrNull()?.name
    }

    /** The controller a player holds, if any. */
    fun device(player: Int): InputDevice? = held.entries.firstOrNull { it.value.port == player }?.let { InputDevice.getDevice(it.key) }?.takeIf(::isController)

    // ---- Phones as controllers ------------------------------------------------------------------------------------

    private val phones = mutableSetOf<Int>()

    /** A phone has joined, and takes a seat at once. Its number is below zero, as no Android device's is. */
    fun phoneJoined(id: Int) { phones += id; holder(id); look() }

    fun phoneLeft(id: Int) {
        phones -= id
        look()
        val pad = held.remove(id) ?: return
        seatsChanged++
        Native.input(pad.port, 0, 0, 0, 0, 0)
        Session.pause()
    }

    /** 1 for the first player, or 0 without a seat. */
    fun player(id: Int): Int = (held[id]?.port ?: -1) + 1

    /** The phone a player holds, if that is what it is. */
    fun phone(player: Int): Int? = held.entries.firstOrNull { it.value.port == player }?.key?.takeIf { it in phones }

    /** All a phone holds now, for the game. `pressed` is in libretro's numbers. */
    fun phone(id: Int, pressed: Int, axes: IntArray) {
        val pad = holder(id)
        val menu = Pad.START or Pad.SELECT
        if ((pressed and menu) == menu) {
            pad.keys = 0
            send(pad)
            return Session.pause()
        }
        pad.keys = pressed
        axes.copyInto(pad.axes)
        var sticks = 0
        if (!stick) {
            if (axes[0] < -16384) sticks = sticks or Pad.LEFT
            if (axes[0] > 16384) sticks = sticks or Pad.RIGHT
            if (axes[1] < -16384) sticks = sticks or Pad.UP
            if (axes[1] > 16384) sticks = sticks or Pad.DOWN
        }
        pad.sticks = sticks
        send(pad)
        triggers(pad)
    }

    /** True while a controller is connected: the touch buttons make way for the picture. */
    var connected by mutableStateOf(false)
        private set

    private val keys = mapOf(
        KeyEvent.KEYCODE_BUTTON_A to Pad.B, KeyEvent.KEYCODE_BUTTON_B to Pad.A,
        KeyEvent.KEYCODE_BUTTON_X to Pad.Y, KeyEvent.KEYCODE_BUTTON_Y to Pad.X,
        KeyEvent.KEYCODE_BUTTON_L1 to Pad.L, KeyEvent.KEYCODE_BUTTON_R1 to Pad.R,
        KeyEvent.KEYCODE_BUTTON_L2 to Pad.L2, KeyEvent.KEYCODE_BUTTON_R2 to Pad.R2,
        KeyEvent.KEYCODE_BUTTON_THUMBL to Pad.L3, KeyEvent.KEYCODE_BUTTON_THUMBR to Pad.R3,
        KeyEvent.KEYCODE_BUTTON_SELECT to Pad.SELECT, KeyEvent.KEYCODE_BUTTON_START to Pad.START,
        KeyEvent.KEYCODE_DPAD_UP to Pad.UP, KeyEvent.KEYCODE_DPAD_DOWN to Pad.DOWN,
        KeyEvent.KEYCODE_DPAD_LEFT to Pad.LEFT, KeyEvent.KEYCODE_DPAD_RIGHT to Pad.RIGHT,
        // A TV remote's middle button, as a controller's A.
        KeyEvent.KEYCODE_DPAD_CENTER to Pad.B,
    )

    /** A keyboard plays too: arrows, X and Z for A and B, S and A for X and Y, Enter and Shift for Start and Select. */
    private val keyboard = mapOf(
        KeyEvent.KEYCODE_X to Pad.A, KeyEvent.KEYCODE_Z to Pad.B, KeyEvent.KEYCODE_S to Pad.X, KeyEvent.KEYCODE_A to Pad.Y,
        KeyEvent.KEYCODE_Q to Pad.L, KeyEvent.KEYCODE_W to Pad.R, KeyEvent.KEYCODE_ENTER to Pad.START,
        KeyEvent.KEYCODE_SHIFT_RIGHT to Pad.SELECT,
    )

    fun watch() {
        val manager = KestrelApp.context.getSystemService(Context.INPUT_SERVICE) as InputManager
        manager.registerInputDeviceListener(object : InputManager.InputDeviceListener {
            override fun onInputDeviceAdded(id: Int) = look()
            override fun onInputDeviceChanged(id: Int) = look()
            override fun onInputDeviceRemoved(id: Int) {
                look()
                // A controller that ran out or was switched off mid-game: the game waits for the player.
                if (held.remove(id) != null) { seatsChanged++; Session.pause() }
            }
        }, null)
        look()
    }

    private fun look() { connected = phones.isNotEmpty() || InputDevice.getDeviceIds().any { id -> InputDevice.getDevice(id)?.let(::isController) == true } }

    fun isController(device: InputDevice) =
        !device.isVirtual && (device.supportsSource(InputDevice.SOURCE_GAMEPAD) || device.supportsSource(InputDevice.SOURCE_JOYSTICK))

    /** Whether the device has a touch screen at all: a TV doesn't, and gets no touch buttons. */
    val touchScreen: Boolean by lazy { KestrelApp.context.packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_TOUCHSCREEN) }

    fun isPadKey(event: KeyEvent) = KeyEvent.isGamepadButton(event.keyCode) || event.isFromSource(InputDevice.SOURCE_GAMEPAD) ||
        event.isFromSource(InputDevice.SOURCE_DPAD) || event.isFromSource(InputDevice.SOURCE_JOYSTICK)

    /** The first controller used is player 1, the next player 2, whatever order they were switched on in; from player 2 while touch is player 1. */
    private fun holder(device: Int) = held.getOrPut(device) {
        seatsChanged++
        Held((if (touchFirst) 1..3 else 0..3).firstOrNull { port -> held.values.none { it.port == port } } ?: 3)
    }

    /**
     * A game's "Touch controls for Player 1" (TouchPlayerOne): the touch buttons stay on screen and play as Player 1, and
     * the controllers move up a seat, from Player 2. Set as a game starts; off again when it ends.
     */
    var touchFirst by mutableStateOf(false)
        private set

    fun touchFirst(on: Boolean) {
        if (touchFirst == on) return
        touchFirst = on
        // Every seat lets go and moves up (or back down) one, in the same order; a fourth controller stays the fourth player.
        val order = held.values.sortedBy { it.port }
        for (port in order.map { it.port }.toSet()) Native.input(port, 0, 0, 0, 0, 0)
        order.forEachIndexed { i, pad -> pad.keys = 0; pad.sticks = 0; pad.axes.fill(0); pad.left = 0; pad.right = 0; pad.port = minOf(i + if (on) 1 else 0, 3) }
        seatsChanged++
        send(held.values.firstOrNull { it.port == 0 })
    }

    /** True when the key was for the game. */
    fun key(event: KeyEvent): Boolean {
        val code = event.keyCode
        val down = event.action == KeyEvent.ACTION_DOWN
        if (code == KeyEvent.KEYCODE_BUTTON_MODE) {
            if (down && event.repeatCount == 0) Session.pause()
            return true
        }
        val button = keys[code] ?: keyboard[code] ?: return false
        val pad = holder(event.deviceId)
        pad.keys = if (down) pad.keys or button else pad.keys and button.inv()
        // Start and Select together: the menu, on controllers that have no button for it.
        val menu = Pad.START or Pad.SELECT
        if ((pad.keys and menu) == menu) {
            pad.keys = 0
            send(pad)
            Session.pause()
        } else {
            send(pad)
            triggers(pad)
        }
        return true
    }

    fun motion(event: MotionEvent): Boolean {
        if (!event.isFromSource(InputDevice.SOURCE_JOYSTICK) || event.action != MotionEvent.ACTION_MOVE) return false
        val pad = holder(event.deviceId)
        fun axis(which: Int): Float {
            val value = event.getAxisValue(which)
            val still = event.device?.getMotionRange(which, event.source)?.flat ?: 0f
            return if (abs(value) <= maxOf(still, 0.08f)) 0f else value.coerceIn(-1f, 1f)
        }
        val x = axis(MotionEvent.AXIS_X)
        val y = axis(MotionEvent.AXIS_Y)
        val hatX = event.getAxisValue(MotionEvent.AXIS_HAT_X)
        val hatY = event.getAxisValue(MotionEvent.AXIS_HAT_Y)
        val triggerL = maxOf(event.getAxisValue(MotionEvent.AXIS_LTRIGGER), event.getAxisValue(MotionEvent.AXIS_BRAKE))
        val triggerR = maxOf(event.getAxisValue(MotionEvent.AXIS_RTRIGGER), event.getAxisValue(MotionEvent.AXIS_GAS))
        pad.axes[0] = (x * 32767).toInt()
        pad.axes[1] = (y * 32767).toInt()
        pad.axes[2] = (axis(MotionEvent.AXIS_Z) * 32767).toInt()
        pad.axes[3] = (axis(MotionEvent.AXIS_RZ) * 32767).toInt()
        // On a console steered with the d-pad, the left stick does that too.
        var sticks = 0
        val pressX = if (stick) 0f else x
        val pressY = if (stick) 0f else y
        if (pressX < -0.5f || hatX < -0.5f) sticks = sticks or Pad.LEFT
        if (pressX > 0.5f || hatX > 0.5f) sticks = sticks or Pad.RIGHT
        if (pressY < -0.5f || hatY < -0.5f) sticks = sticks or Pad.UP
        if (pressY > 0.5f || hatY > 0.5f) sticks = sticks or Pad.DOWN
        if (triggerL > 0.5f) sticks = sticks or Pad.L2
        if (triggerR > 0.5f) sticks = sticks or Pad.R2
        pad.sticks = sticks
        pad.left = (triggerL.coerceIn(0f, 1f) * 255f + 0.5f).toInt()
        pad.right = (triggerR.coerceIn(0f, 1f) * 255f + 0.5f).toInt()
        send(pad)
        triggers(pad)
        return true
    }

    private fun triggers(pad: Held) {
        val both = Pad.L2 or Pad.R2
        if (triggersRewind && ((pad.keys or pad.sticks) and both) == both) Session.openRewind()
    }

    /** The touch buttons, always player 1's. */
    fun touch(buttons: Int, x: Float = 0f, y: Float = 0f, x2: Float = 0f, y2: Float = 0f) {
        // This phone is another device's controller: its touch buttons go there.
        if (PadClient.active) return PadClient.touch(buttons, x, y, x2, y2)
        val across = (x * 32767).toInt()
        val down = (y * 32767).toInt()
        val across2 = (x2 * 32767).toInt()
        val down2 = (y2 * 32767).toInt()
        if (buttons == touch && across == touchX && down == touchY && across2 == touchX2 && down2 == touchY2) return
        latched = latched xor (buttons and touch.inv() and hold)
        touch = buttons
        touchX = across
        touchY = down
        touchX2 = across2
        touchY2 = down2
        send(held.values.firstOrNull { it.port == 0 })
    }

    /** The touch buttons held now (a combo button holds all of its buttons). */
    val touching get() = touch

    /** Where a finger is on the picture, in screen pixels, or null when it lifts. */
    fun point(at: Offset?) = Native.pointer(at?.x ?: 0f, at?.y ?: 0f, at != null)

    private fun send(pad: Held?) {
        val port = pad?.port ?: 0
        var buttons = meaning((pad?.keys ?: 0) or (pad?.sticks ?: 0)) or if (port == 0) (touch and hold.inv()) or latched else 0
        fast(port, buttons and Pad.FAST != 0)
        replay(port, buttons and Pad.REPLAY != 0)
        buttons = buttons and Pad.FAST.inv() and Pad.REPLAY.inv()
        if (analogTriggers) {
            // The depth the game is given: the trigger's own, or all the way when L2 or R2 is pressed some other way.
            buttons = buttons and 0xFFFF
            val left = if (buttons and Pad.L2 != 0) 255 else pad?.left ?: 0
            val right = if (buttons and Pad.R2 != 0) 255 else pad?.right ?: 0
            buttons = buttons or (left shl 16) or (right shl 24)
        }
        val thumb = port == 0 && (touchX != 0 || touchY != 0)
        val x = if (thumb) touchX else pad?.axes?.get(0) ?: 0
        val y = if (thumb) touchY else pad?.axes?.get(1) ?: 0
        val thumb2 = port == 0 && (touchX2 != 0 || touchY2 != 0)
        val x2 = if (thumb2) touchX2 else pad?.axes?.get(2) ?: 0
        val y2 = if (thumb2) touchY2 else pad?.axes?.get(3) ?: 0
        if (port == 0) first = intArrayOf(buttons, x, y, x2, y2)
        Native.input(port, buttons, x, y, x2, y2)
    }

    /** The players holding a button mapped to fast forward, a bit each: the game goes fast while any does. */
    private var fasting = 0

    private fun fast(port: Int, on: Boolean) {
        val next = if (on) fasting or (1 shl port) else fasting and (1 shl port).inv()
        if ((next != 0) != (fasting != 0)) Session.holdFast(next != 0)
        fasting = next
    }

    /** The players holding a button mapped to Save the last 30 seconds, a bit each: it saves once each time one is pressed. */
    private var replaying = 0

    private fun replay(port: Int, on: Boolean) {
        val bit = 1 shl port
        if (on && replaying and bit == 0 && Replay.held) Session.saveReplay()
        replaying = if (on) replaying or bit else replaying and bit.inv()
    }

    /** Lets go of everything: nothing stays pressed while the menu is open or when the next game starts. */
    fun release() {
        touch = 0
        touchX = 0
        touchY = 0
        touchX2 = 0
        touchY2 = 0
        latched = 0
        if (fasting != 0) {
            fasting = 0
            Session.holdFast(false)
        }
        replaying = 0
        held.values.forEach { it.keys = 0; it.sticks = 0; it.axes.fill(0); it.left = 0; it.right = 0 }
        point(null)
        first = IntArray(5)
        for (port in 0..3) Native.input(port, 0, 0, 0, 0, 0)
    }
}
