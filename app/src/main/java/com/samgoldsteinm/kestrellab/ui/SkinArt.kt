package com.samgoldsteinm.kestrellab.ui

import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.core.content.res.ResourcesCompat
import com.samgoldsteinm.kestrellab.KestrelApp
import com.samgoldsteinm.kestrellab.R
import com.samgoldsteinm.kestrellab.emulation.Pad
import com.samgoldsteinm.kestrellab.emulation.WiiController
import com.samgoldsteinm.kestrellab.library.GameSystem
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/*
 * Drawing the console skins. Everything is drawn once, off the main thread, into bitmaps: the housing with every control
 * at rest, and for each control a small picture of it pressed. While playing, the touch layer only lays those bitmaps
 * down, so the housing costs nothing per frame and the emulator never waits for it.
 */

/** Layout units to pixels: where a part of a skin, or a piece of the full-screen overlay, lands on the screen. */
interface SkinMap {
    val scale: Float
    fun x(u: Float): Float
    fun y(u: Float): Float
    fun px(r: Rect) = Rect(x(r.left), y(r.top), x(r.right), y(r.bottom))
}

/** A skin placed on a screen: layout units to pixels, and the picture's own place, in pixels. */
class SkinPlacement(val layout: SkinLayout, val style: SkinStyle, override val scale: Float, val ox: Float, val oy: Float, val width: Int, val height: Int) : SkinMap {
    override fun x(u: Float) = ox + u * scale
    override fun y(u: Float) = oy + u * scale

    /** Where the game's picture goes: the screen's opening, on whole pixels so the opening and the picture agree exactly. */
    val picture: android.graphics.Rect = layout.window?.let {
        android.graphics.Rect(floor(x(it.left)).toInt(), floor(y(it.top)).toInt(), ceil(x(it.right)).toInt(), ceil(y(it.bottom)).toInt())
    } ?: android.graphics.Rect(0, 0, width, height)

    /** The MENU control, in pixels: tapping it pauses the game. */
    val menu: Rect? = layout.controls.firstOrNull { it.part == SkinPart.Menu }?.let { px(it.frame) }

    /** The Wii U's swap key, in pixels: tapping it shows the other screen. */
    val swap: Rect? = layout.controls.firstOrNull { it.part == SkinPart.Swap }?.let { px(it.frame) }

    /** The touch areas, from the very frames the art is drawn in. */
    fun touchLayout(): TouchLayout = skinTouch(layout) { this }
}

/**
 * The touch areas of a skin's controls, each where `map` puts it: the housing's own place, or a piece of the full-screen
 * overlay moved and sized on its own. They come from the very frames the art is drawn in.
 */
fun skinTouch(layout: SkinLayout, map: (SkinControl) -> SkinMap): TouchLayout {
    val keys = mutableListOf<TouchKey>()
    var dpad: Rect? = null
    val sticks = arrayOfNulls<TouchStick>(2)
    // The GameCube's A: its own area reaches halfway across the narrow gaps, and B and the beans keep out of it.
    val a = layout.controls.firstOrNull { layout.kind == SkinKind.GameCube && it.part == SkinPart.Face && it.label == "A" }
    val aMap = a?.let(map)
    val aCentre = a?.let { aMap!!.px(it.frame).center }
    val aReach = (a?.frame?.width ?: 0f) / 2 * (1 + CUBE_GAP / 2) * (aMap?.scale ?: 0f)
    for (control in layout.controls) {
        val m = map(control)
        val scale = m.scale
        val f = m.px(control.frame)
        when (control.part) {
            SkinPart.Face -> keys += if (control === a) TouchKey(control.button, control.label, f.center.x, f.center.y, aReach / 1.32f)
            else if (layout.bean(control)) skinBean(control.label, control.frame).let { b ->
                // The GameCube's beans: the curved shape itself, a little larger.
                TouchKey(control.button, control.label, f.center.x, f.center.y, f.height / 2,
                    bean = SkinBean(m.x(b.cx), m.y(b.cy), b.radius * scale, b.angle, b.half, b.thickness * scale), slack = 8 * scale,
                    except = aCentre, exceptR = aReach)
            } else if (a != null) TouchKey(control.button, control.label, f.center.x, f.center.y, max(f.width / 2, 22 * scale),
                except = aCentre, exceptR = aReach)
            else if (control.frame.width == control.frame.height)
                TouchKey(control.button, control.label, f.center.x, f.center.y, max(f.width / 2, 22 * scale))
                else TouchKey(control.button, control.label, f.center.x, f.center.y, f.height / 2,
                    box = Rect(f.left - 5 * scale, f.top - 5 * scale, f.right + 5 * scale, f.bottom + 5 * scale))
            SkinPart.Key -> {
                // Small keys get a finger-sized area, centred on them.
                val grow = max(6f, (40 - control.frame.height) / 2) * scale
                val wide = max(6f, (44 - control.frame.width) / 2) * scale
                keys += TouchKey(control.button, control.label, f.center.x, f.center.y, f.height / 2,
                    box = Rect(f.left - wide, f.top - grow, f.right + wide, f.bottom + grow))
            }
            SkinPart.Dpad -> dpad = f
            SkinPart.Stick -> sticks[control.stick] = TouchStick(f.center.x, f.center.y, f.width / 2)
            SkinPart.Menu, SkinPart.Swap -> {}
        }
    }
    val pad = dpad
    return TouchLayout(keys, pad?.center?.x ?: 0f, pad?.center?.y ?: 0f, (pad?.width ?: 0f) / 2, sticks[0], sticks[1], padReach = 1.3f)
}

/**
 * The skin for this console on a screen of `size` pixels, inside the part clear of the camera cutout. Null when the console
 * keeps the glass buttons.
 */
fun skinPlacement(system: GameSystem, look: String, size: Size, left: Float, right: Float, top: Float, aspect: Float?,
                  wii: WiiController? = null): SkinPlacement? {
    if (size.width <= 0 || size.height <= 0) return null
    val style = skinStyle(system, look, wii) ?: return null
    val wide = size.width > size.height
    val safe = Rect(left, top, size.width - right, size.height)
    val layout = skinLayout(system, wide, safe.size, aspect, wii) ?: return null
    val scale = min(safe.width / layout.size.width, safe.height / layout.size.height)
    val ox = safe.left + (safe.width - layout.size.width * scale) / 2
    val oy = safe.top + (safe.height - layout.size.height * scale) / 2
    return SkinPlacement(layout, style, scale, ox, oy, size.width.toInt(), size.height.toInt())
}

class Sprite(val image: ImageBitmap, val x: Float, val y: Float)
class StickCap(val stick: Int, val sprite: Sprite, val travel: Float)

/** A skin ready to draw: the housing, each control pressed, the d-pad in each direction and the stick tops. */
class SkinArt(val base: ImageBitmap, val presses: List<Pair<Int, Sprite>>, val dpad: Map<Int, Sprite>, val caps: List<StickCap>)

/** Lays the skin down: the only drawing done while playing. */
fun DrawScope.drawSkin(art: SkinArt, held: Int, lean: Offset, lean2: Offset) {
    drawImage(art.base)
    for ((bits, sprite) in art.presses) if (held and bits != 0) drawImage(sprite.image, Offset(sprite.x, sprite.y))
    if (art.dpad.isNotEmpty()) {
        var mask = 0
        if (held and Pad.UP != 0) mask = mask or UP
        if (held and Pad.DOWN != 0) mask = mask or DOWN
        if (held and Pad.LEFT != 0) mask = mask or LEFT
        if (held and Pad.RIGHT != 0) mask = mask or RIGHT
        if (mask and (UP or DOWN) == UP or DOWN) mask = mask and (UP or DOWN).inv()
        if (mask and (LEFT or RIGHT) == LEFT or RIGHT) mask = mask and (LEFT or RIGHT).inv()
        art.dpad[mask]?.let { drawImage(it.image, Offset(it.x, it.y)) }
    }
    for (cap in art.caps) {
        val l = if (cap.stick == 0) lean else lean2
        drawImage(cap.sprite.image, Offset(cap.sprite.x + l.x * cap.travel, cap.sprite.y + l.y * cap.travel))
    }
}

private const val UP = 1
private const val DOWN = 2
private const val LEFT = 4
private const val RIGHT = 8
private val directions = listOf(UP, DOWN, LEFT, RIGHT, UP or LEFT, UP or RIGHT, DOWN or LEFT, DOWN or RIGHT)

// ---- Rendering ------------------------------------------------------------------------------------------------------

/** Draws everything once. Slow enough to keep off the main thread; nothing in it runs again while playing. */
fun renderSkin(place: SkinPlacement): SkinArt {
    val l = place.layout
    val s = place.scale
    val art = Art(l, place.style)
    val bare = housing(place, art)

    val base = bare.copy(Bitmap.Config.ARGB_8888, true)
    val bc = Canvas(base)
    bc.translate(place.ox, place.oy)
    bc.scale(s, s)
    for (control in l.controls) if (control.part != SkinPart.Stick) art.control(bc, control, pressed = false, print = true)

    fun sprite(frame: Rect, grow: Float, clip: Path?, draw: (Canvas) -> Unit): Sprite {
        val r = frame.inflate(grow)
        val w = max(1, ceil(r.width * s).toInt())
        val h = max(1, ceil(r.height * s).toInt())
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val sc = Canvas(bitmap)
        // Pixel-aligned with the housing so the sprite sits exactly over it.
        val left = floor(place.x(r.left))
        val top = floor(place.y(r.top))
        sc.translate(-left, -top)
        if (clip != null) {
            // Under the control, the housing as it is without it, so the control at rest doesn't show through.
            sc.save()
            sc.translate(place.ox, place.oy)
            sc.scale(s, s)
            sc.clipPath(clip)
            sc.scale(1 / s, 1 / s)
            sc.translate(-place.ox, -place.oy)
            sc.drawBitmap(bare, 0f, 0f, null)
            sc.restore()
        }
        sc.translate(place.ox, place.oy)
        sc.scale(s, s)
        draw(sc)
        return Sprite(bitmap.asImageBitmap(), left, top)
    }

    val presses = mutableListOf<Pair<Int, Sprite>>()
    val dpad = mutableMapOf<Int, Sprite>()
    val caps = mutableListOf<StickCap>()
    for (control in l.controls) when (control.part) {
        SkinPart.Face, SkinPart.Key -> presses += control.button to sprite(control.frame, 12f, art.footprint(control)) {
            art.control(it, control, pressed = true, print = false)
        }
        SkinPart.Dpad -> for (mask in directions) dpad[mask] = sprite(control.frame, 12f, art.footprint(control)) { art.dpad(it, control.frame, mask) }
        SkinPart.Stick -> caps += StickCap(control.stick, sprite(control.frame, 10f, null) { art.stickCap(it, control) }, control.frame.width * 0.2f * s)
        SkinPart.Menu, SkinPart.Swap -> {}
    }
    bare.recycle()
    return SkinArt(base.asImageBitmap(), presses, dpad, caps)
}

/** The housing alone, with its opening: no controls. */
private fun housing(place: SkinPlacement, art: Art): Bitmap {
    val s = place.scale
    val bare = Bitmap.createBitmap(place.width, place.height, Bitmap.Config.ARGB_8888)
    val c = Canvas(bare)
    c.save()
    c.translate(place.ox, place.oy)
    c.scale(s, s)
    val screen = RectF(-place.ox / s, -place.oy / s, (place.width - place.ox) / s, (place.height - place.oy) / s)
    art.shell(c, screen)
    art.recesses(c)
    art.lens(c)
    c.restore()
    // The opening, on the very pixels the picture is given.
    c.drawRect(place.picture, Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR) })
    c.save()
    c.translate(place.ox, place.oy)
    c.scale(s, s)
    art.stamp(c)
    c.restore()
    return bare
}

/**
 * The skin at rest in one picture, drawn by the very code the game's touch controls use: a look's preview in the list of
 * looks. Slow enough to keep off the main thread.
 */
fun renderSkinPicture(place: SkinPlacement): ImageBitmap {
    val art = Art(place.layout, place.style)
    val picture = housing(place, art)
    val c = Canvas(picture)
    c.translate(place.ox, place.oy)
    c.scale(place.scale, place.scale)
    // As while playing: the controls, then the stick tops over them.
    for (control in place.layout.controls) if (control.part != SkinPart.Stick) art.control(c, control, pressed = false, print = true)
    for (control in place.layout.controls) if (control.part == SkinPart.Stick) art.stickCap(c, control)
    return picture.asImageBitmap()
}

private object Letters {
    private fun load(weight: Int): Typeface = runCatching {
        Typeface.create(ResourcesCompat.getFont(KestrelApp.context, R.font.nunito), weight, false)
    }.getOrDefault(Typeface.DEFAULT_BOLD)
    val heavy by lazy { load(900) }
    val bold by lazy { load(800) }
}

private const val WHITE = 0xFFFFFFFF.toInt()
private const val BLACK = 0xFF000000.toInt()
private fun lighter(colour: Int, t: Float) = mix(colour, WHITE or (colour and 0xFF000000.toInt()), t)
private fun darker(colour: Int, t: Float) = mix(colour, BLACK or (colour and 0xFF000000.toInt()), t)
private fun faded(colour: Int, alpha: Float) = (colour and 0xFFFFFF) or ((alpha.coerceIn(0f, 1f) * 255).toInt() shl 24)
private fun fill(colour: Int) = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = colour }
private fun stroke(colour: Int, width: Float) = fill(colour).apply { style = Paint.Style.STROKE; strokeWidth = width }
private fun vertical(top: Float, bottom: Float, vararg colours: Int) =
    Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = LinearGradient(0f, top, 0f, bottom, colours, null, Shader.TileMode.CLAMP) }
private fun Rect.join(o: Rect) = Rect(min(left, o.left), min(top, o.top), max(right, o.right), max(bottom, o.bottom))
private fun rectF(r: Rect) = RectF(r.left, r.top, r.right, r.bottom)

/** A soft shadow of `path`, `dy` below it. */
private fun shadow(c: Canvas, path: Path, blur: Float, dy: Float, alpha: Float) {
    c.save()
    c.translate(0f, dy)
    c.drawPath(path, fill(faded(BLACK, alpha)).apply { maskFilter = BlurMaskFilter(blur, BlurMaskFilter.Blur.NORMAL) })
    c.restore()
}

private fun text(c: Canvas, words: String, x: Float, y: Float, size: Float, colour: Int, heavy: Boolean = true, align: Paint.Align = Paint.Align.CENTER,
                 spacing: Float = 0.04f, halo: Boolean = false) {
    val paint = fill(colour).apply {
        typeface = if (heavy) Letters.heavy else Letters.bold
        textSize = size
        textAlign = align
        letterSpacing = spacing
        // Over the game's picture: a dark haze round the letters, so they read on bright scenes and dark ones.
        if (halo) setShadowLayer(2f, 0f, 0.5f, faded(BLACK, 0.85f))
    }
    // Centred on y, by the letters' own height.
    c.drawText(words, x, y - (paint.descent() + paint.ascent()) / 2, paint)
}

/** `bare`: the controls alone over the game's picture (Full view), without the holes in a housing they stand in. */
private class Art(val l: SkinLayout, val st: SkinStyle, val bare: Boolean = false) {
    val shell = st.shell[0]
    val deep = st.shell[1]
    val lum = luminance(shell)
    /** The dark of a hole in the housing. */
    val hollow = darker(mix(shell, deep, 0.5f), 0.3f + (1 - lum) * 0.1f)
    /** The GameCube's moulded plastic: glossier housing and buttons, unless the look picks its own finish. */
    val glossy = l.kind == SkinKind.GameCube && !st.translucent && !st.metallic

    /** A glossy part's highlight: a soft streak of light across its upper part, inside its outline. */
    fun gloss(c: Canvas, path: Path, strength: Float = 0.3f) {
        val box = RectF().also { path.computeBounds(it, true) }
        val streak = RectF(box.left + box.width() * 0.16f, box.top + box.height() * 0.05f, box.right - box.width() * 0.16f,
            box.top + box.height() * 0.42f)
        c.save()
        c.clipPath(path)
        c.drawOval(streak, vertical(streak.top, streak.bottom, faded(WHITE, strength), faded(WHITE, strength * 0.35f), faded(WHITE, 0f)))
        c.restore()
    }

    /** A small sharp spot of light, up and to the left, on a round glossy part. */
    fun specular(c: Canvas, cx: Float, cy: Float, r: Float) {
        val spot = RectF(cx - r * 0.5f, cy - r * 0.72f, cx - r * 0.08f, cy - r * 0.44f)
        c.drawOval(spot, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(spot.centerX(), spot.centerY(), spot.width() * 0.6f, intArrayOf(faded(WHITE, 0.6f), faded(WHITE, 0f)), null,
                Shader.TileMode.CLAMP)
        })
    }

    // ---- The housing ----

    fun shell(c: Canvas, screen: RectF) {
        if (st.translucent) resin(c, screen)
        else {
            c.drawRect(screen, vertical(screen.top, screen.bottom, lighter(shell, 0.05f), mix(shell, deep, 0.45f), deep))
            // A broad sheen from the upper left, as from a lamp over the player's shoulder.
            val sheen = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = RadialGradient(l.size.width * 0.28f, l.size.height * 0.1f, max(l.size.width, l.size.height) * 0.9f,
                    intArrayOf(faded(WHITE, if (st.metallic) 0.2f else 0.14f + lum * 0.06f), faded(WHITE, 0f)), null, Shader.TileMode.CLAMP)
            }
            c.drawRect(screen, sheen)
            if (st.metallic) brushed(c, screen)
            if (glossy) {
                // Moulded plastic: a soft band of light across the upper part, and deeper shading toward the edges.
                // Satin, not a mirror: a wide, soft band.
                val top = l.size.height * 0.02f
                val bottom = l.size.height * 0.42f
                c.drawRect(RectF(screen.left, top, screen.right, bottom),
                    vertical(top, bottom, faded(WHITE, 0f), faded(WHITE, 0.08f + lum * 0.04f), faded(WHITE, 0f)))
                c.drawRect(screen, stroke(faded(BLACK, 0.14f), 40f).apply { maskFilter = BlurMaskFilter(24f, BlurMaskFilter.Blur.NORMAL) })
            }
        }
        // The housing rounds away at the screen's edges.
        c.drawRect(screen, stroke(faded(BLACK, 0.2f + (1 - lum) * 0.1f), 14f).apply { maskFilter = BlurMaskFilter(9f, BlurMaskFilter.Blur.NORMAL) })
        if (l.folding) hinge(c, screen)
        else if (!l.wide && !st.translucent) {
            // A moulding seam where a pad's face meets its top.
            val y = l.deck.top + 2
            c.drawLine(screen.left, y, screen.right, y, stroke(faded(BLACK, 0.12f), 1.2f))
            c.drawLine(screen.left, y + 1.2f, screen.right, y + 1.2f, stroke(faded(WHITE, 0.16f + lum * 0.1f), 1f))
        }
        when (l.kind) {
            SkinKind.Gb, SkinKind.Gbc -> if (!l.wide) speaker(c, l.size.width - 64, l.size.height - 46)
            SkinKind.Psp, SkinKind.Vita -> if (l.wide) {
                speakerDots(c, 40f, l.size.height - 22)
                speakerDots(c, l.size.width - 40, l.size.height - 22)
            }
            else -> {}
        }
    }

    /** Brushed metal: a fine horizontal grain, and the light caught as a soft band with a faint dark one below it. */
    private fun brushed(c: Canvas, screen: RectF) {
        val random = java.util.Random(7)
        var y = screen.top
        val line = Paint()
        while (y < screen.bottom) {
            line.color = if (random.nextBoolean()) faded(WHITE, 0.02f + random.nextFloat() * 0.05f) else faded(BLACK, 0.02f + random.nextFloat() * 0.04f)
            c.drawRect(screen.left, y, screen.right, y + 0.6f, line)
            y += 0.6f + random.nextFloat() * 0.9f
        }
        c.drawRect(screen, Paint().apply {
            shader = LinearGradient(0f, 0f, 0f, l.size.height, intArrayOf(0, faded(WHITE, 0.24f), 0, faded(BLACK, 0.10f), 0),
                floatArrayOf(0.10f, 0.28f, 0.46f, 0.76f, 1f), Shader.TileMode.CLAMP)
        })
    }

    /** See-through resin: vivid colour, light gathering in the middle, and the inside showing faintly through. */
    private fun resin(c: Canvas, screen: RectF) {
        c.drawRect(screen, vertical(screen.top, screen.bottom, lighter(shell, 0.10f), shell, mix(shell, deep, 0.45f)))
        val r = l.size.width * 0.62f
        c.save()
        c.scale(1f, l.size.height / l.size.width, l.size.width / 2, l.size.height / 2)
        c.drawCircle(l.size.width / 2, l.size.height / 2, r, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(l.size.width / 2, l.size.height / 2, r, intArrayOf(faded(WHITE, 0.16f), faded(WHITE, 0.04f), 0), null,
                Shader.TileMode.CLAMP)
        })
        c.restore()
        fun ghost(alpha: Float, width: Float = 2.6f) = stroke(faded(WHITE, alpha), width)
        // The board and the battery bay: big, soft rounded blocks low in the body.
        val area = RectF(0f, l.deck.top, l.size.width, l.size.height)
        val bay = RectF(area.left + area.width() * 0.12f, area.bottom - area.height() * 0.30f, area.right - area.width() * 0.12f,
            area.bottom - area.height() * 0.06f)
        c.drawRoundRect(bay, 18f, 18f, ghost(0.06f, 2f))
        c.drawRoundRect(RectF(area.left + 22, area.top + 26, area.right - 22, area.bottom - 26), 20f, 20f, ghost(0.05f, 2f))
        // Membranes: a disc under each d-pad and stick, and under each button, kept off the screen's bezel.
        val bezel = l.window?.inflate(14f)
        for (control in l.controls) {
            val f = control.frame
            val radius = when (control.part) {
                SkinPart.Dpad, SkinPart.Stick -> f.width * 0.6f
                SkinPart.Face -> if (l.bean(control)) continue else min(f.width, f.height) / 2 + 7
                else -> continue
            }
            if (bezel != null && bezel.overlaps(f.inflate(radius - f.width / 2))) continue
            c.drawCircle(f.center.x, f.center.y, radius, fill(faded(WHITE, 0.05f)))
            c.drawCircle(f.center.x, f.center.y, radius, ghost(0.13f, if (control.part == SkinPart.Face) 2f else 3f))
        }
    }

    /** The folding consoles' hinge: the lid above, the buttons below. */
    private fun hinge(c: Canvas, screen: RectF) {
        val y = l.deck.top
        c.drawRect(RectF(screen.left, y - 14, screen.right, y + 6), vertical(y - 14, y + 6, darker(deep, 0.1f), darker(deep, 0.32f), mix(shell, deep, 0.4f)))
        c.drawLine(screen.left, y - 14, screen.right, y - 14, stroke(faded(WHITE, 0.25f), 1f))
        c.drawLine(screen.left, y + 6, screen.right, y + 6, stroke(faded(BLACK, 0.25f), 1.2f))
        // Three barrels across the hinge.
        for ((x, w) in listOf(40f to 50f, l.size.width / 2 to 120f, l.size.width - 40 to 50f)) {
            val r = RectF(x - w / 2, y - 12, x + w / 2, y + 4)
            c.drawRoundRect(r, 8f, 8f, vertical(r.top, r.bottom, lighter(shell, 0.12f), shell, darker(deep, 0.2f)))
            c.drawRoundRect(r, 8f, 8f, stroke(faded(BLACK, 0.2f), 0.8f))
        }
    }

    private fun speaker(c: Canvas, x: Float, y: Float) {
        val slot = stroke(hollow, 5f).apply { strokeCap = Paint.Cap.ROUND }
        val rim = stroke(faded(WHITE, 0.25f), 1f).apply { strokeCap = Paint.Cap.ROUND }
        c.save()
        c.rotate(-28f, x, y)
        for (i in -2..3) {
            val sx = x + i * 11f
            c.drawLine(sx, y - 22, sx, y + 22, slot)
            c.drawLine(sx + 2.6f, y - 21, sx + 2.6f, y + 21, rim)
        }
        c.restore()
    }

    private fun speakerDots(c: Canvas, x: Float, y: Float) {
        val dot = fill(hollow)
        for (i in -2..2) for (j in -1..1) c.drawCircle(x + i * 6f, y + j * 6f, 1.5f, dot)
    }

    /** What the buttons sit in: wells, plates and recesses, drawn into the housing. */
    fun recesses(c: Canvas) {
        val faces = l.controls.filter { it.part == SkinPart.Face }
        val facesBox = faces.map { it.frame }.reduceOrNull { a, b -> a.join(b) }
        when (l.kind) {
            SkinKind.Nes -> {
                // The black faceplate across the middle, with the grey band the small keys sit on.
                val parts = l.controls.filter { it.part == SkinPart.Dpad || it.part == SkinPart.Face || it.group == SkinGroup.Keys }.map { it.frame }
                parts.reduceOrNull { a, b -> a.join(b) }?.let { all ->
                    val plate = RectF(min(all.left - 16, 16f), all.top - 18, max(all.right + 16, l.size.width - 16), all.bottom + 18)
                    plateAt(c, plate, 10f, 0xFF232326.toInt())
                    l.controls.filter { it.group == SkinGroup.Keys }.map { it.frame }.reduceOrNull { a, b -> a.join(b) }?.let { keys ->
                        val band = RectF(keys.left - 10, keys.top - 18, keys.right + 10, keys.bottom + 10)
                        c.drawRoundRect(band, 6f, 6f, vertical(band.top, band.bottom, 0xFFB9B8B4.toInt(), 0xFF9E9D99.toInt()))
                        for (i in 0..2) {
                            val y = band.top + 4 + i * 4f
                            c.drawLine(band.left + 4, y, band.right - 4, y, stroke(0xFF8A8985.toInt(), 1.4f))
                        }
                    }
                }
            }
            SkinKind.Snes -> facesBox?.let {
                // The face buttons' round plate, a shade deeper than the housing.
                val r = max(it.width, it.height) / 2 + 8
                circlePlate(c, it.center.x, it.center.y, r, mix(shell, deep, 0.55f))
                l.controls.firstOrNull { c2 -> c2.part == SkinPart.Dpad }?.let { d -> circlePlate(c, d.frame.center.x, d.frame.center.y, d.frame.width * 0.62f, mix(shell, deep, 0.4f)) }
            }
            SkinKind.SixButton, SkinKind.NeoGeo -> facesBox?.let {
                plateAt(c, RectF(it.left - 14, it.top - 14, it.right + 14, it.bottom + 14), 42f, darker(shell, 0.22f))
            }
            SkinKind.Gba -> if (faces.size >= 2) {
                val a = faces[0].frame
                val b = faces[1].frame
                val groove = stroke(darker(shell, 0.14f), a.width + 16).apply { strokeCap = Paint.Cap.ROUND }
                c.drawLine(a.center.x, a.center.y, b.center.x, b.center.y, groove)
            }
            SkinKind.N64 -> {
                val cs = faces.filter { it.face?.symbol != null }.map { it.frame }.reduceOrNull { a, b -> a.join(b) }
                cs?.let { circlePlate(c, it.center.x, it.center.y, max(it.width, it.height) / 2 + 6, darker(shell, 0.12f)) }
            }
            SkinKind.Keypad -> l.controls.filter { it.group == SkinGroup.Keypad }.map { it.frame }.reduceOrNull { a, b -> a.join(b) }?.let {
                // The keypad's own panel, a little sunk into the housing.
                plateAt(c, RectF(it.left - 9, it.top - 9, it.right + 9, it.bottom + 9), 10f, darker(shell, 0.2f))
            }
            SkinKind.GameCube -> if (faces.isNotEmpty()) {
                // A dish hugging A, B and the beans, a little past each and across the gaps between them.
                val dish = Path()
                for (face in faces) dish.op(if (l.bean(face)) beanPath(face, 9f) else Path().apply {
                    addCircle(face.frame.center.x, face.frame.center.y, face.frame.width / 2 + 9, Path.Direction.CW)
                }, Path.Op.UNION)
                val box = RectF().also { dish.computeBounds(it, true) }
                val colour = darker(shell, 0.12f)
                c.drawPath(dish, vertical(box.top, box.bottom, darker(colour, 0.12f), colour, lighter(colour, 0.06f)))
                innerShade(c, dish, 14f)
                c.save()
                c.translate(0f, 0.8f)
                c.drawPath(dish, stroke(faded(WHITE, 0.12f + lum * 0.12f), 1f))
                c.restore()
            }
            SkinKind.Ps, SkinKind.Dreamcast, SkinKind.Xbox -> facesBox?.let {
                circlePlate(c, it.center.x, it.center.y, max(it.width, it.height) / 2 + 6, darker(shell, 0.08f))
            }
            else -> {}
        }
        for (control in l.controls) {
            val f = control.frame
            when (control.part) {
                SkinPart.Dpad -> if (l.kind == SkinKind.GameCube) circlePlate(c, f.center.x, f.center.y, f.width * 0.62f, darker(shell, 0.14f))
                    else if (l.kind == SkinKind.Wii) circlePlate(c, f.center.x, f.center.y, f.width * 0.52f, darker(shell, 0.08f))
                    else if (l.kind != SkinKind.Snes) circlePlate(c, f.center.x, f.center.y, f.width * 0.58f, darker(shell, 0.08f))
                SkinPart.Stick -> {
                    stickGate(c, control)
                    if (st.rgbLights) rgbRing(c, control.frame)
                }
                else -> {}
            }
        }
    }

    fun plateAt(c: Canvas, r: RectF, radius: Float, colour: Int) {
        val path = Path().apply { addRoundRect(r, radius, radius, Path.Direction.CW) }
        c.drawPath(path, vertical(r.top, r.bottom, darker(colour, 0.1f), colour, lighter(colour, 0.06f)))
        innerShade(c, path, radius)
        c.drawRoundRect(RectF(r.left, r.top + 1, r.right, r.bottom + 1), radius, radius, stroke(faded(WHITE, 0.14f + lum * 0.1f), 1f))
    }

    private fun circlePlate(c: Canvas, x: Float, y: Float, r: Float, colour: Int) {
        val path = Path().apply { addCircle(x, y, r, Path.Direction.CW) }
        c.drawPath(path, vertical(y - r, y + r, darker(colour, 0.12f), colour, lighter(colour, 0.06f)))
        innerShade(c, path, r)
        c.drawCircle(x, y + 0.8f, r, stroke(faded(WHITE, 0.12f + lum * 0.12f), 1f))
    }

    /** A recess's own shadow along its upper inside edge. */
    fun innerShade(c: Canvas, path: Path, size: Float) {
        c.save()
        c.clipPath(path)
        c.translate(0f, min(4f, size * 0.12f))
        val outside = Path().apply {
            fillType = Path.FillType.EVEN_ODD
            addRect(-4000f, -4000f, 4000f, 4000f, Path.Direction.CW)
            addPath(path)
        }
        c.drawPath(outside, fill(faded(BLACK, 0.32f)).apply { maskFilter = BlurMaskFilter(3.5f, BlurMaskFilter.Blur.NORMAL) })
        c.restore()
    }

    /**
     * Full view: what the face buttons stand on over the picture, as on the iPhone. The Super NES's round plate with its
     * two raised channels, the NES's pale tiles, the N64's C hollow and the groove from B to A, the six-button pod, and the
     * Game Boy Advance's groove; the others stand on the picture itself.
     */
    fun overlayPlate(c: Canvas, faces: List<SkinControl>) {
        val box = faces.map { it.frame }.reduceOrNull { a, b -> a.join(b) } ?: return
        fun named(label: String) = faces.firstOrNull { it.label == label }
        when (l.kind) {
            SkinKind.Snes -> {
                val x = named("X") ?: return
                val y = named("Y") ?: return
                val a = named("A") ?: return
                val b = named("B") ?: return
                val cx = (x.frame.center.x + y.frame.center.x + a.frame.center.x + b.frame.center.x) / 4
                val cy = (x.frame.center.y + y.frame.center.y + a.frame.center.y + b.frame.center.y) / 4
                val d = x.frame.width
                val radius = kotlin.math.hypot(x.frame.center.x - cx, x.frame.center.y - cy) + d * 0.8f
                val colour = mix(st.face, shell, 0.35f)
                val disc = Path().apply { addCircle(cx, cy, radius, Path.Direction.CW) }
                shadow(c, disc, 4f, 2.5f, 0.45f)
                c.drawPath(disc, vertical(cy - radius, cy + radius, lighter(colour, 0.06f), colour, darker(colour, 0.1f)))
                innerShade(c, disc, radius)
                c.drawCircle(cx, cy, radius - 0.5f, stroke(faded(WHITE, 0.25f), 1f))
                for ((from, to) in listOf(y to x, b to a)) {
                    val channel = Path()
                    @Suppress("DEPRECATION")
                    Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = d + 14; strokeCap = Paint.Cap.ROUND }
                        .getFillPath(Path().apply { moveTo(from.frame.center.x, from.frame.center.y); lineTo(to.frame.center.x, to.frame.center.y) }, channel)
                    val bounds = RectF().also { channel.computeBounds(it, true) }
                    shadow(c, channel, 2.2f, 2.2f, 0.32f)
                    c.drawPath(channel, vertical(bounds.top, bounds.bottom, lighter(colour, 0.22f), darker(colour, 0.04f)))
                    c.drawPath(channel, stroke(faded(BLACK, 0.22f), 0.7f))
                }
            }
            SkinKind.Nes -> if (st.original) for (face in faces) {
                // Each red button stands in a pale square tile.
                val f = face.frame
                val grow = f.width * 0.13f
                val tile = Path().apply { addRoundRect(RectF(f.left - grow, f.top - grow, f.right + grow, f.bottom + grow), 4f, 4f, Path.Direction.CW) }
                shadow(c, tile, 1.2f, 1.6f, 0.6f)
                c.drawPath(tile, vertical(f.top - grow, f.bottom + grow, 0xFFE6E5E1.toInt(), 0xFFC8C7C3.toInt()))
            }
            SkinKind.N64 -> {
                faces.filter { it.face?.symbol != null }.map { it.frame }.reduceOrNull { p, q -> p.join(q) }?.let { cs ->
                    // The C buttons stand in a rounded diamond with a C moulded in its middle.
                    val side = cs.width * 0.6f
                    c.save()
                    c.rotate(45f, cs.center.x, cs.center.y)
                    val square = Path().apply {
                        addRoundRect(RectF(cs.center.x - side / 2, cs.center.y - side / 2, cs.center.x + side / 2, cs.center.y + side / 2), side * 0.26f, side * 0.26f,
                            Path.Direction.CW)
                    }
                    shadow(c, square, 2f, 1.5f, 0.4f)
                    c.drawPath(square, fill(darker(shell, 0.05f)))
                    innerShade(c, square, side / 2)
                    c.restore()
                    text(c, "C", cs.center.x, cs.center.y, side * 0.44f, darker(shell, 0.25f))
                }
                val b = named("B")
                val a = named("A")
                if (a != null && b != null) {
                    c.drawLine(b.frame.center.x, b.frame.center.y + 0.9f, a.frame.center.x, a.frame.center.y + 0.9f, stroke(faded(WHITE, 0.5f), 3f))
                    c.drawLine(b.frame.center.x, b.frame.center.y, a.frame.center.x, a.frame.center.y, stroke(darker(shell, 0.3f), 2.4f))
                }
            }
            SkinKind.SixButton, SkinKind.NeoGeo -> {
                val pod = RectF(box.left - 14, box.top - 14, box.right + 14, box.bottom + 14)
                shadow(c, Path().apply { addRoundRect(pod, 42f, 42f, Path.Direction.CW) }, 3f, 3f, 0.6f)
                plateAt(c, pod, 42f, darker(shell, 0.22f))
            }
            SkinKind.Gba -> if (faces.size >= 2) {
                val a = faces[0].frame
                val b = faces[1].frame
                val groove = stroke(faded(BLACK, 0.17f), a.width + 10).apply { strokeCap = Paint.Cap.ROUND }
                c.drawLine(a.center.x, a.center.y + 1.2f, b.center.x, b.center.y + 1.2f, stroke(faded(WHITE, 0.24f), a.width + 10).apply { strokeCap = Paint.Cap.ROUND })
                c.drawLine(a.center.x, a.center.y, b.center.x, b.center.y, groove)
            }
            else -> {}
        }
    }

    /** The screen's dark surround, and its window. The window itself is cleared afterwards. */
    fun lens(c: Canvas) {
        val window = l.window ?: return
        val gb = l.kind == SkinKind.Gb || l.kind == SkinKind.Gbc
        val margin = when {
            gb && !l.wide -> RectF(20f, 16f, 20f, 26f)
            l.kind == SkinKind.Ds || l.kind == SkinKind.N3ds -> RectF(10f, 9f, 10f, 9f)
            else -> RectF(12f, 11f, 12f, 11f)
        }
        val lens = RectF(window.left - margin.left, window.top - margin.top, window.right + margin.right, window.bottom + margin.bottom)
        if (l.fullWidthBezel) {
            lens.left = min(lens.left, 8f)
            lens.right = max(lens.right, l.size.width - 8)
        }
        val radius = if (gb) 14f else 12f
        val path = Path().apply {
            if (gb && !l.wide) {
                // The Game Boy's lens: one corner, lower right, rounded far more.
                addRoundRect(lens, floatArrayOf(10f, 10f, 10f, 10f, 34f, 34f, 10f, 10f), Path.Direction.CW)
            } else addRoundRect(lens, radius, radius, Path.Direction.CW)
        }
        shadow(c, path, 3f, -1f, 0.25f)
        val tone = if (l.kind == SkinKind.Gb) 0xFF5E606B.toInt() else 0xFF2A2D37.toInt()
        c.drawPath(path, vertical(lens.top, lens.bottom, lighter(tone, 0.08f), tone, darker(tone, 0.25f)))
        // Glass over it: a soft highlight across the top, an edge catching the light.
        c.save()
        c.clipPath(path)
        c.drawRect(RectF(lens.left, lens.top, lens.right, lens.top + lens.height() * 0.35f),
            vertical(lens.top, lens.top + lens.height() * 0.35f, faded(WHITE, 0.07f), faded(WHITE, 0f)))
        c.restore()
        c.drawPath(path, stroke(faded(WHITE, 0.16f), 1f))
        // The screen sits a little below the glass.
        val win = rectF(window)
        c.drawRect(RectF(win.left - 1.5f, win.top - 1.5f, win.right + 1.5f, win.bottom + 1.5f), stroke(faded(BLACK, 0.6f), 3f))
        if (gb && !l.wide) {
            // The battery lamp, on the bezel to the screen's left.
            val y = window.top + window.height * 0.3f
            c.drawCircle(lens.left + 10, y, 6f, fill(faded(0xFFD8392F.toInt(), 0.25f)).apply { maskFilter = BlurMaskFilter(3f, BlurMaskFilter.Blur.NORMAL) })
            c.drawCircle(lens.left + 10, y, 3.2f, fill(0xFFD8392F.toInt()))
            c.drawCircle(lens.left + 9.2f, y - 1, 1.1f, fill(faded(WHITE, 0.6f)))
        }
    }

    /** The Kestrel name, pressed into the housing. */
    fun stamp(c: Canvas) {
        val full = if (l.wide) 17f else 21f
        val paint = fill(0).apply { typeface = Letters.heavy; textSize = full; letterSpacing = 0.16f }
        val spot = l.stampSpot(paint.measureText("KESTREL") / 2, full)
        val size = full * spot.scale
        paint.textSize = size
        val half = paint.measureText("KESTREL") / 2
        val x = spot.x
        val y = spot.y
        val rules = spot.rules
        // Moulded: a dark edge above, a light one below, the colour between.
        text(c, "KESTREL", x, y - 0.7f, size, faded(BLACK, 0.18f), spacing = 0.16f)
        text(c, "KESTREL", x, y + 0.7f, size, faded(WHITE, 0.2f + lum * 0.15f), spacing = 0.16f)
        text(c, "KESTREL", x, y, size, faded(st.label, 0.88f), spacing = 0.16f)
        val rule = stroke(faded(st.label, 0.55f), 1.4f).apply { strokeCap = Paint.Cap.ROUND }
        if (rules) {
            c.drawLine(x - half - 22, y, x - half - 8, y, rule)
            c.drawLine(x + half + 8, y, x + half + 22, y, rule)
        }
    }

    // ---- The controls ----

    fun control(c: Canvas, control: SkinControl, pressed: Boolean, print: Boolean) {
        when (control.part) {
            SkinPart.Dpad -> dpad(c, control.frame, 0)
            SkinPart.Face -> face(c, control, pressed, print)
            SkinPart.Key, SkinPart.Swap -> key(c, control, pressed, print)
            SkinPart.Menu -> menu(c, control)
            SkinPart.Stick -> {}
        }
    }

    /** The area a pressed control replaces: its cap and a little more, never its printed name. */
    fun footprint(control: SkinControl): Path {
        val f = control.frame
        return Path().apply {
            when {
                control.part == SkinPart.Dpad -> addCircle(f.center.x, f.center.y, f.width * 0.54f, Path.Direction.CW)
                l.bean(control) -> addPath(beanPath(control, 3.5f))
                control.part == SkinPart.Face -> addOval(RectF(f.left - 3.5f, f.top - 3.5f, f.right + 3.5f, f.bottom + 3.5f), Path.Direction.CW)
                else -> {
                    val cap = keyCap(control)
                    val r = RectF(cap.rect.left - 3, cap.rect.top - 3, cap.rect.right + 3, cap.rect.bottom + 3)
                    addRoundRect(r, cap.radius + 3, cap.radius + 3, Path.Direction.CW)
                    if (cap.angle != 0f) transform(android.graphics.Matrix().apply { setRotate(cap.angle, cap.rect.centerX(), cap.rect.centerY()) })
                }
            }
        }
    }

    fun dpad(c: Canvas, frame: Rect, mask: Int) {
        if (l.system == GameSystem.Intellivision) return disc(c, frame, mask)
        val w = frame.width
        val cx = frame.center.x
        val cy = frame.center.y
        val arm = w * 0.34f
        val half = w / 2
        val corner = arm * 0.2f
        val cross = Path().apply {
            addRoundRect(RectF(cx - arm / 2, cy - half, cx + arm / 2, cy + half), corner, corner, Path.Direction.CW)
            op(Path().apply { addRoundRect(RectF(cx - half, cy - arm / 2, cx + half, cy + arm / 2), corner, corner, Path.Direction.CW) }, Path.Op.UNION)
        }
        val colour = st.dpad
        val light = luminance(colour)
        shadow(c, cross, 3f, if (mask != 0) 1.2f else 2.6f, 0.5f)
        c.drawPath(cross, vertical(cy - half, cy + half, lighter(colour, 0.14f), colour, darker(colour, 0.16f)))
        c.save()
        c.clipPath(cross)
        // Rocking: the pressed arm sinks into shadow, the far one lifts into the light.
        fun armRect(dir: Int) = when (dir) {
            UP -> RectF(cx - half, cy - half, cx + half, cy - arm * 0.1f)
            DOWN -> RectF(cx - half, cy + arm * 0.1f, cx + half, cy + half)
            LEFT -> RectF(cx - half, cy - half, cx - arm * 0.1f, cy + half)
            else -> RectF(cx + arm * 0.1f, cy - half, cx + half, cy + half)
        }
        val opposite = mapOf(UP to DOWN, DOWN to UP, LEFT to RIGHT, RIGHT to LEFT)
        for (dir in listOf(UP, DOWN, LEFT, RIGHT)) if (mask and dir != 0) {
            c.drawRect(armRect(dir), fill(faded(BLACK, 0.26f)))
            c.drawRect(armRect(opposite.getValue(dir)), fill(faded(WHITE, 0.07f)))
        }
        // A bright edge along the top of each arm.
        c.translate(0f, 1f)
        c.drawPath(cross, stroke(faded(WHITE, if (light > 0.5f) 0.35f else 0.16f), 1.4f))
        c.restore()
        if (glossy) gloss(c, cross, 0.22f)
        c.drawPath(cross, stroke(darker(colour, 0.35f), 0.8f))
        // An arrow on each arm, and the dimple in the middle.
        val mark = if (l.kind == SkinKind.GameCube) darker(colour, 0.18f) else if (light > 0.5f) darker(colour, 0.32f) else lighter(colour, 0.22f)
        val tip = half * 0.78f
        val size = arm * 0.2f
        for (angle in listOf(0f, 90f, 180f, 270f)) {
            c.save()
            c.rotate(angle, cx, cy)
            c.drawPath(Path().apply {
                moveTo(cx, cy - tip)
                lineTo(cx - size, cy - tip + size * 1.2f)
                lineTo(cx + size, cy - tip + size * 1.2f)
                close()
            }, fill(mark))
            c.restore()
        }
        val dimple = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(cx, cy - arm * 0.06f, arm * 0.32f, intArrayOf(darker(colour, 0.2f), colour), null, Shader.TileMode.CLAMP)
        }
        c.drawCircle(cx, cy, arm * 0.3f, dimple)
    }

    /** The Intellivision's disc: sixteen directions on the real one, eight here, pressed at its edge. */
    private fun disc(c: Canvas, frame: Rect, mask: Int) {
        val cx = frame.center.x
        val cy = frame.center.y
        val r = frame.width * 0.48f
        val colour = st.dpad
        val path = Path().apply { addCircle(cx, cy, r, Path.Direction.CW) }
        shadow(c, path, 3f, if (mask != 0) 1.2f else 2.4f, 0.5f)
        c.drawPath(path, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(cx - r * 0.3f, cy - r * 0.35f, r * 1.5f, intArrayOf(lighter(colour, 0.3f), colour, darker(colour, 0.3f)),
                floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP)
        })
        // Rings pressed into the metal, and a mark at each of the sixteen points.
        for (k in listOf(0.78f, 0.5f)) c.drawCircle(cx, cy, r * k, stroke(darker(colour, 0.28f), 0.9f))
        for (i in 0 until 16) {
            val a = Math.toRadians(i * 22.5)
            c.drawCircle(cx + r * 0.9f * cos(a).toFloat(), cy + r * 0.9f * sin(a).toFloat(), 1.4f, fill(darker(colour, 0.35f)))
        }
        if (mask != 0) {
            // Pressed towards the edge that is held: a shadow on that side.
            var dx = 0f
            var dy = 0f
            if (mask and UP != 0) dy -= 1f
            if (mask and DOWN != 0) dy += 1f
            if (mask and LEFT != 0) dx -= 1f
            if (mask and RIGHT != 0) dx += 1f
            val len = kotlin.math.hypot(dx, dy)
            c.save()
            c.clipPath(path)
            c.drawCircle(cx + dx / len * r, cy + dy / len * r, r * 0.8f, fill(faded(BLACK, 0.28f)).apply { maskFilter = BlurMaskFilter(r * 0.25f, BlurMaskFilter.Blur.NORMAL) })
            c.restore()
        }
        c.drawPath(path, stroke(darker(colour, 0.4f), 0.8f))
    }

    private fun cap(c: Canvas, frame: Rect, colour: Int, pressed: Boolean) {
        val cx = frame.center.x
        val cy = frame.center.y
        val d = min(frame.width, frame.height)
        val r = d / 2
        val oval = rectF(frame)
        // The hole in the housing it stands in.
        if (!bare) c.drawOval(RectF(oval.left - 2.2f, oval.top - 2.2f, oval.right + 2.2f, oval.bottom + 2.2f), fill(faded(hollow, 0.75f)))
        val dy = if (pressed) 1.2f else 0f
        val body = if (pressed) darker(colour, 0.16f) else colour
        if (!pressed) shadow(c, Path().apply { addOval(oval, Path.Direction.CW) }, 2.4f, 2.2f, 0.5f)
        val dome = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(cx - frame.width * 0.18f, cy - frame.height * 0.22f + dy, max(frame.width, frame.height) * 0.78f,
                intArrayOf(lighter(body, 0.3f), body, darker(body, 0.24f)), floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)
        }
        oval.offset(0f, dy)
        c.drawOval(oval, dome)
        c.drawOval(RectF(oval.left + 0.4f, oval.top + 0.4f, oval.right - 0.4f, oval.bottom - 0.4f), stroke(darker(body, 0.38f), 0.8f))
        val glint = RectF(cx - frame.width * 0.22f, cy + dy - frame.height / 2 * 0.86f, cx + frame.width * 0.22f, cy + dy - frame.height / 2 * 0.34f)
        c.drawOval(glint, vertical(glint.top, glint.bottom, faded(WHITE, if (pressed) 0.12f else if (glossy) 0.42f else 0.3f), faded(WHITE, 0f)))
        if (glossy && !pressed) specular(c, cx, cy + dy, min(frame.width, frame.height) / 2)
    }

    /** A GameCube bean as a filled shape: the arc stroked thick with round ends, `grow` wider all round. */
    fun beanPath(control: SkinControl, grow: Float = 0f): Path {
        val b = skinBean(control.label, control.frame)
        val arc = Path().apply {
            addArc(RectF(b.cx - b.radius, b.cy - b.radius, b.cx + b.radius, b.cy + b.radius), Math.toDegrees((b.angle - b.half).toDouble()).toFloat(),
                Math.toDegrees((b.half * 2).toDouble()).toFloat())
        }
        val shape = Path()
        @Suppress("DEPRECATION")
        Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = b.thickness + grow * 2; strokeCap = Paint.Cap.ROUND }.getFillPath(arc, shape)
        return shape
    }

    /** A raised bean: the hole it stands in, its shadow and skirt while it stands proud, then its top lit from above. */
    private fun beanCap(c: Canvas, control: SkinControl, colour: Int, pressed: Boolean) {
        val shape = beanPath(control)
        val box = RectF().also { shape.computeBounds(it, true) }
        if (!bare) c.drawPath(beanPath(control, 2.2f), fill(faded(hollow, 0.75f)))
        val body = if (pressed) darker(colour, 0.16f) else colour
        if (!pressed) {
            shadow(c, shape, 2.4f, 2.2f, 0.5f)
            c.save()
            c.translate(0f, 1.6f)
            c.drawPath(shape, fill(darker(body, 0.38f)))
            c.restore()
        }
        val top = Path(shape).apply { if (pressed) offset(0f, 0.8f) }
        val dy = if (pressed) 0.8f else 0f
        c.drawPath(top, vertical(box.top + dy, box.bottom + dy, lighter(body, 0.3f), body, darker(body, 0.18f)))
        // A soft light along the upper rim.
        c.save()
        c.clipPath(top)
        c.translate(0f, 1.4f)
        c.drawPath(top, stroke(faded(WHITE, if (pressed) 0.2f else 0.45f), 1.2f))
        c.restore()
        if (glossy) gloss(c, top, if (pressed) 0.16f else 0.32f)
        c.drawPath(top, stroke(darker(body, 0.38f), 0.8f))
    }

    private fun face(c: Canvas, control: SkinControl, pressed: Boolean, print: Boolean) {
        val face = control.face ?: return
        val f = control.frame
        val d = min(f.width, f.height)
        val cx = f.center.x
        val cy = f.center.y
        val outside = st.outside && face.symbol == null
        if (print && outside) text(c, face.label, cx + d * 0.5f, cy + d * 0.68f, 11f, st.label)
        val bean = l.bean(control)
        if (bean) beanCap(c, control, st.fill(face), pressed) else cap(c, f, st.fill(face), pressed)
        val dy = if (pressed) 1.2f else 0f
        val ink = st.ink(face)
        val symbol = face.symbol
        if (symbol != null) drawSymbol(c, symbol, cx, cy + dy, d, ink)
        else if (!outside) {
            // On the beans the letter stays upright, in the middle of the curve.
            val size = d * if (bean) 0.5f else if (face.label.length > 2) 0.26f else 0.42f
            if (l.kind == SkinKind.GameCube) {
                // Moulded into the button in a darker tone of its own colour.
                text(c, face.label, cx, cy + dy + 0.8f, size, faded(WHITE, 0.3f))
                text(c, face.label, cx, cy + dy, size, darker(st.fill(face), 0.3f))
            } else {
                text(c, face.label, cx, cy + dy + 0.8f, size, faded(BLACK, 0.25f))
                text(c, face.label, cx, cy + dy, size, ink)
            }
        }
    }

    fun drawSymbol(c: Canvas, symbol: SkinSymbol, cx: Float, cy: Float, d: Float, ink: Int) {
        val line = stroke(ink, d * 0.075f).apply { strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
        when (symbol) {
            SkinSymbol.Triangle -> {
                val r = d * 0.22f
                c.drawPath(Path().apply {
                    moveTo(cx, cy - r)
                    lineTo(cx + r * cos(Math.toRadians(30.0)).toFloat(), cy + r * sin(Math.toRadians(30.0)).toFloat())
                    lineTo(cx - r * cos(Math.toRadians(30.0)).toFloat(), cy + r * sin(Math.toRadians(30.0)).toFloat())
                    close()
                }, line)
            }
            SkinSymbol.Circle -> c.drawCircle(cx, cy, d * 0.19f, line)
            SkinSymbol.Cross -> {
                val r = d * 0.18f
                c.drawLine(cx - r, cy - r, cx + r, cy + r, line)
                c.drawLine(cx - r, cy + r, cx + r, cy - r, line)
            }
            SkinSymbol.Square -> {
                val r = d * 0.16f
                c.drawRect(RectF(cx - r, cy - r, cx + r, cy + r), line)
            }
            else -> {
                val angle = when (symbol) { SkinSymbol.Up -> 0f; SkinSymbol.Right -> 90f; SkinSymbol.Down -> 180f; else -> 270f }
                val r = d * 0.2f
                c.save()
                c.rotate(angle, cx, cy)
                c.drawPath(Path().apply {
                    moveTo(cx, cy - r)
                    lineTo(cx + r, cy + r * 0.6f)
                    lineTo(cx - r, cy + r * 0.6f)
                    close()
                }, fill(ink))
                c.restore()
            }
        }
    }

    /** Where a key's cap is drawn, which can be smaller than its touch area, and tilted. */
    class Cap(val rect: RectF, val radius: Float, val angle: Float, val round: Boolean)

    private fun keyCap(control: SkinControl): Cap {
        val f = control.frame
        val cx = f.center.x
        val cy = f.center.y
        val shoulder = control.group == SkinGroup.LeftShoulders || control.group == SkinGroup.RightShoulders
        val keys = control.group == SkinGroup.Keys
        fun at(w: Float, h: Float, y: Float = cy, x: Float = cx) = RectF(x - w / 2, y - h / 2, x + w / 2, y + h / 2)
        return when {
            control.part == SkinPart.Menu -> Cap(at(f.width - 4, f.height - 4), if (f.width == f.height) 8f else (f.height - 4) / 2, 0f, false)
            shoulder && f.width == f.height -> Cap(at(f.width - 6, f.height - 6), (f.width - 6) / 2, 0f, true)
            shoulder && l.kind == SkinKind.Gba && l.wide -> Cap(at(f.width * 0.8f, 30f, y = f.top + 26), 14f, 0f, false)
            shoulder -> Cap(at(f.width - 4, f.height - 4), min(10f, (f.height - 4) / 2), 0f, false)
            control.group == SkinGroup.Keypad -> Cap(at(f.width - 4, f.height - 4), 6f, 0f, false)
            keys && f.width == f.height -> Cap(at(f.width - 4, f.height - 4), (f.width - 4) / 2, 0f, true)
            keys && l.kind == SkinKind.Ds -> {
                val d = min(f.height * 0.8f, 20f)
                Cap(at(d, d, x = f.left + 16), d / 2, 0f, true)
            }
            keys && l.kind == SkinKind.Gba -> Cap(at(20f, 20f, y = cy + 7), 10f, 0f, true)
            keys && l.kind == SkinKind.Nes -> Cap(at(f.width * 0.82f, 11f, y = cy + 4), 5.5f, 0f, false)
            keys && (l.kind == SkinKind.Ps || l.kind == SkinKind.Vita) -> Cap(at(24f, 11f, y = cy - 4), 5.5f, 0f, false)
            keys && st.slanted -> {
                val angle = when (l.kind) { SkinKind.Snes -> -38f; SkinKind.Gb -> -20f; else -> -15f }
                Cap(at(min(f.width * 0.85f, 40f), 11f, y = cy - 4), 5.5f, angle, false)
            }
            else -> Cap(at(f.width - 4, f.height - 4), (f.height - 4) / 2, 0f, false)
        }
    }

    private fun key(c: Canvas, control: SkinControl, pressed: Boolean, print: Boolean) {
        val f = control.frame
        val cap = keyCap(control)
        val shoulder = control.group == SkinGroup.LeftShoulders || control.group == SkinGroup.RightShoulders
        val keys = control.group == SkinGroup.Keys
        // Some keys have their names printed on the housing beside them rather than on the cap.
        val printed = keys && (l.kind == SkinKind.Ds || l.kind == SkinKind.Gba || l.kind == SkinKind.Nes || l.kind == SkinKind.Ps ||
            l.kind == SkinKind.Vita || (st.slanted && f.width != f.height) ||
            // The GameCube's and the N64's small round START: too small for its name, which goes under it.
            (l.kind == SkinKind.GameCube && f.width == f.height) || (l.kind == SkinKind.N64 && keys && f.width == f.height))
        if (print && printed) {
            val name = control.label.uppercase()
            when (l.kind) {
                SkinKind.Ds -> text(c, name, cap.rect.right + 6, cap.rect.centerY(), 9f, faded(st.label, 0.9f), align = Paint.Align.LEFT, spacing = 0.08f, halo = bare)
                SkinKind.Gba, SkinKind.Nes -> text(c, name, f.center.x, cap.rect.top - 9, 8.5f, st.label, spacing = 0.08f, halo = bare)
                else -> {
                    // Under the key's lowest point, tilted or not.
                    val a = Math.toRadians(cap.angle.toDouble())
                    val reach = cap.rect.width() / 2 * kotlin.math.abs(sin(a)).toFloat() + cap.rect.height() / 2 * kotlin.math.abs(cos(a)).toFloat()
                    text(c, name, f.center.x, cap.rect.centerY() + reach + 8f, 8f, st.label, spacing = 0.08f, halo = bare)
                }
            }
        }
        val colour = st.key
        val body = if (pressed) darker(colour, 0.18f) else colour
        val dy = if (pressed) 1f else 0f
        c.save()
        if (cap.angle != 0f) c.rotate(cap.angle, cap.rect.centerX(), cap.rect.centerY())
        val path = Path().apply { addRoundRect(cap.rect, cap.radius, cap.radius, Path.Direction.CW) }
        // The slot in the housing, then the key standing in it.
        if (!bare) c.drawRoundRect(RectF(cap.rect.left - 2, cap.rect.top - 2, cap.rect.right + 2, cap.rect.bottom + 2), cap.radius + 2, cap.radius + 2,
            fill(faded(hollow, 0.6f)))
        if (!pressed) shadow(c, path, 2f, if (shoulder) 2.2f else 1.6f, 0.45f)
        c.translate(0f, dy)
        c.drawPath(path, vertical(cap.rect.top, cap.rect.bottom, lighter(body, 0.16f), body, darker(body, 0.2f)))
        // The light along the top edge, inside the key's own outline.
        c.save()
        c.clipPath(path)
        c.drawRoundRect(RectF(cap.rect.left + 1.5f, cap.rect.top + 0.8f, cap.rect.right - 1.5f, cap.rect.top + 2f), 1f, 1f,
            fill(faded(WHITE, if (pressed) 0.1f else 0.28f)))
        c.restore()
        if (glossy) gloss(c, path, if (pressed) 0.14f else 0.28f)
        c.drawPath(path, stroke(darker(body, 0.36f), 0.8f))
        if (control.part == SkinPart.Swap) {
            // Two arrows, up and down: blue on a light key, light on a dark one.
            val ink = if (luminance(body) < 0.45f) faded(WHITE, 0.8f) else 0xFF2D8FD6.toInt()
            swapArrows(cv = c, cx = cap.rect.centerX(), cy = cap.rect.centerY(), side = cap.rect.width() * 0.5f, ink = ink)
        } else if (!printed) {
            // Short names on round keys (minus, plus, 1, 2, Y1) are set larger, to read at a glance.
            val size = if (cap.round) (if (control.label.length <= 2) min(cap.rect.height() * 0.42f, 15f) else min(cap.rect.height() * 0.32f, 10f))
                else min(cap.rect.height() * 0.46f, 11f)
            text(c, control.label.uppercase(), cap.rect.centerX(), cap.rect.centerY(), size, faded(st.keyText, 0.92f), spacing = 0.06f)
        }
        c.restore()
    }

    private fun swapArrows(cv: Canvas, cx: Float, cy: Float, side: Float, ink: Int) {
        val line = stroke(ink, side * 0.13f).apply { strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
        val half = side / 2
        val gap = side * 0.22f
        val head = side * 0.24f
        // Up on the left, down on the right.
        cv.drawLine(cx - gap, cy + half, cx - gap, cy - half, line)
        cv.drawPath(Path().apply { moveTo(cx - gap - head, cy - half + head); lineTo(cx - gap, cy - half); lineTo(cx - gap + head, cy - half + head) }, line)
        cv.drawLine(cx + gap, cy - half, cx + gap, cy + half, line)
        cv.drawPath(Path().apply { moveTo(cx + gap - head, cy + half - head); lineTo(cx + gap, cy + half); lineTo(cx + gap + head, cy + half - head) }, line)
    }

    private fun menu(c: Canvas, control: SkinControl) {
        val f = control.frame
        val r = RectF(f.left + 2, f.top + 2, f.right - 2, f.bottom - 2)
        val square = f.width == f.height
        // The Wii and Wii U have a round HOME button.
        val round = square && (l.kind == SkinKind.Wii || l.kind == SkinKind.WiiU)
        val radius = if (round) r.width() / 2 else if (square) 8f else r.height() / 2
        val path = Path().apply { addRoundRect(r, radius, radius, Path.Direction.CW) }
        val body = 0xFF40434C.toInt()
        c.drawRoundRect(RectF(r.left - 2, r.top - 2, r.right + 2, r.bottom + 2), radius + 2, radius + 2, fill(faded(hollow, 0.6f)))
        shadow(c, path, 2f, 1.6f, 0.45f)
        c.drawPath(path, vertical(r.top, r.bottom, lighter(body, 0.14f), body, darker(body, 0.2f)))
        c.drawPath(path, stroke(darker(body, 0.4f), 0.8f))
        if (square) {
            val bar = stroke(faded(WHITE, 0.85f), 2f).apply { strokeCap = Paint.Cap.ROUND }
            for (i in -1..1) c.drawLine(r.centerX() - 7, r.centerY() + i * 5f, r.centerX() + 7, r.centerY() + i * 5f, bar)
        } else text(c, "MENU", r.centerX(), r.centerY(), 9.5f, faded(WHITE, 0.88f), spacing = 0.1f)
    }

    // ---- Sticks ----

    /** A ring of rainbow light round a stick, as on gaming handhelds; it stands still here. */
    private fun rgbRing(cv: Canvas, f: Rect) {
        val r = f.width / 2 + 3
        val colours = intArrayOf(c(0xFF3B5C), c(0xFFB03B), c(0xF4F04A), c(0x3BE07A), c(0x3BC8FF), c(0x6A5CFF), c(0xE04AFF), c(0xFF3B5C))
        val sweep = android.graphics.SweepGradient(f.center.x, f.center.y, colours, null)
        cv.drawCircle(f.center.x, f.center.y, r, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeWidth = 6f; shader = sweep; alpha = 110; maskFilter = BlurMaskFilter(4f, BlurMaskFilter.Blur.NORMAL)
        })
        cv.drawCircle(f.center.x, f.center.y, r, Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2.6f; shader = sweep })
    }

    private fun octagon(cx: Float, cy: Float, r: Float) = Path().apply {
        for (i in 0 until 8) {
            val a = Math.toRadians(22.5 + i * 45.0)
            val x = cx + r * cos(a).toFloat()
            val y = cy + r * sin(a).toFloat()
            if (i == 0) moveTo(x, y) else lineTo(x, y)
        }
        close()
    }

    fun stickGate(c: Canvas, control: SkinControl) {
        val f = control.frame
        val r = f.width / 2
        if (l.kind == SkinKind.GameCube) {
            // A raised octagonal rim in the housing's colour, lit along its top, a little darker inside.
            val rim = octagon(f.center.x, f.center.y, r)
            val inner = octagon(f.center.x, f.center.y, r * 0.82f)
            shadow(c, rim, 2.4f, 1.8f, 0.35f)
            c.drawPath(rim, vertical(f.top, f.bottom, lighter(shell, 0.16f), shell, darker(shell, 0.14f)))
            c.save()
            c.translate(0f, 0.9f)
            c.drawPath(rim, stroke(faded(WHITE, 0.22f + lum * 0.1f), 1f))
            c.restore()
            c.drawPath(inner, vertical(f.top, f.bottom, darker(shell, 0.28f), darker(shell, 0.18f), darker(shell, 0.1f)))
            innerShade(c, inner, r)
            c.drawPath(inner, stroke(darker(shell, 0.35f), 0.8f))
            return
        }
        val path = Path()
        if (l.kind == SkinKind.N64) {
            // The N64's eight-sided gate.
            for (i in 0 until 8) {
                val a = Math.toRadians(22.5 + i * 45.0)
                val x = f.center.x + r * cos(a).toFloat()
                val y = f.center.y + r * sin(a).toFloat()
                if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            path.close()
        } else path.addCircle(f.center.x, f.center.y, r, Path.Direction.CW)
        c.drawPath(path, vertical(f.top, f.bottom, darker(hollow, 0.2f), hollow, mix(hollow, shell, 0.4f)))
        innerShade(c, path, r)
        c.drawPath(path, stroke(faded(WHITE, 0.14f + lum * 0.1f), 1f))
    }

    fun stickCap(c: Canvas, control: SkinControl) {
        val f = control.frame
        val cx = f.center.x
        val cy = f.center.y
        val flat = l.kind == SkinKind.Psp || l.kind == SkinKind.N3ds
        val d = f.width * if (flat) 0.7f else 0.64f
        val r = d / 2
        val colour = if (control.stick == 1 && st.original) l.rightStickColour ?: st.stick else st.stick
        if (l.kind == SkinKind.GameCube && control.stick == 1) {
            // The C stick: an eight-sided cap with a faint embossed C.
            val cap = octagon(cx, cy, r)
            shadow(c, cap, 3f, 3f, 0.55f)
            c.drawPath(cap, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = RadialGradient(cx - d * 0.2f, cy - d * 0.24f, d * 0.8f, intArrayOf(lighter(colour, 0.26f), colour, darker(colour, 0.22f)),
                    floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP)
            })
            c.drawPath(cap, stroke(darker(colour, 0.4f), 0.8f))
            text(c, "C", cx, cy + 0.8f, d * 0.46f, faded(WHITE, 0.3f))
            text(c, "C", cx, cy, d * 0.46f, darker(colour, 0.2f))
            if (glossy) gloss(c, cap, 0.34f)
            return
        }
        shadow(c, Path().apply { addCircle(cx, cy, r, Path.Direction.CW) }, 3f, 3f, 0.55f)
        val top = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(cx - d * 0.2f, cy - d * 0.24f, d * 0.8f, intArrayOf(lighter(colour, 0.26f), colour, darker(colour, 0.26f)),
                floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP)
        }
        c.drawCircle(cx, cy, r, top)
        c.drawCircle(cx, cy, r - 0.4f, stroke(darker(colour, 0.4f), 0.8f))
        if (flat) {
            // A flat disc with a ridged rim.
            val ridge = stroke(faded(darker(colour, 0.3f), 0.7f), 1f)
            for (i in 0 until 24) {
                val a = Math.toRadians(i * 15.0)
                c.drawLine(cx + (r - 4) * cos(a).toFloat(), cy + (r - 4) * sin(a).toFloat(), cx + (r - 1) * cos(a).toFloat(), cy + (r - 1) * sin(a).toFloat(), ridge)
            }
            c.drawCircle(cx, cy, r * 0.62f, vertical(cy - r, cy + r, darker(colour, 0.08f), lighter(colour, 0.06f)))
        } else {
            // A dished top for the thumb.
            c.drawCircle(cx, cy, r * 0.66f, vertical(cy - r, cy + r, darker(colour, 0.18f), lighter(colour, 0.1f)))
            c.drawCircle(cx, cy + 0.6f, r * 0.66f, stroke(faded(WHITE, 0.2f), 0.8f))
            // The GameCube's main stick: a few faint rings on its top.
            if (l.kind == SkinKind.GameCube) for (k in 1..3) c.drawCircle(cx, cy, r * 0.66f * k / 4, stroke(faded(darker(colour, 0.2f), 0.45f), 0.7f))
        }
        // Gloss on the rim, above the dished top.
        if (glossy) specular(c, cx, cy, r * 1.08f)
    }
}

// ---- Full view ------------------------------------------------------------------------------------------------------

/** A button of the full-screen overlay: libretro's buttons, and its picture at rest and pressed. */
class OverlayButton(val bits: Int, val rest: Sprite, val pressed: Sprite)

/** One piece of the overlay drawn, every picture placed from the piece's centre. */
class OverlayPieceArt(val under: List<Sprite>, val buttons: List<OverlayButton>, val dpad: Map<Int, Sprite>, val caps: List<StickCap>)

/** The whole overlay drawn, by piece, and the scale each was drawn at. */
class OverlayArt(val pieces: Map<String, OverlayPieceArt>, val scales: Map<String, Float>)

/**
 * The full-screen overlay's pictures, drawn once off the main thread: the console's own controls (`glass` false) in
 * `style`, or clear glass in their shapes, tinted by `tint` if there is one. The plate under the face buttons and each
 * stick's gate are drawn under them; MENU is always glass. While playing only these pictures are laid down, each where
 * its piece is, so moving a piece never draws anything again.
 */
fun renderOverlay(layout: SkinLayout, pieces: List<OverlayPiece>, style: SkinStyle, glass: Boolean, tint: Int?): OverlayArt {
    val art = Art(layout, style, bare = true)
    val out = mutableMapOf<String, OverlayPieceArt>()
    for (piece in pieces) {
        val k = piece.scale
        val o = piece.bounds.center
        fun sprite(r: Rect, draw: (Canvas) -> Unit): Sprite {
            val left = floor((r.left - o.x) * k)
            val top = floor((r.top - o.y) * k)
            val w = max(1, ceil((r.right - o.x) * k - left).toInt())
            val h = max(1, ceil((r.bottom - o.y) * k - top).toInt())
            val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val c = Canvas(bitmap)
            c.translate(-left, -top)
            c.scale(k, k)
            c.translate(-o.x, -o.y)
            draw(c)
            return Sprite(bitmap.asImageBitmap(), left, top)
        }
        val under = mutableListOf<Sprite>()
        val buttons = mutableListOf<OverlayButton>()
        val dpad = mutableMapOf<Int, Sprite>()
        val caps = mutableListOf<StickCap>()
        // An added button is always glass; a part's own colour shows on glass, the console's looks keep their own colours.
        val inGlass = glass || piece.extra
        val ownTint = if (inGlass) piece.tint ?: tint else tint
        val faces = piece.controls.filter { it.part == SkinPart.Face }
        if (!inGlass && faces.size > 1) faces.map { it.frame }.reduce { a, b -> a.join(b) }.let { box ->
            under += sprite(box.inflate(40f)) { art.overlayPlate(it, faces) }
        }
        for (shown in piece.controls) {
            // A label of the player's: the same button, named otherwise.
            val control = piece.label?.let { SkinControl(shown.part, shown.group, shown.frame, shown.button, it, null, shown.stick) } ?: shown
            val f = control.frame
            when (control.part) {
                SkinPart.Face, SkinPart.Key, SkinPart.Swap -> {
                    val r = f.inflate(if (control.part == SkinPart.Face) 12f else 24f)
                    fun draw(pressed: Boolean) = sprite(r) {
                        if (inGlass) glassControl(it, art, control, pressed, ownTint) else art.control(it, control, pressed, print = true)
                    }
                    buttons += OverlayButton(control.button, draw(false), draw(true))
                }
                SkinPart.Menu -> under += sprite(f.inflate(12f)) { glassControl(it, art, control, false, ownTint) }
                SkinPart.Dpad -> for (mask in listOf(0) + directions) dpad[mask] = sprite(f.inflate(14f)) {
                    if (inGlass) glassDpad(it, f, mask, ownTint) else art.dpad(it, f, mask)
                }
                SkinPart.Stick -> {
                    under += sprite(f.inflate(12f)) {
                        if (inGlass) glassShape(it, Path().apply { addCircle(f.center.x, f.center.y, f.width / 2 - 1, Path.Direction.CW) }, false, ownTint)
                        else art.stickGate(it, control)
                    }
                    caps += StickCap(control.stick, sprite(f.inflate(12f)) {
                        if (inGlass) glassShape(it, Path().apply { addCircle(f.center.x, f.center.y, f.width * 0.28f, Path.Direction.CW) }, false, ownTint)
                        else art.stickCap(it, control)
                    }, f.width * 0.2f * k)
                }
            }
        }
        out[piece.id] = OverlayPieceArt(under, buttons, dpad, caps)
    }
    return OverlayArt(out, pieces.associate { it.id to it.scale })
}

/** Lays the overlay down, each piece where it is now: the only drawing done while playing. */
fun DrawScope.drawOverlay(pieces: List<OverlayPiece>, art: OverlayArt, held: Int, lean: Offset, lean2: Offset, opacity: Float = 1f) {
    for (piece in pieces) {
        val drawn = art.pieces[piece.id] ?: continue
        // Each piece at its own opacity, or the overlay's, as one layer, so its plate doesn't show through its buttons.
        val alpha = (piece.alpha ?: opacity).coerceIn(0f, 1f)
        val layered = alpha < 0.999f
        if (layered) drawContext.canvas.saveLayer(piece.area.inflate(60 * piece.scale), androidx.compose.ui.graphics.Paint().apply { this.alpha = alpha })
        // Drawn at another size than the piece has now (while being resized): stretched to fit until it is drawn again.
        val stretch = piece.scale / (art.scales[piece.id] ?: piece.scale)
        fun put(sprite: Sprite, dx: Float = 0f, dy: Float = 0f) {
            if (stretch == 1f) drawImage(sprite.image, Offset(piece.cx + sprite.x + dx, piece.cy + sprite.y + dy))
            else drawImage(sprite.image, dstOffset = androidx.compose.ui.unit.IntOffset((piece.cx + (sprite.x + dx) * stretch).toInt(), (piece.cy + (sprite.y + dy) * stretch).toInt()),
                dstSize = androidx.compose.ui.unit.IntSize((sprite.image.width * stretch).toInt(), (sprite.image.height * stretch).toInt()))
        }
        for (sprite in drawn.under) put(sprite)
        if (drawn.dpad.isNotEmpty()) {
            var mask = 0
            if (held and Pad.UP != 0) mask = mask or UP
            if (held and Pad.DOWN != 0) mask = mask or DOWN
            if (held and Pad.LEFT != 0) mask = mask or LEFT
            if (held and Pad.RIGHT != 0) mask = mask or RIGHT
            if (mask and (UP or DOWN) == UP or DOWN) mask = mask and (UP or DOWN).inv()
            if (mask and (LEFT or RIGHT) == LEFT or RIGHT) mask = mask and (LEFT or RIGHT).inv()
            (drawn.dpad[mask] ?: drawn.dpad[0])?.let { put(it) }
        }
        for (button in drawn.buttons) put(if (held and button.bits != 0) button.pressed else button.rest)
        for (cap in drawn.caps) {
            val l = if (cap.stick == 0) lean else lean2
            put(cap.sprite, l.x * cap.travel, l.y * cap.travel)
        }
        if (layered) drawContext.canvas.restore()
    }
}

/**
 * Clear glass, as the iPhone's overlay draws it: a faint frosted body, a soft dark halo so the edge holds on bright
 * pictures, a bright rim and a highlight across the top. Pressing fills it with light; a tint colours the body.
 */
private fun glassShape(c: Canvas, shape: Path, pressed: Boolean, tint: Int?) {
    val box = RectF().also { shape.computeBounds(it, true) }
    c.drawPath(shape, stroke(faded(BLACK, 0.42f), 3.5f).apply { maskFilter = BlurMaskFilter(2.5f, BlurMaskFilter.Blur.NORMAL) })
    if (tint != null) c.drawPath(shape, fill(faded(tint, if (pressed) 0.95f else 0.72f)))
    else if (!pressed) c.drawPath(shape, fill(faded(BLACK, 0.10f)))
    c.drawPath(shape, fill(faded(WHITE, if (pressed) 0.30f else 0.08f)))
    c.drawPath(shape, vertical(box.top, box.centerY(), faded(WHITE, if (pressed) 0.12f else 0.16f), faded(WHITE, 0f)))
    c.drawPath(shape, stroke(WHITE, if (pressed) 1.8f else 1.3f).apply {
        shader = LinearGradient(0f, box.top, 0f, box.bottom, faded(WHITE, 0.85f), faded(WHITE, 0.45f), Shader.TileMode.CLAMP)
    })
}

/** A face button, key or MENU in glass, in its own shape, with its name or symbol in white. */
private fun glassControl(c: Canvas, art: Art, control: SkinControl, pressed: Boolean, tint: Int?) {
    val f = control.frame
    val inset = if (pressed) 2f else 1f
    val r = RectF(f.left + inset, f.top + inset, f.right - inset, f.bottom - inset)
    val ink = faded(WHITE, if (pressed) 1f else 0.92f)
    if (art.l.bean(control)) {
        glassShape(c, art.beanPath(control), pressed, tint)
        text(c, control.label, r.centerX(), r.centerY(), min(17f, r.height() * 0.42f), ink, halo = true)
        return
    }
    val radius = min(r.width(), r.height()) / 2
    glassShape(c, Path().apply { addRoundRect(r, radius, radius, Path.Direction.CW) }, pressed, tint)
    val symbol = control.face?.symbol
    if (symbol != null) {
        art.drawSymbol(c, symbol, r.centerX(), r.centerY(), min(r.width(), r.height()), ink)
        return
    }
    val title = control.label.uppercase()
    val size = if (title.length > 2) min(10f, (r.width() - 12) / (title.length * 0.74f)) else min(19f, r.height() * 0.42f)
    text(c, title, r.centerX(), r.centerY(), size, ink, halo = true)
}

/** The d-pad in glass: one cross, the arm held filled with light, an arrow on each arm. */
private fun glassDpad(c: Canvas, frame: Rect, mask: Int, tint: Int?) {
    val cx = frame.center.x
    val cy = frame.center.y
    val half = frame.width / 2 - 1
    val arm = frame.width * 0.34f
    val corner = arm * 0.3f
    val cross = Path().apply {
        addRoundRect(RectF(cx - arm / 2, cy - half, cx + arm / 2, cy + half), corner, corner, Path.Direction.CW)
        op(Path().apply { addRoundRect(RectF(cx - half, cy - arm / 2, cx + half, cy + arm / 2), corner, corner, Path.Direction.CW) }, Path.Op.UNION)
    }
    glassShape(c, cross, false, tint)
    c.save()
    c.clipPath(cross)
    for (dir in listOf(UP, DOWN, LEFT, RIGHT)) if (mask and dir != 0) c.drawRect(when (dir) {
        UP -> RectF(cx - half, cy - half, cx + half, cy - arm / 2)
        DOWN -> RectF(cx - half, cy + arm / 2, cx + half, cy + half)
        LEFT -> RectF(cx - half, cy - half, cx - arm / 2, cy + half)
        else -> RectF(cx + arm / 2, cy - half, cx + half, cy + half)
    }, fill(faded(WHITE, 0.34f)))
    c.restore()
    val size = arm * 0.22f
    val tip = half * 0.8f
    for (angle in listOf(0f, 90f, 180f, 270f)) {
        c.save()
        c.rotate(angle, cx, cy)
        c.drawPath(Path().apply {
            moveTo(cx, cy - tip)
            lineTo(cx - size, cy - tip + size * 1.2f)
            lineTo(cx + size, cy - tip + size * 1.2f)
            close()
        }, fill(faded(WHITE, 0.8f)))
        c.restore()
    }
}
