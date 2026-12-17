package com.samgoldsteinm.kestrellab.ui

import android.content.Context
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.snap
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.samgoldsteinm.kestrellab.Prefs

/**
 * Remove animations: Kestrel Lab's own switch (Settings › Display) or Android's (Settings › Accessibility). With either,
 * pages, menus, switches and the game shelf change at once, and the cards stand flat instead of turning in depth.
 */
object Motion {
    private var system by mutableStateOf(false)
    private var watching = false

    /** Android's own Remove animations is on: its animator scale is 0. */
    val systemStill: Boolean get() = system

    /** Nothing in the menus moves by itself. Compose state: what reads it changes when either switch does. */
    val still: Boolean get() = Prefs.removeAnimations || system

    fun watch(context: Context) {
        val resolver = context.applicationContext.contentResolver
        fun read() { system = runCatching { Settings.Global.getFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f }.getOrDefault(false) }
        read()
        if (watching) return
        watching = true
        resolver.registerContentObserver(Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE), false,
            object : ContentObserver(Handler(Looper.getMainLooper())) { override fun onChange(selfChange: Boolean) = read() })
    }
}

/** An animation, or a change at once while animations are removed. */
fun <T> moving(spec: FiniteAnimationSpec<T>): FiniteAnimationSpec<T> = if (Motion.still) snap() else spec
