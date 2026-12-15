package com.samgoldsteinm.kestrellab.emulation

/**
 * Watches a game's speed while a screen effect is on, so the player can be offered to turn the effect off when the game
 * can't keep full speed (as on the iPhone). Fed once a second. The first seconds after the game starts or carries on are
 * skipped (loading is slow on its own), and so is any second that isn't counted (no effect, fast-forward, online), which
 * also starts the count again. Nothing of Android in it, for the unit tests.
 */
class EffectWatch {
    companion object {
        /** Below this share of full speed a second counts as slow. */
        const val SLOW_SHARE = 0.9f
        /** Slow seconds in a row before the notice. */
        const val SLOW_SECONDS = 8
        /** Seconds skipped at first. */
        const val WARM_UP = 10
    }

    private var played = 0
    private var slow = 0

    /** One second's frames. True on the second that completes a slow run: the notice is due. */
    fun record(measured: Float, full: Float, counting: Boolean): Boolean {
        if (!counting || full <= 0f) { slow = 0; return false }
        played++
        if (played <= WARM_UP) return false
        slow = if (measured < full * SLOW_SHARE) slow + 1 else 0
        return slow == SLOW_SECONDS
    }
}
