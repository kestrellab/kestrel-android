package com.samgoldsteinm.kestrellab.library

import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color

/**
 * Every console this version plays, in release order. `id` is the iPhone app's name for it: libraries and saves moved
 * between devices depend on the two agreeing. `core` names the emulator's library (lib<core>_libretro.so).
 */
enum class GameSystem(
    val id: String,
    val label: String,
    val tag: String,
    val core: String,
    val extensions: Set<String>,
    /** Width over height of its boxes. */
    val boxAspect: Float,
    private val hueIndex: Int,
    val coverCollection: String,
    val year: Int,
    /** Emulator options set for this console; everything else stays at the core's default. */
    val options: Map<String, String> = emptyMap(),
) {
    Nes("nes", "NES", "NES", "mesen", setOf("nes", "unf", "unif"), 0.71f, 0,
        "Nintendo_-_Nintendo_Entertainment_System", 1983),
    Genesis("genesis", "Genesis", "GEN", "clownmdemu", setOf("md", "gen", "smd", "bin"), 0.71f, 2,
        "Sega_-_Mega_Drive_-_Genesis", 1988),
    GameBoy("gb", "Game Boy", "GB", "mgba", setOf("gb"), 1f, 3, "Nintendo_-_Game_Boy", 1989),
    Snes("snes", "Super NES", "SNES", "mesens", setOf("sfc", "smc", "swc", "fig"), 1.4f, 1,
        "Nintendo_-_Super_Nintendo_Entertainment_System", 1990),
    GameBoyColor("gbc", "Game Boy Color", "GBC", "mgba", setOf("gbc"), 1f, 4, "Nintendo_-_Game_Boy_Color", 1998),
    GameBoyAdvance("gba", "Game Boy Advance", "GBA", "mgba", setOf("gba"), 1f, 7, "Nintendo_-_Game_Boy_Advance", 2001);

    private val hue: Float get() = 0.47f + 0.48f * hueIndex / 17f

    /** The console's own colours, behind games that have no cover. */
    val gradient: Brush
        get() = Brush.linearGradient(listOf(hsb(hue, 0.62f, 1f), hsb(hue + 0.07f, 0.86f, 0.50f)))
    val colour: Color get() = hsb(hue + 0.03f, 0.75f, 0.75f)

    companion object {
        fun of(id: String) = entries.firstOrNull { it.id == id }
        fun forExtension(extension: String) = entries.firstOrNull { extension in it.extensions }

        /** Games of consoles that are coming later: counted when a folder is added, so nothing goes missing silently. */
        val comingLater = setOf("cue", "chd", "iso", "n64", "z64", "v64", "nds", "dsi", "cso", "pbp", "3ds", "cci", "cia", "gdi",
            "cdi", "rvz", "wbfs", "gcm", "gcz", "ciso", "wad", "xci", "nsp", "wua", "wux", "vpk", "sms", "gg", "sg", "pce", "a26",
            "a52", "a78", "lnx", "j64", "vb", "ngp", "ngc", "ws", "wsc", "min", "32x", "fds", "d64", "adf", "tap", "tzx")

        private fun hsb(h: Float, s: Float, v: Float) = Color.hsv(((h % 1f) + 1f) % 1f * 360f, s, v)
    }
}
