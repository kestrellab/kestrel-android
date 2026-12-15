package com.samgoldsteinm.kestrellab.emulation

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.samgoldsteinm.kestrellab.Prefs
import com.samgoldsteinm.kestrellab.library.Game
import com.samgoldsteinm.kestrellab.library.GameSystem

/**
 * Where the player moved the game's picture and how far they zoomed it (pause menu, Adjust picture). The move is a share
 * of the space the picture is shown in, so it still fits after a change of skin or screen; the zoom is relative to the
 * picture's usual size there. Kept per game, upright and sideways apart.
 */
data class PicturePlacement(val x: Float = 0f, val y: Float = 0f, val zoom: Float = 1f) {
    val isIdentity: Boolean get() = this == IDENTITY

    /** The zoom kept in range, and at least a tenth of the picture on screen. */
    fun clamped(): PicturePlacement {
        val z = zoom.coerceIn(ZOOM.start, ZOOM.endInclusive)
        val reach = 0.4f + z / 2
        return PicturePlacement(x.coerceIn(-reach, reach), y.coerceIn(-reach, reach), z)
    }

    /** Settles on centred, on the usual size and on the size that fills the space, when close to them. */
    fun snapped(fillZoom: Float?): PicturePlacement {
        var z = zoom
        for (target in listOfNotNull(1f, fillZoom?.takeIf { it > 1.01f })) if (kotlin.math.abs(z - target) < 0.04f * target) z = target
        return PicturePlacement(if (kotlin.math.abs(x) < 0.015f) 0f else x, if (kotlin.math.abs(y) < 0.015f) 0f else y, z)
    }

    fun write() = "$x,$y,$zoom"

    companion object {
        val IDENTITY = PicturePlacement()
        val ZOOM = 0.5f..3f

        fun read(text: String?): PicturePlacement? = text?.split(',')?.mapNotNull { it.toFloatOrNull() }?.takeIf { it.size == 3 }
            ?.let { PicturePlacement(it[0], it[1], it[2]).clamped() }?.takeIf { !it.isIdentity }

        /** The zoom at which a picture of this shape, fitted to a space of this size, covers it exactly. */
        fun fillZoom(aspect: Float, width: Float, height: Float): Float? {
            if (!aspect.isFinite() || aspect <= 0f || width <= 1f || height <= 1f) return null
            val w = minOf(width, height * aspect)
            val h = w / aspect
            return maxOf(width / w, height / h).coerceAtMost(ZOOM.endInclusive)
        }
    }
}

/** Adjust picture, while the player moves and zooms the picture over the paused game; and the placement shown. Main thread. */
object PictureAdjust {
    /** The game whose picture is being adjusted; null when none is. */
    var editing by mutableStateOf<Game?>(null)
        private set
    /** The placement being made, in the orientation the device is held in. */
    var current by mutableStateOf(PicturePlacement.IDENTITY)
        private set
    private var sideways = false
    /** The picture's space, in pixels, as last laid out: drags are turned into shares of it. */
    var width = 1f
        private set
    var height = 1f
        private set

    /** What the picture is shown with: the one being made, or the game's own. */
    fun placement(game: Game, landscape: Boolean): PicturePlacement =
        if (editing?.id == game.id && sideways == landscape) current
        else GameSettings[game].let { if (landscape) it.pictureSideways else it.pictureUpright } ?: PicturePlacement.IDENTITY

    fun space(width: Int, height: Int) {
        if (width > 1 && height > 1) { this.width = width.toFloat(); this.height = height.toFloat() }
    }

    fun begin(game: Game, landscape: Boolean) {
        sideways = landscape
        current = placement(game, landscape)
        editing = game
        Session.applyArea()
    }

    /** Saved for this game in this orientation, or back to where it was. */
    fun finish(save: Boolean) {
        val game = editing ?: return
        val made = current
        editing = null
        if (save) GameSettings.change(game) { if (sideways) copy(pictureSideways = made.takeIf { !it.isIdentity }) else copy(pictureUpright = made.takeIf { !it.isIdentity }) }
        else Session.applyArea()
    }

    /** The pause menu's Reset picture: upright and sideways, saved at once. */
    fun resetAll(game: Game) = GameSettings.change(game) { copy(pictureUpright = null, pictureSideways = null) }

    private var origin = PicturePlacement.IDENTITY

    /** Fingers came down: what they do is measured from here, so snapping never eats small moves. */
    fun gestureStart() { origin = current }

    /** The fingers' whole move so far, in pixels, and their whole pinch. */
    fun gesture(x: Float, y: Float, zoomBy: Float) = set(PicturePlacement(origin.x + x / width, origin.y + y / height, origin.zoom * zoomBy))

    /** Moves by shares of the space, and zooms by a factor. */
    fun nudge(dx: Float = 0f, dy: Float = 0f, zoomBy: Float = 1f) = set(current.copy(x = current.x + dx, y = current.y + dy, zoom = current.zoom * zoomBy))

    fun reset() = set(PicturePlacement.IDENTITY)

    private fun set(next: PicturePlacement) {
        current = next.clamped().snapped(null)
        Session.applyArea()
    }
}

/** Ambient glow, as on the iPhone: the game's own colours, blurred and dimmed, fill the bars around the picture. */
object AmbientGlow {
    /** Consoles whose picture leaves bars on a phone, whose emulators leave time for the glow. */
    val systems = setOf(GameSystem.Nes, GameSystem.Snes, GameSystem.GameBoy, GameSystem.GameBoyColor, GameSystem.GameBoyAdvance, GameSystem.N64, GameSystem.Psp)

    fun on(system: GameSystem) = Prefs.ambientGlow && system in systems
}
