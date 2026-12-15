package com.samgoldsteinm.kestrellab.emulation

import com.samgoldsteinm.kestrellab.library.GameSystem

/**
 * How the DS's and 3DS's two screens are arranged. Their emulators lay the two out in one picture themselves (melonDS's
 * melonds_screen_layout, Azahar's citra_layout_option and citra_swap_screen), and take a finger on that picture to the
 * touch screen wherever it is, so the app only says which arrangement: a touch always lands on the right screen.
 */
enum class ScreenLayout(val label: String, val detail: String) {
    Automatic("Automatic", "Stacked; the 3DS held sideways shows its top screen large, the touch screen small beside it."),
    Stacked("Stacked", "The top screen above the touch screen."),
    SideBySide("Side by side", "The two screens side by side, the same size."),
    BigAndSmall("One big, one small", "The top screen large, the touch screen small beside it."),
    OneScreen("One screen", "Only the top screen. Swap screens to see and touch the touch screen.");

    fun next() = entries[(ordinal + 1) % entries.size]
}

/** Where the touch screen is in the picture, in shares of its width and height. */
data class Area(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    fun contains(x: Float, y: Float) = x >= left && x < right && y >= top && y < bottom
}

object DualScreens {
    /** The arrangement as the emulator's options. `wide`: the picture's space is wider than it is tall. */
    fun options(system: GameSystem, layout: ScreenLayout, swapped: Boolean, wide: Boolean): Map<String, String> = when (system) {
        GameSystem.Ds -> {
            val (one, other) = when (layout) {
                ScreenLayout.Automatic, ScreenLayout.Stacked -> "Top/Bottom" to "Bottom/Top"
                ScreenLayout.SideBySide -> "Left/Right" to "Right/Left"
                ScreenLayout.BigAndSmall -> "Hybrid Top" to "Hybrid Bottom"
                ScreenLayout.OneScreen -> "Top Only" to "Bottom Only"
            }
            // In the big-and-small layout the small screen shows the other one, so each is shown once.
            mapOf("melonds_screen_layout" to if (swapped) other else one, "melonds_hybrid_small_screen" to if (swapped) "Top" else "Bottom")
        }
        GameSystem.N3ds -> mapOf("citra_layout_option" to when (layout) {
            ScreenLayout.Automatic -> if (wide) "large_screen" else "default"
            ScreenLayout.Stacked -> "default"
            ScreenLayout.SideBySide -> "side_by_side"
            ScreenLayout.BigAndSmall -> "large_screen"
            ScreenLayout.OneScreen -> "single_screen"
        }, "citra_swap_screen" to if (swapped) "Bottom" else "Top")
        else -> emptyMap()
    }

    /**
     * Where the DS's touch screen is in melonDS's picture for these options (its screenlayout.cpp, with no gap and its
     * hybrid ratio of 2), or null when it isn't shown. The emulator itself takes a finger there to the touch screen.
     */
    fun dsTouchScreen(options: Map<String, String>): Area? = when (options["melonds_screen_layout"]) {
        "Top/Bottom" -> Area(0f, 0.5f, 1f, 1f)
        "Bottom/Top" -> Area(0f, 0f, 1f, 0.5f)
        "Left/Right" -> Area(0.5f, 0f, 1f, 1f)
        "Right/Left" -> Area(0f, 0f, 0.5f, 1f)
        "Bottom Only" -> Area(0f, 0f, 1f, 1f)
        // 256 × 2 for the big screen, 256 for the small one and 4 between: 772 by 384.
        "Hybrid Top" -> if (options["melonds_hybrid_small_screen"] == "Bottom") Area(513f / 772, 0.5f, 769f / 772, 1f) else null
        "Hybrid Bottom" -> Area(0f, 0f, 512f / 772, 1f)
        else -> null
    }

    /** Whether the touch screen shows, so a finger can reach it. */
    fun touchShown(system: GameSystem, layout: ScreenLayout, swapped: Boolean): Boolean =
        layout != ScreenLayout.OneScreen || swapped || system !in setOf(GameSystem.Ds, GameSystem.N3ds)
}
