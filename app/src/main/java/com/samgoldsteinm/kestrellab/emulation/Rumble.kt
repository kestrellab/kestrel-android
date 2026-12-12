package com.samgoldsteinm.kestrellab.emulation

import android.content.Context
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.view.InputDevice
import com.samgoldsteinm.kestrellab.KestrelApp
import com.samgoldsteinm.kestrellab.Prefs
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Shakes each player's controller when the game does; player 1 without one gets gentle taps from the device itself.
 * The emulator only notes what the game asked for, and this looks a few dozen times a second while a game runs.
 */
object Rumble {
    private var job: Job? = null
    /** The strength each player feels now, out of 255, and when it was last asked of the motor. */
    private val felt = IntArray(4)
    private val since = LongArray(4)

    fun start() {
        if (job?.isActive == true) return
        job = KestrelApp.scope.launch {
            while (isActive) {
                val all = Native.rumble()
                for (player in 0..3) {
                    val strong = (all shr (player * 16) and 255).toInt()
                    val weak = (all shr (player * 16 + 8) and 255).toInt()
                    val phone = Pads.phone(player)
                    if (phone != null) PhonePads.rumble(phone, strong / 255f * Prefs.rumbleStrength, weak / 255f * Prefs.rumbleStrength)
                    else feel(player, (maxOf(strong, weak * 2 / 3) * Prefs.rumbleStrength).toInt().coerceIn(0, 255))
                }
                delay(30)
            }
        }
    }

    fun stop() {
        job?.cancel()
        job = null
        for (player in 0..3) {
            val phone = Pads.phone(player)
            if (phone != null) PhonePads.rumble(phone, 0f, 0f) else feel(player, 0)
        }
    }

    private fun feel(player: Int, strength: Int) {
        val now = android.os.SystemClock.uptimeMillis()
        if (strength == 0 && felt[player] == 0) return
        val device = Pads.device(player)
        if (device == null && player != 0) return
        // A motor runs for a second at a time, so one that is never told to stop does so by itself.
        if (device != null && strength == felt[player] && now - since[player] < 800) return
        if (device == null && strength > 0 && now - since[player] < 260) return
        felt[player] = strength
        since[player] = now
        val motor = if (device == null) own else motor(device)
        if (motor == null || !motor.hasVibrator()) return
        runCatching {
            if (strength == 0) motor.cancel()
            else if (device == null) motor.vibrate(VibrationEffect.createOneShot(30, if (motor.hasAmplitudeControl()) (strength / 2).coerceAtLeast(1) else VibrationEffect.DEFAULT_AMPLITUDE))
            else motor.vibrate(VibrationEffect.createOneShot(1000, if (motor.hasAmplitudeControl()) strength else VibrationEffect.DEFAULT_AMPLITUDE))
        }
    }

    @Suppress("DEPRECATION")
    private fun motor(device: InputDevice): Vibrator =
        if (Build.VERSION.SDK_INT >= 31) device.vibratorManager.defaultVibrator else device.vibrator

    @Suppress("DEPRECATION")
    private val own: Vibrator? by lazy {
        if (Build.VERSION.SDK_INT >= 31) (KestrelApp.context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)?.defaultVibrator
        else KestrelApp.context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
    }
}
