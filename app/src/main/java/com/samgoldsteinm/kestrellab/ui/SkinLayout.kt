package com.samgoldsteinm.kestrellab.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import com.samgoldsteinm.kestrellab.emulation.Pad
import com.samgoldsteinm.kestrellab.emulation.WiiController
import com.samgoldsteinm.kestrellab.library.GameSystem
import kotlin.math.max
import kotlin.math.min

/*
 * The console skins: each console drawn as its own handheld or pad, the picture in its screen and the touch buttons where
 * its buttons are. The same layouts as the iPhone app's, in the same unscaled units (390 wide upright, 840 sideways), so
 * the drawing, the touch areas and the picture all come from one place.
 */

/** Swap is the Wii U's key that shows the GamePad's screen in place of the TV's: not a pad button, the player taps it. */
enum class SkinPart { Dpad, Stick, Face, Key, Menu, Swap }
enum class SkinGroup { Dpad, LeftStick, RightStick, Faces, Keys, LeftShoulders, RightShoulders, Keypad }
enum class SkinSymbol { Triangle, Circle, Cross, Square, Up, Down, Left, Right }

/** A face button: libretro's button, its name, where it sits from the middle of its cluster, its size and own colours. */
class SkinFace(val button: Int, val label: String, val x: Float, val y: Float, val size: Float = 54f, val colour: Int? = null,
               val ink: Int? = null, val symbol: SkinSymbol? = null)

class SkinKey(val button: Int, val label: String)

/** Which buttons a console's skin has. */
class SkinSpec(val faces: List<SkinFace>, val leftShoulders: List<SkinKey>, val rightShoulders: List<SkinKey>, val keys: List<SkinKey>,
               val leftStick: Boolean = false, val rightStick: Boolean = false,
               /** A keypad drawn on the housing, three keys to a row as on the real controllers. */
               val keypad: List<SkinKey> = emptyList(),
               /** The second stick in its own colour (the GameCube's yellow C stick). */
               val rightStickColour: Int? = null,
               /** Which Wii controller the skin shows. */
               val wii: WiiController = WiiController.Nunchuk)

class SkinControl(val part: SkinPart, val group: SkinGroup?, val frame: Rect, val button: Int = 0, val label: String = "",
                  val face: SkinFace? = null, val stick: Int = 0)

/**
 * A GameCube X or Y bean, in layout units: a short, fat kidney hugging A, as on the pad. Its middle lies the same way from
 * A as the button's frame, so the arc's centre is A's: `radius` from it, `half` radians either side of `angle`, `thickness`
 * across, with round ends.
 */
class SkinBean(val cx: Float, val cy: Float, val radius: Float, val angle: Float, val half: Float, val thickness: Float) {
    /** How far a point is from the bean's middle line, round its ends too. */
    fun distance(x: Float, y: Float): Float {
        var a = kotlin.math.atan2(y - cy, x - cx)
        // The angle nearest the bean's own, then held to the arc.
        while (a - angle > Math.PI) a -= (2 * Math.PI).toFloat()
        while (angle - a > Math.PI) a += (2 * Math.PI).toFloat()
        val along = a.coerceIn(angle - half, angle + half)
        return kotlin.math.hypot(x - (cx + radius * kotlin.math.cos(along)), y - (cy + radius * kotlin.math.sin(along)))
    }
}

/** The clear space between two face buttons' caps: their holes in the housing (about 2 each) and a gap between those. */
internal const val FACE_GAP = 9f

/**
 * How the beans sit round A, in A's radius: a little shorter than A is wide, about 40% as thick, with 45% of A's radius
 * between their faces, so the dark holes round both stay clearly apart (about 30% of A's radius between them).
 */
internal const val BEAN_LONG = 2f
internal const val BEAN_THICK = 0.82f
/** The gap between the faces of A and each button round it. */
internal const val CUBE_GAP = 0.45f
internal const val BEAN_REACH = 1f + CUBE_GAP + BEAN_THICK / 2
private const val BEAN_HALF = 0.28f
/** Y lies almost flat above A, a little left of its centre; X stands almost upright to its right, a little above. */
internal fun beanAngle(label: String) = Math.toRadians(if (label == "X") -15.0 else -105.0).toFloat()

/** The bean whose frame (BEAN_LONG by BEAN_THICK of A's radius, centred on the bean's middle) is `frame`. */
fun skinBean(label: String, frame: Rect): SkinBean {
    val r = max(frame.width, frame.height) / BEAN_LONG
    val reach = r * BEAN_REACH
    val angle = beanAngle(label)
    return SkinBean(frame.center.x - reach * kotlin.math.cos(angle), frame.center.y - reach * kotlin.math.sin(angle), reach, angle, BEAN_HALF,
        r * BEAN_THICK)
}

/** True for a control drawn as a GameCube bean. */
fun SkinLayout.bean(control: SkinControl) = kind == SkinKind.GameCube && control.part == SkinPart.Face && (control.label == "X" || control.label == "Y")

/** Everything in one console's skin for one screen shape, in layout units. */
class SkinLayout(
    val system: GameSystem,
    val kind: SkinKind,
    val wide: Boolean,
    val size: Size,
    val deck: Rect,
    val window: Rect?,
    /** For two-screen consoles, where each screen lands inside `window`. */
    val screens: List<Rect>,
    val stamp: Offset,
    val controls: List<SkinControl>,
    /** How far the housing was stretched to fill its screen (1 = as designed). */
    val vScale: Float,
    /** The 3DS upright: the dark bezel runs the full width beside the touch screen, where L and R sit. */
    val fullWidthBezel: Boolean = false,
    /** The second stick in its own colour, if it has one. */
    val rightStickColour: Int? = null,
) {
    /** The DS, 3DS and Game Boy Advance SP upright: a lid above the hinge, the buttons below. */
    val folding get() = !wide && (kind == SkinKind.Ds || kind == SkinKind.N3ds || kind == SkinKind.Gba)
}

/** The iPhone's skins, grouped by the layout each console borrows. */
enum class SkinKind { Ds, N3ds, Gba, Gb, Gbc, Nes, Snes, SixButton, N64, Ps, Vita, Psp, Dreamcast, NeoGeo, GameCube, Wii, WiiU, Xbox, Keypad, Generic }

private fun kindOf(system: GameSystem) = when (system) {
    GameSystem.Ds -> SkinKind.Ds
    GameSystem.N3ds -> SkinKind.N3ds
    GameSystem.GameBoyAdvance -> SkinKind.Gba
    GameSystem.GameBoy -> SkinKind.Gb
    GameSystem.GameBoyColor -> SkinKind.Gbc
    GameSystem.Nes -> SkinKind.Nes
    GameSystem.Snes, GameSystem.Uzebox -> SkinKind.Snes
    GameSystem.Genesis, GameSystem.SegaCd, GameSystem.Saturn -> SkinKind.SixButton
    GameSystem.N64 -> SkinKind.N64
    GameSystem.Ps1, GameSystem.Ps2 -> SkinKind.Ps
    GameSystem.Vita -> SkinKind.Vita
    GameSystem.Psp -> SkinKind.Psp
    GameSystem.Dreamcast -> SkinKind.Dreamcast
    GameSystem.NeoGeo, GameSystem.NeoGeoCd, GameSystem.Arcade, GameSystem.Naomi, GameSystem.Atomiswave -> SkinKind.NeoGeo
    GameSystem.GameCube -> SkinKind.GameCube
    GameSystem.Wii -> SkinKind.Wii
    // The Switch's buttons are where the GamePad has them: ZL and L, R and ZR, two sticks, minus and plus.
    GameSystem.WiiU, GameSystem.Switch, GameSystem.Switch2 -> SkinKind.WiiU
    GameSystem.Xbox -> SkinKind.Xbox
    GameSystem.Atari5200, GameSystem.ColecoVision, GameSystem.Intellivision, GameSystem.Jaguar, GameSystem.Odyssey2, GameSystem.Chip8,
    GameSystem.MyVision, GameSystem.GameAndWatch -> SkinKind.Keypad
    else -> SkinKind.Generic
}

// ---- Which buttons --------------------------------------------------------------------------------------------------

/** iPhone OS games play in touchHLE's own window, where these buttons never show. */
private val glassOnly = setOf(GameSystem.IphoneOs)

private fun diamond(main: List<Pair<Int, String>>, size: Float, spread: Float, colours: List<Int?> = listOf(null, null, null, null),
                    inks: List<Int?> = listOf(null, null, null, null), symbols: List<SkinSymbol?> = listOf(null, null, null, null),
                    labels: List<String>? = null): List<SkinFace> {
    // The touch layout's order: lower, right, left, upper.
    val spots = listOf(0f to spread, spread to 0f, -spread to 0f, 0f to -spread)
    return main.take(4).mapIndexed { i, (button, label) ->
        SkinFace(button, labels?.get(i) ?: label, spots[i].first, spots[i].second, size, colours[i], inks[i], symbols[i])
    }
}

private fun placed(main: List<Pair<Int, String>>, spots: List<Triple<Float, Float, Float>>) =
    main.zip(spots).map { (pair, spot) -> SkinFace(pair.first, pair.second, spot.first, spot.second, spot.third) }

private val twoRows = listOf(Triple(-54f, 28f, 48f), Triple(0f, 16f, 48f), Triple(54f, 4f, 48f),
    Triple(-54f, -28f, 38f), Triple(0f, -40f, 38f), Triple(54f, -52f, 38f))

/** The skin's buttons, from the same buttons and names as the glass ones (`faces`), placed as the iPhone places them. */
internal fun skinSpec(system: GameSystem, wii: WiiController? = null): SkinSpec? {
    if (system in glassOnly) return null
    val f = faces(system, wii)
    val controller = wii ?: WiiController.Nunchuk
    // The N64's C buttons, the Virtual Boy's second pad and the WonderSwan's Y pad are drawn as buttons of their own.
    val keypad = if (system in setOf(GameSystem.N64, GameSystem.VirtualBoy, GameSystem.WonderSwan)) emptyList()
        else f.extra.map { SkinKey(it.first, it.second) }
    var rightStickColour: Int? = null
    val keys = listOfNotNull(f.select?.let { SkinKey(Pad.SELECT, it) }, f.start?.let { SkinKey(Pad.START, it) }).toMutableList()
    var left = listOfNotNull(f.left, f.left2).map { SkinKey(it.first, it.second) }
    var right = listOfNotNull(f.right2, f.right).map { SkinKey(it.first, it.second) }
    val main = f.main
    val shapes = listOf(SkinSymbol.Cross, SkinSymbol.Circle, SkinSymbol.Square, SkinSymbol.Triangle)
    val shapeInks = listOf(0xFF6C97EE.toInt(), 0xFFE5604F.toInt(), 0xFFE08FC9.toInt(), 0xFF39C29A.toInt())
    val shapeNames = listOf("Cross", "Circle", "Square", "Triangle")
    val faces: List<SkinFace> = when (system) {
        GameSystem.Nes, GameSystem.GameBoy, GameSystem.GameBoyColor, GameSystem.GameBoyAdvance ->
            placed(main, listOf(Triple(-40f, 26f, 64f), Triple(40f, -26f, 64f)))
        GameSystem.Ds, GameSystem.N3ds -> diamond(main, 46f, 44f)
        GameSystem.Snes -> {
            val dark = 0xFF4A2E9E.toInt()
            val light = 0xFFC4BAEE.toInt()
            diamond(main, 52f, 50f, listOf(dark, dark, light, light), listOf(0xFFFFFFFF.toInt(), 0xFFFFFFFF.toInt(), dark, dark))
        }
        GameSystem.Ps1, GameSystem.Ps2, GameSystem.Psp, GameSystem.Vita -> diamond(main, 52f, 50f, inks = shapeInks, symbols = shapes, labels = shapeNames)
        GameSystem.Dreamcast -> diamond(main, 52f, 50f, labels = listOf("A", "B", "X", "Y"))
        GameSystem.Genesis, GameSystem.SegaCd, GameSystem.Saturn -> placed(main, twoRows)
        GameSystem.N64 -> {
            val yellow = 0xFFF2C230.toInt()
            val ink = 0xFF4A3B00.toInt()
            listOf(SkinFace(Pad.B, "A", -30f, 46f, 56f, 0xFF1C5FD6.toInt()), SkinFace(Pad.Y, "B", -66f, 2f, 50f, 0xFF1E9E4A.toInt()),
                SkinFace(Pad.X, "C up", 44f, -62f, 36f, yellow, ink, SkinSymbol.Up), SkinFace(Pad.L, "C left", 12f, -30f, 36f, yellow, ink, SkinSymbol.Left),
                SkinFace(Pad.R, "C right", 76f, -30f, 36f, yellow, ink, SkinSymbol.Right), SkinFace(Pad.A, "C down", 44f, 2f, 36f, yellow, ink, SkinSymbol.Down))
        }
        GameSystem.NeoGeo -> {
            val colours = listOf(0xFFD8343A, 0xFFF2C230, 0xFF2FA35A, 0xFF2F6FDE).map { it.toInt() }
            val spots = listOf(-81f to 22f, -27f to 4f, 27f to -6f, 81f to -10f)
            main.take(4).mapIndexed { i, (button, label) ->
                SkinFace(button, label, spots[i].first, spots[i].second, 48f, colours[i], if (i == 1) 0xFF1E1E22.toInt() else 0xFFFFFFFF.toInt())
            }
        }
        GameSystem.NeoGeoCd -> {
            // The CD pad: the Neo Geo's four coloured buttons, level in one row.
            val colours = listOf(0xFFD8343A, 0xFFF2C230, 0xFF2FA35A, 0xFF2F6FDE).map { it.toInt() }
            main.take(4).mapIndexed { i, (button, label) ->
                SkinFace(button, label, -78f + 52f * i, 0f, 46f, colours[i], if (i == 1) 0xFF1E1E22.toInt() else 0xFFFFFFFF.toInt())
            }
        }
        GameSystem.VirtualBoy -> placed(main, listOf(Triple(-36f, 52f, 52f), Triple(36f, 36f, 52f))) + listOf(
            // The right pad's cross sits clear above B and A, as on the real controller.
            SkinFace(Pad.L2, "Right pad up", 0f, -68f, 32f, symbol = SkinSymbol.Up), SkinFace(Pad.R2, "Right pad left", -30f, -38f, 32f, symbol = SkinSymbol.Left),
            SkinFace(Pad.R3, "Right pad right", 30f, -38f, 32f, symbol = SkinSymbol.Right), SkinFace(Pad.L3, "Right pad down", 0f, -8f, 32f, symbol = SkinSymbol.Down))
        GameSystem.PokemonMini -> {
            left = listOf(SkinKey(Pad.L, "SHAKE"))
            right = emptyList()
            placed(main, listOf(Triple(-44f, 24f, 54f), Triple(20f, -4f, 54f))) + SkinFace(Pad.R, "C", 66f, -48f, 40f)
        }
        GameSystem.WonderSwan -> {
            left = listOf(SkinKey(Pad.L, "Y4"), SkinKey(Pad.L2, "Y3"))
            right = listOf(SkinKey(Pad.R2, "Y1"), SkinKey(Pad.R, "Y2"))
            placed(main, listOf(Triple(-34f, 18f, 56f), Triple(34f, -18f, 56f)))
        }
        GameSystem.Lynx, GameSystem.NeoGeoPocket -> placed(main, listOf(Triple(-34f, 18f, 56f), Triple(34f, -18f, 56f)))
        GameSystem.PcEngine, GameSystem.SuperGrafx, GameSystem.Sg1000, GameSystem.MasterSystem, GameSystem.Atari7800, GameSystem.ColecoVision ->
            placed(main, listOf(Triple(-38f, 0f, 60f), Triple(38f, 0f, 60f)))
        GameSystem.GameCube -> {
            // The big green A, the red B, the grey X and Y beans; the layout puts them round A.
            rightStickColour = 0xFFF2C230.toInt()
            val grey = 0xFFC9CBD3.toInt()
            val ink = 0xFF3E3496.toInt()
            main.map { (button, label) ->
                when (label) {
                    "A" -> SkinFace(button, label, 4f, 12f, 74f, 0xFF19A974.toInt())
                    "B" -> SkinFace(button, label, -56f, 48f, 44f, 0xFFD7373F.toInt())
                    "X" -> SkinFace(button, label, 66f, 2f, 44f, grey, ink)
                    else -> SkinFace(button, label, -6f, -54f, 44f, grey, ink)
                }
            }
        }
        GameSystem.Wii -> when (controller) {
            WiiController.Sideways -> {
                // Held like an old pad: 1 and 2 under the right thumb with A and B beside them. The Remote's own A and B
                // are on the glass buttons' shoulders; here they join the cluster.
                left = listOfNotNull(f.right2).map { SkinKey(it.first, it.second) }
                right = emptyList()
                val spots = mapOf("1" to (0f to -54f), "2" to (-54f to 0f), "A" to (54f to 0f), "B" to (0f to 54f))
                (main + listOfNotNull(f.left, f.right)).map { (button, label) ->
                    val spot = spots[label] ?: (0f to 0f)
                    SkinFace(button, label, spot.first, spot.second, 56f)
                }
            }
            WiiController.Classic -> diamond(main, 44f, 44f)
            WiiController.Nunchuk -> {
                // Minus and plus beside HOME, 1 and 2 low on the Remote; Swing and Shake on the shoulders.
                keys.clear()
                listOfNotNull(f.left, f.start?.let { Pad.START to it }, f.select?.let { Pad.SELECT to it }, f.right)
                    .forEach { keys += SkinKey(it.first, it.second) }
                left = listOfNotNull(f.left2).map { SkinKey(it.first, it.second) }
                right = listOfNotNull(f.right2).map { SkinKey(it.first, it.second) }
                main.map { (button, label) -> SkinFace(button, label, 0f, 0f, 50f) }
            }
        }
        GameSystem.WiiU, GameSystem.Switch, GameSystem.Switch2 -> diamond(main, 44f, 42f)
        GameSystem.Xbox -> {
            // The four coloured buttons, with White and Black under them as on the first pad.
            val colours = listOf(0xFF3FA34D, 0xFFD8343A, 0xFF2F6FDE, 0xFFF2C230).map { it.toInt() }
            val inks = listOf(0xFFFFFFFF, 0xFFFFFFFF, 0xFFFFFFFF, 0xFF1E1E22).map { it.toInt() }
            val small = listOfNotNull(f.left?.let { SkinFace(it.first, it.second, -26f, 82f, 30f, 0xFFEDEDF0.toInt(), 0xFF2A2A2E.toInt()) },
                f.right?.let { SkinFace(it.first, it.second, 26f, 82f, 30f, 0xFF1C1C1F.toInt(), 0xFFD9DADF.toInt()) })
            left = listOfNotNull(f.left2).map { SkinKey(it.first, it.second) }
            right = listOfNotNull(f.right2).map { SkinKey(it.first, it.second) }
            diamond(main, 52f, 50f, colours, inks) + small
        }
        GameSystem.Intellivision -> main.map { (button, label) ->
            // The three side action buttons, as the iPhone has them.
            when (label) {
                "TOP" -> SkinFace(button, label, 0f, -40f, 52f)
                "L" -> SkinFace(button, label, -40f, 22f, 52f)
                else -> SkinFace(button, label, 40f, 22f, 52f)
            }
        }
        GameSystem.Chip8 -> diamond(main, 46f, 44f)
        GameSystem.MyVision -> diamond(main, 48f, 44f)
        else -> when {
            main.size == 1 -> placed(main, listOf(Triple(0f, 0f, 72f)))
            main.size == 2 -> placed(main, listOf(Triple(-38f, 14f, 58f), Triple(38f, -14f, 58f)))
            main.size == 3 -> placed(main, listOf(Triple(-58f, 24f, 56f), Triple(0f, -8f, 56f), Triple(58f, -20f, 56f)))
            f.row -> placed(main, (0 until 4).map { Triple(-75f + 50f * it, 0f, 44f) })
            main.size == 4 -> diamond(main, 52f, 50f)
            else -> placed(main, twoRows)
        }
    }
    if (system == GameSystem.Atari7800) {
        // The console's own switches, between the grips as on the iPhone: RESET with SELECT and PAUSE.
        f.right?.let { keys.add(0, SkinKey(it.first, it.second)) }
        right = emptyList()
    }
    return SkinSpec(faces, left, right, keys, leftStick = f.stick != Stick.None, rightStick = f.second, keypad = keypad,
        rightStickColour = rightStickColour, wii = controller)
}

// ---- Colours --------------------------------------------------------------------------------------------------------

/** How far the KESTREL stamp keeps from every control, and from the housing's edge with its rounded rim. */
internal const val STAMP_CLEAR = 10f
internal const val STAMP_EDGE = 22f

/** Where the KESTREL stamp goes: its centre, whether the rules either side fit, and its scale. */
internal class StampSpot(val x: Float, val y: Float, val rules: Boolean, val scale: Float)

/**
 * The KESTREL stamp's place, `half` its name's half width and `size` its letters' height: the nearest spot to the layout's
 * own that is clear of every control and the screen and inside the housing's rim, with the rules if they fit, higher or
 * lower if nothing on its own line is free; smaller, down to 70%, only on a housing with no room for it whole.
 */
internal fun SkinLayout.stampSpot(half: Float, size: Float): StampSpot {
    for (scale in listOf(1f, 0.85f, 0.7f)) stampFits(half * scale, size * scale)?.let { (x, y, rules) -> return StampSpot(x, y, rules, scale) }
    return StampSpot(stamp.x.coerceIn(half + STAMP_EDGE, max(half + STAMP_EDGE, this.size.width - half - STAMP_EDGE)), stamp.y, false, 0.7f)
}

/** The nearest clear spot for a stamp this size, or null. */
private fun SkinLayout.stampFits(half: Float, size: Float): Triple<Float, Float, Boolean>? {
    val lens = window?.inflate(12f + STAMP_CLEAR)
    fun clear(x: Float, y: Float, reach: Float): Boolean {
        if (x - reach < STAMP_EDGE || x + reach > this.size.width - STAMP_EDGE) return false
        if (y - size * 0.55f < 10 || y + size * 0.55f > this.size.height - 12) return false
        val name = Rect(x - reach, y - size * 0.55f, x + reach, y + size * 0.55f)
        if (lens != null && lens.overlaps(name)) return false
        return controls.none { it.frame.inflate(STAMP_CLEAR).overlaps(name) }
    }
    // Near its own line first; on a crowded housing, wherever there is room, nearest first.
    val rows = (1..(this.size.height / 6).toInt()).flatMap { listOf(it * 6f, -it * 6f) }
    for (dy in listOf(0f) + rows) for (rules in listOf(true, false)) {
        val y = stamp.y + dy
        val reach = half + if (rules) 22 else 0
        var step = 0f
        while (step < this.size.width) {
            if (clear(stamp.x + step, y, reach)) return Triple(stamp.x + step, y, rules)
            if (step > 0 && clear(stamp.x - step, y, reach)) return Triple(stamp.x - step, y, rules)
            step += 4
        }
    }
    return null
}

/** The colours of one skin. Colours are 0xAARRGGBB. */
data class SkinStyle(
    val shell: IntArray,
    val dpad: Int,
    val face: Int,
    val faceText: Int,
    val key: Int,
    val keyText: Int,
    /** Lettering printed on the shell. */
    val label: Int,
    val stick: Int = 0xFF3A3C44.toInt(),
    /** Start and Select as small tilted pills with their names printed underneath. */
    val slanted: Boolean = false,
    /** Face-button letters printed beside the buttons instead of on them. */
    val outside: Boolean = false,
    val faceFill: Map<String, Int> = emptyMap(),
    val faceInk: Map<String, Int> = emptyMap(),
    /** The console's own look, so its buttons keep their own colours. */
    val original: Boolean = true,
    /** See-through coloured plastic, with the inside showing faintly. */
    val translucent: Boolean = false,
    /** Brushed metal: a fine grain and a band of reflected light. */
    val metallic: Boolean = false,
    /** A ring of rainbow light round each stick. */
    val rgbLights: Boolean = false,
) {
    fun fill(face: SkinFace) = faceFill[face.label] ?: face.colour ?: this.face
    fun ink(face: SkinFace) = faceInk[face.label] ?: face.ink ?: faceText
}

internal fun c(hex: Long) = (0xFF000000 or hex).toInt()

private fun make(shell: Long, deep: Long, dpad: Long, face: Long, faceText: Long = 0xFFFFFF, key: Long, keyText: Long = 0xFFFFFF, label: Long,
                 slanted: Boolean = false, outside: Boolean = false, stick: Long = 0x3A3C44) =
    SkinStyle(intArrayOf(c(shell), c(deep)), c(dpad), c(face), c(faceText), c(key), c(keyText), c(label), c(stick), slanted, outside)

/** The console's own colours, as the iPhone's `PadStyle.original` has them. */
internal fun originalStyle(system: GameSystem): SkinStyle = when (system) {
    GameSystem.Nes -> make(0xD9D8D4, 0xBEBDB9, dpad = 0x1B1B1E, face = 0xD8392F, key = 0x3A3A3E, label = 0xD8392F, outside = true)
    GameSystem.Snes -> make(0xD3CFD8, 0xB7B2BF, dpad = 0x55565D, face = 0x4B3FA8, key = 0x5A5A63, label = 0x6E6A7A, slanted = true, outside = true)
    // The black six-button pad, for the Genesis and the Sega CD alike.
    GameSystem.Genesis, GameSystem.SegaCd -> make(0x2A2A2D, 0x121213, dpad = 0x2B2B2E, face = 0x2A2A2D, faceText = 0xE2403A, key = 0x9C9DA3,
        keyText = 0x202024, label = 0xC9CACF)
    GameSystem.GameBoy -> make(0xCFCCC2, 0xB2AFA6, dpad = 0x26262A, face = 0xA3215F, key = 0x86838B, label = 0x2B2F86, slanted = true, outside = true)
    GameSystem.GameBoyColor -> make(0x8257E0, 0x5631AE, dpad = 0x26232F, face = 0x26232F, faceText = 0xD9CCFF, key = 0x26232F, keyText = 0xD9CCFF,
        label = 0xE4DAFF, slanted = true)
    GameSystem.N64 -> make(0xD4D4D8, 0xB2B2B8, dpad = 0x86878E, face = 0x1C5FD6, key = 0xC8232B, label = 0x55555C, stick = 0xE6E7EC)
    GameSystem.Ps1 -> make(0xC6C7CD, 0xA4A6AE, dpad = 0x2B2C31, face = 0x2B2C31, key = 0x2B2C31, label = 0x4A4C55)
    // The pad's own coloured buttons: A red, B blue, X yellow, Y green.
    GameSystem.Dreamcast -> make(0xC6C7CD, 0xA4A6AE, dpad = 0x2B2C31, face = 0x2B2C31, key = 0x2B2C31, label = 0x4A4C55).copy(
        faceFill = mapOf("A" to c(0xD0313B), "B" to c(0x2C64C8), "X" to c(0xE9BE2E), "Y" to c(0x23934A)),
        faceInk = mapOf("A" to c(0xFFFFFF), "B" to c(0xFFFFFF), "X" to c(0x3A2E00), "Y" to c(0xFFFFFF)))
    GameSystem.MasterSystem -> make(0x29292D, 0x111113, dpad = 0x1C1C1F, face = 0x1C1C1F, faceText = 0xEDEDF0, key = 0x3A3A3F, label = 0xD8392F)
    GameSystem.Sg1000 -> make(0x4C4D53, 0x2E2F34, dpad = 0x1E1F22, face = 0xC8312B, key = 0x2A2B2F, label = 0xE7E7EA)
    GameSystem.GameGear -> make(0x2C2C31, 0x111114, dpad = 0x1E1E22, face = 0x25263A, faceText = 0xC9D3F2, key = 0x2F57B8, label = 0x8FA6E0)
    GameSystem.Atari2600 -> make(0x2A2522, 0x13100E, dpad = 0x1C1C1E, face = 0xC8312B, key = 0x8E8F95, keyText = 0x1E1E22, label = 0xE0B77A)
    GameSystem.VirtualBoy -> make(0x35363B, 0x18191C, dpad = 0x17171A, face = 0x55565C, faceText = 0xEDEDF0, key = 0x232327, keyText = 0xD5D6DA,
        label = 0xD8392F)
    GameSystem.Lynx -> make(0x3A3B40, 0x1E1F23, dpad = 0x17171A, face = 0x6A6C73, faceText = 0xEDEDF0, key = 0x1C1C20, keyText = 0xD5D6DA, label = 0xE7A33B)
    GameSystem.NeoGeoPocket -> make(0x2E2F34, 0x141518, dpad = 0xB9BBC2, face = 0xE9E9EC, faceText = 0x24252A, key = 0x55565C, label = 0xC9CACF)
    GameSystem.WonderSwan -> make(0xEDEDEF, 0xCFD0D5, dpad = 0xA9ABB3, face = 0x7E8798, faceText = 0xFFFFFF, key = 0xA9ABB3, keyText = 0x2B2D33,
        label = 0x4B5568)
    GameSystem.PcEngine -> make(0xE6E6E3, 0xC9C9C5, dpad = 0x26262A, face = 0x1E1E21, faceText = 0xEDEDF0, key = 0x4A4B51, label = 0x2A2A2E)
    GameSystem.NeoGeo, GameSystem.Arcade, GameSystem.Naomi, GameSystem.Atomiswave -> make(0x232327, 0x0B0B0D, dpad = 0x1C1C20, face = 0xD8343A, key = 0xD9DADF, keyText = 0x1E1E22, label = 0xC9CACF)
    // The CD pad: the same black, a little lighter, with grey keys.
    GameSystem.NeoGeoCd -> make(0x2A2A2F, 0x111114, dpad = 0x1C1C20, face = 0xD8343A, key = 0x8E8F96, keyText = 0x1E1E22, label = 0xC9CACF)
    GameSystem.Saturn -> make(0x2E2E33, 0x151517, dpad = 0x2B2B2F, face = 0x3A3A40, faceText = 0xD9DADF, key = 0x8E8F96, keyText = 0x1E1E22, label = 0xC9CACF)
    GameSystem.GameBoyAdvance -> make(0x5D58C2, 0x3B3690, dpad = 0xDCDDE6, face = 0xDCDDE6, faceText = 0x3B3690, key = 0xC4C6D4, keyText = 0x3B3690,
        label = 0xFFFFFF)
    GameSystem.Ps2 -> make(0x24252B, 0x0C0D10, dpad = 0x3A3C44, face = 0x3A3C44, key = 0x3A3C44, label = 0xD8D9DE)
    GameSystem.Ds -> make(0xE5E7EC, 0xC3C6CE, dpad = 0xD3D5DA, face = 0xCDCFD5, faceText = 0x50535C, key = 0xCDCFD5, keyText = 0x50535C, label = 0x5B5E68)
    GameSystem.Psp, GameSystem.Vita -> make(0x1C1D21, 0x050506, dpad = 0x17181B, face = 0x141518, faceText = 0xB4B6BD, key = 0x17181B, keyText = 0xC8CAD0,
        label = 0xC8CAD0, stick = 0x2A2B30)
    GameSystem.N3ds -> make(0x2191BD, 0x0F5F84, dpad = 0x2797C4, face = 0x2797C4, faceText = 0xE6F4FA, key = 0x1A7FA9, label = 0xE6F4FA, stick = 0xC8C9DA)
    GameSystem.Atari7800 -> make(0x2A2A2E, 0x101012, dpad = 0x1C1C1F, face = 0xC8312B, key = 0x55565C, label = 0xC9CACF)
    GameSystem.PokemonMini -> make(0x4C7FD0, 0x2C5AA6, dpad = 0x3A3C44, face = 0xB9BBC2, faceText = 0x24252A, key = 0x3A3C44, label = 0xFFFFFF)
    GameSystem.Msx -> make(0x2A2A2E, 0x111113, dpad = 0x3A3B40, face = 0xC8312B, key = 0x6E6F75, keyText = 0xEDEDF0, label = 0xD9DADF)
    GameSystem.ChannelF -> make(0x5B3A22, 0x2E1D10, dpad = 0x1C1C1F, face = 0xE07A2E, key = 0x2A2A2E, label = 0xE9D2B0)
    GameSystem.Vectrex -> make(0x26262A, 0x0D0D0F, dpad = 0x1C1C1F, face = 0x6A6C73, faceText = 0xEDEDF0, key = 0x3A3A3F, label = 0xE9E9EC)
    GameSystem.SuperCassetteVision -> make(0xB8262A, 0x7A1518, dpad = 0x1C1C1F, face = 0x1C1C1F, faceText = 0xEDEDF0, key = 0x2A2A2E, label = 0xFFFFFF)
    GameSystem.SuperGrafx -> make(0x2C2C30, 0x121214, dpad = 0x1C1C1F, face = 0x1E1E21, faceText = 0xEDEDF0, key = 0x6A6C73, label = 0xC9CACF)
    GameSystem.Supervision -> make(0x8E9096, 0x64666C, dpad = 0x2A2B2F, face = 0x2A2B2F, faceText = 0xE6E7EB, key = 0x3A3B40, label = 0x1E1F22)
    GameSystem.MegaDuck -> make(0xC8C9CC, 0xA9AAAE, dpad = 0x2B2C31, face = 0x4A4B52, faceText = 0xEDEDF0, key = 0x4A4B52, label = 0x2B2C31)
    GameSystem.Pico8 -> make(0x1D2B53, 0x10172E, dpad = 0x7E2553, face = 0xFF77A8, faceText = 0x1D2B53, key = 0x7E2553, label = 0xFFF1E8)
    GameSystem.Tic80 -> make(0x1A1C2C, 0x0C0D16, dpad = 0x333C57, face = 0x38B764, faceText = 0x1A1C2C, key = 0x333C57, label = 0xF4F4F4)
    GameSystem.Wasm4 -> make(0xE0F8CF, 0x86C06C, dpad = 0x306850, face = 0x306850, faceText = 0xE0F8CF, key = 0x306850, label = 0x071821)
    GameSystem.LowResNx -> make(0x2E2A4F, 0x17142E, dpad = 0x4B4580, face = 0xF2B544, faceText = 0x17142E, key = 0x4B4580, label = 0xF2EFE6)
    GameSystem.Arduboy -> make(0xEDEDEF, 0xCFD0D5, dpad = 0x2A2B2F, face = 0x2A2B2F, faceText = 0xEDEDF0, key = 0x2A2B2F, label = 0x2A2B2F)
    GameSystem.GameCube -> make(0x5E52C8, 0x3E3496, dpad = 0xCDCED6, face = 0x19A974, key = 0xC9CAD2, keyText = 0x6A6C7A, label = 0xFFFFFF, stick = 0xD2D3DA)
    GameSystem.Wii -> make(0xF8F8FA, 0xE1E2E8, dpad = 0xF1F2F5, face = 0xF4F5F8, faceText = 0x8E9198, key = 0xF4F5F8, keyText = 0x8E9198,
        label = 0x8A90A0, stick = 0xF6F7F9)
    GameSystem.WiiU -> make(0x1C1D21, 0x050506, dpad = 0x17181B, face = 0x141518, faceText = 0xB4B6BD, key = 0x17181B, keyText = 0xC8CAD0,
        label = 0xC8CAD0, stick = 0x2A2B30)
    // The iPhone has no Xbox skin: a dark charcoal pad with the four coloured buttons.
    GameSystem.Xbox -> make(0x34363B, 0x16171A, dpad = 0x2A2B30, face = 0x2A2B30, key = 0x45474E, keyText = 0xE6E7EB, label = 0xC9CACF,
        stick = 0x2E3035)
    GameSystem.Intellivision -> make(0x3A2E24, 0x1C150F, dpad = 0xB8923F, face = 0x1C1C1F, faceText = 0xE0C27A, key = 0x2A2A2E, keyText = 0xE0C27A,
        label = 0xE0C27A)
    GameSystem.ColecoVision -> make(0x2A2A2E, 0x111113, dpad = 0x1C1C1F, face = 0xC8312B, key = 0x8E8F95, keyText = 0x1E1E22, label = 0xD9DADF)
    GameSystem.Atari5200 -> make(0x2A2A2E, 0x0F0F11, dpad = 0x1C1C1F, face = 0xC8312B, key = 0x9C9DA3, keyText = 0x1E1E22, label = 0xC9CACF)
    GameSystem.Jaguar -> make(0x26262A, 0x0D0D0F, dpad = 0x1C1C1F, face = 0x1F1F22, faceText = 0xD9DADF, key = 0x5A5B61, keyText = 0xEDEDF0,
        label = 0xD8392F)
    GameSystem.Odyssey2 -> make(0x2A2A2E, 0x111113, dpad = 0x1C1C1F, face = 0xC8312B, key = 0x55565C, label = 0xC9CACF)
    GameSystem.GameAndWatch -> make(0xD9D9DC, 0xB4B5BA, dpad = 0x2A2A2E, face = 0xE2622A, key = 0xD4553A, label = 0x2A2A2E)
    GameSystem.Chip8 -> make(0xD9D3C2, 0xB9B2A0, dpad = 0x2A2A2E, face = 0x2A2A2E, key = 0x2A2A2E, label = 0x2A2A2E)
    GameSystem.MyVision -> make(0xE6E2D8, 0xC9C3B5, dpad = 0x2A2A2E, face = 0x2A2A2E, faceText = 0xEDEDF0, key = 0x55565C, label = 0x2A2A2E)
    GameSystem.Uzebox -> make(0xD3CFD8, 0xB7B2BF, dpad = 0x55565D, face = 0x4B3FA8, key = 0x5A5A63, label = 0x6E6A7A)
    GameSystem.CreatiVision -> make(0x2C2C30, 0x121214, dpad = 0x1C1C1F, face = 0xC8312B, key = 0x3A3A3F, label = 0xE9E9EC)
    GameSystem.Vmu -> make(0xF2F2F4, 0xD5D6DA, dpad = 0x8E9096, face = 0x8E9096, faceText = 0xFFFFFF, key = 0xB4B5BA, label = 0x2A2A2E)
    GameSystem.MicroW8 -> make(0x1B1B26, 0x0B0B12, dpad = 0x34344A, face = 0x7A5CFF, key = 0x34344A, label = 0xEDEDF0)
    GameSystem.GameTank -> make(0x3A6B3A, 0x22431F, dpad = 0x1C1C1F, face = 0xE8C547, faceText = 0x1C1C1F, key = 0x1C1C1F, label = 0xF2EFE6)
    else -> make(0x3A3C44, 0x1C1D22, dpad = 0x2A2B30, face = 0x2A2B30, faceText = 0xE6E7EB, key = 0x2A2B30, label = 0xD9DADF)
}

/** `a` moved towards `b` by `t`, alpha included. */
fun mix(a: Int, b: Int, t: Float): Int {
    fun ch(shift: Int) = (((a ushr shift) and 0xFF) * (1 - t) + ((b ushr shift) and 0xFF) * t).toInt().coerceIn(0, 255)
    return (ch(24) shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
}

/** Perceived brightness, from 0 (black) to 1 (white). */
fun luminance(colour: Int) = (0.299f * ((colour shr 16) and 0xFF) + 0.587f * ((colour shr 8) and 0xFF) + 0.114f * (colour and 0xFF)) / 255f

// ---- Where everything goes ------------------------------------------------------------------------------------------

private fun box(x: Float, y: Float, w: Float, h: Float) = Rect(x, y, x + w, y + h)

fun Rect.fitting(aspect: Float): Rect {
    val w = min(width, height * aspect)
    val h = w / aspect
    return Rect(center.x - w / 2, center.y - h / 2, center.x + w / 2, center.y + h / 2)
}

/** The shape of the console's picture when the game doesn't say. */
private fun defaultAspect(system: GameSystem, wide: Boolean): Float = when (system) {
    GameSystem.GameBoy, GameSystem.GameBoyColor, GameSystem.GameGear, GameSystem.MegaDuck -> 10f / 9
    GameSystem.Lynx -> 160f / 102
    GameSystem.PokemonMini, GameSystem.GameBoyAdvance, GameSystem.Vmu -> 3f / 2
    GameSystem.VirtualBoy -> 384f / 224
    GameSystem.NeoGeoPocket -> 160f / 152
    GameSystem.WonderSwan -> 14f / 9
    GameSystem.Supervision, GameSystem.Pico8, GameSystem.Wasm4, GameSystem.LowResNx, GameSystem.GameTank -> 1f
    GameSystem.Vectrex -> 330f / 410
    GameSystem.Tic80 -> 240f / 136
    GameSystem.Arduboy, GameSystem.Chip8 -> 2f
    GameSystem.Psp, GameSystem.WiiU, GameSystem.Switch, GameSystem.Switch2 -> 16f / 9
    GameSystem.Vita -> 960f / 544
    // Android's DS emulator shows the two screens one above the other, upright and sideways.
    GameSystem.Ds -> 2f / 3
    // Upright the touch screen sits under the top one; sideways it is half the size at the top one's lower right.
    GameSystem.N3ds -> if (wide) 400f / 240 + 4f / 3 * 0.5f else 400f / 480
    else -> 4f / 3
}

/**
 * The skin for `system` in a space of `fill` (any unit: only its shape counts). `aspect` is the game's own picture shape
 * when the player chose one. Null when the console keeps the glass buttons.
 */
fun skinLayout(system: GameSystem, wide: Boolean, fill: Size, aspect: Float? = null, wii: WiiController? = null): SkinLayout? {
    val spec = skinSpec(system, wii) ?: return null
    val kind = kindOf(system)
    val wideAdvance = wide && kind == SkinKind.Gba
    val wideDS = wide && (kind == SkinKind.Ds || kind == SkinKind.N3ds)
    val twoScreens = kind == SkinKind.Ds || kind == SkinKind.N3ds
    val baseTop = when (kind) {
        SkinKind.Gb, SkinKind.Gbc -> 366f
        SkinKind.Gba -> 310f
        SkinKind.Ds, SkinKind.N3ds -> 462f
        SkinKind.Psp, SkinKind.Vita, SkinKind.WiiU -> 258f
        else -> 308f
    }
    val shape = if (twoScreens) defaultAspect(system, wide) else aspect?.takeIf { it.isFinite() && it > 0f } ?: defaultAspect(system, wide)
    // Fill the screen: upright housings grow taller (first to let the picture use the whole width, then spreading the
    // controls); sideways ones grow taller for squarer screens.
    var top = baseTop
    var deckHeight = 330f
    var stretch = 1f
    val baseWide = if (wideAdvance) 404f else 360f
    if (fill.width > 0 && fill.height > 0) {
        val ratio = fill.height / fill.width
        if (!wide) {
            val extra = max(0f, min(390 * ratio, (baseTop + 330) * 1.6f) - (baseTop + 330))
            val topExtra = min(extra, max(0f, 338 / shape + 62 - baseTop))
            top += topExtra
            deckHeight += extra - topExtra
        } else {
            stretch = if (wideAdvance) 1f else max(1f, min(840 * ratio / baseWide, 1.8f))
        }
    }
    val kv = if (wide) stretch else deckHeight / 330
    val size = Size(if (wide) 840f else 390f, if (wide) baseWide * stretch else top + deckHeight)
    val y = if (wide) 0f else top
    val deck = Rect(0f, y, size.width, size.height)
    var win: Rect = if (wide) {
        val base = when {
            wideAdvance -> box(213f, 58f, 414f, 276f)
            kind == SkinKind.Ds -> box(140f, 14f, 560f, 300f)
            wideDS -> box(140f, 16f, 560f, 282f)
            kind == SkinKind.Snes -> box(222f, 23f, 396f, 275f)
            // The Wii keeps HOME, minus and plus beside the screen, so the screen takes the full height.
            kind == SkinKind.Wii -> box(180f, 20f, 480f, 320f)
            else -> box(180f, 23f, 480f, 275f)
        }
        box(base.left, base.top * stretch, base.width, base.height * stretch).fitting(shape)
    } else box(26f, 30f, 338f, top - 62).fitting(shape)

    fun dsScreens(window: Rect): List<Rect> = when {
        kind == SkinKind.Ds -> listOf(Rect(window.left, window.top, window.right, window.center.y), Rect(window.left, window.center.y, window.right, window.bottom))
        kind == SkinKind.N3ds && !wide -> {
            val unit = window.width / 400
            val upper = box(window.left, window.top, 400 * unit, 240 * unit)
            listOf(upper, box(window.center.x - 160 * unit, upper.bottom, 320 * unit, 240 * unit))
        }
        kind == SkinKind.N3ds -> {
            val unit = window.height / 240
            val upper = box(window.left, window.top, 400 * unit, window.height)
            listOf(upper, box(upper.right, window.bottom - 120 * unit, 160 * unit, 120 * unit))
        }
        else -> emptyList()
    }
    val screens = dsScreens(win)
    val sideShortcuts = kind == SkinKind.N3ds && !wide

    val result = mutableListOf<SkinControl>()
    fun add(part: SkinPart, group: SkinGroup?, x: Float, cy: Float, width: Float, height: Float = width, raw: Boolean = false,
            button: Int = 0, label: String = "", face: SkinFace? = null, stick: Int = 0) {
        val centre = y + if (raw) cy else cy * kv
        result += SkinControl(part, group, Rect(x - width / 2, centre - height / 2, x + width / 2, centre + height / 2), button, label, face, stick)
    }
    fun key(k: SkinKey, group: SkinGroup, x: Float, cy: Float, w: Float, h: Float, raw: Boolean = false) =
        add(SkinPart.Key, group, x, cy, w, h, raw, k.button, k.label)
    fun dpad(x: Float, cy: Float, w: Float, raw: Boolean = false) = add(SkinPart.Dpad, SkinGroup.Dpad, x, cy, w, w, raw)
    fun stick(index: Int, x: Float, cy: Float, w: Float, raw: Boolean = false) =
        add(SkinPart.Stick, if (index == 0) SkinGroup.LeftStick else SkinGroup.RightStick, x, cy, w, w, raw, stick = index)
    fun menu(x: Float, cy: Float, w: Float, h: Float, raw: Boolean = false) = add(SkinPart.Menu, null, x, cy, w, h, raw, label = "MENU")
    fun swap(x: Float, cy: Float, w: Float, raw: Boolean = false) = add(SkinPart.Swap, SkinGroup.Keys, x, cy, w, w, raw, label = "SWAP")
    fun point(x: Float, cy: Float) = Offset(x, y + cy * kv)
    fun faces(x: Float, cy: Float, factor: Float, size: Float = 1f) {
        val flat = kind == SkinKind.Nes
        // The Game Boy's A sits higher than B on a shallow diagonal (about 22 degrees), the Color's a little steeper (about 27).
        val rise = when (kind) { SkinKind.Gb -> 0.63f; SkinKind.Gbc -> 0.8f; else -> 1f }
        val spots = spec.faces.map { Offset(it.x * factor, if (flat) 0f else it.y * factor * rise) }
        val sizes = spec.faces.map { it.size * factor * size }
        // Neighbours keep clear of each other, holes and all: first the buttons get a little smaller (to 88%), then the
        // cluster spreads.
        var small = 1f
        var spread = 1f
        val pairs = spots.indices.flatMap { i -> (i + 1 until spots.size).map { i to it } }
        for ((i, j) in pairs) {
            val apart = (spots[i] - spots[j]).getDistance()
            val sum = (sizes[i] + sizes[j]) / 2
            if (sum > 0) small = min(small, max(0.88f, (apart - FACE_GAP) / sum))
        }
        for ((i, j) in pairs) {
            val apart = (spots[i] - spots[j]).getDistance()
            if (apart > 0) spread = max(spread, (FACE_GAP + (sizes[i] + sizes[j]) / 2 * small) / apart)
        }
        spec.faces.forEachIndexed { i, face ->
            add(SkinPart.Face, SkinGroup.Faces, x + spots[i].x * spread, cy * kv + spots[i].y * spread, sizes[i] * small, raw = true,
                button = face.button, label = face.label, face = face)
        }
    }
    fun faceAt(label: String, x: Float, cy: Float, w: Float, h: Float = w, raw: Boolean = false) {
        spec.faces.firstOrNull { it.label == label }?.let { add(SkinPart.Face, SkinGroup.Faces, x, cy, w, h, raw, button = it.button, label = it.label, face = it) }
    }
    /** A cluster's centre on a housing stretched taller than designed: it moves with the housing, spreading by at most 12%. */
    fun mid(cy: Float) = if (wide) 180 * kv + (cy - 180) * min(kv, 1.12f) else cy * kv
    fun keyAt(label: String, group: SkinGroup, x: Float, cy: Float, w: Float, h: Float, raw: Boolean = false) {
        (spec.keys + spec.leftShoulders + spec.rightShoulders).firstOrNull { it.label == label }?.let { key(it, group, x, cy, w, h, raw) }
    }
    /** The keypad, three to a row, its last row at `bottom`. */
    fun keypad(centre: Float, bottom: Float, w: Float, h: Float, stepX: Float, stepY: Float) {
        val rows = spec.keypad.chunked(3)
        rows.forEachIndexed { r, row ->
            val cy = bottom - (rows.size - 1 - r) * stepY
            row.forEachIndexed { i, k -> key(k, SkinGroup.Keypad, centre + (i - 1) * stepX, cy, w, h) }
        }
    }
    fun shoulders(keys: List<SkinKey>, right: Boolean, cy: Float, centre: Float? = null, single: Float = 66f) {
        val group = if (right) SkinGroup.RightShoulders else SkinGroup.LeftShoulders
        val width = if (keys.size > 1) 51f else single
        val mid = centre ?: if (right) (if (wide) 764f else 322f) else (if (wide) 76f else 68f)
        keys.forEachIndexed { i, k -> key(k, group, mid + (i - (keys.size - 1) / 2f) * (width + 6), cy, width, 28f) }
    }
    fun systemKeys(centre: Float, cy: Float, spacing: Float = 57f) {
        spec.keys.forEachIndexed { i, k ->
            key(k, SkinGroup.Keys, centre + (i - (spec.keys.size - 1) / 2f) * spacing, cy, if (spacing > 60) spacing - 6 else min(50f, spacing - 4), 26f)
        }
    }
    val select = { k: SkinKey -> k.button == Pad.SELECT }
    /** PokeDaisy's companion keys (TouchPad's companionFaces), as second shoulders: upright they sit with the shoulders, and
     *  sideways the Game Boy and GBA housings place them under A and B. */
    val companion = if (wide && system in com.samgoldsteinm.kestrellab.emulation.PokeDaisy.systems)
        (spec.leftShoulders + spec.rightShoulders).filter { it.button == Pad.X || it.button == Pad.Y } else emptyList()
    val wonder = system == GameSystem.WonderSwan
    val virtualBoy = system == GameSystem.VirtualBoy
    /** The WonderSwan's Y buttons: a second, smaller four-button pad above its X pad, Y1 at the top going round clockwise. */
    fun yPad(cx: Float, cy: Float, d: Float) {
        val spread = d + 5
        val spots = mapOf("Y1" to (0f to -spread), "Y2" to (spread to 0f), "Y3" to (0f to spread), "Y4" to (-spread to 0f))
        for (k in spec.leftShoulders + spec.rightShoulders) spots[k.label]?.let { (dx, dy) ->
            key(k, if (k in spec.leftShoulders) SkinGroup.LeftShoulders else SkinGroup.RightShoulders, cx + dx, cy + dy, d, d)
        }
    }
    val stamp: Offset
    when {
        kind == SkinKind.GameCube -> {
            // Main stick and d-pad on the left; the big green A ringed by B and the X and Y beans, the yellow C stick below
            // them, a small round START, Z beside the shoulders.
            val a = if (wide) Triple(752f, 162f, 60f) else Triple(276f, 186f, 70f)
            val r = a.third / 2
            faceAt("A", a.first, a.second, a.third)
            // B: about half A's size, down and to the left, close to it. Offsets from A stay true on taller housings.
            val b = r * 1.1f
            val toB = Math.toRadians(if (wide) 150.0 else 160.0)
            val bReach = r + b / 2 + r * CUBE_GAP
            faceAt("B", a.first + bReach * kotlin.math.cos(toB).toFloat(), a.second + bReach * kotlin.math.sin(toB).toFloat() / kv, b)
            for (label in listOf("X", "Y")) {
                // Beans round A: Y lying above it, X standing to its right.
                val reach = r * BEAN_REACH
                val angle = beanAngle(label)
                val long = r * BEAN_LONG
                val short = r * BEAN_THICK
                faceAt(label, a.first + reach * kotlin.math.cos(angle), a.second + reach * kotlin.math.sin(angle) / kv,
                    if (label == "Y") long else short, if (label == "Y") short else long)
            }
            if (wide) {
                for (k in spec.leftShoulders) key(k, SkinGroup.LeftShoulders, 76f, 53f, 66f, 28f)
                for (k in spec.rightShoulders) key(k, SkinGroup.RightShoulders, if (k.label == "Z") 690f else 764f, 53f, if (k.label == "Z") 56f else 66f, 28f)
                stick(0, 88f, 150f, 100f)
                dpad(88f, 262f, 70f)
                stick(1, 760f, 268f, 64f)
                for (k in spec.keys) key(k, SkinGroup.Keys, 690f, 256f, 30f, 30f)
            } else {
                for (k in spec.leftShoulders) key(k, SkinGroup.LeftShoulders, 80f, 92f, 84f, 28f)
                // R a little narrower and further right, clear of the Y bean below it.
                for (k in spec.rightShoulders) key(k, SkinGroup.RightShoulders, if (k.label == "Z") 330f else 334f, if (k.label == "Z") 26f else 86f,
                    if (k.label == "Z") 70f else 80f, 28f)
                stick(0, 80f, 170f, 96f)
                dpad(140f, 266f, 88f)
                stick(1, 252f, 278f, 76f)
                for (k in spec.keys) key(k, SkinGroup.Keys, 52f, 30f, 34f, 34f)
            }
            menu(if (wide) 88f else 195f, if (wide) 322f else 45f, if (wide) 66f else 58f, 27f)
            stamp = point(if (wide) 420f else 200f, if (wide) 338f else 62f)
        }
        kind == SkinKind.Wii && spec.wii == WiiController.Sideways -> {
            // The Remote held sideways: a big cross on the left, 1 above, 2 left of, A right of and B below the centre.
            val centre = if (wide) Offset(740f, 170f) else Offset(296f, 150f)
            for (face in spec.faces) add(SkinPart.Face, SkinGroup.Faces, centre.x + face.x, mid(centre.y) + face.y, face.size, raw = true,
                button = face.button, label = face.label, face = face)
            spec.leftShoulders.firstOrNull()?.let { key(it, SkinGroup.LeftShoulders, if (wide) 88f else 60f, 40f, 66f, 26f) }
            dpad(if (wide) 100f else 98f, mid(if (wide) 170f else 148f), if (wide) 140f else 124f, raw = true)
            // The stick tilts the Remote (steering in kart games), as Dolphin maps the left stick for this controller.
            if (spec.leftStick) stick(0, if (wide) 86f else 92f, mid(if (wide) 296f else 272f), if (wide) 76f else 80f, raw = true)
            for (k in spec.keys) {
                val minus = k.button == Pad.SELECT
                if (wide) key(k, SkinGroup.Keys, if (minus) 156f else 684f, 322f, 44f, 44f) else key(k, SkinGroup.Keys, if (minus) 134f else 256f, 40f, 44f, 44f)
            }
            menu(if (wide) 156f else 195f, 40f, 44f, 44f)
            stamp = point(if (wide) 760f else 296f, if (wide) 318f else 268f)
        }
        kind == SkinKind.Wii && spec.wii == WiiController.Classic -> {
            // L and ZL, R and ZR along the top, the cross and the four buttons either side, two sticks low in the middle,
            // minus, HOME and plus between.
            spec.leftShoulders.forEachIndexed { i, k -> key(k, SkinGroup.LeftShoulders, if (wide) 88f else 56f, (if (wide) 34f else 28f) + i * 34, if (i == 0) 76f else 60f, 26f) }
            spec.rightShoulders.forEachIndexed { i, k ->
                key(k, SkinGroup.RightShoulders, if (wide) 752f else 334f, (if (wide) 34f else 28f) + (1 - i) * 34, if (i == 1) 76f else 60f, 26f)
            }
            dpad(if (wide) 88f else 84f, mid(if (wide) 154f else 148f), if (wide) 104f else 108f, raw = true)
            val centre = if (wide) Offset(752f, 154f) else Offset(306f, 150f)
            for (face in spec.faces) add(SkinPart.Face, SkinGroup.Faces, centre.x + face.x, mid(centre.y) + face.y, face.size, raw = true,
                button = face.button, label = face.label, face = face)
            stick(0, if (wide) 88f else 136f, mid(if (wide) 284f else 268f), if (wide) 84f else 88f, raw = true)
            stick(1, if (wide) 752f else 244f, mid(if (wide) 284f else 268f), if (wide) 84f else 88f, raw = true)
            for (k in spec.keys) {
                val minus = k.button == Pad.SELECT
                if (wide) key(k, SkinGroup.Keys, if (minus) 156f else 684f, 322f, 44f, 44f) else key(k, SkinGroup.Keys, if (minus) 146f else 244f, 52f, 40f, 40f)
            }
            if (wide) menu(156f, 40f, 44f, 44f) else menu(195f, 52f, 40f, 40f)
            stamp = point(if (wide) 88f else 195f, if (wide) 344f else 96f)
        }
        kind == SkinKind.Wii -> {
            // The Remote and Nunchuk: the stick for the Nunchuk, C and Z its buttons, A and B the Remote's.
            val spots = if (wide) mapOf("C" to Triple(708f, 76f, 40f), "Z" to Triple(772f, 76f, 40f), "A" to Triple(772f, 140f, 60f), "B" to Triple(701f, 150f, 48f))
                else mapOf("C" to Triple(252f, 112f, 42f), "Z" to Triple(330f, 112f, 42f), "A" to Triple(323f, 175f, 58f), "B" to Triple(248f, 175f, 48f))
            val cluster = if (wide) 110f else 145f
            for ((label, spot) in spots) faceAt(label, spot.first, mid(cluster) + spot.second - cluster, spot.third, raw = true)
            spec.leftShoulders.firstOrNull()?.let { key(it, SkinGroup.LeftShoulders, if (wide) 88f else 60f, 40f, 66f, 26f) }
            spec.rightShoulders.firstOrNull()?.let { key(it, SkinGroup.RightShoulders, if (wide) 752f else 330f, 40f, 66f, 26f) }
            // Measured on the Remote: the cross spans 1.7 times A's diameter.
            dpad(if (wide) 88f else 92f, mid(132f), 116f, raw = true)
            stick(0, if (wide) 88f else 92f, mid(if (wide) 255f else 250f), if (wide) 100f else 104f, raw = true)
            // The right stick moves the Remote (Dolphin's pointer mode leaves the pointer to a finger on the picture).
            if (spec.rightStick) stick(1, if (wide) 747f else 309f, mid(if (wide) 236f else 261f), 76f, raw = true)
            for (k in spec.keys) {
                when {
                    k.label == "−" -> if (wide) key(k, SkinGroup.Keys, 160f, 322f, 48f, 48f) else key(k, SkinGroup.Keys, 132f, 40f, 46f, 46f)
                    k.label == "+" -> if (wide) key(k, SkinGroup.Keys, 682f, 322f, 48f, 48f) else key(k, SkinGroup.Keys, 258f, 40f, 46f, 46f)
                    k.label == "1" -> if (wide) key(k, SkinGroup.Keys, 738f, 318f, 44f, 44f) else key(k, SkinGroup.Keys, 175f, 287f, 42f, 42f)
                    else -> if (wide) key(k, SkinGroup.Keys, 794f, 318f, 44f, 44f) else key(k, SkinGroup.Keys, 231f, 287f, 42f, 42f)
                }
            }
            menu(if (wide) 156f else 195f, 40f, 44f, 44f)
            // Sideways in the corner under the stick, beside minus.
            stamp = point(if (wide) 75f else 195f, if (wide) 326f else 92f)
        }
        kind == SkinKind.WiiU -> {
            // After the GamePad: ZL and L joined in the top left corner, R and ZR in the top right, the sticks above the
            // cross and the four buttons, minus, HOME and plus along the bottom.
            val tab = if (wide) 76f else 80f
            val tabY = if (wide) 24f else 26f
            val tabH = if (wide) 32f else 34f
            val leftEdge = if (wide) 32f else 4f
            val rightEdge = if (wide) 808f else 386f
            keyAt("ZL", SkinGroup.LeftShoulders, leftEdge + tab / 2, tabY, tab, tabH)
            keyAt("L", SkinGroup.LeftShoulders, leftEdge + tab * 1.5f + (if (wide) 2f else 4f), tabY, if (wide) tab - 8 else tab - 8, tabH)
            keyAt("R", SkinGroup.RightShoulders, rightEdge - tab * 1.5f - (if (wide) 2f else 4f), tabY, if (wide) tab - 8 else tab - 8, tabH)
            keyAt("ZR", SkinGroup.RightShoulders, rightEdge - tab / 2, tabY, tab, tabH)
            stick(0, if (wide) 88f else 80f, mid(100f), 80f, raw = true)
            if (spec.rightStick) stick(1, if (wide) 752f else 310f, mid(100f), 80f, raw = true)
            dpad(if (wide) 92f else 86f, mid(if (wide) 220f else 210f), if (wide) 100f else 118f, raw = true)
            val centre = if (wide) Offset(752f, 226f) else Offset(306f, 208f)
            for (face in spec.faces) add(SkinPart.Face, SkinGroup.Faces, centre.x + face.x, mid(centre.y) + face.y, face.size, raw = true,
                button = face.button, label = face.label, face = face)
            for (k in spec.keys) {
                val minus = k.button == Pad.SELECT
                key(k, SkinGroup.Keys, if (wide) (if (minus) 52f else 788f) else (if (minus) 150f else 240f), if (wide) 322f else 296f, 40f, 40f)
            }
            if (wide) menu(420f, 330f, 44f, 44f) else menu(195f, 296f, 44f, 44f)
            // The GamePad's screen in place of the TV's: beside HOME sideways, above it between the cross and the buttons upright.
            if (wide) swap(474f, 330f, 40f) else swap(195f, 242f, 40f)
            stamp = if (wide) Offset(88f, y + mid(160f)) else point(195f, 100f)
        }
        kind == SkinKind.Keypad -> {
            // The controller's own keypad drawn on the housing, under the buttons; the console's switches beside it.
            if (wide) {
                shoulders(spec.leftShoulders, false, 44f)
                shoulders(spec.rightShoulders, true, 44f)
                dpad(88f, 150f, 110f)
                faces(750f, 130f, 0.8f)
                keypad(750f, 326f, 40f, 28f, 46f, 34f)
                spec.keys.forEachIndexed { i, k -> key(k, SkinGroup.Keys, 88f, 252f + i * 36, 66f, 26f) }
                menu(88f, 330f, 60f, 26f)
                stamp = point(420f, 338f)
            } else {
                shoulders(spec.leftShoulders, false, 30f)
                shoulders(spec.rightShoulders, true, 30f)
                dpad(78f, 104f, 104f)
                faces(306f, 104f, 0.85f)
                keypad(195f, 286f, 54f, 28f, 60f, 32f)
                spec.keys.forEachIndexed { i, k ->
                    // SELECT left of the keypad, START right of it, any more under them.
                    key(k, SkinGroup.Keys, if (i % 2 == 0) 50f else 340f, 220f + (i / 2) * 36, 70f, 26f)
                }
                menu(if (spec.keys.size > 2) 340f else 50f, 286f, 64f, 27f)
                stamp = point(195f, 30f)
            }
        }
        kind == SkinKind.Dreamcast -> {
            shoulders(spec.leftShoulders, false, 44f, if (wide) 82f else 72f)
            shoulders(spec.rightShoulders, true, 44f, if (wide) 758f else 318f)
            stick(0, if (wide) 86f else 84f, 133f, 92f)
            dpad(if (wide) 86f else 84f, 250f, 82f)
            faces(if (wide) 753f else 300f, 170f, 0.85f)
            for (k in spec.keys) key(k, SkinGroup.Keys, if (wide) 748f else 195f, 268f, 54f, 28f)
            menu(if (wide) 85f else 195f, if (wide) 327f else 45f, 60f, 26f)
            stamp = point(if (wide) 420f else 195f, if (wide) 330f else 101f)
        }
        kind == SkinKind.SixButton -> {
            // After the Saturn pad: L and R across the top corners, the d-pad on the left, A B C in a row with the smaller
            // X Y Z above them, both rising to the right, and START in the middle.
            shoulders(spec.leftShoulders, false, 44f, if (wide) 82f else 72f)
            shoulders(spec.rightShoulders, true, 44f, if (wide) 758f else 318f)
            dpad(if (wide) 92f else 88f, if (wide) 170f else 165f, if (wide) 116f else 120f)
            faces(if (wide) 748f else 292f, if (wide) 168f else 160f, if (wide) 0.85f else 0.9f)
            spec.keys.forEachIndexed { i, k ->
                val shift = (i - (spec.keys.size - 1) / 2f) * 60
                key(k, SkinGroup.Keys, (if (wide) 748f else 195f) + shift, if (wide) 268f else 250f, 54f, 28f)
            }
            menu(if (wide) 85f else 195f, if (wide) 327f else 45f, 60f, 26f)
            stamp = point(if (wide) 420f else 195f, if (wide) 330f else 101f)
        }
        kind == SkinKind.NeoGeo -> {
            dpad(if (wide) 92f else 88f, if (wide) 170f else 165f, if (wide) 116f else 120f)
            faces(if (wide) 744f else 284f, if (wide) 168f else 160f, if (wide) 0.85f else 0.86f)
            systemKeys(if (wide) 744f else 195f, if (wide) 268f else 250f, 62f)
            menu(if (wide) 85f else 195f, if (wide) 327f else 45f, 60f, 26f)
            stamp = point(if (wide) 420f else 195f, if (wide) 330f else 101f)
        }
        kind == SkinKind.N64 -> {
            // Stick and d-pad on the left; Z, B and A in a triangle over the yellow C buttons on the right; a round red
            // START between them.
            val spots = if (wide) mapOf("B" to Triple(712f, 132f, 52f), "A" to Triple(770f, 168f, 58f), "C up" to Triple(760f, 232f, 34f),
                "C left" to Triple(729f, 263f, 34f), "C right" to Triple(791f, 263f, 34f), "C down" to Triple(760f, 294f, 34f))
            else mapOf("B" to Triple(256f, 138f, 54f), "A" to Triple(322f, 152f, 58f), "C up" to Triple(300f, 216f, 38f),
                "C left" to Triple(266f, 250f, 38f), "C right" to Triple(334f, 250f, 38f), "C down" to Triple(300f, 284f, 38f))
            for ((label, spot) in spots) faceAt(label, spot.first, spot.second, spot.third)
            for (k in spec.leftShoulders) {
                if (k.label == "Z") key(k, SkinGroup.LeftShoulders, if (wide) 792f else 300f, if (wide) 104f else 88f, 42f, 42f)
                else key(k, SkinGroup.LeftShoulders, if (wide) 76f else 68f, if (wide) 53f else 45f, 66f, 28f)
            }
            for (k in spec.rightShoulders) key(k, SkinGroup.RightShoulders, if (wide) 764f else 322f, if (wide) 53f else 45f, 66f, 28f)
            stick(0, if (wide) 88f else 92f, if (wide) 150f else 124f, if (wide) 100f else 108f)
            dpad(if (wide) 88f else 92f, if (wide) 262f else 252f, if (wide) 82f else 92f)
            // START small and round, its name printed under it.
            for (k in spec.keys) key(k, SkinGroup.Keys, if (wide) 700f else 195f, if (wide) 198f else 210f, 30f, 30f)
            menu(if (wide) 88f else 195f, if (wide) 322f else 45f, if (wide) 66f else 58f, 27f)
            stamp = point(if (wide) 420f else 195f, if (wide) 338f else 92f)
        }
        wideDS -> {
            // The screens take the middle at full height; the hands hold the two flanks.
            stamp = if (kind == SkinKind.Ds) point(770f, 326f) else point(420f, 333f)
            shoulders(spec.leftShoulders, false, 34f, 70f)
            shoulders(spec.rightShoulders, true, 34f, 770f)
            if (spec.leftStick) {
                stick(0, 70f, 124f, 80f)
                dpad(70f, 224f, 74f)
            } else dpad(70f, 150f, 96f)
            faces(770f, 158f, 0.80f)
            if (kind == SkinKind.Ds) {
                // Round START above round SELECT, under Y and B, each name printed to its right.
                for (k in spec.keys) key(k, SkinGroup.Keys, 771f, 250 * kv + if (select(k)) 15f else -15f, 84f, 26f, raw = true)
                menu(70f, 310f, 64f, 27f)
            } else {
                spec.keys.forEachIndexed { i, k -> key(k, SkinGroup.Keys, 743f + i * 55, 268f, 48f, 26f) }
                menu(70f, 300f, 34f, 34f)
            }
        }
        wideAdvance -> {
            stamp = point(752f, 350f)
            // The rockers ride the housing's top edge from the corner inwards.
            spec.leftShoulders.firstOrNull()?.let { key(it, SkinGroup.LeftShoulders, 110f, 50f, 200f, 100f, raw = true) }
            spec.rightShoulders.lastOrNull()?.let { key(it, SkinGroup.RightShoulders, 730f, 50f, 200f, 100f, raw = true) }
            dpad(108f, 156f, 126f)
            // A above and right of B on a slant, a clear gap between them.
            faceAt("A", 772f, 160f, 56f)
            faceAt("B", 700f, 186f, 56f)
            for (k in spec.keys) key(k, SkinGroup.Keys, 116f, if (select(k)) 310f else 268f, 96f, 32f)
            menu(716f, 96f, 91f, 33f)
            // PokeDaisy's companion keys under A and B, as SELECT and START are under the cross.
            companion.forEach { k -> key(k, SkinGroup.Keys, 740f, if (k.button == Pad.X) 268f else 310f, 96f, 32f) }
        }
        wide && (kind == SkinKind.Ps || kind == SkinKind.Xbox) -> {
            stamp = point(420f, 340f)
            spec.leftShoulders.forEachIndexed { i, k -> key(k, SkinGroup.LeftShoulders, if (i == 0) 62f else 138f, 32f, if (i == 0) 84f else 52f, 28f) }
            spec.rightShoulders.forEachIndexed { i, k ->
                val outer = i == spec.rightShoulders.size - 1
                key(k, SkinGroup.RightShoulders, if (outer) 778f else 702f, 32f, if (outer) 84f else 52f, 28f)
            }
            dpad(90f, 142f, 104f)
            faces(750f, 142f, 0.8f)
            stick(0, 92f, 262f, 82f)
            if (spec.rightStick) stick(1, 748f, 262f, 82f)
            for (k in spec.keys) key(k, SkinGroup.Keys, if (select(k)) 238f else 602f, 332f, if (kind == SkinKind.Xbox) 58f else 50f, if (kind == SkinKind.Xbox) 26f else 36f)
            menu(92f, 336f, 60f, 24f)
        }
        wide && kind == SkinKind.Nes -> {
            // Each group is centred in the free space between the housing's edge and the screen's bezel.
            stamp = point(420f, 338f)
            val leftMid = (16 + win.left - 24) / 2
            val rightMid = (win.right + 24 + 824) / 2
            dpad(leftMid, 160f, min(104f, win.left - 24 - 16 - 36))
            faces(rightMid, 140f, 0.84f, 0.84f)
            for (k in spec.keys) key(k, SkinGroup.Keys, rightMid + if (select(k)) -23f else 23f, 268f, 40f, 26f)
            menu(leftMid, 318f, 66f, 28f)
        }
        wide && (kind == SkinKind.Gb || kind == SkinKind.Gbc) -> {
            // Sized from the height: the cross spans about a third of it and each of B and A about a sixth.
            val h = size.height
            val unit = min(h, 470f)
            val cross = unit * 0.40f
            val factor = unit * 0.165f / 64
            val facesX = size.width - 20 - unit * 0.0825f - 40 * factor
            if (kind == SkinKind.Gb) {
                stamp = point(420f, 338f)
                dpad(20 + cross / 2, h * 0.36f, cross, raw = true)
                faces(facesX, h * 0.44f / kv, factor)
                for (k in spec.keys) key(k, SkinGroup.Keys, if (select(k)) 64f else 124f, h * 0.78f, 52f, 34f, raw = true)
                menu(94f, h * 0.93f, 62f, 26f, raw = true)
                companion.forEach { k -> key(k, SkinGroup.Keys, size.width - if (k.button == Pad.X) 64f else 124f, h * 0.78f, 52f, 34f, raw = true) }
            } else {
                stamp = Offset(size.width - 88, h * 0.09f)
                dpad(20 + cross / 2, h * 0.72f, cross, raw = true)
                faces(facesX, h * 0.74f / kv, factor)
                for (k in spec.keys) key(k, SkinGroup.Keys, if (select(k)) 380f else 460f, h * 0.935f, 56f, 30f, raw = true)
                menu(80f, h * 0.09f, 64f, 27f, raw = true)
                companion.forEach { k -> key(k, SkinGroup.Keys, size.width - if (k.button == Pad.X) 64f else 128f, h * 0.935f, 56f, 30f, raw = true) }
            }
        }
        wide && kind == SkinKind.Snes -> {
            stamp = point(420f, 338f)
            shoulders(spec.leftShoulders, false, 44f, 98f, 124f)
            shoulders(spec.rightShoulders, true, 44f, 742f, 124f)
            dpad(108f, 168f, 112f)
            faces(748f, 160f, 0.94f)
            for (k in spec.keys) key(k, SkinGroup.Keys, if (select(k)) 168f else 672f, 302f, 52f, 42f)
            menu(62f, 322f, 66f, 28f)
        }
        wide -> {
            // MENU and the system keys live on the flanks, so nothing sits on the display's bezel.
            stamp = point(420f, 338f)
            if (wonder) yPad(84f, 86f, 40f) else {
                shoulders(spec.leftShoulders, false, 53f)
                shoulders(spec.rightShoulders, true, 53f)
            }
            val hasStick = spec.leftStick
            val psp = kind == SkinKind.Psp
            if (wonder) dpad(88f, 214f, 96f) else dpad(88f, if (hasStick) 143f else 164f, if (hasStick) 91f else 111f)
            if (hasStick) stick(0, 88f, if (psp) 240f else 243f, if (psp) 92f else 76f)
            if (spec.rightStick) stick(1, 750f, 248f, 76f)
            faces(751f, if (spec.rightStick) 143f else 166f, 0.84f)
            if (virtualBoy) for (k in spec.keys) key(k, SkinGroup.Keys, if (select(k)) 60f else 116f, 268f, 50f, 26f)
            else systemKeys(732f, 316f, if (psp) 68f else 56f)
            if (psp) menu(134f, 320f, 62f, 28f) else menu(88f, 318f, 66f, 28f)
        }
        else -> {
            val homePad = kind == SkinKind.Nes || kind == SkinKind.Snes || kind == SkinKind.Ps || kind == SkinKind.Xbox
            stamp = if (kind == SkinKind.Nes) point(298f, 88f) else point(195f, if (homePad) 80f else 52f)
            val snes = kind == SkinKind.Snes
            if (sideShortcuts && screens.size == 2) {
                // L and R are tabs on the housing's edges, beside the lower part of the touch screen.
                val touch = screens[1]
                val tabY = touch.bottom - 34 - y
                for (k in spec.leftShoulders) key(k, SkinGroup.LeftShoulders, touch.left / 2, tabY, touch.left, 52f, raw = true)
                for (k in spec.rightShoulders) key(k, SkinGroup.RightShoulders, (touch.right + size.width) / 2, tabY, size.width - touch.right, 52f, raw = true)
            } else if (wonder) {
                yPad(87f, 78f, 34f)
            } else {
                shoulders(spec.leftShoulders, false, if (snes) 40f else if (homePad) 45f else 46f, if (snes) 78f else null, if (snes) 118f else 66f)
                shoulders(spec.rightShoulders, true, if (snes) 40f else if (homePad) 45f else 46f, if (snes) 312f else null, if (snes) 118f else 66f)
            }
            when (kind) {
                SkinKind.Ps, SkinKind.Vita, SkinKind.Xbox -> {
                    val xbox = kind == SkinKind.Xbox
                    // The Xbox pad has its left stick where the others have the cross, as on the real one.
                    if (xbox) {
                        // The first pad's cross and right stick sit low and inboard.
                        stick(0, 76f, 133f, 84f)
                        dpad(108f, 243f, 80f)
                    } else {
                        dpad(76f, 133f, 100f)
                        // The DualShock's sticks sit low and inboard, under the inner edges of the cross and the buttons.
                        if (kind == SkinKind.Ps) stick(0, 112f, 243f, 75f) else stick(0, 77f, 243f, 75f)
                    }
                    faces(311f, if (xbox) 128f else 133f, 0.78f)
                    if (spec.rightStick) {
                        if (xbox) stick(1, 266f, 254f, 70f) else stick(1, if (kind == SkinKind.Ps) 278f else 313f, 243f, 75f)
                    }
                    for (k in spec.keys) key(k, SkinGroup.Keys, if (select(k)) (if (xbox) 162f else 164f) else (if (xbox) 220f else 222f), 146f,
                        if (xbox) 46f else 44f, if (xbox) 26f else 36f)
                    menu(195f, 202f, 56f, 25f)
                }
                SkinKind.Psp, SkinKind.N3ds -> {
                    val n3ds = kind == SkinKind.N3ds
                    dpad(79f, if (n3ds) 220f else 140f, if (n3ds) 74f else 92f)
                    // The 3DS's Circle Pad is larger, as on the console.
                    if (n3ds) stick(0, 82f, 127f, 88f) else stick(0, 86f, 236f, 88f)
                    faces(295f, 158f, 0.90f)
                    if (n3ds) {
                        for (k in spec.keys) key(k, SkinGroup.Keys, if (select(k)) 160f else 230f, 286f, 52f, 26f)
                        menu(338f, 282f, 34f, 34f)
                    } else {
                        systemKeys(290f, 264f, 68f)
                        menu(172f, 264f, 63f, 27f)
                    }
                }
                SkinKind.Nes -> {
                    dpad(75f, 151f, 94f)
                    faces(304f, 151f, 0.84f, 0.84f)
                    for (k in spec.keys) key(k, SkinGroup.Keys, if (select(k)) 162f else 205f, 151f, 40f, 26f)
                    menu(195f, 262f, 61f, 27f)
                }
                SkinKind.Snes -> {
                    dpad(92f, 178f, 112f)
                    faces(292f, 150f, 0.94f)
                    for (k in spec.keys) key(k, SkinGroup.Keys, if (select(k)) 174f else 236f, if (select(k)) 272f else 258f, 52f, 42f)
                    menu(62f, 292f, 61f, 27f)
                }
                SkinKind.Gb -> {
                    dpad(90f, 150f, 132f)
                    faces(298f, 158f, 0.92f)
                    for (k in spec.keys) key(k, SkinGroup.Keys, if (select(k)) 150f else 212f, 262f, 52f, 34f)
                    menu(62f, 270f, 61f, 27f)
                }
                SkinKind.Gbc -> {
                    dpad(104f, 160f, 156f)
                    faces(290f, 156f, 1.06f)
                    systemKeys(217f, 268f, 64f)
                    menu(80f, 272f, 67f, 29f)
                }
                SkinKind.Ds -> {
                    // After the DS Lite: the cross on its own, the X/Y/A/B diamond, and round START above round SELECT
                    // under it, their names printed to the right.
                    dpad(87f, 151f, 112f)
                    faces(294f, 148f, 0.91f)
                    for (k in spec.keys) key(k, SkinGroup.Keys, 287f, 244 * kv + if (select(k)) 15f else -15f, 84f, 26f, raw = true)
                    menu(88f, 264f, 67f, 29f)
                }
                SkinKind.Gba -> {
                    dpad(92f, 150f, 112f)
                    faceAt("A", 322f, 140f, 52f)
                    faceAt("B", 262f, 162f, 52f)
                    for (k in spec.keys) key(k, SkinGroup.Keys, if (select(k)) 168f else 222f, 276f, 44f, 46f)
                    menu(66f, 284f, 61f, 27f)
                }
                else -> {
                    if (wonder) dpad(87f, 192f, 90f) else dpad(87f, 151f, 112f)
                    faces(294f, 148f, 0.91f)
                    if (virtualBoy) {
                        // SELECT and START on the left grip under the left pad, as on the real controller.
                        for (k in spec.keys) key(k, SkinGroup.Keys, if (select(k)) 58f else 116f, 248f, 50f, 26f)
                        menu(195f, 264f, 64f, 29f)
                    } else {
                        if (spec.keys.size > 3) systemKeys(240f, 261f, 58f) else systemKeys(217f, 261f, 64f)
                        menu(84f, 264f, 64f, 29f)
                    }
                }
            }
        }
    }

    // Sideways the screen never grows into the controls beside it: on squarer displays it narrows, centred, until its bezel
    // clears every control level with it.
    if (wide && !wideAdvance && !wideDS) {
        val full = win
        var left = 0f
        var right = size.width
        for (control in result) {
            // Level with the screen or its bezel.
            if (control.frame.bottom > full.top - 14 && control.frame.top < full.bottom + 14) {
                // The d-pad's round well reaches past its cross.
                val reach = when (control.part) { SkinPart.Dpad -> 12f + control.frame.width * 0.1f; SkinPart.Face -> 24f; else -> 12f }
                if (control.frame.center.x < size.width / 2) left = max(left, control.frame.right + reach) else right = min(right, control.frame.left - reach)
            }
        }
        val half = min(full.center.x - left, right - full.center.x) - 9
        if (half * 2 < full.width) win = Rect(full.center.x - half, full.top, full.center.x + half, full.bottom).fitting(full.width / full.height)
    }
    return SkinLayout(system, kind, wide, size, deck, win, screens, stamp, result, kv, fullWidthBezel = sideShortcuts && screens.size == 2,
        rightStickColour = spec.rightStickColour)
}
