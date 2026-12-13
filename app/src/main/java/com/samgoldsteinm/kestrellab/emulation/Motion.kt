package com.samgoldsteinm.kestrellab.emulation

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.view.Surface
import android.view.WindowManager
import com.samgoldsteinm.kestrellab.KestrelApp
import com.samgoldsteinm.kestrellab.library.GameSystem

/**
 * The device's tilt and turn, for consoles with a motion sensor (the 3DS). On only while such a game is playing.
 * The axes are turned as Azahar's own Android app turns them (ndk_motion.cpp): the 3DS's Y comes out of the screen,
 * and its X and Z follow how the device is held. Acceleration goes in g, the wrong way round as Azahar expects it;
 * turning in radians a second, which the core turns into degrees.
 */
object Motion : SensorEventListener {
    private var on = false
    private val accel = FloatArray(3) { if (it == 2) -1f else 0f }
    private val turn = FloatArray(3)

    fun wanted(system: GameSystem) = system == GameSystem.N3ds

    fun start(system: GameSystem) {
        if (on || !wanted(system)) return
        val sensors = KestrelApp.context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager ?: return
        sensors.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)?.let { sensors.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME) }
        sensors.getDefaultSensor(Sensor.TYPE_GYROSCOPE)?.let { sensors.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME) }
        on = true
    }

    fun stop() {
        if (!on) return
        (KestrelApp.context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager)?.unregisterListener(this)
        on = false
        Native.motion(0f, 0f, -1f, 0f, 0f, 0f)
    }

    @Suppress("DEPRECATION")
    private fun rotation() = (KestrelApp.context.getSystemService(Context.WINDOW_SERVICE) as WindowManager).defaultDisplay.rotation

    /** The phone's axes (x right, y up the screen, z out of it) to the 3DS's, for the way the screen is turned. */
    private fun turned(x: Float, y: Float, z: Float, out: FloatArray, scale: Float) {
        val (ox, oz) = when (rotation()) {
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
