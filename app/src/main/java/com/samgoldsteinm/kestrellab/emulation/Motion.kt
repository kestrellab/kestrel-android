package com.samgoldsteinm.kestrellab.emulation

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build
import android.view.InputDevice
import android.view.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import android.view.WindowManager
import com.samgoldsteinm.kestrellab.KestrelApp
import com.samgoldsteinm.kestrellab.library.GameSystem

/**
 * The 3DS's tilt and turn, for consoles with a motion sensor (the 3DS). On only while such a game is playing. As on the
 * iPhone (HandheldMotion), they come from Player 1's controller when it has motion sensors (a DualSense or DualShock 4,
 * from Android 12), otherwise from this device, which is then held like the console. Motion can be turned off in the
 * pause menu: the console then lies still.
 * The axes are turned as Azahar's own Android app turns them (ndk_motion.cpp): the 3DS's Y comes out of the screen,
 * and its X and Z follow how the device is held; a controller is held as a phone upright, whatever the screen does.
 * Acceleration goes in g, the wrong way round as Azahar expects it; turning in radians a second, which the core turns
 * into degrees.
 */
object Motion : SensorEventListener {
    /** Where the readings come from. */
    enum class Source(val label: String) { Controller("Your controller"), Device("This device") }

    private var on = false
    private var listening: SensorManager? = null
    private val accel = FloatArray(3) { if (it == 2) -1f else 0f }
    private val turn = FloatArray(3)

    private val store by lazy { KestrelApp.context.getSharedPreferences("motion", Context.MODE_PRIVATE) }

    /** The pause menu's Motion switch, kept for every 3DS game. */
    var enabled: Boolean
        get() = enabledState
        set(value) { enabledState = value; store.edit().putBoolean("on", value).apply() }
    private var enabledState by mutableStateOf(true)
    private var read = false

    /** Where the readings come from now, or null while no 3DS game is moving. */
    var source by mutableStateOf<Source?>(null)
        private set

    fun wanted(system: GameSystem) = system == GameSystem.N3ds

    /** Player 1's controller's own sensors, where Android reaches them (12 and later). */
    private fun controllerSensors(): SensorManager? {
        if (Build.VERSION.SDK_INT < 31) return null
        val id = Pads.seats().firstOrNull { it.player == 1 }?.id ?: return null
        val manager = InputDevice.getDevice(id)?.sensorManager ?: return null
        return manager.takeIf { it.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) != null || it.getDefaultSensor(Sensor.TYPE_GYROSCOPE) != null }
    }

    /** Starts the readings for a 3DS game, from Player 1's controller or this device; again on each resume, as Player 1 may have changed. */
    fun start(system: GameSystem) {
        if (!wanted(system)) return
        if (!read) { read = true; enabledState = store.getBoolean("on", true) }
        if (on) stop()
        if (!enabledState) return
        val controller = runCatching { controllerSensors() }.getOrNull()
        val sensors = controller ?: KestrelApp.context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager ?: return
        sensors.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)?.let { sensors.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME) }
        sensors.getDefaultSensor(Sensor.TYPE_GYROSCOPE)?.let { sensors.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME) }
        listening = sensors
        source = if (controller != null) Source.Controller else Source.Device
        on = true
    }

    fun stop() {
        if (!on) return
        listening?.unregisterListener(this)
        listening = null
        source = null
        on = false
        Native.motion(0f, 0f, -1f, 0f, 0f, 0f)
    }

    /** What the pause menu says of it: off, or where it comes from. */
    fun describe(): String = if (!enabled) "Off" else when (source ?: runCatching { if (controllerSensors() != null) Source.Controller else Source.Device }.getOrDefault(Source.Device)) {
        Source.Controller -> "Controller"
        Source.Device -> "This device"
    }

    @Suppress("DEPRECATION")
    private fun rotation() = (KestrelApp.context.getSystemService(Context.WINDOW_SERVICE) as WindowManager).defaultDisplay.rotation

    /** The phone's axes (x right, y up the screen, z out of it) to the 3DS's, for the way the screen is turned. */
    private fun turned(x: Float, y: Float, z: Float, out: FloatArray, scale: Float) {
        val (ox, oz) = when (if (source == Source.Controller) Surface.ROTATION_0 else rotation()) {
            Surface.ROTATION_90 -> y to x
            Surface.ROTATION_180 -> x to -y
            Surface.ROTATION_270 -> -y to -x
            else -> -x to y
        }
        out[0] = ox * scale; out[1] = z * scale; out[2] = oz * scale
    }

    override fun onSensorChanged(event: SensorEvent) {
        val v = event.values
        when (event.sensor.type) {
            Sensor.TYPE_ACCELEROMETER -> turned(v[0], v[1], v[2], accel, -1f / SensorManager.GRAVITY_EARTH)
            Sensor.TYPE_GYROSCOPE -> turned(v[0], v[1], v[2], turn, 1f)
            else -> return
        }
        Native.motion(accel[0], accel[1], accel[2], turn[0], turn[1], turn[2])
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
}
