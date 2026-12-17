package com.samgoldsteinm.kestrellab.emulation

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Handler
import android.os.HandlerThread
import com.samgoldsteinm.kestrellab.KestrelApp
import com.samgoldsteinm.kestrellab.library.Game
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2

/**
 * The Wii Remote's motion, as on the iPhone (WiiPhoneMotion): Player 1's Remote tilts and turns with this device, held
 * flat with its top edge pointing at the TV, and its pointer can follow where that edge points; a phone joined as a
 * controller (PhonePads) moves its own player's Remote. Chosen for each game (GameChoices.wiiMotion, wiiAim,
 * wiiMotionPlus, wiiGestures), never in an online room. Dolphin asks which players' Remotes have sensors as each one's
 * controller is set (host.cpp), so a change is made by setting the controller again; a Remote without sensors tilts with
 * a stick, as before.
 */
object WiiMotion {
    const val G = 9.80665f
    private const val RADIANS = 0.017453292f
    private const val TURN = 6.2831855f

    /**
     * Where a device points, as a spot on the game's picture: turning it 25 degrees reaches the picture's side, tipping its
     * top edge 15 degrees its top or bottom, from the way it pointed when aiming began or the player recentred. Smoothed,
     * and a steady hand's tremor held still, as on the iPhone. Also used by this phone as another device's controller.
     */
    class Aim {
        private var reference: FloatArray? = null
        @Volatile private var recentre = true
        private var smoothed: FloatArray? = null
        private var shown: FloatArray? = null

        /** The next reading becomes the middle of the picture. */
        fun recenter() { recentre = true }

        /** From a rotation vector (Android's game rotation vector): x and y from 0 to 1 across and down the picture. */
        fun spot(rotation: FloatArray): FloatArray {
            val m = FloatArray(9)
            SensorManager.getRotationMatrixFromVector(m, rotation)
            // The top edge, the device's y axis, in the world's: the matrix's middle column. Turning the device about that
            // edge moves nothing, so only where it points counts, however the device is twisted.
            return spotAt(atan2(m[1], m[4]), asin(m[7].coerceIn(-1f, 1f)))
        }

        /** From where the top edge points: its heading (radians, growing to the right) and how far it is tipped up. */
        fun spotAt(heading: Float, pitch: Float): FloatArray {
            val from = reference
            if (from == null || recentre) {
                reference = floatArrayOf(heading, pitch)
                recentre = false
                smoothed = null
                shown = null
            }
            val start = reference!!
            var turn = heading - start[0]
            if (turn > TURN / 2) turn -= TURN else if (turn < -TURN / 2) turn += TURN
            val tilt = pitch - start[1]
            val target = floatArrayOf((0.5f + 0.5f * turn / YAW).coerceIn(0f, 1f), (0.5f - 0.5f * tilt / PITCH).coerceIn(0f, 1f))
            val soft = smoothed?.let { floatArrayOf(it[0] + (target[0] - it[0]) * SMOOTHING, it[1] + (target[1] - it[1]) * SMOOTHING) } ?: target
            smoothed = soft
            val out = shown?.copyOf() ?: soft.copyOf()
            for (axis in 0..1) {
                val move = soft[axis] - out[axis]
                if (abs(move) > DEAD) out[axis] += move - if (move > 0) DEAD else -DEAD
            }
            shown = out
            return out
        }

        private companion object {
            const val YAW = 25f * RADIANS
            const val PITCH = 15f * RADIANS
            const val SMOOTHING = 0.35f
            const val DEAD = 0.004f
        }
    }

    /** A device's accelerometer, gyroscope and rotation, read on a thread of their own while wanted. */
    class DeviceSensors(private val take: (type: Int, values: FloatArray) -> Unit) : SensorEventListener {
        private var thread: HandlerThread? = null
        private var listening: Set<Int> = emptySet()
        private val manager get() = KestrelApp.context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager

        /** Whether the device has what aiming takes. */
        val canAim: Boolean get() = manager?.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR) != null
        val canMove: Boolean get() = manager?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) != null

        @Synchronized fun want(motion: Boolean, rotation: Boolean) {
            val wanted = buildSet {
                if (motion) { add(Sensor.TYPE_ACCELEROMETER); add(Sensor.TYPE_GYROSCOPE) }
                if (rotation) add(Sensor.TYPE_GAME_ROTATION_VECTOR)
            }
            if (wanted == listening) return
            val sensors = manager ?: return
            sensors.unregisterListener(this)
            listening = wanted
            if (wanted.isEmpty()) { thread?.quitSafely(); thread = null; return }
            val reader = thread ?: HandlerThread("motion").also { it.start(); thread = it }
            for (type in wanted) sensors.getDefaultSensor(type)?.let { sensors.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME, Handler(reader.looper)) }
        }

        fun stop() = want(motion = false, rotation = false)

        companion object {
            /** The self-test's stand-in readings only: the device's own are left out while it feeds them. */
            @Volatile var standIn = false
        }

        override fun onSensorChanged(event: SensorEvent) { if (!standIn) take(event.sensor.type, event.values) }
        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
    }

    // ---- This device, for the game played here ---------------------------------------------------------------------

    private var game: Game? = null
    private var wii = WiiController.Nunchuk
    /** The controller Dolphin was given, the players whose Remotes move, and whether the sticks swing. */
    private var device = 0
    private var mask = 0
    private var gestures = false
    /** The players (ports) whose phone sends its motion. Main thread. */
    private val phones = mutableSetOf<Int>()
    @Volatile private var running = false
    @Volatile private var aiming = false
    @Volatile private var moving = false
    private val aim = Aim()
    private val accel = floatArrayOf(0f, 0f, G)
    private val turn = FloatArray(3)
    private val sensors = DeviceSensors(::feed)

    /** Where this device last aimed, for the self-test: x and y from 0 to 1, or null. */
    @Volatile var aimed: FloatArray? = null
        private set

    /** This device aims the pointer in the game being played. */
    val aimsHere: Boolean get() = aiming

    /**
     * Before a Wii game starts: the controller it is given, and which players' Remotes move by sensors from its start. In a
     * room nothing moves and there is no MotionPlus, so that every device plays alike.
     */
    fun prepare(game: Game, wii: WiiController, room: Boolean): Int {
        stop()
        val own = GameSettings[game]
        this.wii = wii
        this.game = if (room) null else game
        device = wii.device(own.wiiMotionPlus && !room)
        mask = if (!room && own.wiiMotion) 1 else 0
        gestures = !room && own.wiiGestures && wii == WiiController.Nunchuk
        Native.moving(mask)
        return device
    }

    /** The options a Wii game starts with: the sticks' swing, and the pointer by stick (1) or by finger or aim (2). */
    fun options(game: Game, room: Boolean, stickAims: Boolean): Map<String, String> {
        val own = GameSettings[game]
        val swings = !room && own.wiiGestures
        val aims = !room && own.wiiMotion && own.wiiAim
        return mapOf("dolphin_swing_modifier" to if (swings) "None" else "Disabled",
            "dolphin_ir_mode" to if (stickAims && !swings && !aims) "1" else "2")
    }

    /** The game's choices into effect, as it starts and whenever they change. Main thread. */
    fun apply(stickAims: Boolean) {
        val game = game ?: return
        val own = GameSettings[game]
        val nextDevice = wii.device(own.wiiMotionPlus)
        val nextMask = (if (own.wiiMotion) 1 else 0) or phones.filter { it != 0 || !own.wiiMotion }.fold(0) { all, port -> all or (1 shl port) }
        if (nextMask != mask || nextDevice != device) {
            val changed = mask xor nextMask
            val all = nextDevice != device
            mask = nextMask
            device = nextDevice
            Native.moving(mask)
            for (port in 0..3) if ((all && (port < 2 || port in phones)) || ((changed shr port) and 1) != 0) Native.device(port, device)
        }
        val swings = own.wiiGestures && wii == WiiController.Nunchuk
        val aims = own.wiiMotion && own.wiiAim
        if (swings != gestures || aims != aiming) {
            Native.option("dolphin_swing_modifier", if (swings) "None" else "Disabled")
            Native.option("dolphin_ir_mode", if (stickAims && !swings && !aims) "1" else "2")
        }
        gestures = swings
        if (aims && !aiming) aim.recenter()
        aiming = aims
        moving = own.wiiMotion
        if (!aims) aimed = null
        listen()
    }

    private fun listen() {
        val on = game != null
        // Aiming goes on while the game is paused, so the pause menu's Recenter has a reading to take.
        sensors.want(motion = on && moving && running, rotation = on && aiming)
    }

    fun resume() { running = true; listen() }
    fun pause() { running = false; listen() }

    fun stop() {
        game = null
        running = false
        aiming = false
        moving = false
        aimed = null
        phones.clear()
        sensors.stop()
        if (mask != 0) { mask = 0; Native.moving(0) }
    }

    /** The pause menu's Recenter: where this device points now becomes the middle of the picture. */
    fun recenter() = aim.recenter()

    /** A reading of this device's sensors, or a stand-in's (the self-test). Values as Android gives them. */
    fun feed(type: Int, values: FloatArray) {
        when (type) {
            Sensor.TYPE_ACCELEROMETER -> { for (i in 0..2) accel[i] = values[i]; return }
            Sensor.TYPE_GYROSCOPE -> {
                for (i in 0..2) turn[i] = values[i]
                if (!moving || !running) return
                // Dolphin's axes, as the iPhone gives them: its acceleration is the device's the other way round, in g.
                Native.motionAt(0, -accel[0] / G, -accel[1] / G, accel[2] / G, -turn[0], -turn[1], turn[2])
            }
            Sensor.TYPE_GAME_ROTATION_VECTOR -> {
                if (!aiming) return
                val spot = aim.spot(values)
                aimed = spot
                if (running && Session.liningUp == null) Native.aim(spot[0], spot[1])
            }
        }
    }

    /**
     * A phone's motion, as Kestrel Lab on an iPhone or an Android sends it: turning in degrees a second and acceleration
     * with gravity in g, in the phone's own axes the iPhone's way. For the player it plays as (port). Main thread.
     */
    fun phone(port: Int, turning: FloatArray, acceleration: FloatArray) {
        val game = game ?: return
        if (port !in 0..3) return
        if (port == 0 && GameSettings[game].wiiMotion) return
        Native.motionAt(port, acceleration[0], acceleration[1], -acceleration[2], -turning[0] * RADIANS, -turning[1] * RADIANS, turning[2] * RADIANS)
        if (phones.add(port)) apply(Pads.connected && !PhonePads.aims)
    }

    /** That phone has gone, or plays as another player now. Main thread. */
    fun phoneGone(port: Int) {
        if (phones.remove(port)) apply(Pads.connected && !PhonePads.aims)
    }
}
